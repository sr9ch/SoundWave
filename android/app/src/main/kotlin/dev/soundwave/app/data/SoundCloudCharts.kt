package dev.soundwave.app.data

import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.Track
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal const val GENRE_PREFIX = "soundcloud:system-playlists:trending-by-genre:"
internal const val ALL_GENRES = "all-genres"

/** Discover returns the ranking as a system playlist per genre, not as tags on a global chart. */
internal fun parseGenreCharts(page: JSONObject, paired: Boolean = false): Map<ChartGenre, List<Long>> {
    val sections = page.getJSONArray("collection")
    val charts = linkedMapOf<ChartGenre, List<Long>>()
    for (i in 0 until sections.length()) {
        val items = sections.optJSONObject(i)?.optJSONObject("items")?.optJSONArray("collection") ?: continue
        for (j in 0 until items.length()) {
            val item = items.optJSONObject(j) ?: continue
            val urn = item.playlistId()?.takeIf { it.startsWith(GENRE_PREFIX) } ?: continue
            val label = item.optString("title").trim().takeIf { it.isNotBlank() } ?: continue
            val rows = item.optJSONArray("tracks") ?: continue
            val ids = (0 until rows.length()).mapNotNull { index ->
                // Discover is anonymous. A mobile account may have a different playback policy.
                rows.optJSONObject(index)?.takeIf { paired || it.trackRestriction() == null }?.trackId()
            }.distinct()
            if (ids.isNotEmpty()) charts[ChartGenre(urn.removePrefix(GENRE_PREFIX), label)] = ids
        }
    }
    return charts
}

/** Only the IDs come from Discover. Use the same signed-in metadata as the likes screen. */
internal suspend fun loadChartTracks(
    ids: List<Long>,
    captions: MutableMap<String, String?>? = null,
    mobilePost: CollectionPost? = null,
    fetch: suspend (List<Long>) -> JSONArray,
): List<Track> {
    val tracks = mutableListOf<Track>()
    for (batch in ids.chunked(50)) {
        currentCoroutineContext().ensureActive()
        val accountRows = mobilePost?.let { fetchAccountChart(batch, it) }
        currentCoroutineContext().ensureActive()
        val rows = accountRows ?: fetch(batch)
        val byId = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.associateBy { it.trackId() }
        // Keep the server's ranking and restrictions, regardless of metadata response order.
        for (id in batch) {
            val row = byId[id] ?: continue
            val track = parseJsonTrack(row, allowPreviews = accountRows != null, keepUnavailable = true) ?: continue
            tracks.add(track)
            if (captions != null && !row.isNull("description")) {
                captions[track.id] = row.optString("description").take(140)
            }
        }
    }
    return tracks
}

private suspend fun fetchAccountChart(batch: List<Long>, post: CollectionPost): JSONArray? = try {
    fetchMobileTracks(batch, post)
} catch (e: SoundCloudStatusException) {
    // A missing route or service outage can fall back to the public catalog. Never retry
    // account restrictions or rate limits on a second endpoint.
    if (e.status !in listOf(404, 405) && e.status !in 500..599) throw e
    null
} catch (_: IOException) {
    null
} catch (_: JSONException) {
    null
}
