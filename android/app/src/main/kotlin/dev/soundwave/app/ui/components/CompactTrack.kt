package dev.soundwave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.soundwave.app.R
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.theme.*

@Composable
internal fun TrackOptions(onClick: () -> Unit) {
    IconButton(onClick) {
        Icon(Icons.Rounded.MoreVert, stringResource(R.string.feed_options), tint = TextSecondary)
    }
}

@Composable
internal fun CompactTrack(
    track: Track,
    current: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    likedBy: List<LikedByUser> = emptyList(),
    trailing: @Composable () -> Unit,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ArtworkTile(track.artworkPalette, Modifier.size(50.dp), track.artworkUrl, cornerRadius = 4.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(track.displayTitle(), color = TextPrimary, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val subtitle = Modifier.weight(1f, fill = false)
                    if (current) {
                        val tint = if (playing) AccentStrong else TextSecondary
                        Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PauseCircle, null,
                            Modifier.size(16.dp), tint = tint)
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(if (playing) R.string.now_playing else R.string.paused),
                            subtitle, color = tint, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    } else {
                        val artist = track.displayArtist()
                        Text(if (track.isPreview) stringResource(R.string.preview_artist, artist) else artist,
                            subtitle, color = TextSecondary, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (likedBy.isNotEmpty()) {
                        Text(" · ", color = TextSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        LikersAvatarStack(likedBy)
                    }
                }
            }
        }
        trailing()
    }
}

@Composable
internal fun LikersAvatarStack(users: List<LikedByUser>, size: Dp = 18.dp, describe: Boolean = true) {
    val visible = users.take(3)
    val label = stringResource(R.string.track_liked_by, visible.joinToString(", ") { it.name })
    Row(
        horizontalArrangement = Arrangement.spacedBy((-6).dp),
        modifier = Modifier.clearAndSetSemantics { if (describe) contentDescription = label },
    ) {
        visible.forEachIndexed { index, user ->
            AvatarImage(user.name, user.avatarUrl, Accent,
                Modifier.size(size).zIndex(-index.toFloat()).background(SurfaceBase, CircleShape)
                    .border(1.5.dp, SurfaceBase, CircleShape),
                textStyle = MaterialTheme.typography.labelSmall)
        }
    }
}
