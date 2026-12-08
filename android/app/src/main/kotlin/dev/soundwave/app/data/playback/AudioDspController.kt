package dev.soundwave.app.data.playback

import android.media.audiofx.Equalizer
import android.util.Log
import androidx.media3.common.util.UnstableApi
import dev.soundwave.app.BuildConfig
import kotlin.math.abs

/**
 * Owns the platform equalizer attached to the playback AudioTrack and forwards
 * ReplayGain toggles to the active [ReplayGainProcessor].
 *
 * Synchronized so concurrent calls from UI (ViewModel) and PlaybackService
 * lifecycle never race on native Equalizer handles.
 */
@UnstableApi
object AudioDspController {

    private const val TAG = "SoundWaveDsp"

    private val targetFrequenciesHz = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
    private val lock = Any()

    @Volatile
    private var eqEnabled: Boolean = false

    @Volatile
    private var eqBandsDb: FloatArray = floatArrayOf(0f, 0f, 0f, 0f, 0f)

    @Volatile
    private var replayGainEnabled: Boolean = true

    private var equalizer: Equalizer? = null
    private var activeReplayGain: ReplayGainProcessor? = null

    fun attach(audioSessionId: Int, replayGainProcessor: ReplayGainProcessor) {
        synchronized(lock) {
            releaseEqualizerLocked()
            activeReplayGain = replayGainProcessor
            replayGainProcessor.enabled = replayGainEnabled
            try {
                equalizer = Equalizer(0, audioSessionId).also { effect ->
                    runCatching { effect.enabled = eqEnabled }
                    applyEqualizerLocked(effect)
                }
                if (BuildConfig.DEBUG) {
                    Log.i(TAG, "equalizer attached: session=$audioSessionId bands=${equalizer?.numberOfBands}")
                }
            } catch (error: Exception) {
                equalizer = null
                Log.w(TAG, "equalizer unavailable: ${error.message}")
            }
        }
    }

    fun detach() {
        synchronized(lock) {
            releaseEqualizerLocked()
            activeReplayGain = null
        }
    }

    fun setEqualizer(enabled: Boolean, bandsDb: List<Float>) {
        synchronized(lock) {
            eqEnabled = enabled
            eqBandsDb = FloatArray(targetFrequenciesHz.size) { index ->
                bandsDb.getOrElse(index) { 0f }
            }
            equalizer?.let { effect ->
                runCatching { effect.enabled = enabled }
                applyEqualizerLocked(effect)
            }
        }
    }

    fun setReplayGainEnabled(enabled: Boolean) {
        synchronized(lock) {
            replayGainEnabled = enabled
            activeReplayGain?.enabled = enabled
        }
    }

    private fun applyEqualizerLocked(effect: Equalizer) {
        if (!eqEnabled) return
        val range = runCatching { effect.bandLevelRange }.getOrNull() ?: return
        if (range.size < 2) return
        val minLevel = range[0].toInt()
        val maxLevel = range[1].toInt()
        val usedBands = mutableSetOf<Short>()

        targetFrequenciesHz.forEachIndexed { index, frequencyHz ->
            val band = nearestBand(effect, frequencyHz, usedBands) ?: return@forEachIndexed
            usedBands += band
            val millibels = (eqBandsDb.getOrElse(index) { 0f } * 100f)
                .toInt()
                .coerceIn(minLevel, maxLevel)
            runCatching { effect.setBandLevel(band, millibels.toShort()) }
        }
    }

    private fun nearestBand(effect: Equalizer, frequencyHz: Float, excluded: Set<Short>): Short? {
        val count = runCatching { effect.numberOfBands.toInt() }.getOrDefault(0)
        var bestBand: Short? = null
        var bestDistance = Float.MAX_VALUE
        for (band in 0 until count) {
            val shortBand = band.toShort()
            if (shortBand in excluded) continue
            val centerHz = runCatching { effect.getCenterFreq(shortBand) / 1000f }.getOrNull() ?: continue
            val distance = abs(centerHz - frequencyHz)
            if (distance < bestDistance) {
                bestDistance = distance
                bestBand = shortBand
            }
        }
        return bestBand
    }

    private fun releaseEqualizerLocked() {
        runCatching { equalizer?.release() }
        equalizer = null
    }
}
