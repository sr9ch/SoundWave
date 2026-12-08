package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@Composable
fun PlaylistScreen(
    playlist: Playlist,
    currentTrackId: String?,
    isPlaying: Boolean,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
) {
    val tracks = playlist.tracks
    val trackIds = remember(tracks) { tracks.map { it.id } }
    val totalDurationMs = remember(tracks) { tracks.sumOf { it.durationMs } }
    val coverUrl = playlist.artworkUrl ?: tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgCanvas)
            .drawWithCache {
                val gradient = Brush.verticalGradient(
                    colors = listOf(
                        playlist.artworkPalette.primary.copy(alpha = 0.30f),
                        BgCanvas,
                        BgCanvas,
                    ),
                )
                onDrawBehind { drawRect(brush = gradient) }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Назад",
                        tint = TextPrimary,
                    )
                }
                Text(
                    text = "Плейлист",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = navBottom + 24.dp),
            ) {
                item(key = "pl_hero", contentType = "hero") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArtworkTile(
                            palette = playlist.artworkPalette,
                            artworkUrl = coverUrl,
                            highRes = true,
                            modifier = Modifier.size(112.dp),
                            cornerRadius = 12.dp,
                            monogramSizeSp = 28f,
                        )
                        Spacer(modifier = Modifier.size(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = playlist.title,
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = playlist.curator,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val count = tracks.size.coerceAtLeast(playlist.trackIds.size)
                            val countLabel = if (count > 0) formatTrackCount(count) else playlist.subtitle
                            val meta = if (totalDurationMs > 0L) {
                                "$countLabel · ${formatDuration(totalDurationMs)}"
                            } else {
                                countLabel
                            }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
                        }
                    }
                }

                if (isLoading && tracks.isEmpty()) {
                    item(key = "pl_loading", contentType = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = AccentOrange)
                        }
                    }
                } else if (tracks.isNotEmpty()) {
                    item(key = "pl_play_all", contentType = "play_all") {
                        PrimaryButton(
                            text = "Слушать",
                            onClick = onPlayAll,
                            icon = Icons.Rounded.PlayArrow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    items(
                        items = tracks,
                        key = { "plt_${it.id}" },
                        contentType = { "track_row" },
                    ) { track ->
                        TrackRow(
                            track = track,
                            isCurrentTrack = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            onClick = { onPlayTrack(track.id, trackIds) },
                            onToggleLike = { onToggleLike(track.id) },
                            onQueueNext = { onQueueNext(track.id) },
                        )
                    }
                } else {
                    item(key = "pl_empty", contentType = "empty") {
                        Text(
                            text = "В этом плейлисте пока нет доступных треков",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }
        }
    }
}
