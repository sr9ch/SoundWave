package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.domain.*
import dev.soundwave.app.ui.components.CreatePlaylistDialog
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.theme.*
import dev.soundwave.app.ui.timeAgo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI

internal data class TrackActions(
    val link: String?,
    val artist: String?,
    val comments: Boolean,
    val accountActions: Boolean,
    val download: Boolean,
    val offline: Boolean,
)

internal fun trackActions(track: Track, signedIn: Boolean): TrackActions {
    val remote = track.id.toULongOrNull() != null
    val link = track.permalinkUrl?.takeIf { raw ->
        val uri = runCatching { URI(raw) }.getOrNull() ?: return@takeIf false
        uri.scheme == "https" && uri.host in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com") &&
            uri.userInfo == null && (uri.port == -1 || uri.port == 443) && uri.path.split('/').count { it.isNotEmpty() } >= 2
    }
    return TrackActions(
        link = link,
        artist = track.artistId?.takeIf(String::isNotBlank),
        comments = remote,
        accountActions = signedIn && remote,
        download = remote && !track.isPreview && track.isAvailable,
        offline = track.localPath != null,
    )
}

@Composable
internal fun TrackInfoSheet(
    track: Track,
    signedIn: Boolean,
    isDownloading: Boolean,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    playlists: List<Playlist>,
    onAddToPlaylist: (String) -> Unit,
    onSaveTrack: (String) -> Unit,
    onArtist: (String) -> Unit,
    onComments: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onQueueNext: (() -> Unit)?,
) {
    val actions = remember(track, signedIn) { trackActions(track, signedIn) }
    var menu by remember { mutableStateOf(false) }
    var create by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    PlayerSheet(stringResource(R.string.feed_options), onDismiss, header = {}) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp)) {
            VinylHeader(track, onDismiss)
            actions.link?.let { ShareTargets(it) }
            HorizontalDivider(color = BorderSubtle)
            if (actions.accountActions) {
                Box {
                    SheetAction(stringResource(R.string.add_playlist), Icons.AutoMirrored.Rounded.PlaylistAdd, { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.new_playlist)) },
                            onClick = { menu = false; create = true })
                        playlists.forEach { playlist ->
                            DropdownMenuItem(text = { Text(playlist.displayTitle()) },
                                onClick = { menu = false; onAddToPlaylist(playlist.id) })
                        }
                    }
                }
            }
            if (actions.offline) {
                Text(stringResource(R.string.downloaded), color = StatusOffline, modifier = Modifier.padding(top = 8.dp))
            }
            if (actions.download) {
                SheetAction(stringResource(when {
                    isDownloading -> R.string.downloading
                    actions.offline -> R.string.refresh_offline
                    else -> R.string.download_offline
                }), Icons.Rounded.DownloadForOffline, onDownload, enabled = !isDownloading)
            }
            if (actions.offline) {
                SheetAction(stringResource(R.string.delete_download), Icons.Rounded.DeleteOutline,
                    onDeleteDownload, enabled = !isDownloading, tint = StatusError)
            }
            if (onQueueNext != null && track.isAvailable && !track.isPreview) {
                SheetAction(stringResource(R.string.queue_next), Icons.AutoMirrored.Rounded.QueueMusic, onQueueNext)
            }
            HorizontalDivider(color = BorderSubtle)
            actions.artist?.let { id ->
                SheetAction(stringResource(R.string.artist_profile_action), Icons.Rounded.PersonOutline, { onArtist(id) })
            }
            if (actions.comments) {
                SheetAction(stringResource(R.string.view_comments), Icons.Rounded.ChatBubbleOutline, onComments)
            }
            if (actions.accountActions) {
                SheetAction(stringResource(if (track.isReposted) R.string.undo_repost else R.string.repost_soundcloud),
                    Icons.Rounded.Repeat, onRepost, tint = if (track.isReposted) Accent else TextPrimary)
            }
            SheetAction(stringResource(if (track.isLiked) R.string.unlike else R.string.like),
                if (track.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                onLike, tint = if (track.isLiked) Accent else TextPrimary)
            HorizontalDivider(color = BorderSubtle)
            SheetAction(stringResource(R.string.about_track), Icons.Rounded.GraphicEq, { details = !details },
                tint = if (details) Accent else TextPrimary)
            if (details) {
                TrackDetails(track)
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    scroll.animateScrollTo(scroll.maxValue)
                }
            }
        }
    }
    if (create) CreatePlaylistDialog(onDismiss = { create = false }, onCreate = onSaveTrack)
}

@Composable
private fun TrackDetails(track: Track) {
    val resources = LocalResources.current
    val offlineSizeLabel by produceState<String?>(initialValue = null, track.localPath, resources) {
        val path = track.localPath
        value = if (path == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val bytes = runCatching { File(path).length() }.getOrDefault(0L)
                if (bytes > 0L) resources.getString(R.string.offline_size, bytes / (1024.0 * 1024.0))
                else resources.getString(R.string.offline)
            }
        }
    }
    if (track.artistHandle.isNotBlank() && track.artistHandle != track.artist) {
        InfoRow(stringResource(R.string.artist), track.artistHandle)
    }
    InfoRow(stringResource(R.string.duration), formatDuration(track.durationMs))
    val published = if (track.uploadedAt == null && track.localPath != null) {
        stringResource(R.string.downloaded)
    } else resources.timeAgo(track.uploadedAt)
    InfoRow(stringResource(R.string.published), published)
    val audio = track.audioFormat
    InfoRow(stringResource(R.string.format), stringResource(R.string.audio_format, audio.codec, audio.bitrateKbps))
    InfoRow(stringResource(R.string.sample_rate), stringResource(R.string.sample_rate_value, audio.sampleRateHz))
    audio.bpm?.let { InfoRow(stringResource(R.string.tempo), "$it BPM") }
    audio.musicalKey?.takeIf { it.isNotBlank() }?.let { InfoRow(stringResource(R.string.key_signature), it) }
    offlineSizeLabel?.let { InfoRow(stringResource(R.string.on_device), it, valueColor = StatusOffline) }

    if (track.tags.isNotEmpty()) {
        Text(
            text = track.tags.joinToString("   ") { "#${it.trimStart('#')}" },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueColor: Color = TextPrimary,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            textAlign = TextAlign.End,
        )
    }
}
