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
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.*
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.*
import java.time.LocalDate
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
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    onChartGenre: (ChartGenre?) -> Unit = {},
) {
    val home = state.homeFeed
    val picks = remember(home.quickPickTrackIds, state.tracksById) {
        home.quickPickTrackIds.distinct().mapNotNull(state.tracksById::get).filter { it.isAvailable && !it.isPreview }
    }
    val pickIds = remember(picks) { picks.map(Track::id) }
    val personalized = remember(state.playlists) { state.playlists.filter { it.isPersonalized } }
    val stations = remember(home.stations, state.playlists) {
        (home.stations + state.playlists.filter { it.isStation }).distinctBy { it.id }
    }
    val chart = state.genreChart
    val chartFilters = remember(home.chartGenres) { listOf<ChartGenre?>(null) + home.chartGenres }
    // Don't show the all-music chart under a selected genre while its request is in flight.
    val chartIds = if (chart == null) home.trendingTrackIds else chart.trackIds.orEmpty()
    val tracks = remember(chartIds, state.tracksById) {
        chartIds.distinct().mapNotNull(state.tracksById::get)
    }
    val ids = remember(tracks) { tracks.filter { it.isAvailable && !it.isPreview }.map(Track::id) }
    val day = LocalDate.now().toEpochDay()
    val mix = remember(personalized, pickIds, home.trendingTrackIds, state.tracksById, day) {
        if (personalized.isNotEmpty()) emptyList() else (pickIds + home.trendingTrackIds).distinct()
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
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(60.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onOpenProfile) {
                        Icon(Icons.Rounded.Person, if (state.accountName == null) "Войти" else "Мой профиль",
                            Modifier.size(32.dp), tint = TextSecondary)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onOpenAudioLab) {
                        Icon(Icons.Outlined.Tune, "Audio Lab",
                            tint = if (state.audioLab.hasActiveModifiers) AccentOrange else TextSecondary)
                    }
                    IconButton(onOpenHistory) { Icon(Icons.Outlined.History, "История", tint = TextSecondary) }
                    IconButton(onOpenQueue) { Icon(Icons.AutoMirrored.Outlined.QueueMusic, "Очередь", tint = TextSecondary) }
                }
            }
            if (mix.isEmpty() && personalized.isEmpty() && stations.isEmpty() && chart == null) {
                item("empty") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (state.isLoading || state.isRefreshing) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Не удалось загрузить музыку", style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = onRefresh) { Text("Загрузить ещё раз") }
                        }
                    }
                }
            }
            if (personalized.isNotEmpty()) {
                item("personalized") {
                    PlaylistRow("Для вас в SoundCloud", personalized, onPlayPlaylist)
                }
            }
            if (picks.isNotEmpty()) {
                item("quick") {
                    HomeTitle("Быстрый выбор")
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(picks, key = { it.id }) { track ->
                            Cover(track.artworkPalette, track.artworkUrl, track.title, track.artist) {
                                onPlayTrack(track.id, pickIds)
                            }
                        }
                    }
                }
            }
            if (mix.size > 1) {
                item("mix") {
                    DailyMix { onPlayTrack(mix.first(), mix) }
                }
            }
            if (stations.isNotEmpty()) {
                item("stations") { PlaylistRow("Миксы и станции", stations, onPlayPlaylist) }
            }
            if (home.trendingTrackIds.isNotEmpty() || chart != null || home.chartGenres.isNotEmpty()) {
                item("trending") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 17.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (home.chartGenres.isEmpty()) "В тренде" else "В тренде по жанрам",
                            Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                        )
                        IconButton({ ids.firstOrNull()?.let { onPlayTrack(it, ids) } }, enabled = ids.isNotEmpty()) {
                            Icon(Icons.Rounded.PlayArrow, "Играть всё", Modifier.size(26.dp))
                        }
                    }
                    if (home.chartGenres.isNotEmpty()) LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(chartFilters) { genre ->
                            val selected = chart?.genre?.slug == genre?.slug
                            val tint = if (selected) AccentOrangeBright else TextSecondary
                            Box(
                                Modifier.heightIn(min = 48.dp).selectable(selected) {
                                    if (!selected) onChartGenre(genre)
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    genre?.label?.uppercase() ?: "ВСЕ ЖАНРЫ",
                                    Modifier.border(1.dp, tint, CircleShape).padding(horizontal = 13.dp, vertical = 6.dp),
                                    color = tint, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (chart != null && chart.trackIds == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        // Keep the genre selector in place while replacing the previous list.
                        Spacer(Modifier.fillParentMaxHeight())
                    } else if (tracks.isEmpty()) {
                        TextButton(onClick = { if (chart == null) onRefresh() else onChartGenre(chart.genre) }) {
                            Text("Чарт недоступен. Повторить")
                        }
                    }
                }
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
private fun PlaylistRow(title: String, playlists: List<Playlist>, onPlay: (String) -> Unit) {
    HomeTitle(title)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(playlists, key = { it.id }) { p ->
            Cover(p.artworkPalette, p.artworkUrl, p.title, p.subtitle) { onPlay(p.id) }
        }
    }
}

@Composable
private fun HomeTitle(title: String) {
    Text(
        title, Modifier.padding(start = 16.dp, top = 18.dp, bottom = 13.dp),
        style = MaterialTheme.typography.headlineMedium,
    )
}

@Composable
private fun Cover(palette: ArtworkPalette, url: String?, title: String, subtitle: String, onClick: () -> Unit) {
    Column(Modifier.width(132.dp).clickable(onClick = onClick)) {
        ArtworkTile(palette, Modifier.size(132.dp), artworkUrl = url, highRes = true, cornerRadius = 2.dp)
        Spacer(Modifier.height(9.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DailyMix(onPlay: () -> Unit) {
    Box(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 29.dp)
            .fillMaxWidth().heightIn(min = 148.dp)
            .clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Слушать микс дня SoundWave", onClick = onPlay),
        contentAlignment = Alignment.CenterStart,
    ) {
        Image(
            painterResource(R.drawable.daily_mix), null, Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.53f), Color.Transparent))))
        Column(Modifier.padding(20.dp)) {
            Text("SoundWave", style = MaterialTheme.typography.labelMedium, color = Color.White)
            Text("МИКС\nДНЯ", fontSize = 34.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(12.dp))
            Icon(
                Icons.Rounded.PlayArrow, null,
                Modifier.size(34.dp).background(Color.White, CircleShape).padding(5.dp), tint = BgCanvas,
            )
        }
    }
}
