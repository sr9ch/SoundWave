package dev.soundwave.app.data

import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.format.DateTimeParseException

internal typealias CollectionPost = suspend (String, String) -> WebMutationClient.Result

// A read-only delta against an empty snapshot gives the whole library, not just public likes.
// A cursor is data in the next POST body, never a URL to send the account credentials to.
internal suspend fun likedUrns(kind: String, post: CollectionPost): List<String> {
    val likes = linkedMapOf<String, Long?>()
    val body = JSONObject().put("snapshot", JSONObject().put("likes", JSONObject().put(kind, JSONArray())))
    val visited = mutableSetOf<String>()
    var route = "/you/update_collections/v2"
    while (true) {
        currentCoroutineContext().ensureActive()
        val response = post(route, body.toString())
        if (response.status in listOf(404, 405) && route.endsWith("v2")) {
            route = "/you/update_collections/v3"
            continue
        }
        if (!response.ok) throw SoundCloudStatusException(response.status)
        val page = JSONObject(response.body)
        // An HTTP 200 can still be an incomplete snapshot. Do not wipe a good cache.
        val errors = page.optJSONObject("meta")?.optJSONArray("errors")
        if (errors != null && errors.length() > 0) throw JSONException("Incomplete collection")
        val changes = page.getJSONObject("collections_updates").getJSONObject("likes").getJSONArray(kind)
        for (i in 0 until changes.length()) {
            val change = changes.getJSONObject(i)
            val urn = change.getString("target_urn")
            when (change.getString("action").uppercase()) {
                "ADD" -> likes[urn] = change.likedAt()
                "REMOVE" -> likes.remove(urn)
                else -> throw JSONException("Unknown collection change")
            }
        }
        if (page.isNull("cursor")) break
        val cursors = page.getJSONObject("cursor")
        if (cursors.isNull(kind)) break
        val next = cursors.getJSONObject(kind)
        if (!visited.add(next.toString())) throw JSONException("Repeated collection cursor")
        body.put("cursor", JSONObject().put(kind, next))
    }
    // Never use the track upload date or the order of the metadata response as the like date.
    if (kind != "tracks" || likes.values.any { it == null }) return likes.keys.toList()
    return likes.keys.sortedByDescending(likes::get)
}

private fun JSONObject.likedAt(): Long? {
    val date = optString("created_at").ifBlank { optString("timestamp") }
    if (date.isBlank()) return null
    return date.toLongOrNull() ?: try {
        Instant.parse(date).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}

internal suspend fun fetchMobileTracks(ids: List<Long>, post: CollectionPost): JSONArray {
    val body = JSONObject().put("urns", JSONArray(ids.map { "soundcloud:tracks:$it" }))
    val response = post("/tracks/fetch", body.toString())
    if (!response.ok) throw SoundCloudStatusException(response.status)
    return when (val page = JSONTokener(response.body).nextValue()) {
        is JSONArray -> page
        is JSONObject -> page.getJSONArray("collection")
        else -> throw JSONException("Invalid track collection")
    }
}

internal suspend fun loadCloudLikes(post: CollectionPost): List<Track> {
    val ids = likedUrns("tracks", post).map { urn ->
        urn.takeIf { it.startsWith("soundcloud:tracks:") }?.removePrefix("soundcloud:tracks:")?.toLongOrNull()
            ?.takeIf { it > 0 } ?: throw JSONException("Invalid liked track reference")
    }
    val tracks = ArrayList<Track>(ids.size)
    for (batch in ids.chunked(50)) {
        currentCoroutineContext().ensureActive()
        val metadata = fetchMobileTracks(batch, post)
        val rows = (0 until metadata.length()).mapNotNull { metadata.optJSONObject(it) }.associateBy { it.trackId() }
        // Missing or restricted media still counts as a like. Only the server may remove a like.
        for (id in batch) {
            val row = rows[id]
            val track = row?.let { parseJsonTrack(it, forceLiked = true, allowPreviews = true, keepUnavailable = true) }
            tracks += track ?: parseJsonTrack(JSONObject().put("id", id).put("title", "Недоступный трек"), true)!!
                .copy(artist = "SoundCloud", restriction = TrackRestriction.MISSING)
        }
    }
    return tracks
}
