package dev.soundwave.app.data.playback

/**
 * Thin seam between the ViewModel and a real audio backend.
 *
 * The ViewModel owns UI state; the player owns decoding. Every method must be
 * called from the main thread.
 */
interface AudioPlayer {
    var listener: Listener?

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

    /** Silence and retire the old request while resolving its replacement. */
    fun beginTrackChange() = stop()
    fun stop()
    fun release()

    interface Listener {
        fun onProgress(positionMs: Long, durationMs: Long)
        fun onIsPlayingChanged(isPlaying: Boolean) {}
        fun onEnded()
        fun onError(message: String)
        /** The selected rendition is missing or unsupported. Connection failures stay on onError. */
        fun onSourceUnavailable(message: String) = onError(message)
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
