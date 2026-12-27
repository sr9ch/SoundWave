package dev.soundwave.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Settings
import dev.soundwave.app.ui.components.CreatePlaylistDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.domain.LibrarySection
import dev.soundwave.app.domain.LibrarySort
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.ui.components.HeaderActionButton
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.IconActionButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.components.SectionHeader
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.state.PlaylistLibraryState
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TabularTelemetryStyle
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@Composable
fun LibraryScreen(
    state: SoundWaveUiState,
    contentPadding: PaddingValues,
    onCloseSection: () -> Unit,
    onSelectSection: (LibrarySection) -> Unit,
    onSelectSort: (LibrarySort) -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onRefresh: () -> Unit,
    onSelectArtist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    onOpenExportBackup: () -> Unit,
    onOpenSettings: () -> Unit,
    onExportDownloads: () -> Unit,
    onLoginClick: () -> Unit,
    onLogout: () -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatePlaylist: (String) -> Unit = {},
    onCheckUpdates: () -> Unit = {},
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var showCreatePlaylist by rememberSaveable { mutableStateOf(false) }

    val tracks = remember(
        state.librarySection,
        state.localLikeIds,
        state.cloudLikeIds,
        state.librarySort,
        state.tracksById,
        state.historyTrackIds,
        state.downloads,
    ) {
        state.libraryTracks
    }
    val localLikes = remember(tracks, state.localLikeIds, state.librarySection) {
        if (state.librarySection == LibrarySection.LIKED) tracks.filter { it.id in state.localLikeIds } else emptyList()
    }
    val remaining = remember(tracks, localLikes) {
        if (localLikes.isEmpty()) tracks else tracks.filterNot { it.id in state.localLikeIds }
    }
    val trackIds = remember(localLikes, remaining) { (localLikes + remaining).map { it.id } }
    val likedCount = remember(state.tracksById) { state.likedTrackCount }

    val history = remember(state.historyTrackIds, state.tracksById) {
        state.historyTrackIds.mapNotNull { state.tracksById[it] }
    }
    val (following, otherArtists) = remember(state.artists) { state.artists.partition { it.isFollowing } }
    val homeList = rememberLazyListState()
    val sectionList = key(state.librarySection) { rememberLazyListState() }
    val inSection = state.isLibrarySectionOpen

    Column(modifier = modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (inSection) {
                IconActionButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Назад в библиотеку",
                    onClick = onCloseSection,
                    modifier = Modifier.size(48.dp),
                    iconSize = 24.dp,
                    tint = TextPrimary,
                )
            } else {
                Box {
                    IconActionButton(
                        icon = Icons.Outlined.AccountCircle,
                        contentDescription = state.accountName?.let { "Аккаунт $it" } ?: "Войти в SoundCloud",
                        onClick = {
                            if (state.accountName == null) onLoginClick()
                            else accountMenuExpanded = true
                        },
                        modifier = Modifier.size(48.dp),
                        iconSize = 28.dp,
                    )
                    DropdownMenu(
                        expanded = accountMenuExpanded,
                        onDismissRequest = { accountMenuExpanded = false },
                        containerColor = SurfaceElevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Мой профиль · @${state.accountName.orEmpty()}", color = TextPrimary) },
                            onClick = {
                                accountMenuExpanded = false
                                onOpenProfile()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Выйти из аккаунта", color = TextPrimary) },
                            onClick = {
                                accountMenuExpanded = false
                                onLogout()
                            },
                        )
                    }
                }
            }
            Text(
                text = if (inSection) state.librarySection.displayTitle else "Библиотека",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            )
            if (!inSection) {
                IconActionButton(
                    icon = Icons.Outlined.FileUpload,
                    contentDescription = "Резервная копия",
                    onClick = onOpenExportBackup,
                    modifier = Modifier.size(48.dp),
                    iconSize = 24.dp,
                )
                IconActionButton(
                    icon = Icons.Outlined.Settings,
                    contentDescription = "Настройки",
                    onClick = onOpenSettings,
                    iconSize = 24.dp,
                )
            }
        }

        LazyColumn(
            state = if (inSection) sectionList else homeList,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = if (inSection) 4.dp else 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
        ) {
            if (!inSection) {
                items(LibrarySection.entries, key = { it.name }) { section ->
                    val count = when (section) {
                        LibrarySection.LIKED -> likedCount
                        LibrarySection.PLAYLISTS -> state.playlists.size
                        LibrarySection.DOWNLOADED -> state.downloads.size
                        LibrarySection.HISTORY -> history.size
                        LibrarySection.FOLLOWING -> following.size
                    }
                    LibraryRow(
                        title = section.displayTitle,
                        value = count.takeIf { it > 0 }?.toString(),
                        onClick = { onSelectSection(section) },
                    )
                }
                item(key = "lib_updates") {
                    LibraryRow(title = "Обновления", value = BuildConfig.VERSION_NAME, onClick = onCheckUpdates)
                }
                item(key = "lib_recents") {
                    Spacer(Modifier.height(20.dp))
                    SectionHeader(title = "Недавнее")
                    if (history.isEmpty()) {
                        Text(
                            text = "Здесь появятся треки, которые ты недавно слушал.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(history.take(6), key = { "recent_${it.id}" }) { track ->
                    TrackRow(
                        track = track,
                        isCurrentTrack = state.currentTrackId == track.id,
                        isPlaying = state.isPlaying && state.currentTrackId == track.id,
                        onClick = { onPlayTrack(track.id, history.map { it.id }) },
                        onToggleLike = { onToggleLike(track.id) },
                        onQueueNext = { onQueueNext(track.id) },
                    )
                }
                return@LazyColumn
            }

            when (state.librarySection) {
                LibrarySection.PLAYLISTS -> {
                    item(key = "lib_pl_hdr", contentType = "section_header") {
                        SectionHeader(
                            title = "Плейлисты и станции",
                            actionLabel = "+ Новый",
                            onActionClick = {
                                showCreatePlaylist = true
                            },
                        )
                    }
                    val error = state.playlistLibraryState.errorMessage
                    if (state.playlists.isEmpty() || error != null) {
                        item(key = "lib_pl_empty", contentType = "empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = when {
                                        error != null -> error
                                        state.playlistLibraryState == PlaylistLibraryState.LOADING -> "Загружаем плейлисты…"
                                        state.accountName == null -> "Плейлисты появятся после входа в аккаунт."
                                        else -> "У тебя пока нет плейлистов — создай первый кнопкой «+ Новый»."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center,
                                )
                                if (error != null) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    PrimaryButton(text = "Повторить", onClick = onRefresh)
                                } else if (state.accountName == null && state.playlistLibraryState == PlaylistLibraryState.READY) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    PrimaryButton(text = "Войти в SoundCloud", onClick = onLoginClick)
                                }
                            }
                        }
                    }
                    items(
                        items = state.playlists,
                        key = { "lib_pl_${it.id}" },
                        contentType = { "playlist_row" },
                    ) { playlist ->
                        PlaylistRow(
                            playlist = playlist,
                            onClick = { onOpenPlaylist(playlist.id) },
                            onPlayClick = { onPlayPlaylist(playlist.id) },
                        )
                    }
                }

                LibrarySection.FOLLOWING -> {
                    item(key = "lib_ar_hdr", contentType = "section_header") {
                        SectionHeader(title = "Твои подписки")
                    }
                    if (following.isEmpty()) {
                        item(key = "lib_ar_empty", contentType = "empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "Подпишись на артиста на его странице — он появится здесь.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    items(
                        items = following,
                        key = { "lib_ar_${it.id}" },
                        contentType = { "artist_row" },
                    ) { artist ->
                        ArtistRow(
                            artist = artist,
                            onClick = { onSelectArtist(artist.id) },
                        )
                    }
                    if (otherArtists.isNotEmpty()) {
                        item(key = "lib_discover") { SectionHeader(title = "Другие артисты") }
                        items(otherArtists, key = { "lib_ar_${it.id}" }) { artist ->
                            ArtistRow(artist = artist, onClick = { onSelectArtist(artist.id) })
                        }
                    }
                }

                LibrarySection.LIKED, LibrarySection.HISTORY, LibrarySection.DOWNLOADED -> {
                    if (state.librarySection == LibrarySection.DOWNLOADED && state.downloads.isNotEmpty()) {
                        item(key = "lib_export_dl", contentType = "action") {
                            SecondaryButton(
                                text = "Экспортировать в Music/SoundWave",
                                onClick = onExportDownloads,
                                icon = Icons.Outlined.FileUpload,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                    item(key = "lib_sort_row", contentType = "sort_bar") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatTrackCount(tracks.size),
                                style = TabularTelemetryStyle,
                                color = TextSecondary,
                            )
                            Box {
                                HeaderActionButton(
                                    label = state.librarySort.label,
                                    onClick = { sortMenuExpanded = true },
                                    icon = Icons.AutoMirrored.Rounded.Sort,
                                )
                                DropdownMenu(
                                    expanded = sortMenuExpanded,
                                    onDismissRequest = { sortMenuExpanded = false },
                                    containerColor = SurfaceElevated,
                                ) {
                                    LibrarySort.entries.forEach { sort ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = sort.label,
                                                    color = if (sort == state.librarySort) AccentOrange else TextPrimary,
                                                )
                                            },
                                            onClick = {
                                                onSelectSort(sort)
                                                sortMenuExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val likes = state.librarySection == LibrarySection.LIKED
                    if (likes && state.isLoadingLikes) {
                        item(key = "likes_progress") {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = AccentOrange)
                        }
                    } else if (likes && state.likesError != null) {
                        item(key = "likes_error") {
                            Column(
                                Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(state.likesError, color = TextSecondary, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(10.dp))
                                SecondaryButton(text = "Повторить", onClick = { onSelectSection(LibrarySection.LIKED) })
                            }
                        }
                    }
                    if (tracks.isEmpty() && !(likes && (state.isLoadingLikes || state.likesError != null))) {
                        item(key = "lib_tr_empty", contentType = "empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "В этом разделе пока пусто",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = when (state.librarySection) {
                                        LibrarySection.DOWNLOADED ->
                                            "Скачай трек в плеере, чтобы слушать его без интернета."
                                        LibrarySection.HISTORY ->
                                            "Здесь появятся треки, которые ты недавно слушал."
                                        else ->
                                            "Нажми на сердечко рядом с треком, чтобы добавить его сюда."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center,
                                )
                                if (state.librarySection == LibrarySection.LIKED && state.accountName == null) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    PrimaryButton(text = "Войти в SoundCloud", onClick = onLoginClick)
                                }
                            }
                        }
                    } else {
                        for (group in listOf(localLikes, remaining)) {
                            if (group.isEmpty()) continue
                            if (localLikes.isNotEmpty()) {
                                val local = group === localLikes
                                item(key = if (local) "local_likes" else "cloud_likes") {
                                    SectionHeader(title = if (local) "Только на устройстве" else "SoundCloud")
                                }
                            }
                            items(
                                items = group,
                                key = { "lib_tr_${it.id}" },
                                contentType = { "track_row" },
                            ) { track ->
                                TrackRow(
                                    track = track,
                                    isCurrentTrack = state.currentTrackId == track.id,
                                    isPlaying = state.isPlaying && state.currentTrackId == track.id,
                                    onClick = { onPlayTrack(track.id, trackIds) },
                                    onToggleLike = { onToggleLike(track.id) },
                                    onQueueNext = { onQueueNext(track.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylist) {
        CreatePlaylistDialog(onDismiss = { showCreatePlaylist = false }, onCreate = onCreatePlaylist)
    }
}

@Composable
private fun LibraryRow(title: String, value: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontSize = 16.sp,
            fontWeight = FontWeight.Normal,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(text = value, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = TextPrimary)
    }
}

private val LibrarySection.displayTitle: String
    get() = when (this) {
        LibrarySection.LIKED -> "Понравившиеся треки"
        LibrarySection.HISTORY -> "История прослушивания"
        else -> label
    }
