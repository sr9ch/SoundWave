package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.SoundCloudAccount
import dev.soundwave.app.data.parseAccountFeed
import dev.soundwave.app.data.parseJsonComment
import dev.soundwave.app.data.sessionValue
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.ui.state.SoundWaveUiState
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundCloudAccountTest {
    @Test fun pairingRejectsMissingOrNullSessionFields() {
        for (key in listOf("code", "poll_token", "access_token")) {
            val row = JSONObject()
            assertNull(row.sessionValue(key))
            for (value in listOf(JSONObject.NULL, "null", " ", JSONObject())) {
                assertNull(row.put(key, value).sessionValue(key))
            }
            assertEquals("example", row.put(key, "example").sessionValue(key))
        }
    }

    @Test fun feedSeparatesRepostsWithUrnsAndSkipsPlaylists() {
        val feed = parseAccountFeed(JSONObject("""{"collection":[
            {"type":"track:repost","reposter":"soundcloud:users:33","created_at":"2020/10/12 12:03:00 +0000",
             "origin":{"urn":"soundcloud:tracks:1","title":"Track","description":null,"access":"playable"}},
            {"type":"track","origin":{"urn":"soundcloud:tracks:2","title":"Other"}},
            {"type":"playlist:repost","origin":{"urn":"soundcloud:playlists:3","title":"Set"}},
            {"type":"track:repost","reposter":{"username":"Artist"},"track":{"id":4,"title":"Track"}}
        ]}"""))
        val state = SoundWaveUiState(feedItems = feed, tracksById = feed.mapNotNull { it.track }.associateBy { it.id })
        fun tracks(filter: FeedFilter) = state.copy(feedFilter = filter).filteredFeedItems.map { it.trackId }
        assertEquals(listOf("1", "4"), tracks(FeedFilter.REPOSTS))
        assertEquals(listOf("2"), tracks(FeedFilter.ORIGINALS))
        assertEquals("33", feed.first().reposterId)
        assertEquals("Artist", feed.last().repostedBy)
        assertFalse(feed.first().repostedBy.orEmpty().contains("soundcloud:"))
        assertNull(feed.first().caption)
        assertTrue(feed.first().postedAgo.endsWith("г."))
    }

    @Test fun commentsReadPublicDatesUrnsAndNulls() {
        val row = JSONObject("""{"urn":"soundcloud:comments:9","body":"ok","timestamp":null,
            "user":{"username":null},"created_at":"2007/09/11 15:40:24 +0000"}""")
        val comment = checkNotNull(parseJsonComment(row, "42"))
        assertTrue(comment.postedAgo.endsWith("г."))
        assertEquals("9", comment.id)
        assertEquals(-1L, comment.timestampMs)
        assertEquals("SoundCloud", comment.author)
        assertNull(parseJsonComment(row.put("body", JSONObject.NULL), "42"))
    }

    @Test fun repostsKeepPagingThroughAnEmptyPageAndNeverReuseOtherParameters() = runBlocking {
        val pages = ArrayDeque(listOf(
            """{"collection":[],"next_href":"/me/reposts/tracks?cursor=a%2Bb&extra=x"}""",
            """{"collection":[{"urn":"soundcloud:tracks:42"}],"next_href":null}""",
        ))
        val account = SoundCloudAccount { req ->
            assertEquals("api.soundcloud.com", req.url.host)
            assertNull(req.url.queryParameter("extra"))
            if (pages.size == 1) assertEquals("a+b", req.url.queryParameter("cursor"))
            pages.removeFirst()
        }
        assertEquals(setOf("42"), account.repostIds())
    }

    @Test fun followingsRejectsARepeatedFirstOffsetBeforeRequestingItAgain() = runBlocking {
        var reads = 0
        val account = SoundCloudAccount {
            reads++
            """{"collection":[{"id":1}],"next_href":"?offset=0"}"""
        }
        val failure = runCatching { account.followings() }.exceptionOrNull()
        assertTrue(failure is JSONException)
        assertEquals(1, reads)
    }

    @Test fun followingsCanChangeFromOffsetToCursorWithTheSameValue() = runBlocking {
        val pages = ArrayDeque(listOf(
            """{"collection":[{"id":1}],"next_href":"?offset=1"}""",
            """{"collection":[],"next_href":"?cursor=1"}""",
            """{"collection":[{"id":2}],"next_href":null}""",
        ))
        val account = SoundCloudAccount { pages.removeFirst() }
        assertEquals(listOf(1, 2), account.followings().map { it.getInt("id") })
    }

    @Test fun repeatedCursorsAndWrongEntityTypesDoNotReplaceAccountState() = runBlocking {
        for (page in listOf(
            """{"collection":[{"id":1}],"next_href":"?cursor=x"}""",
            """{"collection":[{"urn":"soundcloud:playlists:42"}]}""",
        )) {
            var reads = 0
            val account = SoundCloudAccount { check(++reads <= 2); page }
            assertTrue(runCatching { account.repostIds() }.exceptionOrNull() is JSONException)
        }
    }

    @Test fun incompleteOrContradictoryPlaylistNeverGetsReplaced() = runBlocking {
        for (row in listOf(
            """{"urn":"soundcloud:playlists:7","track_count":2,"tracks":[{"id":1}]}""",
            """{"id":7,"urn":"soundcloud:playlists:8","track_count":1,"tracks":[{"id":1}]}""",
            """{"id":7,"track_count":1,"tracks":[{"id":1.5}]}""",
            """{"id":7,"track_count":1,"tracks":[{"id":1,"urn":"soundcloud:tracks:2"}]}""",
        )) {
            val account = SoundCloudAccount { req -> assertEquals("GET", req.method); row }
            assertFalse(account.changePlaylist(7uL, 3uL, true))
        }
    }

    @Test fun playlistEditPreservesOrderDuplicatesAndBlockedSlotsAndConfirmsOnlyOnce() = runBlocking {
        val requests = mutableListOf<String>()
        val state = JSONObject("""{"urn":"soundcloud:playlists:7","track_count":3,"tracks":[
          {"urn":"soundcloud:tracks:1"},{"urn":"soundcloud:tracks:2","access":"blocked"},{"id":1}]}""")
        val account = SoundCloudAccount { req ->
            requests.add(req.method)
            assertEquals("/playlists/soundcloud:playlists:7", req.url.encodedPath)
            if (req.method == "GET") {
                assertEquals("playable,preview,blocked", req.url.queryParameter("access"))
                state.toString()
            } else {
                val body = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
                val tracks = JSONObject(body).getJSONObject("playlist").getJSONArray("tracks")
                assertEquals(listOf(1, 2, 1, 3).map { "soundcloud:tracks:$it" },
                    (0 until tracks.length()).map { tracks.getJSONObject(it).getString("urn") })
                state.put("track_count", 4).put("tracks", tracks)
                ""
            }
        }
        assertTrue(account.changePlaylist(7uL, 3uL, true))
        assertEquals(listOf("GET", "PUT", "GET"), requests)
    }
}
