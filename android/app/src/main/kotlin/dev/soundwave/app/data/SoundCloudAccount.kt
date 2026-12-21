package dev.soundwave.app.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private const val API = "https://api.soundcloud.com"
private const val FOLLOWINGS = "$API/me/followings"
private val accountJson = "application/json; charset=utf-8".toMediaType()

private fun trackUrn(id: ULong): String {
    require(id > 0uL)
    return "soundcloud:tracks:$id"
}

private fun playlistUrl(id: ULong): String {
    require(id > 0uL)
    return "$API/playlists/soundcloud:playlists:$id"
}

internal fun repostRequest(id: ULong, repost: Boolean): Request = Request.Builder()
    .url("$API/reposts/tracks/${trackUrn(id)}")
    .apply {
        if (repost) post(ByteArray(0).toRequestBody(null)) else method("DELETE", null)
    }
    .build()

internal fun commentRequest(id: ULong, text: String, timestampMs: Long): Request {
    require(text.isNotBlank())
    val comment = JSONObject().put("body", text.trim()).put("timestamp", timestampMs.coerceAtLeast(0))
    val payload = JSONObject().put("comment", comment).toString()
    return Request.Builder().url("$API/tracks/${trackUrn(id)}/comments")
        .post(payload.toRequestBody(accountJson)).build()
}

private fun playlistBody(ids: List<ULong>, title: String? = null): String {
    val tracks = JSONArray()
    ids.forEach { tracks.put(JSONObject().put("urn", trackUrn(it))) }
    val playlist = JSONObject().put("tracks", tracks)
    if (title != null) playlist.put("title", title).put("sharing", "private")
    return JSONObject().put("playlist", playlist).toString()
}

/** One account snapshot per operation, including every page and the read before a playlist edit. */
internal class SoundCloudAccount(private val send: suspend (Request) -> String) {
    suspend fun follow(id: String, value: Boolean) { send(followingRequest(id, value)) }
    suspend fun repost(id: ULong, value: Boolean) { send(repostRequest(id, value)) }
    suspend fun comment(id: ULong, body: String, timestampMs: Long) = send(commentRequest(id, body, timestampMs))

    suspend fun comments(id: ULong): List<JSONObject> = collection(
        Request.Builder().url("$API/tracks/${trackUrn(id)}/comments?limit=200&linked_partitioning=true").build(),
        limit = 200,
    )

    suspend fun feed(): JSONObject = JSONObject(send(Request.Builder().url("$API/me/feed?limit=50").build()))

    suspend fun followings(): List<JSONObject> = collection(followingsPage(0))

    suspend fun repostIds(): Set<String> = collection(
        Request.Builder().url("$API/me/reposts/tracks?limit=200&linked_partitioning=true").build(),
    ).mapTo(mutableSetOf()) { (it.trackId() ?: throw JSONException("Missing repost ID")).toString() }

    private suspend fun collection(first: Request, limit: Int = Int.MAX_VALUE): List<JSONObject> {
        val entries = mutableListOf<JSONObject>()
        var request = first
        val visited = mutableSetOf<String>()
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!visited.add(request.url.toString())) throw JSONException("Repeated collection cursor")
            val page = JSONTokener(send(request)).nextValue()
            val items = if (page is JSONArray) page else (page as JSONObject).getJSONArray("collection")
            for (i in 0 until minOf(items.length(), limit - entries.size)) entries.add(items.getJSONObject(i))
            if (entries.size >= limit || page !is JSONObject || page.isNull("next_href") || items.length() == 0) break
            val next = first.url.resolve(page.getString("next_href")) ?: throw JSONException("Invalid collection cursor")
            // Only reuse pagination parameters. Never forward a server-supplied host or credentials.
            if (next.encodedPath != first.url.encodedPath) throw JSONException("Unexpected collection path")
            val url = first.url.newBuilder()
            val key = listOf("cursor", "offset").firstOrNull { !next.queryParameter(it).isNullOrBlank() }
                ?: throw JSONException("Missing collection cursor")
            url.removeAllQueryParameters("offset").setQueryParameter(key, next.queryParameter(key))
            request = first.newBuilder().url(url.build()).build()
        }
        return entries
    }

    suspend fun createPlaylist(title: String, ids: List<ULong>): JSONObject {
        require(title.isNotBlank())
        val request = Request.Builder().url("$API/playlists")
            .post(playlistBody(ids, title.trim()).toRequestBody(accountJson)).build()
        return JSONObject(send(request))
    }

    suspend fun changePlaylist(id: ULong, trackId: ULong, add: Boolean): Boolean {
        val url = playlistUrl(id)
        val read = Request.Builder().url("$url?show_tracks=true&access=playable,preview,blocked").build()
        val ids = completePlaylistIds(JSONObject(send(read)), id) ?: return false
        if ((trackId in ids) == add) return true
        val updated = if (add) ids + trackId else ids.filterNot { it == trackId }
        val put = Request.Builder().url(url).put(playlistBody(updated).toRequestBody(accountJson)).build()
        val result = send(put)
        val confirmed = if (result.isBlank()) null else completePlaylistIds(JSONObject(result), id)
        return (confirmed ?: completePlaylistIds(JSONObject(send(read)), id)) == updated
    }
}

internal fun followingRequest(artistId: String, following: Boolean): Request {
    val id = requireNotNull(artistId.removePrefix("soundcloud:users:").toULongOrNull()?.takeIf { it > 0uL }) {
        "Некорректный ID артиста"
    }
    return Request.Builder()
        .url("$FOLLOWINGS/soundcloud:users:$id")
        .apply {
            if (following) put(ByteArray(0).toRequestBody(null)) else method("DELETE", null)
        }
        .build()
}

internal fun followingsPage(offset: Int): Request = Request.Builder()
    .url("$FOLLOWINGS?limit=200&offset=$offset&linked_partitioning=true")
    .build()
