package dev.soundwave.app.data.playback

import android.media.audiofx.Equalizer
import android.util.Log
import androidx.media3.common.util.UnstableApi
import dev.soundwave.app.BuildConfig
import kotlin.math.ln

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

    private var eqEnabled: Boolean = false

    private var eqBandsDb = FloatArray(targetFrequenciesHz.size)

    private var replayGainEnabled: Boolean = true

    private var equalizer: Equalizer? = null
    private var activeReplayGain: ReplayGainProcessor? = null

    fun attach(audioSessionId: Int, replayGainProcessor: ReplayGainProcessor) {
        synchronized(lock) {
            releaseEqualizerLocked()
            activeReplayGain = replayGainProcessor
            replayGainProcessor.enabled = replayGainEnabled
            // An unset session must never attach the EQ to the global mix.
            if (audioSessionId <= 0) return
            try {
                val effect = Equalizer(0, audioSessionId)
                equalizer = effect
                runCatching { effect.enabled = eqEnabled }
                applyEqualizerLocked(effect)
                if (BuildConfig.DEBUG) {
                    Log.i(TAG, "equalizer attached: session=$audioSessionId bands=${effect.numberOfBands}")
                }
            } catch (error: Exception) {
                releaseEqualizerLocked()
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
                bandsDb.getOrNull(index)?.takeIf { it.isFinite() } ?: 0f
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
        if (range.size < 2 || range[0] > range[1]) return
        val minLevel = range[0].toInt()
        val maxLevel = range[1].toInt()
        val count = runCatching { effect.numberOfBands.toInt() }.getOrDefault(0)
        for (index in 0 until count) {
            val band = index.toShort()
            val centerHz = runCatching { effect.getCenterFreq(band) / 1000f }.getOrNull() ?: continue
            val millibels = (gainAtFrequency(centerHz, eqBandsDb) * 100f)
                .toInt()
                .coerceIn(minLevel, maxLevel)
            runCatching { effect.setBandLevel(band, millibels.toShort()) }
        }
    }

    // Hardware EQs may have fewer or more than five bands. Sample the whole
    // slider curve on a logarithmic frequency axis so treble is never dropped.
    internal fun gainAtFrequency(centerHz: Float, bandsDb: FloatArray): Float {
        val upper = targetFrequenciesHz.indexOfFirst { it >= centerHz }
        if (upper < 0) return bandsDb.last()
        if (upper == 0) return bandsDb.first()
        val lower = upper - 1
        val base = targetFrequenciesHz[lower]
        val weight = ln(centerHz / base) / ln(targetFrequenciesHz[upper] / base)
        return bandsDb[lower] + (bandsDb[upper] - bandsDb[lower]) * weight
    }

    private fun releaseEqualizerLocked() {
        runCatching { equalizer?.release() }
        equalizer = null
    }
}
