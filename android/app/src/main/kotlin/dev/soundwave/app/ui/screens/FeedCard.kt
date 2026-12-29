package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayCount
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.theme.AccentOnArtwork

private val CardShape = RoundedCornerShape(16.dp)
private val CoverShade = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.52f), 0.23f to Color.Black.copy(alpha = 0.10f),
    0.55f to Color.Black.copy(alpha = 0.26f), 1f to Color.Black.copy(alpha = 0.78f),
)
private val ActionShade = Brush.horizontalGradient(
    0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.42f),
)

@Composable
internal fun FeedCard(
    track: Track,
    discover: Boolean,
    reason: String?,
    isPlaying: Boolean,
    previewing: Boolean,
    following: Boolean?,
    onPlay: () -> Unit,
    onFollow: () -> Unit,
    onAdd: () -> Unit,
    actions: FeedActions,
    modifier: Modifier = Modifier,
) {
    val audible = isPlaying || previewing
    val sound = if (audible) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff
    val previewLabel = stringResource(if (audible) R.string.feed_mute else R.string.tap_to_preview)
    val toggleSound: () -> Unit = { actions.preview(track.id) }
    val playLabel = stringResource(if (isPlaying) R.string.pause else R.string.play)
    val play: @Composable () -> Unit = {
        IconButton(onClick = onPlay, modifier = Modifier.size(50.dp).testTag("feed_play_${track.id}")
            .background(Color.Black.copy(alpha = 0.18f), CircleShape)
            .border(2.dp, Color.White.copy(alpha = 0.30f), CircleShape)) {
            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, playLabel,
                Modifier.size(30.dp), tint = Color.White)
        }
    }
    val buttons: @Composable () -> Unit = {
        FeedAction(if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            displayCount(track.likesCount), if (track.isLiked) R.string.remove_liked else R.string.like_action,
            if (track.isLiked) AccentOnArtwork else Color.White) { actions.like(track.id) }
        FeedAction(Icons.Outlined.ChatBubbleOutline, displayCount(track.commentsCount.toLong()), R.string.comments) {
            actions.comments(track.id)
        }
        FeedAction(Icons.Outlined.AddBox, stringResource(R.string.feed_add), R.string.add_playlist, onClick = onAdd)
    }
    BoxWithConstraints(modifier.clip(CardShape).testTag("feed_card_${track.id}")) {
        ArtworkTile(palette = track.artworkPalette, artworkUrl = track.artworkUrl, highRes = true,
            modifier = Modifier.fillMaxSize(), cornerRadius = 0.dp, showMonogram = false)
        Box(Modifier.fillMaxSize().background(CoverShade).background(ActionShade))
        if (discover) {
            // Short windows / enlarged fonts can scroll the controls inside the page before paging on.
            val minHeight = 466.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val controls = if (maxHeight < minHeight) {
                Modifier.verticalScroll(rememberScrollState()).heightIn(min = minHeight)
            } else Modifier
            Column(Modifier.fillMaxSize().then(controls)
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp, top = 60.dp)) {
                Column(Modifier.fillMaxWidth().weight(1f).testTag("discover_preview")
                    .clickable(role = Role.Button, onClickLabel = previewLabel, onClick = toggleSound),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    if (!audible) {
                        Text(previewLabel, color = Color.White, style = MaterialTheme.typography.headlineMedium)
                        Spacer(Modifier.height(8.dp))
                    }
                    Icon(sound, if (audible) previewLabel else null,
                        Modifier.size(56.dp).background(Color.Black.copy(alpha = 0.40f), CircleShape).padding(15.dp),
                        tint = Color.White)
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Row(Modifier.weight(1f).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (reason != null) {
                            Icon(Icons.Rounded.Star, null, Modifier.size(18.dp), tint = Color.White)
                            Text(reason, Modifier.padding(start = 6.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { buttons() }
                }
                Row(Modifier.fillMaxWidth().background(track.artworkPalette.primary.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.43f), RoundedCornerShape(12.dp)).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.weight(1f)) {
                        FeedTitle(track)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FeedArtist(track, actions, Modifier.weight(1f, fill = false))
                            if (following != null) {
                                Text(stringResource(if (following) R.string.is_following else R.string.follow),
                                    Modifier.padding(start = 6.dp).clip(CircleShape).testTag("discover_follow")
                                        .clickable(role = Role.Button, onClick = onFollow)
                                        .background(Color.White.copy(alpha = 0.21f)).padding(horizontal = 12.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    play()
                }
            }
        } else {
            Box(Modifier.fillMaxSize().clickable(onClickLabel = playLabel, onClick = onPlay))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 16.dp, end = 80.dp, bottom = 10.dp)) {
                FeedTitle(track)
                if (track.durationMs > 0) Text("· ${formatDuration(track.durationMs)}", color = Color.White,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Spacer(Modifier.height(10.dp))
                FeedArtist(track, actions)
            }
            Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 6.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = toggleSound, modifier = Modifier.testTag("feed_sound_${track.id}")) {
                    Icon(sound, previewLabel, Modifier.size(25.dp), tint = Color.White)
                }
                buttons()
                play()
            }
        }
    }
}

@Composable
private fun FeedTitle(track: Track) {
    Text(track.displayTitle(), style = MaterialTheme.typography.headlineMedium, lineHeight = 24.sp,
        color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun FeedArtist(track: Track, actions: FeedActions, modifier: Modifier = Modifier) {
    val artist = track.displayArtist()
    Row(modifier.heightIn(min = 46.dp).clickable(enabled = track.artistId != null, role = Role.Button,
        onClickLabel = stringResource(R.string.open_artist)) { actions.artist(track) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AvatarImage(artist, track.artistAvatarUrl, track.artworkPalette.secondary, Modifier.size(32.dp))
        Text(artist, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FeedAction(icon: ImageVector, label: String, description: Int, tint: Color = Color.White, onClick: () -> Unit) {
    Column(Modifier.width(64.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, stringResource(description), Modifier.size(24.dp), tint = tint)
        Text(label, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
