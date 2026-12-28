package dev.soundwave.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.HowToReg
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.theme.likePopScale
import kotlinx.coroutines.launch

@Composable
fun MiniPlayerBar(
    track: Track,
    isPlaying: Boolean,
    positionMsProvider: () -> Long,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleLike: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    isFollowingArtist: Boolean?,
    onToggleArtistFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dragOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val resources = LocalResources.current
    val colors = LocalSoundWaveColors.current
    val surface = remember(colors) { Brush.horizontalGradient(listOf(colors.surfaceElevated, colors.surfaceBase)) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .heightIn(min = 56.dp)
            .testTag("mini_player")
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(resources.getString(R.string.previous_track)) { onSkipPrevious(); true },
                    CustomAccessibilityAction(resources.getString(R.string.next_track)) { onSkipNext(); true },
                )
            }
            .clip(CircleShape)
            .background(surface)
            .border(1.dp, TextPrimary.copy(alpha = 0.18f), CircleShape)
            .pointerInput(onExpand) {
                var distance = 0f
                detectVerticalDragGestures(
                    onDragStart = { distance = 0f },
                    onVerticalDrag = { _, delta -> distance += delta },
                    onDragEnd = { if (distance < -32.dp.toPx()) onExpand() },
                )
            }
            .pointerInput(onSkipNext, onSkipPrevious) {
                val threshold = 40.dp.toPx()
                var rawDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        rawDrag = dragOffset.value
                        scope.launch { dragOffset.stop() }
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        rawDrag += dragAmount
                        val target = rawDrag
                        scope.launch { dragOffset.snapTo(target) }
                    },
                    onDragEnd = {
                        val delta = rawDrag
                        if (delta < -threshold) onSkipNext()
                        else if (delta > threshold) onSkipPrevious()
                        rawDrag = 0f
                        scope.launch { dragOffset.animateTo(0f, MotionTokens.SpringGesture) }
                    },
                    onDragCancel = {
                        rawDrag = 0f
                        scope.launch { dragOffset.animateTo(0f, MotionTokens.SpringGesture) }
                    },
                )
            }
            .clickable(onClickLabel = resources.getString(R.string.open_player), onClick = onExpand)
            .padding(start = 6.dp, end = 5.dp),
    ) {
        IconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(48.dp)
                .semantics { stateDescription = if (isPlaying) resources.getString(R.string.playing) else resources.getString(R.string.paused) },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp).drawBehind {
                    drawCircle(color = colors.textPrimary, radius = 17.dp.toPx())
                    val ring = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(color = colors.textPrimary.copy(alpha = 0.16f), style = ring)
                    // Read playback position only in the draw phase.
                    val duration = track.durationMs
                    if (duration > 0L) {
                        val fraction = (positionMsProvider().toFloat() / duration).coerceIn(0f, 1f)
                        if (fraction > 0f) {
                            drawArc(colors.accent, -90f, 360f * fraction, useCenter = false, style = ring)
                        }
                    }
                },
            ) {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        (scaleIn(MotionTokens.easeOutTween(140), initialScale = 0.72f) +
                            fadeIn(MotionTokens.easeOutTween(140))) togetherWith
                            (scaleOut(MotionTokens.easeOutTween(100), targetScale = 0.72f) +
                                fadeOut(MotionTokens.easeOutTween(100)))
                    },
                    label = "mini_play_morph",
                ) { playing ->
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) resources.getString(R.string.pause) else resources.getString(R.string.play),
                        tint = colors.bgCanvas,
                        modifier = Modifier.size(23.dp),
                    )
                }
            }
        }

        AnimatedContent(
            targetState = track,
            contentKey = { it.id },
            transitionSpec = {
                fadeIn(MotionTokens.easeOutTween(180)) togetherWith
                    fadeOut(MotionTokens.easeOutTween(120))
            },
            modifier = Modifier.weight(1f).padding(start = 6.dp, end = 2.dp).clipToBounds().graphicsLayer {
                val limit = 14.dp.toPx()
                translationX = (dragOffset.value * 0.28f).coerceIn(-limit, limit)
            },
            label = "mini_player_track",
        ) { displayTrack ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = displayTrack.displayTitle(),
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (displayTrack.isPreview) resources.getString(R.string.preview_artist, displayTrack.displayArtist()) else displayTrack.displayArtist(),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (isFollowingArtist != null) {
            IconButton(
                onClick = onToggleArtistFollow,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = if (isFollowingArtist) Icons.Outlined.HowToReg else Icons.Outlined.PersonAddAlt,
                    contentDescription = if (isFollowingArtist) resources.getString(R.string.unfollow_artist, track.displayArtist())
                        else resources.getString(R.string.follow_artist, track.displayArtist()),
                    tint = TextPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        IconButton(
            onClick = onToggleLike,
            modifier = Modifier
                .size(48.dp)
                .semantics { stateDescription = if (track.isLiked) resources.getString(R.string.liked) else resources.getString(R.string.not_liked) },
        ) {
            Icon(
                imageVector = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (track.isLiked) resources.getString(R.string.unlike) else resources.getString(R.string.like),
                tint = if (track.isLiked) colors.accent else TextPrimary,
                modifier = Modifier
                    .likePopScale(track.isLiked)
                    .size(22.dp),
            )
        }
    }
}
