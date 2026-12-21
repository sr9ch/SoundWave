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
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.soundwave.app.domain.Track
import dev.soundwave.app.playback.PlaybackService
import java.util.UUID

/**
 * UI-side handle for the MediaSessionService. ExoPlayer lives in the service,
 * so playback survives the activity and the system notification can control it.
 */
@OptIn(UnstableApi::class)
class Media3AudioPlayer(context: Context) : AudioPlayer {

    private val appContext = context.applicationContext
    private val soundCloud = SoundCloudPlayback(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val requests = PlaybackRequests()
    private var parameters = PlaybackParameters.DEFAULT
    private var volume = 1f
    private var released = false
    private var tickerScheduled = false

    override var listener: AudioPlayer.Listener? = null

    override suspend fun playViaSoundCloud(track: Track, positionMs: Long): Boolean {
        if (released) return false
        return soundCloud.start(track, positionMs, listener ?: return false)
    }

    private val ticker = object : Runnable {
        override fun run() {
            tickerScheduled = false
            val c = controller
            if (c == null || !isActive(c) || !c.isPlaying) return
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

    private fun isActive(player: Player): Boolean =
        player === controller && requests.matches(player.currentMediaItem?.mediaId)

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYER_ERROR,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_TIMELINE_CHANGED,
                )
            ) {
                publishState(player)
            }
        }
    }

    private fun publishState(player: Player) {
        if (!isActive(player)) return
        val error = player.playerError
        if (error != null) {
            failPlayback(error.message ?: error.errorCodeName)
            return
        }
        if (player.playbackState == Player.STATE_ENDED) {
            requests.clear()
            stopTicker()
            listener?.onIsPlayingChanged(false)
            listener?.onEnded()
            return
        }
        if (player.isPlaying) scheduleTicker() else stopTicker()
        // While buffering the play button must still pause the pending audio.
        // Pull the position on discontinuities too, including a lock-screen seek
        // while paused, when the progress ticker is intentionally stopped.
        listener?.onProgress(player.currentPosition, player.duration.coerceAtLeast(0L))
        listener?.onIsPlayingChanged(player.playWhenReady && player.playbackState != Player.STATE_IDLE)
    }

    private fun failPlayback(message: String) {
        if (!requests.clear()) return
        stopTicker()
        listener?.onError(message)
    }

    private val connectionListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (this@Media3AudioPlayer.controller !== controller) return
            this@Media3AudioPlayer.controller = null
            controllerFuture = null
            failPlayback("Потеряно соединение с сервисом воспроизведения")
        }
    }

    private fun ensureConnected() {
        if (controllerFuture != null) return
        val future = try {
            MediaController.Builder(
                appContext,
                SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java)),
            ).setListener(connectionListener).buildAsync()
        } catch (error: RuntimeException) {
            failPlayback("Не удалось запустить сервис воспроизведения: ${error.message}")
            return
        }
        controllerFuture = future
        future.addListener(
            {
                if (controllerFuture !== future) return@addListener
                val c = try {
                    future.get()
                } catch (error: Exception) {
                    controllerFuture = null
                    failPlayback("Не удалось подключить сервис воспроизведения: ${error.message}")
                    return@addListener
                }
                if (!c.isConnected) {
                    controllerFuture = null
                    failPlayback("Сервис воспроизведения отключён")
                    return@addListener
                }
                controller = c
                c.addListener(playerListener)
                preparePending(c)
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    private fun preparePending(c: MediaController) {
        requests.prepare { start ->
            c.playbackParameters = parameters
            c.volume = volume
            c.setMediaItem(start.item, start.positionMs)
            c.playWhenReady = start.playWhenReady
            c.prepare()
        }
        publishState(c)
    }

    override fun play(
        url: String,
        positionMs: Long,
        playWhenReady: Boolean,
        title: String?,
        artist: String?,
        artworkUrl: String?,
    ) {
        if (released) return
        soundCloud.stop()
        val highResArt = artworkUrl?.let { ARTWORK_UPGRADE_REGEX.replace(it, "-t500x500.$2") }
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setDisplayTitle(title)
            .apply { highResArt?.let { setArtworkUri(it.toUri()) } }
            .build()
        val item = MediaItem.Builder()
            // Even two consecutive plays of the same URL are distinct requests.
            .setMediaId(UUID.randomUUID().toString())
            .setUri(url)
            .setMediaMetadata(metadata)
            .apply {
                if (isHlsStream(url)) setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            .build()
        stopTicker()
        requests.enqueue(item, positionMs, playWhenReady)
        val c = controller
        if (c == null) ensureConnected() else preparePending(c)
    }

    override fun pause() {
        if (soundCloud.active) return soundCloud.pause()
        requests.pending?.playWhenReady = false
        if (requests.isActive) controller?.pause()
    }

    override fun resume() {
        if (soundCloud.active) return soundCloud.resume()
        requests.pending?.playWhenReady = true
        val c = controller ?: return
        if (!isActive(c)) return
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    override fun seekTo(positionMs: Long) {
        if (soundCloud.active) return soundCloud.seekTo(positionMs)
        val target = positionMs.coerceAtLeast(0L)
        requests.pending?.positionMs = target
        if (requests.isActive) controller?.seekTo(target)
    }

    override fun setSpeed(speed: Float, pitch: Float) {
        if (!speed.isFinite() || !pitch.isFinite()) return
        parameters = PlaybackParameters(speed.coerceIn(0.25f, 4f), pitch.coerceIn(0.25f, 4f))
        if (requests.isActive) controller?.playbackParameters = parameters
    }

    override fun setVolume(volume: Float) {
        if (!volume.isFinite()) return
        this.volume = volume.coerceIn(0f, 1f)
        if (requests.isActive) controller?.volume = this.volume
    }

    override fun stop() {
        soundCloud.stop()
        stopTicker()
        requests.clear()
        controller?.let {
            it.stop()
            it.clearMediaItems()
        }
    }

    override fun release() {
        if (released) return
        soundCloud.stop()
        released = true
        stopTicker()
        listener = null
        requests.clear()
        controller?.removeListener(playerListener)
        controller = null
        val future = controllerFuture
        controllerFuture = null
        if (future != null) MediaController.releaseFuture(future)
    }

    private companion object {
        const val PROGRESS_POLL_MS = 250L
        val ARTWORK_UPGRADE_REGEX = Regex("-(large|small|t67x67|t300x300|badge|mini|tiny|crop)\\.(jpg|jpeg|png)")
    }
}

/** Exactly one pending or prepared item. A cancelled bind must never start audio. */
internal class PlaybackRequests {
    class Start(val item: MediaItem, var positionMs: Long, var playWhenReady: Boolean)

    var pending: Start? = null
        private set
    private var activeMediaId: String? = null
    val isActive: Boolean get() = activeMediaId != null

    fun matches(mediaId: String?): Boolean = isActive && mediaId == activeMediaId

    fun enqueue(item: MediaItem, positionMs: Long, playWhenReady: Boolean) {
        activeMediaId = null
        pending = Start(item, positionMs.coerceAtLeast(0L), playWhenReady)
    }

    fun prepare(start: (Start) -> Unit) {
        val request = pending ?: return
        start(request)
        // The controller can dispatch callbacks synchronously during prepare.
        if (pending !== request) return
        activeMediaId = request.item.mediaId
        pending = null
    }

    fun clear(): Boolean {
        val hadRequest = pending != null || isActive
        pending = null
        activeMediaId = null
        return hadRequest
    }
}

internal fun isHlsStream(url: String): Boolean {
    val clean = url.substringBefore('?').substringBefore('#')
    if (clean.endsWith(".m3u8", ignoreCase = true)) return true
    if (!clean.startsWith("https://", true) && !clean.startsWith("http://", true)) return false
    return clean.contains("/hls", ignoreCase = true)
}
