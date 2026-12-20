package dev.soundwave.app.data

import android.util.Log
import dev.soundwave.app.domain.Playlist
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException

private val regularUrn = Regex("soundcloud:playlists:[1-9][0-9]*")
private val systemId = Regex("soundcloud:system-playlists:[A-Za-z0-9._:-]+")
private val previewRoute = Regex("/media/[^/]+/[^/]+/preview/(progressive|hls)")

/** Only explicit excerpts from the paired mobile API can enter the preview player. */
internal fun JSONObject.previewPaths(): List<String> {
    if (optBoolean("blocked") || optString("policy").equals("BLOCK", true)) return emptyList()
    if (!optBoolean("snipped") && !optString("policy").equals("SNIP", true)) return emptyList()
    val formats = optJSONObject("media")?.optJSONArray("transcodings") ?: return emptyList()
    return (0 until formats.length()).mapNotNull { i ->
        val item = formats.optJSONObject(i)?.takeIf { it.optBoolean("snipped") } ?: return@mapNotNull null
        val url = item.optString("url").toHttpUrlOrNull() ?: return@mapNotNull null
        if (!url.isHttps || url.host != "api-mobile.soundcloud.com" || url.port != 443 ||
            !previewRoute.matches(url.encodedPath) ||
            item.optJSONObject("format")?.optString("protocol") != url.pathSegments.last()
        ) return@mapNotNull null
        url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
    }.distinct().sortedBy { it.substringBefore('?').endsWith("/hls") }
}

internal fun JSONObject.playlistId(): String? {
    val urn = optString("urn")
    val id = optString("id")
    return when {
        systemId.matches(urn) -> urn
        systemId.matches(id) -> id
        else -> (id.removePrefix("soundcloud:playlists:").toLongOrNull()
            ?: urn.removePrefix("soundcloud:playlists:").toLongOrNull())
            ?.takeIf { it > 0 }?.toString()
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
            loadMetadata(savedUrns() - own, library, owned = false)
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

    // A snapshot with no local likes asks for the server's full set of changes. This is a
    // read, not a series of like/unlike mutations. Apply removals before fetching metadata.
    private suspend fun savedUrns(): Set<String> {
        val urns = linkedSetOf<String>()
        val body = JSONObject("""{"snapshot":{"likes":{"playlists":[]}}}""")
        val visited = mutableSetOf<String>()
        var route = "/you/update_collections/v2"
        while (true) {
            currentCoroutineContext().ensureActive()
            val response = mobilePost(route, body.toString())
            if (response.status in listOf(404, 405) && route.endsWith("v2")) {
                route = "/you/update_collections/v3"
                continue
            }
            val page = response.jsonObject()
            val likes = page.getJSONObject("collections_updates").getJSONObject("likes").getJSONArray("playlists")
            for (i in 0 until likes.length()) {
                val change = likes.optJSONObject(i) ?: continue
                val urn = change.playlistUrn() ?: continue
                when (change.optString("action").uppercase()) {
                    "ADD" -> urns.add(urn)
                    "REMOVE" -> urns.remove(urn)
                }
            }
            val next = page.optJSONObject("cursor")?.optJSONObject("playlists") ?: break
            if (!visited.add(next.toString())) break
            body.put("cursor", JSONObject().put("playlists", next))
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
                if (!visited.add(next)) break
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
        return playlist.copy(isPartial = false, unavailableTrackCount = tracks.length() - playlist.tracks.size)
    }

    private suspend fun fetchTracks(ids: List<Long>): Any {
        val urns = ids.map { "soundcloud:tracks:$it" }
        val body = JSONObject().put("urns", JSONArray(urns)).toString()
        return mobilePost("/tracks/fetch", body).json()
    }

    suspend fun previewPaths(id: Long): List<String> {
        val rows = fetchTracks(listOf(id)).collection()
        for (i in 0 until rows.length()) {
            val track = rows.optJSONObject(i) ?: continue
            if (track.trackId() == id) return track.previewPaths()
        }
        return emptyList()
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
            if (track.isRestrictedTrack()) continue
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
