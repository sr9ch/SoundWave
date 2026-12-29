package dev.soundwave.app.data.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** Foreground audition only. Don't replace the session's media item, seek position or queue. */
internal suspend fun playFeedExcerpt(context: Context, url: String) {
    val item = MediaItem.Builder().setUri(url)
        .apply { if (isHlsStream(url)) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(30_000).build())
        .build()
    val player = ExoPlayer.Builder(context)
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setHandleAudioBecomingNoisy(true)
        .build()
    try {
        val finished = CompletableDeferred<Unit>()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) finished.complete(Unit)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) finished.complete(Unit)
            }
            override fun onPlayerError(error: PlaybackException) {
                finished.completeExceptionally(error)
            }
        })
        player.volume = 0f
        player.setMediaItem(item)
        player.prepare()
        player.play()
        // Ramp on audio time, not wall time: a slow/buffering stream must also start quietly.
        while (!finished.isCompleted) {
            val gain = (player.currentPosition / 600f).coerceIn(0f, 1f)
            player.volume = gain * 0.45f
            if (gain == 1f) break
            delay(if (player.isPlaying) 30L else 80L)
        }
        finished.await()
    } finally {
        player.release()
    }
}
