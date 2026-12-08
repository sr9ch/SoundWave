package dev.soundwave.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatCompactCount
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.AccentOrangeSoft
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.StatusOffline
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.theme.likePopScale
import dev.soundwave.app.ui.theme.pressScale

private val ArtworkThumbShape = RoundedCornerShape(6.dp)

@Composable
fun TrackRow(
    track: Track,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    onQueueNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(if (isCurrentTrack) AccentOrangeSoft.copy(alpha = 0.08f) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Artwork + active playing indicator
        Box(modifier = Modifier.size(52.dp)) {
            ArtworkTile(
                palette = track.artworkPalette,
                artworkUrl = track.artworkUrl,
                modifier = Modifier.size(52.dp),
                cornerRadius = 6.dp,
                monogramSizeSp = 13f,
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(ArtworkThumbShape)
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Equalizer else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Играет" else "На паузе",
                        tint = AccentOrange,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // Track Title + Artist + Compact Telemetry
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isCurrentTrack) AccentOrange else TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isVerifiedArtist) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = AccentOrange,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (track.localPath != null) {
                    Icon(
                        imageVector = Icons.Rounded.OfflinePin,
                        contentDescription = "Скачано",
                        tint = StatusOffline,
                        modifier = Modifier.size(12.dp),
                    )
                }
                val telemetryText = remember(track.playsCount, track.durationMs) {
                    "▶ ${formatCompactCount(track.playsCount)} · ${formatDuration(track.durationMs)}"
                }
                Text(
                    text = telemetryText,
                    style = TabularTelemetryStyle,
                    color = TextMuted,
                    maxLines = 1,
                )
            }
        }

        // Quick actions, same 44dp target on every row
        IconButton(
            onClick = onQueueNext,
            modifier = Modifier.size(44.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.PlaylistAdd,
                contentDescription = "Добавить следующим в очередь",
                tint = TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }

        IconButton(
            onClick = onToggleLike,
            modifier = Modifier
                .size(44.dp)
                .semantics {
                    contentDescription = if (track.isLiked) "Убрать лайк" else "Лайкнуть трек"
                },
        ) {
            Icon(
                imageVector = if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                tint = if (track.isLiked) AccentOrange else TextSecondary,
                modifier = Modifier
                    .likePopScale(track.isLiked)
                    .size(20.dp),
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
        )
        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                color = AccentOrange,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onActionClick)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (selected) AccentOrange else SurfaceElevated,
        animationSpec = MotionTokens.easeOutTween(MotionTokens.DURATION_FAST_MS),
        label = "pill_bg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color.White else TextSecondary,
        animationSpec = MotionTokens.easeOutTween(MotionTokens.DURATION_FAST_MS),
        label = "pill_fg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) AccentOrange else BorderSubtle,
        animationSpec = MotionTokens.easeOutTween(MotionTokens.DURATION_FAST_MS),
        label = "pill_border",
    )
    Box(
        modifier = modifier
            .pressScale(interactionSource, pressedScale = 0.95f)
            .clip(CircleShape)
            .background(bg)
            .border(width = 0.75.dp, color = borderColor, shape = CircleShape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
        )
    }
}
