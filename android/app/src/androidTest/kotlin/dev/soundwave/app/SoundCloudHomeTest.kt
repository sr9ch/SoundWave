package dev.soundwave.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.WebMutationClient.Result
import dev.soundwave.app.data.loadAccountHome
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.HomeCard
import dev.soundwave.app.domain.HomeLayout
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.ui.screens.HomeScreen
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.SoundWaveTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundCloudHomeTest {
    @get:Rule val compose = createComposeRule()

    private val mix = "soundcloud:system-playlists:daily-mix:5"
    private val shortcuts = """{"__typename":"ShortcutsSection","urn":"shortcuts","results":[
        {"urn":"$mix","title":"Your Mix 5","track_count":50},
        {"urn":"soundcloud:playlists:42","title":"Album","user":{"username":"Artist"}}
    ]}"""
    private val chart = """{"__typename":"ContentWallSection","urn":"soundcloud:sections:home-trending-by-genre",
        "filters":[{"caption":"Hip Hop","selected":true},
            {"caption":"All Genres","operation":{"params":"opaque:all&other=true"}},
            {"caption":"House","operation":{"params":"house"}}],
        "results":[{"result":{"urn":"soundcloud:tracks:9"}}, {"result":{"urn":"soundcloud:tracks:42"}}]}"""
    private val social = """{"__typename":"ContentWallSection","urn":"social","title":"Liked by people you follow",
        "results":[{"result":{"urn":"soundcloud:tracks:42"}}, {"result":{"urn":"soundcloud:tracks:3"}},
            {"result":{"urn":"soundcloud:tracks:88"}}, {"result":{"urn":"soundcloud:tracks:42"}}]}"""
    private val metadata = Result(200, """{"collection":[{"id":42,"title":"Second"}, {"id":99,"title":"Extra"},
        {"id":3,"title":"Third","geo_blocked":true}, {"id":9,"title":"First"}]}""")

    private fun page(rows: String, more: Boolean = false) = Result(200, """{"data":{"homeSdui":{
        "sections":[$rows],"pageInfo":{"hasNextPage":$more,"nextCursor":"next?page=2"}
    }}}""")

    @Test fun keepsAccountOrderAndSectionsAcrossPagesAndDoesNotSaveAlbums() = runBlocking {
        var pages = 0
        val result = loadAccountHome(post = { path, body ->
            val request = JSONObject(body)
            if (path == "/graphql") {
                val input = request.getJSONObject("variables").getJSONObject("input")
                assertFalse(input.getBoolean("useLiteLayout"))
                if (++pages == 1) {
                    assertFalse(input.has("after"))
                    page("$shortcuts,$chart", more = true)
                } else {
                    assertEquals("next?page=2", input.getString("after"))
                    page("""$chart,$social,{"urn":"skip","__typename":"BannerSection"},
                        {"urn":"favorites","__typename":"PairSection","results":[{"result":{"urn":"$mix","title":"Your Mix 5"},
                        "metadata":{"description":"From SoundCloud"}}]}""", more = true)
                }
            } else {
                assertEquals("/tracks/fetch", path)
                val urns = request.getJSONArray("urns")
                assertEquals(listOf(9, 42, 3, 88).map { "soundcloud:tracks:$it" }, (0 until urns.length()).map(urns::getString))
                metadata
            }
        })
        assertEquals(2, pages)
        assertEquals(listOf("9", "42", "3"), result.tracks.map { it.id })
        assertEquals(TrackRestriction.REGION, result.tracks.last().restriction)
        val feed = result.feed
        assertTrue(feed.quickPickTrackIds.isEmpty())
        assertEquals(listOf(HomeLayout.SHORTCUTS, HomeLayout.TRENDING, HomeLayout.TRACKS, HomeLayout.PAIR), feed.sections.map { it.layout })
        assertEquals(listOf("9", "42"), feed.trendingTrackIds)
        assertEquals(listOf("42", "3"), feed.sections[2].trackIds)
        assertEquals(listOf("Hip Hop", "All Genres", "House"), feed.chartGenres.map { it.label })
        assertEquals(feed.chartGenres.first(), feed.selectedGenre)
        assertEquals("opaque:all&other=true", result.genreActions[feed.chartGenres[1]])
        assertEquals(HomeCard.Collection(mix, "From SoundCloud"), feed.sections.last().cards.single())
        assertFalse(feed.recommendedPlaylists.getValue("42").canEdit)
        assertTrue(feed.recommendedPlaylists.getValue(mix).isPartial)
    }

    @Test fun genreActionsAreOnlyPostedAsDataAndDontMixOtherShelvesIntoChart() = runBlocking {
        val action = "opaque:all&other=true"
        var pages = 0
        val result = loadAccountHome(action = action, post = { path, body ->
            when (path) {
                "/graphql" -> {
                    pages++
                    assertEquals(action, JSONObject(body).getJSONObject("variables").getJSONObject("input").getString("actionParams"))
                    page("$social,$chart", more = true)
                }
                "/tracks/fetch" -> metadata
                else -> error("Unexpected route")
            }
        })
        assertEquals(1, pages)
        assertEquals(listOf("9", "42"), result.tracks.map { it.id })
    }

    @Test fun deniedOrEmptyResponsesNeverProduceGuestRecommendations() = runBlocking {
        for (error in listOf(Result(429, ""), Result(200, """{"errors":[{"extensions":{"code":"FORBIDDEN"}}]}"""), page(""))) {
            var requests = 0
            val failure = runCatching { loadAccountHome(post = { _, _ -> requests++; error }) }.exceptionOrNull()
            assertEquals(1, requests)
            if (error.body.contains("sections")) assertTrue(failure is JSONException)
            else assertEquals(if (error.ok) 403 else 429, (failure as SoundCloudStatusException).status)
        }
    }

    @Test fun homeShowsAccountShortcutsAndSelectedFilterInsteadOfGuestPicks() {
        val data = runBlocking { loadAccountHome(post = { path, _ ->
            if (path == "/graphql") page("$shortcuts,$chart,$social") else metadata
        }) }
        val state = SoundWaveUiState(homeFeed = data.feed, tracksById = data.tracks.associateBy { it.id })
        var opened = ""
        var menuId = ""
        var genre: ChartGenre? = null
        var queue = emptyList<String>()
        compose.setContent {
            SoundWaveTheme {
                HomeScreen(state, PaddingValues(), onPlayTrack = { _, ids -> queue = ids.orEmpty() }, onPlayPlaylist = {},
                    onTrackInfo = { menuId = it }, onOpenAudioLab = {}, onOpenProfile = {},
                    onOpenQueue = {}, onOpenLikes = { opened = "likes" }, onOpenPlaylist = { opened = it }, onChartGenre = { genre = it })
            }
        }
        compose.onNodeWithText("Быстрый выбор").assertDoesNotExist()
        compose.onNodeWithContentDescription("История").assertDoesNotExist()
        compose.onNodeWithContentDescription("Играть всё").assertDoesNotExist()
        compose.onNodeWithText("В тренде по жанрам").assertIsDisplayed()
        compose.onNodeWithText("Ваши лайки").performClick()
        assertEquals("likes", opened)
        compose.onNodeWithText("Your Mix 5").assertIsDisplayed().performClick()
        assertEquals(mix, opened)
        compose.onNodeWithText("HIP HOP").assertIsSelected()
        compose.onNodeWithText("ALL GENRES").performClick()
        assertEquals(data.feed.chartGenres[1], genre)
        compose.onAllNodesWithContentDescription("Меню трека").onFirst().performClick()
        assertEquals("9", menuId)
        assertTrue(queue.isEmpty())
        compose.onNodeWithText("First").performClick()
        assertEquals(listOf("9", "42"), queue)
    }
}
