package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.PairedPlaylists
import dev.soundwave.app.data.WebMutationClient.Result
import dev.soundwave.app.data.looksLikeLink
import dev.soundwave.app.data.resolveTrackLink
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.sc_ffi.FfiException
import uniffi.sc_ffi.FfiResolved
import uniffi.sc_ffi.FfiTrack
import uniffi.sc_ffi.FfiTranscoding

@RunWith(AndroidJUnit4::class)
class TrackLinkSearchTest {
    private val link = "https://soundcloud.com/an_artist/original-1"
    private val id = 3_000_000_042L
    private val open = FfiTranscoding("aac_160k", "sq", "hls", "audio/mp4", false, false)
    private val web = FfiTrack(
        id = id.toULong(), title = "Original", description = null, artist = "An Artist",
        artistId = 8u, artistHandle = "an_artist", artistAvatarUrl = null, artistVerified = false,
        genre = null, labelName = null, durationMs = 170000u, playbackCount = 0u,
        likesCount = 0u, commentsCount = 0u, isLiked = false, isReposted = false,
        artworkUrl = null, waveformUrl = null, permalinkUrl = null, createdAt = null, tags = emptyList(),
        policy = "ALLOW", streamable = true, downloadable = false, isSnippet = false, hasDrm = false,
        secretToken = null, transcodings = listOf(open),
    )

    @Test fun onlyCleanPublicTrackLinksReachResolve() = runBlocking {
        assertFalse(looksLikeLink("artist - will u still be dere?"))
        for (invalid in listOf(
            "https://other.example/artist/title", "https://soundcloud.com.other.example/user/track",
            "https://name@soundcloud.com/user/track", "http://soundcloud.com/user/track",
            "$link/s-private", "https://soundcloud.com/user/sets/list", "https://soundcloud.com/user",
            "https://soundcloud.com/artist/a%2Fb", "https://soundcloud.com/a/../artist/song",
        )) {
            assertTrue(looksLikeLink(invalid))
            assertNull(resolveTrackLink(invalid, { error("Invalid URL reached the catalog") }))
        }
        val pasted = " https://m.soundcloud.com/an_artist/original-1/?source=share#position "
        val item = checkNotNull(resolveTrackLink(pasted, { url ->
            assertEquals(link, url)
            FfiResolved.Track(web)
        }))
        assertEquals(link, item.permalinkUrl)
        assertTrue(item.isAvailable)
    }

    @Test fun resolveNeverSubstitutesAnotherSearchResult() = runBlocking {
        assertNull(resolveTrackLink(link, { throw FfiException.Api(404u, "") }))
        assertNull(resolveTrackLink(link, { FfiResolved.Unknown("playlist") }))
        assertNull(resolveTrackLink(link, { FfiResolved.Track(web.copy(secretToken = "private")) }))
        val protected = web.copy(hasDrm = true, transcodings = listOf(open.copy(drm = true)))
        val result = checkNotNull(resolveTrackLink(link, { FfiResolved.Track(protected) }))
        assertEquals(TrackRestriction.UNSUPPORTED, result.restriction)
        assertEquals(link, result.permalinkUrl)
        assertEquals(id.toString(), result.id)
    }

    @Test fun accountRechecksTheResolvedIdEvenWhenWebOnlyAdvertisesProtectedAudio() = runBlocking {
        val protected = web.copy(hasDrm = true, transcodings = listOf(open.copy(drm = true)))
        val account = PairedPlaylists(
            apiV2 = { error("Unexpected API") }, mobile = { error("Unexpected GET") },
            mobilePost = { path, body ->
                assertEquals("/tracks/fetch", path)
                val urns = JSONObject(body).getJSONArray("urns")
                assertEquals(1, urns.length())
                assertEquals("soundcloud:tracks:$id", urns.getString(0))
                Result(200, """{"collection":[{"id":7,"title":"Other"},
                    {"urn":"soundcloud:tracks:$id","title":"Original","policy":"MONETIZE",
                     "media":{"transcodings":[{"format":{"protocol":"hls"},
                     "url":"https://api-mobile.soundcloud.com/media/$id/abc/stream/hls"}]}}]}""")
            },
        )
        val track = checkNotNull(resolveTrackLink(link, { FfiResolved.Track(protected) }, account::mobileTrack))
        assertEquals(id.toString(), track.id)
        assertEquals(link, track.permalinkUrl)
        assertTrue(track.isAvailable)
        assertFalse(track.isPreview)
    }

    @Test fun accountRestrictionsAndExplicitPreviewAreRespected() = runBlocking {
        suspend fun lookup(row: JSONObject) =
            checkNotNull(resolveTrackLink(link, { FfiResolved.Track(web) }, { row }))
        val row = JSONObject("""{"id":$id,"title":"Original","policy":"BLOCK"}""")
        assertEquals(TrackRestriction.BLOCKED, lookup(row).restriction)
        assertEquals(TrackRestriction.UNSUPPORTED, lookup(row.put("policy", "ALLOW")).restriction)
        assertEquals(TrackRestriction.PREVIEW_ONLY, lookup(row.put("policy", "SNIP")).restriction)
        row.put("media", JSONObject("""{"transcodings":[{"format":{"protocol":"hls"},"snipped":true,
            "url":"https://api-mobile.soundcloud.com/media/$id/abc/preview/hls"}]}"""))
        assertTrue(lookup(row).isPreview)
        assertEquals(TrackRestriction.REGION, lookup(row.put("geo_blocked", true)).restriction)
        assertEquals(TrackRestriction.MISSING, lookup(row.put("id", 1)).restriction)
    }
}
