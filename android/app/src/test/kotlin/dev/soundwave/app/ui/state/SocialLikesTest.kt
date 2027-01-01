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
import java.io.DataOutputStream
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
        intervalMs: Long = 0L,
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
        socialRequestIntervalMs = intervalMs,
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

    @Test fun atMostTwoOutstandingReadsAndMenuGetsNextSlotEvenDuringRefresh() {
        val gate = CompletableDeferred<Unit>()
        val vm = model(following = (10..50).map { friend.copy(id = it.toString()) },
            recent = { gate.await(); emptySet() }) {
            assertEquals(2, pages.size)
            SocialPage(setOf("11"))
        }
        assertEquals(2, pages.size)
        vm.refreshCatalog()
        repeat(2) { vm.openTrackInfo("10"); vm.dismissSheet() }
        vm.openTrackInfo("10")
        assertEquals(2, pages.size + requests.size)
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
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, warnings::add, requestIntervalMs = 0L)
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
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, now = { time }, requestIntervalMs = 0L)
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
        val reopened = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, now = { time }, requestIntervalMs = 0L)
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

    @Test fun cappedScanPersistsOpaqueTailAndResumesImmediatelyWithoutForce() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val offsets = mutableListOf<Int>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                val page = cursor?.value?.toInt() ?: 1
                offsets += page
                return SocialPage(setOf(page.toString()), if (page == 51) null else SocialCursor("cursor", "${page + 1}"))
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner", artists = listOf(friend)))
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, requestIntervalMs = 0L)
        session.refresh()
        assertEquals((1..50).toList(), offsets)
        assertFalse(cache.read("1", "2")!!.headComplete)
        assertEquals(SocialCursor("cursor", "51"), cache.read("1", "2")!!.resume)
        session.close()
        val next = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, requestIntervalMs = 0L)
        next.refresh()
        assertEquals(listOf(51), offsets.drop(50))
        assertTrue(cache.read("1", "2")!!.headComplete)
        assertEquals(51, state.value.likedByTrack.size)
        next.close()
    }

    @Test fun everyRoundWaitsForAllFortyProfilesIncludingASlowHead() {
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<Long, Int>>()
        val ids = (10L..49L).toList()
        model(following = ids.map { friend.copy(id = it.toString()) }, likes = { id, cursor ->
            val page = cursor?.value?.toInt() ?: 1
            calls += id to page
            if (page == 1 && id == 10L) gate.await()
            SocialPage(setOf("$id$page"), if (page < 3) SocialCursor("offset", "${page + 1}") else null)
        })
        assertEquals(ids.map { it to 1 }, calls)
        gate.complete(Unit)
        assertEquals((1..3).flatMap { page -> ids.map { it to page } }, calls)
    }

    @Test fun feedThenUncachedThenStaleHeadsPrecedeRecentIncompleteTail() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val stale = ProfileLikes(setOf("99"), true, 0)
        cache.write("1", "10", stale)
        cache.write("1", "14", stale)
        val tail = SocialCursor("offset", "saved")
        cache.write("1", "11", ProfileLikes(setOf("100"), false, 1_800_000L, tail))
        val calls = mutableListOf<Pair<Long, SocialCursor?>>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                calls += userId to cursor
                return SocialPage(setOf("101"))
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner",
            artists = (10..14).map { friend.copy(id = it.toString()) },
            feedItems = listOf(FeedItem("a", "11", postedAt = null, reposterId = "14"))))
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache,
            now = { 1_800_000L }, requestIntervalMs = 0L)
        session.refresh()
        assertEquals(listOf(14L to null, 12L to null, 13L to null, 10L to null, 11L to tail), calls)
        assertTrue(state.value.likedBy("99").isEmpty())
        assertEquals("11", state.value.likedBy("100").single().id)
        session.close()
    }

    @Test fun rateLimitRetriesExactHeadsAndTailsAndSuccessResetsBackoff() = runTest(dispatcher) {
        val attempts = mutableMapOf<Pair<Long, String?>, MutableList<Long>>()
        val vm = model(following = (10..13).map { friend.copy(id = it.toString()) }, intervalMs = 150L,
            likes = { id, cursor ->
                val times = attempts.getOrPut(id to cursor?.value) { mutableListOf() }
                times += testScheduler.currentTime
                if ((id == 10L && cursor == null || id == 11L && cursor != null) && times.size <= 3) {
                    throw SoundCloudStatusException(429)
                }
                if (cursor == null) SocialPage(setOf("10"), SocialCursor("offset", "tail$id"))
                else SocialPage(setOf("11"))
            })
        testScheduler.advanceTimeBy(4_999)
        assertEquals(listOf(10L), pages)
        testScheduler.advanceUntilIdle()
        for (key in listOf(10L to null, 11L to "tail11")) {
            assertEquals(listOf(5_000L, 15_000L, 30_000L), attempts.getValue(key).zipWithNext { a, b -> b - a })
        }
        assertEquals(listOf(10L, 10L, 10L, 10L, 11L, 12L, 13L, 10L, 11L, 11L, 11L, 11L, 12L, 13L), pages)
        for (track in listOf("10", "11")) {
            assertEquals(listOf("10", "11", "12", "13"), vm.uiState.value.likedBy(track).map { it.id })
        }
    }

    @Test fun sharedPauseHonorsRetryAfterAndGivesOpenMenuPriority() = runTest(dispatcher) {
        val first = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, Long>>()
        val vm = model(following = (10..12).map { friend.copy(id = it.toString()) }, intervalMs = 150L,
            recent = { id ->
                calls += "$id" to testScheduler.currentTime
                if (id == 10L) first.await()
                if (id == 11L && pages.size == 2) throw SoundCloudStatusException(429, retryAfterMs = 8_000L)
                emptySet()
            }) {
            calls += "menu" to testScheduler.currentTime
            if (requests.size == 1) throw SoundCloudStatusException(429)
            SocialPage(setOf("12"))
        }
        testScheduler.advanceTimeBy(151)
        vm.openTrackInfo("10")
        first.complete(Unit) // A late 200 resets the streak but must not end the pause early.
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("10" to 0L, "11" to 150L, "menu" to 8_150L, "menu" to 13_150L,
            "11" to 13_300L, "12" to 13_450L), calls)
        assertEquals("12", vm.uiState.value.likedBy("10").single().id)
    }

    @Test fun twoInflightRateLimitsCannotShortenTheLongerPause() = runTest(dispatcher) {
        val first = CompletableDeferred<Unit>()
        val times = mutableListOf<Long>()
        model(following = (10..11).map { friend.copy(id = it.toString()) }, intervalMs = 150L, recent = { id ->
            times += testScheduler.currentTime
            if (pages.count { it == id } == 1) {
                if (id == 10L) first.await()
                throw SoundCloudStatusException(429, retryAfterMs = if (id == 11L) 60_000L else null)
            }
            emptySet()
        })
        testScheduler.advanceTimeBy(1_000)
        first.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(0L, 150L, 60_150L, 60_300L), times)
        assertEquals(listOf(10L, 11L, 10L, 11L), pages)
    }

    @Test fun logoutCancelsSharedBackoffAndAllQueuedRetries() = runTest(dispatcher) {
        val vm = model(following = (10..12).map { friend.copy(id = it.toString()) }, intervalMs = 150L,
            recent = { throw SoundCloudStatusException(429) })
        vm.openTrackInfo("10")
        vm.logout()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(10L), pages)
        assertTrue(requests.isEmpty())
    }

    @Test fun fourConsecutiveRateLimitsStopUntilRefreshWithoutDiscardingTheQueue() = runTest(dispatcher) {
        var blocked = true
        val vm = model(following = (10..12).map { friend.copy(id = it.toString()) }, intervalMs = 150L,
            recent = { if (blocked) throw SoundCloudStatusException(429) else setOf("10") })
        testScheduler.advanceUntilIdle()
        assertEquals(List(4) { 10L }, pages)
        assertTrue(vm.uiState.value.likedByTrack.isEmpty())
        blocked = false
        vm.refreshCatalog()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(10L, 11L, 12L), pages.drop(4))
        assertEquals(3, vm.uiState.value.likedBy("10").size)
    }

    @Test fun forbiddenMissingAndInvalidContinuationStopOnlyTheirOwnProfiles() {
        val vm = model(following = (10..13).map { friend.copy(id = it.toString()) }, likes = { id, cursor ->
            when {
                id == 10L -> throw SoundCloudStatusException(404)
                id == 11L -> throw SoundCloudStatusException(403)
                id == 12L -> SocialPage(setOf("10"), invalidContinuation = true)
                cursor == null -> SocialPage(setOf("10"), SocialCursor("offset", "more"))
                else -> SocialPage(setOf("11"))
            }
        })
        assertEquals(listOf(10L, 11L, 12L, 13L, 13L), pages)
        assertEquals(listOf("12", "13"), vm.uiState.value.likedBy("10").map { it.id })
        assertEquals("13", vm.uiState.value.likedBy("11").single().id)
    }

    @Test fun legacyPartialCacheJumpsOverKnownPagesEvenWithOneNewLike() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val tail = SocialCursor("offset", "2025-03-01T16:30:24.742Z,42")
        val file = folder.newFolder("social_v1_1").resolve("2.likes")
        DataOutputStream(file.outputStream()).use { out ->
            out.writeLong(-1L)
            out.writeBoolean(false)
            out.writeBoolean(true)
            out.writeUTF(tail.key)
            out.writeUTF(tail.value)
            out.writeInt(3)
            listOf(10L, 11L, 12L).forEach(out::writeLong)
        }
        val calls = mutableListOf<SocialCursor?>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                calls += cursor
                return if (cursor == null) SocialPage(linkedSetOf("13", "10"), SocialCursor("cursor", "skip"))
                else SocialPage(setOf("14"))
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner", artists = listOf(friend)))
        val session = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache,
            now = { 100L }, requestIntervalMs = 0L)
        session.refresh()
        assertEquals(listOf(null, tail), calls)
        val expected = ProfileLikes(setOf("13", "10", "11", "12", "14"), true, 100L)
        assertEquals(expected, cache.read("1", "2"))
        assertEquals(expected.trackIds, state.value.likedByTrack.keys)
        session.close()
    }

    @Test fun eachPageIsDurableBeforeNextReadAndSurvivesCancellation() = runTest(dispatcher) {
        val cache = FileSocialLikesCache(folder.root)
        val second = SocialCursor("offset", "second")
        val tail = SocialCursor("cursor", "tail")
        val gate = CompletableDeferred<SocialPage>()
        val calls = mutableListOf<SocialCursor?>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getTrackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
                calls += cursor
                return when (cursor) {
                    null -> SocialPage(setOf("10"), second)
                    second -> {
                        assertEquals(ProfileLikes(setOf("10"), false, 100L, second), cache.read("1", "2"))
                        SocialPage(setOf("11"), tail)
                    }
                    else -> gate.await()
                }
            }
        }
        val state = MutableStateFlow(SoundWaveUiState(accountId = "1", accountName = "Owner", artists = listOf(friend)))
        fun session() = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache,
            now = { 100L }, requestIntervalMs = 0L)
        val first = session()
        first.refresh()
        assertEquals(setOf("10", "11"), state.value.likedByTrack.keys)
        assertEquals(ProfileLikes(setOf("10", "11"), false, 100L, tail), cache.read("1", "2"))
        first.close()
        gate.complete(SocialPage(setOf("12")))
        val reopened = session()
        reopened.refresh()
        assertEquals(listOf(null, second, tail, tail), calls)
        assertEquals(ProfileLikes(setOf("10", "11", "12"), true, 100L), cache.read("1", "2"))
        reopened.close()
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
        val first = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, requestIntervalMs = 0L)
        first.refresh()
        assertEquals(setOf("10", "11"), state.value.likedByTrack.keys)
        assertFalse(cache.read("1", "2")!!.headComplete)
        first.close()
        state.value = state.value.copy(likedByTrack = emptyMap())
        val second = SocialLikesSession(this, repo, dispatcher, state, { true }, cache = cache, requestIntervalMs = 0L)
        second.refresh(sync = false)
        assertEquals(setOf("10", "11"), state.value.likedByTrack.keys)
        assertEquals(3, attempts.size)
        second.refresh()
        assertEquals(listOf(null, "page2", "tail", "tail"), attempts)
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
