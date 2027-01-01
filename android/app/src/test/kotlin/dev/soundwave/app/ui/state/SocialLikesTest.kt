package dev.soundwave.app.ui.state

import androidx.compose.ui.graphics.Color
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.TrackLikersPage
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SocialLikesTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val demo = DemoCatalogRepository()
    private val requests = mutableListOf<Long>()
    private val pages = mutableListOf<Long>()
    private val avatar = "https://i1.sndcdn.com/avatars-123-large.jpg"
    private val friend = ArtistSummary("2", "Friend", "@friend", "", false, Color.Red, isFollowing = true, avatarUrl = avatar)
    private val chart = (10..49).map(Int::toString)

    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun teardown() = Dispatchers.resetMain()

    private fun model(
        events: List<FeedItem> = emptyList(),
        following: List<ArtistSummary> = listOf(friend),
        recent: suspend (Long) -> Set<String> = { emptySet() },
        likers: suspend (String?) -> TrackLikersPage = { TrackLikersPage(emptySet()) },
    ) = SoundWaveViewModel(
        repository = object : CatalogRepository by demo {
            override var accountId: String? = "1"
            override suspend fun restoreSession() = "Owner"
            override suspend fun login(token: String, refreshToken: String?) = token.also { accountId = it }
            override suspend fun logout() { accountId = null }
            override suspend fun getAllTracks() = demo.getAllTracks().take(2).mapIndexed { i, track ->
                track.copy(id = chart[i], artist = "Long artist name ".repeat(30), isLiked = i == 0)
            }
            override suspend fun getHomeFeed() = HomeFeedData(emptyList(), emptyList(), chart)
            override suspend fun getArtists() = following + listOf(
                friend.copy(id = "1", name = "Owner"), // Even malformed self-follow data cannot expose the owner.
                friend.copy(id = "3", name = "Stranger", isFollowing = false),
            )
            override suspend fun getFollowingFeed() = events
            override suspend fun getRecentLikedTrackIds(userId: Long): Set<String> {
                pages += userId
                return recent(userId)
            }
            override suspend fun getTrackLikers(trackId: Long, offset: String?): TrackLikersPage {
                requests += trackId
                return likers(offset)
            }
        },
        ioDispatcher = dispatcher,
    )

    @Test fun ownLikeUnfollowedUserAndRepostAreNotSocialProof() {
        val vm = model(events = listOf(
            FeedItem("a", "10", postedAt = null, likerId = "1"),
            FeedItem("b", "10", postedAt = null, likerId = "3"),
            FeedItem("c", "10", postedAt = null, reposterId = "2"),
        )) { TrackLikersPage(setOf("1", "3")) }
        vm.openTrackInfo("10")
        val state = vm.uiState.value
        assertTrue(state.tracksById.getValue("10").isLiked)
        assertEquals("Owner", state.accountName)
        assertNull(state.likedBy(state.trackInfoId!!))
        assertTrue(state.likedByTrack.isEmpty())
        assertEquals(listOf(2L), pages)
    }

    @Test fun explicitFeedLikeAndPublicLikesPopulateBothSurfacesWithoutRowRequests() {
        val vm = model(events = listOf(FeedItem("a", "10", postedAt = null, likerId = "2")),
            recent = { setOf("11") })
        for (id in listOf("10", "11")) {
            val row = vm.uiState.value.likedBy(id)
            assertEquals(LikedByUser("2", "Friend", avatar), row)
            vm.openTrackInfo(id)
            val menu = vm.uiState.value
            assertEquals(row, menu.likedBy(menu.trackInfoId!!))
            assertEquals("Long artist name ".repeat(30), menu.tracksById.getValue(id).artist)
        }
        vm.selectChartGenre(ChartGenre("house", "House"))
        assertEquals(listOf(2L), pages)
        assertTrue(requests.isEmpty())
    }

    @Test fun menuIntersectsRealIdsCachesMatchAndUnfollowEvictsIt() {
        val vm = model { TrackLikersPage(linkedSetOf("1", "3", "2")) }
        assertNull(vm.uiState.value.likedBy("11"))
        repeat(2) { vm.openTrackInfo("11"); vm.dismissSheet() }
        assertEquals(listOf(11L), requests)
        assertEquals("2", vm.uiState.value.likedBy("11")?.id)
        vm.openArtist("2")
        vm.toggleFollowArtist()
        assertNull(vm.uiState.value.likedBy("11"))
        vm.openTrackInfo("11")
        assertEquals(listOf(11L), requests)
    }

    @Test fun newOwnerAndGuestCannotInheritCachedOrLateResults() {
        val late = CompletableDeferred<Set<String>>()
        val vm = model { TrackLikersPage(withContext(NonCancellable) { late.await() }) }
        vm.openTrackInfo("10")
        assertEquals(listOf(10L), requests)
        vm.login("4")
        assertEquals("4", vm.uiState.value.accountId)
        late.complete(setOf("2"))
        assertNull(vm.uiState.value.likedBy("10"))
        vm.openTrackInfo("10")
        assertEquals("2", vm.uiState.value.likedBy("10")?.id)
        vm.login("5")
        assertTrue(vm.uiState.value.likedByTrack.isEmpty())
        vm.openTrackInfo("10")
        vm.logout()
        vm.openTrackInfo("10")
        assertNull(vm.uiState.value.accountId)
        assertTrue(vm.uiState.value.likedByTrack.isEmpty())
        assertEquals(3, requests.size)
    }

    @Test fun logoutDropsPendingHomePageEvenWhenTheTransportIgnoresCancellation() {
        val late = CompletableDeferred<Set<String>>()
        val vm = model(recent = { withContext(NonCancellable) { late.await() } })
        assertEquals(listOf(2L), pages)
        vm.logout()
        late.complete(setOf("10"))
        assertTrue(vm.uiState.value.likedByTrack.isEmpty())
        assertNull(vm.uiState.value.likedBy("10"))
        assertEquals(listOf(2L), pages)
    }

    @Test fun networkFailuresStayHiddenAndHomeWorkIsBounded() {
        val vm = model(following = (10..100).map { friend.copy(id = it.toString()) },
            recent = { throw IOException() }) { throw IOException() }
        assertEquals(30, pages.size)
        assertTrue(requests.isEmpty())
        vm.openTrackInfo("10")
        assertNull(vm.uiState.value.likedBy("10"))
    }

    @Test fun missingOrUntrustedAvatarKeepsOnlyTheRealNameForInitials() {
        val root = "https://sndcdn.com/avatar.jpg"
        assertEquals(root, friend.copy(avatarUrl = root).asLiker().avatarUrl)
        for (url in listOf(null, "   ", "http://i1.sndcdn.com/a", "https://i1.sndcdn.com.evil/a",
            "file:///a", "https://user:pass@i1.sndcdn.com/a")) {
            assertEquals(LikedByUser("2", "Friend", null), friend.copy(avatarUrl = url).asLiker())
        }
    }

    @Test fun fourthFollowingIsFoundFromCachedLikesEvenOutsideFirst200Likers() {
        val late = CompletableDeferred<Set<String>>()
        val vm = model(
            following = (4..7).map { friend.copy(id = it.toString()) },
            recent = { if (it == 7L) late.await() else emptySet() },
        ) { TrackLikersPage((100..299).mapTo(mutableSetOf(), Int::toString)) }
        vm.openTrackInfo("10")
        assertNull(vm.uiState.value.likedBy("10"))
        late.complete(setOf("10", "11"))
        assertEquals("7", vm.uiState.value.likedBy("10")?.id)
        vm.dismissSheet()
        vm.refreshCatalog()
        for (id in listOf("11", "10")) {
            assertEquals("7", vm.uiState.value.likedBy(id)?.id)
            vm.openTrackInfo(id)
            assertEquals("7", vm.uiState.value.likedBy(vm.uiState.value.trackInfoId!!)?.id)
            vm.dismissSheet()
        }
        assertEquals(listOf(4L, 5L, 6L, 7L), pages)
        assertEquals(listOf(10L), requests)
    }

    @Test fun fivePageMenuFallbackFindsFollowedUserOutsideHomeBudgetAndCachesMisses() {
        val offsets = mutableListOf<String?>()
        val vm = model(following = (10..40).map { friend.copy(id = it.toString()) }) { offset ->
            offsets += offset
            val page = offset?.toInt() ?: 1
            TrackLikersPage(if (offsets.size == 5) setOf("40") else emptySet(), (page + 1).toString())
        }
        repeat(2) { vm.openTrackInfo("10"); vm.dismissSheet() }
        assertEquals("40", vm.uiState.value.likedBy("10")?.id)
        assertEquals(listOf(null, "2", "3", "4", "5"), offsets)
        repeat(2) { vm.openTrackInfo("11"); vm.dismissSheet() }
        assertNull(vm.uiState.value.likedBy("11"))
        assertEquals(10, offsets.size)
        assertEquals(30, pages.size)
        assertFalse(40L in pages)
    }

    @Test fun dismissalPausesPaginationAndReopeningNeverRepeatsAnOffset() {
        val first = CompletableDeferred<TrackLikersPage>()
        val vm = model { offset ->
            if (offset == null) first.await() else TrackLikersPage(setOf("1", "3"), "same")
        }
        vm.openTrackInfo("10")
        vm.dismissSheet()
        first.complete(TrackLikersPage(emptySet(), "same"))
        assertEquals(1, requests.size)
        repeat(2) { vm.openTrackInfo("10"); vm.dismissSheet() }
        assertEquals(2, requests.size)
        assertNull(vm.uiState.value.likedBy("10"))
    }

    @Test fun atMostFourOutstandingReadsEvenDuringRefreshAndMenuReopen() {
        val gate = CompletableDeferred<Unit>()
        val vm = model(following = (10..50).map { friend.copy(id = it.toString()) },
            recent = { gate.await(); emptySet() })
        assertEquals(4, pages.size)
        vm.refreshCatalog()
        repeat(2) { vm.openTrackInfo("10"); vm.dismissSheet() }
        vm.openTrackInfo("10")
        assertEquals(4, pages.size + requests.size)
        gate.complete(Unit)
        assertEquals(30, pages.size)
        assertEquals(30, pages.distinct().size)
        assertEquals(listOf(10L), requests)
    }

    @Test fun failedReadsLogOnlyOperationAndStatusOrExceptionType() = runTest(dispatcher) {
        val warnings = mutableListOf<String>()
        val state = MutableStateFlow(SoundWaveUiState(
            accountId = "1", accountName = "Owner", artists = listOf(friend), trackInfoId = "10",
        ))
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikers(trackId: Long, offset: String?): TrackLikersPage =
                throw SoundCloudStatusException(404)
            override suspend fun getRecentLikedTrackIds(userId: Long): Set<String> =
                throw IOException("private name and sensitive URL")
        }
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, warnings::add)
        session.refresh()
        session.close()
        assertEquals(listOf("social likers failed: HTTP 404", "social track_likes failed: IOException"), warnings)
        assertTrue(state.value.likedByTrack.isEmpty())
    }
}
