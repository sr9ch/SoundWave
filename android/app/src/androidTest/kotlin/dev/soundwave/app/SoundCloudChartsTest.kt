package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.WebMutationClient.Result
import dev.soundwave.app.data.loadChartTracks
import dev.soundwave.app.data.parseGenreCharts
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundCloudChartsTest {
    @Test fun accountRechecksAnonymousRestrictionsWithoutChangingDiscoverOrder() = runBlocking {
        val page = JSONObject("""{"collection":[{"items":{"collection":[{
            "urn":"soundcloud:system-playlists:trending-by-genre:hip-hop","title":"Hip Hop",
            "tracks":[{"id":7,"policy":"SNIP"},{"id":3},{"id":6,"policy":"BLOCK"},{"id":3}]
        }]}}]}""")
        assertEquals(listOf(3L), parseGenreCharts(page).values.single())
        val chart = parseGenreCharts(page, paired = true).entries.single()
        assertEquals("Hip Hop", chart.key.label)
        val captions = mutableMapOf<String, String?>()
        val tracks = loadChartTracks(chart.value, captions, mobilePost = { path, body ->
            assertEquals("/tracks/fetch", path)
            val urns = JSONObject(body).getJSONArray("urns")
            assertEquals(listOf(7, 3, 6).map { "soundcloud:tracks:$it" }, (0 until urns.length()).map(urns::getString))
            Result(200, """{"collection":[
                {"urn":"soundcloud:tracks:3","title":"Not here","geo_blocked":true},
                {"id":9,"title":"Extra","description":"Ignore"},
                {"id":6,"title":"Excerpt","policy":"SNIP","snip_duration":30000,"media":{"transcodings":[
                    {"snipped":true,"format":{"protocol":"hls"},
                     "url":"https://api-mobile.soundcloud.com/media/6/abc/preview/hls"}]}},
                {"id":7,"title":"Full","policy":"ALLOW","description":"Caption"}
            ]}""")
        }) { error("Do not replace account restrictions with public metadata") }
        assertEquals(listOf("7", "3", "6"), tracks.map { it.id })
        assertTrue(tracks.first().isAvailable)
        assertFalse(tracks.first().isPreview)
        assertEquals(TrackRestriction.REGION, tracks[1].restriction)
        assertTrue(tracks.last().isPreview)
        assertEquals(mapOf("7" to "Caption"), captions)
    }

    @Test fun unavailableMetadataRouteFallsBackToPublicChart() = runBlocking {
        val tracks = loadChartTracks(listOf(5L, 2L), mobilePost = { _, _ -> Result(404, "") }) { ids ->
            assertEquals(listOf(5L, 2L), ids)
            JSONArray("""[{"id":2,"title":"Last","policy":"SNIP"},{"id":5,"title":"First"}]""")
        }
        assertEquals(listOf("5", "2"), tracks.map { it.id })
        assertEquals(TrackRestriction.PREVIEW_ONLY, tracks.last().restriction)
    }

    @Test fun accountErrorsAndRateLimitsDoNotTriggerAnotherRequest() = runBlocking {
        for (code in listOf(401, 403, 429)) {
            val failure = runCatching {
                loadChartTracks(listOf(1L), mobilePost = { _, _ -> Result(code, "") }) {
                    error("Unexpected second request")
                }
            }.exceptionOrNull()
            assertEquals(code, (failure as SoundCloudStatusException).status)
        }
    }
}
