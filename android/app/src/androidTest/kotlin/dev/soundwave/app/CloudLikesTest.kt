package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.WebMutationClient.Result
import dev.soundwave.app.data.encodeCachedTracks
import dev.soundwave.app.data.likedUrns
import dev.soundwave.app.data.loadCloudLikes
import dev.soundwave.app.data.parseCachedTracks
import dev.soundwave.app.data.parseGenreCharts
import dev.soundwave.app.data.loadChartTracks
import dev.soundwave.app.data.parseJsonPlaylist
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudLikesTest {
    private fun change(id: Int, action: String = "add") =
        """{"target_urn":"soundcloud:tracks:$id","action":"$action","timestamp":$id}"""

    private fun page(changes: String, suffix: String = "") =
        Result(200, """{"collections_updates":{"likes":{"tracks":[$changes]}}$suffix}""")

    @Test fun fullLibraryUsesAllPagesAndOrdersLikesIndependentlyOfMetadata() = runBlocking {
        val batches = mutableListOf<Int>()
        val tracks = loadCloudLikes { path, body ->
            val request = JSONObject(body)
            when (path) {
                "/you/update_collections/v2" -> {
                    assertEquals(0, request.getJSONObject("snapshot").getJSONObject("likes").getJSONArray("tracks").length())
                    if (!request.has("cursor")) {
                        page((1..100).joinToString(",") { change(it) }, """, "cursor":{"tracks":{"timestamp":100}}""")
                    } else {
                        assertEquals(100, request.getJSONObject("cursor").getJSONObject("tracks").getInt("timestamp"))
                        page((100..132).joinToString(",") { change(it) } + "," + change(132, "remove"))
                    }
                }
                "/tracks/fetch" -> {
                    val urns = request.getJSONArray("urns")
                    batches += urns.length()
                    val rows = (0 until urns.length()).reversed().mapNotNull { i ->
                        val urn = urns.getString(i)
                        val row = JSONObject().put("urn", urn).put("title", "Track $i")
                        when (urn.substringAfterLast(':')) {
                            "5" -> return@mapNotNull null
                            "6" -> row.put("geo_blocked", true)
                            "7" -> row.put("policy", "BLOCK")
                            "8" -> row.put("policy", "SNIP")
                        }
                        row
                    }
                    Result(200, """{"collection":[${rows.joinToString(",")}]}""")
                }
                else -> error("Unexpected route")
            }
        }
        assertEquals(listOf(50, 50, 31), batches)
        assertEquals((131 downTo 1).map(Int::toString), tracks.map { it.id })
        assertTrue(tracks.all { it.isLiked })
        val restored = parseCachedTracks(encodeCachedTracks(tracks)).associateBy { it.id }
        assertEquals(TrackRestriction.MISSING, restored.getValue("5").restriction)
        assertEquals(TrackRestriction.REGION, restored.getValue("6").restriction)
        assertEquals(TrackRestriction.BLOCKED, restored.getValue("7").restriction)
        assertEquals(TrackRestriction.PREVIEW_ONLY, restored.getValue("8").restriction)
        assertFalse(restored.getValue("6").isAvailable)
        assertTrue(restored.getValue("6").copy(localPath = "offline").isAvailable)
    }

    @Test fun chartsUseDiscoverRankingNotTagOrMetadataOrder() = runBlocking {
        val charts = parseGenreCharts(JSONObject("""{"collection":[{"items":{"collection":[
            {"urn":"soundcloud:system-playlists:other:hip-hop","title":"Ignore","tracks":[{"id":9}]},
            {"urn":"soundcloud:system-playlists:trending-by-genre:hip-hop","title":"Hip Hop",
             "tracks":[{"id":4},{"id":1},{"id":4},{"id":6,"policy":"BLOCK"},{"id":3},{"id":2}]},
            {"id":"soundcloud:system-playlists:trending-by-genre:all-genres","title":"All Genres","tracks":[{"id":8}]}
        ]}}]}"""))
        assertEquals(listOf("hip-hop", "all-genres"), charts.keys.map { it.slug })
        val tracks = loadChartTracks(charts.values.first()) { ids ->
            assertEquals(listOf(4L, 1L, 3L, 2L), ids)
            JSONArray("""[{"id":2,"title":"Last"},{"id":1,"title":"Unavailable","policy":"BLOCK"},
                {"id":3,"title":"Protected","media":{"transcodings":[{"format":{"protocol":"ctr-encrypted-hls"}}]}},
                {"id":4,"title":"First","genre":"different"},{"id":5,"title":"Ignore"}]""")
        }
        assertEquals(listOf("4", "1", "3", "2"), tracks.map { it.id })
        assertEquals(TrackRestriction.BLOCKED, tracks[1].restriction)
        assertEquals(TrackRestriction.UNSUPPORTED, tracks[2].restriction)
        assertEquals(listOf("4", "2"), tracks.filter { it.isAvailable }.map { it.id })
    }

    @Test fun overlappingPagesKeepLatestActionsAndUndatedRowsKeepTheirSlots() = runBlocking {
        val urns = likedUrns("tracks") { _, body ->
            if (!JSONObject(body).has("cursor")) {
                page("""
                    {"target_urn":"soundcloud:tracks:1","action":"add","timestamp":1700000001000},
                    {"target_urn":"soundcloud:tracks:2","action":"add"},
                    {"target_urn":"soundcloud:tracks:3","action":"add","created_at":null,"timestamp":1700000003},
                    {"target_urn":"soundcloud:tracks:4","action":"remove","timestamp":1700000004000}
                """, """, "cursor":{"tracks":{"timestamp":123}}""")
            } else {
                page("""
                    {"target_urn":"soundcloud:tracks:3","action":"remove","timestamp":1700000002000},
                    {"target_urn":"soundcloud:tracks:4","action":"add","timestamp":1700000002000},
                    {"target_urn":"soundcloud:tracks:5","action":"add","created_at":"2023-11-14T22:13:22Z"}
                """)
            }
        }
        assertEquals(listOf(3, 2, 5, 1).map { "soundcloud:tracks:$it" }, urns)
    }

    @Test fun personalizedPlaylistsUseServerMetadata() {
        val item = JSONObject("""{"urn":"soundcloud:system-playlists:sample","feature_name":"personalized-tracks"}""")
        assertTrue(parseJsonPlaylist(item)!!.isPersonalized)
        item.put("feature_name", "artist-stations")
        assertFalse(parseJsonPlaylist(item)!!.isPersonalized)
        assertTrue(parseJsonPlaylist(item)!!.isStation)
    }

    @Test fun invalidSyncCannotReplaceSavedLibraryWithAPartialList() = runBlocking {
        val invalid = listOf(
            page(change(1), """, "cursor":{"tracks":{"timestamp":1}}"""),
            page("", """, "meta":{"errors":["failed"]}"""),
            Result(200, "{}"),
        )
        for (page in invalid) {
            var calls = 0
            val error = runCatching { loadCloudLikes { _, _ -> check(++calls <= 2); page } }.exceptionOrNull()
            assertTrue(error is JSONException)
        }
        val error = runCatching {
            loadCloudLikes { path, _ -> if (path == "/tracks/fetch") Result(429, "") else page(change(1)) }
        }.exceptionOrNull()
        assertEquals(429, (error as SoundCloudStatusException).status)
    }
}
