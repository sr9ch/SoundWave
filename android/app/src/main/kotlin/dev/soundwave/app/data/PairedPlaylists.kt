package dev.soundwave.app.data

import dev.soundwave.app.domain.Playlist
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException

private val systemId = Regex("soundcloud:system-playlists:[A-Za-z0-9._:-]+")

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

/** Authenticated reads for pairing sessions. Both transports attach the current account's token. */
internal class PairedPlaylists(
    private val apiV2: suspend (String) -> WebMutationClient.Result,
    private val mobile: suspend (String) -> WebMutationClient.Result,
) {
    suspend fun library(userId: Long?): List<Playlist> {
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
            val next = base.resolve(href) ?: throw IOException("Invalid playlist pagination")
            val key = listOf("offset", "cursor").firstOrNull { next.queryParameter(it) != null }
                ?: throw IOException("Missing playlist cursor")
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

    suspend fun playlist(id: String): Playlist? {
        val path = when {
            id.toULongOrNull() != null -> "/playlists/$id"
            systemId.matches(id) -> "/system-playlists/$id"
            else -> return null
        }
        val root = get(path) as? JSONObject ?: return null
        val obj = root.playlistObject()
        if (obj.playlistId() != id) return null
        obj.optJSONArray("tracks")?.let { completeTracks(it) }
        return parseJsonPlaylist(obj)?.copy(isPartial = false)
    }

    // Long sets contain ID-only slots. Fill them in place, preserving order and duplicates.
    private suspend fun completeTracks(tracks: JSONArray) {
        val slots = mutableMapOf<Long, MutableList<Int>>()
        for (i in 0 until tracks.length()) {
            val track = tracks.optJSONObject(i) ?: continue
            if (!track.isNull("title") && track.optString("title").isNotBlank()) continue
            val id = track.trackId() ?: continue
            slots.getOrPut(id) { mutableListOf() }.add(i)
        }
        for (ids in slots.keys.chunked(50)) {
            val batch = get("/tracks?ids=${ids.joinToString(",")}").collection()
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

    private fun WebMutationClient.Result.json(): Any {
        if (!ok) throw SoundCloudStatusException(status)
        return JSONTokener(body).nextValue()
    }

    private fun Any.collection(): JSONArray = this as? JSONArray
        ?: (this as? JSONObject)?.optJSONArray("collection")
        ?: throw IOException("Invalid SoundCloud collection")
}
