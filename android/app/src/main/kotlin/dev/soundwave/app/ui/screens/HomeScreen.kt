package dev.soundwave.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.CardShape
import dev.soundwave.app.ui.components.HeaderActionButton
import dev.soundwave.app.ui.components.ScreenHeader
import dev.soundwave.app.ui.components.SectionHeader
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.AccentOrangeSoft
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: SoundWaveUiState,
    contentPadding: PaddingValues,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    onOpenAudioLab: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
) {
    val quickPicks = remember(state.homeFeed.quickPickTrackIds, state.tracksById) {
        state.homeFeed.quickPickTrackIds.mapNotNull { state.tracksById[it] }
    }
    val quickPickIds = remember(quickPicks) { quickPicks.map { it.id } }

    val stations = state.homeFeed.stations

    val trending = remember(state.homeFeed.trendingTrackIds, state.tracksById) {
        state.homeFeed.trendingTrackIds.mapNotNull { state.tracksById[it] }
    }
    val trendingIds = remember(trending) { trending.map { it.id } }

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
        ) {
            item(key = "home_header", contentType = "header") {
                ScreenHeader(title = "Главная") {
                    HeaderActionButton(
                        label = "Audio Lab",
                        onClick = onOpenAudioLab,
                        icon = Icons.Outlined.Tune,
                        active = state.audioLab.hasActiveModifiers,
                    )
                }
            }

            if (state.isLoading && quickPicks.isEmpty() && trending.isEmpty()) {
                item(key = "home_skeleton", contentType = "skeleton") { HomeLoadingSkeleton() }
            } else {
                if (quickPicks.isNotEmpty()) {
                    item(key = "home_quick_picks", contentType = "quick_picks") {
                        Spacer(modifier = Modifier.height(4.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickPicks.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pair.forEach { track ->
                                        QuickPickTile(
                                            track = track,
                                            isActive = state.currentTrackId == track.id,
                                            onClick = { onPlayTrack(track.id, quickPickIds) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                if (stations.isNotEmpty()) {
                    item(key = "home_stations", contentType = "stations") {
                        SectionHeader(title = "Миксы и подборки")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(
                                items = stations,
                                key = { it.id },
                                contentType = { "station" },
                            ) { playlist ->
                                StationCard(
                                    playlist = playlist,
                                    onClick = { onPlayPlaylist(playlist.id) },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                    }
                }

                item(key = "home_trending_header", contentType = "section_header") {
                    SectionHeader(
                        title = "В тренде и свежее",
                        actionLabel = if (trending.isNotEmpty()) "Играть всё" else null,
                        onActionClick = {
                            trendingIds.firstOrNull()?.let { onPlayTrack(it, trendingIds.drop(1)) }
                        },
                    )
                }

                items(
                    items = trending,
                    key = { it.id },
                    contentType = { "track_row" },
                ) { track ->
                    TrackRow(
                        track = track,
                        isCurrentTrack = state.currentTrackId == track.id,
                        isPlaying = state.isPlaying && state.currentTrackId == track.id,
                        onClick = { onPlayTrack(track.id, trendingIds) },
                        onToggleLike = { onToggleLike(track.id) },
                        onQueueNext = { onQueueNext(track.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeLoadingSkeleton() {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulseState = transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton_alpha",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .graphicsLayer { alpha = pulseState.value },
    ) {
        Text(
            text = "Загружаем тренды…",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        repeat(2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(2) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .clip(CardShape)
                            .background(SurfaceElevated),
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        Spacer(modifier = Modifier.height(20.dp))
        repeat(5) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CardShape)
                        .background(SurfaceElevated),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(SurfaceElevated),
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.4f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(SurfaceElevated),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickPickTile(
    track: Track,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(54.dp)
            .clip(CardShape)
            .background(if (isActive) AccentOrangeSoft else SurfaceElevated)
            .border(
                0.75.dp,
                if (isActive) AccentOrange.copy(alpha = 0.45f) else BorderSubtle,
                CardShape,
            )
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkTile(
            palette = track.artworkPalette,
            artworkUrl = track.artworkUrl,
            modifier = Modifier.size(54.dp),
            cornerRadius = 0.dp,
            monogramSizeSp = 12f,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.labelMedium,
                color = if (isActive) AccentOrange else TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StationCard(
    playlist: Playlist,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(152.dp)
            .clip(CardShape)
            .clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.size(152.dp)) {
            ArtworkTile(
                palette = playlist.artworkPalette,
                artworkUrl = playlist.artworkUrl,
                modifier = Modifier.size(152.dp),
                cornerRadius = 10.dp,
                monogramSizeSp = 24f,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(AccentOrange),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Запустить ${playlist.title}",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = playlist.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
