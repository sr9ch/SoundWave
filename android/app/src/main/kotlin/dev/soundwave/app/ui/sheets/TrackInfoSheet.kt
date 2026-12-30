package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val station: Boolean,
    val download: Boolean,
    val offline: Boolean,
)

internal fun trackActions(track: Track, signedIn: Boolean): TrackActions {
    val remote = (track.id.toULongOrNull() ?: 0uL) > 0uL
    val link = track.permalinkUrl?.takeIf { raw ->
        val uri = runCatching { URI(raw) }.getOrNull() ?: return@takeIf false
        uri.scheme == "https" && uri.host in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com") &&
            uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
            uri.rawPath.split('/').count { it.isNotBlank() } == 2 && uri.rawQuery == null && uri.rawFragment == null
    }
    return TrackActions(
        link = link,
        artist = track.artistId?.removePrefix("soundcloud:users:")?.takeIf(String::isNotBlank),
        comments = remote,
        accountActions = signedIn && remote,
        station = remote && !track.isPreview && track.isAvailable,
        download = remote && !track.isPreview && track.restriction == null,
        offline = track.localPath != null,
    )
}

private enum class TrackPopup { PLAYLIST, CREATE, OFFLINE, FILTER, REPORT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackInfoSheet(
    track: Track,
    signedIn: Boolean,
    accountName: String?,
    avatarUrl: String?,
    filter: FeedFilter?,
    onFilter: (FeedFilter) -> Unit,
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
    onQueueNext: () -> Unit,
    onQueueLast: () -> Unit,
    onStation: () -> Unit,
) {
    val actions = remember(track, signedIn) { trackActions(track, signedIn) }
    var popup by rememberSaveable { mutableStateOf<TrackPopup?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val title = stringResource(R.string.track_actions, track.displayTitle())
    val closePopup = { popup = null }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
        dragHandle = null,
    ) {
        Box(Modifier.fillMaxWidth().navigationBarsPadding().semantics { paneTitle = title }) {
            Column(Modifier.fillMaxWidth().testTag("track_menu").verticalScroll(scroll).padding(bottom = 16.dp)) {
                VinylHeader(track, accountName?.takeIf { track.isLiked && it.isNotBlank() }, avatarUrl, onDismiss)
                actions.link?.let { ShareTargets(it) }
                ActionDivider()
                MenuAction(
                    stringResource(if (track.isLiked) R.string.liked else R.string.like_action),
                    if (track.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    active = track.isLiked,
                    clickLabel = stringResource(if (track.isLiked) R.string.unlike else R.string.like),
                    onClick = onLike,
                )
                if (track.isAvailable && !track.isPreview) {
                    MenuAction(stringResource(R.string.play_next), ImageVector.vectorResource(R.drawable.ic_play_next)) {
                        onQueueNext(); onDismiss()
                    }
                    MenuAction(stringResource(R.string.play_last), ImageVector.vectorResource(R.drawable.ic_play_last)) {
                        onQueueLast(); onDismiss()
                    }
                }
                if (actions.accountActions) {
                    Box {
                        MenuAction(stringResource(R.string.add_playlist), ImageVector.vectorResource(R.drawable.ic_add_to_set)) {
                            popup = TrackPopup.PLAYLIST
                        }
                        DropdownMenu(popup == TrackPopup.PLAYLIST, closePopup) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.new_playlist)) },
                                onClick = { popup = TrackPopup.CREATE })
                            playlists.forEach { playlist ->
                                DropdownMenuItem(text = { Text(playlist.displayTitle()) },
                                    onClick = { closePopup(); onAddToPlaylist(playlist.id) })
                            }
                        }
                    }
                }
                if (actions.download || actions.offline) {
                    Box {
                        MenuAction(
                            stringResource(when {
                                isDownloading -> R.string.downloading
                                actions.offline -> R.string.downloaded
                                else -> R.string.download
                            }),
                            if (actions.offline) Icons.Outlined.CheckCircle else Icons.Outlined.ArrowCircleDown,
                            enabled = !isDownloading,
                        ) { if (actions.offline) popup = TrackPopup.OFFLINE else onDownload() }
                        DropdownMenu(popup == TrackPopup.OFFLINE, closePopup) {
                            if (actions.download) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.refresh_offline)) },
                                    onClick = { closePopup(); onDownload() })
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.delete_download), color = StatusError) },
                                onClick = { closePopup(); onDeleteDownload() })
                        }
                    }
                }
                if (actions.station) {
                    MenuAction(stringResource(R.string.start_station), ImageVector.vectorResource(R.drawable.ic_station)) {
                        onStation(); onDismiss()
                    }
                }
                if (actions.artist != null || actions.comments) {
                    ActionDivider()
                    actions.artist?.let { id ->
                        MenuAction(stringResource(R.string.artist_profile_action),
                            ImageVector.vectorResource(R.drawable.ic_artist_outline)) { onArtist(id) }
                    }
                    if (actions.comments) {
                        MenuAction(stringResource(R.string.view_comments),
                            ImageVector.vectorResource(R.drawable.ic_comment_outline), onClick = onComments)
                    }
                    if (actions.accountActions) {
                        MenuAction(stringResource(if (track.isReposted) R.string.undo_repost else R.string.repost_soundcloud),
                            ImageVector.vectorResource(R.drawable.ic_track_repost), active = track.isReposted, onClick = onRepost)
                    }
                }
                ActionDivider()
                if (filter != null) {
                    Box {
                        MenuAction(stringResource(R.string.feed_filters), Icons.Outlined.Tune) { popup = TrackPopup.FILTER }
                        DropdownMenu(popup == TrackPopup.FILTER, closePopup) {
                            FeedFilter.entries.forEach { choice ->
                                DropdownMenuItem(text = { Text(stringResource(choice.labelRes),
                                    color = if (choice == filter) Accent else TextPrimary) }, onClick = {
                                    closePopup(); onFilter(choice); onDismiss()
                                })
                            }
                        }
                    }
                }
                MenuAction(stringResource(R.string.about_track), Icons.Outlined.GraphicEq, active = details) {
                    details = !details
                }
                if (details) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { TrackDetails(track) }
                    LaunchedEffect(Unit) {
                        withFrameNanos { }
                        scroll.animateScrollTo(scroll.maxValue)
                    }
                }
                if (actions.link != null) {
                    MenuAction(stringResource(R.string.report_track), ImageVector.vectorResource(R.drawable.ic_track_report)) {
                        popup = TrackPopup.REPORT
                    }
                }
            }
            LocalSheetSnackbarHost.current()
        }
        if (popup == TrackPopup.CREATE) CreatePlaylistDialog(onDismiss = closePopup, onCreate = onSaveTrack)
        if (popup == TrackPopup.REPORT && actions.link != null) ReportTrackDialog(actions.link, closePopup)
    }
}

@Composable
private fun ActionDivider() {
    HorizontalDivider(color = BorderSubtle)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun MenuAction(
    label: String,
    icon: ImageVector,
    active: Boolean = false,
    enabled: Boolean = true,
    clickLabel: String? = null,
    onClick: () -> Unit,
) {
    val tint = when {
        active -> Accent
        enabled -> TextPrimary
        else -> TextSecondary
    }
    Row(
        Modifier.fillMaxWidth().clickable(enabled, clickLabel, Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint)
        Text(label, color = tint, style = MaterialTheme.typography.bodyMedium, fontSize = 16.sp,
            lineHeight = 21.sp, letterSpacing = .4.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
    }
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
