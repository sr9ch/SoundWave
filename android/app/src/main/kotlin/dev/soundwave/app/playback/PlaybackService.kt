package dev.soundwave.app.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.soundwave.app.MainActivity
import dev.soundwave.app.R
import dev.soundwave.app.data.playback.AudioDspController
import dev.soundwave.app.data.playback.ReplayGainProcessor
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.UI_PREFS

/**
 * Owns playback for the whole process lifetime.
 *
 * Wraps ExoPlayer in a [ForwardingPlayer] that advertises native Next/Previous
 * transport commands and delegates them to [PlaybackCommandBridge], so Android
 * SystemUI (API 26–36), lock screen, Bluetooth/headset controls, and Android
 * Auto render the native media player with an interactive seekbar, crisp album
 * art, and working Previous / Play-Pause / Next / Like controls.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val preferences by lazy { getSharedPreferences(UI_PREFS, MODE_PRIVATE) }
    private val localizedResources get() = AppearanceSettings.load(this).language.resources(this)
    private val languageListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppearanceSettings.LANGUAGE) {
            createChannel()
            mediaSession?.let { updateLikeButton(it, PlaybackCommandBridge.lastKnownLiked) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferences.registerOnSharedPreferenceChangeListener(languageListener)
        createChannel()

        val replayGainProcessor = ReplayGainProcessor()
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(replayGainProcessor))
                .build()
        }

        val rawPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer = rawPlayer

        // AudioTrack can be recreated with a different session (for example
        // after changing the output device). Always follow the actual player.
        AudioDspController.attach(rawPlayer.audioSessionId, replayGainProcessor)
        rawPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // The controller can lose the typed HTTP cause when the error crosses the
                // MediaSession boundary. Keep only the status and the unique playback ID.
                val id = rawPlayer.currentMediaItem?.mediaId
                val status = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                lastHttpError = if (id != null && status != null) id to status else null
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                AudioDspController.attach(audioSessionId, replayGainProcessor)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val session = mediaSession ?: return
                // A widget can stay connected through a pause or the end of the queue.
                for (controller in session.connectedControllers) {
                    if (controller.uid == applicationInfo.uid || controller.isTrusted) continue
                    session.setAvailableCommands(
                        controller,
                        MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS,
                        widgetPlayerCommands(isPlaying),
                    )
                }
            }
        })

        val sessionPlayer = QueueForwardingPlayer(rawPlayer, mainHandler)

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(PlaybackCommandBridge.EXTRA_OPEN_NOW_PLAYING, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val likeCommand = SessionCommand(PlaybackCommandBridge.ACTION_TOGGLE_LIKE, Bundle.EMPTY)

        val session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivity)
            .setBitmapLoader(CacheBitmapLoader(DataSourceBitmapLoader.Builder(this).build()))
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    val ownController = controller.uid == applicationInfo.uid
                    if (!ownController && !controller.isTrusted) {
                        return MediaSession.ConnectionResult.accept(
                            MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS,
                            widgetPlayerCommands(session.player.isPlaying),
                        )
                    }
                    val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                        .buildUpon()
                        .add(likeCommand)
                        .build()
                    val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                        .buildUpon()
                        .apply {
                            // Transport controls may navigate the app's queue.
                            // Only our controller supplies the actual stream.
                            if (!ownController) {
                                remove(Player.COMMAND_SET_MEDIA_ITEM)
                                remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                            }
                        }
                        .addQueueNavigation()
                        .build()
                    return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == PlaybackCommandBridge.ACTION_TOGGLE_LIKE) {
                        if (controller.uid != applicationInfo.uid && !controller.isTrusted) {
                            return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                        }
                        val toggle = PlaybackCommandBridge.onToggleLike
                            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
                        toggle()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    return Futures.immediateFuture(
                        SessionResult(SessionError.ERROR_NOT_SUPPORTED),
                    )
                }
            })
            .build()

        updateLikeButton(session, isLiked = PlaybackCommandBridge.lastKnownLiked)
        PlaybackCommandBridge.onLikeStateChanged = { liked ->
            mainHandler.post {
                mediaSession?.let { updateLikeButton(it, liked) }
            }
        }

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setNotificationId(NOTIFICATION_ID)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_stat_soundwave)
            }
        setMediaNotificationProvider(notificationProvider)
        mediaSession = session
    }

    private fun updateLikeButton(session: MediaSession, isLiked: Boolean) {
        val icon = if (isLiked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        val label = localizedResources.getString(if (isLiked) R.string.unlike else R.string.like)
        val button = CommandButton.Builder(icon)
            .setSessionCommand(SessionCommand(PlaybackCommandBridge.ACTION_TOGGLE_LIKE, Bundle.EMPTY))
            .setDisplayName(label)
            .build()
        session.setMediaButtonPreferences(listOf(button))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        preferences.unregisterOnSharedPreferenceChangeListener(languageListener)
        PlaybackCommandBridge.onLikeStateChanged = null
        mainHandler.removeCallbacksAndMessages(null)
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        AudioDspController.detach()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val labels = localizedResources
        val channel = NotificationChannel(
            CHANNEL_ID,
            labels.getString(R.string.playback),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = labels.getString(R.string.channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        @Volatile private var lastHttpError: Pair<String, Int>? = null

        internal fun httpStatusFor(mediaId: String?): Int? =
            lastHttpError?.takeIf { it.first == mediaId }?.second

        const val CHANNEL_ID = "soundwave_playback"
        const val NOTIFICATION_ID = 1001
    }
}

// Skip starts playback in our queue. An external widget must not be able to
// wake an idle player, replace the stream, or invoke account actions.
@UnstableApi
internal fun widgetPlayerCommands(isPlaying: Boolean): Player.Commands {
    val readOnly = MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_PLAYER_COMMANDS
    return if (isPlaying) readOnly.buildUpon().addQueueNavigation().build() else readOnly
}

@UnstableApi
private fun Player.Commands.Builder.addQueueNavigation() =
    add(Player.COMMAND_SEEK_TO_NEXT)
        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        .add(Player.COMMAND_SEEK_TO_PREVIOUS)
        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)

@UnstableApi
private class QueueForwardingPlayer(
    player: Player,
    private val mainHandler: Handler,
) : ForwardingPlayer(player) {

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands()
            .buildUpon()
            .addQueueNavigation()
            .build()

    override fun isCommandAvailable(command: Int): Boolean =
        when (command) {
            COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            -> true
            else -> super.isCommandAvailable(command)
        }

    override fun hasNextMediaItem(): Boolean = true

    override fun hasPreviousMediaItem(): Boolean = true

    override fun seekToNext() {
        mainHandler.post { PlaybackCommandBridge.onNext?.invoke() }
    }

    override fun seekToNextMediaItem() {
        mainHandler.post { PlaybackCommandBridge.onNext?.invoke() }
    }

    override fun seekToPrevious() {
        mainHandler.post { PlaybackCommandBridge.onPrevious?.invoke() }
    }

    override fun seekToPreviousMediaItem() {
        mainHandler.post { PlaybackCommandBridge.onPrevious?.invoke() }
    }
}
