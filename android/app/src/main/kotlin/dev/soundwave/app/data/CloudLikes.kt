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
    val likes = linkedSetOf<String>()
    val changedAt = mutableMapOf<String, Long>()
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
            val add = when (change.getString("action").uppercase()) {
                "ADD" -> true
                "REMOVE" -> false
                else -> throw JSONException("Unknown collection change")
            }
            if (kind == "tracks") {
                // Overlapping pages can contain an older ADD after a REMOVE, or vice versa.
                // Retain the timestamp even when the most recent action removed the track.
                val date = change.likedAt()
                val previous = changedAt[urn]
                if (date != null && previous != null && date < previous) continue
                if (date != null) changedAt[urn] = date else changedAt.remove(urn)
            }
            if (add) likes.add(urn) else likes.remove(urn)
        }
        if (page.isNull("cursor")) break
        val cursors = page.getJSONObject("cursor")
        if (cursors.isNull(kind)) break
        val next = cursors.getJSONObject(kind)
        if (!visited.add(next.toString())) throw JSONException("Repeated collection cursor")
        body.put("cursor", JSONObject().put(kind, next))
    }
    if (changedAt.isEmpty()) return likes.toList()
    // Keep undated rows in their original slots without losing newest-first order for the rest.
    val dated = likes.filter(changedAt::containsKey).sortedByDescending(changedAt::get).iterator()
    return likes.map { if (it in changedAt) dated.next() else it }
}

private fun JSONObject.likedAt(): Long? {
    for (field in listOf("created_at", "timestamp")) {
        if (isNull(field)) continue
        val date = optString(field).trim()
        date.toLongOrNull()?.let {
            // Compare Unix seconds with millisecond and ISO-8601 timestamps.
            return if (it in 1_000_000_000L..9_999_999_999L) it * 1_000L else it
        }
        try {
            return Instant.parse(date).toEpochMilli()
        } catch (_: DateTimeParseException) {
            // A malformed created_at can still have a valid timestamp.
        }
    }
    return null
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
    return loadMobileTracks(ids, post, forceLiked = true)
}

internal suspend fun loadMobileTracks(ids: List<Long>, post: CollectionPost, forceLiked: Boolean): List<Track> {
    val tracks = ArrayList<Track>(ids.size)
    for (batch in ids.chunked(50)) {
        currentCoroutineContext().ensureActive()
        val metadata = fetchMobileTracks(batch, post)
        val rows = (0 until metadata.length()).mapNotNull { metadata.optJSONObject(it) }.associateBy { it.trackId() }
        // Keep the original slot even when SoundCloud omits or restricts a track.
        for (id in batch) {
            val row = rows[id]
            val track = row?.let { parseJsonTrack(it, forceLiked = forceLiked, allowPreviews = true, keepUnavailable = true) }
            tracks += track ?: parseJsonTrack(JSONObject().put("id", id).put("title", "Недоступный трек"), forceLiked)!!
                .copy(artist = "SoundCloud", restriction = TrackRestriction.MISSING)
        }
    }
    return tracks
}
