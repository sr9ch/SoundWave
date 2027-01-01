package dev.soundwave.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.GenreTile
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.SearchTab
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.FilterPill
import dev.soundwave.app.ui.components.IconActionButton
import dev.soundwave.app.ui.components.SectionHeader
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.displayCount
import dev.soundwave.app.ui.displaySubtitle
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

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
    onTrackInfo: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenArtist: (String) -> Unit = {},
    onOpenPlaylist: (String) -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    fun closeSearch() {
        focus.clearFocus()
        onQueryChange("")
    }
    // Closing the IME leaves the text field focused, even with an empty query.
    BackHandler(enabled = focused && state.activeTab == AppTab.SEARCH && !state.isNowPlayingOpen &&
        state.selectedArtist == null && state.selectedPlaylistId == null) {
        closeSearch()
    }
    fun submit(term: String) {
        focus.clearFocus()
        onSubmitSearch(term)
    }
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

    val listState = key(state.searchQuery, state.searchTab) { rememberLazyListState() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .consumeWindowInsets(contentPadding)
            .imePadding()
            .padding(top = contentPadding.calculateTopPadding()),
    ) {
        SearchInputBar(
            query = state.searchQuery,
            focused = focused,
            onFocusChange = { focused = it },
            onQueryChange = onQueryChange,
            onSubmit = { submit(state.searchQuery) },
            onBack = ::closeSearch,
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = if (hasQuery) 4.dp else 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
        ) {
            if (!hasQuery) {
                if (focused && state.recentSearches.isNotEmpty()) {
                    item(key = "search_recents") { SectionHeader(title = stringResource(R.string.recent_searches)) }
                    items(state.recentSearches, key = { "recent_$it" }) { term ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { submit(term) }
                                .heightIn(min = 48.dp)
                                .padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = term,
                                style = MaterialTheme.typography.bodyLarge,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconActionButton(
                                icon = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.remove_search, term),
                                onClick = { onRemoveRecent(term) },
                                modifier = Modifier.size(48.dp),
                                iconSize = 18.dp,
                            )
                        }
                    }
                }
                if (state.genres.isNotEmpty()) {
                    item(key = "search_genres", contentType = "genres") {
                        Text(
                            text = stringResource(R.string.search_genres),
                            style = MaterialTheme.typography.headlineMedium,
                            color = TextPrimary,
                            modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 14.dp),
                        )
                        GenreGrid(state.genres, onSearch = ::submit)
                    }
                } else if (state.isLoading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = TextPrimary)
                        }
                    }
                } else {
                    item {
                        Text(
                            text = stringResource(R.string.search_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
                return@LazyColumn
            }

            item(key = "search_tabs", contentType = "tabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchTab.entries.forEach { tab ->
                        FilterPill(
                            label = stringResource(tab.labelRes),
                            selected = state.searchTab == tab,
                            modifier = Modifier.semantics { selected = state.searchTab == tab },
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
                            color = Accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(34.dp),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.searching_for, state.searchQuery.trim()),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.search_content),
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
                            text = stringResource(R.string.search_failed),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = state.searchError.resolve(LocalResources.current),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        FilterPill(
                            label = stringResource(R.string.retry),
                            selected = true,
                            onClick = { submit(state.searchQuery) },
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
                            text = stringResource(R.string.nothing_found, state.searchQuery.trim()),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.search_genre_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        FilterPill(
                            label = stringResource(R.string.clear_search),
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
                            text = stringResource(R.string.searching),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.search_keyboard_hint),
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
                                color = Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.refresh_search),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                    }
                }
                if (showTracks && results.tracks.isNotEmpty()) {
                    item(key = "sr_tracks_hdr", contentType = "section_header") {
                        SectionHeader(title = stringResource(R.string.tracks_results, results.tracks.size))
                    }
                    items(
                        items = results.tracks,
                        key = { "sr_${it.id}" },
                        contentType = { "track_row" },
                    ) { track ->
                        TrackRow(
                            track = track,
                            likedBy = state.likedBy(track.id),
                            isCurrentTrack = state.currentTrackId == track.id,
                            isPlaying = state.isPlaying && state.currentTrackId == track.id,
                            onClick = {
                                focus.clearFocus()
                                onPlayTrack(track.id, resultTrackIds)
                            },
                            onToggleLike = { onToggleLike(track.id) },
                            onTrackInfo = { onTrackInfo(track.id) },
                        )
                    }
                }

                if (showArtists && results.artists.isNotEmpty()) {
                    item(key = "sr_artists_hdr", contentType = "section_header") {
                        Spacer(modifier = Modifier.height(8.dp))
                        SectionHeader(title = stringResource(R.string.artists))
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
                        SectionHeader(title = stringResource(R.string.playlists))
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
    focused: Boolean,
    onFocusChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val editing = focused || query.isNotEmpty()
        if (editing) {
            IconActionButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.close_search),
                onClick = onBack,
                modifier = Modifier.size(48.dp),
                iconSize = 24.dp,
                tint = TextPrimary,
            )
        }
        val searchDescription = stringResource(R.string.search_description)
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary, fontSize = 16.sp),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { onFocusChange(it.isFocused) }
                .semantics { contentDescription = searchDescription },
            decorationBox = { input ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!editing) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = TextPrimary,
                            modifier = Modifier.padding(start = 18.dp, end = 6.dp).size(24.dp),
                        )
                    }
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.search),
                                style = MaterialTheme.typography.bodyLarge,
                                fontSize = 16.sp,
                                color = TextSecondary,
                            )
                        }
                        input()
                    }
                }
            },
        )
        if (query.isNotEmpty()) {
            IconActionButton(
                icon = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.clear_search),
                onClick = { onQueryChange("") },
                modifier = Modifier.size(48.dp),
            )
        }
    }
}

@Composable
private fun GenreGrid(genres: List<GenreTile>, onSearch: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val columns = if (maxWidth >= 600.dp) 4 else 2
        val gap = 8.dp
        val columnWidth = (maxWidth - gap * (columns - 1)) / columns
        val unit = ((columnWidth - gap) * 0.43f).coerceIn(72.dp, 100.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            repeat(columns) { column ->
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (i in column until genres.size step columns) {
                        val genre = genres[i]
                        // Adjacent columns meet at the baseline after each set of three tiles.
                        val row = i / columns
                        val span = 1 + (row + 1 + column % 2) % 3
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = unit * span + gap * (span - 1))
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, genre.tint, RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button) { onSearch(genre.query) }
                        ) {
                            genreArt[genre.id]?.let { art ->
                                val compact = span == 1
                                Box(
                                    Modifier.matchParentSize().padding(
                                        start = if (compact) columnWidth * .58f else 0.dp,
                                        top = if (compact) 0.dp else 52.dp,
                                    ),
                                ) {
                                    Image(
                                        painterResource(art), null, Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                        alignment = Alignment.Center,
                                    )
                                    val fade = listOf(BgCanvas, Color.Transparent)
                                    val distance = with(LocalDensity.current) { 20.dp.toPx() }
                                    val edge = if (compact) Brush.horizontalGradient(fade, endX = distance)
                                        else Brush.verticalGradient(fade, endY = distance)
                                    Box(Modifier.matchParentSize().background(edge))
                                }
                            }
                            Text(
                                text = genre.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp).semantics {
                                    contentDescription = "${genre.label}, ${genre.subtitle}"
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val genreArt = mapOf(
    "g1" to R.drawable.genre_electronic,
    "g2" to R.drawable.genre_phonk,
    "g3" to R.drawable.genre_techno,
    "g4" to R.drawable.genre_hiphop,
    "g5" to R.drawable.genre_breakcore,
    "g6" to R.drawable.genre_ambient,
    "g7" to R.drawable.genre_drum_bass,
    "g8" to R.drawable.genre_lofi,
)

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
                        tint = Accent,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            val sub = if (artist.followersLabel.isNotBlank()) {
                "${artist.handle} · ${artist.followersLabel.displayCount()}"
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
                text = playlist.displayTitle(),
                style = MaterialTheme.typography.bodyLarge,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val countText = if (!playlist.isPartial && playlist.trackIds.isNotEmpty()) {
                pluralStringResource(R.plurals.tracks, playlist.trackIds.size, playlist.trackIds.size)
            } else {
                playlist.displaySubtitle()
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
                contentDescription = if (onPlayClick != null) stringResource(R.string.play_playlist, playlist.displayTitle()) else stringResource(R.string.open_playlist),
                tint = Accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
