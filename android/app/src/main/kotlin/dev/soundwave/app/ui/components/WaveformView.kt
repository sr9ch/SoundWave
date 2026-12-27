package dev.soundwave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentStrong
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

private data class CommentPin(val fraction: Float, val color: Color)

/**
 * SoundCloud signature mirrored interactive waveform scrubber.
 * Supports tap-to-seek, continuous horizontal scrubbing with live timestamp readout,
 * and spatially clustered timed-comment indicator dots (max ~16 well-spaced markers).
 */
@Composable
fun WaveformScrubber(
    waveform: List<Float>,
    positionMsProvider: () -> Long,
    durationMs: Long,
    comments: List<TimedComment>,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 74.dp,
) {
    var isDragging by remember(waveform, durationMs) { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val seek by rememberUpdatedState(onSeekFraction)
    val resources = LocalResources.current
    val colors = LocalSoundWaveColors.current

    // Downsample comment markers to well-spaced pins so 200+ comments stay clean.
    val commentPins = remember(comments, durationMs) {
        if (durationMs <= 0L || comments.isEmpty()) {
            emptyList()
        } else {
            val minGap = 0.055f
            val pins = ArrayList<CommentPin>(16)
            var lastFrac = -1f
            for (c in comments.sortedBy { it.timestampMs }) {
                val frac = (c.timestampMs.toFloat() / durationMs.toFloat()).coerceIn(0.02f, 0.98f)
                if (frac - lastFrac >= minGap) {
                    pins.add(CommentPin(frac, c.avatarColor))
                    lastFrac = frac
                    if (pins.size >= 16) break
                }
            }
            pins
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .semantics {
                    contentDescription = resources.getString(R.string.waveform_description, formatDuration(durationMs))
                    if (durationMs > 0) {
                        val fraction = if (isDragging) dragFraction else positionMsProvider().toFloat() / durationMs
                        progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
                        setProgress { value ->
                            if (!value.isFinite()) return@setProgress false
                            seek(value.coerceIn(0f, 1f))
                            true
                        }
                    }
                }
                .pointerInput(waveform, durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs <= 0L || size.width == 0) return@detectTapGestures
                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        seek(frac)
                    }
                }
                .pointerInput(waveform, durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            seek(dragFraction)
                            isDragging = false
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                }
                .drawWithCache {
                    if (waveform.isEmpty() || size.width < 2f || size.height == 0f) {
                        return@drawWithCache onDrawBehind {}
                    }
                    // Resample at screen density. A fixed gap can push the last bars
                    // past the right edge on small displays or long waveforms.
                    val count = (size.width / 2.6.dp.toPx()).toInt().coerceIn(2, 320)
                    val stride = size.width / count
                    val barWidth = stride * 0.72f
                    val splitY = size.height * 0.71f
                    val upperBottom = splitY - 0.6.dp.toPx()
                    val lowerTop = splitY + 0.6.dp.toPx()
                    val outerR = 3.8.dp.toPx()
                    val innerR = 2.4.dp.toPx()
                    val playheadPad = 2.dp.toPx()
                    val dragStroke = 2.dp.toPx()
                    val normalStroke = 1.dp.toPx()
                    val unplayedReflection = colors.textPrimary.copy(alpha = 0.42f)
                    val amplitudes = FloatArray(count) { i ->
                        val index = i.toFloat() / (count - 1) * waveform.lastIndex
                        val left = index.toInt()
                        val a = waveform[left]
                        val b = waveform[(left + 1).coerceAtMost(waveform.lastIndex)]
                        (a + (b - a) * (index - left)).coerceIn(0.08f, 1f)
                    }

                    onDrawBehind {
                        val frac = if (isDragging) {
                            dragFraction
                        } else if (durationMs > 0L) {
                            (positionMsProvider().toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val playedBars = frac * count

                        for (idx in 0 until count) {
                            val x = (idx + 0.5f) * stride
                            val amp = amplitudes[idx]
                            val isPlayed = idx + 0.5f <= playedBars
                            drawLine(
                                color = if (isPlayed) colors.accent else colors.textPrimary,
                                start = Offset(x, upperBottom * (1f - amp)),
                                end = Offset(x, upperBottom),
                                strokeWidth = barWidth,
                                cap = StrokeCap.Butt,
                            )
                            drawLine(
                                color = if (isPlayed) colors.accent.copy(alpha = 0.4f) else unplayedReflection,
                                start = Offset(x, lowerTop),
                                end = Offset(x, lowerTop + (size.height - lowerTop) * amp),
                                strokeWidth = barWidth,
                                cap = StrokeCap.Butt,
                            )
                        }

                        for (i in commentPins.indices) {
                            val pin = commentPins[i]
                            val cx = pin.fraction * size.width
                            drawCircle(
                                color = colors.bgCanvas,
                                radius = outerR,
                                center = Offset(cx, splitY),
                            )
                            drawCircle(
                                color = pin.color,
                                radius = innerR,
                                center = Offset(cx, splitY),
                            )
                        }

                        val playheadX = (frac * size.width).coerceIn(1f, size.width - 1f)
                        drawLine(
                            color = colors.textPrimary,
                            start = Offset(playheadX, playheadPad),
                            end = Offset(playheadX, size.height - playheadPad),
                            strokeWidth = if (isDragging) dragStroke else normalStroke,
                        )
                    }
                },
        ) {
            if (isDragging) {
                val dragMs = (durationMs * dragFraction).toLong()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .background(SurfaceElevated.copy(alpha = 0.94f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "${formatDuration(dragMs)} / ${formatDuration(durationMs)}",
                        style = TabularTelemetryStyle,
                        color = Accent,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 4.dp)
                .background(colors.bgCanvas.copy(alpha = 0.8f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LiveElapsedTimeLabel(
                positionMsProvider = positionMsProvider,
                durationMs = durationMs,
                isDragging = isDragging,
                dragFractionProvider = { dragFraction },
            )
            Text("/", style = TabularTelemetryStyle, color = TextSecondary)
            Text(
                text = formatDuration(durationMs),
                style = TabularTelemetryStyle,
                color = TextPrimary,
            )
        }
    }
}

@Composable
private fun LiveElapsedTimeLabel(
    positionMsProvider: () -> Long,
    durationMs: Long,
    isDragging: Boolean,
    dragFractionProvider: () -> Float,
) {
    val displayedSec by remember(positionMsProvider, durationMs, isDragging, dragFractionProvider) {
        derivedStateOf {
            if (isDragging) {
                ((durationMs * dragFractionProvider()).toLong() / 1000L).coerceAtLeast(0L)
            } else {
                (positionMsProvider() / 1000L).coerceAtLeast(0L)
            }
        }
    }
    Text(
        text = formatDuration(displayedSec * 1000L),
        style = TabularTelemetryStyle,
        color = AccentStrong,
    )
}

/**
 * Compact static/live waveform preview for Feed cards.
 */
@Composable
fun MiniWaveformPreview(
    waveform: List<Float>,
    progressFractionProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val accent = LocalSoundWaveColors.current.accentOnArtwork
    val sampled = remember(waveform) {
        val target = 36
        if (waveform.size <= target) waveform
        else List(target) { i -> waveform[(i * waveform.size) / target] }
    }
    Box(
        modifier = modifier.drawWithCache {
            if (sampled.isEmpty() || size.width <= 0f || size.height <= 0f) {
                return@drawWithCache onDrawBehind {}
            }
            val count = sampled.size
            val gap = minOf(2.dp.toPx(), size.width / (count * 2f))
            val barW = (size.width - gap * (count - 1)) / count
            val halfBar = barW * 0.5f
            val midY = size.height * 0.72f
            val minUpper = 3.dp.toPx()
            val minLower = 1.5.dp.toPx()
            val upperBottom = midY - halfBar
            val lowerTop = midY + 1.dp.toPx() + halfBar
            val xs = FloatArray(count)
            val upperTops = FloatArray(count)
            val lowerBottoms = FloatArray(count)
            for (idx in 0 until count) {
                val amp = sampled[idx]
                xs[idx] = idx * (barW + gap) + halfBar
                val h = (amp * midY * 0.92f).coerceAtLeast(minUpper)
                val lower = (amp * (size.height - midY) * 0.7f).coerceAtLeast(minLower)
                upperTops[idx] = (midY - h + halfBar).coerceAtMost(upperBottom)
                lowerBottoms[idx] = (midY + 1.dp.toPx() + lower - halfBar).coerceAtLeast(lowerTop)
            }
            val unplayedTop = Color.White.copy(alpha = 0.55f)
            val playedBottom = accent.copy(alpha = 0.42f)
            val unplayedBottom = Color.White.copy(alpha = 0.20f)

            onDrawBehind {
                val playedIdx = progressFractionProvider().coerceIn(0f, 1f) * count
                for (idx in 0 until count) {
                    val x = xs[idx]
                    val played = idx < playedIdx
                    drawLine(
                        color = if (played) accent else unplayedTop,
                        start = Offset(x, upperTops[idx]),
                        end = Offset(x, upperBottom),
                        strokeWidth = barW,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = if (played) playedBottom else unplayedBottom,
                        start = Offset(x, lowerTop),
                        end = Offset(x, lowerBottoms[idx]),
                        strokeWidth = barW,
                        cap = StrokeCap.Round,
                    )
                }
            }
        },
    )
}
