package dev.soundwave.app

import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.CloudLikesSnapshot
import dev.soundwave.app.data.FileCloudLikesCache
import dev.soundwave.app.data.LikeEdit
import dev.soundwave.app.data.RustCatalogRepository
import dev.soundwave.app.data.SessionStore
import dev.soundwave.app.data.completePlaylistIds
import dev.soundwave.app.data.encodeCachedTracks
import dev.soundwave.app.data.parseCachedTracks
import dev.soundwave.app.data.parseJsonPlaylist
import dev.soundwave.app.data.parseJsonTrack
import dev.soundwave.app.ui.state.AccountHistory
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class CatalogStorageTest {
    @Test fun recentSearchesAndHistoryAreBoundToOwnerAfterReopen() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = "account_history_test"
        val prefs = context.getSharedPreferences(file, 0)
        try {
            prefs.edit().clear().putString("recent_searches", "[\"unowned\"]")
                .putString("history_track_ids", "[\"legacy\"]").apply()
            val a = AccountHistory(prefs, "41")
            assertTrue(a.read().let { it.first.isEmpty() && it.second.isEmpty() })
            assertFalse(prefs.contains("recent_searches") || prefs.contains("history_track_ids"))
            a.saveRecents(listOf("first"))
            a.saveHistory(listOf("t1"))
            val guest = AccountHistory(prefs, "guest")
            assertTrue(guest.read().let { it.first.isEmpty() && it.second.isEmpty() })
            guest.saveRecents(listOf("guest search"))
            assertTrue(AccountHistory(prefs, "42").read().let { it.first.isEmpty() && it.second.isEmpty() })
            assertEquals(listOf("first") to listOf("t1"), AccountHistory(context.getSharedPreferences(file, 0), "41").read())
            assertEquals(listOf("guest search"), AccountHistory(prefs, "guest").read().first)
        } finally {
            context.deleteSharedPreferences(file)
        }
    }

    @Test fun failedCommitPreservesLegacyLoginAndFailedLogoutCanBeRetriedAfterReopen() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val encrypted = context.getSharedPreferences("session_test_target", 0)
        val legacy = context.getSharedPreferences("session_test_legacy", 0)
        var failNext = true
        // Simulate the in-memory change Android publishes even for a failed disk write.
        val faulty = object : SharedPreferences by encrypted {
            override fun edit(): SharedPreferences.Editor {
                val editor = encrypted.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun commit(): Boolean {
                        val committed = editor.commit()
                        if (!failNext) return committed
                        failNext = false
                        return false
                    }
                }
            }
        }
        fun reopen() = SessionStore({ faulty }, { legacy })
        try {
            encrypted.edit().clear().apply()
            legacy.edit().clear().putString("token", "fixture").apply()
            assertTrue(runCatching { reopen().loadOfficial() }.isFailure)
            assertTrue(legacy.contains("token"))
            assertFalse(encrypted.contains("official_token"))
            assertTrue(reopen().loadOfficial()?.token == "fixture")
            assertTrue(legacy.all.isEmpty())
            reopen().saveOfficialUserId(41)
            failNext = true
            assertTrue(runCatching { reopen().clearOfficial() }.isFailure)
            assertEquals(41L, reopen().loadOfficial()?.userId)
            reopen().clearOfficial()
            assertNull(reopen().loadOfficial())
            reopen().save("fixture", null, null, 42L)
            failNext = true
            assertTrue(runCatching { reopen().clear() }.isFailure)
            assertEquals(42L, reopen().load()?.userId)
            reopen().clear()
            assertNull(reopen().load())
        } finally {
            context.deleteSharedPreferences("session_test_target")
            context.deleteSharedPreferences("session_test_legacy")
        }
    }

    @Test fun likesSurviveDiskReopenWithInterruptedAddAndLegacyCache() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val temp = Files.createTempDirectory(context.cacheDir.toPath(), "liked").toFile()
        try {
            val liked = checkNotNull(parseJsonTrack(JSONObject("""{"id":7,"title":"Seven"}"""), forceLiked = true))
            val pending = liked.copy(id = "9", title = "Nine", isLiked = false)
            File(temp, "cloud_likes_41.json").writeText(encodeCachedTracks(listOf(liked)).toString())
            val cache = FileCloudLikesCache(temp)
            assertEquals("Seven", cache.read("41").tracks.single().title)
            cache.write("41", CloudLikesSnapshot(
                tracks = listOf(liked),
                edits = linkedMapOf("7" to LikeEdit(true, 400), "8" to LikeEdit(false, 500)),
                pendingAdds = listOf(pending),
            ))
            val reopened = FileCloudLikesCache(temp)
            val restored = reopened.read("41")
            assertEquals(listOf("7"), restored.tracks.map { it.id })
            assertEquals(listOf("7", "8"), restored.edits.keys.toList())
            assertTrue(restored.edits.getValue("7").liked)
            assertFalse(restored.edits.getValue("8").liked)
            assertEquals(500L, restored.edits.getValue("8").atMs)
            assertEquals(listOf("9"), restored.pendingAdds.map { it.id })
            assertEquals(CloudLikesSnapshot(), reopened.read("42"))
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun artistAvatarSurvivesMobileTemplatesAndCache() {
        val track = checkNotNull(parseJsonTrack(JSONObject("""{
            "id":1,"title":"song","_embedded":{"user":{"id":7,"avatar_url":null,
                "avatar_url_template":"https://i1.sndcdn.com/avatars-7-{size}.jpg"}}
        }""")))
        val avatar = "https://i1.sndcdn.com/avatars-7-large.jpg"
        assertEquals(avatar, track.artistAvatarUrl)
        assertEquals(avatar, track.artworkUrl)
        assertEquals(avatar, parseCachedTracks(encodeCachedTracks(listOf(track))).single().artistAvatarUrl)
    }

    @Test fun albumCanUseArtworkFromAnUnplayableTrack() {
        val album = JSONObject("""{"id":42,"artwork_url":null,"tracks":[
            {"id":1,"title":"first","blocked":true,"artwork_url_template":"https://img.example/cover-{size}.jpg"},
            {"id":2,"title":"second"}]}""")
        val parsed = checkNotNull(parseJsonPlaylist(album))
        assertEquals("https://img.example/cover-large.jpg", parsed.artworkUrl)
        assertEquals(listOf("2"), parsed.trackIds)
        album.put("artwork_url", "https://img.example/album.jpg")
        assertEquals("https://img.example/album.jpg", parseJsonPlaylist(album)?.artworkUrl)
    }

    @Test fun playlistEditsKeepStubsAndRejectMissingEntries() {
        val playlist = JSONObject("""{"id":42,"track_count":3,"tracks":[{"id":8},{"id":9,"policy":"BLOCK"},{"id":8}]}""")
        assertEquals(listOf(8uL, 9uL, 8uL), completePlaylistIds(playlist, 42uL))
        assertNull(completePlaylistIds(playlist, 43uL))
        assertNull(completePlaylistIds(playlist.put("track_count", 4), 42uL))
        playlist.put("track_count", 3).getJSONArray("tracks").put(1, JSONObject())
        assertNull(completePlaylistIds(playlist, 42uL))
        assertTrue(completePlaylistIds(JSONObject("""{"id":1,"track_count":0,"tracks":[]}"""), 1uL)!!.isEmpty())
    }

    @Test fun mixedFormatsUseOnlyAnAvailableFullLengthStream() {
        val track = JSONObject("""{"id":8,"title":"Track","media":{"transcodings":[
            {"quality":"hq","preset":"aac_256k","format":{"protocol":"encrypted-hls"}},
            {"preset":"mp3_128k","format":{"protocol":"progressive"}}
        ]}}""")
        val mapped = parseJsonTrack(track)
        assertNotNull(mapped)
        assertEquals("MP3", mapped!!.audioFormat.codec)
        assertEquals(128, mapped.audioFormat.bitrateKbps)
        track.getJSONObject("media").getJSONArray("transcodings").getJSONObject(1).put("snipped", true)
        assertNull(parseJsonTrack(track))
    }

    @Test fun downloadManifestCannotDeleteOtherFilesAndSurvivesReopening() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val temp = Files.createTempDirectory(context.cacheDir.toPath(), "manifest").toFile()
        try {
            val dir = File(temp, "music").apply { mkdir() }
            val other = File(temp, "keep.mp3").apply { writeText("keep") }
            val audio = File(dir, "test.mp3").apply { writeText("audio") }
            val manifest = File(dir, ".downloads.json")
            manifest.writeText(JSONArray()
                .put(JSONObject().put("trackId", "7").put("path", other.path))
                .put(JSONObject().put("trackId", "9").put("path", audio.path))
                .toString())
            runBlocking {
                RustCatalogRepository(downloadDir = dir).use { repo ->
                    assertFalse(repo.deleteDownload("7"))
                    assertEquals("keep", other.readText())
                    assertEquals(listOf("9"), repo.getDownloads().map { it.id })
                    assertTrue(repo.deleteDownload("9"))
                    assertFalse(audio.exists())
                }
                RustCatalogRepository(downloadDir = dir).use { repo ->
                    assertTrue(repo.getDownloads().isEmpty())
                }
            }
        } finally {
            temp.deleteRecursively()
        }
    }
}
