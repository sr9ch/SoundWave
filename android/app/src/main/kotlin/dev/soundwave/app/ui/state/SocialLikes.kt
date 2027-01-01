package dev.soundwave.app.ui.state

import dev.soundwave.app.data.ProfileLikes
import dev.soundwave.app.data.SocialLikesCache
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.SocialCursor
import dev.soundwave.app.domain.SocialPage
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only the followings list or a confirmed follow sets isFollowing, not catalog membership. */
internal fun SoundWaveUiState.followedUsers(): Sequence<ArtistSummary> {
    val owner = accountId?.toLongOrNull()?.takeIf { it > 0 } ?: return emptySequence()
    return artists.asSequence().filter { artist ->
        val id = artist.id.toLongOrNull()
        artist.isFollowing && id != null && id > 0 && id != owner && artist.name.isNotBlank()
    }
}

internal fun ArtistSummary.asLiker(): LikedByUser {
    val avatar = avatarUrl?.trim()?.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            (it.host == "sndcdn.com" || it.host.endsWith(".sndcdn.com"))
    }
    return LikedByUser(id, name.trim(), avatar?.toString())
}

private const val FRESH_MS = 30 * 60_000L
private const val PAGE_LIMIT = 50
private const val WORKERS = 2
internal const val SOCIAL_REQUEST_INTERVAL_MS = 150L
private val BACKOFF_MS = listOf(5_000L, 15_000L, 30_000L)

private typealias IndexBuilder = PersistentMap.Builder<String, List<LikedByUser>>

private fun IndexBuilder.addLiker(track: String, user: LikedByUser) {
    val users = get(track)
    if (users == null) put(track, listOf(user))
    else if (users.none { it.id == user.id }) put(track, (users + user).sortedBy { it.id })
}

private fun IndexBuilder.removeLiker(track: String, id: String) {
    val users = get(track) ?: return
    val rest = users.filterNot { it.id == id }
    if (rest.isEmpty()) remove(track) else put(track, rest)
}

/** One cursor per profile. Only successful pages advance the round or consume the page budget. */
private class ProfileScan(val id: String, private val old: ProfileLikes?, start: SocialCursor? = null) {
    private val known = old?.trackIds.orEmpty()
    private var resumed = start != null
    private var fresh = if (resumed) known.toPersistentSet() else persistentSetOf<String>()
    private val visited = mutableSetOf<SocialCursor?>()
    private var headTime = old?.syncedAtMs ?: -1L
    var cursor = start
        private set
    var round = if (resumed) 1 else 0
        private set
    var running = false
    val hasMore get() = cursor != null && visited.size < PAGE_LIMIT

    fun accept(page: SocialPage, now: Long): ProfileLikes {
        if (cursor == null) headTime = now
        visited.add(cursor)
        round++
        fresh = fresh.addAll(page.ids)
        var next = page.next
        // The last item can overlap even when the first few likes are new. Never apply this
        // shortcut to the saved tail itself: it has to run to the actual end of the history.
        val last = page.ids.lastOrNull()
        if (!resumed && !page.invalidContinuation && next != null && last != null && last in known) {
            if (old?.headComplete == true) {
                fresh = fresh.addAll(known.dropWhile { it != last })
                next = null
            } else if (old?.resume != null) {
                fresh = fresh.addAll(known)
                next = old.resume
                resumed = true
            }
        }
        val complete = !page.invalidContinuation && next == null
        cursor = next?.takeUnless { page.invalidContinuation || it in visited }
        // Until the refreshed head catches up, keep old evidence without mixing it into fresh.
        val ids = if (complete || resumed) fresh else fresh.addAll(known)
        return ProfileLikes(ids, complete, headTime, cursor)
    }
}

/** Main-confined, scoped to one login. Only the current roster can supply names and avatars. */
internal class SocialLikesSession(
    parent: CoroutineScope,
    private val repository: CatalogRepository,
    private val io: CoroutineDispatcher,
    private val state: MutableStateFlow<SoundWaveUiState>,
    private val isCurrent: () -> Boolean,
    private val warn: (String) -> Unit = { android.util.Log.w("SoundWave", it) },
    private val cache: SocialLikesCache? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val requestIntervalMs: Long = SOCIAL_REQUEST_INTERVAL_MS,
) {
    private val owner = requireNotNull(state.value.accountId)
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val disk = Mutex()
    private var cooldown: Job? = null
    private var cooldownUntil = 0L
    private var consecutive429 = 0
    private var inFlight = 0
    private var loadingCache = false
    private var restored = false
    private var forcePending = false
    private var syncPending = false
    private val profiles = mutableMapOf<String, ProfileLikes>()
    private var users = emptyMap<String, LikedByUser>()
    private val pending = linkedMapOf<String, ProfileScan>()
    private var feedLikes = emptyList<Pair<String, String>>()
    private val menus = mutableMapOf<String, MenuLookup>()
    // Structural sharing keeps publication proportional to a page, not the entire history.
    private var index = persistentHashMapOf<String, List<LikedByUser>>()

    private class MenuLookup {
        val visited = mutableSetOf<SocialCursor?>()
        var cursor: SocialCursor? = null
        var loading = false
        var failed = false
        val matches = linkedSetOf<String>()
    }

    fun close() = scope.cancel()

    fun refresh(force: Boolean = false, sync: Boolean = true) {
        if (!isCurrent()) return
        forcePending = forcePending || force
        syncPending = syncPending || sync
        if (loadingCache) return
        val roster = state.value.followedUsers().associate { it.id to it.asLiker() }
        if (!restored && cache != null && roster.isNotEmpty()) {
            restore(cache, roster)
            return
        }
        // Reconcile just the changed profiles. Do not copy or rescan every track on the main
        // thread when a refresh arrives during a long scan or a single artist is unfollowed.
        val builder = index.builder()
        for ((id, previous) in users) {
            val current = roster[id]
            if (previous == current) continue
            for (track in profiles[id]?.trackIds.orEmpty()) {
                builder.removeLiker(track, id)
                if (current != null) builder.addLiker(track, current)
            }
            for ((track, menu) in menus) {
                if (id in menu.matches) builder.removeLiker(track, id)
                if (current == null) menu.matches.remove(id)
            }
        }
        users = roster
        profiles.keys.retainAll(users.keys)
        pending.keys.retainAll(users.keys)
        for ((track, id) in feedLikes) {
            if (track !in profiles[id]?.trackIds.orEmpty()) {
                builder.removeLiker(track, id)
            }
        }
        feedLikes = state.value.feedItems.mapNotNull { item -> item.likerId?.let { item.trackId to it } }
        publishExtras(builder)
        schedule()
    }

    private fun restore(store: SocialLikesCache, roster: Map<String, LikedByUser>) {
        loadingCache = true
        scope.launch {
            val snapshot = read("cache") {
                val entries = mutableMapOf<String, ProfileLikes>()
                val builder = persistentHashMapOf<String, List<LikedByUser>>().builder()
                for ((id, user) in roster) {
                    currentCoroutineContext().ensureActive()
                    val likes = try {
                        store.read(owner, id)
                    } catch (_: java.io.IOException) {
                        warn("social cache read failed")
                        null
                    } ?: continue
                    entries[id] = likes
                    likes.trackIds.forEach { builder.addLiker(it, user) }
                }
                entries to builder.build()
            }.getOrNull()
            if (!isCurrent()) return@launch
            restored = true
            loadingCache = false
            if (snapshot != null) {
                profiles.putAll(snapshot.first)
                index = snapshot.second
                users = roster
            }
            // Re-check the current roster, including edits made during the disk read.
            refresh(sync = false)
        }
    }

    private fun publishExtras(builder: IndexBuilder) {
        for ((track, id) in feedLikes) users[id]?.let { builder.addLiker(track, it) }
        for ((track, menu) in menus) menu.matches.forEach { users[it]?.let { user -> builder.addLiker(track, user) } }
        index = builder.build()
        state.update { it.copy(likedByTrack = index) }
    }

    private fun schedule() {
        resolveMenuLiker()
        if (!syncPending) return
        syncPending = false
        val force = forcePending
        forcePending = false
        if (cache != null) {
            val following = state.value.followedUsers().toList()
            scope.launch { disk.withLock { read("cache") { cache.retain(owner, following) } } }
        }
        val active = state.value.feedItems.asSequence().flatMap {
            sequenceOf(it.likerId, it.reposterId, it.track?.artistId).filterNotNull()
        }
        val uncached = users.keys.asSequence().filterNot(profiles::containsKey)
        val time = now()
        for (id in active + uncached + users.keys) {
            if (id !in users || id in pending) continue
            val old = profiles[id]
            val recent = !force && old != null && old.syncedAtMs >= 0 && time - old.syncedAtMs in 0 until FRESH_MS
            if (recent && old.headComplete) continue
            pending[id] = ProfileScan(id, old, if (recent) old.resume else null)
        }
        dispatch(newWave = true)
    }

    /** Select work only when a slot actually opens, so a newly opened menu always gets first pick. */
    private fun dispatch(newWave: Boolean = false) {
        // After a sustained block, only a new sync or explicit menu request can restart the queue.
        if (newWave && consecutive429 > BACKOFF_MS.size) consecutive429 = 0
        while (scope.isActive && isCurrent() && inFlight < WORKERS &&
            cooldown == null && consecutive429 <= BACKOFF_MS.size) {
            val request = nextRequest() ?: return
            inFlight++
            if (requestIntervalMs > 0) pause(requestIntervalMs)
            scope.launch {
                try {
                    request()
                } finally {
                    inFlight--
                    dispatch()
                }
            }
        }
    }

    private fun nextRequest(): (suspend () -> Unit)? {
        val track = state.value.trackInfoId
        val menu = menus[track]
        if (track != null && menu != null && !menu.loading && !menu.failed && users.isNotEmpty() &&
            menu.visited.size < 5 && menu.cursor !in menu.visited && state.value.likedBy(track).size < 3) {
            menu.loading = true
            return {
                try {
                    fetchPage("likers", { repository.getTrackLikers(track.toLong(), menu.cursor) }) { page ->
                        if (page == null) menu.failed = true else publishMenu(track, menu, page)
                    }
                } finally {
                    menu.loading = false
                }
            }
        }
        // Include in-flight reads in the barrier: not even a fast worker can start page two
        // before every head (including retries) has finished. Resumed tails start in round one.
        val round = pending.values.minOfOrNull { it.round } ?: return null
        val scan = pending.values.firstOrNull { it.round == round && !it.running } ?: return null
        scan.running = true
        return {
            try {
                fetchPage("track_likes", { repository.getTrackLikes(scan.id.toLong(), scan.cursor) }) { page ->
                    if (pending[scan.id] !== scan) return@fetchPage // Unfollowed during the read.
                    if (page != null) checkpoint(scan, page)
                    if (page == null || !scan.hasMore) pending.remove(scan.id, scan)
                }
            } finally {
                scan.running = false
            }
        }
    }

    private suspend fun checkpoint(scan: ProfileScan, page: SocialPage) {
        val id = scan.id
        val user = users[id] ?: return
        val result = scan.accept(page, now())
        val previous = profiles.put(id, result)
        val builder = index.builder()
        page.ids.forEach { builder.addLiker(it, user) }
        if (result.headComplete && previous != null) {
            // A complete refresh can remove likes too. Keep independent feed/menu evidence.
            previous.trackIds.forEach { if (it !in result.trackIds) builder.removeLiker(it, id) }
            publishExtras(builder)
        } else {
            index = builder.build()
            state.update { it.copy(likedByTrack = index) }
        }
        if (cache != null) disk.withLock {
            if (isCurrent() && pending[id] === scan) read("cache") { cache.write(owner, id, result) }
        }
    }

    fun resolveMenuLiker() {
        val id = state.value.trackInfoId ?: return
        if (id.toLongOrNull()?.takeIf { it > 0 } == null) return
        if (!isCurrent() || loadingCache || users.isEmpty() || state.value.accountName == null ||
            state.value.likedBy(id).size >= 3) return
        menus.getOrPut(id) { MenuLookup() }.failed = false
        dispatch(newWave = true)
    }

    private fun publishMenu(id: String, menu: MenuLookup, page: SocialPage) {
        // Finish only the current page on dismissal; reopening resumes at its next cursor.
        menu.visited.add(menu.cursor)
        menu.cursor = page.next
        val builder = index.builder()
        for (match in page.ids) {
            val user = users[match] ?: continue
            menu.matches.add(match)
            builder.addLiker(id, user)
            if (builder.getValue(id).size >= 3) break
        }
        index = builder.build()
        state.update { it.copy(likedByTrack = index) }
    }

    private fun pause(ms: Long) {
        // A second in-flight 429 must not shorten a longer Retry-After from the first one.
        val until = now() + ms
        if (cooldown != null && until <= cooldownUntil) return
        cooldownUntil = until
        cooldown?.cancel()
        cooldown = scope.launch {
            delay(ms)
            cooldown = null
            dispatch()
        }
    }

    private suspend fun fetchPage(
        source: String,
        request: suspend () -> SocialPage,
        consume: suspend (SocialPage?) -> Unit,
    ) {
        val result = read(source, request)
        if (!isCurrent()) return
        val error = result.exceptionOrNull() as? SoundCloudStatusException
        if (error?.status == 429) {
            // Do not consume the task: the same cursor becomes eligible after the shared pause.
            val backoff = BACKOFF_MS.getOrNull(consecutive429++) ?: return
            pause(maxOf(backoff, error.retryAfterMs ?: 0L))
            return
        }
        if (result.isSuccess) consecutive429 = 0
        consume(result.getOrNull())
    }

    private suspend fun <T> read(source: String, request: suspend () -> T): Result<T> {
        val result = try {
            Result.success(withContext(io) { request() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val reason = if (e is SoundCloudStatusException) "HTTP ${e.status}" else e.javaClass.simpleName
            warn("social $source failed: $reason")
            Result.failure(e)
        }
        currentCoroutineContext().ensureActive()
        return result
    }
}
