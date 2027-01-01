package dev.soundwave.app.data

import dev.soundwave.app.domain.StreamQuality
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.ArtworkPalette
import dev.soundwave.app.domain.ArtworkPattern
import dev.soundwave.app.domain.AudioFormatInfo
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.EditableProfile
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.GenreTile
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileConnections
import dev.soundwave.app.domain.ProfilePosts
import dev.soundwave.app.domain.SearchResults
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.domain.formatCompactCount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import uniffi.sc_ffi.FfiComment
import uniffi.sc_ffi.FfiException
import uniffi.sc_ffi.FfiFeedItem
import uniffi.sc_ffi.FfiPlaylist
import uniffi.sc_ffi.FfiTrack
import uniffi.sc_ffi.FfiUser
import uniffi.sc_ffi.ScClient
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin

/**
 * Real catalog: maps the UniFFI records from `sc-ffi` onto the Compose models.
 *
 * One [ScClient] per repository; every call is suspend and already runs on the
 * Rust tokio runtime, so it is safe to call from `viewModelScope`.
 */
class RustCatalogRepository(
    private val clientProvider: () -> ScClient = { ScClient() },
    private val oauthToken: String? = null,
    private val downloadDir: File? = null,
    private val sessionStore: SessionStore? = null,
    private val appContext: Context? = null,
) : CatalogRepository, AutoCloseable {

    // UniFFI/JNA loads a 5 MB native library on first use. Keep that off the
    // first-frame path; the provider is touched from a background dispatcher.
    private val clientLazy = lazy { clientProvider() }
    private val client: ScClient get() = clientLazy.value

    private val homeMutex = Mutex()
    private val loginMutex = Mutex()
    private val playlistWriteMutex = Mutex()
    private val manifestMutex = Mutex()
    private val cacheRevision = AtomicLong()
    private val clientIdMutex = Mutex()
    @Volatile private var homeCache: HomeCatalog? = null
    @Volatile private var homeCachedAt = 0L
    @Volatile private var clientIdSeeded = false
    private var manifestCache: List<JSONObject>? = null
    @Volatile private var quality = StreamQuality.BEST
    override fun setStreamQuality(quality: StreamQuality) { this.quality = quality }

    @Volatile private var webStreams = PlaybackStreams()
    @Volatile private var sessionReady = false
    @Volatile private var loggedIn = oauthToken != null
    @Volatile private var myUserId: ULong? = null
    override val accountId: String? get() = myUserId?.toString()
    private var greetingShown = true
    private var greetingLoaded = false
    private val sessionStoreLazy: SessionStore? by lazy {
        sessionStore ?: appContext?.let { SessionStore(it) }
    }

    private suspend fun ensureClientIdSeeded() {
        if (clientIdSeeded) return
        clientIdMutex.withLock {
            if (clientIdSeeded) return
            withContext(Dispatchers.IO) {
                val ctx = appContext ?: return@withContext
                val prefs = ctx.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                val cachedId = prefs.getString(KEY_CLIENT_ID, null)?.takeIf { it.length == 32 } ?: return@withContext
                val cachedAt = prefs.getLong(KEY_CLIENT_ID_AT, 0L)
                if (System.currentTimeMillis() - cachedAt in 0 until CLIENT_ID_TTL_MS) {
                    runCatching { client.setClientId(cachedId) }
                }
            }
            clientIdSeeded = true
        }
    }

    private suspend fun persistClientId() {
        val ctx = appContext ?: return
        withContext(Dispatchers.IO) {
            val id = runCatching { client.clientId() }.getOrNull()?.takeIf { it.length == 32 } ?: return@withContext
            val prefs = ctx.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            if (prefs.getString(KEY_CLIENT_ID, null) != id ||
                System.currentTimeMillis() - prefs.getLong(KEY_CLIENT_ID_AT, 0L) >= CLIENT_ID_TTL_MS
            ) {
                prefs.edit {
                    putString(KEY_CLIENT_ID, id)
                    putLong(KEY_CLIENT_ID_AT, System.currentTimeMillis())
                }
            }
        }
    }

    override suspend fun getCachedHome(): Pair<List<Track>, HomeFeedData>? = withContext(Dispatchers.IO) {
        val ctx = appContext ?: return@withContext null
        val file = File(ctx.filesDir, HOME_CACHE_FILE)
        if (!file.isFile) return@withContext null
        // Never install a guest queue while restoring a paired or web account.
        if (loggedIn || WebMutationClient.hasOfficialSessionHint() || sessionStoreLazy?.load() != null) {
            return@withContext null
        }
        runCatching {
            val root = JSONObject(file.readText())
            if (!root.optBoolean("guest")) return@runCatching null
            val savedAt = root.optLong("savedAt", 0L)
            if (System.currentTimeMillis() - savedAt > HOME_DISK_TTL_MS) return@runCatching null
            val quick = parseCachedTracks(root.optJSONArray("quickPicks"))
            val trending = parseCachedTracks(root.optJSONArray("trending"))
            // This cache is not account-scoped; never restore social state from it.
            val all = (quick + trending).distinctBy { it.id }.map { it.copy(isLiked = false, isReposted = false) }
            if (all.isEmpty()) return@runCatching null
            all to HomeFeedData(
                quickPickTrackIds = quick.map { it.id },
                stations = emptyList(),
                trendingTrackIds = trending.map { it.id },
            )
        }.getOrNull()
    }

    private fun saveHomeDiskCache(quickPicks: List<Track>, trending: List<Track>) {
        val ctx = appContext ?: return
        runCatching {
            val root = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("guest", true)
                .put("quickPicks", encodeCachedTracks(quickPicks.take(8)))
                .put("trending", encodeCachedTracks(trending.take(40)))
            val target = File(ctx.filesDir, HOME_CACHE_FILE)
            val tmp = File(ctx.filesDir, "$HOME_CACHE_FILE.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    private fun ensureGreetingLoaded() {
        if (greetingLoaded) return
        greetingLoaded = true
        greetingShown = sessionStoreLazy?.greetingShown() ?: true
    }

    /** Call after the WebView hands over fresh `oauth_token`/`oauth_refresh_token` cookies. */
    override suspend fun login(token: String, refreshToken: String?): String? =
        loginInternal(token, refreshToken, expiresAt = null)

    override fun consumeLoginGreeting(): Boolean {
        ensureGreetingLoaded()
        if (greetingShown) return false
        greetingShown = true
        sessionStoreLazy?.markGreetingShown()
        return true
    }

    override suspend fun restoreSession(): String? = withContext(Dispatchers.IO) {
        WebMutationClient.hydrateSession()
        loginMutex.withLock {
            ensureGreetingLoaded()
            val stored = sessionStoreLazy?.load() ?: return@withLock null
            try {
                loginLocked(stored.accessToken, stored.refreshToken, stored.expiresAt).also {
                    greetingShown = true
                    sessionStoreLazy?.markGreetingShown()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FfiException) {
                if (e is FfiException.Auth || (e is FfiException.Api && e.status.toInt() == 401)) {
                    sessionStoreLazy?.clear()
                    myUserId = null
                    null
                } else {
                    // A connection failure says nothing about the validity of the saved session.
                    myUserId = stored.userId?.toULong()
                    throw IOException("Не удалось восстановить профиль SoundCloud", e)
                }
            }
        }
    }

    private suspend fun loginInternal(
        token: String,
        refreshToken: String?,
        expiresAt: Long?,
    ): String = withContext(Dispatchers.IO) {
        loginMutex.withLock { loginLocked(token, refreshToken, expiresAt) }
    }

    private suspend fun loginLocked(token: String, refreshToken: String?, expiresAt: Long?): String {
        client.setWebCookies(webCookieHeader())
        val user = client.login(token, refreshToken, expiresAt)
        try {
            persistSessionLocked(user.id)
        } catch (error: Exception) {
            // A failed save must not leave the native client signed in behind a failed login.
            resetWebSessionLocked()
            throw error
        }
        sessionReady = true
        loggedIn = true
        myUserId = user.id
        webStreams = PlaybackStreams()
        invalidateHome()
        return user.username
    }

    private suspend fun resetWebSessionLocked() {
        if (clientLazy.isInitialized()) runCatching { client.logout() }
        sessionReady = false
        loggedIn = false
        myUserId = null
        webStreams = PlaybackStreams()
        invalidateHome()
    }

    override suspend fun logout() {
        withContext(Dispatchers.IO) {
            loginMutex.withLock {
                resetWebSessionLocked()
                sessionStoreLazy?.clear()
                appContext?.let { ctx ->
                    runCatching { File(ctx.filesDir, HOME_CACHE_FILE).delete() }
                }
            }
        }
    }

    /** Saves the latest (possibly rotated) tokens after the Rust side refreshes them. */
    private suspend fun persistSessionLocked(owner: ULong) {
        val store = sessionStoreLazy ?: return
        val session = checkNotNull(client.sessionInfo()) { "Missing session after login" }
        store.save(
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            expiresAt = session.expiresAt,
            userId = (session.userId ?: owner).toLong(),
        )
    }

    override suspend fun downloadTrack(trackId: String): String? = withContext(Dispatchers.IO) {
        val dir = downloadDir ?: error("Папка загрузок недоступна")
        val id = trackId.toULongOrNull() ?: error("Этот трек уже локальный")
        if (!dir.exists()) dir.mkdirs()
        ensureClientIdSeeded()
        val ffiTrack = client.track(id)
        val secret = ffiTrack.secretToken
        val result = client.download(id, dir.absolutePath, secret)
        val savedFile = File(result)
        if (!savedFile.isFile || savedFile.length() <= 0L) {
            runCatching { savedFile.delete() }
            error("Скачанный файл повреждён или пуст")
        }
        if (BuildConfig.DEBUG) {
            android.util.Log.i("SoundWave", "download: finished (${savedFile.length()} bytes)")
        }
        registerDownload(ffiTrack, result)
        result
    }

    override suspend fun getDownloads(): List<Track> = withContext(Dispatchers.IO) {
        val dir = downloadDir ?: return@withContext emptyList()
        if (!dir.exists()) return@withContext emptyList()

        // Clean up abandoned .part files older than 5 minutes.
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".part", ignoreCase = true) &&
                now - file.lastModified() > STALE_PART_MS
            ) {
                runCatching { file.delete() }
            }
        }

        val validEntries = manifestMutex.withLock {
            val manifest = readManifestLocked(dir)
            val entries = manifest.filter { entry ->
                val f = File(entry.optString("path"))
                f.isFile && f.length() > 0L
            }.distinctBy { it.optString("path") }.map { entry ->
                if (entry.optLong("durationMs", 0L) <= 0L) {
                    val f = File(entry.optString("path"))
                    val kbps = entry.optInt("bitrateKbps", 160).coerceAtLeast(64)
                    val estimatedMs = (f.length() * 8L) / kbps
                    if (estimatedMs > 0L) {
                        JSONObject(entry.toString()).put("durationMs", estimatedMs)
                    } else {
                        entry
                    }
                } else {
                    entry
                }
            }.toMutableList()
            var manifestChanged = entries.size != manifest.size ||
                entries.indices.any { idx ->
                    idx < manifest.size && entries[idx].optLong("durationMs") != manifest[idx].optLong("durationMs")
                }

            // Discover any existing audio files in Music/ that are missing from .downloads.json.
            val knownPaths = entries.mapTo(HashSet()) { it.optString("path") }
            val audioExts = setOf("m4a", "mp3", "ogg", "opus", "flac", "wav")
            dir.listFiles()?.forEach { file ->
                if (!file.isFile || file.length() <= 1024L) return@forEach
                if (file.name.startsWith(".")) return@forEach
                if (file.extension.lowercase() !in audioExts) return@forEach
                if (file.absolutePath in knownPaths) return@forEach
                val discovered = buildOrphanEntry(file)
                entries.add(discovered)
                knownPaths.add(file.absolutePath)
                manifestChanged = true
            }

            if (manifestChanged) {
                writeManifestLocked(dir, entries)
            }
            entries.toList()
        }

        validEntries
            .sortedByDescending { entry ->
                val f = File(entry.optString("path"))
                entry.optLong("downloadedAt", f.lastModified())
            }
            .mapNotNull { entry ->
                val file = File(entry.optString("path"))
                if (!file.isFile || file.length() <= 0L) return@mapNotNull null
                manifestTrack(entry, file)
            }
    }

    private fun buildOrphanEntry(file: File): JSONObject {
        val rawStem = file.nameWithoutExtension
        val parts = rawStem.split(" - ", limit = 2)
        var artist = if (parts.size == 2) parts[0].trim() else "SoundCloud"
        var title = if (parts.size == 2) parts[1].trim() else rawStem.trim()
        var durationMs = 0L
        var genre = "Offline"
        var bitrateKbps = 160

        runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.trim()?.takeIf { it.isNotEmpty() }?.let { title = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()?.takeIf { it.isNotEmpty() }?.let { artist = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                    ?.trim()?.takeIf { it.isNotEmpty() }?.let { genre = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it > 0L }?.let { durationMs = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull()?.takeIf { it > 0 }?.let { bitrateKbps = (it / 1000).coerceAtLeast(64) }
            } finally {
                runCatching { mmr.release() }
            }
        }

        if (durationMs <= 0L && file.length() > 0L) {
            durationMs = (file.length() * 8L) / bitrateKbps.coerceAtLeast(64)
        }

        val stableId = "local_${file.name.hashCode().toUInt()}"
        return JSONObject()
            .put("trackId", stableId)
            .put("title", title.ifBlank { rawStem })
            .put("artist", artist.ifBlank { "SoundCloud" })
            .put("artistId", "")
            .put("artistHandle", "@" + slug(artist))
            .put("verified", false)
            .put("genre", genre)
            .put("durationMs", durationMs)
            .put("plays", 0L)
            .put("likes", 0L)
            .put("comments", 0)
            .put("artworkUrl", "")
            .put("bitrateKbps", bitrateKbps)
            .put("tags", JSONArray())
            .put("path", file.absolutePath)
            .put("downloadedAt", file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis())
    }

    override suspend fun deleteDownload(trackId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = downloadDir ?: return@withContext false
        manifestMutex.withLock {
            val entries = readManifestLocked(dir)
            val removed = entries.filter { it.optString("trackId") == trackId }
            if (removed.isEmpty()) return@withLock false
            if (removed.any { entry ->
                    val file = File(entry.optString("path"))
                    file.exists() && !file.delete()
                }
            ) return@withLock false
            writeManifestLocked(dir, entries.filterNot { it.optString("trackId") == trackId })
            true
        }
    }

    /** Copies app-private downloads into the public Music/SoundWave collection. */
    override suspend fun exportDownloads(): Int = withContext(Dispatchers.IO) {
        val context = appContext ?: return@withContext 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext 0
        val dir = downloadDir ?: return@withContext 0
        val resolver = context.contentResolver
        var exported = 0
        val entries = manifestMutex.withLock { readManifestLocked(dir) }
        for (entry in entries) {
            currentCoroutineContext().ensureActive()
            val file = File(entry.optString("path"))
            if (!file.isFile) continue
            val mime = when (file.extension.lowercase()) {
                "m4a", "mp4" -> "audio/mp4"
                "mp3" -> "audio/mpeg"
                "opus", "ogg" -> "audio/ogg"
                else -> "audio/*"
            }
            val relative = "Music/SoundWave"
            val existing = resolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.DISPLAY_NAME}=? AND ${MediaStore.Audio.Media.RELATIVE_PATH}=?",
                arrayOf(file.name, "$relative/"),
                null,
            )?.use { it.moveToFirst() } ?: false
            if (existing) continue
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, relative)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: continue
            try {
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: throw IOException("Не удалось открыть файл для экспорта")
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                if (resolver.update(uri, values, null, null) != 1) throw IOException("Ошибка публикации трека")
                exported++
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                if (e is CancellationException) throw e
            }
        }
        if (BuildConfig.DEBUG) {
            android.util.Log.i("SoundWave", "export: $exported files to Music/SoundWave")
        }
        exported
    }

    private fun manifestTrack(entry: JSONObject, file: File): Track {
        val id = entry.optString("trackId")
        val title = entry.optString("title").ifBlank { file.nameWithoutExtension }
        val tagsJson = entry.optJSONArray("tags")
        val tags = buildList {
            if (tagsJson != null) {
                for (i in 0 until tagsJson.length()) {
                    tagsJson.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val ext = file.extension.uppercase().ifBlank { "AUDIO" }
        val seed = id.toLongOrNull() ?: id.hashCode().toLong()
        return Track(
            id = id,
            title = title,
            artist = entry.text("artist").orEmpty().takeUnless { it == "Unknown" && entry.text("artistId") == null }.orEmpty(),
            artistHandle = entry.text("artistHandle")?.takeUnless { it == "@unknown" && entry.text("artistId") == null }.orEmpty(),
            artistId = entry.optString("artistId").takeIf { it.isNotBlank() },
            isVerifiedArtist = entry.optBoolean("verified", false),
            genre = entry.optString("genre").ifBlank { "SoundCloud" },
            durationMs = entry.optLong("durationMs", 0L),
            playsCount = entry.optLong("plays", 0L),
            likesCount = entry.optLong("likes", 0L),
            commentsCount = entry.optInt("comments", 0),
            artworkUrl = entry.optString("artworkUrl").takeIf { it.isNotBlank() },
            artworkPalette = paletteFor(seed, title),
            waveform = waveformFor(seed),
            audioFormat = AudioFormatInfo(codec = ext, bitrateKbps = entry.optInt("bitrateKbps", 160)),
            uploadedAt = null,
            tags = tags,
            localPath = file.absolutePath,
        )
    }

    private suspend fun registerDownload(ffiTrack: FfiTrack, path: String?) {
        val dir = downloadDir ?: return
        if (path.isNullOrBlank()) return
        manifestMutex.withLock {
            val entries = readManifestLocked(dir)
            val trackId = ffiTrack.id.toString()
            val replaced = entries.filter { it.optString("trackId") == trackId }
                .map { it.optString("path") }.filter { it != path }
            val format = audioFormat(ffiTrack.transcodings)
            val entry = JSONObject()
                .put("trackId", trackId)
                .put("title", ffiTrack.title)
                .put("artist", ffiTrack.artistName)
                .put("artistId", ffiTrack.artistId?.toString() ?: "")
                .put("artistHandle", ffiTrack.artistHandle?.let { "@$it" }.orEmpty())
                .put("verified", ffiTrack.artistVerified)
                .put("genre", ffiTrack.genre?.takeIf { it.isNotBlank() } ?: "SoundCloud")
                .put("durationMs", ffiTrack.durationMs.toLong())
                .put("plays", ffiTrack.playbackCount.toLong())
                .put("likes", ffiTrack.likesCount.toLong())
                .put("comments", ffiTrack.commentsCount.toInt())
                .put("artworkUrl", ffiTrack.artworkUrl ?: "")
                .put("bitrateKbps", format.bitrateKbps)
                .put("tags", JSONArray(ffiTrack.tags))
                .put("path", path)
                .put("downloadedAt", System.currentTimeMillis())
            // The orphan scan can discover a new file between Rust's rename and registration.
            val remaining = entries.filterNot {
                it.optString("trackId") == trackId || it.optString("path") == path
            }
            writeManifestLocked(dir, remaining + entry)
            replaced.filterNot { old -> remaining.any { it.optString("path") == old } }
                .forEach { File(it).delete() }
        }
    }

    private fun readManifestLocked(dir: File): List<JSONObject> {
        manifestCache?.let { return it }
        val file = File(dir, MANIFEST_NAME)
        val parsed = if (!file.isFile) {
            emptyList()
        } else {
            runCatching {
                val array = JSONArray(file.readText())
                buildList {
                    for (i in 0 until array.length()) {
                        val entry = array.optJSONObject(i) ?: continue
                        val path = File(entry.optString("path"))
                        if (entry.optString("trackId").isBlank() || path.parentFile != dir ||
                            path.canonicalFile.parentFile != dir.canonicalFile || path.name.startsWith('.') ||
                            path.isDirectory
                        ) continue
                        add(entry)
                    }
                }
            }.getOrElse { throw IOException("Не удалось прочитать список загрузок", it) }
        }
        manifestCache = parsed
        return parsed
    }

    private fun writeManifestLocked(dir: File, entries: List<JSONObject>) {
        val array = JSONArray()
        entries.forEach(array::put)
        val file = File(dir, MANIFEST_NAME)
        val tmp = File.createTempFile(".manifest", ".tmp", dir)
        try {
            tmp.writeText(array.toString())
            if (!tmp.renameTo(file)) throw IOException("Не удалось сохранить список загрузок")
            manifestCache = entries
        } finally {
            tmp.delete()
        }
    }

    private suspend fun ensureSession() {
        val token = oauthToken ?: return
        if (sessionReady) return
        loginMutex.withLock {
            if (!sessionReady) {
                client.login(token, null, null)
                sessionReady = true
            }
        }
    }

    /** DataDome needs the browser cookies on mutation calls. */
    private fun webCookieHeader(): String? {
        val ctx = appContext ?: return null
        return runCatching {
            android.util.Log.i("SoundWave", "cookies: reading for ${ctx.packageName}")
            val manager = android.webkit.CookieManager.getInstance()
            val cookies = linkedMapOf<String, String>()
            for (origin in listOf(
                "https://soundcloud.com",
                "https://m.soundcloud.com",
                "https://secure.soundcloud.com",
            )) {
                manager.getCookie(origin)?.split(';')?.forEach { raw ->
                    val part = raw.trim()
                    val eq = part.indexOf('=')
                    if (eq > 0) cookies[part.substring(0, eq)] = part
                }
            }
            cookies.values.joinToString("; ").ifBlank { null }.also { header ->
                if (BuildConfig.DEBUG) {
                    android.util.Log.i("SoundWave", "cookies: ${cookies.keys.joinToString(",")}")
                    if (header == null) android.util.Log.w("SoundWave", "cookies: empty")
                }
            }
        }.getOrNull()
    }

    private fun invalidateHome() {
        cacheRevision.incrementAndGet()
        homeCache = null
        homeCachedAt = 0L
    }

    override fun invalidateCache() {
        invalidateHome()
    }

    private data class HomeCatalog(
        val session: PlaybackStreams,
        val tracks: List<Track>,
        val feed: HomeFeedData,
        val genreActions: Map<ChartGenre, String> = emptyMap(),
        val charts: Map<ChartGenre, List<Long>> = emptyMap(),
    )

    private val currentSession get() = WebMutationClient.pairedStreams ?: webStreams

    private suspend fun accountHome(session: PlaybackStreams, action: String? = null) =
        loadAccountHome(post = { path, body ->
            if (session !== currentSession) throw CancellationException("Home session changed")
            val result = mobileRequest("POST", path, body)
            if (session !== currentSession) throw CancellationException("Home session changed")
            result
        }, action = action)

    private suspend fun home(): HomeCatalog = homeMutex.withLock {
        WebMutationClient.hydrateSession()
        val session = currentSession
        val now = System.currentTimeMillis()
        val cached = homeCache
        if (cached?.session === session && now - homeCachedAt < HOME_TTL_MS) return@withLock cached
        val revision = cacheRevision.get()
        val signedIn = WebMutationClient.hasOfficialSession() || loggedIn
        val fresh = if (signedIn) {
            val page = accountHome(session)
            HomeCatalog(session, page.tracks, page.feed, page.genreActions)
        } else {
            // A failed session restore is not a request for anonymous recommendations.
            if (WebMutationClient.hasOfficialSessionHint()) throw SoundCloudStatusException(401)
            guestHome(session)
        }
        loginMutex.withLock {
            if (session !== currentSession || cacheRevision.get() != revision) {
                throw CancellationException("Home session changed")
            }
            homeCache = fresh
            homeCachedAt = now
            if (!signedIn) {
                val byId = fresh.tracks.associateBy { it.id }
                saveHomeDiskCache(fresh.feed.quickPickTrackIds.mapNotNull(byId::get), fresh.feed.trendingTrackIds.mapNotNull(byId::get))
            }
        }
        fresh
    }

    private suspend fun guestHome(session: PlaybackStreams): HomeCatalog {
        ensureClientIdSeeded()
        val charts = try {
            val page = publicCatalog("mixed-selections", "limit" to "24", "linked_partitioning" to "1")
            parseGenreCharts(page as? JSONObject ?: throw JSONException("Invalid selections"))
        } catch (e: SoundCloudStatusException) {
            if (e.status !in listOf(404, 405)) throw e
            emptyMap()
        } catch (_: JSONException) {
            emptyMap()
        }
        val allIds = charts.entries.firstOrNull { it.key.slug == ALL_GENRES }?.value.orEmpty()
        val trending = chartTracks(allIds)
        val native = if (trending.isEmpty()) client.home(50u) else null
        val picks = native?.quickPicks?.map(FfiTrack::toUi) ?: trending.filter { it.isAvailable }.take(8)
        val ranking = trending.ifEmpty { native?.trending.orEmpty().map(FfiTrack::toUi) }
        val feed = HomeFeedData(
            quickPickTrackIds = picks.map { it.id },
            stations = emptyList(),
            trendingTrackIds = ranking.map { it.id },
            chartGenres = charts.keys.filterNot { it.slug == ALL_GENRES },
        )
        persistClientId()
        return HomeCatalog(session, (picks + ranking).distinctBy { it.id }, feed, charts = charts)
    }

    private suspend fun webClientId(): String {
        ensureClientIdSeeded()
        return runCatching { client.clientId() }.getOrDefault(WebMutationClient.CLIENT_ID)
    }

    private suspend fun officialUserId(): Long? = WebMutationClient.officialUserJson()?.entityId("users")

    override suspend fun getAllTracks(): List<Track> = withContext(Dispatchers.IO) {
        ensureSession()
        home().tracks
    }

    override suspend fun getLikedTracks(): List<Track> = withContext(Dispatchers.IO) {
        // Use the same signed-in transport for reads as for like/unlike. The Rust client
        // is anonymous after pairing and a public profile only contains a subset of likes.
        loadCloudLikes { path, body -> mobileRequest("POST", path, body) }
    }

    override suspend fun getHomeFeed(): HomeFeedData = withContext(Dispatchers.IO) {
        ensureSession()
        home().feed
    }

    override suspend fun getTrending(genre: ChartGenre): List<Track> = withContext(Dispatchers.IO) {
        // Filter actions belong to the displayed page. Expiry of the one-minute cache is
        // not a reason to fetch a different Home before applying the user's selection.
        val catalog = homeCache?.takeIf { it.session === currentSession && it.feed.sections.isNotEmpty() } ?: home()
        if (catalog.feed.sections.isNotEmpty()) {
            val params = catalog.genreActions[genre]?.takeIf { it.isNotBlank() } ?: return@withContext emptyList()
            val page = accountHome(catalog.session, params)
            if (page.feed.selectedGenre?.let { it != genre } == true) return@withContext emptyList()
            val byId = page.tracks.associateBy { it.id }
            return@withContext page.feed.trendingTrackIds.mapNotNull(byId::get)
        }
        chartTracks(catalog.charts[genre].orEmpty())
    }

    private suspend fun chartTracks(ids: List<Long>) = loadChartTracks(ids) { batch ->
        val response = publicCatalog("tracks", "ids" to batch.joinToString(","))
        response as? JSONArray ?: (response as? JSONObject)?.getJSONArray("collection")
            ?: throw JSONException("Invalid chart metadata")
    }

    // Discover and public artist profiles need no account headers or cookies.
    private suspend fun publicCatalog(path: String, vararg query: Pair<String, String>): Any {
        currentCoroutineContext().ensureActive()
        val url = "https://api-v2.soundcloud.com/".toHttpUrl().newBuilder().addPathSegments(path)
            .addQueryParameter("client_id", webClientId())
        for ((key, value) in query) url.addQueryParameter(key, value)
        val request = Request.Builder().url(url.build())
            .header("Accept", "application/json")
            .header("Origin", "https://soundcloud.com")
            .header("Referer", "https://soundcloud.com/")
            .build()
        return WebMutationClient.sharedHttpClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw SoundCloudStatusException(response.code)
            JSONTokener(response.body?.string().orEmpty()).nextValue()
        }
    }

    override suspend fun getTrackLikerIds(trackId: Long) = withContext(Dispatchers.IO) {
        require(trackId > 0)
        socialIds("tracks/$trackId/likers", "users", 200)
    }

    override suspend fun getRecentLikedTrackIds(userId: Long) = withContext(Dispatchers.IO) {
        require(userId > 0)
        socialIds("users/$userId/likes/tracks", "tracks", 50)
    }

    private suspend fun socialIds(path: String, kind: String, limit: Int): Set<String> {
        val page = publicCatalog(path, "limit" to limit.toString(), "linked_partitioning" to "1")
        return parseSocialIds(page, kind)
    }

    override suspend fun getFollowingFeed(): List<FeedItem> = withContext(Dispatchers.IO) {
        if (loggedIn) {
            ensureSession()
            val ffiItems = runCatching {
                client.followingFeed(50u).mapIndexed { index, entry: FfiFeedItem ->
                    val uiTrack = entry.track.toUi()
                    FeedItem(
                        id = "feed_${uiTrack.id}_$index",
                        trackId = uiTrack.id,
                        repostedBy = entry.repostedBy?.takeIf { it.isNotBlank() },
                        postedAt = parseInstant(entry.createdAt) ?: uiTrack.uploadedAt.takeIf { entry.repostedBy == null },
                        caption = entry.track.description
                            ?.replace(Regex("\\s+"), " ")
                            ?.trim()
                            ?.take(140)
                            ?.takeIf { it.isNotBlank() },
                        isLongSet = uiTrack.durationMs >= LONG_SET_MS,
                        track = uiTrack,
                    )
                }
            }.getOrDefault(emptyList())
            if (ffiItems.isNotEmpty()) return@withContext ffiItems
        }

        if (WebMutationClient.hasOfficialSession()) {
            val officialItems = runCatching { parseAccountFeed(accountApi().feed()) }.getOrDefault(emptyList())
            if (officialItems.isNotEmpty()) return@withContext officialItems

            val followingsFeed = runCatching { buildFollowingsFeed() }.getOrDefault(emptyList())
            if (followingsFeed.isNotEmpty()) return@withContext followingsFeed
        }

        // A public chart is never an activity by someone the user follows.
        emptyList()
    }

    private suspend fun buildFollowingsFeed(): List<FeedItem> = coroutineScope {
        val uid = officialUserId()?.toULong() ?: return@coroutineScope emptyList()
        ensureClientIdSeeded()
        val followed = runCatching { client.followings(uid, 12u) }.getOrDefault(emptyList())
        if (followed.isEmpty()) return@coroutineScope emptyList()
        val avatarByArtistId = followed.associate { it.id.toString() to it.avatarUrl?.takeIf(String::isNotBlank) }
        val perArtist = followed.take(8).map { artist ->
            async {
                runCatching { client.userTracks(artist.id, 6u) }.getOrDefault(emptyList())
            }
        }
        val tracks = perArtist.flatMap { it.await() }
            .distinctBy { it.id }
            .sortedByDescending { it.createdAt.orEmpty() }
            .take(40)
        android.util.Log.i("SoundWave", "followings feed built: ${tracks.size} tracks from ${followed.size} artists")
        tracks.mapIndexed { index, ffi ->
            val raw = ffi.toUi()
            val uiTrack = raw.copy(
                artistAvatarUrl = raw.artistAvatarUrl ?: raw.artistId?.let { avatarByArtistId[it] },
            )
            FeedItem(
                id = "following_${uiTrack.id}_$index",
                trackId = uiTrack.id,
                repostedBy = null,
                postedAt = uiTrack.uploadedAt,
                caption = ffi.description
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    ?.take(140)
                    ?.takeIf { it.isNotBlank() },
                isLongSet = uiTrack.durationMs >= LONG_SET_MS,
                track = uiTrack,
            )
        }
    }

    // Pairing stores the mobile session separately; ScClient is anonymous in that mode.
    private val pairedPlaylists = PairedPlaylists(
        apiV2 = { path -> WebMutationClient.requestApiV2("GET", path, webClientId()) },
        mobile = { path -> mobileRequest("GET", path, null) },
        mobilePost = { path, body -> mobileRequest("POST", path, body) },
    )

    override suspend fun getPlaylists(): List<Playlist> = withContext(Dispatchers.IO) {
        WebMutationClient.hydrateSession()
        if (WebMutationClient.hasOfficialSession()) {
            return@withContext pairedPlaylists.library(WebMutationClient.officialAccountId)
        }
        if (!loggedIn) return@withContext emptyList()
        ensureSession()
        client.myPlaylists(50u).map(FfiPlaylist::toUi)
    }

    override suspend fun getPlaylist(playlistId: String): Playlist? = withContext(Dispatchers.IO) {
        WebMutationClient.hydrateSession()
        if (WebMutationClient.hasOfficialSession() || (loggedIn && playlistId.startsWith("soundcloud:system-playlists:"))) {
            return@withContext pairedPlaylists.playlist(playlistId)
        }
        val pid = playlistId.toULongOrNull() ?: return@withContext null
        ensureClientIdSeeded()
        ensureSession()
        client.playlist(pid).toUi().copy(isPartial = false)
    }

    override suspend fun getRelatedTracks(trackId: String): List<Track> = withContext(Dispatchers.IO) {
        val tid = trackId.toULongOrNull() ?: return@withContext emptyList()
        ensureClientIdSeeded()
        ensureSession()
        runCatching { client.relatedTracks(tid, 15u).map(FfiTrack::toUi) }.getOrDefault(emptyList())
    }

    override suspend fun createPlaylist(title: String): Playlist? =
        createPlaylistWithTracks(title, emptyList())

    override suspend fun createPlaylistWithTracks(
        title: String,
        trackIds: List<String>,
    ): Playlist? = withContext(Dispatchers.IO) {
        val clean = title.trim()
        if (clean.isEmpty()) return@withContext null
        val numericIds = trackIds.map { it.toULongOrNull()?.takeIf { id -> id > 0uL } ?: return@withContext null }
        val created = accountApi().createPlaylist(clean, numericIds)
        parseJsonPlaylist(created.optJSONObject("playlist") ?: created, allowPreviews = true)
    }

    override suspend fun addTrackToPlaylist(playlistId: String, trackId: String): Boolean =
        updatePlaylistTracks(playlistId, trackId, add = true)

    override suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String): Boolean =
        updatePlaylistTracks(playlistId, trackId, add = false)

    private suspend fun updatePlaylistTracks(
        playlistId: String,
        trackId: String,
        add: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val pid = playlistId.toULongOrNull() ?: return@withContext false
        val tid = trackId.toULongOrNull() ?: return@withContext false
        // Bind the entire read/modify/write to the account that requested it, even while queued.
        val account = accountApi()
        playlistWriteMutex.withLock { account.changePlaylist(pid, tid, add) }
    }

    override suspend fun getArtists(): List<ArtistSummary> {
        val fromCatalog = homeCache
            ?.takeIf { it.session === currentSession }?.tracks.orEmpty()
            .mapNotNull { track ->
                val id = track.artistId ?: return@mapNotNull null
                ArtistSummary(
                    id = id,
                    name = track.artist,
                    handle = track.artistHandle,
                    followersLabel = "",
                    isVerified = track.isVerifiedArtist,
                    accent = accentFor(id.toLongOrNull() ?: id.hashCode().toLong()),
                    avatarUrl = track.artistAvatarUrl?.takeIf { it.isNotBlank() },
                )
            }
            .distinctBy { it.id }

        WebMutationClient.hydrateSession()
        if (!loggedIn && !WebMutationClient.hasOfficialSession()) return fromCatalog
        val following = try {
            fetchOfficialFollowings()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Older sessions can still display the public profile if the account read fails.
            android.util.Log.w("SoundWave", "followings read failed: ${e.javaClass.simpleName}")
            val uid = if (WebMutationClient.hasOfficialSession()) officialUserId()?.toULong() else myUserId
            if (uid == null) return fromCatalog
            ensureClientIdSeeded()
            runCatching { client.followings(uid, 50u).map { it.toUiArtist(isFollowing = true) } }
                .getOrDefault(emptyList())
        }
        return (following + fromCatalog).distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }

    private suspend fun fetchOfficialFollowings(): List<ArtistSummary> =
        accountApi().followings().mapNotNull { parseJsonArtist(it, isFollowing = true) }

    private suspend fun accountApi(): SoundCloudAccount {
        WebMutationClient.hydrateSession()
        if (WebMutationClient.hasOfficialSession()) return WebMutationClient.accountApi()
        if (!loggedIn) throw SoundCloudStatusException(401)
        ensureSession()
        return WebMutationClient.accountApi(client.sessionInfo()?.accessToken)
    }

    private suspend fun profileApi(owner: String): ProfileApi {
        WebMutationClient.hydrateSession()
        val session = currentSession
        val legacy = if (WebMutationClient.hasOfficialSession()) null else {
            if (!loggedIn || accountId != owner) throw SoundCloudStatusException(401)
            client.sessionInfo()?.accessToken ?: throw SoundCloudStatusException(401)
        }
        return WebMutationClient.profileApi(owner, ::webClientId, legacy) { currentSession === session }
    }

    override suspend fun loadEditableProfile(ownerId: String) = withContext(Dispatchers.IO) {
        profileApi(ownerId).load()
    }

    override suspend fun saveProfile(original: EditableProfile, change: ProfileChange) = withContext(Dispatchers.IO) {
        profileApi(original.artist.id).save(original, change)
    }

    override suspend fun getCurrentArtist(): ArtistSummary? = withContext(Dispatchers.IO) {
        WebMutationClient.hydrateSession()
        if (loggedIn) {
            ensureSession()
            runCatching { client.currentUser()?.toUiArtist() }.getOrNull()?.let { return@withContext it }
        }
        if (WebMutationClient.hasOfficialSession()) {
            val user = WebMutationClient.officialUserJson() ?: return@withContext null
            return@withContext parseJsonArtist(user, isFollowing = false)
        }
        null
    }

    override suspend fun getGenreTiles(): List<GenreTile> = GENRES

    override suspend fun getCommentsForTrack(trackId: String): List<TimedComment> = withContext(Dispatchers.IO) {
        val id = trackId.toULongOrNull() ?: return@withContext emptyList()
        WebMutationClient.hydrateSession()
        if (loggedIn || WebMutationClient.hasOfficialSession()) {
            return@withContext accountApi().comments(id).mapNotNull { parseJsonComment(it, trackId) }
        }
        ensureClientIdSeeded()
        client.comments(id, 200u).map { it.toUi(trackId) }
    }

    override suspend fun postComment(
        trackId: String,
        body: String,
        timestampMs: Long,
    ): TimedComment? = withContext(Dispatchers.IO) {
        val id = trackId.toULongOrNull() ?: return@withContext null
        val clean = body.trim().takeIf { it.isNotEmpty() } ?: return@withContext null
        val response = accountApi().comment(id, clean, timestampMs)
        // The server accepted the write. Never issue a second POST just because metadata is missing.
        val root = runCatching { JSONObject(response) }.getOrNull()
        val comment = root?.optJSONObject("comment") ?: root
        comment?.let { parseJsonComment(it, trackId) } ?: TimedComment(
            id = "accepted_${System.nanoTime()}", trackId = trackId, author = "", body = clean,
            timestampMs = timestampMs.coerceAtLeast(0L), postedAt = Instant.now(), avatarColor = accentFor(0L),
        )
    }

    override suspend fun getArtistProfile(artistId: String): ArtistSummary? = withContext(Dispatchers.IO) {
        val id = artistId.toLongOrNull()?.takeIf { it > 0 } ?: return@withContext null
        // Only the owner can see some location fields. Never send account headers to the public catalog.
        val ownerId = if (WebMutationClient.hasOfficialSession()) WebMutationClient.officialAccountId else myUserId?.toLong()
        val owner = if (ownerId == id) async {
            runCatching { accountApi().profile(id)?.let { parseJsonArtist(it, isFollowing = false) } }.getOrNull()
        } else null
        val public = runCatching {
            val row = publicCatalog("users/$id") as? JSONObject ?: return@runCatching null
            parseJsonArtist(row, isFollowing = false)?.takeIf { it.id == artistId }
        }.getOrNull()
        val me = owner?.await() ?: return@withContext public
        // The full-width visual lives on the public profile, not the compact /me response.
        me.copy(
            bannerUrl = public?.bannerUrl ?: me.bannerUrl,
            avatarUrl = me.avatarUrl ?: public?.avatarUrl,
            profileUrl = me.profileUrl ?: public?.profileUrl,
            city = me.city ?: public?.city,
            country = me.country ?: public?.country,
            followingsLabel = me.followingsLabel ?: public?.followingsLabel,
            followersLabel = me.followersLabel.ifBlank { public?.followersLabel.orEmpty() },
            isVerified = me.isVerified || public?.isVerified == true,
        )
    }

    override suspend fun getProfilePosts(): ProfilePosts = withContext(Dispatchers.IO) {
        WebMutationClient.hydrateSession()
        if (WebMutationClient.hasOfficialSession()) {
            try {
                return@withContext pairedPlaylists.profilePosts()
            } catch (e: SoundCloudStatusException) {
                if (e.status !in listOf(400, 401, 403, 404, 405)) throw e
            } catch (_: JSONException) {
                // Older responses do not separate track posts from reposts.
            }
        }
        val account = accountApi()
        fun tracks(rows: List<JSONObject>) = rows.mapNotNull {
            parseJsonTrack(it, allowPreviews = true, keepUnavailable = true)
        }.distinctBy { it.id }
        val uploads = async { tracks(account.uploads()) }
        val reposts = tracks(account.reposts())
        ProfilePosts(uploads.await(), reposts)
    }

    override suspend fun getProfileConnections(kind: ProfileConnections): List<ArtistSummary> = withContext(Dispatchers.IO) {
        val account = accountApi()
        val following = kind == ProfileConnections.FOLLOWING
        val users = if (following) account.followings() else account.followers()
        users.mapNotNull { parseJsonArtist(it, isFollowing = following) }.distinctBy { it.id }
    }

    override suspend fun getArtistTracks(artistId: String): List<Track> = withContext(Dispatchers.IO) {
        val id = artistId.toULongOrNull() ?: return@withContext emptyList()
        ensureClientIdSeeded()
        ensureSession()
        runCatching {
            client.userTracks(id, 50u).map(FfiTrack::toUi)
        }.getOrDefault(emptyList())
    }

    override suspend fun getArtistPlaylists(artistId: String): List<Playlist> = withContext(Dispatchers.IO) {
        val id = artistId.toULongOrNull() ?: return@withContext emptyList()
        ensureClientIdSeeded()
        ensureSession()
        runCatching {
            client.userPlaylists(id, 50u).map(FfiPlaylist::toUi)
        }.getOrDefault(emptyList())
    }

    override suspend fun setFollowing(artistId: String, following: Boolean): Boolean = withContext(Dispatchers.IO) {
        accountApi().follow(artistId, following)
        following
    }

    override suspend fun search(query: String): SearchResults {
        if (query.isBlank()) return SearchResults(emptyList(), emptyList(), emptyList())
        if (looksLikeLink(query)) {
            WebMutationClient.hydrateSession()
            val account = WebMutationClient.pairedStreams
            val track = resolveTrackLink(
                query,
                resolve = { link ->
                    ensureClientIdSeeded()
                    ensureSession()
                    client.resolve(link, null).also { persistClientId() }
                },
                accountTrack = if (account != null) pairedPlaylists::mobileTrack else null,
            )
            if (account !== WebMutationClient.pairedStreams) throw CancellationException("Search session changed")
            return SearchResults(
                listOfNotNull(track), emptyList(), emptyList(),
                accountTrackAccess = account != null,
            )
        }
        ensureClientIdSeeded()
        ensureSession()
        val result = client.search(query.trim(), 30u)
        persistClientId()
        return SearchResults(
            tracks = result.tracks.map(FfiTrack::toUi),
            artists = result.users.map(FfiUser::toUiArtist),
            playlists = result.playlists.map(FfiPlaylist::toUi),
        )
    }

    override suspend fun setLiked(trackId: String, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val id = requireNotNull(trackId.toULongOrNull()) { "Некорректный ID трека" }
        val body = """{"likes":[{"target_urn":"soundcloud:tracks:$id"}]}"""
        webMutation(
            "POST",
            if (liked) "/likes/tracks/create" else "/likes/tracks/delete",
            body,
        )
        liked
    }

    override suspend fun getRepostedTrackIds(): Set<String>? = withContext(Dispatchers.IO) {
        WebMutationClient.hydrateSession()
        if (!loggedIn && !WebMutationClient.hasOfficialSession()) return@withContext null
        accountApi().repostIds()
    }

    override suspend fun setReposted(trackId: String, reposted: Boolean): Boolean = withContext(Dispatchers.IO) {
        val id = requireNotNull(trackId.toULongOrNull()) { "Некорректный ID трека" }
        accountApi().repost(id, reposted)
        reposted
    }

    private suspend fun mobileRequest(method: String, path: String, body: String?): WebMutationClient.Result {
        WebMutationClient.hydrateSession()
        if (WebMutationClient.hasOfficialSession()) return WebMutationClient.requestOfficial(method, path, body)
        if (!loggedIn) throw IllegalStateException("нужен вход в аккаунт")
        val session = client.sessionInfo()
        val token = session?.accessToken
            ?: throw IllegalStateException("нет активной сессии")
        val clientId = runCatching { client.clientId() }.getOrDefault(WebMutationClient.CLIENT_ID)
        return WebMutationClient.request(method, path, body, clientId, token, session.refreshToken)
    }

    private suspend fun webMutation(method: String, path: String, body: String? = null) {
        val result = mobileRequest(method, path, body)
        if (!result.ok) {
            throw SoundCloudStatusException(
                result.status, result.status == 403 && result.body.contains("captcha", ignoreCase = true),
            )
        }
    }

    override suspend fun getPreviewUrl(trackId: String): String? = withContext(Dispatchers.IO) {
        val id = trackId.toLongOrNull()?.takeIf { it > 0 } ?: return@withContext null
        WebMutationClient.hydrateSession()
        if (!WebMutationClient.hasOfficialSession()) return@withContext null
        resolveMobileMediaUrl(pairedPlaylists.previewPaths(id), fetch = WebMutationClient::mediaUrl)
    }

    override suspend fun getStreamUrl(trackId: String): String? = withContext(Dispatchers.IO) {
        val dir = downloadDir
        if (dir != null) {
            val local = manifestMutex.withLock {
                readManifestLocked(dir).firstOrNull { it.optString("trackId") == trackId }
                    ?.optString("path")
                    ?.let(::File)
            }
            if (local != null && local.isFile && local.length() > 0L) {
                if (BuildConfig.DEBUG) {
                    android.util.Log.i("SoundWave", "stream for $trackId: local ${local.name}")
                }
                return@withContext runCatching { Uri.fromFile(local).toString() }.getOrElse { local.toURI().toString() }
            }
        }
        val id = trackId.toLongOrNull()?.takeIf { it > 0 } ?: return@withContext null
        WebMutationClient.hydrateSession()
        val preference = quality
        val account = WebMutationClient.pairedStreams
        val streams = account ?: webStreams
        fun checkSession() {
            if (streams !== (WebMutationClient.pairedStreams ?: webStreams)) {
                throw CancellationException("Playback session changed")
            }
        }
        val url = streams.resolve(
            id.toULong(),
            quality = preference,
            web = {
                ensureClientIdSeeded()
                val kind = if (preference == StreamQuality.DATA_SAVER) "data_saver" else "playback"
                client.streamUrl(id.toULong(), kind, null).url
            },
            account = if (account == null) null else suspend {
                checkSession()
                pairedPlaylists.fullStreamUrl(id, preference) { path ->
                    checkSession()
                    WebMutationClient.mediaUrl(path, null, preference)
                }
            },
        )
        checkSession()
        url
    }

    override suspend fun getAlternateStreamUrl(
        trackId: String,
        failedUrl: String,
        isPreview: Boolean,
    ): String? = withContext(Dispatchers.IO) {
        val id = trackId.toLongOrNull()?.takeIf { it > 0 } ?: return@withContext null
        WebMutationClient.hydrateSession()
        val preference = quality
        val account = WebMutationClient.pairedStreams
        if (!isPreview) (account ?: webStreams).invalidate(id.toULong(), failedUrl, preference)
        if (account == null) return@withContext null
        fun checkSession() {
            if (account !== WebMutationClient.pairedStreams) throw CancellationException("Playback session changed")
        }
        val fetch: suspend (String) -> String? = { path ->
            checkSession()
            WebMutationClient.mediaUrl(path, failedUrl, preference)
        }
        val url = if (isPreview) {
            resolveMobileMediaUrl(pairedPlaylists.previewPaths(id), fetch = fetch)
        } else {
            pairedPlaylists.fullStreamUrl(id, preference, fetch)
        }
        checkSession()
        if (!isPreview && url != null) account.rememberAlternate(id.toULong(), url, preference)
        url
    }

    override suspend fun prefetchStreamUrl(trackId: String) {
        try {
            getStreamUrl(trackId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Foreground playback reports the error if it persists.
        }
    }

    override fun close() {
        if (clientLazy.isInitialized()) client.close()
    }

    companion object {
        private const val MANIFEST_NAME = ".downloads.json"
        private const val CACHE_PREFS = "sc_cache"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CLIENT_ID_AT = "client_id_at"
        private const val CLIENT_ID_TTL_MS = 6L * 60L * 60L * 1000L
        private const val HOME_CACHE_FILE = "home_cache.json"
        private const val HOME_DISK_TTL_MS = 24L * 60L * 60L * 1000L
        private const val STALE_PART_MS = 5L * 60L * 1000L
        private const val HOME_TTL_MS = 60_000L

        private val GENRES = listOf(
            GenreTile("g1", "Electronic", "Electronic", "UKG · House · Bass", Color(0xFFFF5500)),
            GenreTile("g2", "Phonk", "Phonk", "Drift · Memphis · 808", Color(0xFFEF4444)),
            GenreTile("g3", "Techno", "Techno", "Live Sets · Hypnotic", Color(0xFF38BDF8)),
            GenreTile("g4", "Hip-Hop", "Hip-Hop", "Underground · Trap", Color(0xFFF59E0B)),
            GenreTile("g5", "Breakcore", "Breakcore", "Jungle · Amen · DnB", Color(0xFFF43F5E)),
            GenreTile("g6", "Ambient", "Ambient", "Tape · Synth · Focus", Color(0xFF34D399)),
            GenreTile("g7", "Drum & Bass", "Drum & Bass", "Liquid · Dubplates", Color(0xFF818CF8)),
            GenreTile("g8", "Lo-Fi", "Lo-Fi", "Cassette · 3AM Beats", Color(0xFFC084FC)),
        )
    }
}

// ------------------------------------------------------------------ mapping

private const val LONG_SET_MS = 20 * 60_000L

internal fun parseSocialIds(page: Any, kind: String): Set<String> {
    val rows = (page as? JSONObject)?.getJSONArray("collection") ?: page as JSONArray
    return buildSet {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            // Likes can wrap a track. The wrapper's ID is not a track ID.
            val entity = if (kind == "tracks" && row.has("track")) row.optJSONObject("track") ?: continue else row
            if (entity.text("kind") != kind.dropLast(1)) continue
            entity.entityId(kind)?.let { add(it.toString()) }
        }
    }
}

internal fun parseAccountFeed(page: JSONObject): List<FeedItem> {
    val collection = page.getJSONArray("collection")
    return buildList {
        for (i in 0 until collection.length()) {
            val entry = collection.optJSONObject(i) ?: continue
            val type = entry.optString("type").lowercase()
            if (type.startsWith("playlist")) continue
            val trackObj = entry.optJSONObject("track")
                ?: entry.optJSONObject("origin")
                ?: entry.optJSONObject("playable")
                ?: if (entry.optString("kind") == "track") entry else null
            if (trackObj == null) continue
            val uiTrack = parseJsonTrack(trackObj) ?: continue
            // Only explicit like events identify a liker. Never use track.user (the uploader).
            val likerId = if (type == "track-like" || type == "track-favorite") {
                when {
                    entry.has("liker") -> entry.text("liker")?.userUrnId()
                        ?: entry.optJSONObject("liker")?.entityId("users")?.toString()
                    trackObj !== entry -> entry.optJSONObject("user")?.entityId("users")?.toString()
                    else -> null
                }
            } else null
            // /me/feed returns reposter as a user URN, not a nested user. Keep
            // the repost even if the corresponding following hasn't loaded yet.
            val isRepost = type.contains("repost")
            val actor = if (isRepost) entry.optJSONObject("reposter") ?: entry.optJSONObject("user") else null
            val reposter = if (isRepost) actor?.text("username").orEmpty() else null
            val reposterId = if (isRepost) entry.text("reposter")?.userUrnId()
                ?: actor?.entityId("users")?.toString() else null
            val createdAt = entry.text("created_at") ?: trackObj.text("created_at").takeUnless { isRepost }
            val caption = trackObj.text("description")?.replace(Regex("\\s+"), " ")?.take(140)
            add(
                FeedItem(
                    id = "stream_${uiTrack.id}_$i",
                    trackId = uiTrack.id,
                    repostedBy = reposter,
                    reposterId = reposterId,
                    likerId = likerId,
                    reposterAvatarUrl = actor?.imageUrl("avatar_url"),
                    postedAt = parseInstant(createdAt),
                    caption = caption,
                    isLongSet = uiTrack.durationMs >= LONG_SET_MS,
                    track = uiTrack,
                ),
            )
        }
    }
}

private val BITRATE_REGEX = Regex("(\\d{2,3})k")
private val SLUG_REGEX = Regex("[^a-z0-9]+")

internal suspend fun resolveMobileMediaUrl(
    paths: List<String>,
    hasProtectedAudio: Boolean = false,
    fetch: suspend (String) -> String?,
): String? {
    var networkError: IOException? = null
    var missing = 0
    for ((index, path) in paths.withIndex()) {
        currentCoroutineContext().ensureActive()
        try {
            fetch(path)?.let { return it }
        } catch (e: SoundCloudStatusException) {
            if (e.status !in listOf(404, 410)) throw e
            if (e.status == 404) missing++
            if (index == paths.lastIndex) {
                networkError?.let { throw it }
                // A missing file by itself says nothing about the listener's region.
                // Only suggest a possible restriction when every advertised open
                // rendition is missing and protected alternatives were also listed.
                if (hasProtectedAudio && missing == paths.size && paths.any { it.startsWith("/media/") }) {
                    throw StreamUnavailableException(TrackRestriction.POSSIBLE_REGION)
                }
                throw e
            }
        } catch (e: IOException) {
            networkError = e
        }
    }
    networkError?.let { throw it }
    return null
}

private fun JSONObject.soundCloudUser(): JSONObject? =
    optJSONObject("user") ?: optJSONObject("_embedded")?.optJSONObject("user")

private fun JSONObject.imageUrl(field: String): String? {
    fun read(key: String) = optString(key).trim().takeUnless { it.isEmpty() || it == "null" }
    return (read(field) ?: read("${field}_template"))?.replace("{size}", "large")
}

internal fun JSONObject.trackRestriction(): TrackRestriction? = when {
    optBoolean("geo_blocked") || optString("policy").equals("GEO_BLOCKED", true) ||
        optString("blocked_reason").trim().uppercase() in setOf("GEO_BLOCKED", "COUNTRY", "REGION") ->
        TrackRestriction.REGION
    optBoolean("blocked") || optString("policy").equals("BLOCK", true) ||
        optString("access").equals("blocked", true) -> TrackRestriction.BLOCKED
    optBoolean("snipped") || optString("policy").equals("SNIP", true) ||
        optString("access").equals("preview", true) -> TrackRestriction.PREVIEW_ONLY
    !optBoolean("streamable", true) -> TrackRestriction.BLOCKED
    else -> null
}

/** Preserve the position in a collection, not a localized title in the catalog or cache. */
internal fun missingTrack(id: Long, liked: Boolean) = Track(
    id = id.toString(), title = "", artist = "", artistHandle = "", genre = "SoundCloud",
    durationMs = 0L, playsCount = 0L, likesCount = 0L, commentsCount = 0, isLiked = liked,
    restriction = TrackRestriction.MISSING, artworkPalette = paletteFor(id, ""),
    waveform = emptyList(), audioFormat = AudioFormatInfo(codec = "AAC", bitrateKbps = 160), uploadedAt = null,
)

internal fun parseJsonTrack(
    obj: JSONObject,
    forceLiked: Boolean = false,
    allowPreviews: Boolean = false,
    keepUnavailable: Boolean = false,
): Track? {
    val id = obj.trackId() ?: return null
    val title = obj.text("title") ?: return null
    var restriction = obj.trackRestriction()
    val preview = restriction == TrackRestriction.PREVIEW_ONLY && allowPreviews && obj.previewPaths().isNotEmpty()
    if (preview) restriction = null
    if (restriction != null && !keepUnavailable) return null
    val media = obj.optJSONObject("media")?.optJSONArray("transcodings")
    var codec = "AAC"
    var bitrate = 160
    if (media != null && media.length() > 0) {
        var playable = false
        for (i in 0 until media.length()) {
            val tr = media.optJSONObject(i) ?: continue
            val proto = tr.optJSONObject("format")?.optString("protocol").orEmpty()
            if (tr.optBoolean("snipped", false) != preview || proto.startsWith("ctr-") ||
                proto.startsWith("cbc-") || proto == "encrypted-hls"
            ) continue
            val preset = tr.optString("preset")
            if (!playable || tr.optString("quality") == "hq") {
                playable = true
                codec = when {
                    preset.contains("aac", true) -> "AAC"
                    preset.contains("opus", true) -> "OPUS"
                    preset.contains("mp3", true) -> "MP3"
                    else -> codec
                }
                BITRATE_REGEX.find(preset)?.groupValues?.get(1)?.toIntOrNull()?.let { bitrate = it }
            }
        }
        // A separate stream collection can offer plain AAC HLS even when the
        // advertised individual renditions are not supported by this player.
        if (!playable && obj.allowedStreamPaths().isEmpty()) {
            if (!keepUnavailable) return null
            if (restriction == null) restriction = TrackRestriction.UNSUPPORTED
        }
    }
    val user = obj.soundCloudUser()
    val stats = obj.optJSONObject("_embedded")?.optJSONObject("stats") ?: obj
    val artist = user?.text("username").orEmpty()
    val artistId = user?.entityId("users")?.toString()
    val handleSlug = user?.text("permalink")
        ?: user?.text("permalink_url")?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: artist.takeIf { it.isNotBlank() }?.let(::slug)
    val avatarUrl = user?.imageUrl("avatar_url")
    val artworkUrl = obj.imageUrl("artwork_url") ?: avatarUrl
    val tags = obj.text("tag_list").orEmpty()
        .split(' ')
        .map { it.trim().trim('"') }
        .filter { it.isNotEmpty() }
    return Track(
        id = id.toString(),
        title = title,
        artist = artist,
        artistHandle = handleSlug?.let { "@$it" }.orEmpty(),
        artistId = artistId,
        artistAvatarUrl = avatarUrl,
        isVerifiedArtist = user?.optBoolean("verified", false) ?: false,
        genre = obj.text("genre") ?: "SoundCloud",
        durationMs = if (preview) obj.optLong("snip_duration", obj.optLong("duration")).coerceAtLeast(0L)
            else obj.optLong("duration", obj.optLong("full_duration", 0L)).coerceAtLeast(0L),
        isPreview = preview,
        restriction = restriction,
        playsCount = stats.optLong("playback_count", 0L),
        likesCount = stats.optLong("likes_count", stats.optLong("favoritings_count", 0L)),
        commentsCount = stats.optInt("comments_count", obj.optInt("comment_count", 0)),
        isLiked = forceLiked || obj.optBoolean("user_favorite", false),
        isReposted = obj.optBoolean("user_reposted", false),
        artworkUrl = artworkUrl,
        artworkPalette = paletteFor(id, title),
        waveform = waveformFor(id),
        audioFormat = AudioFormatInfo(codec = codec, bitrateKbps = bitrate),
        uploadedAt = parseInstant(obj.optString("created_at")),
        tags = tags,
        permalinkUrl = obj.text("permalink_url"),
    )
}

internal fun parseJsonComment(obj: JSONObject, trackId: String): TimedComment? {
    if (!obj.isNull("track_urn") && obj.optString("track_urn") != "soundcloud:tracks:$trackId") return null
    val id = obj.entityId("comments")?.toString() ?: "srv_${System.nanoTime()}"
    val body = obj.text("body") ?: return null
    val user = obj.soundCloudUser()
    val author = user?.text("username") ?: "SoundCloud"
    return TimedComment(
        id = id,
        trackId = trackId,
        author = author,
        body = body,
        timestampMs = if (obj.isNull("timestamp")) -1L else obj.optLong("timestamp", -1L),
        postedAt = parseInstant(obj.optString("created_at")),
        avatarColor = accentFor(author.hashCode().toLong()),
        authorAvatarUrl = user?.imageUrl("avatar_url"),
    )
}

/** Never write back the filtered list of playable tracks. A stub with just an ID is still a member. */
internal fun completePlaylistIds(obj: JSONObject, expectedId: ULong): List<ULong>? {
    if (obj.playlistId()?.toULongOrNull() != expectedId) return null
    val tracks = obj.optJSONArray("tracks") ?: return null
    if (tracks.length() != obj.optString("track_count").toIntOrNull()) return null
    return List(tracks.length()) { index ->
        val item = tracks.optJSONObject(index) ?: return null
        item.trackId()?.toULong() ?: return null
    }
}

internal fun parseJsonPlaylist(obj: JSONObject, allowPreviews: Boolean = false): Playlist? {
    val id = obj.playlistId() ?: return null
    val title = obj.text("title").orEmpty()
    val curator = obj.soundCloudUser()?.text("username") ?: "SoundCloud"
    val tracksArray = obj.optJSONArray("tracks")
    val tracks = buildList {
        if (tracksArray != null) {
            for (i in 0 until tracksArray.length()) {
                tracksArray.optJSONObject(i)?.let { parseJsonTrack(it, allowPreviews = allowPreviews) }?.let(::add)
            }
        }
    }
    val trackCount = obj.optInt("track_count", tracksArray?.length() ?: 0)
    val artworkUrl = obj.imageUrl("artwork_url")
        ?: tracksArray?.let { items ->
            (0 until items.length()).firstNotNullOfOrNull { items.optJSONObject(it)?.imageUrl("artwork_url") }
        }
        ?: tracks.firstNotNullOfOrNull { it.artworkUrl }
        ?: obj.soundCloudUser()?.imageUrl("avatar_url")
    return Playlist(
        id = id,
        title = title,
        reportedTrackCount = trackCount,
        curator = curator,
        trackIds = tracks.map { it.id },
        artworkPalette = paletteFor(id.toLongOrNull() ?: id.hashCode().toLong(), title),
        artworkUrl = artworkUrl,
        isStation = obj.optString("feature_name").endsWith("-stations"),
        isPersonalized = obj.optString("feature_name") == "personalized-tracks",
        canEdit = id.toULongOrNull() != null,
        tracks = tracks,
        isPartial = trackCount > tracks.size,
    )
}

private fun JSONObject.profileBanner(): String? {
    val container = optJSONObject("visuals") ?: return null
    if (!container.optBoolean("enabled", true)) return null
    val entries = container.optJSONArray("visuals") ?: return null
    for (i in 0 until entries.length()) {
        val entry = entries.optJSONObject(i) ?: continue
        val raw = entry.text("visual_url") ?: entry.text("visual_url_template") ?: continue
        val url = raw.replace("{size}", "original").toHttpUrlOrNull() ?: continue
        if (url.isHttps && url.host.endsWith(".sndcdn.com") && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty()
        ) return url.toString()
    }
    return null
}

internal fun parseJsonArtist(obj: JSONObject, isFollowing: Boolean): ArtistSummary? {
    val id = obj.entityId("users") ?: return null
    val name = obj.text("username") ?: obj.text("full_name") ?: "SoundCloud"
    val permalink = (obj.text("permalink") ?: obj.text("permalink_url")?.trimEnd('/')?.substringAfterLast('/'))
        ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }
    val location = obj.optJSONObject("location")
    val country = obj.sessionValue("country") ?: obj.sessionValue("country_code")
        ?: location?.sessionValue("country") ?: location?.sessionValue("country_code")
    return ArtistSummary(
        id = id.toString(),
        name = name,
        handle = "@${permalink ?: slug(name)}",
        profileUrl = permalink?.let { "https://soundcloud.com/$it" },
        followersLabel = obj.optLong("followers_count", -1L).takeIf { it >= 0 }?.let(::formatCompactCount).orEmpty(),
        isVerified = obj.optBoolean("verified", false),
        accent = accentFor(id),
        isFollowing = isFollowing,
        city = obj.sessionValue("city") ?: location?.sessionValue("city") ?: obj.sessionValue("location"),
        country = if (country?.matches(Regex("[A-Za-z]{2}")) == true) Locale.Builder().setRegion(country.uppercase(Locale.ROOT))
            .build().getDisplayCountry(Locale.ENGLISH) else country,
        description = obj.sessionValue("description"),
        trackCount = obj.optInt("track_count", 0),
        avatarUrl = obj.imageUrl("avatar_url"),
        bannerUrl = obj.profileBanner(),
        followingsLabel = obj.optLong("followings_count", -1L).takeIf { it >= 0 }?.let(::formatCompactCount),
    )
}

internal fun encodeCachedTracks(tracks: List<Track>): JSONArray {
    val array = JSONArray()
    for (t in tracks) {
        array.put(
            JSONObject()
                .put("id", t.id)
                .put("rawMetadata", true)
                .put("title", t.title)
                .put("artist", t.artist)
                .put("artistHandle", t.artistHandle)
                .put("artistId", t.artistId ?: "")
                .put("artistAvatarUrl", t.artistAvatarUrl ?: "")
                .put("verified", t.isVerifiedArtist)
                .put("genre", t.genre)
                .put("durationMs", t.durationMs)
                .put("isPreview", t.isPreview)
                .put("restriction", t.restriction?.name)
                .put("plays", t.playsCount)
                .put("likes", t.likesCount)
                .put("comments", t.commentsCount)
                .put("isLiked", t.isLiked)
                .put("artworkUrl", t.artworkUrl ?: "")
                .put("codec", t.audioFormat.codec)
                .put("bitrate", t.audioFormat.bitrateKbps)
                .put("uploadedAt", t.uploadedAt?.toString())
                .put("tags", JSONArray(t.tags))
                .put("permalinkUrl", t.permalinkUrl ?: ""),
        )
    }
    return array
}

internal fun parseCachedTracks(array: JSONArray?): List<Track> {
    if (array == null) return emptyList()
    return buildList(array.length()) {
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val restriction = TrackRestriction.entries.firstOrNull { it.name == obj.optString("restriction") }
            // v1.2.0 synthesized these strings. Don't translate real titles or artists in newer caches.
            val legacy = !obj.optBoolean("rawMetadata")
            val missing = legacy && restriction == TrackRestriction.MISSING && obj.optString("title") == "Недоступный трек"
            val title = if (missing) "" else obj.text("title").orEmpty()
            val artist = obj.text("artist").orEmpty()
            val unknown = legacy && artist == "Unknown" && obj.text("artistId") == null &&
                obj.optString("artistHandle") in setOf("", "@unknown", "@soundcloud")
            val seed = id.toLongOrNull() ?: title.hashCode().toLong()
            val tagsJson = obj.optJSONArray("tags")
            val tags = buildList {
                if (tagsJson != null) {
                    for (j in 0 until tagsJson.length()) {
                        tagsJson.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            add(
                Track(
                    id = id,
                    title = title,
                    artist = if (missing || unknown) "" else artist,
                    artistHandle = if (missing || unknown) "" else obj.text("artistHandle").orEmpty(),
                    artistId = obj.optString("artistId").takeIf { it.isNotBlank() },
                    artistAvatarUrl = obj.imageUrl("artistAvatarUrl"),
                    isVerifiedArtist = obj.optBoolean("verified", false),
                    genre = obj.text("genre") ?: "SoundCloud",
                    durationMs = obj.optLong("durationMs", 0L),
                    isPreview = obj.optBoolean("isPreview"),
                    restriction = restriction,
                    playsCount = obj.optLong("plays", 0L),
                    likesCount = obj.optLong("likes", 0L),
                    commentsCount = obj.optInt("comments", 0),
                    isLiked = obj.optBoolean("isLiked", false),
                    artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() },
                    artworkPalette = paletteFor(seed, title),
                    waveform = waveformFor(seed),
                    audioFormat = AudioFormatInfo(
                        codec = obj.optString("codec").ifBlank { "AAC" },
                        bitrateKbps = obj.optInt("bitrate", 160),
                    ),
                    uploadedAt = parseInstant(obj.optString("uploadedAt")),
                    tags = tags,
                    permalinkUrl = obj.optString("permalinkUrl").takeIf { it.isNotBlank() },
                ),
            )
        }
    }
}

// The native binding uses "Unknown" only when the user object is absent.
private val FfiTrack.artistName: String get() = if (artistId == null && artist == "Unknown") "" else artist

internal fun FfiTrack.toUi(): Track {
    val seed = id.toLong()
    return Track(
        id = id.toString(),
        title = title,
        artist = artistName,
        artistHandle = artistHandle?.let { "@$it" } ?: artistName.takeIf { it.isNotBlank() }?.let { "@${slug(it)}" }.orEmpty(),
        artistId = artistId?.toString(),
        artistAvatarUrl = artistAvatarUrl?.takeIf { it.isNotBlank() },
        isVerifiedArtist = artistVerified,
        genre = genre?.takeIf { it.isNotBlank() } ?: "SoundCloud",
        durationMs = durationMs.toLong(),
        playsCount = playbackCount.toLong(),
        likesCount = likesCount.toLong(),
        commentsCount = commentsCount.toInt(),
        isLiked = isLiked,
        isReposted = isReposted,
        artworkUrl = artworkUrl?.takeIf { it.isNotBlank() } ?: artistAvatarUrl?.takeIf { it.isNotBlank() },
        artworkPalette = paletteFor(seed, title),
        waveform = waveformFor(seed),
        audioFormat = audioFormat(transcodings),
        uploadedAt = parseInstant(createdAt),
        tags = tags,
        permalinkUrl = permalinkUrl?.takeIf { it.isNotBlank() },
    )
}

private fun FfiComment.toUi(trackId: String = ""): TimedComment = TimedComment(
    id = id.toString(),
    trackId = trackId,
    author = if (author.isBlank() || (authorId == null && author == "Unknown")) "SoundCloud" else author,
    body = body,
    timestampMs = timestampMs.toLong(),
    postedAt = parseInstant(createdAt),
    avatarColor = accentFor(author.hashCode().toLong()),
    authorAvatarUrl = authorAvatarUrl?.takeIf { it.isNotBlank() },
)

private fun FfiPlaylist.toUi(): Playlist {
    val mappedTracks = tracks.map { it.toUi() }
    return Playlist(
        id = id.toString(),
        title = title,
        reportedTrackCount = trackCount.toInt(),
        curator = user?.username ?: "SoundCloud",
        trackIds = mappedTracks.map { it.id },
        artworkPalette = paletteFor(id.toLong(), title),
        artworkUrl = artworkUrl?.takeIf { it.isNotBlank() }
            ?: mappedTracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
        isStation = false,
        tracks = mappedTracks,
        isPartial = trackCount > mappedTracks.size.toULong(),
    )
}

private fun FfiUser.toUiArtist(isFollowing: Boolean = false): ArtistSummary = ArtistSummary(
    id = id.toString(),
    name = fullName?.takeIf { it.isNotBlank() } ?: username,
    handle = "@" + (permalinkUrl?.trimEnd('/')?.substringAfterLast('/') ?: slug(username)),
    followersLabel = formatCompactCount(followersCount.toLong()),
    isVerified = verified,
    accent = accentFor(id.toLong()),
    isFollowing = isFollowing,
    city = city,
    followingsLabel = formatCompactCount(followingsCount.toLong()),
    trackCount = trackCount.toInt(),
    avatarUrl = avatarUrl?.takeIf { it.isNotBlank() },
)

// ------------------------------------------------------------------ visuals

private fun paletteFor(seed: Long, title: String): ArtworkPalette {
    val hue = ((seed * 37L) % 360L + 360L) % 360L
    val primary = Color.hsv(hue.toFloat(), 0.58f, 0.82f)
    val secondary = Color.hsv(((hue + 42L) % 360L).toFloat(), 0.52f, 0.42f)
    val accent = Color.hsv(((hue + 190L) % 360L).toFloat(), 0.70f, 0.95f)
    return ArtworkPalette(
        primary = primary,
        secondary = secondary,
        accent = accent,
        pattern = ArtworkPattern.entries[(seed.toInt() and 0x7fffffff) % ArtworkPattern.entries.size],
        glyph = title.trim().firstOrNull()?.uppercase() ?: "♪",
    )
}

private fun accentFor(seed: Long): Color {
    val hue = ((seed * 53L) % 360L + 360L) % 360L
    return Color.hsv(hue.toFloat(), 0.62f, 0.90f)
}

private fun waveformFor(seed: Long, bars: Int = 72): List<Float> {
    var state = seed * 6364136223846793005L + 1442695040888963407L
    return List(bars) { index ->
        state = state * 6364136223846793005L + 1442695040888963407L
        val noise = ((state ushr 33) and 0x7fffffff).toFloat() / 0x7fffffff.toFloat()
        val envelope = 0.55f + 0.45f * sin(index.toFloat() / bars * PI).toFloat()
        val drop = if (index in (bars * 3 / 5)..(bars * 4 / 5)) 0.22f else 0f
        (0.08f + 0.84f * noise * envelope + drop).coerceIn(0.06f, 1f)
    }
}

private fun audioFormat(transcodings: List<uniffi.sc_ffi.FfiTranscoding>): AudioFormatInfo {
    val best = transcodings.firstOrNull { it.quality == "hq" } ?: transcodings.firstOrNull()
    val preset = best?.preset.orEmpty()
    val codec = when {
        preset.contains("aac", true) -> "AAC"
        preset.contains("mp3", true) -> "MP3"
        preset.contains("opus", true) -> "OPUS"
        best?.mimeType?.contains("mpeg", true) == true -> "MP3"
        else -> "AAC"
    }
    val bitrate = BITRATE_REGEX.find(preset)?.groupValues?.get(1)?.toIntOrNull() ?: 160
    return AudioFormatInfo(codec = codec, bitrateKbps = bitrate)
}

// -------------------------------------------------------------------- labels

private val accountDateFormat = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm:ss Z", Locale.ROOT)

private fun parseInstant(raw: String?): Instant? {
    if (raw.isNullOrBlank()) return null
    if (raw.getOrNull(4) == '/') {
        return runCatching { OffsetDateTime.parse(raw, accountDateFormat).toInstant() }.getOrNull()
    }
    return runCatching { Instant.parse(raw) }
        .recoverCatching { OffsetDateTime.parse(raw).toInstant() }
        .getOrNull()
}

private fun slug(value: String): String =
    value.lowercase().replace(SLUG_REGEX, "").ifBlank { "soundcloud" }
