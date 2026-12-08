package dev.soundwave.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Shared motion tokens for SoundWave.
 *
 * All transitions animate GPU-composited properties (`translation`, `scale`,
 * `alpha`) using expressive ease-out / drawer curves and physical springs.
 */
object MotionTokens {
    /** Ultra-snappy exponential ease-out: 80% of motion lands in first ~85ms. */
    val EaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** Snappy sheet/player curve with instant initial takeoff. */
    val EaseDrawer = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** Instant tactile spring for press/release and play/pause. */
    val SpringSnappy = spring<Float>(dampingRatio = 0.84f, stiffness = 750f)

    /** Crisp bouncy spring for likes and tab icon pops. */
    val SpringBouncy = spring<Float>(dampingRatio = 0.62f, stiffness = 620f)

    /** Snappy spring for hero artwork breathe on play/pause. */
    val SpringArtwork = spring<Float>(dampingRatio = 0.78f, stiffness = 460f)

    /** Physical gesture rebound spring for swipe-to-dismiss & miniplayer drag. */
    val SpringGesture = spring<Float>(dampingRatio = 0.84f, stiffness = 560f)

    const val DURATION_FAST_MS = 100
    const val DURATION_TAB_MS = 150
    const val DURATION_OVERLAY_ENTER_MS = 220
    const val DURATION_OVERLAY_EXIT_MS = 170
    const val DURATION_PLAYER_ENTER_MS = 240
    const val DURATION_PLAYER_EXIT_MS = 190

    fun <T> easeOutTween(durationMs: Int = DURATION_TAB_MS) =
        tween<T>(durationMillis = durationMs, easing = EaseOut)

    fun <T> drawerTween(durationMs: Int = DURATION_PLAYER_ENTER_MS) =
        tween<T>(durationMillis = durationMs, easing = EaseDrawer)
}

/**
 * Zero-recomposition GPU press scale backed by [Modifier.Node] + [placeWithLayer].
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.94f,
): Modifier = this then PressScaleElement(interactionSource, pressedScale)

private data class PressScaleElement(
    val interactionSource: InteractionSource,
    val pressedScale: Float,
) : ModifierNodeElement<PressScaleNode>() {
    override fun create(): PressScaleNode = PressScaleNode(interactionSource, pressedScale)

    override fun update(node: PressScaleNode) {
        node.updateParams(interactionSource, pressedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
        properties["pressedScale"] = pressedScale
    }
}

private class PressScaleNode(
    private var interactionSource: InteractionSource,
    private var pressedScale: Float,
) : Modifier.Node(), LayoutModifierNode {

    private val scale = Animatable(1f)
    private var collectJob: Job? = null
    private var pressCount = 0

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        pressCount = 0
    }

    fun updateParams(newSource: InteractionSource, newPressedScale: Float) {
        pressedScale = newPressedScale
        if (interactionSource !== newSource) {
            interactionSource = newSource
            if (isAttached) startCollecting()
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        pressCount = 0
        collectJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        pressCount++
                        launch { scale.animateTo(pressedScale, MotionTokens.SpringSnappy) }
                    }

                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressCount = (pressCount - 1).coerceAtLeast(0)
                        if (pressCount == 0) {
                            launch { scale.animateTo(1f, MotionTokens.SpringSnappy) }
                        }
                    }
                }
            }
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
        }
    }
}

/**
 * Zero-recomposition heart/like pop (`0.78 -> 1.26 -> 1.0`) backed by [Modifier.Node].
 * Launches zero coroutines during list scrolling; only animates when [liked] changes.
 */
fun Modifier.likePopScale(liked: Boolean): Modifier = this then LikePopElement(liked)

private data class LikePopElement(val liked: Boolean) : ModifierNodeElement<LikePopNode>() {
    override fun create(): LikePopNode = LikePopNode(liked)

    override fun update(node: LikePopNode) {
        node.updateLiked(liked)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "likePopScale"
        properties["liked"] = liked
    }
}

private class LikePopNode(
    private var lastLiked: Boolean,
) : Modifier.Node(), LayoutModifierNode {

    private val scale = Animatable(1f)
    private var animJob: Job? = null

    fun updateLiked(liked: Boolean) {
        if (liked == lastLiked) return
        lastLiked = liked
        if (!isAttached) return
        animJob?.cancel()
        animJob = coroutineScope.launch {
            if (liked) {
                scale.snapTo(0.78f)
                scale.animateTo(1.26f, MotionTokens.easeOutTween(130))
                scale.animateTo(1f, MotionTokens.SpringBouncy)
            } else {
                scale.animateTo(0.88f, MotionTokens.easeOutTween(90))
                scale.animateTo(1f, MotionTokens.SpringSnappy)
            }
        }
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
        }
    }
}

/**
 * Smooth vertical reveal for bottom sheet content (Audio Lab, Queue, Track Info, etc.).
 */
@Composable
fun SheetEntrance(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, MotionTokens.easeOutTween(150))
    }
    Box(
        modifier = modifier.graphicsLayer {
            val p = progress.value
            alpha = 0.4f + 0.6f * p
            translationY = (1f - p) * 12.dp.toPx()
        },
    ) {
        content()
    }
}
