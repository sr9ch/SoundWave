package dev.soundwave.app.data.playback

import dev.soundwave.app.domain.Track

/**
 * Thin seam between the ViewModel and a real audio backend.
 *
 * The ViewModel owns UI state; the player owns decoding. Every method must be
 * called from the main thread.
 */
interface AudioPlayer {
    var listener: Listener?

    /** True only after the installed SoundCloud player confirms the requested track. */
    suspend fun playViaSoundCloud(track: Track, positionMs: Long): Boolean = false

    fun play(
        url: String,
        positionMs: Long = 0L,
        playWhenReady: Boolean = true,
        title: String? = null,
        artist: String? = null,
        artworkUrl: String? = null,
    )

    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float, pitch: Float = 1f)
    fun setVolume(volume: Float)
    fun stop()
    fun release()

    interface Listener {
        fun onProgress(positionMs: Long, durationMs: Long)
        fun onIsPlayingChanged(isPlaying: Boolean) {}
        fun onEnded()
        fun onError(message: String)
    }
}

/** Used by previews and unit tests: state changes stay local. */
object NoopAudioPlayer : AudioPlayer {
    override var listener: AudioPlayer.Listener? = null
    override fun play(
        url: String,
        positionMs: Long,
        playWhenReady: Boolean,
        title: String?,
        artist: String?,
        artworkUrl: String?,
    ) = Unit
    override fun pause() = Unit
    override fun resume() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun setSpeed(speed: Float, pitch: Float) = Unit
    override fun setVolume(volume: Float) = Unit
    override fun stop() = Unit
    override fun release() = Unit
}
