package dev.soundwave.app.ui.screens

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import java.time.LocalDate
import java.time.Month
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

internal fun isWinterBreak(date: LocalDate): Boolean =
    (date.month == Month.DECEMBER && date.dayOfMonth >= 20) ||
        (date.month == Month.JANUARY && date.dayOfMonth <= 14)

/** Keep the daily mix and the toolbar on the same local date without a polling timer. */
@Composable
internal fun rememberHomeDate(): LocalDate {
    val context = LocalContext.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { today = LocalDate.now() }
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        today = LocalDate.now()
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    return today
}

private class Flake(
    val x: Float, val start: Float, val falls: Int,
    val radius: Float, val alpha: Float,
    val sway: Float, val phase: Float, val waves: Int,
)

@Composable
internal fun Modifier.toolbarSnow(today: LocalDate): Modifier {
    if (!isWinterBreak(today)) return this
    // Compose observes changes to the system duration scale. Never start a clock at zero.
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    if (scale <= 0f || !ValueAnimator.areAnimatorsEnabled()) return this

    val dark = LocalSoundWaveColors.current.dark
    val progress = rememberInfiniteTransition(label = "Toolbar snow").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(36_000, easing = LinearEasing)),
        label = "Snow drift",
    )
    return drawWithCache {
        val tint = if (dark) Color(0xFFE5F3FF) else Color(0xFF527799)
        val count = (size.width / 12.dp.toPx()).roundToInt().coerceIn(8, 80)
        val random = Random(42)
        val turn = (2 * PI).toFloat()
        val fade = 6.dp.toPx()
        // Whole numbers of falls and sways make the cycle seamless, even for the nearest flakes.
        val flakes = Array(count) { index ->
            val depth = random.nextFloat()
            Flake(
                x = (index + random.nextFloat()) * size.width / count,
                start = random.nextFloat(),
                falls = 4 + (depth * 5).roundToInt(),
                radius = (0.65f + depth * 1.15f).dp.toPx(),
                alpha = if (dark) 0.26f + depth * 0.39f else 0.20f + depth * 0.29f,
                sway = (3f + random.nextFloat() * 6f).dp.toPx(),
                phase = random.nextFloat() * turn,
                waves = random.nextInt(4, 9),
            )
        }
        onDrawBehind {
            // Read only in the draw phase. No recomposition, particle construction or RNG per frame.
            val t = progress.value
            val angle = t * turn
            clipRect {
                for (flake in flakes) {
                    val y = ((flake.start + t * flake.falls) % 1f) * size.height
                    val x = flake.x + flake.sway * sin(flake.phase + angle * flake.waves)
                    val alpha = flake.alpha * (minOf(y, size.height - y) / fade).coerceAtMost(1f)
                    val center = Offset(x, y)
                    drawCircle(tint, flake.radius * 1.65f, center, alpha * 0.16f)
                    drawCircle(tint, flake.radius, center, alpha)
                }
            }
        }
    }
}
