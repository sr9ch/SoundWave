package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.CheckCircle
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
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@Composable
fun ArtistScreen(
    artist: ArtistSummary,
    tracks: List<Track>,
    playlists: List<Playlist>,
    isLoading: Boolean,
    currentTrackId: String?,
    isPlaying: Boolean,
    onBack: () -> Unit,
    onToggleFollow: () -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    modifier: Modifier = Modifier,
    isOwnProfile: Boolean = false,
    onOpenPlaylist: (String) -> Unit = {},
) {
    val trackIds = remember(tracks) { tracks.map { it.id } }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgCanvas)
            .drawWithCache {
                val gradient = Brush.verticalGradient(
                    colors = listOf(
                        artist.accent.copy(alpha = 0.22f),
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
                    text = if (isOwnProfile) "Мой профиль" else "Артист",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = navBottom + 24.dp),
            ) {
                item(key = "artist_hero", contentType = "hero") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AvatarImage(
                            name = artist.name,
                            avatarUrl = artist.avatarUrl,
                            accent = artist.accent,
                            highRes = true,
                            textStyle = MaterialTheme.typography.displaySmall,
                            modifier = Modifier.size(116.dp),
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.headlineMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (artist.isVerified) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Проверенный артист",
                                    tint = AccentOrange,
                                    modifier = Modifier
                                        .padding(start = 6.dp)
                                        .size(20.dp),
                                )
                            }
                        }
                        Text(
                            text = artist.handle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                        val meta = buildList {
                            if (artist.followersLabel.isNotBlank()) add("${artist.followersLabel} подписчиков")
                            if (artist.trackCount > 0) add(formatTrackCount(artist.trackCount))
                            artist.city?.takeIf { it.isNotBlank() }?.let(::add)
                        }.joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (tracks.isNotEmpty()) {
                                PrimaryButton(
                                    text = "Слушать",
                                    icon = Icons.Rounded.PlayArrow,
                                    onClick = {
                                        trackIds.firstOrNull()?.let { onPlayTrack(it, trackIds.drop(1)) }
                                    },
                                )
                            }
                            if (!isOwnProfile) {
                                if (artist.isFollowing) {
                                    SecondaryButton(
                                        text = "Вы подписаны",
                                        onClick = onToggleFollow,
                                    )
                                } else if (tracks.isNotEmpty()) {
                                    SecondaryButton(
                                        text = "Подписаться",
                                        onClick = onToggleFollow,
                                    )
                                } else {
                                    PrimaryButton(
                                        text = "Подписаться",
                                        onClick = onToggleFollow,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }

                if (isLoading) {
                    item(key = "artist_loading", contentType = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = AccentOrange)
                        }
                    }
                }

                if (tracks.isNotEmpty()) {
                    item(key = "artist_tracks_hdr", contentType = "section_header") {
                        ArtistSectionHeader("Треки (${tracks.size})")
                    }
                    items(
                        items = tracks,
                        key = { "at_${it.id}" },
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
                }

                if (playlists.isNotEmpty()) {
                    item(key = "artist_playlists_hdr", contentType = "section_header") {
                        ArtistSectionHeader("Плейлисты (${playlists.size})")
                    }
                    items(
                        items = playlists,
                        key = { "ap_${it.id}" },
                        contentType = { "playlist_row" },
                    ) { playlist ->
                        PlaylistRow(
                            playlist = playlist,
                            onClick = { onOpenPlaylist(playlist.id) },
                            onPlayClick = { onPlayPlaylist(playlist.id) },
                        )
                    }
                }

                if (!isLoading && tracks.isEmpty() && playlists.isEmpty()) {
                    item(key = "artist_empty", contentType = "empty") {
                        Text(
                            text = "У артиста пока нет доступных треков и плейлистов",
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

@Composable
private fun ArtistSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
    )
}
