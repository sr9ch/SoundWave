package dev.soundwave.app.data.playback

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.soundwave.app.playback.PlaybackService

/**
 * UI-side handle for the MediaSessionService. ExoPlayer lives in the service,
 * so playback survives the activity and the system notification can control it.
 */
@OptIn(UnstableApi::class)
class Media3AudioPlayer(context: Context) : AudioPlayer {

    private enum class PendingKind { PLAY, SPEED, VOLUME, OTHER }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<Pair<PendingKind, (MediaController) -> Unit>>()

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var playerListener: Player.Listener? = null
    private var released = false
    private var tickerScheduled = false

    override var listener: AudioPlayer.Listener? = null

    private val ticker = object : Runnable {
        override fun run() {
            tickerScheduled = false
            val c = controller
            if (released || c == null || !c.isPlaying) return
            listener?.onProgress(c.currentPosition, c.duration.coerceAtLeast(0L))
            scheduleTicker()
        }
    }

    private fun scheduleTicker() {
        if (released || tickerScheduled) return
        tickerScheduled = true
        mainHandler.postDelayed(ticker, PROGRESS_POLL_MS)
    }

    private fun stopTicker() {
        if (!tickerScheduled) return
        tickerScheduled = false
        mainHandler.removeCallbacks(ticker)
    }

    // Binding the MediaSessionService starts ExoPlayer in the service.
    // Defer connection and progress polling until actual playback starts.
    private fun ensureConnected() {
        if (released || controller != null || controllerFuture != null) return
        val future = MediaController.Builder(
            appContext,
            SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java)),
        ).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val c = try {
                    future.get()
                } catch (error: Exception) {
                    // Clear future so subsequent play attempts can reconnect cleanly.
                    if (controllerFuture === future) controllerFuture = null
                    pending.clear()
                    listener?.onError("Не удалось подключить сервис воспроизведения: ${error.message}")
                    return@addListener
                }
                if (released) {
                    MediaController.releaseFuture(future)
                    return@addListener
                }
                controller = c
                val pl = object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        listener?.onIsPlayingChanged(isPlaying)
                        if (isPlaying) {
                            listener?.onProgress(c.currentPosition, c.duration.coerceAtLeast(0L))
                            scheduleTicker()
                        } else {
                            stopTicker()
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) {
                            stopTicker()
                            listener?.onEnded()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        stopTicker()
                        listener?.onError(error.message ?: error.errorCodeName)
                    }
                }
                playerListener = pl
                c.addListener(pl)
                while (pending.isNotEmpty()) pending.removeFirst().second.invoke(c)
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    private fun withController(
        kind: PendingKind = PendingKind.OTHER,
        clearAll: Boolean = false,
        action: (MediaController) -> Unit,
    ) {
        if (released) return
        val c = controller
        if (c != null) {
            action(c)
        } else {
            if (clearAll) {
                pending.clear()
            } else if (kind != PendingKind.OTHER) {
                pending.removeAll { it.first == kind }
            }
            pending.addLast(kind to action)
            ensureConnected()
        }
    }

    override fun play(
        url: String,
        positionMs: Long,
        playWhenReady: Boolean,
        title: String?,
        artist: String?,
        artworkUrl: String?,
    ) {
        withController(kind = PendingKind.PLAY) { c ->
            val highResArt = artworkUrl?.let { ARTWORK_UPGRADE_REGEX.replace(it, "-t500x500.$2") }
            val metadata = MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setDisplayTitle(title)
                .apply { highResArt?.let { setArtworkUri(it.toUri()) } }
                .build()
            val cleanPath = url.substringBefore('?')
            val isHls = cleanPath.endsWith(".m3u8", ignoreCase = true) || cleanPath.contains("/hls")
            val item = MediaItem.Builder()
                .setUri(url)
                .setMediaMetadata(metadata)
                .apply {
                    if (isHls) setMimeType(MimeTypes.APPLICATION_M3U8)
                }
                .build()
            c.setMediaItem(item)
            c.prepare()
            if (positionMs > 0L) c.seekTo(positionMs)
            c.playWhenReady = playWhenReady
        }
    }

    override fun pause() {
        withController { it.pause() }
    }

    override fun resume() {
        withController { it.play() }
    }

    override fun seekTo(positionMs: Long) {
        withController { it.seekTo(positionMs.coerceAtLeast(0L)) }
    }

    override fun setSpeed(speed: Float, pitch: Float) {
        withController(kind = PendingKind.SPEED) {
            it.playbackParameters = PlaybackParameters(
                speed.coerceIn(0.25f, 4f),
                pitch.coerceIn(0.25f, 4f),
            )
        }
    }

    override fun setVolume(volume: Float) {
        withController(kind = PendingKind.VOLUME) { it.volume = volume.coerceIn(0f, 1f) }
    }

    override fun stop() {
        withController(clearAll = true) {
            it.stop()
            it.clearMediaItems()
        }
    }

    override fun release() {
        if (released) return
        released = true
        stopTicker()
        listener = null
        pending.clear()
        playerListener?.let { pl -> controller?.removeListener(pl) }
        playerListener = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }

    private companion object {
        const val PROGRESS_POLL_MS = 250L
        val ARTWORK_UPGRADE_REGEX = Regex("-(large|small|t67x67|t300x300|badge|mini|tiny|crop)\\.(jpg|jpeg|png)")
    }
}
