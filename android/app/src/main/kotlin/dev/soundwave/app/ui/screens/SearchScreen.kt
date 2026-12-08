package dev.soundwave.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.GenreTile
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.SearchTab
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.CardShape
import dev.soundwave.app.ui.components.FilterPill
import dev.soundwave.app.ui.components.IconActionButton
import dev.soundwave.app.ui.components.ScreenHeader
import dev.soundwave.app.ui.components.SectionHeader
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    state: SoundWaveUiState,
    contentPadding: PaddingValues,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onSelectSearchTab: (SearchTab) -> Unit,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenArtist: (String) -> Unit = {},
    onOpenPlaylist: (String) -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val results = remember(
        state.searchQuery,
        state.searchCompletedQuery,
        state.remoteSearchTrackIds,
        state.remoteSearchArtists,
        state.remoteSearchPlaylists,
        state.tracksById,
        state.artists,
        state.playlists,
    ) {
        state.searchResults
    }
    val resultTrackIds = remember(results.tracks) { results.tracks.map { it.id } }
    val hasQuery = state.searchQuery.isNotBlank()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .consumeWindowInsets(contentPadding)
            .imePadding(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
    ) {
        item(key = "search_header", contentType = "header") {
            Column {
                ScreenHeader(title = "Поиск")
                SearchInputBar(
                    query = state.searchQuery,
                    onQueryChange = onQueryChange,
                    onSubmit = {
                        onSubmitSearch(state.searchQuery)
                        keyboard?.hide()
                    },
                    onClear = { onQueryChange("") },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        if (!hasQuery) {
            if (state.recentSearches.isNotEmpty()) {
                item(key = "search_recents", contentType = "recents") {
                    SectionHeader(title = "Недавние запросы")
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.recentSearches.forEach { term ->
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(SurfaceElevated)
                                    .border(0.75.dp, BorderSubtle, CircleShape)
                                    .clickable { onSubmitSearch(term) }
                                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = term,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { onRemoveRecent(term) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Удалить $term",
                                        tint = TextMuted,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            item(key = "search_genres", contentType = "genres") {
                SectionHeader(title = "Жанры и настроение")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    state.genres.chunked(2).forEach { rowGenres ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rowGenres.forEach { genre ->
                                GenreCard(
                                    genre = genre,
                                    onClick = { onSubmitSearch(genre.query) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowGenres.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "search_tabs", contentType = "tabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchTab.entries.forEach { tab ->
                        FilterPill(
                            label = tab.label,
                            selected = state.searchTab == tab,
                            onClick = { onSelectSearchTab(tab) },
                        )
                    }
                }
            }

            val showTracks = state.searchTab == SearchTab.ALL || state.searchTab == SearchTab.TRACKS
            val showArtists = state.searchTab == SearchTab.ALL || state.searchTab == SearchTab.ARTISTS
            val showPlaylists = state.searchTab == SearchTab.ALL || state.searchTab == SearchTab.PLAYLISTS

            val nothingFound = (!showTracks || results.tracks.isEmpty()) &&
                (!showArtists || results.artists.isEmpty()) &&
                (!showPlaylists || results.playlists.isEmpty())
            val completed = state.searchCompletedQuery == state.searchQuery.trim()

            if (state.isSearching && nothingFound) {
                item(key = "search_loading", contentType = "loading") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(
                            color = AccentOrange,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(34.dp),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Ищем «${state.searchQuery.trim()}»",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Треки, артисты и плейлисты SoundCloud",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                }
            } else if (state.searchError != null && nothingFound) {
                item(key = "search_error", contentType = "error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Поиск не удался",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = state.searchError.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        FilterPill(
                            label = "Повторить",
                            selected = true,
                            onClick = { onSubmitSearch(state.searchQuery) },
                        )
                    }
                }
            } else if (nothingFound && completed) {
                item(key = "search_empty", contentType = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Ничего не найдено по «${state.searchQuery.trim()}»",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Попробуй название жанра (Techno, Phonk, Ambient) или имя артиста.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        FilterPill(
                            label = "Очистить поиск",
                            selected = true,
                            onClick = { onQueryChange("") },
                        )
                    }
                }
            } else if (nothingFound) {
                item(key = "search_hint", contentType = "hint") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Ищем по SoundCloud…",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Продолжай вводить запрос или нажми «Поиск» на клавиатуре.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                if (state.isSearching) {
                    item(key = "search_inline_spinner", contentType = "inline_spinner") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                color = AccentOrange,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Обновляем результаты из SoundCloud…",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                    }
                }
                if (showTracks && results.tracks.isNotEmpty()) {
                    item(key = "sr_tracks_hdr", contentType = "section_header") {
                        SectionHeader(title = "Треки (${results.tracks.size})")
                    }
                    items(
                        items = results.tracks,
                        key = { "sr_${it.id}" },
                        contentType = { "track_row" },
                    ) { track ->
                        TrackRow(
                            track = track,
                            isCurrentTrack = state.currentTrackId == track.id,
                            isPlaying = state.isPlaying && state.currentTrackId == track.id,
                            onClick = { onPlayTrack(track.id, resultTrackIds) },
                            onToggleLike = { onToggleLike(track.id) },
                            onQueueNext = { onQueueNext(track.id) },
                        )
                    }
                }

                if (showArtists && results.artists.isNotEmpty()) {
                    item(key = "sr_artists_hdr", contentType = "section_header") {
                        Spacer(modifier = Modifier.height(8.dp))
                        SectionHeader(title = "Артисты")
                    }
                    items(
                        items = results.artists,
                        key = { "ar_${it.id}" },
                        contentType = { "artist_row" },
                    ) { artist ->
                        ArtistRow(
                            artist = artist,
                            onClick = { onOpenArtist(artist.id) },
                        )
                    }
                }

                if (showPlaylists && results.playlists.isNotEmpty()) {
                    item(key = "sr_playlists_hdr", contentType = "section_header") {
                        Spacer(modifier = Modifier.height(8.dp))
                        SectionHeader(title = "Плейлисты")
                    }
                    items(
                        items = results.playlists,
                        key = { "pl_${it.id}" },
                        contentType = { "playlist_row" },
                    ) { playlist ->
                        PlaylistRow(
                            playlist = playlist,
                            onClick = { onOpenPlaylist(playlist.id) },
                            onPlayClick = { onPlayPlaylist(playlist.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchInputBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(CardShape)
            .background(SurfaceElevated)
            .border(0.75.dp, BorderSubtle, CardShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = TextSecondary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = "Треки, артисты, теги, жанры...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary),
                cursorBrush = SolidColor(AccentOrange),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            IconActionButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Очистить поиск",
                onClick = onClear,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun GenreCard(
    genre: GenreTile,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(78.dp)
            .clip(CardShape)
            .drawWithCache {
                val gradient = Brush.linearGradient(
                    colors = listOf(
                        genre.tint.copy(alpha = 0.24f),
                        SurfaceBase,
                    ),
                )
                onDrawBehind { drawRect(brush = gradient) }
            }
            .border(0.75.dp, genre.tint.copy(alpha = 0.28f), CardShape)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Column(modifier = Modifier.align(Alignment.BottomStart)) {
            Text(
                text = genre.label,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = genre.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(8.dp)
                .clip(CircleShape)
                .background(genre.tint),
        )
    }
}

@Composable
fun ArtistRow(
    artist: ArtistSummary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            name = artist.name,
            avatarUrl = artist.avatarUrl,
            accent = artist.accent,
            initialsCount = 2,
            textStyle = MaterialTheme.typography.titleMedium,
            modifier = Modifier.size(46.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (artist.isVerified) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = AccentOrange,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            val sub = if (artist.followersLabel.isNotBlank()) {
                "${artist.handle} · ${artist.followersLabel}"
            } else {
                artist.handle
            }
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun PlaylistRow(
    playlist: Playlist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkTile(
            palette = playlist.artworkPalette,
            artworkUrl = playlist.artworkUrl,
            modifier = Modifier.size(54.dp),
            cornerRadius = 8.dp,
            monogramSizeSp = 14f,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val countText = if (playlist.trackIds.isNotEmpty()) {
                formatTrackCount(playlist.trackIds.size)
            } else {
                playlist.subtitle
            }
            Text(
                text = "${playlist.curator} · $countText",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(SurfaceElevated)
                .clickable(onClick = onPlayClick ?: onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = if (onPlayClick != null) "Играть ${playlist.title}" else "Открыть плейлист",
                tint = AccentOrange,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
