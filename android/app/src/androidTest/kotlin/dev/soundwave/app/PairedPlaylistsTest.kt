package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.PairedPlaylists
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.WebMutationClient.Result
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PairedPlaylistsTest {
    @Test fun libraryIncludesPrivateAndSavedPlaylistsInOrderAcrossPages() = runBlocking {
        val paths = mutableListOf<String>()
        val source = PairedPlaylists(apiV2 = { path ->
            paths.add(path)
            if (paths.size == 1) Result(200, """{
                "collection": [
                    {"type":"playlist","playlist":{"id":12,"title":"old","sharing":"private",
                        "user":{"id":7},"track_count":2,"tracks":[{"id":8,"title":"Track"},{"id":9}]}},
                    {"type":"playlist-like","playlist":{"urn":"soundcloud:playlists:15","title":"saved",
                        "user":{"urn":"soundcloud:users:9"}}},
                    {"kind":"track","id":17,"title":"Not a playlist"}
                ],"next_href":"https://api-v2.soundcloud.com/me/library/all?offset=50&client_id=unused"
            }""") else Result(200, """{
                "collection":[{"id":12,"title":"duplicate"},
                    {"system_playlist":{"kind":"system-playlist","title":"Playback",
                        "urn":"soundcloud:system-playlists:playback:12"}}],"next_href":null
            }""")
        }, mobile = { error("Unexpected fallback") })
        val list = source.library(7)
        assertEquals(listOf("old", "saved", "Playback"), list.map { it.title })
        assertTrue(list.first().canEdit)
        assertTrue(list.first().isPartial)
        assertFalse(list[1].canEdit)
        assertFalse(list.last().canEdit)
        assertEquals("soundcloud:system-playlists:playback:12", list.last().id)
        assertEquals(2, paths.size)
        assertTrue(paths.all { it.startsWith("/me/library/all?") })
        assertTrue(paths.last().contains("offset=50"))
        assertFalse(paths.last().contains("client_id"))
    }

    @Test fun mobileFallbackReadsOwnPrivateSetsWithUrns() = runBlocking {
        val source = PairedPlaylists(apiV2 = { Result(404, "") }, mobile = { path ->
            assertTrue(path.startsWith("/me/playlists?"))
            Result(200, """[{"urn":"soundcloud:playlists:42","sharing":"private","title":"phonk"}]""")
        })
        val list = source.library(null)
        assertEquals("42", list.single().id)
        assertTrue(list.single().canEdit)
    }

    @Test fun emptyLibraryChecksOwnPrivateSetsBeforeReportingNoPlaylists() = runBlocking {
        val source = PairedPlaylists(apiV2 = { Result(200, """{"collection":[]}""") }, mobile = { path ->
            assertTrue(path.startsWith("/me/playlists?"))
            Result(200, """{"collection":[{"id":33,"title":"private set","sharing":"private"}]}""")
        })
        assertEquals("33", source.library(7).single().id)
    }

    @Test fun rejectedSessionDoesNotLookLikeAnEmptyLibrary() = runBlocking {
        val source = PairedPlaylists(apiV2 = { Result(401, "") }, mobile = { Result(401, "") })
        val exception = runCatching { source.library(7) }.exceptionOrNull()
        assertEquals(401, (exception as SoundCloudStatusException).status)
    }

    @Test fun privateDetailHydratesTrackStubsInBatchesWithoutLosingOrderOrRepeats() = runBlocking {
        val ids = (1..55).toList() + 1
        val stubs = ids.joinToString(",") { """{"urn":"soundcloud:tracks:$it"}""" }
        val batches = mutableListOf<Int>()
        val source = PairedPlaylists(apiV2 = { path ->
            if (path == "/playlists/42") {
                Result(200, """{"id":42,"title":"random","track_count":57,
                    "tracks":[{"id":88,"title":"first"},$stubs]}""")
            } else {
                assertTrue(path.startsWith("/tracks?ids="))
                val batch = path.substringAfter('=').split(',')
                batches.add(batch.size)
                Result(200, batch.reversed().joinToString(",", "[", "]") { """{"id":$it,"title":"song $it"}""" })
            }
        }, mobile = { error("Unexpected fallback") })
        val playlist = checkNotNull(source.playlist("42"))
        assertEquals(listOf(50, 5), batches)
        assertEquals(listOf("88") + ids.map { it.toString() }, playlist.trackIds)
        assertFalse(playlist.isPartial)
    }
}
