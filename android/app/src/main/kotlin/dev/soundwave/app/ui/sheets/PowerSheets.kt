package dev.soundwave.app.ui.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.domain.AudioLabConfig
import dev.soundwave.app.domain.EqPreset
import dev.soundwave.app.domain.SleepTimerOption
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.CreatePlaylistDialog
import dev.soundwave.app.ui.components.FilterPill
import dev.soundwave.app.ui.components.IconActionButton
import dev.soundwave.app.ui.components.SheetHeader
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayAuthor
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.gainLabel
import dev.soundwave.app.ui.openSoundCloudTrack
import dev.soundwave.app.ui.speedLabel
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentStrong
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.StatusError
import dev.soundwave.app.ui.theme.StatusOffline
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.SurfaceHigh
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.timeAgo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

// ModalBottomSheet uses its own window, above the activity's snackbar host.
internal val LocalSheetSnackbarHost = staticCompositionLocalOf<@Composable () -> Unit> { {} }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        dragHandle = {
            Box(Modifier.padding(vertical = 10.dp).size(32.dp, 4.dp).background(TextMuted, CircleShape))
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .padding(horizontal = 16.dp),
        ) {
            SheetHeader(title = title, onDismiss = onDismiss)
            HorizontalDivider(color = BorderSubtle)
            LocalSheetSnackbarHost.current()
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioLabSheet(
    config: AudioLabConfig,
    onDismiss: () -> Unit,
    onToggleEq: () -> Unit,
    onSelectPreset: (EqPreset) -> Unit,
    onUpdateBand: (Int, Float) -> Unit,
    onUpdateSpeed: (Float) -> Unit,
    onTogglePitchLock: () -> Unit,
    onToggleReplayGain: () -> Unit,
    onUpdateCrossfade: (Int) -> Unit,
    onSelectSleepTimer: (SleepTimerOption) -> Unit,
) {
    val bands = listOf(stringResource(R.string.hz_60), stringResource(R.string.hz_230), stringResource(R.string.hz_910), stringResource(R.string.khz_3), stringResource(R.string.khz_14))
    PlayerSheet("Audio Lab", onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            ToggleRow(stringResource(R.string.equalizer), config.eqEnabled, onToggleEq)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqPreset.entries.forEach { preset ->
                    FilterPill(
                        label = preset.label,
                        selected = config.eqEnabled && config.activePreset == preset,
                        onClick = { onSelectPreset(preset) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            config.eqBandsDb.forEachIndexed { index, db ->
                val animatedDb by animateFloatAsState(
                    targetValue = db,
                    animationSpec = MotionTokens.SpringSnappy,
                    label = "eq_band_$index",
                )
                val frequency = bands.getOrElse(index) { stringResource(R.string.band_number, index + 1) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = frequency,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.width(58.dp),
                    )
                    AudioSlider(
                        label = frequency,
                        value = if (config.activePreset != null) animatedDb else db,
                        onValueChange = { onUpdateBand(index, it) },
                        range = -12f..12f,
                        enabled = config.eqEnabled,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = LocalResources.current.gainLabel(db),
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.End,
                        color = if (config.eqEnabled) TextPrimary else TextMuted,
                        modifier = Modifier.width(44.dp),
                    )
                }
            }

            HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 10.dp))
            SettingLabel(stringResource(R.string.speed), LocalResources.current.speedLabel(config.playbackSpeed))
            AudioSlider(stringResource(R.string.speed), config.playbackSpeed, onUpdateSpeed, 0.5f..2f)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(0.85f, 1f, 1.25f).forEach { speed ->
                    FilterPill(
                        label = if (speed == 1f) stringResource(R.string.original) else LocalResources.current.speedLabel(speed),
                        selected = kotlin.math.abs(config.playbackSpeed - speed) < 0.03f,
                        onClick = { onUpdateSpeed(speed) },
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            ToggleRow(
                title = stringResource(R.string.pitch_lock),
                subtitle = stringResource(R.string.pitch_lock_hint),
                checked = config.pitchLock,
                onToggle = onTogglePitchLock,
            )
            HorizontalDivider(color = BorderSubtle)
            ToggleRow(
                title = stringResource(R.string.normalize),
                subtitle = "ReplayGain",
                checked = config.replayGainEnabled,
                onToggle = onToggleReplayGain,
            )

            Spacer(Modifier.height(8.dp))
            SettingLabel(
                stringResource(R.string.crossfade),
                if (config.crossfadeSeconds == 0) stringResource(R.string.off) else stringResource(R.string.crossfade_seconds, config.crossfadeSeconds),
            )
            AudioSlider(
                label = stringResource(R.string.crossfade),
                value = config.crossfadeSeconds.toFloat(),
                onValueChange = { onUpdateCrossfade(it.roundToInt()) },
                range = 0f..12f,
                steps = 11,
            )
            HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 10.dp))
            SettingLabel(
                stringResource(R.string.sleep_timer),
                config.sleepTimerRemainingSec?.takeIf { it > 0 }?.let { formatDuration(it * 1000L) }.orEmpty(),
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SleepTimerOption.entries.forEach { option ->
                    FilterPill(
                        label = when (option) {
                            SleepTimerOption.OFF -> stringResource(R.string.off)
                            SleepTimerOption.END_OF_TRACK -> stringResource(R.string.end_track)
                            else -> stringResource(R.string.minutes, checkNotNull(option.seconds) / 60)
                        },
                        selected = config.sleepTimer == option,
                        onClick = { onSelectSleepTimer(option) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingLabel(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    steps: Int = 0,
) {
    val activeColor = if (enabled) TextPrimary else TextMuted
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.semantics { contentDescription = label },
        enabled = enabled,
        valueRange = range,
        steps = steps,
        interactionSource = remember { MutableInteractionSource() },
        thumb = { Box(Modifier.size(16.dp).background(activeColor, CircleShape)) },
        track = { state ->
            val fraction = ((state.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(3.dp).background(BorderSubtle, CircleShape)) {
                Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(activeColor, CircleShape))
            }
        },
    )
}

@Composable
internal fun ToggleRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() })
            .heightIn(min = 54.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = SurfaceHigh,
                uncheckedBorderColor = BorderSubtle,
            ),
        )
    }
}

@Composable
internal fun AutoplayToggle(checked: Boolean, onToggle: () -> Unit) {
    ToggleRow(
        title = stringResource(R.string.autoplay),
        subtitle = stringResource(R.string.autoplay_hint),
        checked = checked,
        onToggle = onToggle,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QueueSheet(
    currentTrack: Track?,
    queueTracks: List<Track>,
    autoplayRadio: Boolean,
    onDismiss: () -> Unit,
    onPlayFromQueue: (String) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onSaveQueueAsPlaylist: (String) -> Unit = {},
) {
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }
    var playlistTitle by rememberSaveable { mutableStateOf("") }
    val currentTitle = currentTrack?.displayTitle()
    val resources = LocalResources.current
    PlayerSheet(stringResource(R.string.queue), onDismiss) {
        // Keep the autoplay and playlist controls reachable on landscape displays.
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 552.dp)) {
            item {
                if (currentTrack != null) {
                    TrackSummary(currentTrack, isCurrent = true)
                    HorizontalDivider(color = BorderSubtle)
                }
                AutoplayToggle(autoplayRadio, onToggleAutoplay)
                HorizontalDivider(color = BorderSubtle)
                if (queueTracks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.queue_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            Text(
                                text = stringResource(R.string.queue_count, queueTracks.size),
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                            )
                        }
                        Row {
                            TextButton(
                                onClick = {
                                    playlistTitle = currentTitle?.let { resources.getString(R.string.mix_name, it) } ?: resources.getString(R.string.my_queue)
                                    showSaveDialog = true
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, Modifier.size(20.dp), tint = TextPrimary)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.to_playlist), color = TextPrimary)
                            }
                            TextButton(onClick = onClearQueue) { Text(stringResource(R.string.clear), color = TextSecondary) }
                        }
                    }
                }
            }
            itemsIndexed(
                items = queueTracks,
                key = { _, track -> track.id },
                contentType = { _, _ -> "queue_item" },
            ) { index, track ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable(onClickLabel = stringResource(R.string.start_playback)) { onPlayFromQueue(track.id) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackSummary(track, modifier = Modifier.weight(1f))
                    IconActionButton(
                        icon = Icons.Rounded.ArrowUpward,
                        contentDescription = stringResource(R.string.move_up),
                        onClick = { onMoveItem(index, -1) },
                        enabled = index > 0,
                        iconSize = 18.dp,
                    )
                    IconActionButton(
                        icon = Icons.Rounded.ArrowDownward,
                        contentDescription = stringResource(R.string.move_down),
                        onClick = { onMoveItem(index, 1) },
                        enabled = index < queueTracks.lastIndex,
                        iconSize = 18.dp,
                    )
                    IconActionButton(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.remove_queue),
                        onClick = { onRemoveItem(index) },
                        iconSize = 19.dp,
                    )
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }

    if (showSaveDialog) {
        CreatePlaylistDialog(
            onDismiss = { showSaveDialog = false },
            onCreate = onSaveQueueAsPlaylist,
            initialTitle = playlistTitle,
            action = stringResource(R.string.save),
        )
    }
}

@Composable
private fun TrackSummary(
    track: Track,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    details: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = if (details) 16.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkTile(
            palette = track.artworkPalette,
            artworkUrl = track.artworkUrl,
            modifier = Modifier.size(if (details) 58.dp else 44.dp),
            cornerRadius = 3.dp,
            monogramSizeSp = 12f,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = track.displayTitle(),
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) AccentStrong else TextPrimary,
                maxLines = if (details) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (details) {
                    listOf(track.displayArtist(), track.artistHandle).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                } else {
                    "${track.displayArtist()} · ${formatDuration(track.durationMs)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = if (details) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isCurrent) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = stringResource(R.string.now_playing),
                tint = Accent,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
fun CommentsSheet(
    comments: List<TimedComment>,
    draft: String,
    sending: Boolean,
    onEditDraft: (String) -> Unit,
    total: Int,
    loaded: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    durationMs: Long,
    positionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onSeekToComment: (Long) -> Unit,
    onPostComment: (String) -> Unit,
) {
    val title = when {
        !loaded -> stringResource(R.string.comments)
        total > comments.size -> stringResource(R.string.comments_of, comments.size, total)
        else -> stringResource(R.string.comments_count, comments.size)
    }
    val commentLabel = stringResource(R.string.comment)
    PlayerSheet(title, onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 400.dp),
        ) {
            if (failed) {
                item {
                    TextButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.comments_failed), color = TextPrimary)
                    }
                }
            } else if (comments.isEmpty()) {
                item {
                    Text(
                        text = when {
                            !loaded -> stringResource(R.string.comments_loading)
                            total > 0 -> stringResource(R.string.comments_unavailable)
                            else -> stringResource(R.string.comments_empty)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 44.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            itemsIndexed(
                items = comments,
                key = { index, comment -> "comment_${comment.id}_$index" },
                contentType = { _, _ -> "comment_row" },
            ) { _, comment ->
                val canSeek = durationMs > 0L && comment.timestampMs in 0..durationMs
                val time = formatDuration(comment.timestampMs)
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable(enabled = canSeek, onClickLabel = stringResource(R.string.jump_time, time)) {
                            onSeekToComment(comment.timestampMs)
                            onDismiss()
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AvatarImage(
                        name = comment.displayAuthor(),
                        avatarUrl = comment.authorAvatarUrl,
                        accent = comment.avatarColor,
                        textStyle = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.size(36.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = comment.displayAuthor(),
                                modifier = Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (canSeek) {
                                Text(time, style = MaterialTheme.typography.labelMedium, color = AccentStrong)
                            }
                            Text(
                                text = LocalResources.current.timeAgo(comment.postedAt),
                                color = TextMuted,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(comment.body, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    }
                }
            }
        }

        HorizontalDivider(color = BorderSubtle)
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = draft,
                onValueChange = onEditDraft,
                modifier = Modifier.weight(1f).semantics { contentDescription = commentLabel },
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                cursorBrush = SolidColor(Accent),
                maxLines = 4,
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) CommentTimestampPlaceholder(positionMsProvider)
                        field()
                    }
                },
            )
            IconActionButton(
                icon = Icons.AutoMirrored.Rounded.Send,
                contentDescription = if (sending) stringResource(R.string.sending_comment) else stringResource(R.string.send_comment),
                onClick = { onPostComment(draft) },
                enabled = !sending && draft.isNotBlank(),
                iconSize = 22.dp,
                tint = Accent,
            )
        }
    }
}

@Composable
private fun CommentTimestampPlaceholder(positionMsProvider: () -> Long) {
    val sec by remember(positionMsProvider) {
        derivedStateOf { (positionMsProvider() / 1000L).coerceAtLeast(0L) }
    }
    Text(
        text = stringResource(R.string.comment_time, formatDuration(sec * 1000L)),
        style = MaterialTheme.typography.bodyMedium,
        color = TextMuted,
    )
}

@Composable
fun TrackInfoSheet(
    track: Track,
    isDownloading: Boolean = false,
    onDismiss: () -> Unit,
    onDownload: () -> Unit = {},
    onDeleteDownload: () -> Unit = {},
    playlists: List<dev.soundwave.app.domain.Playlist> = emptyList(),
    onAddToPlaylist: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var playlistMenuExpanded by remember { mutableStateOf(false) }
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
    PlayerSheet(stringResource(R.string.about_track), onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            TrackSummary(track, details = true)
            HorizontalDivider(color = BorderSubtle)
            if (playlists.isNotEmpty()) {
                Box(Modifier.fillMaxWidth()) {
                    SheetAction(
                        text = stringResource(R.string.add_playlist),
                        onClick = { playlistMenuExpanded = true },
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    )
                    DropdownMenu(
                        expanded = playlistMenuExpanded,
                        onDismissRequest = { playlistMenuExpanded = false },
                    ) {
                        playlists.forEach { playlist ->
                            DropdownMenuItem(
                                text = { Text(playlist.displayTitle()) },
                                onClick = {
                                    playlistMenuExpanded = false
                                    onAddToPlaylist(playlist.id)
                                },
                            )
                        }
                    }
                }
            }
            if (!track.permalinkUrl.isNullOrBlank()) {
                val shareTitle = "${track.displayArtist()} — ${track.displayTitle()}"
                SheetAction(
                    text = stringResource(R.string.open_soundcloud),
                    onClick = { context.openSoundCloudTrack(track.permalinkUrl, resources) },
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                )
                SheetAction(
                    text = resources.getString(R.string.share_track),
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                            putExtra(Intent.EXTRA_TEXT, "$shareTitle\n${track.permalinkUrl}")
                        }
                        runCatching { context.startActivity(Intent.createChooser(share, resources.getString(R.string.share_track))) }
                    },
                    icon = Icons.Rounded.Share,
                )
            }
            if (!track.isPreview) {
                SheetAction(
                    text = when {
                        isDownloading -> stringResource(R.string.downloading)
                        track.localPath == null -> stringResource(R.string.download_offline)
                        else -> stringResource(R.string.refresh_offline)
                    },
                    enabled = !isDownloading && !track.id.startsWith("local_"),
                    onClick = onDownload,
                    icon = Icons.Rounded.SaveAlt,
                )
            }
            if (track.localPath != null) {
                SheetAction(
                    text = stringResource(R.string.delete_download),
                    enabled = !isDownloading,
                    onClick = onDeleteDownload,
                    icon = Icons.Rounded.DeleteOutline,
                    tint = StatusError,
                )
            }

            HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 10.dp))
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
    }
}

@Composable
private fun SheetAction(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = TextPrimary,
) {
    val color = if (enabled) tint else TextMuted
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color)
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

@Composable
fun ExportBackupSheet(
    jsonPreview: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var copied by remember(jsonPreview) { mutableStateOf(false) }
    PlayerSheet(resources.getString(R.string.export_library), onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.export_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            SheetAction(
                text = if (copied) stringResource(R.string.copied_clipboard) else stringResource(R.string.copy_json),
                icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("SoundWave backup", jsonPreview))
                    copied = true
                },
            )
            SheetAction(
                text = stringResource(R.string.share_backup),
                icon = Icons.Rounded.Share,
                onClick = {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_SUBJECT, "SoundWave library backup")
                        putExtra(Intent.EXTRA_TEXT, jsonPreview)
                    }
                    runCatching { context.startActivity(Intent.createChooser(share, resources.getString(R.string.export_library))) }
                },
            )
            HorizontalDivider(color = BorderSubtle)
            Text(
                text = jsonPreview,
                style = TabularTelemetryStyle,
                color = TextSecondary,
                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            )
        }
    }
}
