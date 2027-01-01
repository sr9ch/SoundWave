package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.displaySubtitle
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.theme.BgCanvas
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
    onTrackInfo: (String) -> Unit,
    modifier: Modifier = Modifier,
    likedBy: (String) -> List<LikedByUser> = { emptyList() },
    isLoading: Boolean = false,
    onTogglePlaylistPlayback: (() -> Unit)? = null,
) {
    val tracks = playlist.tracks
    val previewCount = remember(tracks) { tracks.count { it.isPreview } }
    val fullCount = tracks.size - previewCount
    val totalDurationMs = remember(tracks) { tracks.sumOf { it.durationMs } }
    val coverUrl = playlist.artworkUrl ?: tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
    val count = maxOf(tracks.size, playlist.trackIds.size)
    val resources = LocalResources.current
    val subtitle = playlist.displaySubtitle()
    val metadata = buildList {
        when {
            previewCount > 0 -> {
                if (fullCount == 0) {
                    add(resources.getQuantityString(R.plurals.tracks, previewCount, previewCount))
                    add(if (previewCount == 1) resources.getString(R.string.preview_only) else resources.getString(R.string.previews_only))
                } else {
                    add(resources.getQuantityString(R.plurals.full_tracks, fullCount, fullCount))
                    add(resources.getQuantityString(R.plurals.previews, previewCount, previewCount))
                }
                if (playlist.unavailableTrackCount > 0) add(resources.getString(R.string.unavailable_count, playlist.unavailableTrackCount))
            }
            !playlist.isPartial && playlist.unavailableTrackCount > 0 ->
                add(resources.getString(R.string.available_count, count, count + playlist.unavailableTrackCount))
            !playlist.isPartial && count > 0 -> add(resources.getQuantityString(R.plurals.tracks, count, count))
            subtitle.isNotBlank() -> add(subtitle)
        }
        if (previewCount == 0 && !playlist.isPartial && totalDurationMs > 0L && count == tracks.size) {
            add(formatDuration(totalDurationMs))
        }
    }.joinToString(" · ")

    CollectionPage(
        type = if (playlist.isStation) stringResource(R.string.station) else stringResource(R.string.playlist),
        name = playlist.displayTitle(),
        onBack = onBack,
        modifier = modifier,
    ) {
        item(key = "pl_hero", contentType = "hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to BgCanvas,
                            0.3f to playlist.artworkPalette.primary.copy(alpha = 0.28f),
                            1f to BgCanvas,
                        ),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ArtworkTile(
                    palette = playlist.artworkPalette,
                    artworkUrl = coverUrl,
                    highRes = true,
                    modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth(0.65f).aspectRatio(1f),
                    cornerRadius = 4.dp,
                    monogramSizeSp = 44f,
                )
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playlist.displayTitle(),
                            style = MaterialTheme.typography.headlineLarge,
                            color = TextPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (playlist.curator.isNotBlank()) {
                            Text(
                                text = playlist.curator,
                                style = MaterialTheme.typography.bodyLarge,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 5.dp),
                            )
                        }
                        if (metadata.isNotBlank()) {
                            Text(
                                text = metadata,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    if (tracks.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        CollectionPlayButton(
                            contentDescription = when {
                                onTogglePlaylistPlayback != null && isPlaying -> stringResource(R.string.pause_playlist)
                                onTogglePlaylistPlayback != null -> stringResource(R.string.resume_playlist)
                                previewCount == 0 -> stringResource(R.string.listen)
                                fullCount > 0 -> stringResource(R.string.play_full)
                                previewCount == 1 -> stringResource(R.string.play_preview)
                                else -> stringResource(R.string.play_previews)
                            },
                            isPlaying = onTogglePlaylistPlayback != null && isPlaying,
                            onClick = onTogglePlaylistPlayback ?: onPlayAll,
                        )
                    }
                }
            }
        }

        if (isLoading && tracks.isEmpty()) {
            item { CollectionLoading() }
        } else if (tracks.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.empty_playlist),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            // A playlist can include the same track more than once.
            itemsIndexed(
                items = tracks,
                key = { index, track -> "plt_${track.id}_$index" },
                contentType = { _, _ -> "track_row" },
            ) { index, track ->
                TrackRow(
                    track = track,
                    likedBy = likedBy(track.id),
                    isCurrentTrack = track.id == currentTrackId,
                    isPlaying = isPlaying && track.id == currentTrackId,
                    onClick = {
                        // Start at the tapped occurrence, even if an earlier row has the same ID.
                        val queue = if (track.isPreview) emptyList() else {
                            tracks.asSequence().drop(index).filterNot { it.isPreview }.map { it.id }.toList()
                        }
                        onPlayTrack(track.id, queue)
                    },
                    onToggleLike = { onToggleLike(track.id) },
                    onTrackInfo = { onTrackInfo(track.id) },
                )
            }
        }
    }
}

/** Shared full-screen navigation and scroll treatment for artists and playlists. */
@Composable
internal fun CollectionPage(
    type: String,
    name: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    val showName by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }

    Column(
        modifier = modifier.fillMaxSize().background(BgCanvas)
            // Absorb taps in the empty toolbar and side margins above the player.
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back), tint = TextPrimary)
            }
            Text(
                text = if (showName) name else type,
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            content = content,
        )
    }
}

@Composable
internal fun CollectionPlayButton(
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.listen),
    isPlaying: Boolean = false,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(52.dp).background(TextPrimary, CircleShape),
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = contentDescription,
            tint = BgCanvas,
            modifier = Modifier.size(32.dp),
        )
    }
}

@Composable
internal fun CollectionLoading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = TextPrimary)
    }
}
