package dev.soundwave.app.data.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Live loudness normalisation for SoundCloud streams.
 *
 * SoundCloud does not ship ReplayGain tags, so the gain is measured from the
 * decoded PCM instead: a slow RMS follower targets a comfortable level and a
 * soft-knee tanh limiter prevents harsh digital clipping on loud peaks.
 */
@UnstableApi
class ReplayGainProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = true

    private var smoothedRms = 0.08f
    private var gain = 1f
    private var scratchSamples = ShortArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: java.nio.ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return

        val output = replaceOutputBuffer(size)
        if (!enabled) {
            resetGain()
            output.put(inputBuffer)
            output.flip()
            return
        }

        output.order(ByteOrder.nativeOrder())
        inputBuffer.order(ByteOrder.nativeOrder())

        val inputShorts = inputBuffer.asShortBuffer()
        val count = inputShorts.remaining()
        if (scratchSamples.size < count) {
            scratchSamples = ShortArray(count)
        }
        val samples = scratchSamples
        inputShorts.get(samples, 0, count)

        if (count > 0) {
            var sum = 0.0
            for (i in 0 until count) {
                val value = samples[i] / 32768.0
                sum += value * value
            }
            val rms = sqrt(sum / count).toFloat()
            smoothedRms = smoothedRms * 0.94f + rms * 0.06f

            val targetGain = if (smoothedRms < 0.004f) {
                1f
            } else {
                (TARGET_RMS / smoothedRms).coerceIn(0.5f, 2.0f)
            }
            gain += (targetGain - gain) * 0.12f
            gain = gain.coerceIn(0.5f, 2.0f)
        }

        val appliedGain = gain
        val outShorts = output.asShortBuffer()
        for (i in 0 until count) {
            val normalized = (samples[i] / 32768f) * appliedGain
            val limited = softLimit(normalized)
            val pcm = (limited * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            outShorts.put(pcm)
        }

        inputBuffer.position(inputBuffer.limit())
        output.position(count * 2)
        output.flip()
    }

    private fun softLimit(x: Float): Float {
        val ax = abs(x)
        if (ax <= KNEE_THRESHOLD) return x
        val excess = (ax - KNEE_THRESHOLD) / (1f - KNEE_THRESHOLD)
        return sign(x) * (KNEE_THRESHOLD + (1f - KNEE_THRESHOLD) * tanh(excess))
    }

    // ExoPlayer can flush the processor without resetting/reconfiguring it
    // when it seeks or switches between two streams with the same format.
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) = resetGain()

    override fun onReset() {
        resetGain()
        scratchSamples = ShortArray(0)
    }

    private fun resetGain() {
        smoothedRms = 0.08f
        gain = 1f
    }

    private companion object {
        const val TARGET_RMS = 0.12f
        const val KNEE_THRESHOLD = 0.85f
    }
}
