package dev.soundwave.app

import android.app.Notification
import android.app.NotificationManager
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.Player
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.playback.Media3AudioPlayer
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.playback.PlaybackCommandBridge
import dev.soundwave.app.playback.widgetPlayerCommands
import dev.soundwave.app.ui.state.SoundWaveViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Exercise the framework controller against our own PlaybackService, without global media keys. */
@RunWith(AndroidJUnit4::class)
class PlaybackSessionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val commands = LinkedBlockingQueue<Int>()

    @Test fun widgetMayOnlyNavigateAnActiveQueue() {
        val baseline = ConnectionResult.DEFAULT_UNTRUSTED_PLAYER_COMMANDS
        assertEquals(baseline, widgetPlayerCommands(isPlaying = false))
        val active = widgetPlayerCommands(isPlaying = true)
        val navigation = listOf(
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
        assertEquals(baseline.size() + navigation.size, active.size())
        navigation.forEach { assertTrue(active.contains(it)) }
        for (i in 0 until baseline.size()) assertTrue(active.contains(baseline.get(i)))
    }

    @Test fun frameworkTransportAndMediaButtonsEachNavigateExactlyOnce() {
        ActivityScenario.launch(ComponentActivity::class.java).use {
            val audio = File.createTempFile("session-test-", ".wav", context.cacheDir)
            val previousNext = PlaybackCommandBridge.onNext
            val previousBack = PlaybackCommandBridge.onPrevious
            var player: Media3AudioPlayer? = null
            try {
                // A single, paused item has no native neighbours. Navigation must reach the VM bridge.
                audio.writeBytes(silentWave())
                instrumentation.runOnMainSync {
                    PlaybackCommandBridge.onNext = { commands.add(KeyEvent.KEYCODE_MEDIA_NEXT) }
                    PlaybackCommandBridge.onPrevious = { commands.add(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                    val testPlayer = Media3AudioPlayer(context)
                    player = testPlayer
                    testPlayer.play(Uri.fromFile(audio).toString(), playWhenReady = false, title = audio.name)
                }
                val controller = awaitOwnSession(audio.name)
                val actions = checkNotNull(controller.playbackState).actions
                assertTrue("Next not advertised", actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
                assertTrue("Previous not advertised", actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)

                controller.transportControls.skipToNext()
                expectOne(KeyEvent.KEYCODE_MEDIA_NEXT)
                controller.transportControls.skipToPrevious()
                expectOne(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                for (key in listOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS)) {
                    val now = SystemClock.uptimeMillis()
                    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0)
                    controller.dispatchMediaButtonEvent(down)
                    controller.dispatchMediaButtonEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
                    expectOne(key)
                }
            } finally {
                instrumentation.runOnMainSync {
                    PlaybackCommandBridge.onNext = previousNext
                    PlaybackCommandBridge.onPrevious = previousBack
                    player?.stop()
                    player?.release()
                }
                audio.delete()
            }
        }
    }

    @Test fun consecutiveSkipsKeepTheSessionAndStartAudioWithoutAnotherPlayCommand() {
        assumeFalse("Avoid interrupting other music", context.getSystemService(AudioManager::class.java).isMusicActive)
        val audio = File.createTempFile("skip", ".aac", context.cacheDir)
        try {
            // Silent AAC-LC (ADTS, 44.1 kHz stereo) exercises the platform decoder without the network.
            val frame = intArrayOf(0xff, 0xf1, 0x50, 0x80, 1, 0xbf, 0xfc, 0x21, 0x10, 4, 0x60, 0x8c, 0x1c)
            audio.writeBytes(ByteArray(frame.size * 220) { frame[it % frame.size].toByte() })
            val catalog = object : CatalogRepository by DemoCatalogRepository() {
                override suspend fun getStreamUrl(trackId: String) = Uri.fromFile(audio).toString()
            }
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                lateinit var model: SoundWaveViewModel
                val player = Media3AudioPlayer(context)
                scenario.onActivity { activity ->
                    model = ViewModelProvider(activity, viewModelFactory {
                        initializer { SoundWaveViewModel(catalog, player) }
                    })[SoundWaveViewModel::class.java]
                }
                val states = LinkedBlockingQueue<Int>()
                val callback = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        state?.let { states.add(it.state) }
                    }
                }
                var controller: MediaController? = null
                try {
                    runBlocking { withTimeout(5_000) { model.uiState.first { "t2" in it.tracksById } } }
                    scenario.onActivity { model.playTrack("t1", listOf("t1", "t2", "t3", "t4")) }
                    controller = awaitOwnSession(model.uiState.value.currentTrack!!.title, PlaybackState.STATE_PLAYING)
                    controller.registerCallback(callback, Handler(Looper.getMainLooper()))
                    repeat(4) { index ->
                        scenario.onActivity { if (index % 2 == 0) model.skipNext() else model.skipPrevious() }
                        runBlocking { withTimeout(5_000) { model.playbackPositionMs.first { it > 200 } } }
                        assertEquals(if (index % 2 == 0) "t2" else "t1", model.uiState.value.currentTrackId)
                        assertTrue(model.uiState.value.isPlaying)
                    }
                    assertTrue("System session never played", PlaybackState.STATE_PLAYING in states)
                    assertFalse("Lost playback session while switching: $states", PlaybackState.STATE_NONE in states)
                } finally {
                    controller?.unregisterCallback(callback)
                    instrumentation.runOnMainSync { player.stop() }
                }
            }
        } finally {
            audio.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun awaitOwnSession(title: String, expectedState: Int = PlaybackState.STATE_PAUSED): MediaController {
        // Only this application's MediaStyle notification. No notification listener or session scan.
        val notifications = context.getSystemService(NotificationManager::class.java)
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            for (entry in notifications.activeNotifications) {
                if (entry.packageName != context.packageName) continue
                val token = entry.notification.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                    ?: continue
                val controller = MediaController(context, token)
                if (controller.packageName == context.packageName &&
                    controller.metadata?.description?.title?.toString() == title &&
                    controller.playbackState?.state == expectedState
                ) return controller
            }
            SystemClock.sleep(50L)
        }
        throw AssertionError("PlaybackService did not publish the test track in state $expectedState")
    }

    private fun expectOne(expected: Int) {
        val name = KeyEvent.keyCodeToString(expected)
        assertEquals(name, expected, commands.poll(5, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        assertNull("Duplicate command after $name", commands.poll(300, TimeUnit.MILLISECONDS))
    }

    private fun silentWave(): ByteArray {
        val bytes = 16_000 // One second of 8 kHz, 16-bit mono PCM.
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes).array()
    }
}
