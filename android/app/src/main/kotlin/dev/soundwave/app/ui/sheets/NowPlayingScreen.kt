package dev.soundwave.app.ui.sheets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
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
import androidx.compose.runtime.key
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.RepeatMode
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.WaveformScrubber
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayAuthor
import dev.soundwave.app.ui.displayCount
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.speedLabel
import dev.soundwave.app.ui.state.ActiveModalSheet
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentStrong
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.StatusOffline
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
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
    val dragOffsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(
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
                val threshold = 72.dp.toPx()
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
                            if (endOffset > threshold) {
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
            .pointerInput(onTogglePlayPause, state.playerSettings.tapToPlayPause) {
                if (state.playerSettings.tapToPlayPause) detectTapGestures { onTogglePlayPause() }
            }
            .pointerInput(onSkipNext, onSkipPrevious, state.playerSettings.swipeToSkip) {
                if (!state.playerSettings.swipeToSkip) return@pointerInput
                val threshold = 64.dp.toPx()
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f },
                    onHorizontalDrag = { _, delta -> distance += delta },
                    onDragEnd = {
                        if (distance < -threshold) onSkipNext()
                        else if (distance > threshold) onSkipPrevious()
                    },
                )
            },
    ) {
        val split = maxWidth >= 640.dp && maxWidth > maxHeight
        val compact = maxHeight < 540.dp
        PlayerArtwork(track, split)
        val header: @Composable () -> Unit = {
            PlayerHeader(track, state.audioLab.playbackSpeed, onCollapse, onOpenArtist) {
                onOpenSheet(ActiveModalSheet.TRACK_INFO)
            }
        }
        val controls: @Composable () -> Unit = {
            PlayerControls(
                state, track, compact, positionMsProvider, onSeekFraction, onTogglePlayPause,
                onSkipNext, onSkipPrevious, onToggleShuffle, onCycleRepeat, onToggleLike,
                onOpenSheet, onDownload,
            )
        }

        if (split) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { header() }
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) { controls() }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                // Scroll only on very short screens or with a large system font.
                // Otherwise leave downward drags to the collapse gesture.
                val scroll = rememberScrollState()
                Column(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
                        .verticalScroll(scroll, enabled = scroll.maxValue > 0)
                        .heightIn(min = maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column { header() }
                    controls()
                }
            }
        }
    }
}

@Composable
private fun PlayerArtwork(track: Track, split: Boolean) {
    AnimatedContent(
        targetState = track,
        contentKey = { it.id },
        transitionSpec = {
            (slideInHorizontally(MotionTokens.easeOutTween(190)) { it / 6 } +
                fadeIn(MotionTokens.easeOutTween(170))) togetherWith
                (slideOutHorizontally(MotionTokens.easeOutTween(130)) { -it / 6 } +
                    fadeOut(MotionTokens.easeOutTween(110)))
        },
        label = "now_playing_artwork",
        modifier = Modifier.fillMaxWidth(if (split) 0.5f else 1f).fillMaxHeight(if (split) 1f else 0.84f),
    ) { displayed ->
        ArtworkTile(
            palette = displayed.artworkPalette,
            artworkUrl = displayed.artworkUrl,
            highRes = true,
            modifier = Modifier.fillMaxSize(),
            cornerRadius = 0.dp,
            showMonogram = false,
        )
    }

    val canvas = BgCanvas
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val shade = Brush.verticalGradient(
                0f to canvas.copy(alpha = 0.78f),
                0.24f to Color.Transparent,
                0.44f to canvas.copy(alpha = 0.07f),
                0.67f to canvas.copy(alpha = 0.66f),
                0.84f to canvas,
            )
            onDrawBehind { drawRect(shade) }
        },
    )
}

@Composable
private fun PlayerHeader(
    track: Track,
    playbackSpeed: Float,
    onCollapse: () -> Unit,
    onOpenArtist: (String, String?, String?) -> Unit,
    onInfo: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCollapse) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.collapse_player),
                tint = TextPrimary,
                modifier = Modifier.size(32.dp),
            )
        }
        Row(
            modifier = Modifier.weight(1f).clickable(onClick = onInfo).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            if (!track.isPreview && track.localPath != null) {
                Box(Modifier.size(7.dp).background(StatusOffline, CircleShape))
            }
            val bpm = track.audioFormat.bpm?.let { " · ${it} BPM" }.orEmpty()
            val speed = if (abs(playbackSpeed - 1f) > 0.02f) " · ${LocalResources.current.speedLabel(playbackSpeed)}" else ""
            Text(
                text = if (track.isPreview) {
                    stringResource(R.string.preview_duration, formatDuration(track.durationMs), speed)
                } else {
                    "${track.audioFormat.shortBadge}$bpm$speed"
                },
                style = TabularTelemetryStyle,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onInfo) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.track_information),
                tint = TextPrimary,
            )
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(
            text = track.displayTitle(),
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(BgCanvas).padding(horizontal = 6.dp, vertical = 3.dp),
        )
        Row(
            modifier = Modifier
                .clickable(enabled = track.artistId != null, onClickLabel = stringResource(R.string.open_artist)) {
                    track.artistId?.let { id -> onOpenArtist(id, track.artist.ifBlank { null }, track.artistHandle) }
                }
                .heightIn(min = 48.dp)
                .padding(top = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false)
                    .background(BgCanvas).padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = track.displayArtist(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isVerifiedArtist) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = stringResource(R.string.verified_artist),
                        tint = Accent,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            val genre = track.genre.trim().trimStart('#')
            if (genre.isNotBlank()) {
                Text(
                    text = "#$genre",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 110.dp)
                        .padding(start = 4.dp).background(BgCanvas)
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun PlayerControls(
    state: SoundWaveUiState,
    track: Track,
    compact: Boolean,
    positionMsProvider: () -> Long,
    onSeekFraction: (Float) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenSheet: (ActiveModalSheet) -> Unit,
    onDownload: () -> Unit,
) {
    val comments = remember(track.durationMs, state.currentComments, state.playerSettings.showTimedComments) {
        if (!state.playerSettings.showTimedComments || track.durationMs <= 0L) emptyList()
        else state.currentComments.filter { it.timestampMs in 0..track.durationMs }
    }
    val isDownloading = track.id in state.downloadingTrackIds
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        key(track.id) {
            WaveformScrubber(
                waveform = track.waveform,
                positionMsProvider = positionMsProvider,
                durationMs = track.durationMs,
                comments = comments,
                onSeekFraction = onSeekFraction,
                height = if (compact) 64.dp else 108.dp,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        Spacer(Modifier.height(if (compact) 4.dp else 12.dp))
        if (comments.isNotEmpty()) {
            LiveCommentTicker(
                comments = comments,
                positionMsProvider = positionMsProvider,
                onClick = { onOpenSheet(ActiveModalSheet.COMMENTS) },
            )
        }

        // Use the existing space around the icons for touch, keeping their centres fixed.
        if (!compact) Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth().height(if (compact) 56.dp else 80.dp)) {
            TransportButton(onToggleShuffle, if (state.shuffleEnabled) stringResource(R.string.enabled) else stringResource(R.string.disabled)) {
                Icon(
                    Icons.Rounded.Shuffle, stringResource(R.string.shuffle), Modifier.size(22.dp),
                    tint = if (state.shuffleEnabled) Accent else TextPrimary,
                )
            }
            TransportButton(onSkipPrevious) {
                Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.previous_track), Modifier.size(32.dp), tint = TextPrimary)
            }
            TransportButton(onTogglePlayPause) {
                Box(
                    Modifier.size(if (compact) 48.dp else 60.dp).background(TextPrimary, CircleShape),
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
                            contentDescription = if (playing) stringResource(R.string.pause) else stringResource(R.string.start_playback),
                            tint = BgCanvas,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }
            }
            TransportButton(onSkipNext) {
                Icon(Icons.Rounded.SkipNext, stringResource(R.string.next_track), Modifier.size(32.dp), tint = TextPrimary)
            }
            val repeatState = when (state.repeatMode) {
                RepeatMode.OFF -> stringResource(R.string.repeat_off)
                RepeatMode.ALL -> stringResource(R.string.repeat_queue)
                RepeatMode.ONE -> stringResource(R.string.repeat_track)
            }
            TransportButton(onCycleRepeat, repeatState) {
                Icon(
                    if (state.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    stringResource(R.string.repeat), Modifier.size(22.dp),
                    tint = if (state.repeatMode != RepeatMode.OFF) Accent else TextPrimary,
                )
            }
        }

        if (!compact) Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(BorderSubtle))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockAction(
                icon = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                label = if (track.isLiked) stringResource(R.string.unlike) else stringResource(R.string.like),
                active = track.isLiked,
                count = track.likesCount,
                onClick = onToggleLike,
                iconModifier = Modifier.likePopScale(track.isLiked),
                modifier = Modifier.weight(1.3f),
            )
            DockAction(
                icon = Icons.Outlined.ChatBubbleOutline,
                label = stringResource(R.string.comments),
                count = track.commentsCount.toLong(),
                onClick = { onOpenSheet(ActiveModalSheet.COMMENTS) },
                modifier = Modifier.weight(1.3f),
            )
            DockAction(
                icon = Icons.Outlined.Tune,
                label = "Audio Lab",
                active = state.audioLab.hasActiveModifiers,
                onClick = { onOpenSheet(ActiveModalSheet.AUDIO_LAB) },
                modifier = Modifier.weight(1f),
            )
            if (!track.isPreview) {
                DockAction(
                    icon = if (track.localPath != null) Icons.Rounded.OfflinePin else Icons.Rounded.SaveAlt,
                    label = when {
                        isDownloading -> stringResource(R.string.loading)
                        track.localPath != null -> stringResource(R.string.downloaded)
                        else -> stringResource(R.string.download)
                    },
                    active = track.localPath != null || isDownloading,
                    activeTint = if (isDownloading) Accent else StatusOffline,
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
            }
            DockAction(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = stringResource(R.string.queue),
                onClick = { onOpenSheet(ActiveModalSheet.QUEUE) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RowScope.TransportButton(
    onClick: () -> Unit,
    status: String? = null,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        // The entire slot must handle taps before the artwork's play/pause gesture.
        Modifier.weight(1f).fillMaxHeight()
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { if (status != null) stateDescription = status }
            .pressScale(interaction, pressedScale = 0.91f),
        contentAlignment = Alignment.Center,
    ) { content() }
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
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(BgCanvas.copy(alpha = 0.65f))
            .clickable(onClickLabel = stringResource(R.string.all_comments), onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AvatarImage(
            name = active.displayAuthor(),
            avatarUrl = active.authorAvatarUrl,
            accent = active.avatarColor,
            textStyle = MaterialTheme.typography.labelSmall,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = "${active.displayAuthor()}: ${active.body}",
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatDuration(active.timestampMs),
            style = TabularTelemetryStyle,
            color = AccentStrong,
        )
    }
}

@Composable
private fun DockAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    count: Long? = null,
    activeTint: Color = Accent,
    isBusy: Boolean = false,
    iconModifier: Modifier = Modifier,
) {
    val tint = if (active) activeTint else TextPrimary
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .pressScale(interaction, pressedScale = 0.90f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                enabled = !isBusy,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (isBusy) {
            CircularProgressIndicator(
                color = activeTint,
                strokeWidth = 2.dp,
                modifier = Modifier.size(22.dp).semantics { stateDescription = label },
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = iconModifier.size(24.dp),
            )
        }
        if (count != null) {
            Text(
                text = displayCount(count),
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}
