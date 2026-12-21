package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.state.canStartPlayback
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.SurfaceHigh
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
    onToggleArtistPlayback: (() -> Unit)?,
    onPlayPlaylist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    modifier: Modifier = Modifier,
    isOwnProfile: Boolean = false,
    onOpenPlaylist: (String) -> Unit = {},
) {
    val trackIds = remember(tracks) { tracks.map { it.id } }
    val firstPlayable = remember(tracks) {
        tracks.firstOrNull { !it.isPreview && it.canStartPlayback() }
            ?: tracks.firstOrNull { it.canStartPlayback() }
    }
    val details = buildList {
        if (artist.handle.isNotBlank()) add(artist.handle)
        artist.city?.takeIf { it.isNotBlank() }?.let(::add)
    }.joinToString(" · ")
    val counts = buildList {
        if (artist.followersLabel.isNotBlank()) add(formatFollowers(artist.followersLabel))
        if (artist.trackCount > 0) add(formatTrackCount(artist.trackCount))
    }.joinToString(" · ")

    CollectionPage(
        type = if (isOwnProfile) "Мой профиль" else "Артист",
        name = artist.name,
        onBack = onBack,
        modifier = modifier,
    ) {
        item(key = "artist_hero", contentType = "hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to BgCanvas,
                            0.3f to artist.accent.copy(alpha = 0.22f),
                            0.8f to BgCanvas,
                        ),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                AvatarImage(
                    name = artist.name,
                    avatarUrl = artist.avatarUrl,
                    accent = artist.accent,
                    highRes = true,
                    textStyle = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.size(100.dp),
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = artist.name,
                        style = MaterialTheme.typography.headlineLarge,
                        color = TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    )
                    if (artist.isVerified) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Проверенный артист",
                            tint = AccentOrange,
                            modifier = Modifier.padding(start = 6.dp).size(20.dp),
                        )
                    }
                }
                if (details.isNotBlank()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (counts.isNotBlank()) {
                    Text(
                        text = counts,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (!isOwnProfile || firstPlayable != null || onToggleArtistPlayback != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            if (!isOwnProfile) {
                                FollowButton(artist.isFollowing, onToggleFollow)
                            }
                        }
                        if (onToggleArtistPlayback != null) {
                            CollectionPlayButton(
                                contentDescription = if (isPlaying) "Приостановить трек артиста" else "Продолжить трек артиста",
                                isPlaying = isPlaying,
                                onClick = onToggleArtistPlayback,
                            )
                        } else if (firstPlayable != null) {
                            CollectionPlayButton { onPlayTrack(firstPlayable.id, trackIds) }
                        }
                    }
                }
            }
        }

        if (isLoading) {
            item { CollectionLoading() }
        }

        if (tracks.isNotEmpty()) {
            item(key = "artist_tracks_hdr", contentType = "section_header") {
                ArtistSectionHeader("Треки", tracks.size)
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
                ArtistSectionHeader("Плейлисты", playlists.size)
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
                    text = "Здесь пока нет доступных треков и плейлистов",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

private fun formatFollowers(label: String): String {
    val count = label.toIntOrNull()
    val word = when {
        count == null || count % 100 in 11..19 -> "подписчиков"
        count % 10 == 1 -> "подписчик"
        count % 10 in 2..4 -> "подписчика"
        else -> "подписчиков"
    }
    return "$label $word"
}

@Composable
private fun FollowButton(following: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (following) SurfaceHigh else TextPrimary,
            contentColor = if (following) TextPrimary else BgCanvas,
        ),
    ) {
        if (following) {
            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
        }
        Text(
            text = if (following) "Вы подписаны" else "Подписаться",
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun ArtistSectionHeader(title: String, count: Int) {
    Row(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.bodyLarge,
            color = TextSecondary,
        )
    }
}
