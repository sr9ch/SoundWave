package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.MiniWaveformPreview
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayCount
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.AccentOnArtwork
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.timeAgo

private val FeedShape = RoundedCornerShape(16.dp)
private val FeedScrim = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.75f),
    0.2f to Color.Transparent,
)

// Anchor contrast to the actual controls, even in landscape or with large fonts.
private fun Modifier.feedControlsScrim() = drawWithCache {
    val feather = 128.dp.toPx()
    val brush = Brush.verticalGradient(
        0f to Color.Transparent,
        0.32f to Color.Black.copy(alpha = 0.62f),
        1f to Color.Black.copy(alpha = 0.91f),
        startY = -feather,
        endY = size.height,
    )
    onDrawBehind {
        drawRect(brush, topLeft = Offset(0f, -feather), size = Size(size.width, size.height + feather))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    state: SoundWaveUiState,
    positionMsProvider: () -> Long,
    contentPadding: PaddingValues,
    onSelectFilter: (FeedFilter) -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleLike: (String) -> Unit,
    onToggleRepost: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    onOpenCommentsForTrack: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenArtist: (String, String?, String?) -> Unit = { _, _, _ -> },
    onLoginClick: () -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    val items = remember(state.feedItems, state.feedFilter, state.tracksById) {
        state.filteredFeedItems
    }
    val queueIds = remember(items) { items.map { it.trackId } }

    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(
            modifier = Modifier.widthIn(max = 590.dp).fillMaxSize(),
        ) {
            val minimumHeight = 414.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val card: @Composable (Int) -> Unit = { index ->
                val item = items[index]
                val track = state.tracksById.getValue(item.trackId)
                val isCurrent = state.currentTrackId == track.id
                FeedTrackCard(
                    item = item,
                    track = track,
                    isPlaying = isCurrent && state.isPlaying,
                    progressFractionProvider = {
                        if (isCurrent && track.durationMs > 0L) {
                            (positionMsProvider().toFloat() / track.durationMs).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                    onPlayToggle = {
                        if (isCurrent) onTogglePlayPause() else onPlayTrack(track.id, queueIds.drop(index))
                    },
                    onToggleLike = { onToggleLike(track.id) },
                    onToggleRepost = { onToggleRepost(track.id) },
                    onQueueNext = { onQueueNext(track.id) },
                    onOpenComments = { onOpenCommentsForTrack(track.id) },
                    onArtistClick = {
                        track.artistId?.let { id ->
                            onOpenArtist(id, track.artist.ifBlank { null }, track.artistHandle)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(maxOf(maxHeight, minimumHeight)),
                )
            }

            // Switching filters starts at the top. Liking a track keeps the current page.
            key(state.feedFilter) {
                when {
                    items.isEmpty() -> EmptyFeed(state, onLoginClick, onSelectFilter)
                    maxHeight >= minimumHeight -> VerticalPager(
                        state = rememberPagerState { items.size },
                        key = { items[it].id },
                        pageSpacing = 8.dp,
                        modifier = Modifier.fillMaxSize(),
                    ) { index -> card(index) }
                    // Landscape and enlarged type: allow every control to scroll into view.
                    else -> LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(count = items.size, key = { items[it].id }) { index -> card(index) }
                    }
                }
            }
            FeedFilters(state.feedFilter, onSelectFilter)
        }
    }
}

@Composable
private fun FeedFilters(selected: FeedFilter, onSelectFilter: (FeedFilter) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(FeedShape)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.56f), Color.Transparent)))
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeedFilter.entries.forEach { filter ->
            val active = selected == filter
            Box(
                modifier = Modifier
                    .widthIn(min = 48.dp)
                    .heightIn(min = 52.dp)
                    .selectable(
                        selected = active,
                        role = Role.Tab,
                        onClick = { onSelectFilter(filter) },
                    )
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(filter.labelRes),
                    color = Color.White.copy(alpha = if (active) 1f else 0.8f),
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
                if (active) {
                    Spacer(
                        Modifier.align(Alignment.BottomCenter)
                            .width(20.dp).height(2.dp).background(Color.White, CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyFeed(
    state: SoundWaveUiState,
    onLoginClick: () -> Unit,
    onSelectFilter: (FeedFilter) -> Unit,
) {
    val showLogin = state.accountName == null && state.feedItems.isEmpty()
    val filtered = state.feedFilter != FeedFilter.ALL
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (state.isLoading) {
            CircularProgressIndicator(color = TextPrimary)
            return@Column
        }
        Text(
            text = if (showLogin || !filtered) stringResource(R.string.following_feed) else stringResource(R.string.empty_filter),
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = when {
                showLogin -> stringResource(R.string.feed_login_hint)
                filtered -> stringResource(R.string.filter_hint)
                else -> stringResource(R.string.feed_follow_hint)
            },
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (showLogin) {
            PrimaryButton(text = stringResource(R.string.sign_in_soundcloud), onClick = onLoginClick)
        } else if (filtered) {
            SecondaryButton(text = stringResource(R.string.reset_filter), onClick = { onSelectFilter(FeedFilter.ALL) })
        }
    }
}

@Composable
private fun FeedTrackCard(
    item: FeedItem,
    track: Track,
    isPlaying: Boolean,
    progressFractionProvider: () -> Float,
    onPlayToggle: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleRepost: () -> Unit,
    onQueueNext: () -> Unit,
    onOpenComments: () -> Unit,
    onArtistClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playLabel = if (isPlaying) stringResource(R.string.pause) else stringResource(R.string.play)
    Box(
        modifier = modifier
            .clip(FeedShape)
            .border(1.dp, BorderSubtle, FeedShape),
    ) {
        ArtworkTile(
            palette = track.artworkPalette,
            artworkUrl = track.artworkUrl,
            highRes = true,
            modifier = Modifier.fillMaxSize(),
            cornerRadius = 0.dp,
            showMonogram = false,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(FeedScrim)
                .clickable(onClickLabel = playLabel, onClick = onPlayToggle),
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .feedControlsScrim()
                .padding(start = 16.dp, end = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (item.repostedBy != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = stringResource(R.string.repost),
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = item.repostedBy.ifBlank { stringResource(R.string.repost) },
                            modifier = Modifier.padding(start = 6.dp),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (!item.caption.isNullOrBlank()) {
                    Text(
                        text = item.caption,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    text = track.displayTitle(),
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(
                            enabled = track.artistId != null,
                            onClickLabel = stringResource(R.string.open_profile),
                            onClick = onArtistClick,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AvatarImage(
                        name = track.displayArtist(),
                        avatarUrl = track.artistAvatarUrl,
                        accent = track.artworkPalette.secondary,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = track.displayArtist(),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (track.isVerifiedArtist) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = stringResource(R.string.artist_verified),
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.plays),
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                    val resources = LocalResources.current
                    Text(
                        text = buildList {
                            add(displayCount(track.playsCount))
                            add(resources.timeAgo(item.postedAt))
                            if (track.genre.isNotBlank()) add("#${track.genre}")
                        }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MiniWaveformPreview(
                    waveform = track.waveform,
                    progressFractionProvider = progressFractionProvider,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .fillMaxWidth()
                        .height(28.dp),
                )
                Text(
                    text = "${formatDuration(track.durationMs)}  ·  ${track.audioFormat.shortBadge}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FeedAction(
                    icon = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    label = displayCount(track.likesCount),
                    description = if (track.isLiked) stringResource(R.string.remove_liked) else stringResource(R.string.like_action),
                    active = track.isLiked,
                    onClick = onToggleLike,
                )
                FeedAction(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    label = displayCount(track.commentsCount.toLong()),
                    description = stringResource(R.string.comments),
                    onClick = onOpenComments,
                )
                FeedAction(
                    icon = Icons.Rounded.Repeat,
                    label = stringResource(R.string.repost),
                    description = if (track.isReposted) stringResource(R.string.undo_repost) else stringResource(R.string.repost_track),
                    active = track.isReposted,
                    onClick = onToggleRepost,
                )
                FeedAction(
                    icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                    label = stringResource(R.string.up_next),
                    description = stringResource(R.string.play_next),
                    onClick = onQueueNext,
                )
                IconButton(
                    onClick = onPlayToggle,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .size(48.dp)
                        .border(3.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = playLabel,
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedAction(
    icon: ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    Column(
        modifier = Modifier
            .width(64.dp)
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (active) AccentOnArtwork else Color.White,
            modifier = Modifier.size(25.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
