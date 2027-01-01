package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.SoundCloudAccount
import dev.soundwave.app.data.parseAccountFeed
import dev.soundwave.app.data.parseSocialIds
import dev.soundwave.app.data.parseJsonArtist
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

    @Test fun fullProfileUsesEnabledWideSoundCloudVisualNotTheAvatar() {
        val banner = "https://i1.sndcdn.com/visuals-example-original.jpg"
        val artist = JSONObject("""{"id":42,"username":"Artist","followings_count":17,
            "avatar_url":"https://i1.sndcdn.com/avatar-large.jpg",
            "visuals":{"enabled":true,"visuals":[null,{"visual_url":null},
                {"visual_url":"https://i1.sndcdn.com.invalid/banner"},{"visual_url":"$banner"}]}}""")
        val profile = checkNotNull(parseJsonArtist(artist, false))
        assertEquals(banner, profile.bannerUrl)
        assertEquals("https://i1.sndcdn.com/avatar-large.jpg", profile.avatarUrl)
        assertEquals("17", profile.followingsLabel)
        artist.getJSONObject("visuals").put("enabled", false)
        assertNull(parseJsonArtist(artist, false)?.bannerUrl)
        artist.put("visuals", JSONObject.NULL)
        assertNull(parseJsonArtist(artist, false)?.bannerUrl)
    }

    @Test fun profileUsesPublicDisplayNameAndOnlySharesACanonicalPermalink() {
        val user = JSONObject("""{"id":42,"username":"Display","full_name":"Full","country_code":"FR",
            "city":"Paris","permalink":"example-42","description":"About me"}""")
        val profile = checkNotNull(parseJsonArtist(user, false))
        assertEquals("Display", profile.name)
        assertEquals("Paris", profile.city)
        assertEquals("France", profile.country)
        assertEquals("About me", profile.description)
        assertEquals("https://soundcloud.com/example-42", profile.profileUrl)
        assertNull(parseJsonArtist(user.put("permalink", "user/track?secret"), false)?.profileUrl)
        assertNull(parseJsonArtist(user.put("country_code", JSONObject.NULL), false)?.country)
    }

    @Test fun privateLocationIsNeverAppliedToAnotherProfile() = runBlocking {
        val account = SoundCloudAccount { req ->
            assertEquals("/me", req.url.encodedPath)
            """{"urn":"soundcloud:users:42","username":"Owner","location":{"country_code":"US","city":"Portland"}}"""
        }
        assertNull(account.profile(83))
        val owner = checkNotNull(parseJsonArtist(checkNotNull(account.profile(42)), false))
        assertEquals("Portland", owner.city)
        assertEquals("United States", owner.country)
    }

    @Test fun followersUseAccountPaginationWithoutMixingInFollowings() = runBlocking {
        val calls = mutableListOf<String?>()
        val account = SoundCloudAccount { req ->
            assertEquals("/me/followers", req.url.encodedPath)
            calls.add(req.url.queryParameter("cursor"))
            if (calls.size == 1) """{"collection":[{"id":3}],"next_href":"?cursor=x"}"""
            else """{"collection":[{"id":4}]}"""
        }
        assertEquals(listOf(3, 4), account.followers().map { it.getInt("id") })
        assertEquals(listOf(null, "x"), calls)
    }

    @Test fun onlyTypedLikeEntitiesAndExplicitFeedActorsCount() {
        val rows = JSONObject("""{"collection":[
            {"kind":"user","id":8}, {"kind":"user","id":4,"urn":"soundcloud:users:5"},
            {"kind":"track","id":6}, {"id":9,"track":{"kind":"track","id":7}},
            {"kind":"playlist","id":10}, {"id":11,"track":null}
        ]}""")
        assertEquals(setOf("8"), parseSocialIds(rows, "users"))
        assertEquals(setOf("6", "7"), parseSocialIds(rows, "tracks"))
        val track = """{"kind":"track","id":7,"title":"Track","user":{"id":4,"username":"Artist"}}"""
        val feed = parseAccountFeed(JSONObject("""{"collection":[
            {"type":"track-like","liker":"soundcloud:users:8","track":$track},
            {"type":"track-like","track":$track},
            {"type":"track-repost","user":{"id":8},"track":$track},
            {"type":"track","track":$track}
        ]}"""))
        assertEquals(listOf("8", null, null, null), feed.map { it.likerId })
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
        assertEquals(java.time.Instant.parse("2020-10-12T12:03:00Z"), feed.first().postedAt)
    }

    @Test fun commentsReadPublicDatesUrnsAndNulls() {
        val row = JSONObject("""{"urn":"soundcloud:comments:9","body":"ok","timestamp":null,
            "user":{"username":null},"created_at":"2007/09/11 15:40:24 +0000"}""")
        val comment = checkNotNull(parseJsonComment(row, "42"))
        assertEquals(java.time.Instant.parse("2007-09-11T15:40:24Z"), comment.postedAt)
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

    @Test fun followingsReadBeyondFiftyAndTheFirstFullPage() = runBlocking {
        val first = (1..200).joinToString { """{"id":$it}""" }
        val account = SoundCloudAccount { req ->
            assertEquals("/me/followings", req.url.encodedPath)
            assertEquals("200", req.url.queryParameter("limit"))
            when (req.url.queryParameter("offset")) {
                "0" -> """{"collection":[$first],"next_href":"?offset=200"}"""
                "200" -> """{"collection":[{"id":201}],"next_href":null}"""
                else -> error("unexpected offset")
            }
        }
        assertEquals((1..201).toList(), account.followings().map { it.getInt("id") })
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
