package dev.soundwave.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.SurfaceHigh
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
    modifier: Modifier = Modifier,
) {
    val dragOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceElevated)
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
            .clickable(onClickLabel = "Открыть плеер", onClick = onExpand),
    ) {
        // Signature SoundCloud thin orange progress track drawn directly in Draw phase
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .drawBehind {
                    drawRect(color = SurfaceHigh)
                    val duration = track.durationMs
                    val fraction = if (duration > 0L) {
                        (positionMsProvider().toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    if (fraction > 0f) {
                        drawRect(
                            color = AccentOrange,
                            size = Size(size.width * fraction, size.height),
                        )
                    }
                },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = track,
                contentKey = { it.id },
                transitionSpec = {
                    fadeIn(MotionTokens.easeOutTween(180)) togetherWith
                        fadeOut(MotionTokens.easeOutTween(120))
                },
                modifier = Modifier.weight(1f).graphicsLayer {
                    val limit = 14.dp.toPx()
                    translationX = (dragOffset.value * 0.28f).coerceIn(-limit, limit)
                },
                label = "mini_player_track",
            ) { displayTrack ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtworkTile(
                        palette = displayTrack.artworkPalette,
                        artworkUrl = displayTrack.artworkUrl,
                        modifier = Modifier.size(40.dp),
                        cornerRadius = 3.dp,
                        monogramSizeSp = 11f,
                    )

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayTrack.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (displayTrack.isPreview) "Фрагмент · ${displayTrack.artist}" else displayTrack.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            IconButton(
                onClick = onToggleLike,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { stateDescription = if (track.isLiked) "В избранном" else "Не в избранном" },
            ) {
                Icon(
                    imageVector = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = if (track.isLiked) "Убрать лайк" else "Лайк",
                    tint = if (track.isLiked) AccentOrange else TextPrimary,
                    modifier = Modifier
                        .likePopScale(track.isLiked)
                        .size(22.dp),
                )
            }

            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { stateDescription = if (isPlaying) "Воспроизводится" else "На паузе" },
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
                        contentDescription = if (playing) "Пауза" else "Играть",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            IconButton(
                onClick = onSkipNext,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Следующий трек",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
