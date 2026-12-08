package dev.soundwave.app.ui.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.AudioLabConfig
import dev.soundwave.app.domain.EqPreset
import dev.soundwave.app.domain.SleepTimerOption
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatDuration
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.FilterPill
import dev.soundwave.app.ui.components.HeaderActionButton
import dev.soundwave.app.ui.components.IconActionButton
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.components.SheetHeader
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.SheetEntrance
import dev.soundwave.app.ui.theme.StatusOffline
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.SurfaceHigh
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bandLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        SheetEntrance {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 4.dp),
        ) {
            SheetHeader(
                title = "Audio Lab",
                subtitle = "Эквалайзер, скорость, кроссфейд и таймер сна",
                onDismiss = onDismiss,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Эквалайзер включён",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                )
                Switch(
                    checked = config.eqEnabled,
                    onCheckedChange = { onToggleEq() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = AccentOrange,
                    ),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // EQ Presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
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

            Spacer(modifier = Modifier.height(14.dp))

            // 5-Band EQ Sliders with smooth preset transitions & enabled fade
            val eqPanelAlphaState = animateFloatAsState(
                targetValue = if (config.eqEnabled) 1f else 0.55f,
                animationSpec = MotionTokens.easeOutTween(MotionTokens.DURATION_TAB_MS),
                label = "eq_panel_alpha",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = eqPanelAlphaState.value }
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceElevated)
                    .border(0.75.dp, BorderSubtle, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                config.eqBandsDb.forEachIndexed { idx, db ->
                    // Animate smoothly when switching presets, but track finger 1:1 on manual drag.
                    val animatedPresetDb by animateFloatAsState(
                        targetValue = db,
                        animationSpec = MotionTokens.SpringSnappy,
                        label = "eq_band_$idx",
                    )
                    val sliderValue = if (config.activePreset != null) animatedPresetDb else db
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = bandLabels.getOrElse(idx) { "" },
                            style = TabularTelemetryStyle,
                            color = TextSecondary,
                            modifier = Modifier.width(54.dp),
                        )
                        Slider(
                            value = sliderValue,
                            onValueChange = { onUpdateBand(idx, it) },
                            valueRange = -12f..12f,
                            enabled = config.eqEnabled,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentOrange,
                                activeTrackColor = AccentOrange,
                                inactiveTrackColor = SurfaceHigh,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "%+.1f".format(db),
                            style = TabularTelemetryStyle,
                            color = if (config.eqEnabled) TextPrimary else TextMuted,
                            modifier = Modifier.width(44.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Speed & Pitch Lab (Slowed + Reverb / Nightcore ready)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Скорость и тональность",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                Text(
                    text = "%.2fx".format(config.playbackSpeed),
                    style = TabularTelemetryStyle,
                    color = AccentOrange,
                )
            }
            Slider(
                value = config.playbackSpeed,
                onValueChange = onUpdateSpeed,
                valueRange = 0.5f..2.0f,
                colors = SliderDefaults.colors(
                    thumbColor = AccentOrange,
                    activeTrackColor = AccentOrange,
                    inactiveTrackColor = SurfaceHigh,
                ),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(0.85f to "0.85x Slowed", 1.0f to "1.0x Оригинал", 1.25f to "1.25x Sped Up").forEach { (spd, title) ->
                    FilterPill(
                        label = title,
                        selected = kotlin.math.abs(config.playbackSpeed - spd) < 0.03f,
                        onClick = { onUpdateSpeed(spd) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            ToggleRow(
                title = "Фиксация тональности (Pitch Lock)",
                subtitle = if (config.pitchLock) "Тональность сохраняется при смене скорости" else "Виниловый эффект: скорость меняет тон",
                checked = config.pitchLock,
                onCheckedChange = { onTogglePitchLock() },
            )

            HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 10.dp))

            ToggleRow(
                title = "ReplayGain (выравнивание громкости)",
                subtitle = "Автобаланс громких и тихих андеграунд-записей",
                checked = config.replayGainEnabled,
                onCheckedChange = { onToggleReplayGain() },
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Crossfade
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Crossfade между треками",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                Text(
                    text = if (config.crossfadeSeconds == 0) "Выкл" else "${config.crossfadeSeconds} сек",
                    style = TabularTelemetryStyle,
                    color = AccentOrange,
                )
            }
            Slider(
                value = config.crossfadeSeconds.toFloat(),
                onValueChange = { onUpdateCrossfade(it.toInt()) },
                valueRange = 0f..12f,
                steps = 11,
                colors = SliderDefaults.colors(
                    thumbColor = AccentOrange,
                    activeTrackColor = AccentOrange,
                    inactiveTrackColor = SurfaceHigh,
                ),
            )

            HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 10.dp))

            // Sleep Timer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Таймер сна",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                config.sleepTimerRemainingSec?.takeIf { it > 0 }?.let { rem ->
                    Text(
                        text = "Осталось ${formatDuration(rem * 1000L)}",
                        style = TabularTelemetryStyle,
                        color = AccentOrange,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SleepTimerOption.entries.forEach { option ->
                    FilterPill(
                        label = option.label,
                        selected = config.sleepTimer == option,
                        onClick = { onSelectSleepTimer(option) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AccentOrange,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showSaveDialog by remember { mutableStateOf(false) }
    var playlistTitle by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            SheetHeader(
                title = "Очередь воспроизведения",
                onDismiss = onDismiss,
            )

            if (currentTrack != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "СЕЙЧАС ИГРАЕТ",
                    style = TabularTelemetryStyle,
                    color = TextMuted,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceElevated)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtworkTile(
                        palette = currentTrack.artworkPalette,
                        artworkUrl = currentTrack.artworkUrl,
                        modifier = Modifier.size(42.dp),
                        cornerRadius = 6.dp,
                        monogramSizeSp = 11f,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentTrack.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = AccentOrange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = currentTrack.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            ToggleRow(
                title = "Бесконечное радио (Autoplay)",
                subtitle = "Подбирать похожие треки после конца очереди",
                checked = autoplayRadio,
                onCheckedChange = { onToggleAutoplay() },
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "ДАЛЕЕ (${queueTracks.size})",
                    style = TabularTelemetryStyle,
                    color = TextMuted,
                )
                if (queueTracks.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeaderActionButton(
                            label = "В плейлист",
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            onClick = {
                                playlistTitle = currentTrack?.title?.let { "Микс: $it" } ?: "Моя очередь"
                                showSaveDialog = true
                            },
                        )
                        HeaderActionButton(
                            label = "Очистить",
                            onClick = onClearQueue,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            if (queueTracks.isEmpty()) {
                Text(
                    text = "Очередь пуста — добавь треки кнопкой «+» из ленты или поиска.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(
                        items = queueTracks,
                        key = { _, t -> t.id },
                        contentType = { _, _ -> "queue_item" },
                    ) { index, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceElevated.copy(alpha = 0.7f))
                                .clickable { onPlayFromQueue(track.id) }
                                .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ArtworkTile(
                                palette = track.artworkPalette,
                                artworkUrl = track.artworkUrl,
                                modifier = Modifier.size(40.dp),
                                cornerRadius = 6.dp,
                                monogramSizeSp = 10f,
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${track.artist} · ${formatDuration(track.durationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                )
                            }
                            IconActionButton(
                                icon = Icons.Rounded.ArrowUpward,
                                contentDescription = "Выше",
                                onClick = { onMoveItem(index, -1) },
                                enabled = index > 0,
                                tint = TextSecondary,
                                iconSize = 18.dp,
                            )
                            IconActionButton(
                                icon = Icons.Rounded.ArrowDownward,
                                contentDescription = "Ниже",
                                onClick = { onMoveItem(index, 1) },
                                enabled = index < queueTracks.lastIndex,
                                tint = TextSecondary,
                                iconSize = 18.dp,
                            )
                            IconActionButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = "Убрать из очереди",
                                onClick = { onRemoveItem(index) },
                                tint = TextSecondary,
                                iconSize = 18.dp,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = SurfaceElevated,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Сохранить очередь как плейлист") },
            text = {
                OutlinedTextField(
                    value = playlistTitle,
                    onValueChange = { playlistTitle = it },
                    label = { Text("Название плейлиста") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveQueueAsPlaylist(playlistTitle)
                        showSaveDialog = false
                    },
                    enabled = playlistTitle.isNotBlank(),
                ) { Text("Сохранить", color = AccentOrange) }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("Отмена", color = TextSecondary)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsSheet(
    comments: List<TimedComment>,
    positionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onSeekToComment: (Long) -> Unit,
    onPostComment: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            SheetHeader(
                title = "Комментарии на таймлайне (${comments.size})",
                subtitle = "Нажми на любой комментарий, чтобы перейти к таймкоду",
                onDismiss = onDismiss,
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (comments.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceElevated)
                        .border(0.75.dp, BorderSubtle, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Комментариев пока нет — напиши первый",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
            } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = comments,
                    key = { it.id },
                    contentType = { "comment_row" },
                ) { comment ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceElevated)
                            .clickable {
                                onSeekToComment(comment.timestampMs)
                                onDismiss()
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AvatarImage(
                            name = comment.author,
                            avatarUrl = comment.authorAvatarUrl,
                            accent = comment.avatarColor,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.size(30.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = comment.author,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary,
                                )
                                Text(
                                    text = "в ${formatDuration(comment.timestampMs)} · ${comment.postedAgo}",
                                    style = TabularTelemetryStyle,
                                    color = AccentOrange,
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = comment.body,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                            )
                        }
                    }
                }
            }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Composer pinned to current playback timestamp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceElevated)
                    .border(0.75.dp, BorderSubtle, RoundedCornerShape(12.dp))
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (draft.isEmpty()) {
                        CommentTimestampPlaceholder(positionMsProvider = positionMsProvider)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                        cursorBrush = SolidColor(AccentOrange),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                IconActionButton(
                    icon = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Отправить комментарий",
                    onClick = {
                        if (draft.isNotBlank()) {
                            onPostComment(draft)
                            draft = ""
                        }
                    },
                    iconSize = 18.dp,
                    tint = if (draft.isNotBlank()) AccentOrange else TextMuted,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CommentTimestampPlaceholder(positionMsProvider: () -> Long) {
    val sec by remember(positionMsProvider) {
        derivedStateOf { (positionMsProvider() / 1000L).coerceAtLeast(0L) }
    }
    Text(
        text = "Комментарий на ${formatDuration(sec * 1000L)}...",
        style = MaterialTheme.typography.bodyMedium,
        color = TextMuted,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var playlistMenuExpanded by remember { mutableStateOf(false) }
    val offlineSizeLabel by produceState<String?>(initialValue = null, track.localPath) {
        val path = track.localPath
        value = if (path == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val bytes = runCatching { File(path).length() }.getOrDefault(0L)
                if (bytes > 0L) "%.1f МБ · доступно офлайн".format(bytes / (1024.0 * 1024.0))
                else "Доступно офлайн"
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        SheetEntrance {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            SheetHeader(
                title = "Технические данные трека",
                onDismiss = onDismiss,
            )
            Spacer(modifier = Modifier.height(12.dp))
            InfoRow("Трек", track.title)
            InfoRow("Исполнитель", "${track.artist} (${track.artistHandle})")
            InfoRow("Кодек / Битрейт", "${track.audioFormat.codec} · ${track.audioFormat.bitrateKbps} kbps")
            InfoRow("Частота дискретизации", "${track.audioFormat.sampleRateHz} Hz")
            track.audioFormat.bpm?.let { InfoRow("Темп / Тональность", "$it BPM · ${track.audioFormat.musicalKey ?: "—"}") }
            InfoRow("Опубликовано", track.uploadedAgo)
            offlineSizeLabel?.let { sizeLabel ->
                InfoRow("Офлайн-файл", sizeLabel, valueColor = StatusOffline)
            }

            if (track.tags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(text = "Теги", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    track.tags.forEach { tag ->
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(text = "#$tag", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (playlists.isNotEmpty()) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    SecondaryButton(
                        text = "Добавить в плейлист",
                        onClick = { playlistMenuExpanded = true },
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(
                        expanded = playlistMenuExpanded,
                        onDismissRequest = { playlistMenuExpanded = false },
                    ) {
                        playlists.forEach { playlist ->
                            DropdownMenuItem(
                                text = { Text(playlist.title) },
                                onClick = {
                                    playlistMenuExpanded = false
                                    onAddToPlaylist(playlist.id)
                                },
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            if (!track.permalinkUrl.isNullOrBlank()) {
                SecondaryButton(
                    text = "Поделиться треком",
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "${track.artist} — ${track.title}")
                            putExtra(Intent.EXTRA_TEXT, "${track.artist} — ${track.title}\n${track.permalinkUrl}")
                        }
                        runCatching { context.startActivity(Intent.createChooser(share, "Поделиться треком")) }
                    },
                    icon = Icons.Rounded.Share,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            PrimaryButton(
                text = when {
                    isDownloading -> "Скачивание…"
                    track.localPath == null -> "Скачать для офлайна"
                    else -> "Обновить офлайн-файл"
                },
                enabled = !isDownloading && !track.id.startsWith("local_"),
                onClick = onDownload,
                icon = Icons.Rounded.SaveAlt,
                modifier = Modifier.fillMaxWidth(),
            )
            if (track.localPath != null) {
                Spacer(modifier = Modifier.height(8.dp))
                SecondaryButton(
                    text = "Удалить скачанное",
                    onClick = onDeleteDownload,
                    icon = Icons.Rounded.DeleteOutline,
                    destructive = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(modifier = Modifier.height(22.dp))
        }
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueColor: Color = TextPrimary,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportBackupSheet(
    jsonPreview: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var copied by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceBase,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        SheetEntrance {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            SheetHeader(
                title = "Экспорт медиатеки (JSON)",
                onDismiss = onDismiss,
            )
            Text(
                text = "Снимок твоих лайков, плейлистов и скачанных треков для резервного копирования.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(BgCanvas)
                    .border(0.75.dp, BorderSubtle, RoundedCornerShape(12.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = jsonPreview,
                    style = TabularTelemetryStyle,
                    color = StatusOffline,
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            PrimaryButton(
                text = if (copied) "Скопировано в буфер" else "Скопировать JSON",
                icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("SoundWave backup", jsonPreview))
                    copied = true
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            SecondaryButton(
                text = "Поделиться бэкапом",
                icon = Icons.Rounded.Share,
                onClick = {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_SUBJECT, "SoundWave library backup")
                        putExtra(Intent.EXTRA_TEXT, jsonPreview)
                    }
                    runCatching { context.startActivity(Intent.createChooser(share, "Экспорт медиатеки")) }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(20.dp))
        }
        }
    }
}
