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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.soundwave.app.R
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.displayCount
import dev.soundwave.app.ui.theme.Accent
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
    onTrackInfo: (String) -> Unit,
    modifier: Modifier = Modifier,
    likedBy: (String) -> List<LikedByUser> = { emptyList() },
    onOpenPlaylist: (String) -> Unit = {},
) {
    val trackIds = remember(tracks) { tracks.map { it.id } }
    val firstPlayable = remember(tracks) {
        tracks.firstOrNull { !it.isPreview && it.isAvailable }
            ?: tracks.firstOrNull { it.isAvailable }
    }
    val details = buildList {
        if (artist.handle.isNotBlank()) add(artist.handle)
        artist.city?.takeIf { it.isNotBlank() }?.let(::add)
    }.joinToString(" · ")
    val resources = LocalResources.current
    val counts = buildList {
        if (artist.followersLabel.isNotBlank()) add(resources.getQuantityString(R.plurals.followers, artist.followersLabel.toIntOrNull() ?: 0, artist.followersLabel.displayCount()))
        artist.followingsLabel?.let { add(resources.getQuantityString(R.plurals.following, it.toIntOrNull() ?: 0, it.displayCount())) }
        if (artist.trackCount > 0) add(resources.getQuantityString(R.plurals.tracks, artist.trackCount, artist.trackCount))
    }.joinToString(" · ")

    CollectionPage(
        type = stringResource(R.string.artist),
        name = artist.name,
        onBack = onBack,
        modifier = modifier,
    ) {
        item(key = "artist_hero", contentType = "hero") {
            ArtistHeaderImage(artist)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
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
                            contentDescription = stringResource(R.string.artist_verified),
                            tint = Accent,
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        FollowButton(artist.isFollowing, onToggleFollow)
                    }
                    if (onToggleArtistPlayback != null) {
                        CollectionPlayButton(
                            contentDescription = if (isPlaying) stringResource(R.string.pause_artist) else stringResource(R.string.resume_artist),
                            isPlaying = isPlaying,
                            onClick = onToggleArtistPlayback,
                        )
                    } else if (firstPlayable != null) {
                        CollectionPlayButton { onPlayTrack(firstPlayable.id, trackIds) }
                    }
                }
            }
        }

        if (isLoading) {
            item { CollectionLoading() }
        }

        if (tracks.isNotEmpty()) {
            item(key = "artist_tracks_hdr", contentType = "section_header") {
                ArtistSectionHeader(stringResource(R.string.tracks), tracks.size)
            }
            items(
                items = tracks,
                key = { "at_${it.id}" },
                contentType = { "track_row" },
            ) { track ->
                TrackRow(
                    track = track,
                    likedBy = likedBy(track.id),
                    isCurrentTrack = track.id == currentTrackId,
                    isPlaying = isPlaying && track.id == currentTrackId,
                    onClick = { onPlayTrack(track.id, trackIds) },
                    onToggleLike = { onToggleLike(track.id) },
                    onTrackInfo = { onTrackInfo(track.id) },
                )
            }
        }

        if (playlists.isNotEmpty()) {
            item(key = "artist_playlists_hdr", contentType = "section_header") {
                ArtistSectionHeader(stringResource(R.string.playlists), playlists.size)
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
                    text = stringResource(R.string.no_artist_tracks),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun ArtistHeaderImage(artist: ArtistSummary, edgeToEdge: Boolean = false) {
    val height = if (edgeToEdge) maxOf(140.dp, WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 96.dp) else 116.dp
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(height).background(
                Brush.verticalGradient(listOf(BgCanvas, artist.accent.copy(alpha = 0.26f), BgCanvas)),
            ),
        ) {
            artist.bannerUrl?.let { banner ->
                AsyncImage(
                    model = banner,
                    contentDescription = stringResource(R.string.profile_banner),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        AvatarImage(
            name = artist.name,
            avatarUrl = artist.avatarUrl,
            accent = artist.accent,
            highRes = true,
            textStyle = MaterialTheme.typography.displaySmall,
            modifier = Modifier.padding(start = 16.dp, top = height - if (edgeToEdge) 40.dp else 44.dp)
                .size(if (edgeToEdge) 128.dp else 112.dp).background(BgCanvas, CircleShape),
        )
    }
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
            text = if (following) stringResource(R.string.is_following) else stringResource(R.string.follow),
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
