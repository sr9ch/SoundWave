package dev.soundwave.app.ui.screens

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.soundwave.app.R
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.AvatarImage
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.sheets.PlayerSheet
import dev.soundwave.app.ui.state.PlaylistLibraryState
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.*
import dev.soundwave.app.ui.timeAgo
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

internal class FeedActions(
    val selectFilter: (FeedFilter) -> Unit,
    val refresh: () -> Unit,
    val login: () -> Unit,
    val play: (String, List<String>?) -> Unit,
    val togglePlay: () -> Unit,
    val preview: (String?) -> Unit,
    val like: (String) -> Unit,
    val repost: (String) -> Unit,
    val queue: (String) -> Unit,
    val comments: (String) -> Unit,
    val add: (String, String) -> Unit,
    val openArtist: (String, String?, String?) -> Unit,
    val follow: (String) -> Unit,
) {
    fun artist(track: Track) {
        val id = track.artistId?.removePrefix("soundcloud:users:") ?: return
        preview(null)
        openArtist(id, track.artist.ifBlank { null }, track.artistHandle)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedScreen(
    state: SoundWaveUiState, contentPadding: PaddingValues, actions: FeedActions, modifier: Modifier = Modifier,
) {
    val guest = state.accountName == null
    var discover by rememberSaveable(guest) { mutableStateOf(guest) }
    val following = remember(state.feedItems, state.feedFilter, state.tracksById) { state.filteredFeedItems }
    val followingIds = remember(following) { following.map { it.trackId } }
    val picks = remember(state.homeFeed, state.discoverMix, state.tracksById) { state.discoverTrackIds }
    val list = key(state.feedFilter) { rememberLazyListState() }
    val pager = rememberPagerState { picks.size }
    val queue = if (discover) picks else followingIds
    var adding by remember(state.accountId, guest) { mutableStateOf<String?>(null) }
    val add: (String) -> Unit = { if (guest) actions.login() else adding = it }
    val select: (Boolean) -> Unit = {
        if (discover != it) actions.preview(null)
        discover = it
    }
    val preview = state.feedPreviewId
    LifecycleStartEffect(Unit) { onStopOrDispose { actions.preview(null) } }
    // A precomposed page is not necessarily visible. Don't play it off screen or auto-start its neighbour.
    LaunchedEffect(preview, queue, discover, list) {
        if (preview == null) return@LaunchedEffect
        snapshotFlow {
            if (discover) picks.getOrNull(pager.currentPage) != preview
            else list.layoutInfo.visibleItemsInfo.none { followingIds.getOrNull(it.index) == preview }
        }.first { it }
        actions.preview(null)
    }
    PullToRefreshBox(
        isRefreshing = state.isRefreshing, onRefresh = actions.refresh,
        modifier = modifier.fillMaxSize().padding(contentPadding).background(SurfaceBase)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(Modifier.widthIn(max = 590.dp).fillMaxSize()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val cardHeight = maxOf(maxWidth * 0.905f, 294.dp * scale)
            val card: @Composable (Int) -> Unit = { index ->
                val track = state.tracksById.getValue(queue[index])
                FeedCard(
                    track = track, discover = discover,
                    reason = when {
                        !discover -> null
                        track.id in state.homeFeed.trendingTrackIds -> stringResource(R.string.trending)
                        state.discoverMix?.let { track.id in it.trackIds && it.title.isNotBlank() } == true ->
                            stringResource(R.string.feed_from_mix, state.discoverMix.title)
                        else -> null
                    },
                    isPlaying = state.isPlaying && state.currentTrackId == track.id,
                    previewing = preview == track.id,
                    following = if (discover) state.followTarget(track)?.isFollowing else null,
                    onPlay = {
                        if (state.currentTrackId == track.id) actions.togglePlay()
                        else actions.play(track.id, queue.drop(index))
                    },
                    onFollow = { if (guest) actions.login() else actions.follow(track.id) },
                    onAdd = { add(track.id) }, actions = actions,
                    modifier = if (discover) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(cardHeight),
                )
            }
            if (discover && picks.isNotEmpty()) {
                VerticalPager(state = pager, key = { picks[it] }, pageSpacing = 8.dp,
                    modifier = Modifier.fillMaxSize().testTag("discover_pages")) { index -> card(index) }
                FeedTabs(discover, select, overlay = true)
                // The toolbar stays fixed as the pager settles; commands use the displayed track.
                val current = picks.getOrNull(pager.currentPage)?.let(state.tracksById::get)
                if (current != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp)) {
                    key(current.id) { FeedMenu(current, actions, { add(current.id) }) }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    FeedTabs(discover, select, overlay = false)
                    if (discover || following.isEmpty() || guest) {
                        EmptyFeed(state, actions, discover)
                    } else {
                        LazyColumn(
                            state = list, modifier = Modifier.fillMaxSize().testTag("following_list"),
                            verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 16.dp),
                        ) {
                            items(count = following.size, key = { following[it].id }) { index ->
                                val item = following[index]
                                val track = state.tracksById.getValue(item.trackId)
                                Column {
                                    FollowingHeader(item, track) {
                                        FeedMenu(track, actions, { add(track.id) }, state.feedFilter)
                                    }
                                    card(index)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    adding?.let { trackId ->
        PlayerSheet(stringResource(R.string.add_playlist), { adding = null }) {
            val editable = state.playlists.filter { it.canEdit && !it.isStation && !it.isPersonalized }
            if (editable.isEmpty()) {
                val message = when (state.playlistLibraryState) {
                    PlaylistLibraryState.LOADING -> R.string.loading_playlists
                    else -> state.playlistLibraryState.errorMessage ?: R.string.no_editable_playlists
                }
                Text(stringResource(message), Modifier.padding(vertical = 24.dp), color = TextSecondary)
            }
            LazyColumn(Modifier.fillMaxWidth().testTag("feed_playlists")) {
                items(editable, key = { it.id }) { playlist ->
                    Text(playlist.displayTitle(), Modifier.fillMaxWidth().clickable(role = Role.Button) {
                        adding = null
                        actions.add(playlist.id, trackId)
                    }.padding(vertical = 16.dp), color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun FeedTabs(discover: Boolean, select: (Boolean) -> Unit, overlay: Boolean) {
    val tint = if (overlay) Color.White else TextPrimary
    val pill = if (overlay) Color.Black.copy(alpha = 0.58f) else SurfaceHigh
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = if (overlay) 52.dp else 12.dp)
        .selectableGroup(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        @Composable fun Tab(isDiscover: Boolean, label: Int) {
            val active = isDiscover == discover
            Box(Modifier.weight(1f, fill = false).widthIn(max = 100.dp).heightIn(min = 48.dp)
                .testTag(if (isDiscover) "feed_discover" else "feed_following")
                .clip(CircleShape).selectable(active, role = Role.Tab) { select(isDiscover) },
                contentAlignment = Alignment.Center) {
                Text(stringResource(label), Modifier.fillMaxWidth().background(if (active) pill else Color.Transparent, CircleShape)
                    .padding(horizontal = 6.dp, vertical = 10.dp), style = MaterialTheme.typography.titleMedium,
                    color = tint, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Tab(true, R.string.feed_discover)
        Tab(false, R.string.following)
    }
}

private fun Resources.feedAge(created: Instant?): String? {
    if (created == null) return null
    val now = Instant.now()
    val age = Duration.between(created, now)
    if (age.toMinutes() < 1) return getString(R.string.age_now)
    val days = age.toDays().toInt()
    return if (days in 1..29) getQuantityString(R.plurals.feed_days, days, days)
    else getString(R.string.feed_ago, timeAgo(created, now))
}

@Composable
private fun FollowingHeader(item: FeedItem, track: Track, menu: @Composable () -> Unit) {
    val repost = item.repostedBy != null
    val actor = item.repostedBy ?: track.displayArtist()
    val age = LocalResources.current.feedAge(item.postedAt)
    val action = stringResource(when {
        !repost -> R.string.feed_posted
        actor.isEmpty() -> R.string.repost
        else -> R.string.feed_reposted
    })
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (actor.isNotEmpty()) {
            AvatarImage(actor, if (repost) item.reposterAvatarUrl else track.artistAvatarUrl,
                track.artworkPalette.secondary, Modifier.size(18.dp), textStyle = MaterialTheme.typography.labelSmall)
            Text(actor, Modifier.widthIn(max = 112.dp).padding(start = 8.dp, end = 4.dp),
                color = TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (repost) Icon(Icons.Rounded.Repeat, null, Modifier.padding(end = 4.dp).size(15.dp), tint = TextSecondary)
        Text(if (age == null) action else "$action · $age", Modifier.weight(1f), color = TextPrimary,
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        menu()
    }
}

@Composable
private fun FeedMenu(track: Track, actions: FeedActions, add: () -> Unit, filter: FeedFilter? = null) {
    var open by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { filters = false; open = true }, modifier = Modifier.testTag("feed_menu_${track.id}")) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.feed_options), tint = if (filter == null) Color.White else TextSecondary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = SurfaceElevated) {
            @Composable fun Option(label: Int, checked: Boolean = false, onClick: () -> Unit) {
                DropdownMenuItem(text = { Text(stringResource(label), color = TextPrimary) },
                    trailingIcon = if (checked) ({ Icon(Icons.Rounded.Check, null, tint = Accent) }) else null,
                    onClick = { open = false; onClick() })
            }
            if (filters) {
                FeedFilter.entries.forEach { choice ->
                    Option(choice.labelRes, choice == filter) { actions.selectFilter(choice) }
                }
            } else {
                Option(if (track.isReposted) R.string.undo_repost else R.string.repost_track) { actions.repost(track.id) }
                Option(R.string.up_next) { actions.queue(track.id) }
                Option(R.string.add_playlist, onClick = add)
                if (track.artistId != null) Option(R.string.open_artist) { actions.artist(track) }
                if (filter != null) {
                    HorizontalDivider(color = BorderSubtle)
                    DropdownMenuItem(text = { Text(stringResource(R.string.feed_filters), color = TextPrimary) },
                        onClick = { filters = true })
                }
            }
        }
    }
}

@Composable
private fun EmptyFeed(state: SoundWaveUiState, actions: FeedActions, discover: Boolean) {
    val login = !discover && state.accountName == null
    val filtered = !discover && !login && state.feedFilter != FeedFilter.ALL
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (state.isLoading || state.isRefreshing) {
            CircularProgressIndicator(color = TextPrimary)
            return@Column
        }
        val title = when {
            discover -> R.string.no_recommendations
            filtered -> R.string.empty_filter
            else -> R.string.following_feed
        }
        val hint = when {
            discover -> R.string.check_connection
            login -> R.string.feed_login_hint
            filtered -> R.string.filter_hint
            else -> R.string.feed_follow_hint
        }
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, color = TextPrimary, textAlign = TextAlign.Center)
        Text(stringResource(hint), Modifier.padding(top = 8.dp, bottom = 20.dp), style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary, textAlign = TextAlign.Center)
        when {
            login -> PrimaryButton(stringResource(R.string.sign_in_soundcloud), actions.login)
            filtered -> PrimaryButton(stringResource(R.string.reset_filter), { actions.selectFilter(FeedFilter.ALL) })
            else -> PrimaryButton(stringResource(R.string.retry), actions.refresh)
        }
    }
}
