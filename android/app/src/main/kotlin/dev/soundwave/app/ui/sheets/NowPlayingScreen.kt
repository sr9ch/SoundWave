package dev.soundwave.app.ui.sheets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.RepeatMode
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.WaveformScrubber
import dev.soundwave.app.ui.state.ActiveModalSheet
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.StatusOffline
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.theme.likePopScale
import dev.soundwave.app.ui.theme.pressScale
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun NowPlayingScreen(
    state: SoundWaveUiState,
    positionMsProvider: () -> Long,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenSheet: (ActiveModalSheet) -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenArtist: (String, String?, String?) -> Unit = { _, _, _ -> },
) {
    val track = state.currentTrack ?: return
    val isDownloading = track.id in state.downloadingTrackIds
    val comments = remember(state.currentTrackId, state.commentsByTrack) {
        state.currentComments
    }
    val dragOffsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val artworkScaleState = animateFloatAsState(
        targetValue = if (state.isPlaying) 1f else 0.88f,
        animationSpec = MotionTokens.SpringArtwork,
        label = "artwork_play_scale",
    )
    val bgTopColorState = animateColorAsState(
        targetValue = track.artworkPalette.secondary.copy(alpha = 0.28f),
        animationSpec = MotionTokens.easeOutTween(240),
        label = "np_bg_top",
    )
    val bgMidColorState = animateColorAsState(
        targetValue = track.artworkPalette.primary.copy(alpha = 0.68f),
        animationSpec = MotionTokens.easeOutTween(240),
        label = "np_bg_mid",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val offset = dragOffsetY.value.coerceAtLeast(0f)
                translationY = offset
                val pullScale = (1f - offset / 3200f).coerceIn(0.94f, 1f)
                scaleX = pullScale
                scaleY = pullScale
                if (offset > 2f) {
                    val radius = (offset / 12f).coerceIn(0f, 28f).dp
                    shape = RoundedCornerShape(topStart = radius, topEnd = radius)
                    clip = true
                } else {
                    shape = RectangleShape
                    clip = false
                }
            }
            .pointerInput(onCollapse) {
                var rawDrag = 0f
                detectVerticalDragGestures(
                    onDragStart = {
                        rawDrag = dragOffsetY.value
                        scope.launch { dragOffsetY.stop() }
                    },
                    onVerticalDrag = { _, dragAmount ->
                        rawDrag = (rawDrag + dragAmount).coerceAtLeast(0f)
                        val target = rawDrag
                        scope.launch { dragOffsetY.snapTo(target) }
                    },
                    onDragEnd = {
                        val endOffset = rawDrag
                        rawDrag = 0f
                        scope.launch {
                            if (endOffset > 180f) {
                                // Keep offset while AnimatedVisibility slides out so it never snaps back up.
                                onCollapse()
                            } else {
                                dragOffsetY.animateTo(0f, MotionTokens.SpringGesture)
                            }
                        }
                    },
                    onDragCancel = {
                        rawDrag = 0f
                        scope.launch { dragOffsetY.animateTo(0f, MotionTokens.SpringGesture) }
                    },
                )
            }
            .background(BgCanvas)
            .drawWithCache {
                val brush = Brush.verticalGradient(
                    colors = listOf(
                        bgTopColorState.value,
                        bgMidColorState.value,
                        BgCanvas,
                        BgCanvas,
                    ),
                )
                onDrawBehind {
                    drawRect(brush = brush)
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar: Collapse + Audio Telemetry Badge + Info
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onCollapse,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Свернуть плеер",
                        tint = TextPrimary,
                        modifier = Modifier.size(28.dp),
                    )
                }

                // Transparent Audio Telemetry Pill (Codec + Bitrate + Offline/BPM/Speed)
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SurfaceElevated.copy(alpha = 0.85f))
                        .border(0.75.dp, BorderSubtle, CircleShape)
                        .clickable { onOpenSheet(ActiveModalSheet.TRACK_INFO) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (track.localPath != null) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(StatusOffline),
                        )
                    }
                    val bpmPart = track.audioFormat.bpm?.let { " · $it BPM" } ?: ""
                    val speedPart = if (abs(state.audioLab.playbackSpeed - 1f) > 0.02f) {
                        " · %.2fx".format(state.audioLab.playbackSpeed)
                    } else {
                        ""
                    }
                    Text(
                        text = "${track.audioFormat.shortBadge}$bpmPart$speedPart",
                        style = TabularTelemetryStyle,
                        color = TextPrimary,
                    )
                }

                IconButton(
                    onClick = { onOpenSheet(ActiveModalSheet.TRACK_INFO) },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = "Информация о треке",
                        tint = TextPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.weight(0.5f))

            // Hero Artwork Cover with smooth slide+scale crossfade on track change & breathe on pause/play
            AnimatedContent(
                targetState = track,
                contentKey = { it.id },
                transitionSpec = {
                    (slideInHorizontally(MotionTokens.easeOutTween(190)) { it / 5 } +
                        fadeIn(MotionTokens.easeOutTween(170))) togetherWith
                        (slideOutHorizontally(MotionTokens.easeOutTween(130)) { -it / 5 } +
                            fadeOut(MotionTokens.easeOutTween(110)))
                },
                label = "now_playing_artwork",
            ) { displayTrack ->
                ArtworkTile(
                    palette = displayTrack.artworkPalette,
                    artworkUrl = displayTrack.artworkUrl,
                    highRes = true,
                    modifier = Modifier
                        .fillMaxWidth(0.82f)
                        .widthIn(max = 316.dp)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            val s = artworkScaleState.value
                            scaleX = s
                            scaleY = s
                        },
                    cornerRadius = 14.dp,
                    monogramSizeSp = 48f,
                )
            }

            Spacer(modifier = Modifier.weight(0.6f))

            // Track Title & Artist (tap artist to open ArtistScreen)
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = track.artistId != null) {
                            track.artistId?.let { id ->
                                onOpenArtist(id, track.artist, track.artistHandle)
                            }
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (track.isVerifiedArtist) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = AccentOrange,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    val cleanGenre = track.genre.trim()
                    if (cleanGenre.isNotEmpty()) {
                        Text(
                            text = "· #$cleanGenre",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Signature SoundCloud Interactive Mirrored Waveform Scrubber
            WaveformScrubber(
                waveform = track.waveform,
                positionMsProvider = positionMsProvider,
                durationMs = track.durationMs,
                comments = comments,
                onSeekFraction = onSeekFraction,
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Live Timed Comment Ticker (isolated scope so position ticks only recompose this strip)
            if (comments.isNotEmpty()) {
                LiveCommentTicker(
                    comments = comments,
                    positionMsProvider = positionMsProvider,
                    onClick = { onOpenSheet(ActiveModalSheet.COMMENTS) },
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Primary Transport Controls: five equal slots
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = onToggleShuffle,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                stateDescription = if (state.shuffleEnabled) "Включено" else "Выключено"
                            },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = "Перемешать",
                            tint = if (state.shuffleEnabled) AccentOrange else TextSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = onSkipPrevious,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Предыдущий трек",
                            tint = TextPrimary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val playInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .pressScale(playInteraction, pressedScale = 0.91f)
                            .clip(CircleShape)
                            .background(AccentOrange)
                            .clickable(
                                interactionSource = playInteraction,
                                indication = null,
                                onClick = onTogglePlayPause,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = state.isPlaying,
                            transitionSpec = {
                                (scaleIn(MotionTokens.easeOutTween(150), initialScale = 0.72f) +
                                    fadeIn(MotionTokens.easeOutTween(150))) togetherWith
                                    (scaleOut(MotionTokens.easeOutTween(110), targetScale = 0.72f) +
                                        fadeOut(MotionTokens.easeOutTween(110)))
                            },
                            label = "play_pause_morph",
                        ) { playing ->
                            Icon(
                                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playing) "Пауза" else "Воспроизвести",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Следующий трек",
                            tint = TextPrimary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val repeatStateDesc = when (state.repeatMode) {
                        RepeatMode.OFF -> "Выключен"
                        RepeatMode.ALL -> "Повтор очереди"
                        RepeatMode.ONE -> "Повтор трека"
                    }
                    IconButton(
                        onClick = onCycleRepeat,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { stateDescription = repeatStateDesc },
                    ) {
                        Icon(
                            imageVector = if (state.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            contentDescription = "Повтор",
                            tint = if (state.repeatMode != RepeatMode.OFF) AccentOrange else TextSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom action dock: six equal-weight cells
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceElevated.copy(alpha = 0.72f))
                    .border(0.75.dp, BorderSubtle, RoundedCornerShape(14.dp))
                    .padding(vertical = 6.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockAction(
                    icon = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    label = "Лайк",
                    active = track.isLiked,
                    onClick = onToggleLike,
                    iconModifier = Modifier.likePopScale(track.isLiked),
                    modifier = Modifier.weight(1f),
                )
                DockAction(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    label = "Комм.",
                    active = false,
                    onClick = { onOpenSheet(ActiveModalSheet.COMMENTS) },
                    modifier = Modifier.weight(1f),
                )
                DockAction(
                    icon = Icons.Outlined.Tune,
                    label = "Аудио",
                    active = state.audioLab.hasActiveModifiers,
                    onClick = { onOpenSheet(ActiveModalSheet.AUDIO_LAB) },
                    modifier = Modifier.weight(1f),
                )
                DockAction(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    label = "Очередь",
                    active = false,
                    onClick = { onOpenSheet(ActiveModalSheet.QUEUE) },
                    modifier = Modifier.weight(1f),
                )
                DockAction(
                    icon = if (track.localPath != null) Icons.Rounded.OfflinePin else Icons.Rounded.SaveAlt,
                    label = when {
                        isDownloading -> "Загрузка"
                        track.localPath != null -> "Скачано"
                        else -> "Скачать"
                    },
                    active = track.localPath != null || isDownloading,
                    activeTint = if (isDownloading) AccentOrange else StatusOffline,
                    isBusy = isDownloading,
                    onClick = {
                        when {
                            isDownloading -> Unit
                            track.localPath != null -> onOpenSheet(ActiveModalSheet.TRACK_INFO)
                            else -> onDownload()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                DockAction(
                    icon = Icons.Outlined.Info,
                    label = "Инфо",
                    active = false,
                    onClick = { onOpenSheet(ActiveModalSheet.TRACK_INFO) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun LiveCommentTicker(
    comments: List<TimedComment>,
    positionMsProvider: () -> Long,
    onClick: () -> Unit,
) {
    val nearest by remember(comments, positionMsProvider) {
        derivedStateOf {
            val bucketPos = (positionMsProvider() / 2000L) * 2000L
            comments.minByOrNull { abs(it.timestampMs - bucketPos) }
        }
    }
    val active = nearest ?: return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceElevated.copy(alpha = 0.72f))
            .border(0.75.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AvatarImage(
            name = active.author,
            avatarUrl = active.authorAvatarUrl,
            accent = active.avatarColor,
            textStyle = MaterialTheme.typography.labelSmall,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = "${active.author}: ${active.body}",
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatDuration(active.timestampMs),
            style = TabularTelemetryStyle,
            color = AccentOrange,
        )
    }
}

@Composable
private fun DockAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    activeTint: Color = AccentOrange,
    isBusy: Boolean = false,
    iconModifier: Modifier = Modifier,
) {
    val tint = if (active) activeTint else TextSecondary
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .pressScale(interactionSource, pressedScale = 0.90f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isBusy) {
            CircularProgressIndicator(
                color = activeTint,
                strokeWidth = 2.dp,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = iconModifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
