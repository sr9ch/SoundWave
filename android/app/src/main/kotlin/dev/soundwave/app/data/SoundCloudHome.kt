package dev.soundwave.app.data

import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.HomeCard
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.HomeLayout
import dev.soundwave.app.domain.HomeSection
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.Track
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal const val HOME_QUERY_PATH = "/graphql"

// Request only the ordered cards. Resolve track URNs through the same account endpoint as
// likes, so the two screens agree on restrictions, excerpts and available media formats.
private val homeQuery = """
    query SoundWaveHome(${'$'}input: HomeSduiInput!) {
      homeSdui(input: ${'$'}input) {
        pageInfo { hasNextPage nextCursor }
        sections {
          __typename
          ... on BaseSection { urn title }
          ... on ShortcutsSection { results { ...Card } }
          ... on ContentWallSection {
            filters { id caption selected operation { ... on ReplaceOperation { params } } }
            results { result { ...Card } }
          }
          ... on CarouselSection { results { result { ...Card } metadata { description } } }
          ... on PairSection { results { result { ...Card } metadata { description } } }
          ... on UpdateCarouselSection { results { result { ...Card } } }
          ... on GallerySection { results { ...Card } }
          ... on SimpleListSection { results { ...Card } }
          ... on PromoCarouselSection { mainResult { ...Card } results { ...Card } }
          ... on SingleSection { result { ...Card } }
          ... on ListPreviewSection { main { ...SetCard } }
        }
      }
    }
    fragment Card on SectionResult {
      ... on Track { urn }
      ...SetCard
    }
    fragment SetCard on Playlist {
      urn title track_count: trackCount feature_name: featureName
      artwork_url_template: artworkUrlTemplate user { username }
    }
""".trimIndent()

internal data class AccountHome(
    val feed: HomeFeedData,
    val tracks: List<Track>,
    val genreActions: Map<ChartGenre, String>,
)

private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

private suspend fun homePage(cursor: String?, action: String?, post: CollectionPost): JSONObject {
    val input = JSONObject().put("useLiteLayout", false).put("first", 20)
        .put("after", cursor).put("actionParams", action)
    val body = JSONObject().put("query", homeQuery).put("operationName", "SoundWaveHome")
        .put("variables", JSONObject().put("input", input))
    val response = post(HOME_QUERY_PATH, body.toString())
    if (!response.ok) throw SoundCloudStatusException(response.status)
    val root = JSONObject(response.body)
    // GraphQL can return an authorization error with HTTP 200.
    val page = root.optJSONObject("data")?.optJSONObject("homeSdui")
    if (page?.optJSONArray("sections") != null) return page
    when (root.optJSONArray("errors")?.optJSONObject(0)?.optJSONObject("extensions")?.text("code")) {
        "FORBIDDEN" -> throw SoundCloudStatusException(403)
        "UNAUTHENTICATED" -> throw SoundCloudStatusException(401)
        else -> throw JSONException("Missing SoundCloud home")
    }
}

/** Keep order within each shelf. A song appearing in both the chart and social shelf is intentional. */
internal suspend fun loadAccountHome(post: CollectionPost, action: String? = null): AccountHome {
    val sections = linkedMapOf<String, HomeSection>()
    val playlists = linkedMapOf<String, Playlist>()
    val genres = linkedMapOf<ChartGenre, String>()
    var selected: ChartGenre? = null
    var cursor: String? = null
    val seen = mutableSetOf<String>()
    do {
        currentCoroutineContext().ensureActive()
        val page = try {
            homePage(cursor, action, post)
        } catch (e: Exception) {
            // Preserve a valid first page if a later page is malformed or temporarily offline.
            if (sections.isEmpty() || (e !is IOException && e !is JSONException)) throw e
            break
        }
        for (row in page.getJSONArray("sections").objects()) {
            val urn = row.text("urn") ?: continue
            if (urn in sections) continue
            val layout = when (row.text("__typename")) {
                "ShortcutsSection" -> HomeLayout.SHORTCUTS
                "ContentWallSection" -> if (urn.contains("trending-by-genre") ||
                    row.text("title").equals("Trending by genre", ignoreCase = true)
                ) HomeLayout.TRENDING else HomeLayout.TRACKS
                "SimpleListSection" -> HomeLayout.TRACKS
                "PairSection" -> HomeLayout.PAIR
                else -> HomeLayout.CAROUSEL
            }
            if (action != null && layout != HomeLayout.TRENDING) continue
            val results = listOfNotNull(row.optJSONObject("main"), row.optJSONObject("mainResult"), row.optJSONObject("result")) +
                row.optJSONArray("results")?.objects().orEmpty()
            val cards = results.mapNotNull { entry ->
                val result = entry.optJSONObject("result") ?: entry
                val target = result.text("urn") ?: return@mapNotNull null
                if (target.startsWith("soundcloud:tracks:")) {
                    return@mapNotNull result.trackId()?.let { HomeCard.Song(it.toString()) }
                }
                if (result.text("title") == null) return@mapNotNull null
                val playlist = parseJsonPlaylist(result) ?: return@mapNotNull null
                // A recommendation isn't a saved playlist and never grants edit rights.
                playlists[playlist.id] = playlist.copy(canEdit = false, isPartial = true)
                HomeCard.Collection(playlist.id, entry.optJSONObject("metadata")?.text("description"))
            }.distinct()
            if (cards.isEmpty()) continue
            if (layout == HomeLayout.TRENDING) {
                for (filter in row.optJSONArray("filters")?.objects().orEmpty()) {
                    val label = filter.text("caption") ?: continue
                    val genre = ChartGenre(label.lowercase().replace(' ', '-'), label)
                    val params = filter.optJSONObject("operation")?.text("params")
                    if (filter.optBoolean("selected")) selected = genre else if (params == null) continue
                    genres[genre] = params.orEmpty()
                }
            }
            sections[urn] = HomeSection(urn, row.text("title").orEmpty(), layout, cards)
        }
        val info = page.optJSONObject("pageInfo")
        cursor = info?.takeIf { it.optBoolean("hasNextPage") }?.text("nextCursor")
    } while (action == null && cursor != null && seen.size < 2 && seen.add(cursor))
    if (sections.isEmpty()) throw JSONException("No playable SoundCloud sections")

    val ids = sections.values.flatMap { it.trackIds }.distinct().map { it.toLong() }
    // If metadata is temporarily unavailable, keep the playlists. Never look up a
    // personal shelf's track IDs anonymously or substitute a public chart.
    val tracks = loadChartTracks(ids, mobilePost = post) { JSONArray() }
    val available = tracks.mapTo(hashSetOf()) { it.id }
    val shelves = sections.values.mapNotNull { section ->
        val cards = section.cards.filter { it !is HomeCard.Song || it.id in available }
        if (cards.isEmpty()) null else section.copy(cards = cards)
    }
    if (shelves.isEmpty()) throw JSONException("Missing SoundCloud home metadata")
    val chart = shelves.firstOrNull { it.layout == HomeLayout.TRENDING }
    val feed = HomeFeedData(
        quickPickTrackIds = emptyList(),
        stations = emptyList(),
        trendingTrackIds = chart?.trackIds.orEmpty(),
        chartGenres = genres.keys.toList(),
        selectedGenre = selected ?: genres.keys.firstOrNull()?.takeIf { action == null },
        sections = shelves,
        recommendedPlaylists = playlists,
    )
    return AccountHome(feed, tracks, genres)
}
