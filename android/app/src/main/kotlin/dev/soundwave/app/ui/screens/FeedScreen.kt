package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatCompactCount
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.CardShape
import dev.soundwave.app.ui.components.ControlShape
import dev.soundwave.app.ui.components.FilterPill
import dev.soundwave.app.ui.components.MiniWaveformPreview
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.ScreenHeader
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

private val FeedHeroScrim = Brush.verticalGradient(
    colors = listOf(
        Color.Black.copy(alpha = 0.20f),
        Color.Black.copy(alpha = 0.45f),
        Color.Black.copy(alpha = 0.86f),
    ),
)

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
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = contentPadding.calculateTopPadding() + 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
        item(key = "feed_header", contentType = "header") {
            Column {
                ScreenHeader(title = "Лента")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FeedFilter.entries.forEach { filter ->
                        FilterPill(
                            label = filter.label,
                            selected = state.feedFilter == filter,
                            onClick = { onSelectFilter(filter) },
                        )
                    }
                }
            }
        }

        if (items.isEmpty()) {
            item(key = "feed_empty", contentType = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (state.accountName == null && state.feedItems.isEmpty()) {
                        Text(
                            text = "Лента подписок",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Войди в SoundCloud, чтобы видеть свежие релизы и репосты от любимых артистов.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        PrimaryButton(
                            text = "Войти в SoundCloud",
                            onClick = onLoginClick,
                        )
                    } else {
                        Text(
                            text = "По этому фильтру пока пусто",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (state.feedFilter != FeedFilter.ALL) {
                                "Попробуй переключить фильтр ленты."
                            } else {
                                "Подпишись на артистов, чтобы их свежие треки появлялись здесь."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        if (state.feedFilter != FeedFilter.ALL) {
                            Spacer(modifier = Modifier.height(14.dp))
                            FilterPill(
                                label = "Сбросить фильтр",
                                selected = true,
                                onClick = { onSelectFilter(FeedFilter.ALL) },
                            )
                        }
                    }
                }
            }
        } else {
            items(
                items = items,
                key = { it.id },
                contentType = { "feed_card" },
            ) { feedItem ->
                val track = state.tracksById[feedItem.trackId] ?: return@items
                val isCurrent = state.currentTrackId == track.id

                FeedTrackCard(
                    item = feedItem,
                    track = track,
                    isPlaying = isCurrent && state.isPlaying,
                    progressFractionProvider = {
                        if (isCurrent && track.durationMs > 0L) {
                            (positionMsProvider().toFloat() / track.durationMs.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                    onPlayToggle = {
                        if (isCurrent) onTogglePlayPause()
                        else onPlayTrack(track.id, queueIds)
                    },
                    onToggleLike = { onToggleLike(track.id) },
                    onToggleRepost = { onToggleRepost(track.id) },
                    onQueueNext = { onQueueNext(track.id) },
                    onOpenComments = { onOpenCommentsForTrack(track.id) },
                    onArtistClick = {
                        track.artistId?.let { id ->
                            onOpenArtist(id, track.artist, track.artistHandle)
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(SurfaceBase)
            .border(0.75.dp, BorderSubtle, CardShape)
            .padding(14.dp),
    ) {
        if (item.repostedBy != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(bottom = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Repeat,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "${item.repostedBy} сделал репост · ${item.postedAgo}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                )
            }
        }

        // Artist row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = track.artistId != null, onClick = onArtistClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                AvatarImage(
                    name = track.artist,
                    avatarUrl = track.artistAvatarUrl,
                    accent = track.artworkPalette.secondary,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isVerifiedArtist) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = AccentOrange,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Text(
                text = item.postedAgo,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
        }

        if (!item.caption.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.caption,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // SoundCloud Hero Media Box with real artwork + inline Mini Waveform & Play Overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(172.dp)
                .clip(CardShape)
                .clickable(onClick = onPlayToggle),
        ) {
            ArtworkTile(
                palette = track.artworkPalette,
                artworkUrl = track.artworkUrl,
                highRes = false,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 12.dp,
                showMonogram = false,
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(FeedHeroScrim),
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .background(Color(0xB80D0D0F), RoundedCornerShape(6.dp))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = track.audioFormat.shortBadge,
                        style = TabularTelemetryStyle,
                        color = TextSecondary,
                    )
                }
                Box(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = formatDuration(track.durationMs),
                        style = TabularTelemetryStyle,
                        color = Color.White,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(AccentOrange),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Пауза" else "Играть",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val metaLine = remember(track.genre, track.playsCount) {
                            buildString {
                                if (track.genre.isNotBlank()) {
                                    append("#${track.genre} · ")
                                }
                                append("▶ ${formatCompactCount(track.playsCount)}")
                            }
                        }
                        Text(
                            text = metaLine,
                            style = TabularTelemetryStyle,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                MiniWaveformPreview(
                    waveform = track.waveform,
                    progressFractionProvider = progressFractionProvider,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FeedActionButton(
                icon = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                label = formatCompactCount(track.likesCount),
                active = track.isLiked,
                onClick = onToggleLike,
                modifier = Modifier.weight(1f),
            )
            FeedActionButton(
                icon = Icons.Rounded.Repeat,
                label = "Репост",
                active = track.isReposted,
                onClick = onToggleRepost,
                modifier = Modifier.weight(1f),
            )
            FeedActionButton(
                icon = Icons.Outlined.ChatBubbleOutline,
                label = formatCompactCount(track.commentsCount.toLong()),
                active = false,
                onClick = onOpenComments,
                modifier = Modifier.weight(1f),
            )
            FeedActionButton(
                icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                label = "Далее",
                active = false,
                onClick = onQueueNext,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FeedActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (active) AccentOrange else TextSecondary
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(ControlShape)
            .background(if (active) AccentOrange.copy(alpha = 0.14f) else SurfaceElevated.copy(alpha = 0.65f))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
