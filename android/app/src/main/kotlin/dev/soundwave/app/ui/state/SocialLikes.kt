package dev.soundwave.app.ui.state

import dev.soundwave.app.data.ProfileLikes
import dev.soundwave.app.data.SocialLikesCache
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.SocialCursor
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentHashMapOf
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
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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
private const val PAGE_LIMIT = 25
private const val WORKERS = 4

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
) {
    private val owner = requireNotNull(state.value.accountId)
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val slots = Semaphore(WORKERS)
    private val disk = Mutex()
    private var cooldown: Job? = null
    private var blockedUntil = 0L
    private var loadingCache = false
    private var restored = false
    private var forcePending = false
    private var syncPending = false
    private val profiles = mutableMapOf<String, ProfileLikes>()
    private var users = emptyMap<String, LikedByUser>()
    private val pending = linkedSetOf<String>()
    private val running = mutableMapOf<String, Set<String>>()
    private var feedLikes = emptyList<Pair<String, String>>()
    private val menus = mutableMapOf<String, MenuLookup>()
    // Structural sharing keeps publication proportional to a page, not the entire history.
    private var index = persistentHashMapOf<String, List<LikedByUser>>()

    private class MenuLookup {
        val visited = mutableSetOf<SocialCursor?>()
        var cursor: SocialCursor? = null
        var loading = false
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
            for (track in profiles[id]?.trackIds.orEmpty().asSequence() + running[id].orEmpty()) {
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
        pending.retainAll(users.keys)
        for ((track, id) in feedLikes) {
            if (track !in profiles[id]?.trackIds.orEmpty() && track !in running[id].orEmpty()) {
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
            }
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
        if (now() < blockedUntil) return
        val active = state.value.feedItems.asSequence().flatMap {
            sequenceOf(it.likerId, it.reposterId, it.track?.artistId).filterNotNull()
        }
        for (id in active + users.keys) {
            if (id !in users || id in running) continue
            val cached = profiles[id]
            if (!force && cached != null && cached.syncedAtMs >= 0 && now() - cached.syncedAtMs in 0 until FRESH_MS) continue
            pending.add(id)
        }
        repeat(minOf(WORKERS - running.size, pending.size)) {
            scope.launch {
                while (pending.isNotEmpty() && isCurrent()) {
                    val id = pending.first()
                    pending.remove(id)
                    try {
                        syncProfile(id)
                    } finally {
                        running.remove(id)
                    }
                }
            }
        }
    }

    private suspend fun syncProfile(id: String) {
        val old = profiles[id]
        val known = old?.trackIds.orEmpty()
        val fresh = linkedSetOf<String>()
        running[id] = fresh
        val visited = mutableSetOf<SocialCursor?>()
        var cursor: SocialCursor? = null
        var resumed = false
        var complete = false
        while (visited.size < PAGE_LIMIT && cursor !in visited) {
            val page = slots.withPermit {
                cooldown?.join()
                if (!isCurrent() || id !in users) return
                if (now() < blockedUntil) return@withPermit null
                read("track_likes") { repository.getTrackLikes(id.toLong(), cursor) }
            } ?: break
            if (!isCurrent()) return
            val user = users[id] ?: return
            visited.add(cursor)
            fresh.addAll(page.ids)
            val builder = index.builder()
            page.ids.forEach { builder.addLiker(it, user) }
            index = builder.build()
            state.update { it.copy(likedByTrack = index) }
            cursor = page.next
            if (page.invalidContinuation) break
            if (cursor == null) {
                complete = true
                break
            }
            // Refresh the head even for interrupted scans. Once caught up, jump to the saved tail.
            if (!resumed && page.ids.isNotEmpty() && known.containsAll(page.ids)) {
                if (old?.headComplete == true) {
                    complete = true
                    fresh.addAll(known.dropWhile { it != page.ids.last() })
                    break
                }
                if (old?.resume != null) {
                    cursor = old.resume
                    resumed = true
                    fresh.addAll(known)
                }
            }
        }
        if (fresh.isEmpty() && !complete) return
        if (!complete) fresh.addAll(known)
        val resume = cursor?.takeUnless { complete || it in visited }
        // An interrupted page is a checkpoint, not a successful sync for the freshness window.
        val syncedAt = if (complete || visited.size == PAGE_LIMIT) now() else -1L
        val result = ProfileLikes(fresh, complete, syncedAt, resume)
        profiles[id] = result
        // A complete refresh can remove likes too. Keep independent feed/menu evidence.
        val removed = known - fresh
        if (removed.isNotEmpty()) {
            val builder = index.builder()
            removed.forEach { builder.removeLiker(it, id) }
            publishExtras(builder)
        }
        if (cache != null) disk.withLock {
            if (isCurrent() && id in users) read("cache") { cache.write(owner, id, result) }
        }
    }

    fun resolveMenuLiker() {
        val id = state.value.trackInfoId ?: return
        val track = id.toLongOrNull()?.takeIf { it > 0 } ?: return
        if (!isCurrent() || loadingCache || users.isEmpty() || state.value.accountName == null ||
            state.value.likedBy(id).size >= 3) return
        val menu = menus.getOrPut(id) { MenuLookup() }
        if (menu.loading) return
        menu.loading = true
        scope.launch {
            try {
                while (menu.visited.size < 5 && menu.cursor !in menu.visited) {
                    val page = slots.withPermit {
                        cooldown?.join()
                        val current = state.value
                        if (!isCurrent() || now() < blockedUntil || current.trackInfoId != id || current.likedBy(id).size >= 3 ||
                            users.isEmpty()) return@launch
                        // Finish only the current page on dismissal; reopening resumes at its next cursor.
                        read("likers") { repository.getTrackLikers(track, menu.cursor) }
                    } ?: return@launch
                    if (!isCurrent()) return@launch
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
            } finally {
                menu.loading = false
            }
        }
    }

    private suspend fun <T> read(source: String, request: suspend () -> T): T? {
        val result = try {
            withContext(io) { request() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is SoundCloudStatusException && e.status == 429 && now() >= blockedUntil && cooldown?.isActive != true) {
                // Share one pause across workers. A second burst ends this batch, not a retry loop.
                if (cooldown == null) {
                    cooldown = scope.launch { delay(2_000) }
                } else {
                    pending.clear()
                    blockedUntil = now() + 30_000
                    cooldown = null
                }
            }
            val reason = if (e is SoundCloudStatusException) "HTTP ${e.status}" else e.javaClass.simpleName
            warn("social $source failed: $reason")
            null
        }
        currentCoroutineContext().ensureActive()
        return result
    }
}
