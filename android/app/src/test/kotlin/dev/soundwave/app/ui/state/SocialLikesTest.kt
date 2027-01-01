package dev.soundwave.app.ui.state

import androidx.compose.ui.graphics.Color
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.FileSocialLikesCache
import dev.soundwave.app.data.ProfileLikes
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.SocialCursor
import dev.soundwave.app.domain.SocialPage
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
import org.junit.Rule
import org.junit.rules.TemporaryFolder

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
        likes: suspend (Long, SocialCursor?) -> SocialPage = { id, _ -> SocialPage(recent(id)) },
        likers: suspend (String?) -> SocialPage = { SocialPage(emptySet()) },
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
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                pages += userId
                return likes(userId, cursor)
            }
            override suspend fun getTrackLikers(trackId: Long, cursor: SocialCursor?): SocialPage {
                requests += trackId
                return likers(cursor?.value)
            }
        },
        ioDispatcher = dispatcher,
    )

    @Test fun ownLikeUnfollowedUserAndRepostAreNotSocialProof() {
        val vm = model(events = listOf(
            FeedItem("a", "10", postedAt = null, likerId = "1"),
            FeedItem("b", "10", postedAt = null, likerId = "3"),
            FeedItem("c", "10", postedAt = null, reposterId = "2"),
        )) { SocialPage(setOf("1", "3")) }
        vm.openTrackInfo("10")
        val state = vm.uiState.value
        assertTrue(state.tracksById.getValue("10").isLiked)
        assertEquals("Owner", state.accountName)
        assertTrue(state.likedBy(state.trackInfoId!!).isEmpty())
        assertTrue(state.likedByTrack.isEmpty())
        assertEquals(listOf(2L), pages)
    }

    @Test fun explicitFeedLikeAndPublicLikesPopulateBothSurfacesWithoutRowRequests() {
        val vm = model(events = listOf(FeedItem("a", "10", postedAt = null, likerId = "2")),
            recent = { setOf("11") })
        for (id in listOf("10", "11")) {
            val row = vm.uiState.value.likedBy(id)
            assertEquals(listOf(LikedByUser("2", "Friend", avatar)), row)
            vm.openTrackInfo(id)
            val menu = vm.uiState.value
            assertEquals(row, menu.likedBy(menu.trackInfoId!!))
            assertEquals("Long artist name ".repeat(30), menu.tracksById.getValue(id).artist)
        }
        vm.selectChartGenre(ChartGenre("house", "House"))
        assertEquals(listOf(2L), pages)
        assertEquals(listOf(10L, 11L), requests)
    }

    @Test fun menuIntersectsRealIdsCachesMatchAndUnfollowEvictsIt() {
        val vm = model { SocialPage(linkedSetOf("1", "3", "2")) }
        assertTrue(vm.uiState.value.likedBy("11").isEmpty())
        repeat(2) { vm.openTrackInfo("11"); vm.dismissSheet() }
        assertEquals(listOf(11L), requests)
        assertEquals("2", vm.uiState.value.likedBy("11").single().id)
        vm.openArtist("2")
        vm.toggleFollowArtist()
        assertTrue(vm.uiState.value.likedBy("11").isEmpty())
        vm.openTrackInfo("11")
        assertEquals(listOf(11L), requests)
    }

    @Test fun newOwnerAndGuestCannotInheritCachedOrLateResults() {
        val late = CompletableDeferred<Set<String>>()
        val vm = model { SocialPage(withContext(NonCancellable) { late.await() }) }
        vm.openTrackInfo("10")
        assertEquals(listOf(10L), requests)
        vm.login("4")
        assertEquals("4", vm.uiState.value.accountId)
        late.complete(setOf("2"))
        assertTrue(vm.uiState.value.likedBy("10").isEmpty())
        vm.openTrackInfo("10")
        assertEquals("2", vm.uiState.value.likedBy("10").single().id)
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
        assertTrue(vm.uiState.value.likedBy("10").isEmpty())
        assertEquals(listOf(2L), pages)
    }

    @Test fun networkFailuresStayHiddenAndDoNotSkipOtherProfiles() {
        val vm = model(following = (10..100).map { friend.copy(id = it.toString()) },
            recent = { throw IOException() }) { throw IOException() }
        assertEquals(91, pages.size)
        assertTrue(requests.isEmpty())
        vm.openTrackInfo("10")
        assertTrue(vm.uiState.value.likedBy("10").isEmpty())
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
        ) { SocialPage((100..299).mapTo(mutableSetOf(), Int::toString)) }
        vm.openTrackInfo("10")
        assertTrue(vm.uiState.value.likedBy("10").isEmpty())
        late.complete(setOf("10", "11"))
        assertEquals("7", vm.uiState.value.likedBy("10").single().id)
        vm.dismissSheet()
        vm.refreshCatalog()
        for (id in listOf("11", "10")) {
            assertEquals("7", vm.uiState.value.likedBy(id).single().id)
            vm.openTrackInfo(id)
            assertEquals("7", vm.uiState.value.likedBy(vm.uiState.value.trackInfoId!!).single().id)
            vm.dismissSheet()
        }
        assertEquals(listOf(4L, 5L, 6L, 7L) + listOf(4L, 5L, 6L, 7L), pages)
        assertEquals(listOf(10L, 11L), requests)
    }

    @Test fun fivePageMenuFallbackFindsFollowedUserAndCachesMisses() {
        val offsets = mutableListOf<String?>()
        val vm = model(following = (10..40).map { friend.copy(id = it.toString()) }) { offset ->
            offsets += offset
            val page = offset?.toInt() ?: 1
            SocialPage(if (offsets.size == 5) setOf("40") else emptySet(), SocialCursor("offset", (page + 1).toString()))
        }
        repeat(2) { vm.openTrackInfo("10"); vm.dismissSheet() }
        assertEquals("40", vm.uiState.value.likedBy("10").single().id)
        assertEquals(listOf(null, "2", "3", "4", "5"), offsets)
        repeat(2) { vm.openTrackInfo("11"); vm.dismissSheet() }
        assertTrue(vm.uiState.value.likedBy("11").isEmpty())
        assertEquals(10, offsets.size)
        assertEquals(31, pages.size)
        assertTrue(40L in pages)
    }

    @Test fun dismissalPausesPaginationAndReopeningNeverRepeatsAnOffset() {
        val first = CompletableDeferred<SocialPage>()
        val vm = model { offset ->
            if (offset == null) first.await() else SocialPage(setOf("1", "3"), SocialCursor("offset", "same"))
        }
        vm.openTrackInfo("10")
        vm.dismissSheet()
        first.complete(SocialPage(emptySet(), SocialCursor("offset", "same")))
        assertEquals(1, requests.size)
        repeat(2) { vm.openTrackInfo("10"); vm.dismissSheet() }
        assertEquals(2, requests.size)
        assertTrue(vm.uiState.value.likedBy("10").isEmpty())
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
        assertEquals(41, pages.size)
        assertEquals(41, pages.distinct().size)
        assertEquals(listOf(10L), requests)
    }

    @Test fun failedReadsLogOnlyOperationAndStatusOrExceptionType() = runTest(dispatcher) {
        val warnings = mutableListOf<String>()
        val state = MutableStateFlow(SoundWaveUiState(
            accountId = "1", accountName = "Owner", artists = listOf(friend), trackInfoId = "10",
        ))
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikers(trackId: Long, cursor: SocialCursor?): SocialPage =
                throw SoundCloudStatusException(404)
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage =
                throw IOException("private name and sensitive URL")
        }
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, warnings::add)
        session.refresh()
        session.close()
        assertEquals(listOf("social likers failed: HTTP 404", "social track_likes failed: IOException"), warnings)
        assertTrue(state.value.likedByTrack.isEmpty())
    }

    @get:Rule val folder = TemporaryFolder()

    @Test fun allFollowingsAreScannedAndPageThreeIsVisibleBeforeTheLastPage() {
        val gate = CompletableDeferred<SocialPage>()
        val vm = model(
            events = listOf(FeedItem("a", "11", postedAt = null, reposterId = "48")),
            following = (10..49).map { friend.copy(id = it.toString()) },
            likes = { id, cursor ->
                if (id != 49L) SocialPage(emptySet()) else when (cursor?.value) {
                    null -> SocialPage((100..299).mapTo(linkedSetOf(), Int::toString), SocialCursor("offset", "2"))
                    "2" -> SocialPage((300..499).mapTo(linkedSetOf(), Int::toString), SocialCursor("cursor", "3"))
                    "3" -> SocialPage(setOf("10"), SocialCursor("cursor", "4"))
                    else -> gate.await()
                }
            },
        )
        assertEquals(48L, pages.first())
        assertEquals(40, pages.distinct().size)
        assertEquals(401, vm.uiState.value.likedByTrack.size)
        assertEquals("49", vm.uiState.value.likedBy("10").single().id)
        gate.complete(SocialPage(setOf("11"), SocialCursor("offset", "2")))
        assertEquals(4, pages.count { it == 49L })
        assertEquals("49", vm.uiState.value.likedBy("11").single().id)
    }

    @Test fun multipleProfilesAndFeedAreDeduplicatedAndMenuStopsAtThree() {
        val vm = model(
            events = listOf(FeedItem("like", "10", postedAt = null, likerId = "4")),
            following = (4..7).map { friend.copy(id = it.toString()) },
            recent = { if (it <= 5) setOf("10", "11") else setOf("11") },
        ) { cursor ->
            if (cursor == null) SocialPage(setOf("4", "5", "3"), SocialCursor("offset", "second"))
            else SocialPage(setOf("1", "6", "7"), SocialCursor("cursor", "third"))
        }
        assertEquals(listOf("4", "5"), vm.uiState.value.likedBy("10").map { it.id })
        vm.openTrackInfo("10")
        assertEquals(listOf("4", "5", "6"), vm.uiState.value.likedBy("10").map { it.id })
        vm.openTrackInfo("11")
        assertEquals(4, vm.uiState.value.likedBy("11").size)
        assertEquals(listOf(10L, 10L), requests)
    }

    @Test fun uiRejectsGuestOwnerAndDuplicateIds() {
        val user = friend.asLiker()
        val state = SoundWaveUiState(accountName = "Owner", accountId = "1", likedByTrack = mapOf(
            "10" to listOf(user.copy(id = "1"), user, user.copy(name = "duplicate")),
        ))
        assertEquals(listOf(user), state.likedBy("10"))
        assertTrue(state.copy(accountName = null).likedBy("10").isEmpty())
        assertTrue(state.copy(accountId = null).likedBy("10").isEmpty())
    }

    @Test fun diskCacheIsScopedFreshIncrementalAndPrunedAfterUnfollow() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val other = ProfileLikes(setOf("200"), true, 100)
        cache.write("9", "2", other)
        cache.write("1", "2", ProfileLikes(linkedSetOf("10", "11", "12"), true, 100))
        val gate = CompletableDeferred<Unit>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                pages += userId
                gate.await()
                return if (cursor == null) SocialPage(setOf("13"), SocialCursor("offset", "second"))
                else SocialPage(setOf("10", "11"), SocialCursor("offset", "not-needed"))
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner", artists = listOf(friend)))
        var time = 101L
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, now = { time })
        session.refresh()
        assertEquals(listOf("2"), cache.followings("1").map { it.id })
        assertTrue(pages.isEmpty())
        assertEquals(setOf("10", "11", "12"), state.value.likedByTrack.keys)
        session.refresh(force = true)
        assertEquals(listOf(2L), pages)
        assertEquals("2", state.value.likedBy("12").single().id)
        gate.complete(Unit)
        assertEquals(listOf(2L, 2L), pages)
        val expected = ProfileLikes(setOf("13", "10", "11", "12"), true, time)
        assertEquals(expected, cache.read("1", "2"))
        session.close()
        state.value = state.value.copy(likedByTrack = emptyMap())
        val reopened = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, now = { time })
        reopened.refresh()
        assertEquals(expected.trackIds, state.value.likedByTrack.keys)
        assertEquals(2, pages.size)
        time += 30 * 60_000L
        reopened.refresh()
        assertEquals(3, pages.size)
        state.value = state.value.copy(artists = listOf(friend.copy(isFollowing = false)))
        reopened.refresh()
        assertTrue(state.value.likedByTrack.isEmpty())
        assertTrue(cache.followings("1").isEmpty())
        assertNull(cache.read("1", "2"))
        assertEquals(other, cache.read("9", "2"))
        reopened.close()
    }

    @Test fun cappedScanPersistsOpaqueTailAndResumesAfterHeadCheck() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val offsets = mutableListOf<Int>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                val page = cursor?.value?.toInt() ?: 1
                offsets += page
                return SocialPage(setOf(page.toString()), if (page == 26) null else SocialCursor("cursor", "${page + 1}"))
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner", artists = listOf(friend)))
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache)
        session.refresh()
        assertEquals((1..25).toList(), offsets)
        assertFalse(cache.read("1", "2")!!.headComplete)
        assertEquals(SocialCursor("cursor", "26"), cache.read("1", "2")!!.resume)
        session.close()
        val next = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache)
        next.refresh(force = true)
        assertEquals(listOf(1, 26), offsets.drop(25))
        assertTrue(cache.read("1", "2")!!.headComplete)
        assertEquals(26, state.value.likedByTrack.size)
        next.close()
    }

    @Test fun repeatedRateLimitPausesThenStopsTheBatch() = runTest(dispatcher) {
        val vm = model(following = (10..109).map { friend.copy(id = it.toString()) },
            recent = { throw SoundCloudStatusException(429) })
        val firstWave = pages.size
        assertTrue(firstWave in 1..4)
        testScheduler.advanceTimeBy(1_999)
        assertEquals(firstWave, pages.size)
        testScheduler.advanceUntilIdle()
        assertTrue(pages.size in (firstWave + 1)..(firstWave + 4))
        assertTrue(vm.uiState.value.likedByTrack.isEmpty())
    }

    @Test fun failedTailResumesOnRestartWithoutLosingCachedPages() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val attempts = mutableListOf<String?>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                attempts += cursor?.value
                return when (cursor?.value) {
                    null -> SocialPage(setOf("10"), SocialCursor("offset", "page2"))
                    "page2" -> SocialPage(setOf("11"), SocialCursor("cursor", "tail"))
                    else -> if (attempts.size == 3) throw SoundCloudStatusException(403) else SocialPage(setOf("12"))
                }
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner", artists = listOf(friend)))
        val first = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache)
        first.refresh()
        assertEquals(setOf("10", "11"), state.value.likedByTrack.keys)
        assertFalse(cache.read("1", "2")!!.headComplete)
        first.close()
        state.value = state.value.copy(likedByTrack = emptyMap())
        val second = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache)
        second.refresh(sync = false)
        assertEquals(setOf("10", "11"), state.value.likedByTrack.keys)
        assertEquals(3, attempts.size)
        second.refresh()
        assertEquals(listOf(null, "page2", "tail", null, "tail"), attempts)
        assertEquals(setOf("10", "11", "12"), state.value.likedByTrack.keys)
        assertTrue(cache.read("1", "2")!!.headComplete)
        second.close()
    }

    @Test fun unfollowDuringScanEvictsOnlyThatUserAndRejectsLatePage() {
        val gate = CompletableDeferred<SocialPage>()
        val vm = model(following = listOf(friend, friend.copy(id = "4")), likes = { id, cursor ->
            when {
                id == 4L -> SocialPage(setOf("10"))
                cursor == null -> SocialPage(setOf("10"), SocialCursor("cursor", "more"))
                else -> gate.await()
            }
        })
        assertEquals(listOf("2", "4"), vm.uiState.value.likedBy("10").map { it.id })
        vm.openArtist("2")
        vm.toggleFollowArtist()
        assertEquals("4", vm.uiState.value.likedBy("10").single().id)
        gate.complete(SocialPage(setOf("10", "11")))
        assertEquals("4", vm.uiState.value.likedBy("10").single().id)
        assertTrue(vm.uiState.value.likedBy("11").isEmpty())
    }
}
