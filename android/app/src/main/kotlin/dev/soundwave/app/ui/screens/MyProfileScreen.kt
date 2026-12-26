package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.ProfileConnections
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.state.PlaylistLibraryState
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.*

@Composable
internal fun MyProfileScreen(
    artist: ArtistSummary,
    state: SoundWaveUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    loadConnections: suspend (ProfileConnections) -> List<ArtistSummary>,
    onOpenConnection: (ArtistSummary) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onPlayProfile: (Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onToggleLike: (String) -> Unit,
    onToggleRepost: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyListState()
    val collapseAt = with(LocalDensity.current) { 140.dp.roundToPx() - WindowInsets.statusBars.getTop(this) - 56.dp.roundToPx() }
    val collapsed by remember(list, collapseAt) {
        derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset >= collapseAt }
    }
    var connections by rememberSaveable(artist.id) { mutableStateOf<ProfileConnections?>(null) }
    val playlists = state.artistPlaylists
    val uploads = remember(state.artistTracks, state.tracksById) {
        state.artistTracks.map { state.tracksById[it.id] ?: it }
    }
    val reposts = remember(state.profileRepostIds, state.tracksById) {
        state.profileRepostIds.mapNotNull(state.tracksById::get)
    }
    // Device-only favorites aren't public SoundCloud activity.
    val likes = remember(state.cloudLikeIds, state.tracksById) {
        state.cloudLikeIds.orEmpty().mapNotNull(state.tracksById::get)
    }
    val loading = state.isArtistLoading || state.playlistLibraryState == PlaylistLibraryState.LOADING
    val error = state.playlistLibraryState.errorMessage
        ?: if (state.profilePostsFailed) "Не удалось загрузить публикации SoundCloud." else null
    val current = state.currentTrackId
    val started = state.isPlaying || state.positionMs > 0 || state.historyTrackIds.firstOrNull() == current
    val controlsCurrent = current != null && started && (current in state.profileRepostIds ||
        uploads.any { it.id == current } || playlists.any { current in it.trackIds })
    val canPlay = uploads.any { it.isAvailable } || reposts.any { it.isAvailable } ||
        playlists.any { it.isPartial || it.trackIds.isNotEmpty() || it.tracks.isNotEmpty() }
    val edit = rememberProfileEditor(artist.profileUrl, onRefresh)
    Box(
        modifier.fillMaxSize().background(SurfaceBase).pointerInput(Unit) { detectTapGestures(onTap = {}) },
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = list,
            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().testTag("profile_content"),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item("hero") {
                ArtistHeaderImage(artist, edgeToEdge = true)
                ProfileDetails(artist, onConnection = { connections = it })
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (edit != null) {
                        IconButton(onClick = edit) {
                            Icon(Icons.Outlined.Edit, "Редактировать профиль в SoundCloud", tint = TextSecondary)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (canPlay || controlsCurrent) {
                        IconButton(onClick = { onPlayProfile(true) }, enabled = canPlay) {
                            Icon(Icons.Rounded.Shuffle, "Перемешать треки профиля",
                                tint = if (controlsCurrent && state.shuffleEnabled) AccentOrange else TextSecondary)
                        }
                        Spacer(Modifier.width(10.dp))
                        val playing = controlsCurrent && state.isPlaying
                        CollectionPlayButton(
                            modifier = Modifier.size(48.dp),
                            contentDescription = if (playing) "Приостановить профиль" else "Слушать профиль",
                            isPlaying = playing,
                        ) {
                            if (controlsCurrent) onTogglePlayPause() else onPlayProfile(false)
                        }
                    }
                }
            }
            if (error != null) item("error") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    PrimaryButton(text = "Повторить", onClick = onRefresh)
                }
            }
            if (loading) item("loading") { CollectionLoading() }
            fun section(title: String, tracks: List<Track>) {
                if (tracks.isEmpty()) return
                item(title) {
                    val ids = remember(tracks) { tracks.map { it.id } }
                    ProfileTrackSection(title, tracks, current, state.isPlaying,
                        onPlay = { onPlayTrack(it, ids) }, onToggleLike, onToggleRepost, onQueueNext)
                }
            }
            section("Треки", uploads)
            if (playlists.isNotEmpty()) item("playlists") {
                PlaylistShelf("Плейлисты", playlists, onOpenPlaylist, ownerName = artist.name)
            }
            section("Репосты", reposts)
            section("Лайки", likes)
            artist.description?.let { bio ->
                item("bio") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("О себе", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                        Text(bio, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                }
            }
            if (!loading && !state.isLoadingLikes && error == null && uploads.isEmpty() && playlists.isEmpty() &&
                reposts.isEmpty() && likes.isEmpty()
            ) item("empty") {
                Text("Здесь пока нет публикаций", Modifier.padding(16.dp), color = TextSecondary)
            }
        }
        ProfileToolbar(artist, collapsed, onBack, onRefresh)
    }
    connections?.let { kind ->
        ProfileConnectionsSheet(kind, loadConnections, onClose = { connections = null }) {
            connections = null
            onOpenConnection(it)
        }
    }
}

@Composable
private fun ProfileDetails(artist: ArtistSummary, onConnection: (ProfileConnections) -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(artist.name, Modifier.weight(1f, fill = false).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            if (artist.isVerified) {
                Icon(Icons.Rounded.CheckCircle, "Проверенный аккаунт", Modifier.padding(start = 6.dp).size(18.dp), tint = AccentOrange)
            }
        }
        val location = listOfNotNull(artist.city, artist.country).distinct().joinToString(", ")
        if (location.isNotBlank()) {
            Text(location, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val followers = artist.followersLabel.takeIf { it.isNotBlank() }
            val following = artist.followingsLabel
            if (followers != null) {
                Text(formatCount(followers, "подписчик", "подписчика", "подписчиков"),
                    Modifier.clickable { onConnection(ProfileConnections.FOLLOWERS) }.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            if (followers != null && following != null) Text(" · ", color = TextSecondary)
            if (following != null) {
                Text(formatCount(following, "подписка", "подписки", "подписок"),
                    Modifier.clickable { onConnection(ProfileConnections.FOLLOWING) }.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileTrackSection(
    title: String,
    tracks: List<Track>,
    current: String?,
    playing: Boolean,
    onPlay: (String) -> Unit,
    onLike: (String) -> Unit,
    onRepost: (String) -> Unit,
    onQueue: (String) -> Unit,
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        if (tracks.size > 3) {
            Text("Смотреть все", Modifier.clip(CircleShape).background(SurfaceHigh).clickable { showAll = true }
                .padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        }
    }
    Spacer(Modifier.height(8.dp))
    @Composable fun Song(track: Track) {
        var menu by remember(track.id) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().clickable { onPlay(track.id) }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ArtworkTile(track.artworkPalette, Modifier.size(48.dp), artworkUrl = track.artworkUrl, cornerRadius = 0.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = TextSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.title, style = MaterialTheme.typography.titleSmall,
                    color = if (track.id == current && playing) AccentOrange else TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val notice = if (!track.isAvailable) track.restriction?.label else if (track.isPreview) "Фрагмент" else null
                if (notice != null) Text(notice, style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Rounded.MoreVert, "Действия с треком ${track.title}", tint = TextPrimary)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (track.isLiked) "Убрать лайк" else "Лайкнуть трек") },
                        onClick = { menu = false; onLike(track.id) })
                    DropdownMenuItem(text = { Text(if (track.isReposted) "Отменить репост" else "Сделать репост") },
                        onClick = { menu = false; onRepost(track.id) })
                    if (track.isAvailable && !track.isPreview) {
                        DropdownMenuItem(text = { Text("Слушать следующим") }, onClick = { menu = false; onQueue(track.id) })
                    }
                }
            }
        }
    }
    tracks.take(3).forEach { Song(it) }
    if (showAll) {
        ModalBottomSheet(onDismissRequest = { showAll = false }, containerColor = SurfaceBase,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Text(title, Modifier.padding(16.dp), style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            LazyColumn { items(tracks, key = { it.id }) { Song(it) } }
        }
    }
}
