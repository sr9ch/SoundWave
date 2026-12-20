package dev.soundwave.app.data

import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.Track
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private const val GENRE_PREFIX = "soundcloud:system-playlists:trending-by-genre:"
internal const val ALL_GENRES = "all-genres"

/** Discover returns the ranking as a system playlist per genre, not as tags on a global chart. */
internal fun parseGenreCharts(page: JSONObject): Map<ChartGenre, List<Long>> {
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
                rows.optJSONObject(index)?.takeIf { it.trackRestriction() == null }?.trackId()
            }.distinct()
            if (ids.isNotEmpty()) charts[ChartGenre(urn.removePrefix(GENRE_PREFIX), label)] = ids
        }
    }
    return charts
}

/** The metadata response can be unordered, omit tracks, or contain extra results. */
internal suspend fun loadChartTracks(ids: List<Long>, fetch: suspend (List<Long>) -> JSONArray): List<Track> {
    val tracks = mutableListOf<Track>()
    for (batch in ids.chunked(50)) {
        currentCoroutineContext().ensureActive()
        val rows = fetch(batch)
        val byId = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.associateBy { it.trackId() }
        // Preserve the ranking even when the only transcodings are unsupported.
        for (id in batch) {
            val row = byId[id] ?: continue
            parseJsonTrack(row, keepUnavailable = true)?.let(tracks::add)
        }
    }
    return tracks
}
