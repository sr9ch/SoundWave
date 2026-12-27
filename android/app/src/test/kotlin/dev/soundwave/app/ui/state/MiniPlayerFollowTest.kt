package dev.soundwave.app.ui.state

import dev.soundwave.app.R
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MiniPlayerFollowTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val demo = DemoCatalogRepository()
    private val requests = mutableListOf<Pair<String, Boolean>>()

    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun teardown() = Dispatchers.resetMain()

    private fun model(change: suspend (Boolean) -> Boolean) = SoundWaveViewModel(
        repository = object : CatalogRepository by demo {
            override val accountId = "42"
            override suspend fun restoreSession() = "demo"
            override suspend fun getAllTracks() = demo.getAllTracks().map {
                it.copy(artistId = when (it.id) {
                    "t1" -> "soundcloud:users:101"
                    "t2" -> "102"
                    "t3" -> accountId
                    "t4" -> "0"
                    else -> null
                })
            }
            override suspend fun getRelatedTracks(trackId: String) = emptyList<Track>()
            override suspend fun getStreamUrl(trackId: String) = trackId
            override suspend fun setFollowing(artistId: String, following: Boolean): Boolean {
                requests += artistId to following
                return change(following)
            }
        },
        ioDispatcher = dispatcher,
    )

    @Test fun delayedConfirmationUpdatesOnlyTheOriginalArtistAndSharesPendingRequestWithProfile() {
        val result = CompletableDeferred<Boolean>()
        val vm = model { result.await() }
        vm.playTrack("t1")
        vm.toggleTrackArtistFollow("t1")
        assertNull(vm.uiState.value.selectedArtist)
        assertFalse(vm.uiState.value.currentTrackFollowTarget!!.isFollowing)
        vm.openArtist("101")
        vm.toggleFollowArtist()
        vm.playTrack("t2")
        vm.toggleTrackArtistFollow("t1")
        result.complete(true)
        assertEquals(listOf("101" to true), requests)
        val state = vm.uiState.value
        assertTrue(state.artists.single { it.id == "101" }.isFollowing)
        assertTrue(state.selectedArtist!!.isFollowing)
        assertEquals("102", state.currentTrackFollowTarget?.id)
        assertFalse(state.currentTrackFollowTarget!!.isFollowing)
    }

    @Test fun unknownAndOwnArtistNeverSendARequestAndRejectedFollowKeepsThePlus() {
        val vm = model { throw SoundCloudStatusException(403) }
        for (id in listOf("t3", "t4", "t5")) {
            vm.playTrack(id)
            assertNull(vm.uiState.value.currentTrackFollowTarget)
            vm.toggleTrackArtistFollow(id)
        }
        vm.playTrack("t2")
        vm.toggleTrackArtistFollow("t2")
        assertEquals(listOf("102" to true), requests)
        assertFalse(vm.uiState.value.currentTrackFollowTarget!!.isFollowing)
        assertEquals(UiMessage(R.string.notice_follow_forbidden), vm.uiState.value.snackbarMessage)
    }
}
