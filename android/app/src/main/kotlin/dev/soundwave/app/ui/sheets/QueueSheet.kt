package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.RepeatMode
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.*
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun QueueSheet(
    state: SoundWaveUiState,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onTogglePlayback: () -> Unit,
    onTrackInfo: (String) -> Unit,
    onDismiss: () -> Unit,
    onPlayFromQueue: (String) -> Unit,
    onMoveItem: (String, String) -> Unit,
    onRemoveItem: (String) -> Unit,
    onClearQueue: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onSaveQueueAsPlaylist: (String) -> Unit,
) {
    var save by rememberSaveable { mutableStateOf(false) }
    val tracks = remember(state.queueTrackIds, state.tracksById) { state.queueTracks }
    val title = stringResource(R.string.next_up)
    PlayerSheet(title, onDismiss, header = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onDismiss) {
                Box(Modifier.size(34.dp).background(SurfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.close), Modifier.size(21.dp))
                }
            }
            Text(title, Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            IconToggleButton(state.shuffleEnabled, { onToggleShuffle() }) {
                Icon(Icons.Rounded.Shuffle, stringResource(R.string.shuffle),
                    tint = if (state.shuffleEnabled) Accent else TextSecondary)
            }
            val repeat = stringResource(when (state.repeatMode) {
                RepeatMode.OFF -> R.string.repeat_off
                RepeatMode.ALL -> R.string.repeat_queue
                RepeatMode.ONE -> R.string.repeat_track
            })
            IconButton(onCycleRepeat, Modifier.semantics { stateDescription = repeat }) {
                Icon(if (state.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    stringResource(R.string.repeat), tint = if (state.repeatMode == RepeatMode.OFF) TextSecondary else Accent)
            }
        }
    }) {
        QueueList(tracks, onPlayFromQueue, onMoveItem, onRemoveItem, state::likedBy, header = {
            Text(stringResource(R.string.my_queue), Modifier.padding(vertical = 14.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            state.currentTrack?.let { track ->
                CompactTrack(track, state.startedTrack != null, state.isPlaying, onTogglePlayback,
                    likedBy = state.likedBy(track.id)) {
                    TrackOptions { onTrackInfo(track.id) }
                }
            }
        }, footer = {
            if (tracks.isEmpty()) {
                Text(stringResource(R.string.queue_empty), Modifier.padding(vertical = 16.dp), color = TextSecondary)
            } else {
                Text(stringResource(R.string.queue_count, tracks.size), Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ save = true }) { Text(stringResource(R.string.to_playlist)) }
                    TextButton(onClearQueue) { Text(stringResource(R.string.clear), color = TextSecondary) }
                }
            }
            HorizontalDivider(color = BorderSubtle)
            AutoplayToggle(state.autoplayRadio, onToggleAutoplay)
        })
    }
    if (save) {
        val titleText = state.currentTrack?.displayTitle()
        CreatePlaylistDialog(
            onDismiss = { save = false }, onCreate = onSaveQueueAsPlaylist,
            initialTitle = if (titleText == null) stringResource(R.string.my_queue) else stringResource(R.string.mix_name, titleText),
            action = stringResource(R.string.save),
        )
    }
}

internal fun nearestQueueRow(y: Float, rows: List<Pair<String, Float>>): String? =
    rows.minByOrNull { abs(it.second - y) }?.first

private data class Drag(val id: String, val center: Float, val height: Int)

@Composable
private fun QueueList(
    tracks: List<Track>,
    play: (String) -> Unit,
    move: (String, String) -> Unit,
    remove: (String) -> Unit,
    likedBy: (String) -> List<LikedByUser>,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    val list = rememberLazyListState()
    val ids = remember(tracks) { tracks.map { it.id } }
    var drag by remember { mutableStateOf<Drag?>(null) }
    val onMove by rememberUpdatedState(move)
    val currentIds by rememberUpdatedState(ids)
    val isRtl by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)
    fun target(y: Float) = nearestQueueRow(y, list.layoutInfo.visibleItemsInfo.mapNotNull { item ->
        // Header and footer have no track ID.
        val id = item.key as? String ?: return@mapNotNull null
        id to (item.offset + item.size / 2f)
    })
    // Keep the gesture on the viewport: the original row can scroll out of composition.
    val gesture = Modifier.pointerInput(Unit) {
        val grip = 48.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val onGrip = if (isRtl) down.position.x <= grip else down.position.x >= size.width - grip
            if (currentIds.size < 2 || !onGrip) return@awaitEachGesture
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull {
                it.key is String && down.position.y >= it.offset && down.position.y < it.offset + it.size
            } ?: return@awaitEachGesture
            val id = row.key as String
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull { it.id == down.id } ?: break
                    if (change.isConsumed || event.changes.size > 1) break
                    val delta = change.position.y - down.position.y
                    if (!change.pressed) {
                        drag?.let { active ->
                            change.consume()
                            target(active.center)?.takeIf { it != id }?.let { onMove(id, it) }
                        }
                        break
                    }
                    if (drag == null && abs(delta) < viewConfiguration.touchSlop) continue
                    change.consume()
                    val center = (row.offset + row.size / 2f + delta).coerceIn(0f, size.height.toFloat())
                    drag = Drag(id, center, row.size)
                }
            } finally {
                drag = null
            }
        }
    }
    LaunchedEffect(drag?.id) {
        while (drag != null) {
            withFrameNanos { }
            val active = drag ?: break
            val bottom = list.layoutInfo.viewportSize.height
            val edge = minOf(active.height * .7f, bottom * .35f)
            val speed = when {
                active.center < edge -> active.center - edge
                active.center > bottom - edge -> active.center - bottom + edge
                else -> 0f
            }
            if (speed != 0f) list.scrollBy(speed * .12f)
        }
    }
    Box(Modifier.fillMaxWidth().clipToBounds().then(gesture)) {
        val active = drag
        val from = ids.indexOf(active?.id)
        val to = if (active == null) -1 else ids.indexOf(target(active.center))
        LazyColumn(state = list, modifier = Modifier.fillMaxWidth()) {
            item { Column { header() } }
            itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                val shift = when {
                    from < 0 || to < 0 -> 0
                    index > from && index <= to -> -1
                    index < from && index >= to -> 1
                    else -> 0
                }
                CompactTrack(track, false, false, { play(track.id) }, Modifier.graphicsLayer {
                    alpha = if (track.id == active?.id) 0f else 1f
                    translationY = shift * size.height
                }, likedBy(track.id)) {
                    QueueGrip(track, ids, index, move, remove)
                }
            }
            item { Column { footer() } }
        }
        if (active != null && from >= 0) {
            CompactTrack(tracks[from], false, false, {}, Modifier
                .offset { IntOffset(0, (active.center - active.height / 2f).roundToInt()) }
                .background(SurfaceElevated).clearAndSetSemantics {}, likedBy(tracks[from].id)) { GripDots() }
        }
    }
}

@Composable
private fun GripDots() {
    val tint = TextSecondary
    Canvas(Modifier.size(48.dp)) {
        for (x in listOf(-4, 4)) for (y in listOf(-8, 0, 8)) {
            drawCircle(tint, 1.65.dp.toPx(), center + Offset(x.dp.toPx(), y.dp.toPx()))
        }
    }
}

@Composable
private fun QueueGrip(track: Track, ids: List<String>, index: Int, move: (String, String) -> Unit, remove: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val description = stringResource(R.string.queue_handle, track.displayTitle())
    Box {
        IconButton({ expanded = true }, Modifier.semantics { contentDescription = description }) { GripDots() }
        DropdownMenu(expanded, { expanded = false }) {
            for (step in listOf(-1, 1)) {
                val other = ids.getOrNull(index + step) ?: continue
                DropdownMenuItem(
                    text = { Text(stringResource(if (step < 0) R.string.move_up else R.string.move_down)) },
                    onClick = { expanded = false; move(track.id, other) },
                )
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.remove_queue)) },
                onClick = { expanded = false; remove(track.id) })
        }
    }
}
