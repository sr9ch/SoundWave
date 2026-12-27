package dev.soundwave.app.ui.state

import dev.soundwave.app.R
import dev.soundwave.app.data.CloudLikesCache
import dev.soundwave.app.data.CloudLikesSnapshot
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.DeviceFavorites
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.LibrarySection
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val saved = mutableMapOf<String, List<Track>>()
    private val store = object : DeviceFavorites {
        override suspend fun read(owner: String) = saved[owner].orEmpty()
        override suspend fun write(owner: String, tracks: List<Track>) {
            saved[owner] = tracks
        }
    }

    private class Catalog(
        override var accountId: String? = "41",
        private val demo: CatalogRepository = DemoCatalogRepository(),
    ) : CatalogRepository by demo {
        var offline = false
        var calls = 0
        var mutation: suspend (Boolean) -> Boolean = { it }
        var likes: suspend () -> List<Track>? = { null }
        override suspend fun getLikedTracks() = likes()
        override suspend fun restoreSession(): String? {
            if (offline) throw IOException()
            return accountId?.let { "Одинаковое имя" }
        }
        override suspend fun logout() { accountId = null }
        override suspend fun getAllTracks() = demo.getAllTracks().map {
            it.copy(isLiked = it.id == "t1" && accountId != null, permalinkUrl = "https://soundcloud.com/test/${it.id}")
        }
        override suspend fun getDownloads() = listOf(getAllTracks().first { it.id == "t3" }.copy(localPath = "disk"))
        override suspend fun setLiked(trackId: String, liked: Boolean): Boolean {
            calls++
            return mutation(liked)
        }
    }

    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun teardown() = Dispatchers.resetMain()

    private var now = 1_000_000L
    private val cache = object : CloudLikesCache {
        val data = mutableMapOf<String, CloudLikesSnapshot>()
        override suspend fun read(owner: String) = data[owner] ?: CloudLikesSnapshot()
        override suspend fun write(owner: String, snapshot: CloudLikesSnapshot) { data[owner] = snapshot }
    }

    private suspend fun open(repo: Catalog): SoundWaveViewModel {
        val vm = SoundWaveViewModel(
            repository = repo, favorites = store, ioDispatcher = dispatcher, cloudCache = cache, nowMs = { now },
        )
        withTimeout(5_000) {
            vm.uiState.first {
                it.genres.isNotEmpty() && it.downloads.isNotEmpty() &&
                    (repo.accountId == null || it.accountName != null) && !it.isRefreshing
            }
        }
        return vm
    }

    @Test
    fun deniedLikePersistsOnlyOnDeviceAndCanBeRemovedWithoutNetwork() = runBlocking {
        val repo = Catalog().apply { mutation = { throw SoundCloudStatusException(403, captcha = true) } }
        val vm = open(repo)
        val count = vm.uiState.value.tracksById.getValue("t3").likesCount
        vm.toggleLike("t3")
        val failed = vm.uiState.value
        assertEquals(UiMessage(R.string.notice_local_only, UiMessage(R.string.notice_captcha)), failed.snackbarMessage)
        assertEquals("https://soundcloud.com/test/t3", failed.snackbarTrackUrl)
        assertEquals(setOf("t3"), failed.localLikeIds)
        assertEquals(count, failed.tracksById.getValue("t3").likesCount)
        vm.clearSnackbar()
        assertNull(vm.uiState.value.snackbarTrackUrl)

        val reopened = open(repo)
        reopened.setLibrarySection(LibrarySection.LIKED)
        assertTrue(reopened.uiState.value.libraryTracks.any { it.id == "t3" })
        assertEquals("disk", reopened.uiState.value.tracksById.getValue("t3").localPath)
        reopened.toggleLike("t3")
        assertFalse(reopened.uiState.value.tracksById.getValue("t3").isLiked)
        assertTrue(saved.getValue("41").isEmpty())
        assertEquals(1, repo.calls)
    }

    @Test
    fun failedUnlikeKeepsConfirmedTrackAndCount() = runBlocking {
        val vm = open(Catalog().apply { mutation = { throw IOException() } })
        val before = vm.uiState.value.tracksById.getValue("t1")
        vm.toggleLike("t1")
        val after = vm.uiState.value
        assertTrue(after.tracksById.getValue("t1").isLiked)
        assertEquals(before.likesCount, after.tracksById.getValue("t1").likesCount)
        assertTrue(after.localLikeIds.isEmpty())
        assertEquals(UiMessage(R.string.notice_unlike_failed, UiMessage(R.string.notice_no_network)), after.snackbarMessage)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun accountAndGuestFavoritesStaySeparate() = runBlocking {
        val repo = Catalog().apply { mutation = { throw IOException() } }
        val vm = open(repo)
        vm.toggleLike("t3")
        assertEquals(UiMessage(R.string.notice_local_only, UiMessage(R.string.notice_no_network)), vm.uiState.value.snackbarMessage)
        vm.logout()
        assertTrue(vm.uiState.value.localLikeIds.isEmpty())
        assertFalse(vm.uiState.value.tracksById.getValue("t3").isLiked)
        vm.toggleLike("t6")
        assertEquals(setOf("t6"), vm.uiState.value.localLikeIds)
        assertEquals(1, repo.calls)
        assertTrue(open(Catalog("42")).uiState.value.localLikeIds.isEmpty())
        assertEquals(setOf("t3"), open(Catalog("41")).uiState.value.localLikeIds)
        assertEquals(setOf("t6"), open(Catalog(null)).uiState.value.localLikeIds)
    }

    @Test fun guestLikesShowNewestFirstAfterRestartEvenWhenCatalogOrderIsDifferent() = runBlocking {
        val repo = Catalog(null)
        val vm = open(repo)
        vm.toggleLike("t2")
        vm.toggleLike("t6")
        assertEquals(listOf("t6", "t2"), vm.uiState.value.libraryTracks.map { it.id })
        assertEquals(listOf("t6", "t2"), open(repo).uiState.value.libraryTracks.map { it.id })
        assertEquals(0, repo.calls)
    }

    @Test
    fun offlineProfileLookupUsesOnlyTheKnownOwner() = runBlocking {
        val repo = Catalog().apply { mutation = { throw IOException() } }
        open(repo).toggleLike("t3")
        repo.offline = true
        val restored = SoundWaveViewModel(repository = repo, favorites = store, ioDispatcher = dispatcher)
        assertEquals(setOf("t3"), restored.uiState.value.localLikeIds)
        assertEquals(UiMessage(R.string.notice_no_network), restored.uiState.value.snackbarMessage)
        assertEquals(1, repo.calls)
        assertEquals("41", repo.accountId)
    }

    @Test
    fun aLateFailureAfterLogoutCannotCreateAGuestFavorite() = runBlocking {
        val response = CompletableDeferred<Boolean>()
        val repo = Catalog().apply { mutation = { response.await() } }
        val vm = open(repo)
        vm.toggleLike("t3")
        vm.logout()
        response.completeExceptionally(IOException())
        assertNull(vm.uiState.value.accountName)
        assertTrue(vm.uiState.value.localLikeIds.isEmpty())
        assertTrue(saved.isEmpty())
        assertFalse(vm.uiState.value.tracksById.getValue("t3").isLiked)
    }

    @Test
    fun successfulTapIsSentOnceAndSurvivesOlderCatalog() = runBlocking {
        val response = CompletableDeferred<Boolean>()
        val repo = Catalog().apply { mutation = { response.await() } }
        val vm = open(repo)
        val count = vm.uiState.value.tracksById.getValue("t3").likesCount
        vm.toggleLike("t3")
        vm.toggleLike("t3")
        assertEquals(1, repo.calls)
        response.complete(true)
        vm.refreshCatalog()
        val state = withTimeout(5_000) { vm.uiState.first { !it.isRefreshing } }
        assertTrue(state.tracksById.getValue("t3").isLiked)
        assertEquals(count + 1, state.tracksById.getValue("t3").likesCount)
        assertEquals("disk", state.tracksById.getValue("t3").localPath)
        assertTrue(state.localLikeIds.isEmpty())
        assertTrue(saved.isEmpty())
        repo.mutation = { it }
        vm.toggleLike("t3")
        assertFalse(vm.uiState.value.tracksById.getValue("t3").isLiked)
        assertEquals(2, repo.calls)
    }

    @Test fun confirmedLikesKeepServerOrderAcrossOfflineRestartAndExternalUnlikes() = runBlocking {
        val repo = Catalog()
        val tracks = repo.getAllTracks().associateBy { it.id }
        val cloud = listOf("t6", "t2", "t3").map(tracks::getValue)
        repo.likes = { cloud }
        val vm = open(repo)
        assertEquals(listOf("t6", "t2", "t3"), vm.uiState.value.libraryTracks.map { it.id })
        assertFalse(vm.uiState.value.tracksById.getValue("t1").isLiked)
        vm.toggleLike("t1")
        vm.toggleLike("t2")
        assertEquals(listOf("t1", "t6", "t3"), cache.read("41").tracks.map { it.id })
        assertTrue(saved.isEmpty())

        repo.likes = { throw IOException() }
        val restored = open(repo)
        assertEquals(listOf("t1", "t6", "t3"), restored.uiState.value.libraryTracks.map { it.id })
        assertTrue(restored.uiState.value.likesError != null)
        assertTrue(restored.uiState.value.localLikeIds.isEmpty())
        assertEquals("disk", restored.uiState.value.tracksById.getValue("t3").localPath)
        now += 121_000L
        repo.likes = { cloud.reversed() }
        restored.setLibrarySection(LibrarySection.LIKED)
        assertNull(restored.uiState.value.likesError)
        assertEquals(listOf("t3", "t2", "t6"), restored.uiState.value.libraryTracks.map { it.id })
        repo.likes = { emptyList() }
        restored.refreshCatalog()
        assertTrue(restored.uiState.value.libraryTracks.isEmpty())
        assertEquals(0, restored.uiState.value.likedTrackCount)
        assertTrue(cache.read("41").tracks.isEmpty())
    }

    @Test fun concurrentRefreshCannotUndoATapOrLeakIntoAnotherProfile() = runBlocking {
        val repo = Catalog()
        val gate = CompletableDeferred<List<Track>>()
        repo.likes = { gate.await() }
        val vm = open(repo)
        vm.toggleLike("t3")
        gate.complete(emptyList())
        assertEquals(listOf("t3"), vm.uiState.value.cloudLikeIds)
        repo.likes = { emptyList() }
        now += 121_000L
        vm.setLibrarySection(LibrarySection.LIKED)
        assertEquals(emptyList<String>(), vm.uiState.value.cloudLikeIds)
        vm.toggleLike("t6")
        val other = open(Catalog("42").apply { likes = { throw IOException() } })
        assertFalse(other.uiState.value.tracksById.getValue("t6").isLiked)
        val late = CompletableDeferred<List<Track>>()
        repo.likes = { late.await() }
        vm.setLibrarySection(LibrarySection.LIKED)
        vm.logout()
        late.complete(repo.getAllTracks())
        assertNull(vm.uiState.value.cloudLikeIds)
        assertFalse(vm.uiState.value.isLoadingLikes)
        assertTrue(cache.read("guest").tracks.isEmpty())
        assertEquals(listOf("t6"), cache.read("41").tracks.map { it.id })
    }

    @Test fun latePolicyRemovesBlockedTracksAndPreviewsFromFullQueue() = runBlocking {
        val gate = CompletableDeferred<List<Track>>()
        val repo = Catalog().apply { likes = { gate.await() } }
        val vm = open(repo)
        vm.playTrack("t1", listOf("t1", "t2", "t6", "t3"))
        val tracks = repo.getAllTracks().associateBy { it.id }
        gate.complete(listOf(
            tracks.getValue("t2").copy(restriction = TrackRestriction.REGION),
            tracks.getValue("t6").copy(isPreview = true),
        ))
        val state = vm.uiState.value
        assertEquals("t1", state.currentTrackId)
        assertEquals(listOf("t3"), state.queueTrackIds)
        assertEquals(listOf("t2", "t6"), state.libraryTracks.map { it.id })
    }

    @Test fun previouslyOfflineFavoriteIsRemovedFromLocalGroupOnceSynced() = runBlocking {
        val repo = Catalog().apply { likes = { emptyList() }; mutation = { throw IOException() } }
        val vm = open(repo)
        vm.toggleLike("t6")
        assertEquals(setOf("t6"), vm.uiState.value.localLikeIds)
        repo.likes = { repo.getAllTracks().filter { it.id == "t6" } }
        vm.refreshCatalog()
        assertTrue(vm.uiState.value.localLikeIds.isEmpty())
        assertEquals(listOf("t6"), vm.uiState.value.libraryTracks.map { it.id })
        assertTrue(store.read("41").isEmpty())
        repo.mutation = { it }
        vm.toggleLike("t6")
        assertTrue(vm.uiState.value.libraryTracks.isEmpty())
        assertEquals(2, repo.calls)
    }

    @Test fun reLikesDuringSyncStayAtTheFrontAndSurviveOfflineRestart() = runBlocking {
        val repo = Catalog()
        val tracks = repo.getAllTracks().associateBy { it.id }
        val original = listOf("t2", "t6").map(tracks::getValue)
        repo.likes = { original }
        val vm = open(repo)
        vm.toggleLike("t3")
        val stale = CompletableDeferred<List<Track>>()
        repo.likes = { stale.await() }
        vm.setLibrarySection(LibrarySection.LIKED)
        // The last edit for t3 has the same value as it did before the read.
        for (id in listOf("t3", "t6")) {
            vm.toggleLike(id)
            vm.toggleLike(id)
        }
        stale.complete(original)
        val expected = listOf("t6", "t3", "t2")
        assertEquals(expected, vm.uiState.value.libraryTracks.map { it.id })
        assertEquals(expected, cache.read("41").tracks.map { it.id })
        repo.likes = { throw IOException() }
        assertEquals(expected, open(repo).uiState.value.libraryTracks.map { it.id })
        // A later read still picks up changes made in other clients.
        now += 121_000L
        repo.likes = { original }
        vm.setLibrarySection(LibrarySection.LIKED)
        assertEquals(listOf("t2", "t6"), vm.uiState.value.cloudLikeIds)
    }

    @Test fun refreshConfirmingAnInFlightLikePreventsDuplicatesAndDoubleCounting() = runBlocking {
        for (lostResponse in listOf(true, false)) {
            val response = CompletableDeferred<Boolean>()
            val repo = Catalog().apply {
                likes = { emptyList() }
                mutation = { response.await() }
            }
            val vm = open(repo)
            val track = vm.uiState.value.tracksById.getValue("t3")
            vm.toggleLike(track.id)
            val confirmed = track.copy(isLiked = true, likesCount = track.likesCount + 1)
            repo.likes = { listOf(confirmed) }
            vm.setLibrarySection(LibrarySection.LIKED)
            if (lostResponse) response.completeExceptionally(IOException()) else response.complete(true)
            val state = vm.uiState.value
            assertEquals(listOf(track.id), state.libraryTracks.map { it.id })
            assertEquals(confirmed.likesCount, state.tracksById.getValue(track.id).likesCount)
            assertTrue(state.localLikeIds.isEmpty())
            assertTrue(store.read("41").isEmpty())
            assertEquals(listOf(track.id), cache.read("41").tracks.map { it.id })
        }
    }

    @Test fun likeSurvivesRestartWithAStaleServerSnapshotThenHonorsExternalUnlike() = runBlocking {
        val repo = Catalog().apply { likes = { emptyList() } }
        open(repo).toggleLike("t6")
        val reopened = open(repo)
        reopened.setLibrarySection(LibrarySection.LIKED)
        assertEquals(listOf("t6"), reopened.uiState.value.libraryTracks.map { it.id })
        assertTrue(reopened.uiState.value.tracksById.getValue("t6").isLiked)
        assertTrue(reopened.uiState.value.localLikeIds.isEmpty())
        assertEquals(1, repo.calls)

        repo.likes = { repo.getAllTracks().filter { it.id == "t6" } }
        reopened.refreshCatalog()
        assertTrue(cache.read("41").edits.isEmpty())
        repo.likes = { emptyList() }
        assertTrue(open(repo).uiState.value.libraryTracks.isEmpty())
    }

    @Test fun interruptedLikeRecoversAfterRestartWithoutAnotherPost() = runBlocking {
        val gate = CompletableDeferred<Boolean>()
        val repo = Catalog().apply { likes = { emptyList() }; mutation = { gate.await() } }
        open(repo).toggleLike("t6")
        assertEquals(listOf("t6"), cache.read("41").pendingAdds.map { it.id })
        val restored = open(repo)
        assertEquals(setOf("t6"), restored.uiState.value.localLikeIds)
        assertEquals(listOf("t6"), restored.uiState.value.libraryTracks.map { it.id })
        assertTrue(open(Catalog("42")).uiState.value.localLikeIds.isEmpty())
        repo.likes = { repo.getAllTracks().filter { it.id == "t6" } }
        restored.refreshCatalog()
        assertTrue(restored.uiState.value.localLikeIds.isEmpty())
        assertEquals(listOf("t6"), restored.uiState.value.cloudLikeIds)
        assertEquals(1, repo.calls)
        gate.cancel()
    }

    @Test fun interruptedReLikeSupersedesAnEarlierUnlikeWhenServerHasTheTrack() = runBlocking {
        val repo = Catalog()
        repo.likes = { repo.getAllTracks().filter { it.id == "t6" } }
        val vm = open(repo)
        vm.toggleLike("t6")
        val response = CompletableDeferred<Boolean>()
        repo.mutation = { response.await() }
        vm.toggleLike("t6")
        val restored = open(repo)
        assertEquals(listOf("t6"), restored.uiState.value.cloudLikeIds)
        assertTrue(restored.uiState.value.localLikeIds.isEmpty())
        assertTrue(restored.uiState.value.tracksById.getValue("t6").isLiked)
        assertEquals(2, repo.calls)
        response.cancel()
    }

    @Test fun confirmedUnlikeDoesNotReturnAfterRestartWithStaleServerSnapshot() = runBlocking {
        val repo = Catalog()
        repo.likes = { repo.getAllTracks().filter { it.id == "t6" } }
        open(repo).toggleLike("t6")
        assertTrue(open(repo).uiState.value.libraryTracks.isEmpty())
        assertTrue(cache.read("41").tracks.isEmpty())
        now += 121_000L
        assertEquals(listOf("t6"), open(repo).uiState.value.cloudLikeIds)
    }
}
