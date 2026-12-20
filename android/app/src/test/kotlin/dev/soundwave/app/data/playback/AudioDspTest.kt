package dev.soundwave.app.data.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class AudioDspTest {
    @Test
    fun nativeBandsSampleTheWholeEqualizerCurve() {
        val levels = floatArrayOf(6f, 4f, -3f, 2f, 8f)
        // A three-band device must still reach the treble slider.
        assertEquals(6f, AudioDspController.gainAtFrequency(30f, levels), 0.001f)
        assertEquals(-3f, AudioDspController.gainAtFrequency(910f, levels), 0.001f)
        assertEquals(8f, AudioDspController.gainAtFrequency(16000f, levels), 0.001f)
        val between = sqrt(910f * 3600f)
        assertEquals(-0.5f, AudioDspController.gainAtFrequency(between, levels), 0.001f)
    }

    @Test
    fun flushDoesNotCarryGainFromPreviousTrack() {
        val processor = newProcessor()
        val input = shortArrayOf(-10_000, 10_000)
        val first = processor.process(input)
        repeat(64) { processor.process(shortArrayOf(32_000, -32_000)) }
        val attenuated = processor.process(input)
        assertTrue(attenuated[1] < first[1])

        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertArrayEquals(first, processor.process(input))
    }

    @Test
    fun bypassPreservesPcmIncludingExtremesAndResetsGain() {
        val processor = newProcessor()
        val input = shortArrayOf(0, -8192, Short.MIN_VALUE, Short.MAX_VALUE)
        val first = processor.process(input)
        repeat(64) { processor.process(input) }
        processor.enabled = false
        assertArrayEquals(input, processor.process(input))
        processor.enabled = true
        assertArrayEquals(first, processor.process(input))
    }

    private fun newProcessor() = ReplayGainProcessor().apply {
        configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun ReplayGainProcessor.process(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(samples)
        queueInput(input)
        assertEquals(0, input.remaining())
        val pcm = output.order(ByteOrder.nativeOrder()).asShortBuffer()
        assertEquals(samples.size, pcm.remaining())
        return ShortArray(pcm.remaining()).also { pcm.get(it) }
    }
}
