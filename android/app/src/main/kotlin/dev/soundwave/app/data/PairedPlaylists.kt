package dev.soundwave.app.data

import android.util.Log
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.ProfilePosts
import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.domain.TrackRestriction
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private val regularUrn = Regex("soundcloud:playlists:[1-9][0-9]*")
private val systemId = Regex("soundcloud:system-playlists:[A-Za-z0-9._:-]+")
private val previewRoute = Regex("/media/[^/]+/[^/]+/preview/(progressive|hls)")
private val fullRoute = Regex("/media/[^/]+/[^/]+/stream/(progressive|hls)")
internal val fullPolicies = setOf("ALLOW", "MONETIZE", "AD_SUPPORTED")
private val streamParameters = setOf("client_id", "app_version", "app_locale", "format")
private fun HttpUrl.mediaPath() = encodedPath + (encodedQuery?.let { "?$it" } ?: "")

internal class StreamUnavailableException(val reason: TrackRestriction) : Exception(reason.name)

/** Only use formats explicitly returned by the account API, never rewrite a preview into a stream. */
internal fun JSONObject.previewPaths(): List<String> =
    if (trackRestriction() == TrackRestriction.PREVIEW_ONLY) mediaPaths(preview = true) else emptyList()

internal fun JSONObject.allowsFullPlayback(): Boolean {
    if (trackRestriction() != null) return false
    val playable = optString("access").equals("playable", ignoreCase = true)
    if (!isNull("access") && !playable) return false
    return if (isNull("policy")) playable else optString("policy").uppercase() in fullPolicies
}

internal fun JSONObject.allowedStreamPaths(quality: StreamQuality = StreamQuality.BEST): List<String> {
    val id = trackId() ?: return emptyList()
    if (!allowsFullPlayback()) return emptyList()
    val formats = mediaPaths(preview = false, quality = quality)
    // Some responses also advertise a track-level stream. Only follow the exact
    // account endpoint supplied for this track, after trying individual formats.
    val stream = optString("stream_url").toHttpUrlOrNull() ?: return formats
    val segments = listOf("tracks", "soundcloud:tracks:$id", "streams")
    if (!stream.isHttps || stream.host != "api-mobile.soundcloud.com" ||
        stream.port != 443 || stream.username.isNotEmpty() || stream.password.isNotEmpty() ||
        stream.fragment != null || !streamParameters.containsAll(stream.queryParameterNames) ||
        (stream.pathSegments != segments && stream.pathSegments != segments + "https")
    ) return formats
    return formats + stream.mediaPath()
}

private fun JSONObject.mediaPaths(preview: Boolean, quality: StreamQuality = StreamQuality.BEST): List<String> {
    val route = if (preview) previewRoute else fullRoute
    val formats = optJSONObject("media")?.optJSONArray("transcodings") ?: return emptyList()
    return (0 until formats.length()).mapNotNull { i ->
        val item = formats.optJSONObject(i) ?: return@mapNotNull null
        if (item.optBoolean("snipped") != preview) return@mapNotNull null
        val url = item.optString("url").toHttpUrlOrNull() ?: return@mapNotNull null
        if (!url.isHttps || url.host != "api-mobile.soundcloud.com" || url.port != 443 ||
            !route.matches(url.encodedPath) ||
            item.optJSONObject("format")?.optString("protocol") != url.pathSegments.last()
        ) return@mapNotNull null
        // The API can still list MP3 renditions whose media endpoints return 404.
        // Prefer the supplied AAC playlist. Keep other formats as fallbacks.
        val preset = item.optString("preset")
        val priority = when {
            url.pathSegments.last() != "hls" -> 3
            quality == StreamQuality.DATA_SAVER && preset.startsWith("aac_96", ignoreCase = true) -> 0
            quality == StreamQuality.BEST && preset.startsWith("aac_160", ignoreCase = true) -> 0
            preset.startsWith("aac", ignoreCase = true) -> 1
            else -> 2
        }
        priority to url.mediaPath()
    }.sortedBy { it.first }.map { it.second }.distinct()
}

internal fun JSONObject.playlistId(): String? {
    val urn = optString("urn")
    val id = optString("id")
    return when {
        systemId.matches(urn) -> urn
        systemId.matches(id) -> id
        else -> entityId("playlists")?.toString()
    }
}

/** Authenticated reads. Pairing grants mobile access, not necessarily access to the web API. */
internal class PairedPlaylists(
    private val apiV2: suspend (String) -> WebMutationClient.Result,
    private val mobile: suspend (String) -> WebMutationClient.Result,
    private val mobilePost: suspend (String, String) -> WebMutationClient.Result,
) {
    suspend fun library(userId: Long?): List<Playlist> {
        val library = linkedMapOf<String, Playlist>()
        try {
            // Posts and likes contain references, not playlists. Resolve the owner's sets first:
            // a failure reading likes or a later batch must not discard the private playlists.
            val own = loadPostedPlaylists(library)
            val saved = likedUrns("playlists", mobilePost).filterTo(linkedSetOf()) {
                regularUrn.matches(it) || systemId.matches(it)
            }
            loadMetadata(saved - own, library, owned = false)
            return library.values.toList()
        } catch (e: Exception) {
            if (!e.isReadFailure()) throw e
            currentCoroutineContext().ensureActive()
            if (library.isNotEmpty()) {
                Log.w("SoundWave", "Partial playlist library: ${e.javaClass.simpleName}")
                return library.values.toList()
            }
            // Only try the legacy library for an unavailable route/host or invalid response.
            if (e is SoundCloudStatusException && e.status !in listOf(404, 405)) throw e
            return legacyLibrary(userId)
        }
    }

    private fun Exception.isReadFailure() =
        this is SoundCloudStatusException || this is JSONException || this is IOException

    /** The posts index gives order and ownership; /tracks/fetch can return a different order. */
    suspend fun profilePosts(): ProfilePosts {
        val route = "/you/posts_and_reposts/tracks"
        var path = "$route?limit=50"
        val visited = mutableSetOf<String>()
        val uploads = linkedSetOf<Long>()
        val reposts = linkedSetOf<Long>()
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!visited.add(path)) throw JSONException("Repeated posts cursor")
            val page = mobile(path).jsonObject()
            val entries = page.getJSONArray("collection")
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val repost = entry.optJSONObject("track_repost")
                val post = repost ?: entry.optJSONObject("track_post") ?: throw JSONException("Unexpected track post")
                val urn = post.getString("target_urn")
                val id = urn.removePrefix("soundcloud:tracks:").toLongOrNull()
                if (id == null || id <= 0 || urn != "soundcloud:tracks:$id") throw JSONException("Invalid post target")
                if (repost != null) reposts.add(id) else uploads.add(id)
            }
            path = page.nextMobilePath(route) ?: break
        }
        val tracks = loadMobileTracks((uploads + reposts).toList(), mobilePost, forceLiked = false)
            .associateBy { it.id.toLong() }
        return ProfilePosts(uploads.map(tracks::getValue), reposts.map(tracks::getValue))
    }

    private suspend fun loadPostedPlaylists(library: MutableMap<String, Playlist>): Set<String> {
        val urns = linkedSetOf<String>()
        val route = "/you/posts_and_reposts/playlists"
        var path = "$route?limit=50"
        val visited = mutableSetOf<String>()
        while (visited.add(path)) {
            currentCoroutineContext().ensureActive()
            val page = mobile(path).jsonObject()
            val entries = page.getJSONArray("collection")
            val newUrns = linkedSetOf<String>()
            for (i in 0 until entries.length()) {
                // A repost is neither authored by this account nor necessarily saved.
                val post = entries.optJSONObject(i)?.optJSONObject("playlist_post") ?: continue
                val urn = post.playlistUrn() ?: continue
                if (urns.add(urn)) newUrns.add(urn)
            }
            // Resolve this page before a later request can fail or be throttled.
            loadMetadata(newUrns, library, owned = true)
            path = page.nextMobilePath(route) ?: break
        }
        return urns
    }

    private fun JSONObject.playlistUrn(): String? = optString("target_urn").takeIf {
        systemId.matches(it) || regularUrn.matches(it)
    }

    private suspend fun loadMetadata(urns: Set<String>, library: MutableMap<String, Playlist>, owned: Boolean) {
        // Large batches of personalized stations can time out. The response is not ordered.
        for (batch in urns.chunked(10)) {
            currentCoroutineContext().ensureActive()
            val body = JSONObject().put("urns", JSONArray(batch)).toString()
            val entries = mobilePost("/playlists/fetch", body).jsonObject().getJSONArray("collection")
            val byId = (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
                .associateBy { it.playlistId() }
            for (urn in batch) {
                val obj = byId[urn.removePrefix("soundcloud:playlists:")] ?: continue
                if (obj.optBoolean("is_album") || obj.isNull("title")) continue
                val playlist = parseJsonPlaylist(obj) ?: continue
                library.putIfAbsent(playlist.id, playlist.copy(canEdit = owned && playlist.canEdit))
            }
        }
    }

    /** Read the account's order for a Discover system playlist, including restricted slots. */
    suspend fun chartIds(slug: String, limit: Int): List<Long>? {
        val urn = GENRE_PREFIX + slug
        if (limit <= 0 || !systemId.matches(urn)) return null
        val path = "/playlists/$urn"
        val ids = linkedSetOf<Long>()
        try {
            val result = mobile("$path/info")
            val root = result.jsonObject()
            if (root.getJSONObject("playlist").playlistId() != urn) return null
            var page = root.getJSONObject("tracks")
            val visited = mutableSetOf<String>()
            while (true) {
                val rows = page.getJSONArray("collection")
                for (i in 0 until rows.length()) {
                    rows.optJSONObject(i)?.trackId()?.let(ids::add)
                    if (ids.size >= limit) return ids.toList()
                }
                val next = page.nextMobilePath("$path/tracks") ?: break
                if (!visited.add(next)) return null
                currentCoroutineContext().ensureActive()
                page = mobile(next).jsonObject()
            }
        } catch (e: Exception) {
            if (!e.isReadFailure()) throw e
            currentCoroutineContext().ensureActive()
            if (e is SoundCloudStatusException && e.status !in listOf(400, 404, 405, 422) && e.status !in 500..599) throw e
            // Fall back to the full Discover list if a later page failed.
            return null
        }
        return ids.toList().ifEmpty { null }
    }

    suspend fun playlist(id: String): Playlist? {
        val urn = when {
            id.toLongOrNull()?.let { it > 0 } == true -> "soundcloud:playlists:$id"
            systemId.matches(id) -> id
            else -> return null
        }
        val path = "/playlists/$urn"
        val response = mobile("$path/info")
        if (response.status in listOf(404, 405)) return legacyPlaylist(id)
        val root = response.jsonObject()
        val obj = root.getJSONObject("playlist")
        if (obj.playlistId() != id) return null
        val tracks = JSONArray()
        val visited = mutableSetOf<String>()
        obj.put("tracks", tracks)
        try {
            var page = root.getJSONObject("tracks")
            while (true) {
                val entries = page.getJSONArray("collection")
                for (i in 0 until entries.length()) tracks.put(entries.get(i))
                val next = page.nextMobilePath("$path/tracks") ?: break
                if (!visited.add(next)) {
                    if (obj.optInt("track_count", -1) != tracks.length()) throw JSONException("Repeated track cursor")
                    break
                }
                currentCoroutineContext().ensureActive()
                page = mobile(next).jsonObject()
            }
            completeTracks(tracks, ::fetchTracks)
        } catch (e: Exception) {
            if (!e.isReadFailure()) throw e
            currentCoroutineContext().ensureActive()
            // A partial playlist can be retried on the next open. An empty failure must
            // still reach the UI as an error instead of looking like an empty playlist.
            val partial = parseJsonPlaylist(obj, allowPreviews = true)?.takeIf { it.tracks.isNotEmpty() } ?: throw e
            return partial.copy(isPartial = true)
        }
        val playlist = parseJsonPlaylist(obj, allowPreviews = true) ?: return null
        val shortPage = obj.optInt("track_count", tracks.length()) > tracks.length()
        if (shortPage && tracks.length() == 0) throw JSONException("Missing playlist tracks")
        return playlist.copy(isPartial = shortPage, unavailableTrackCount = tracks.length() - playlist.tracks.size)
    }

    private suspend fun fetchTracks(ids: List<Long>) = fetchMobileTracks(ids, mobilePost)

    suspend fun mobileTrack(id: Long): JSONObject? {
        val rows = fetchTracks(listOf(id))
        for (i in 0 until rows.length()) {
            val track = rows.optJSONObject(i) ?: continue
            if (track.trackId() == id) return track
        }
        return null
    }

    suspend fun previewPaths(id: Long): List<String> = mobileTrack(id)?.previewPaths().orEmpty()

    suspend fun fullTrack(id: Long): JSONObject {
        val track = mobileTrack(id) ?: throw StreamUnavailableException(TrackRestriction.MISSING)
        track.trackRestriction()?.let { throw StreamUnavailableException(it) }
        return track
    }

    suspend fun fullStreamUrl(
        id: Long,
        quality: StreamQuality = StreamQuality.BEST,
        fetch: suspend (String) -> String?,
    ): String? {
        val track = fullTrack(id)
        val formats = track.optJSONObject("media")?.optJSONArray("transcodings")
        val hasProtectedAudio = formats != null && (0 until formats.length()).any { i ->
            val item = formats.optJSONObject(i) ?: return@any false
            val protocol = item.optJSONObject("format")?.optString("protocol").orEmpty()
            !item.optBoolean("snipped") && (protocol.startsWith("ctr-") ||
                protocol.startsWith("cbc-") || protocol == "encrypted-hls")
        }
        return resolveMobileMediaUrl(track.allowedStreamPaths(quality), hasProtectedAudio, fetch)
    }

    // Rebuild pagination on the original resource. Never forward a supplied URL, client ID,
    // token or unrelated parameters to the authenticated HTTP client.
    private fun JSONObject.nextMobilePath(route: String): String? {
        val link = optJSONObject("_links")?.optJSONObject("next") ?: return null
        val base = "https://api-mobile.soundcloud.com$route".toHttpUrl()
        val next = base.resolve(link.getString("href")) ?: throw JSONException("Bad playlist link")
        val query = base.newBuilder()
        for (key in listOf("cursor", "offset", "next", "before", "after", "limit")) {
            next.queryParameter(key)?.let { query.addQueryParameter(key, it) }
        }
        val params = query.build().encodedQuery ?: throw JSONException("Missing playlist cursor")
        return "$route?$params"
    }

    private suspend fun legacyLibrary(userId: Long?): List<Playlist> {
        // The library includes both the owner's playlists and saved playlists/stations.
        // Older endpoints only expose the owner's sets through /me/playlists.
        val library = "/me/library/all?limit=50&linked_partitioning=1"
        val first = apiV2(library)
        if (first.ok) {
            val playlists = pages(library, first, apiV2, userId, ownOnly = false)
            if (playlists.isNotEmpty()) return playlists
        } else if (first.status !in listOf(400, 401, 403, 404, 405)) {
            throw SoundCloudStatusException(first.status)
        }
        // Check the account's own sets before reporting an empty library.
        val own = "/me/playlists?limit=50&linked_partitioning=1"
        val response = mobile(own)
        return if (response.status == 404 || response.status == 405) {
            pages(own, apiV2(own), apiV2, userId, ownOnly = true)
        } else {
            pages(own, response, mobile, userId, ownOnly = true)
        }
    }

    private suspend fun pages(
        path: String,
        first: WebMutationClient.Result,
        get: suspend (String) -> WebMutationClient.Result,
        userId: Long?,
        ownOnly: Boolean,
    ): List<Playlist> {
        val playlists = linkedMapOf<String, Playlist>()
        val base = "https://api-v2.soundcloud.com$path".toHttpUrl()
        val visited = mutableSetOf(path)
        var response = first
        while (true) {
            val page = response.json()
            val entries = page.collection()
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                val obj = entry.playlistObject()
                if (obj.optBoolean("is_album") || obj.isNull("title")) continue
                when (obj.optString("kind")) {
                    "", "playlist", "system-playlist", "system_playlist" -> Unit
                    else -> continue
                }
                val playlist = parseJsonPlaylist(obj) ?: continue
                val ownerId = obj.ownerId()
                val mine = when {
                    ownOnly -> true
                    userId != null && ownerId != null -> ownerId == userId
                    else -> entry.optString("type") == "playlist"
                }
                playlists.putIfAbsent(playlist.id, playlist.copy(canEdit = playlist.canEdit && mine))
            }
            if (page !is JSONObject || page.isNull("next_href")) break
            val href = page.optString("next_href").takeIf { it.isNotBlank() } ?: break
            // Never forward an API-supplied host, client_id or token with the next request.
            val next = base.resolve(href) ?: throw JSONException("Invalid playlist pagination")
            val key = listOf("offset", "cursor").firstOrNull { next.queryParameter(it) != null }
                ?: throw JSONException("Missing playlist cursor")
            val query = base.newBuilder().setQueryParameter(key, next.queryParameter(key)).build().encodedQuery
            val nextPath = "${base.encodedPath}?$query"
            if (!visited.add(nextPath)) break
            response = get(nextPath)
        }
        return playlists.values.toList()
    }

    private fun JSONObject.playlistObject(): JSONObject =
        optJSONObject("playlist") ?: optJSONObject("system_playlist") ?: this

    private fun JSONObject.ownerId(): Long? {
        val user = optJSONObject("user")
        return user?.optLong("id")?.takeIf { it > 0 }
            ?: user?.optString("urn")?.substringAfterLast(':')?.toLongOrNull()
            ?: optLong("user_id").takeIf { it > 0 }
    }

    private suspend fun legacyPlaylist(id: String): Playlist? {
        val path = when {
            id.toULongOrNull() != null -> "/playlists/$id"
            systemId.matches(id) -> "/system-playlists/$id"
            else -> return null
        }
        val root = get(path) as? JSONObject ?: return null
        val obj = root.playlistObject()
        if (obj.playlistId() != id) return null
        obj.optJSONArray("tracks")?.let { tracks ->
            completeTracks(tracks) { ids -> get("/tracks?ids=${ids.joinToString(",")}") }
        }
        return parseJsonPlaylist(obj)?.copy(isPartial = false)
    }

    // Long sets contain ID-only slots. Fill them in place, preserving order and duplicates.
    private suspend fun completeTracks(tracks: JSONArray, fetch: suspend (List<Long>) -> Any) {
        val slots = mutableMapOf<Long, MutableList<Int>>()
        for (i in 0 until tracks.length()) {
            val track = tracks.optJSONObject(i) ?: continue
            if (!track.isNull("title") && track.optString("title").isNotBlank()) continue
            if (track.trackRestriction() != null) continue
            val id = track.trackId() ?: continue
            slots.getOrPut(id) { mutableListOf() }.add(i)
        }
        for (ids in slots.keys.chunked(50)) {
            currentCoroutineContext().ensureActive()
            val batch = fetch(ids).collection()
            for (i in 0 until batch.length()) {
                val track = batch.optJSONObject(i) ?: continue
                slots[track.trackId()]?.forEach { index -> tracks.put(index, track) }
            }
        }
    }

    private suspend fun get(path: String): Any {
        val response = apiV2(path)
        return if (response.status in listOf(401, 403, 404, 405)) mobile(path).json() else response.json()
    }

    private fun WebMutationClient.Result.jsonObject(): JSONObject =
        json() as? JSONObject ?: throw JSONException("Invalid playlist response")

    private fun WebMutationClient.Result.json(): Any {
        if (!ok) throw SoundCloudStatusException(status)
        return JSONTokener(body).nextValue()
    }

    private fun Any.collection(): JSONArray = this as? JSONArray
        ?: (this as? JSONObject)?.optJSONArray("collection")
        ?: throw JSONException("Invalid SoundCloud collection")
}
