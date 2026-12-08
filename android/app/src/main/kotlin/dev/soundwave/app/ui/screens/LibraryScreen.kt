package dev.soundwave.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.LibrarySection
import dev.soundwave.app.domain.LibrarySort
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.ui.components.FilterPill
import dev.soundwave.app.ui.components.HeaderActionButton
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.ScreenHeader
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.components.SectionHeader
import dev.soundwave.app.ui.components.TrackRow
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
    onSelectSection: (LibrarySection) -> Unit,
    onSelectSort: (LibrarySort) -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onSelectArtist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    onOpenExportBackup: () -> Unit,
    onExportDownloads: () -> Unit,
    onLoginClick: () -> Unit,
    onLogout: () -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatePlaylist: (String) -> Unit = {},
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var newPlaylistTitle by remember { mutableStateOf("") }

    val tracks = remember(
        state.librarySection,
        state.librarySort,
        state.tracksById,
        state.historyTrackIds,
        state.downloads,
    ) {
        state.libraryTracks
    }
    val trackIds = remember(tracks) { tracks.map { it.id } }
    val likedCount = remember(state.tracksById) { state.likedTrackCount }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
    ) {
        item(key = "lib_header", contentType = "header") {
            ScreenHeader(title = "Медиатека") {
                Box {
                    HeaderActionButton(
                        label = state.accountName?.let { "@$it" } ?: "Войти",
                        onClick = {
                            if (state.accountName == null) onLoginClick()
                            else accountMenuExpanded = true
                        },
                        active = state.accountName == null,
                        maxLabelWidth = 112.dp,
                    )
                    DropdownMenu(
                        expanded = accountMenuExpanded,
                        onDismissRequest = { accountMenuExpanded = false },
                        containerColor = SurfaceElevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Мой профиль", color = TextPrimary) },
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
                HeaderActionButton(
                    label = "Бэкап",
                    onClick = onOpenExportBackup,
                    icon = Icons.Outlined.FileUpload,
                )
            }
        }

        // Library section selector
        item(key = "lib_sections", contentType = "sections") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibrarySection.entries.forEach { section ->
                    val countSuffix = when (section) {
                        LibrarySection.LIKED -> " ($likedCount)"
                        LibrarySection.PLAYLISTS -> " (${state.playlists.size})"
                        LibrarySection.DOWNLOADED -> " (${state.downloads.size})"
                        LibrarySection.HISTORY -> ""
                        LibrarySection.FOLLOWING -> " (${state.artists.size})"
                    }
                    FilterPill(
                        label = section.label + countSuffix,
                        selected = state.librarySection == section,
                        onClick = { onSelectSection(section) },
                    )
                }
            }
        }

        when (state.librarySection) {
            LibrarySection.PLAYLISTS -> {
                item(key = "lib_pl_hdr", contentType = "section_header") {
                    SectionHeader(
                        title = "Плейлисты и станции",
                        actionLabel = "+ Новый",
                        onActionClick = {
                            newPlaylistTitle = ""
                            showCreatePlaylist = true
                        },
                    )
                }
                if (state.playlists.isEmpty()) {
                    item(key = "lib_pl_empty", contentType = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (state.accountName == null) {
                                    "Плейлисты появятся после входа в аккаунт."
                                } else {
                                    "У тебя пока нет плейлистов — создай первый кнопкой «+ Новый»."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                textAlign = TextAlign.Center,
                            )
                            if (state.accountName == null) {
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
                    SectionHeader(title = "Артисты")
                }
                if (state.artists.isEmpty()) {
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
                    items = state.artists,
                    key = { "lib_ar_${it.id}" },
                    contentType = { "artist_row" },
                ) { artist ->
                    ArtistRow(
                        artist = artist,
                        onClick = { onSelectArtist(artist.id) },
                    )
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

                if (tracks.isEmpty()) {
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
                                        "Скачай трек из меню Now Playing — он появится здесь и играет офлайн."
                                    LibrarySection.HISTORY ->
                                        "Здесь появятся треки, которые ты недавно слушал."
                                    else ->
                                        "Лайкни треки в трендах или войди в аккаунт SoundCloud."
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
                    items(
                        items = tracks,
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

    // Dialog lives outside LazyColumn so scrolling never disposes it.
    if (showCreatePlaylist) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylist = false },
            containerColor = SurfaceElevated,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Новый плейлист") },
            text = {
                OutlinedTextField(
                    value = newPlaylistTitle,
                    onValueChange = { newPlaylistTitle = it },
                    label = { Text("Название") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreatePlaylist(newPlaylistTitle)
                        showCreatePlaylist = false
                    },
                    enabled = newPlaylistTitle.isNotBlank(),
                ) { Text("Создать", color = AccentOrange) }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylist = false }) {
                    Text("Отмена", color = TextSecondary)
                }
            },
        )
    }
}
