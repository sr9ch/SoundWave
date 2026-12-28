package dev.soundwave.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.*
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displaySubtitle
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.*
import kotlin.random.Random

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: SoundWaveUiState,
    contentPadding: PaddingValues,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onQueueNext: (String) -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    onChartGenre: (ChartGenre?) -> Unit = {},
    onOpenPlaylist: (String) -> Unit = onPlayPlaylist,
    onOpenLikes: () -> Unit = {},
) {
    val home = state.homeFeed
    val signedIn = home.sections.isNotEmpty() || state.accountId != null || state.accountName != null
    val picks = remember(home.quickPickTrackIds, state.tracksById) {
        home.quickPickTrackIds.distinct().mapNotNull(state.tracksById::get).filter { it.isAvailable && !it.isPreview }
    }
    val pickIds = remember(picks) { picks.map(Track::id) }
    val chart = state.genreChart
    val chartFilters = remember(home.chartGenres, signedIn) {
        if (signedIn) home.chartGenres else listOf<ChartGenre?>(null) + home.chartGenres
    }
    // Don't show the all-music chart under a selected genre while its request is in flight.
    val chartIds = if (chart == null) home.trendingTrackIds else chart.trackIds.orEmpty()
    val tracks = remember(chartIds, state.tracksById) {
        chartIds.distinct().mapNotNull(state.tracksById::get)
    }
    val ids = remember(tracks) { tracks.filter { it.isAvailable && !it.isPreview }.map(Track::id) }
    val today = rememberHomeDate()
    val day = today.toEpochDay()
    val mix = remember(signedIn, pickIds, home.trendingTrackIds, state.tracksById, day) {
        if (signedIn) emptyList() else (pickIds + home.trendingTrackIds).distinct()
            .filter { id -> state.tracksById[id]?.let { it.isAvailable && !it.isPreview } == true }
            .shuffled(Random(day)).take(20)
    }
    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize().padding(contentPadding),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item("toolbar") {
                Row(
                    Modifier.fillMaxWidth().height(60.dp)
                        .toolbarSnow(today)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onOpenProfile) {
                        Icon(Icons.Rounded.Person, if (state.accountName == null) stringResource(R.string.sign_in) else stringResource(R.string.profile),
                            Modifier.size(32.dp), tint = TextSecondary)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onOpenAudioLab) {
                        Icon(Icons.Outlined.Tune, "Audio Lab",
                            tint = if (state.audioLab.hasActiveModifiers) Accent else TextSecondary)
                    }
                    IconButton(onOpenQueue) { Icon(Icons.AutoMirrored.Outlined.QueueMusic, stringResource(R.string.queue), tint = TextSecondary) }
                }
            }
            if (signedIn) {
                item("likes") { LikesShortcut(state, onOpenLikes, onPlayTrack) }
                if (home.sections.isEmpty()) {
                    val saved = state.playlists.filter { it.isPersonalized || it.isStation || it.id.startsWith("soundcloud:system-playlists:") }
                    if (saved.isNotEmpty()) item("saved") { PlaylistShelf(stringResource(R.string.saved_collections), saved, onOpenPlaylist) }
                }
            }
            if (home.sections.isEmpty() && (signedIn || (picks.isEmpty() && tracks.isEmpty() && home.stations.isEmpty() && chart == null))) {
                item("empty") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (state.isLoading || state.isRefreshing) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        } else {
                            Text(if (signedIn) stringResource(R.string.no_recommendations) else stringResource(R.string.no_music),
                                style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = onRefresh) { Text(stringResource(R.string.reload)) }
                        }
                    }
                }
            }
            if (!signedIn && picks.isNotEmpty()) {
                item("quick") {
                    HomeTitle(stringResource(R.string.quick_picks))
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(picks, key = { it.id }) { track ->
                            Cover(track.artworkPalette, track.artworkUrl, track.displayTitle(), track.displayArtist()) {
                                onPlayTrack(track.id, pickIds)
                            }
                        }
                    }
                }
            }
            if (mix.size > 1) item("mix") { DailyMix { onPlayTrack(mix.first(), mix) } }
            if (!signedIn && home.stations.isNotEmpty()) {
                item("stations") { PlaylistShelf(stringResource(R.string.mixes_stations), home.stations, onPlayPlaylist) }
            }
            val showGuestChart = !signedIn && (home.trendingTrackIds.isNotEmpty() || chart != null || home.chartGenres.isNotEmpty())
            val shelves = if (showGuestChart) listOf(HomeSection("guest", "", HomeLayout.TRENDING, emptyList())) else home.sections
            for (section in shelves) {
                item("section:${section.urn}") {
                    if (section.layout != HomeLayout.TRENDING) {
                        HomeShelf(section, state, onPlayTrack, onOpenPlaylist, onToggleLike, onQueueNext)
                        return@item
                    }
                    HomeTitle(if (home.chartGenres.isEmpty()) stringResource(R.string.trending) else stringResource(R.string.trending_by_genre))
                    if (home.chartGenres.isNotEmpty()) LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(chartFilters) { genre ->
                            val selected = (chart?.genre ?: home.selectedGenre) == genre
                            val tint = if (selected) AccentStrong else TextSecondary
                            Box(
                                Modifier.heightIn(min = 48.dp).selectable(selected) {
                                    if (!selected) onChartGenre(genre.takeUnless { it == home.selectedGenre })
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    genre?.label?.uppercase() ?: stringResource(R.string.all_genres),
                                    Modifier.border(1.dp, tint, CircleShape).padding(horizontal = 13.dp, vertical = 6.dp),
                                    color = tint, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (chart != null && chart.trackIds == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(160.dp))
                    } else if (tracks.isEmpty()) {
                        TextButton(onClick = { if (chart == null) onRefresh() else onChartGenre(chart.genre) }) {
                            Text(stringResource(R.string.chart_unavailable))
                        }
                    }
                    if (signedIn && tracks.isNotEmpty()) {
                        key(chart?.genre) {
                            TrackWall(tracks, state, onPlayTrack, onToggleLike, onQueueNext)
                        }
                    }
                }
            }
            if (showGuestChart) {
                items(tracks, key = { "trend-${it.id}" }, contentType = { "track" }) { track ->
                    TrackRow(
                        track = track,
                        isCurrentTrack = state.currentTrackId == track.id,
                        isPlaying = state.isPlaying && state.currentTrackId == track.id,
                        onClick = { onPlayTrack(track.id, ids) },
                        onToggleLike = { onToggleLike(track.id) },
                        onQueueNext = { onQueueNext(track.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LikesShortcut(state: SoundWaveUiState, open: () -> Unit, play: (String, List<String>?) -> Unit) {
    val likes = remember(state.tracksById) {
        state.tracksById.values.filter { it.isLiked && it.isAvailable && !it.isPreview }.map { it.id }
    }
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(Brush.horizontalGradient(listOf(AccentSoft, SurfaceElevated)))
            .clickable(onClick = open).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Favorite, null, Modifier.size(32.dp), tint = Accent)
        Text(stringResource(R.string.your_likes), Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = {
            val queue = likes.shuffled()
            queue.firstOrNull()?.let { play(it, queue) }
        }, enabled = likes.isNotEmpty()) {
            Icon(Icons.Rounded.Shuffle, stringResource(R.string.shuffle_likes))
        }
    }
}

@Composable
private fun TrackWall(
    tracks: List<Track>,
    state: SoundWaveUiState,
    play: (String, List<String>?) -> Unit,
    like: (String) -> Unit,
    queueNext: (String) -> Unit,
) {
    val queue = remember(tracks) { tracks.map { it.id } }
    LazyRow {
        items(tracks.chunked(3)) { column ->
            Column(Modifier.fillParentMaxWidth(if (tracks.size <= 3) 1f else .94f)) {
                for (track in column) TrackRow(
                    track = track,
                    isCurrentTrack = state.currentTrackId == track.id,
                    isPlaying = state.isPlaying && state.currentTrackId == track.id,
                    onClick = { play(track.id, queue) },
                    onToggleLike = { like(track.id) },
                    onQueueNext = { queueNext(track.id) },
                )
            }
        }
    }
}

@Composable
private fun HomeShelf(
    section: HomeSection,
    state: SoundWaveUiState,
    play: (String, List<String>?) -> Unit,
    openPlaylist: (String) -> Unit,
    like: (String) -> Unit,
    queueNext: (String) -> Unit,
) {
    val layout = section.layout
    if (layout != HomeLayout.SHORTCUTS && section.title.isNotBlank()) HomeTitle(localTitle(section.title))
    if (layout == HomeLayout.TRACKS && section.cards.all { it is HomeCard.Song }) {
        TrackWall(section.trackIds.mapNotNull(state.tracksById::get), state, play, like, queueNext)
        return
    }
    val playlists = state.homeFeed.recommendedPlaylists
    @Composable fun card(item: HomeCard, modifier: Modifier = Modifier) {
        when (item) {
            is HomeCard.Song -> state.tracksById[item.id]?.let { track ->
                HomeTile(layout, track.artworkPalette, track.artworkUrl, track.displayTitle(), track.displayArtist(), modifier) {
                    play(track.id, section.trackIds)
                }
            }
            is HomeCard.Collection -> playlists[item.id]?.let { playlist ->
                HomeTile(layout, playlist.artworkPalette, playlist.artworkUrl, playlist.displayTitle(),
                    item.caption ?: playlist.curator, modifier) { openPlaylist(item.id) }
            }
        }
    }
    if (layout == HomeLayout.SHORTCUTS || layout == HomeLayout.PAIR) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in section.cards.chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { card(it, Modifier.weight(1f)) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(section.cards) { card(it) }
        }
    }
}

@Composable
private fun HomeTile(
    layout: HomeLayout, palette: ArtworkPalette, url: String?, title: String, subtitle: String,
    modifier: Modifier, onClick: () -> Unit,
) {
    val tile = modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick)
    when (layout) {
        HomeLayout.SHORTCUTS -> Row(
            tile.background(SurfaceElevated).padding(5.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtworkTile(palette, Modifier.size(44.dp), artworkUrl = url, cornerRadius = 2.dp)
            Column(Modifier.padding(start = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HomeLayout.PAIR -> Column(
            tile.background(Brush.verticalGradient(listOf(palette.primary, SurfaceBase))).padding(14.dp),
        ) {
            ArtworkTile(palette, Modifier.fillMaxWidth().aspectRatio(1f), artworkUrl = url, highRes = true, cornerRadius = 2.dp)
            Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        else -> Cover(palette, url, title, subtitle, onClick = onClick)
    }
}

@Composable
private fun localTitle(title: String) = when (title.lowercase()) {
    "liked by people you follow" -> stringResource(R.string.liked_by_following)
    "more of what you like" -> stringResource(R.string.more_likes)
    "albums for you" -> stringResource(R.string.albums_for_you)
    "your favorites" -> stringResource(R.string.favorites)
    "liked by" -> stringResource(R.string.liked_by)
    "made for you" -> stringResource(R.string.made_for_you)
    "discover with stations" -> stringResource(R.string.discover_stations)
    "curated by soundcloud" -> stringResource(R.string.curated)
    "latest from artists you follow" -> stringResource(R.string.latest_following)
    "artists to watch out for" -> stringResource(R.string.artists_to_watch)
    else -> if (title.startsWith("Mixed for ")) stringResource(R.string.mixed_for, title.removePrefix("Mixed for ")) else title
}

@Composable
internal fun PlaylistShelf(title: String, playlists: List<Playlist>, onClick: (String) -> Unit, ownerName: String? = null) {
    HomeTitle(title)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(playlists, key = { it.id }) { p ->
            Cover(p.artworkPalette, p.artworkUrl, p.displayTitle(), ownerName ?: p.displaySubtitle(), profile = ownerName != null) { onClick(p.id) }
        }
    }
}

@Composable
private fun HomeTitle(title: String) {
    Text(
        title, Modifier.padding(start = 16.dp, top = 18.dp, bottom = 13.dp),
        style = MaterialTheme.typography.headlineMedium, color = TextPrimary,
    )
}

@Composable
private fun Cover(palette: ArtworkPalette, url: String?, title: String, subtitle: String, profile: Boolean = false, onClick: () -> Unit) {
    val size = if (profile) 128.dp else 132.dp
    Column(Modifier.width(size).clickable(onClick = onClick)) {
        ArtworkTile(palette, Modifier.size(size), artworkUrl = url, highRes = true, cornerRadius = if (profile) 0.dp else 2.dp)
        Spacer(Modifier.height(9.dp))
        Text(
            title, style = if (profile) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DailyMix(onPlay: () -> Unit) {
    Box(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 29.dp)
            .fillMaxWidth().heightIn(min = 148.dp)
            .clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = stringResource(R.string.play_daily_mix), onClick = onPlay),
        contentAlignment = Alignment.CenterStart,
    ) {
        Image(
            painterResource(R.drawable.daily_mix), null, Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.53f), Color.Transparent))))
        Column(Modifier.padding(20.dp)) {
            Text("SoundWave", style = MaterialTheme.typography.labelMedium, color = Color.White)
            Text(stringResource(R.string.daily_mix), color = Color.White, fontSize = 34.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(12.dp))
            Icon(
                Icons.Rounded.PlayArrow, null,
                Modifier.size(34.dp).background(Color.White, CircleShape).padding(5.dp), tint = Color.Black,
            )
        }
    }
}
