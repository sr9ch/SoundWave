package dev.soundwave.app.data.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.service.media.MediaBrowserService
import dev.soundwave.app.data.publicTrackLink
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal class SoundCloudConnectionException : Exception()
internal class SoundCloudSelectionException : Exception()

/** The installed SoundCloud app owns playback and authorization. All callbacks run on main. */
internal class SoundCloudPlayback(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var current: Session? = null
    private val wrongSelections = mutableSetOf<String>()
    val active: Boolean get() = current != null

    suspend fun start(track: Track, positionMs: Long, listener: AudioPlayer.Listener): Boolean {
        val link = track.permalinkUrl?.let(::publicTrackLink) ?: return false
        if (track.isPreview || (track.restriction != null && track.restriction != TrackRestriction.UNSUPPORTED) ||
            track.id.toLongOrNull()?.let { it > 0 } != true
        ) return false
        stop()
        val intent = Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(SOUNDCLOUD)
        val info = context.packageManager.resolveService(intent, 0)?.serviceInfo ?: return false
        if (info.packageName != SOUNDCLOUD || !info.exported) return false
        val session = Session(track, link, positionMs, listener)
        current = session
        var started = false
        try {
            session.browser = MediaBrowser(context, ComponentName(info.packageName, info.name), session, null)
            session.browser.connect()
            val accepted = withTimeoutOrNull(18_000L) { session.ready.await() }
            currentCoroutineContext().ensureActive()
            started = accepted == true && current === session
            return started
        } catch (_: SecurityException) {
            throw SoundCloudConnectionException()
        } finally {
            if (!started && current === session) stop()
        }
    }

    fun pause() { current?.command { pause() } }
    fun resume() { current?.command { play() } }
    fun seekTo(ms: Long) { current?.command { seekTo(ms.coerceAtLeast(0L)) } }
    fun stop() { current?.close(pause = true) }

    private inner class Session(
        val track: Track,
        val link: String,
        val startAt: Long,
        val listener: AudioPlayer.Listener,
    ) : MediaBrowser.ConnectionCallback() {
        lateinit var browser: MediaBrowser
        val ready = CompletableDeferred<Boolean>()
        private var controller: MediaController? = null
        private var previousId: String? = null
        private val expectedId = "soundcloud:tracks:${track.id}"
        private var requested = false
        private var buffering = false
        private var playing = false
        private var returnToPlayer: (() -> Unit)? = null
        private var waitingForPause = false
        private var duration = track.durationMs

        private val retryOriginal = Runnable {
            if (current === this && waitingForPause && !playing) {
                waitingForPause = false
                openOriginal()
            }
        }

        private val end = Runnable {
            if (current === this && playing && controller?.playbackState?.state == PlaybackState.STATE_PLAYING) {
                finish()
            }
        }

        private val callback = object : MediaController.Callback() {
            override fun onSessionDestroyed() = failed()
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                if (current !== this@Session) return
                val id = metadata?.description?.mediaId ?: return
                if (id == expectedId) {
                    duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 } ?: duration
                } else if (playing) {
                    // The user took over playback in SoundCloud. Leave the new selection alone.
                    failed()
                }
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) {
                if (current !== this@Session || state == null) return
                if (!requested) return requestWhenReady(state)
                val id = controller?.metadata?.description?.mediaId ?: return
                if (state.state == PlaybackState.STATE_BUFFERING) buffering = true
                if (id != expectedId) {
                    if (playing) return failed()
                    if (returnToPlayer != null) return
                    if (waitingForPause) {
                        if (state.state == PlaybackState.STATE_PAUSED) {
                            // Let the search finish before handing the app a different track.
                            // Otherwise the old search can replace the original on the player.
                            handler.removeCallbacks(retryOriginal)
                            handler.postDelayed(retryOriginal, 500L)
                        }
                        return
                    }
                    // When a search starts, BUFFERING may still describe the previous item.
                    val newSelection = id != previousId
                    if ((newSelection && state.state == PlaybackState.STATE_BUFFERING) ||
                        ((newSelection || buffering) && state.state == PlaybackState.STATE_PLAYING)) {
                        // The top search result may be a remix. Stop it even if the service
                        // sends another PLAYING callback after acknowledging the pause.
                        wrongSelections.add(track.id)
                        waitingForPause = true
                        handler.postDelayed(retryOriginal, 1_500L)
                        controller?.let { guardLateStart(it, id) }
                    }
                    return
                }
                handler.removeCallbacks(end)
                when (state.state) {
                    PlaybackState.STATE_PLAYING -> {
                        if (!playing) {
                            playing = true
                            if (startAt > 0L || (previousId == expectedId && state.position > 1_000L)) {
                                command { seekTo(startAt) }
                            }
                            returnToPlayer?.invoke()
                            returnToPlayer = null
                            ready.complete(true)
                        }
                        val age = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceIn(0L, 1_000L)
                        val position = state.position.coerceAtLeast(0L) + (age * state.playbackSpeed).toLong()
                        listener.onIsPlayingChanged(true)
                        listener.onProgress(position, duration)
                        // SoundWave owns the queue. End just before the other app advances its own.
                        if (duration > 0L && state.playbackSpeed > 0f) {
                            val remaining = ((duration - position) / state.playbackSpeed).toLong()
                            handler.postDelayed(end, (remaining - 120L).coerceAtLeast(0L))
                        }
                    }
                    PlaybackState.STATE_PAUSED -> if (playing) {
                        listener.onProgress(state.position.coerceAtLeast(0L), duration)
                        listener.onIsPlayingChanged(false)
                    }
                    PlaybackState.STATE_STOPPED -> if (playing) finish()
                    PlaybackState.STATE_ERROR -> failed()
                    else -> Unit
                }
            }
        }

        override fun onConnected() {
            if (current !== this) return
            try {
                val remote = MediaController(context, browser.sessionToken)
                if (remote.packageName != SOUNDCLOUD) return failed()
                controller = remote
                remote.registerCallback(callback, handler)
                remote.playbackState?.let(::requestWhenReady)
            } catch (_: SecurityException) {
                failed()
            }
        }

        // A cold service can provide its session before publishing its transport actions.
        // Observe first, then read the current state so a fast transition cannot be missed.
        private fun requestWhenReady(state: PlaybackState) {
            if (requested || current !== this || state.actions and PlaybackState.ACTION_PLAY_FROM_SEARCH == 0L) return
            val remote = controller ?: return
            try {
                previousId = remote.metadata?.description?.mediaId
                requested = true
                if (previousId == expectedId && state.state == PlaybackState.STATE_PAUSED &&
                    state.actions and PlaybackState.ACTION_PLAY != 0L
                ) {
                    remote.transportControls.play()
                    return
                }
                if (track.id in wrongSelections) return openOriginal()
                val details = Bundle().apply {
                    putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
                    putString(MediaStore.EXTRA_MEDIA_TITLE, track.title)
                    putString(MediaStore.EXTRA_MEDIA_ARTIST, track.artist)
                }
                remote.transportControls.playFromSearch(link, details)
            } catch (_: SecurityException) {
                failed()
            }
        }

        private fun openOriginal() {
            returnToPlayer = SoundCloudHandoff.open(link)
            if (returnToPlayer == null) close(pause = false, mismatch = true)
        }

        override fun onConnectionFailed() {
            if (current === this) ready.completeExceptionally(SoundCloudConnectionException())
        }
        override fun onConnectionSuspended() = failed()

        fun command(action: MediaController.TransportControls.() -> Unit) {
            val remote = controller ?: return
            if (requested && remote.metadata?.description?.mediaId == expectedId) {
                remote.transportControls.action()
            }
        }

        private fun finish() {
            close(pause = true)
            listener.onEnded()
        }

        private fun failed() {
            if (current !== this) return
            close(pause = false)
            if (playing) listener.onError("Воспроизведение в SoundCloud прервано")
        }

        private fun guardLateStart(remote: MediaController, id: String) {
            val late = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    if (state?.state != PlaybackState.STATE_PLAYING) return
                    if (current?.expectedId != id && remote.metadata?.description?.mediaId == id) {
                        remote.transportControls.pause()
                    }
                }
            }
            remote.registerCallback(late, handler)
            handler.postDelayed({ remote.unregisterCallback(late) }, 4_000L)
            if (remote.metadata?.description?.mediaId == id) remote.transportControls.pause()
        }

        fun close(pause: Boolean, mismatch: Boolean = false) {
            if (current !== this) return
            current = null
            handler.removeCallbacks(end)
            handler.removeCallbacks(retryOriginal)
            returnToPlayer = null
            controller?.unregisterCallback(callback)
            if (pause && requested) {
                // Pause/Next can arrive while a search is still pending.
                if (playing) command { pause() } else controller?.let { guardLateStart(it, expectedId) }
            }
            if (::browser.isInitialized) browser.disconnect()
            if (mismatch) ready.completeExceptionally(SoundCloudSelectionException()) else ready.complete(false)
        }
    }

    private companion object {
        const val SOUNDCLOUD = "com.soundcloud.android"
    }
}
