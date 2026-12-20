package dev.soundwave.app.data.playback

import androidx.media3.common.MediaItem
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
