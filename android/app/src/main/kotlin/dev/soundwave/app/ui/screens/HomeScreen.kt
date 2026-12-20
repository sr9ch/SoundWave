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
import androidx.compose.runtime.saveable.rememberSaveable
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
) {
    val home = state.homeFeed
    val picks = remember(home.quickPickTrackIds, state.tracksById) {
        home.quickPickTrackIds.distinct().mapNotNull(state.tracksById::get)
    }
    val pickIds = remember(picks) { picks.map(Track::id) }
    val tracks = remember(home.trendingTrackIds, state.tracksById) {
        home.trendingTrackIds.distinct().mapNotNull(state.tracksById::get)
    }
    val genres = remember(tracks) {
        tracks.map { it.genre.trim() }.filter { it.isNotBlank() && it != "SoundCloud" }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }
    var selectedGenre by rememberSaveable { mutableStateOf<String?>(null) }
    val filter = selectedGenre?.takeIf { it in genres }
    val filtered = remember(tracks, filter) { tracks.filter { filter == null || it.genre.trim() == filter } }
    val ids = remember(filtered) { filtered.map(Track::id) }
    val day = LocalDate.now().toEpochDay()
    val mix = remember(picks, tracks, day) {
        (picks + tracks).map(Track::id).distinct().shuffled(Random(day)).take(20)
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
            if (mix.isEmpty() && home.stations.isEmpty()) {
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
            if (home.stations.isNotEmpty()) {
                item("stations") {
                    HomeTitle("Миксы и подборки")
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(home.stations, key = { it.id }) { p ->
                            Cover(p.artworkPalette, p.artworkUrl, p.title, p.subtitle) { onPlayPlaylist(p.id) }
                        }
                    }
                }
            }
            if (tracks.isNotEmpty()) {
                item("trending") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 17.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (genres.isEmpty()) "В тренде" else "В тренде по жанрам",
                            Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                        )
                        IconButton({ ids.firstOrNull()?.let { onPlayTrack(it, ids) } }) {
                            Icon(Icons.Rounded.PlayArrow, "Играть всё", Modifier.size(26.dp))
                        }
                    }
                    if (genres.isNotEmpty()) {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf<String?>(null) + genres) { genre ->
                                val selected = filter == genre
                                val tint = if (selected) AccentOrangeBright else TextSecondary
                                Box(
                                    Modifier.heightIn(min = 48.dp).selectable(selected) { selectedGenre = genre },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        genre?.uppercase() ?: "ВСЕ ЖАНРЫ",
                                        Modifier.border(1.dp, tint, CircleShape).padding(horizontal = 13.dp, vertical = 6.dp),
                                        color = tint, style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                items(filtered, key = { "trend-${it.id}" }, contentType = { "track" }) { track ->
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
            .clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Слушать микс дня", onClick = onPlay),
        contentAlignment = Alignment.CenterStart,
    ) {
        Image(
            painterResource(R.drawable.daily_mix), null, Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.53f), Color.Transparent))))
        Column(Modifier.padding(20.dp)) {
            Text("МИКС\nДНЯ", fontSize = 34.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp)
            Spacer(Modifier.height(12.dp))
            Icon(
                Icons.Rounded.PlayArrow, null,
                Modifier.size(34.dp).background(Color.White, CircleShape).padding(5.dp), tint = BgCanvas,
            )
        }
    }
}
