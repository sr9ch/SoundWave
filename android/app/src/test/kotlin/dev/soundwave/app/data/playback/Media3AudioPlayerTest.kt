package dev.soundwave.app.data.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3AudioPlayerTest {
    @Test
    fun lateConnectionAppliesOnlyLatestTrackSeekAndPauseOnce() {
        val requests = PlaybackRequests()
        requests.enqueue(item("a"), 0L, true)
        requests.enqueue(item("b"), 100L, true)
        requests.pending?.positionMs = 5_000L
        requests.pending?.playWhenReady = false
        val starts = mutableListOf<PlaybackRequests.Start>()
        repeat(2) { requests.prepare { starts.add(it) } }

        assertEquals("b", starts.single().item.mediaId)
        assertEquals(5_000L, starts.single().positionMs)
        assertFalse(starts.single().playWhenReady)
        assertFalse(requests.matches("a"))
        assertTrue(requests.matches("b"))
    }

    @Test
    fun stopBeforeConnectionDiscardsPendingAudio() {
        val requests = PlaybackRequests()
        requests.enqueue(item("a"), 0L, true)
        assertTrue(requests.clear())
        requests.prepare { error("Cancelled playback started after binding") }
        assertFalse(requests.isActive)
        assertFalse(requests.clear())
    }

    @Test
    fun replacementAndReentrantStopInvalidateObsoleteEvents() {
        val requests = PlaybackRequests()
        requests.enqueue(item("a"), 0L, true)
        requests.prepare {}
        assertTrue(requests.matches("a"))
        requests.enqueue(item("b"), 0L, true)
        assertFalse(requests.matches("a"))
        requests.prepare { requests.clear() }
        assertFalse(requests.matches("b"))
    }

    @Test
    fun initialIdleDoesNotPauseANewRequestButLaterStopsAreReported() {
        val requests = PlaybackRequests()
        for (id in listOf("a", "b")) {
            requests.enqueue(item(id), 0L, true)
            assertFalse(requests.acceptState(Player.STATE_READY))
            requests.prepare {}
            assertFalse(requests.acceptState(Player.STATE_IDLE))
            assertTrue(requests.acceptState(Player.STATE_BUFFERING))
            assertTrue(requests.acceptState(Player.STATE_READY))
            assertTrue(requests.acceptState(Player.STATE_IDLE))
        }
        requests.clear()
        assertFalse(requests.acceptState(Player.STATE_ENDED))
    }

    @Test
    fun onlyMissingAndUnsupportedSourcesTriggerAlternatePlayback() {
        val http = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        for (status in listOf(404, 410)) assertTrue(isUnavailableSource(http, status))
        for (status in listOf(null, 401, 403, 429, 500)) assertFalse(isUnavailableSource(http, status))
        assertFalse(isUnavailableSource(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null))
        assertTrue(isUnavailableSource(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null))
    }

    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    @Test
    fun hlsDetectionDistinguishesLocalTrackNamesFromStreamPaths() {
        assertFalse(isHlsStream("file:///data/music/hls-mix.mp3"))
        assertFalse(isHlsStream("https://cdn.example/track.mp3?ref=/hls"))
        assertTrue(isHlsStream("https://cdn.example/stream.M3U8?token=abc"))
        assertTrue(isHlsStream("https://cdn.example/hls/audio"))
        assertTrue(isHlsStream("https://hls.example/audio"))
    }
}
