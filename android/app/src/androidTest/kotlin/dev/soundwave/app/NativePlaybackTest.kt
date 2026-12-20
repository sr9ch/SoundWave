package dev.soundwave.app

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.playback.AudioPlayer
import dev.soundwave.app.data.playback.Media3AudioPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.sc_ffi.ScClient
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class NativePlaybackTest {
    @Test fun packagedRustClientIsCallableWithoutNetwork() {
        runBlocking {
            ScClient().use { client ->
                val fixture = "a".repeat(32)
                client.setClientId(fixture)
                assertEquals(fixture, client.clientId())
                assertNull(client.sessionInfo())
            }
        }
    }

    @Test fun silentLocalTrackSeeksWhileBindingAndFinishes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeFalse("Avoid interrupting other music", context.getSystemService(AudioManager::class.java).isMusicActive)
        // Android 15+ denies audio focus to a background test process. Exercise the same
        // foreground playback start as a tap in the app, without opening a real account.
        ActivityScenario.launch(ComponentActivity::class.java).use {
            playSilentTrack(context)
        }
    }

    private fun playSilentTrack(context: Context) {
        val file = File.createTempFile("silence", ".wav", context.cacheDir)
        try {
            // 2 seconds of silent PCM, mono, 8 kHz, 16 bits.
            val bytes = ByteBuffer.allocate(44 + 32_000).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + 32_000).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000)
                .putShort(2).putShort(16).put("data".toByteArray()).putInt(32_000).array()
            file.writeBytes(bytes)
            runBlocking {
                withContext(Dispatchers.Main) {
                    val player = Media3AudioPlayer(context)
                    val prepared = CompletableDeferred<Unit>()
                    val ended = CompletableDeferred<Unit>()
                    try {
                        player.listener = object : AudioPlayer.Listener {
                            override fun onProgress(positionMs: Long, durationMs: Long) {
                                if (positionMs >= 800L && durationMs > 0) prepared.complete(Unit)
                            }
                            override fun onEnded() { ended.complete(Unit) }
                            override fun onError(message: String) {
                                prepared.completeExceptionally(AssertionError(message))
                                ended.completeExceptionally(AssertionError(message))
                            }
                        }
                        player.play(Uri.fromFile(file).toString())
                        player.pause()
                        player.seekTo(800L)
                        withTimeout(10_000) { prepared.await() }
                        player.resume()
                        withTimeout(10_000) { ended.await() }
                    } finally {
                        player.stop()
                        player.release()
                    }
                }
            }
        } finally {
            file.delete()
        }
    }
}
