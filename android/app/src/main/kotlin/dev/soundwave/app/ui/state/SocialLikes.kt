package dev.soundwave.app.ui.state

import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.LikedByUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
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

/** Main-confined, scoped to one login. Only ID sets survive a refresh, never stale follow flags. */
internal class SocialLikesSession(
    parent: CoroutineScope,
    private val repository: CatalogRepository,
    private val io: CoroutineDispatcher,
    private val state: MutableStateFlow<SoundWaveUiState>,
    private val isCurrent: () -> Boolean,
    private val warn: (String) -> Unit = { android.util.Log.w("SoundWave", it) },
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val slots = Semaphore(4)
    private val recent = linkedMapOf<String, Set<String>>()
    private val menus = mutableMapOf<String, MenuLookup>()

    private class MenuLookup {
        val visited = mutableSetOf<String?>()
        var offset: String? = null
        var loading = false
        var matches = emptySet<String>()
    }

    fun close() = scope.cancel()

    fun refresh() {
        if (!isCurrent()) return
        val current = state.value
        val followed = current.followedUsers().associateBy { it.id }
        val index = buildMap {
            for (item in current.feedItems) {
                val actor = followed[item.likerId] ?: continue
                putIfAbsent(item.trackId, actor.asLiker())
            }
            for ((id, tracks) in recent) {
                val liker = followed[id]?.asLiker() ?: continue
                for (track in tracks) putIfAbsent(track, liker)
            }
            for ((track, menu) in menus) {
                val liker = menu.matches.firstNotNullOfOrNull(followed::get) ?: continue
                putIfAbsent(track, liker.asLiker())
            }
        }
        state.update { it.copy(likedByTrack = index) }
        resolveMenuLiker()

        // Reserve even in-flight and empty pages. A refresh or genre change must not resample.
        val active = current.feedItems.asSequence().mapNotNull { it.reposterId ?: it.track?.artistId }
        val pending = (active + followed.keys).distinct().filter { it in followed && it !in recent }
            .take(30 - recent.size).toList()
        pending.forEach { recent[it] = emptySet() }
        // Queue only four workers so an open menu needn't wait behind all 30 profiles.
        val users = pending.iterator()
        repeat(minOf(4, pending.size)) {
            scope.launch {
                for (id in users) {
                    if (!isCurrent()) return@launch
                    val ids = slots.withPermit {
                        read("track_likes") { repository.getRecentLikedTrackIds(id.toLong()) }
                    } ?: continue
                    if (!isCurrent()) return@launch
                    recent[id] = ids
                    if (ids.isEmpty()) continue
                    val liker = state.value.followedUsers().firstOrNull { it.id == id }?.asLiker() ?: continue
                    state.update { it.copy(likedByTrack = ids.associateWith { liker } + it.likedByTrack) }
                }
            }
        }
    }

    fun resolveMenuLiker() {
        val id = state.value.trackInfoId ?: return
        val track = id.toLongOrNull()?.takeIf { it > 0 } ?: return
        if (!isCurrent() || state.value.likedBy(id) != null || state.value.followedUsers().none()) return
        val menu = menus.getOrPut(id) { MenuLookup() }
        if (menu.loading) return
        menu.loading = true
        scope.launch {
            try {
                while (menu.visited.size < 5 && menu.offset !in menu.visited) {
                    val page = slots.withPermit {
                        val current = state.value
                        if (!isCurrent() || current.trackInfoId != id || current.likedBy(id) != null ||
                            current.followedUsers().none()) return@launch
                        // Finish only the current page on dismissal; reopening resumes at its next offset.
                        menu.visited.add(menu.offset)
                        read("likers") { repository.getTrackLikers(track, menu.offset) }
                    } ?: return@launch
                    if (!isCurrent()) return@launch
                    menu.offset = page.nextOffset
                    val matches = state.value.followedUsers().filter { it.id in page.ids }.toList()
                    if (matches.isEmpty()) continue
                    menu.matches = matches.mapTo(mutableSetOf()) { it.id }
                    val liker = matches.first().asLiker()
                    state.update { it.copy(likedByTrack = mapOf(id to liker) + it.likedByTrack) }
                    return@launch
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
            val reason = if (e is SoundCloudStatusException) "HTTP ${e.status}" else e.javaClass.simpleName
            warn("social $source failed: $reason")
            null
        }
        currentCoroutineContext().ensureActive()
        return result
    }
}
