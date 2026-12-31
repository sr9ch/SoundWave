package dev.soundwave.app.ui.state

import dev.soundwave.app.R
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.StreamUnavailableException
import dev.soundwave.app.data.playback.AudioPlayer
import dev.soundwave.app.data.playback.NoopAudioPlayer
import dev.soundwave.app.data.resolveMobileMediaUrl
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.EditableProfile
import dev.soundwave.app.domain.HomeCard
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.HomeLayout
import dev.soundwave.app.domain.HomeSection
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileFields
import dev.soundwave.app.domain.ProfilePosts
import dev.soundwave.app.domain.SearchResults
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.sc_ffi.FfiException

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackAndCatalogTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val demo = DemoCatalogRepository()
    private val player = RecordingPlayer()

    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun teardown() = Dispatchers.resetMain()

    private class RecordingPlayer : AudioPlayer by NoopAudioPlayer {
        override var listener: AudioPlayer.Listener? = null
        var media: String? = null
        var startAt = 0L
        var startedPlaying = false
        var resumes = 0
        var stops = 0
        override fun play(
            url: String,
            positionMs: Long,
            playWhenReady: Boolean,
            title: String?,
            artist: String?,
            artworkUrl: String?,
        ) {
            media = url
            startAt = positionMs
            startedPlaying = playWhenReady
        }
        override fun resume() { resumes++ }
        override fun beginTrackChange() {
            media = null
            listener?.onIsPlayingChanged(false)
        }
        override fun stop() {
            stops++
            beginTrackChange()
        }
    }

    private fun model(repository: CatalogRepository) =
        SoundWaveViewModel(repository, player, ioDispatcher = dispatcher)

    @Test fun queueActionsCannotMixClipsWithFullTracksThatWouldBeSilentlySkipped() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map { it.copy(isPreview = it.id == "t2") }
            override suspend fun getRelatedTracks(trackId: String) = emptyList<Track>()
            override suspend fun getPreviewUrl(trackId: String) = "clip-$trackId"
            override suspend fun getStreamUrl(trackId: String) = "full-$trackId"
        })
        vm.playTrack("t1", listOf("t3"))
        vm.addToQueueNext("t2")
        assertEquals(listOf("t3"), vm.uiState.value.queueTrackIds)
        vm.playTrack("t2", emptyList())
        vm.addToQueueLast("t3")
        assertTrue(vm.uiState.value.queueTrackIds.isEmpty())
        vm.skipPrevious()
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertTrue(vm.uiState.value.queueTrackIds.isEmpty())
    }

    @Test fun moveQueueByIdentityPreservesCurrentTrackAndIgnoresStaleDrops() {
        val vm = model(demo)
        vm.playTrack("t1", listOf("t1", "t2", "t3", "t4"))
        val before = vm.uiState.value
        vm.moveQueueItem("t2", "t4")
        assertEquals(listOf("t3", "t4", "t2"), vm.uiState.value.queueTrackIds)
        vm.moveQueueItem("t2", "t3")
        assertEquals(before.queueTrackIds, vm.uiState.value.queueTrackIds)
        vm.removeFromQueue("t3")
        vm.moveQueueItem("t3", "t4")
        vm.moveQueueItem("t2", "missing")
        vm.moveQueueItem("t1", "t2")
        assertEquals(listOf("t2", "t4"), vm.uiState.value.queueTrackIds)
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertEquals(before.historyTrackIds, vm.uiState.value.historyTrackIds)
        assertEquals(before.isPlaying, vm.uiState.value.isPlaying)
    }

    @Test fun menuAndCommentsTargetTheTappedRowWithoutStartingIt() {
        val vm = model(demo)
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.openTrackInfo("t3")
        assertEquals("t3", vm.uiState.value.trackInfoId)
        vm.openFeedComments("t3")
        assertEquals("t3", vm.uiState.value.commentsTrackId)
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t2", "t3"), vm.uiState.value.queueTrackIds)
        vm.dismissSheet()
        vm.openSheet(ActiveModalSheet.TRACK_INFO)
        assertEquals("t1", vm.uiState.value.trackInfoId)
        vm.dismissSheet()
        assertNull(vm.uiState.value.trackInfoId)
    }

    @Test fun discoverUsesOrderedPlayableHomeTracksAndNeverBorrowsAnotherFeed() {
        val state = model(demo).uiState.value
        val home = state.homeFeed.copy(
            sections = listOf(
                HomeSection("shortcuts", "", HomeLayout.SHORTCUTS, listOf(HomeCard.Song("t6"))),
                HomeSection("mix", "", HomeLayout.TRACKS, listOf(HomeCard.Song("t5"), HomeCard.Song("t1"))),
            ),
            trendingTrackIds = listOf("t2", "missing", "t5", "t3"),
            quickPickTrackIds = listOf("t4", "t1"),
        )
        val restricted = state.tracksById.getValue("t2").copy(restriction = TrackRestriction.POSSIBLE_REGION)
        assertEquals(listOf("t5", "t1", "t3", "t4"), state.copy(homeFeed = home,
            tracksById = state.tracksById + ("t2" to restricted)).discoverTrackIds)
        assertTrue(state.feedItems.isNotEmpty())
        assertTrue(state.copy(homeFeed = HomeFeedData(emptyList(), emptyList(), emptyList())).discoverTrackIds.isEmpty())
    }

    @Test fun playlistOnlyHomeSuppliesAnActualDiscoverMixWithoutChangingLibraryOrQueue() = runBlocking {
        val mix = demo.getPlaylists().first().copy(id = "mix", canEdit = false, isStation = false, isPartial = true)
        val tracks = demo.getAllTracks().take(2)
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = emptyList<Track>()
            override suspend fun getPlaylists() = emptyList<Playlist>()
            override suspend fun getHomeFeed() = HomeFeedData(emptyList(), emptyList(), emptyList(), sections = listOf(
                HomeSection("mix", "", HomeLayout.CAROUSEL, listOf(HomeCard.Collection(mix.id))),
            ), recommendedPlaylists = mapOf(mix.id to mix))
            override suspend fun getPlaylist(playlistId: String): Playlist {
                assertEquals(mix.id, playlistId)
                return mix.copy(tracks = tracks + tracks)
            }
        })
        val state = vm.uiState.value
        assertEquals(listOf("t1", "t2"), state.discoverTrackIds)
        assertEquals(mix.title, state.discoverMix?.title)
        assertTrue(state.playlists.isEmpty())
        assertTrue(state.queueTrackIds.isEmpty())
        assertNull(state.currentTrackId)
    }

    @Test fun discoverFollowTargetsTheCardNotThePlayerAndSkipsTheOwner() {
        val changes = mutableListOf<Pair<String, Boolean>>()
        val vm = model(object : CatalogRepository by demo {
            override val accountId = "42"
            override suspend fun restoreSession() = "demo"
            override suspend fun getAllTracks() = demo.getAllTracks().map {
                it.copy(artistId = if (it.id == "t3") "soundcloud:users:91" else "42")
            }
            override suspend fun setFollowing(artistId: String, following: Boolean): Boolean {
                changes += artistId to following
                return following
            }
        })
        vm.toggleDiscoverFollow("t1")
        vm.toggleDiscoverFollow("t3")
        val state = vm.uiState.value
        assertTrue(state.followTarget(state.tracksById.getValue("t3"))!!.isFollowing)
        vm.toggleDiscoverFollow("t3")
        assertEquals(listOf("91" to true, "91" to false), changes)
        assertEquals("t1", vm.uiState.value.currentTrackId)
    }

    @Test fun excerptsNeverReplaceTheQueueOrPersistAcrossTabsPlaybackAndLogout() {
        val stopped = mutableListOf<String>()
        val vm = SoundWaveViewModel(object : CatalogRepository by demo {
            override val accountId = "42"
            override suspend fun restoreSession() = "demo"
            override suspend fun getStreamUrl(trackId: String) = trackId
        }, player, ioDispatcher = dispatcher, playExcerpt = { url ->
            try { kotlinx.coroutines.awaitCancellation() } finally { stopped += url }
        })
        vm.playTrack("t1", listOf("t1", "t2"))
        vm.seekTo(5000L)
        val original = vm.uiState.value
        vm.toggleFeedPreview("t5")
        assertNull(vm.uiState.value.feedPreviewId)
        vm.selectTab(AppTab.FEED)
        vm.toggleFeedPreview("t5")
        val preview = vm.uiState.value
        assertEquals("t5", preview.feedPreviewId)
        assertFalse(preview.isPlaying)
        assertEquals(5000L, vm.playbackPositionMs.value)
        assertEquals(original.currentTrackId, preview.currentTrackId)
        assertEquals(original.queueTrackIds, preview.queueTrackIds)
        assertEquals(original.historyTrackIds, preview.historyTrackIds)
        vm.toggleFeedPreview("t5")
        assertNull(vm.uiState.value.feedPreviewId)
        vm.toggleFeedPreview("t2")
        vm.selectTab(AppTab.SEARCH)
        assertNull(vm.uiState.value.feedPreviewId)
        vm.selectTab(AppTab.FEED)
        vm.toggleFeedPreview("t1")
        vm.togglePlayPause()
        assertTrue(vm.uiState.value.isPlaying)
        assertNull(vm.uiState.value.feedPreviewId)
        vm.toggleFeedPreview("t2")
        vm.logout()
        assertNull(vm.uiState.value.feedPreviewId)
        assertEquals(listOf("t5", "t2", "t1", "t2"), stopped)
    }

    @Test fun previewFailuresAndCancelledResolutionLeaveNoStaleSound() {
        val gate = CompletableDeferred<String>()
        val urls = mutableListOf<String>()
        val vm = SoundWaveViewModel(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String): String {
                if (trackId == "t1") throw IOException("private URL")
                return withContext(NonCancellable) { gate.await() }
            }
        }, player, ioDispatcher = dispatcher, playExcerpt = { urls += it })
        vm.selectTab(AppTab.FEED)
        vm.toggleFeedPreview("t1")
        assertNull(vm.uiState.value.feedPreviewId)
        assertEquals(UiMessage(R.string.notice_preview_failed), vm.uiState.value.snackbarMessage)
        vm.toggleFeedPreview("t2")
        vm.toggleFeedPreview(null)
        gate.complete("late")
        assertTrue(urls.isEmpty())
        assertNull(vm.uiState.value.feedPreviewId)
    }

    @Test fun feedCommentsUseTheDisplayedTrackWithoutStartingItOrReusingAPlayerTimestamp() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.playTrack("t1", listOf("t1", "t2"))
        vm.seekTo(12000L)
        val queue = vm.uiState.value.queueTrackIds
        vm.openFeedComments("t5")
        vm.editCommentDraft("track five")
        assertEquals("track five", vm.uiState.value.commentDrafts["t5"])
        vm.postTimedComment("track five")
        val posted = vm.uiState.value.currentComments.single { it.body == "track five" }
        assertEquals("t5", posted.trackId)
        assertEquals(0L, posted.timestampMs)
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertEquals(queue, vm.uiState.value.queueTrackIds)
        assertEquals(12000L, vm.playbackPositionMs.value)
        vm.dismissSheet()
        assertEquals("t1", vm.uiState.value.commentsTrackId)
    }

    @Test fun editorOnlyChangesVisibleFieldsAndPreservesUneditedWhitespace() {
        val owner = ProfileFields("User", " original bio ", "Paris", "FR", "First", "Last")
        assertEquals(owner, owner.applyEdits(owner))
        assertEquals(owner.copy(city = "Amsterdam", countryCode = "NL"),
            owner.applyEdits(ProfileFields("User", owner.description, " Amsterdam ", "NL")))
        assertTrue(owner.copy(username = "a".repeat(50), city = "b".repeat(35)).valid)
        assertFalse(owner.copy(username = "a".repeat(51)).valid)
        assertFalse(owner.copy(city = "a".repeat(36)).valid)
    }

    @Test fun feedMatchesReposterToAnAlreadyLoadedArtist() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getFollowingFeed() = listOf(
                demo.getFollowingFeed().first().copy(repostedBy = "Репост", reposterId = "33"),
            )
            override suspend fun getArtists() = listOf(demo.getArtists().first().copy(id = "33", name = "Artist", avatarUrl = "actor"))
        })
        assertEquals("Artist", vm.uiState.value.feedItems.single().repostedBy)
        assertEquals("actor", vm.uiState.value.feedItems.single().reposterAvatarUrl)
    }

    @Test fun searchAndDownloadErrorsDoNotExposeResponsesOrSignedUrls() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun search(query: String): SearchResults = throw FfiException.Api(429u, "private response")
            override suspend fun downloadTrack(trackId: String): String = throw IOException("private URL")
        })
        vm.submitSearch("example")
        assertEquals(UiMessage(R.string.notice_http, 429), vm.uiState.value.searchError)
        assertFalse(vm.uiState.value.snackbarMessage.toString().contains("private"))
        vm.downloadTrack("t1")
        assertFalse(vm.uiState.value.snackbarMessage.toString().contains("private"))
    }

    @Test fun accountRepostsApplyToNewSearchResultsAndRefreshDoesNotUndoUnrepost() {
        val edits = mutableListOf<Boolean>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getRepostedTrackIds() = setOf("external")
            override suspend fun search(query: String) = SearchResults(
                listOf(demo.getAllTracks().first().copy(id = "external", isReposted = false)),
                emptyList(), emptyList(),
            )
            override suspend fun setReposted(trackId: String, reposted: Boolean): Boolean {
                edits += reposted
                return reposted
            }
        })
        vm.submitSearch("external")
        assertTrue(vm.uiState.value.tracksById.getValue("external").isReposted)
        vm.toggleRepost("external")
        vm.refreshCatalog()
        assertEquals(listOf(false), edits)
        assertFalse(vm.uiState.value.tracksById.getValue("external").isReposted)
    }

    @Test fun genreChartUsesServerOrderAndLateResponsesCannotChangeTheSelection() {
        val hipHop = ChartGenre("hip-hop", "Hip Hop")
        val house = ChartGenre("house", "House")
        val pop = ChartGenre("pop", "Pop")
        val firstRequest = CompletableDeferred<List<Track>>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getTrending(genre: ChartGenre): List<Track> {
                val sample = demo.getAllTracks().first()
                return when (genre) {
                    hipHop -> firstRequest.await()
                    house -> listOf("new", "second", "new").map { sample.copy(id = it, genre = "custom") }
                    else -> error("offline")
                }
            }
        })
        val home = vm.uiState.value.homeFeed
        vm.selectChartGenre(hipHop)
        assertEquals(GenreChart(hipHop), vm.uiState.value.genreChart)
        vm.selectChartGenre(house)
        firstRequest.complete(emptyList())
        assertEquals(GenreChart(house, listOf("new", "second")), vm.uiState.value.genreChart)
        assertEquals("custom", vm.uiState.value.tracksById["new"]?.genre)
        vm.selectChartGenre(pop)
        assertEquals(GenreChart(pop, emptyList()), vm.uiState.value.genreChart)
        vm.selectChartGenre(null)
        assertNull(vm.uiState.value.genreChart)
        assertEquals(home, vm.uiState.value.homeFeed)
    }

    @Test fun chartKeepsProtectedPositionButPlaybackSkipsIt() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getTrending(genre: ChartGenre): List<Track> {
                val sample = demo.getAllTracks().first()
                return listOf(sample.copy(id = "one"), sample.copy(id = "two", restriction = TrackRestriction.UNSUPPORTED),
                    sample.copy(id = "three"))
            }
        })
        vm.selectChartGenre(ChartGenre("hip-hop", "Hip Hop"))
        val ids = vm.uiState.value.genreChart!!.trackIds!!
        assertEquals(listOf("one", "two", "three"), ids)
        vm.playTrack("one", ids)
        assertEquals(listOf("three"), vm.uiState.value.queueTrackIds)
    }

    @Test fun libraryLoadsWithoutHomeAndKeepsPlaylistsOnRefreshFailure() {
        val home = CompletableDeferred<List<Track>>()
        var fail = false
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = home.await()
            override suspend fun getPlaylists() = if (fail) error("offline") else demo.getPlaylists()
        })
        val loaded = vm.uiState.value.playlists
        assertTrue(loaded.isNotEmpty())
        assertEquals(PlaylistLibraryState.READY, vm.uiState.value.playlistLibraryState)
        fail = true
        vm.refreshCatalog()
        assertEquals(PlaylistLibraryState.FAILED, vm.uiState.value.playlistLibraryState)
        assertEquals(loaded, vm.uiState.value.playlists)
        fail = false
        vm.refreshCatalog()
        assertEquals(PlaylistLibraryState.READY, vm.uiState.value.playlistLibraryState)
        home.complete(emptyList())
    }

    @Test fun playlistErrorsAreActionableAndClearedOnRetry() {
        var failure: Exception? = SoundCloudStatusException(401)
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = failure?.let { throw it } ?: demo.getPlaylists()
        })
        assertEquals(PlaylistLibraryState.UNAUTHORIZED, vm.uiState.value.playlistLibraryState)
        failure = SoundCloudStatusException(429)
        vm.refreshCatalog()
        assertEquals(PlaylistLibraryState.RATE_LIMITED, vm.uiState.value.playlistLibraryState)
        failure = java.io.IOException("private URL")
        vm.refreshCatalog()
        assertEquals(PlaylistLibraryState.NETWORK_ERROR, vm.uiState.value.playlistLibraryState)
        assertEquals(R.string.playlists_network, vm.uiState.value.playlistLibraryState.errorMessage)
        failure = null
        vm.refreshCatalog()
        assertNull(vm.uiState.value.playlistLibraryState.errorMessage)
        assertEquals(PlaylistLibraryState.READY, vm.uiState.value.playlistLibraryState)
    }

    @Test fun savedPlaylistRemainsReadOnlyAfterLoadingTracks() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = listOf(
                demo.getPlaylists().first().copy(canEdit = false, isPartial = true, isPersonalized = true, artworkUrl = "cover"),
            )
            override suspend fun getPlaylist(playlistId: String) =
                demo.getPlaylists().first().copy(isPartial = false, artworkUrl = null)
        })
        vm.openPlaylist(vm.uiState.value.playlists.single().id)
        val loaded = vm.uiState.value.playlists.single()
        assertFalse(loaded.isPartial)
        assertFalse(loaded.canEdit)
        assertTrue(loaded.isPersonalized)
        assertEquals("cover", loaded.artworkUrl)
    }

    @Test fun ownProfileShowsOnlyAuthoredLibrarySetsInOrderEvenWhenPublicPageIsEmpty() = runBlocking {
        val set = demo.getPlaylists().first().copy(isStation = false, isPersonalized = false)
        val publicReads = mutableListOf<String>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getCurrentArtist() = demo.getArtists().first().copy(id = "42")
            override suspend fun getPlaylists() = listOf(
                set.copy(id = "8", isPartial = true), set.copy(id = "6", canEdit = false),
                set.copy(id = "radio", isStation = true), set.copy(id = "mix", isPersonalized = true),
                set.copy(id = "3"),
            )
            override suspend fun getPlaylist(playlistId: String) = set.copy(id = playlistId, isPartial = false)
            override suspend fun getArtistPlaylists(artistId: String): List<Playlist> {
                publicReads += artistId
                return if (artistId == "42") emptyList() else listOf(set.copy(id = "public"))
            }
        })
        vm.openMyProfile()
        assertEquals(listOf("8", "3"), vm.uiState.value.artistPlaylists.map { it.id })
        vm.openPlaylist("8")
        assertEquals("8", vm.uiState.value.selectedPlaylistId)
        assertFalse(vm.uiState.value.artistPlaylists.first().isPartial)
        vm.closePlaylist()
        vm.openArtist("other")
        assertEquals(listOf("public"), vm.uiState.value.artistPlaylists.map { it.id })
        vm.openArtist("42")
        assertEquals(listOf("8", "3"), vm.uiState.value.artistPlaylists.map { it.id })
        assertEquals(listOf("other"), publicReads)
    }

    @Test fun openProfileReflectsLateLibraryAndKeepsItThroughNetworkErrorsUntilLogout() = runBlocking {
        val library = CompletableDeferred<List<Playlist>>()
        var offline = false
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getCurrentArtist() = demo.getArtists().first().copy(id = "42")
            override suspend fun getPlaylists() = if (offline) throw IOException() else library.await()
        })
        vm.openMyProfile()
        assertEquals(PlaylistLibraryState.LOADING, vm.uiState.value.playlistLibraryState)
        val mine = demo.getPlaylists().first().copy(id = "1", isStation = false, isPersonalized = false)
        library.complete(listOf(mine))
        assertEquals(listOf(mine), vm.uiState.value.artistPlaylists)
        offline = true
        vm.refreshCatalog()
        assertEquals(PlaylistLibraryState.NETWORK_ERROR, vm.uiState.value.playlistLibraryState)
        assertEquals(listOf(mine), vm.uiState.value.artistPlaylists)
        vm.logout()
        assertTrue(vm.uiState.value.artistPlaylists.isEmpty())
    }

    @Test fun profilePlaybackUsesOnlyPlayablePostsAndTracksConfirmedRepostChanges() = runBlocking {
        val track = demo.getAllTracks().first()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getCurrentArtist() = demo.getArtists().first().copy(id = "42", country = "France")
            override suspend fun getArtistProfile(artistId: String) = demo.getArtists().first().copy(id = artistId, city = "Paris")
            override suspend fun getProfilePosts() = ProfilePosts(
                listOf(track.copy(id = "clip", isPreview = true), track.copy(id = "blocked", restriction = TrackRestriction.REGION)),
                listOf(track.copy(id = "first"), track.copy(id = "second")),
            )
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.openMyProfile()
        val state = vm.uiState.value
        assertEquals("France", state.selectedArtist?.country)
        assertEquals("Paris", state.selectedArtist?.city)
        assertTrue(state.tracksById.getValue("second").isReposted)
        if (state.autoplayRadio) vm.toggleAutoplayRadio()
        vm.playProfile(false)
        assertEquals("first", vm.uiState.value.currentTrackId)
        assertEquals(listOf("second"), vm.uiState.value.queueTrackIds)
        vm.toggleRepost("first")
        assertEquals(listOf("second"), vm.uiState.value.profileRepostIds)
        vm.toggleRepost("first")
        assertEquals(listOf("first", "second"), vm.uiState.value.profileRepostIds)
        vm.logout()
        assertTrue(vm.uiState.value.profileRepostIds.isEmpty())
    }

    @Test fun profileFallsBackToHydratedOwnPlaylistWithoutQueueingSavedPlaylists() = runBlocking {
        val set = demo.getPlaylists().first().copy(isStation = false, isPersonalized = false)
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getCurrentArtist() = demo.getArtists().first().copy(id = "42")
            override suspend fun getPlaylists() = listOf(set.copy(id = "saved", canEdit = false), set.copy(id = "mine", isPartial = true))
            override suspend fun getPlaylist(playlistId: String): Playlist {
                assertEquals("mine", playlistId)
                return set.copy(id = playlistId, tracks = demo.getAllTracks().drop(2).take(3), isPartial = false)
            }
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.openMyProfile()
        vm.playProfile(false)
        assertEquals("t3", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t4", "t5"), vm.uiState.value.queueTrackIds)
    }

    @Test fun profileWithoutAnAvatarKeepsTheTrackArtistPhoto() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = listOf(
                demo.getAllTracks().first().copy(artistId = "artist", artistAvatarUrl = "photo"),
            )
            override suspend fun getArtistProfile(artistId: String) =
                demo.getArtists().first().copy(id = artistId, avatarUrl = null)
        })
        vm.openArtist("artist")
        assertEquals("photo", vm.uiState.value.selectedArtist?.avatarUrl)
    }

    @Test fun explicitExcerptsUseSeparatePlaybackAndNeverDownloadAsFullTracks() {
        var downloads = 0
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = listOf(
                demo.getPlaylists().first().copy(
                    id = "preview-album",
                    tracks = demo.getAllTracks().take(2).map { it.copy(isPreview = true, durationMs = 30_000L) },
                    isPartial = false,
                ),
            )
            override suspend fun getPreviewUrl(trackId: String) = "clip-$trackId"
            override suspend fun getStreamUrl(trackId: String) = "full-$trackId"
            override suspend fun downloadTrack(trackId: String): String? { downloads++; return null }
        })
        vm.playPlaylist("preview-album")
        val rows = vm.uiState.value.playlists.single().tracks
        assertEquals("clip-${rows.first().id}", player.media)
        assertEquals(listOf(rows.last().id), vm.uiState.value.queueTrackIds)
        player.listener!!.onProgress(500L, 15_000L)
        assertEquals(15_000L, vm.uiState.value.currentTrack?.durationMs)
        vm.seekTo(25_000L)
        assertEquals(15_000L, vm.playbackPositionMs.value)
        vm.seekToFraction(Float.NaN)
        assertEquals(15_000L, vm.playbackPositionMs.value)
        vm.downloadTrack(rows.first().id)
        assertEquals(0, downloads)
        vm.skipNext()
        assertEquals("clip-${rows.last().id}", player.media)
    }

    @Test fun mixedPlaylistSkipsExcerptsForPlayAll() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = listOf(
                demo.getPlaylists().first().copy(
                    id = "mixed",
                    tracks = demo.getAllTracks().take(3).mapIndexed { i, t -> t.copy(isPreview = i != 1) },
                    isPartial = false,
                ),
            )
            override suspend fun getStreamUrl(trackId: String) = "full-$trackId"
        })
        if (vm.uiState.value.autoplayRadio) vm.toggleAutoplayRadio()
        vm.playPlaylist("mixed")
        val full = vm.uiState.value.playlists.single().tracks[1]
        assertEquals("full-${full.id}", player.media)
        assertTrue(vm.uiState.value.queueTrackIds.isEmpty())
    }

    @Test fun playbackFailuresOnlyReportRegionWhenConfirmedByTheProvider() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String): String = when (trackId) {
                "t1" -> throw StreamUnavailableException(TrackRestriction.REGION)
                "t2" -> throw SoundCloudStatusException(403)
                else -> throw java.io.IOException()
            }
        })
        vm.playTrack("t1")
        assertEquals(UiMessage(TrackRestriction.REGION.playbackMessageRes), vm.uiState.value.snackbarMessage)
        vm.playTrack("t2")
        assertEquals(UiMessage(R.string.notice_play_denied), vm.uiState.value.snackbarMessage)
        vm.playTrack("t3")
        assertEquals(UiMessage(R.string.notice_retry_connection), vm.uiState.value.snackbarMessage)
        assertFalse(vm.uiState.value.isPlaying)
        assertNull(player.media)
    }

    @Test fun accountLinkCanRefreshStaleGuestAccessButPublicSearchCannot() {
        val link = "https://soundcloud.com/test/t2"
        val repository = object : CatalogRepository by demo {
            override suspend fun search(query: String): SearchResults {
                val track = demo.getAllTracks().first { it.id == "t2" }.copy(
                    restriction = if (query == "guest") TrackRestriction.BLOCKED else null,
                    permalinkUrl = link,
                )
                return SearchResults(listOf(track), emptyList(), emptyList(), accountTrackAccess = query == link)
            }
            override suspend fun getStreamUrl(trackId: String) = trackId
        }
        val vm = model(repository)
        vm.submitSearch("guest")
        vm.submitSearch("public")
        assertEquals(TrackRestriction.BLOCKED, vm.uiState.value.tracksById.getValue("t2").restriction)
        vm.submitSearch(link)
        assertTrue(vm.uiState.value.tracksById.getValue("t2").isAvailable)
        vm.playTrack("t2")
        assertEquals("t2", player.media)
    }

    @Test fun playbackBlockedByTheServerStaysInSoundWave() {
        for (restriction in listOf(TrackRestriction.UNSUPPORTED, TrackRestriction.REGION, TrackRestriction.POSSIBLE_REGION)) {
            val vm = model(object : CatalogRepository by demo {
                override suspend fun getAllTracks() = demo.getAllTracks().map {
                    it.copy(permalinkUrl = "https://soundcloud.com/test/${it.id}")
                }
                override suspend fun getStreamUrl(trackId: String): String = throw StreamUnavailableException(restriction)
            })
            vm.playTrack("t1", listOf("t1", "t2"))
            assertFalse(vm.uiState.value.isPlaying)
            assertEquals(UiMessage(restriction.playbackMessageRes), vm.uiState.value.snackbarMessage)
            assertNull(vm.uiState.value.snackbarTrackUrl)
            assertNull(player.media)
            assertEquals(listOf("t2"), vm.uiState.value.queueTrackIds)
        }
    }

    @Test fun unavailablePermalinkCannotInterruptMusicOrReenterTheQueue() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map {
                if (it.id == "t2") it.copy(restriction = TrackRestriction.UNSUPPORTED,
                    permalinkUrl = "https://soundcloud.com/test/t2") else it
            }
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        if (vm.uiState.value.autoplayRadio) vm.toggleAutoplayRadio()
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.playTrack("t2")
        vm.addToQueueNext("t2")
        assertEquals("t1", player.media)
        assertEquals(listOf("t3"), vm.uiState.value.queueTrackIds)
        assertNull(vm.uiState.value.snackbarTrackUrl)
        vm.skipNext()
        assertEquals("t3", player.media)
        assertTrue(player.startedPlaying)
    }

    @Test fun nextAndNaturalEndSkipOnlyConfirmedUnavailableTracksWithoutAddingThemToHistory() {
        for (naturalEnd in listOf(false, true)) {
            val vm = model(object : CatalogRepository by demo {
                override suspend fun getStreamUrl(trackId: String): String = when (trackId) {
                    "t2" -> throw StreamUnavailableException(TrackRestriction.POSSIBLE_REGION)
                    "t3" -> throw StreamUnavailableException(TrackRestriction.REGION)
                    else -> trackId
                }
            })
            if (vm.uiState.value.autoplayRadio) vm.toggleAutoplayRadio()
            vm.playTrack("t1", listOf("t1", "t2", "t3", "t4", "t5"))
            if (naturalEnd) player.listener!!.onEnded() else vm.skipNext()
            assertEquals("t4", player.media)
            assertTrue(player.startedPlaying)
            assertEquals("t4", vm.uiState.value.currentTrackId)
            assertEquals(listOf("t4", "t1"), vm.uiState.value.historyTrackIds)
            assertEquals(listOf("t5"), vm.uiState.value.queueTrackIds)
            vm.skipPrevious()
            assertEquals("t1", player.media)
        }
    }

    @Test fun repeatAllDoesNotRecycleRejectedTracksOrLoopWhenEveryStreamFails() {
        val attempts = mutableListOf<String>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String): String {
                attempts += trackId
                if (attempts.size > 1) throw StreamUnavailableException(TrackRestriction.UNSUPPORTED)
                return trackId
            }
        })
        vm.cycleRepeatMode()
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.skipNext()
        assertEquals(listOf("t1", "t2", "t3", "t1"), attempts)
        assertFalse(vm.uiState.value.isPlaying)
        assertTrue(vm.uiState.value.queueTrackIds.isEmpty())
        assertEquals(UiMessage(R.string.restriction_unsupported), vm.uiState.value.snackbarMessage)
    }

    @Test fun missingSourceRetriesOneAlternateAtTheSamePositionThenContinuesTheQueue() {
        val attempts = mutableListOf<String>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = "https://cdn/$trackId"
            override suspend fun getAlternateStreamUrl(trackId: String, failedUrl: String, isPreview: Boolean): String {
                assertFalse(isPreview)
                attempts += failedUrl
                return "https://alternate/$trackId"
            }
        })
        if (vm.uiState.value.autoplayRadio) vm.toggleAutoplayRadio()
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.skipNext()
        player.listener!!.onProgress(1_234L, 10_000L)
        player.listener!!.onSourceUnavailable("404")
        assertEquals("https://alternate/t2", player.media)
        assertEquals(1_234L, player.startAt)
        assertTrue(player.startedPlaying)
        player.listener!!.onSourceUnavailable("410")
        assertEquals(listOf("https://cdn/t2"), attempts)
        assertEquals("https://cdn/t3", player.media)
        assertEquals(0L, player.startAt)
        assertEquals(listOf("t3", "t1"), vm.uiState.value.historyTrackIds)
        assertTrue(vm.uiState.value.isPlaying)
    }

    @Test fun pausedOrReplacedTrackCannotRestartWhenItsAlternateArrives() {
        for (pause in listOf(true, false)) {
            val pending = CompletableDeferred<String>()
            val vm = model(object : CatalogRepository by demo {
                override suspend fun getStreamUrl(trackId: String) = "https://cdn/$trackId"
                override suspend fun getAlternateStreamUrl(trackId: String, failedUrl: String, isPreview: Boolean) = pending.await()
            })
            vm.playTrack("t1", listOf("t1", "t2", "t3"))
            vm.skipNext()
            player.listener!!.onSourceUnavailable("404")
            assertNull(player.media)
            if (pause) vm.togglePlayPause() else vm.skipNext()
            pending.complete("https://alternate/t2")
            assertEquals(if (pause) null else "https://cdn/t3", player.media)
            assertEquals(!pause, vm.uiState.value.isPlaying)
            assertEquals(if (pause) "t2" else "t3", vm.uiState.value.currentTrackId)
        }
    }

    @Test fun manualPauseHasPriorityOverDelayedEnd() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.togglePlayPause()
        player.listener!!.onEnded()
        assertFalse(vm.uiState.value.isPlaying)
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t2", "t3"), vm.uiState.value.queueTrackIds)
    }

    @Test fun missingUrlsAdvanceOnlyInAnExistingQueueAndAccessFailuresStop() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String): String? = when (trackId) {
                "t2" -> throw SoundCloudStatusException(410)
                "t3" -> throw SoundCloudStatusException(404)
                else -> "https://cdn/$trackId"
            }
            override suspend fun getAlternateStreamUrl(trackId: String, failedUrl: String, isPreview: Boolean): String? =
                throw SoundCloudStatusException(403)
        })
        if (vm.uiState.value.autoplayRadio) vm.toggleAutoplayRadio()
        vm.playTrack("t2", listOf("t2", "t3", "t4"))
        assertEquals("t2", vm.uiState.value.currentTrackId)
        assertFalse(vm.uiState.value.isPlaying)
        vm.playTrack("t1", listOf("t1", "t2", "t3", "t4", "t5"))
        vm.skipNext()
        assertEquals("https://cdn/t4", player.media)
        player.listener!!.onSourceUnavailable("missing")
        assertFalse(vm.uiState.value.isPlaying)
        assertEquals("t4", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t5"), vm.uiState.value.queueTrackIds)
    }

    @Test fun transientFailuresDoNotConsumeTheRestOfTheQueue() {
        for (error in listOf(java.io.IOException(), SoundCloudStatusException(401), SoundCloudStatusException(429))) {
            val vm = model(object : CatalogRepository by demo {
                override suspend fun getStreamUrl(trackId: String) = if (trackId == "t2") throw error else trackId
            })
            vm.playTrack("t1", listOf("t1", "t2", "t3"))
            vm.skipNext()
            assertEquals("t2", vm.uiState.value.currentTrackId)
            assertEquals(listOf("t3"), vm.uiState.value.queueTrackIds)
            assertFalse(vm.uiState.value.isPlaying)
        }
    }

    @Test fun historyKeepsFullTrackQueuesSeparateFromPreviews() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map { it.copy(isPreview = it.id == "t2") }
            override suspend fun getRelatedTracks(trackId: String) = emptyList<Track>()
            override suspend fun getStreamUrl(trackId: String) = "full-$trackId"
        })
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        assertEquals(listOf("t3"), vm.uiState.value.queueTrackIds)
    }

    @Test fun previewRetriesMissingFormatsButStopsOnDeniedAccessOrRateLimit() = runBlocking {
        val paths = listOf("progressive", "hls")
        for (error in listOf(SoundCloudStatusException(404), SoundCloudStatusException(410), java.io.IOException())) {
            val result = resolveMobileMediaUrl(paths) { if (it == "progressive") throw error else "clip" }
            assertEquals("clip", result)
        }
        for (status in listOf(401, 403, 429)) {
            val attempts = mutableListOf<String>()
            val failure = runCatching {
                resolveMobileMediaUrl(paths) { attempts.add(it); throw SoundCloudStatusException(status) }
            }.exceptionOrNull()
            assertEquals(status, (failure as SoundCloudStatusException).status)
            assertEquals(listOf("progressive"), attempts)
        }
    }

    @Test fun changingTracksStopsOldAudioAndHonorsSeekWhileResolving() {
        val gate = CompletableDeferred<String?>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = if (trackId == "t2") gate.await() else trackId
        })
        vm.playTrack("t1")
        assertEquals("t1", player.media)
        vm.playTrack("t2")
        assertNull(player.media)
        assertTrue(vm.uiState.value.isPlaying)
        vm.seekTo(12_000)
        player.listener!!.onProgress(90_000, 100_000)
        player.listener!!.onEnded()
        gate.complete("t2")
        assertEquals("t2", player.media)
        assertEquals(12_000L, player.startAt)
        assertEquals(12_000L, vm.playbackPositionMs.value)
    }

    @Test fun pauseDuringSkipDiscardsTheOldItemAndCancelsTheNewOne() {
        val gate = CompletableDeferred<String>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = if (trackId == "t2") gate.await() else trackId
        })
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.skipNext()
        assertEquals(0, player.stops)
        assertTrue(vm.uiState.value.isPlaying)
        vm.togglePlayPause()
        gate.complete("t2")
        assertEquals(1, player.stops)
        assertFalse(vm.uiState.value.isPlaying)
        assertNull(player.media)
        vm.togglePlayPause()
        assertEquals("t2", player.media)
        assertTrue(player.startedPlaying)
    }

    @Test fun failedSwitchAndPlaybackErrorNeverResumePreviousMedia() {
        var attempts = 0
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String): String? =
                if (trackId == "t2" && ++attempts == 1) null else trackId
        })
        vm.playTrack("t1")
        vm.playTrack("t2")
        assertEquals(1, player.stops)
        assertNull(player.media)
        assertFalse(vm.uiState.value.isPlaying)
        vm.togglePlayPause()
        assertEquals("t2", player.media)
        player.listener!!.onError("test")
        vm.togglePlayPause()
        assertEquals(3, attempts)
        assertEquals(0, player.resumes)
    }

    @Test fun emptyQueueStopsPlaybackAndRepeatAllLoopsSingleTrack() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.toggleAutoplayRadio()
        vm.playTrack("t1", emptyList())
        vm.cycleRepeatMode()
        player.listener!!.onEnded()
        assertTrue(vm.uiState.value.isPlaying)
        assertEquals("t1", vm.uiState.value.currentTrackId)
        vm.cycleRepeatMode()
        vm.cycleRepeatMode()
        vm.skipNext()
        assertNull(player.media)
        assertFalse(vm.uiState.value.isPlaying)
        assertEquals(0L, vm.playbackPositionMs.value)
    }

    @Test fun lateRadioCannotUndoPauseOrManualSelection() {
        for (pause in listOf(true, false)) {
            val gate = CompletableDeferred<List<Track>>()
            val vm = model(object : CatalogRepository by demo {
                override suspend fun getRelatedTracks(trackId: String) = gate.await()
                override suspend fun getStreamUrl(trackId: String) = trackId
            })
            vm.playTrack("t1", emptyList())
            vm.skipNext()
            if (pause) vm.togglePlayPause() else vm.playTrack("t3", listOf("t4", "t5"))
            gate.complete(listOf(vm.uiState.value.tracksById.getValue("t2")))
            assertEquals(if (pause) "t1" else "t3", vm.uiState.value.currentTrackId)
            assertEquals(!pause, vm.uiState.value.isPlaying)
            assertEquals(if (pause) null else "t3", player.media)
        }
    }

    @Test fun refreshPreservesPausedSearchTrackAndExplicitQueueIncludingEmptyQueue() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = trackId
            override suspend fun search(query: String): SearchResults {
                val hit = demo.getAllTracks().first().copy(id = "external")
                return SearchResults(listOf(hit, hit), emptyList(), emptyList())
            }
        })
        vm.submitSearch("test")
        assertEquals(listOf("external"), vm.uiState.value.remoteSearchTrackIds)
        vm.playTrack("external", listOf("missing", "t2", "t3"))
        vm.togglePlayPause()
        vm.refreshCatalog()
        assertEquals("external", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t2", "t3"), vm.uiState.value.queueTrackIds)
        vm.clearQueue()
        vm.refreshCatalog()
        assertTrue(vm.uiState.value.queueTrackIds.isEmpty())
    }

    @Test fun delayedCatalogCannotOverwriteFreshSnapshot() {
        val gate = CompletableDeferred<List<Track>>()
        var calls = 0
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = if (++calls == 1) gate.await() else demo.getAllTracks()
        })
        vm.refreshCatalog()
        gate.complete(emptyList())
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertFalse(vm.uiState.value.isRefreshing)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test fun accountHomeOpensAndHydratesUnsavedMixWithoutChangingLibraryOrQueueSource() {
        val id = "soundcloud:system-playlists:mix:1"
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = emptyList<Playlist>()
            override suspend fun getHomeFeed(): HomeFeedData {
                val mix = demo.getPlaylists().first().copy(id = id, isPartial = true, canEdit = false, tracks = emptyList())
                return HomeFeedData(emptyList(), emptyList(), listOf("t1", "t2"), sections = listOf(
                    HomeSection("charts", "", HomeLayout.TRENDING, listOf(HomeCard.Song("t1"), HomeCard.Song("t2"))),
                    HomeSection("social", "", HomeLayout.TRACKS, listOf(HomeCard.Song("t4"), HomeCard.Song("t5"))),
                    HomeSection("mix", "", HomeLayout.CAROUSEL, listOf(HomeCard.Collection(id))),
                ), recommendedPlaylists = mapOf(id to mix))
            }
            override suspend fun getPlaylist(playlistId: String): Playlist {
                val tracks = demo.getAllTracks().take(2)
                return demo.getPlaylists().first().copy(id = playlistId, tracks = tracks, trackIds = tracks.map { it.id })
            }
        })
        assertEquals("t4", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t5"), vm.uiState.value.queueTrackIds)
        vm.openPlaylist(id)
        val state = vm.uiState.value
        assertEquals(id, state.selectedPlaylistId)
        assertTrue(state.playlists.isEmpty())
        val full = state.findPlaylist(id)!!
        assertFalse(full.canEdit)
        assertEquals(2, full.tracks.size)
        vm.playPlaylist(id)
        assertEquals(full.trackIds.first(), vm.uiState.value.currentTrackId)
        assertEquals(full.trackIds.drop(1), vm.uiState.value.queueTrackIds)
    }

    @Test fun stationOutsideLibraryOpensAndPlays() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = emptyList<dev.soundwave.app.domain.Playlist>()
        })
        val station = vm.uiState.value.homeFeed.stations.first()
        vm.openPlaylist(station.id)
        assertEquals(station.id, vm.uiState.value.selectedPlaylistId)
        vm.playPlaylist(station.id)
        assertEquals(station.trackIds.first(), vm.uiState.value.currentTrackId)
    }

    @Test fun commentPageKeepsConcurrentPostAndTotalCount() {
        val gate = CompletableDeferred<List<TimedComment>>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getCommentsForTrack(trackId: String) = gate.await()
        })
        val before = vm.uiState.value.currentTrack!!.commentsCount
        vm.postTimedComment("new comment")
        gate.complete(emptyList())
        assertEquals("new comment", vm.uiState.value.currentComments.single().body)
        assertEquals(before + 1, vm.uiState.value.currentTrack!!.commentsCount)
    }

    @Test fun failedCommentLeavesExistingTotalUnchanged() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun postComment(trackId: String, body: String, timestampMs: Long) = null
        })
        val before = vm.uiState.value
        vm.postTimedComment("rejected")
        assertEquals(before.currentComments, vm.uiState.value.currentComments)
        assertEquals(before.currentTrack!!.commentsCount, vm.uiState.value.currentTrack!!.commentsCount)
        assertEquals("rejected", vm.uiState.value.commentDrafts["t1"])
    }

    @Test fun commentInFirstPageAndPostResponseCountsOnceAndKeepsNewDraft() = runBlocking {
        val page = CompletableDeferred<List<TimedComment>>()
        val posted = CompletableDeferred<TimedComment>()
        var sends = 0
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map { it.copy(commentsCount = 0) }
            override suspend fun getCommentsForTrack(trackId: String) = page.await()
            override suspend fun postComment(trackId: String, body: String, timestampMs: Long): TimedComment {
                sends++
                return posted.await()
            }
        })
        val row = demo.postComment("t1", "first", 0L)
        vm.postTimedComment("first")
        vm.postTimedComment("first")
        assertEquals(1, sends)
        assertTrue("t1" in vm.uiState.value.sendingComments)
        vm.editCommentDraft("second")
        page.complete(listOf(row))
        posted.complete(row)
        assertEquals(listOf(row), vm.uiState.value.currentComments)
        assertEquals(1, vm.uiState.value.currentTrack!!.commentsCount)
        assertEquals("second", vm.uiState.value.commentDrafts["t1"])
        assertTrue(vm.uiState.value.sendingComments.isEmpty())
    }

    @Test fun failedWritesKeepDraftRepostAndPlaylistWithoutReportingSuccess() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun postComment(trackId: String, body: String, timestampMs: Long): TimedComment =
                throw SoundCloudStatusException(429)
            override suspend fun setReposted(trackId: String, reposted: Boolean) = !reposted
            override suspend fun createPlaylist(title: String): Playlist = throw SoundCloudStatusException(403)
            override suspend fun addTrackToPlaylist(playlistId: String, trackId: String): Boolean =
                throw IOException("private URL")
        })
        val before = vm.uiState.value
        vm.postTimedComment("retry")
        assertEquals("retry", vm.uiState.value.commentDrafts["t1"])
        assertTrue(vm.uiState.value.sendingComments.isEmpty())
        assertEquals(UiMessage(R.string.notice_too_many), vm.uiState.value.snackbarMessage)
        vm.toggleRepost("t1")
        assertEquals(before.currentTrack!!.isReposted, vm.uiState.value.currentTrack!!.isReposted)
        assertEquals(UiMessage(R.string.notice_repost_failed), vm.uiState.value.snackbarMessage)
        vm.createPlaylist("title")
        assertEquals(UiMessage(R.string.notice_forbidden), vm.uiState.value.snackbarMessage)
        vm.addTrackToPlaylist(before.playlists.first { it.canEdit }.id, "t2")
        assertEquals(before.playlists, vm.uiState.value.playlists)
        assertEquals(UiMessage(R.string.notice_check_later), vm.uiState.value.snackbarMessage)
        assertFalse(vm.uiState.value.snackbarMessage.toString().contains("private URL"))
    }

    @Test fun slowLibraryCannotRemoveNewPlaylistOrUndoTrackEdit() = runBlocking {
        val gate = CompletableDeferred<List<Playlist>>()
        val original = demo.getPlaylists().first().copy(trackIds = emptyList(), tracks = emptyList())
        var refresh = false
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getPlaylists() = if (refresh) gate.await() else listOf(original)
            override suspend fun createPlaylist(title: String) = original.copy(id = "new", title = title)
            override suspend fun addTrackToPlaylist(playlistId: String, trackId: String) = true
        })
        refresh = true
        vm.refreshCatalog()
        vm.createPlaylist("new")
        vm.addTrackToPlaylist(original.id, "t2")
        gate.complete(listOf(original))
        assertEquals(listOf("new", original.id), vm.uiState.value.playlists.map { it.id })
        assertEquals(listOf("t2"), vm.uiState.value.findPlaylist(original.id)!!.trackIds)
    }

    @Test fun emptyPlaylistResponseCannotPretendToHaveSavedQueue() {
        var creates = 0
        val vm = model(object : CatalogRepository by demo {
            override suspend fun createPlaylistWithTracks(title: String, trackIds: List<String>): Playlist {
                creates++
                return demo.getPlaylists().first().copy(id = "incomplete", trackIds = emptyList(), tracks = emptyList())
            }
            override suspend fun getPlaylist(playlistId: String): Playlist = throw IOException()
        })
        vm.saveQueueAsPlaylist("new")
        assertEquals(1, creates)
        assertTrue(vm.uiState.value.findPlaylist("incomplete")!!.trackIds.isEmpty())
        assertEquals(UiMessage(R.string.notice_queue_unconfirmed), vm.uiState.value.snackbarMessage)
    }

    @Test fun failedOrCancelledFollowDoesNotOverrideTheNextAccountRefresh() {
        var serverFollowing = false
        var failure: Exception? = null
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getArtists() = listOf(demo.getArtists().first().copy(isFollowing = serverFollowing))
            override suspend fun setFollowing(artistId: String, following: Boolean): Boolean {
                failure?.let { throw it }
                return !following
            }
        })
        vm.openArtist("a1")
        for ((error, expected) in listOf(
            SoundCloudStatusException(401) to UiMessage(R.string.notice_login_401),
            SoundCloudStatusException(403) to UiMessage(R.string.notice_follow_forbidden),
            SoundCloudStatusException(403, captcha = true) to UiMessage(R.string.notice_captcha),
            SoundCloudStatusException(429) to UiMessage(R.string.notice_too_many),
            SoundCloudStatusException(503) to UiMessage(R.string.notice_follow_failed, 503),
            IOException() to UiMessage(R.string.notice_retry_connection),
            null to UiMessage(R.string.notice_follow_denied),
        )) {
            failure = error
            vm.toggleFollowArtist()
            assertEquals(expected, vm.uiState.value.snackbarMessage)
            assertFalse(vm.uiState.value.selectedArtist!!.isFollowing)
        }
        vm.clearSnackbar()
        failure = CancellationException()
        vm.toggleFollowArtist()
        assertNull(vm.uiState.value.snackbarMessage)
        serverFollowing = true
        vm.refreshCatalog()
        assertTrue(vm.uiState.value.artists.single().isFollowing)
        assertTrue(vm.uiState.value.selectedArtist!!.isFollowing)
    }

    @Test fun confirmedFollowFromSearchSurvivesPartialRefreshAndStaleResults() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun search(query: String): SearchResults {
                val artist = demo.getArtists().first().copy(id = "external", isFollowing = false)
                return SearchResults(emptyList(), listOf(artist), emptyList())
            }
            override suspend fun setFollowing(artistId: String, following: Boolean): Boolean {
                if (!following) throw SoundCloudStatusException(403)
                return true
            }
        })
        vm.submitSearch("external")
        vm.openArtist("external")
        vm.toggleFollowArtist()
        vm.toggleFollowArtist()
        assertEquals(UiMessage(R.string.notice_follow_forbidden), vm.uiState.value.snackbarMessage)
        assertTrue(vm.uiState.value.selectedArtist!!.isFollowing)
        vm.closeArtist()
        vm.refreshCatalog()
        assertTrue(vm.uiState.value.artists.single { it.id == "external" }.isFollowing)
        vm.submitSearch("external again")
        assertTrue(vm.uiState.value.remoteSearchArtists.single().isFollowing)
        vm.openArtist("external")
        assertTrue(vm.uiState.value.selectedArtist!!.isFollowing)
    }

    @Test fun logoutAndNextLoginDropPrivateSearchPlaybackAndQueueButKeepDownloadsAndSettings() = runBlocking {
        val onlyA = demo.getAllTracks().take(2).mapIndexed { i, t ->
            t.copy(id = "a-$i", title = "Exclusive $i", isLiked = false, localPath = null)
        }
        val downloaded = onlyA.first().copy(id = "shared", title = "Offline", localPath = "disk", isLiked = true)
        val vm = model(object : CatalogRepository by demo {
            override var accountId: String? = "41"
            override suspend fun restoreSession() = "same name"
            override suspend fun logout() { accountId = null }
            override suspend fun login(token: String, refreshToken: String?): String {
                accountId = "42"
                return "same name"
            }
            override suspend fun getDownloads() = listOf(downloaded)
            override suspend fun getStreamUrl(trackId: String) = trackId
            override suspend fun search(query: String) = SearchResults(
                if (accountId == "41") onlyA else emptyList(), emptyList(), emptyList(), accountTrackAccess = true,
            )
        })
        val appearance = AppearanceSettings(language = AppLanguage.ENGLISH, accent = AccentColor.CUSTOM)
        vm.updateAppearance(appearance)
        vm.toggleAutoplayRadio()
        vm.submitSearch("Exclusive")
        vm.playTrack("a-0", onlyA.map { it.id })
        vm.editCommentDraft("draft")
        vm.openNowPlaying()
        player.listener?.onProgress(500, 3000)
        assertEquals("a-0", player.media)
        assertEquals(listOf("a-1"), vm.uiState.value.queueTrackIds)
        assertEquals(listOf("Exclusive"), vm.uiState.value.recentSearches)
        fun assertClean() {
            val state = vm.uiState.value
            assertEquals("", state.searchQuery)
            assertTrue(state.recentSearches.isEmpty() && state.remoteSearchTrackIds.isEmpty())
            assertTrue(state.historyTrackIds.isEmpty() && state.commentDrafts.isEmpty())
            assertFalse(state.isPlaying || state.isNowPlayingOpen || state.autoplayRadio)
            assertNull(player.media)
            assertEquals(0L, vm.playbackPositionMs.value)
            assertEquals(appearance, state.appearance)
            assertTrue(onlyA.none { it.id in state.tracksById || it.id == state.currentTrackId || it.id in state.queueTrackIds })
            assertEquals("disk", state.tracksById.getValue("shared").localPath)
            assertFalse(state.tracksById.getValue("shared").isLiked)
        }
        vm.logout()
        assertEquals(1, player.stops)
        assertClean()
        vm.submitSearch("guest request")
        vm.login("fixture")
        assertEquals("42", vm.uiState.value.accountId)
        assertClean()
        vm.submitSearch("Exclusive")
        assertTrue(vm.uiState.value.searchResults.tracks.isEmpty())
    }

    @Test fun profileWriteCannotLeakAcrossAccountSwitchOrRunTwice() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var writes = 0
        val owner = demo.getArtists().first().copy(id = "41", avatarUrl = "photo")
        val vm = model(object : CatalogRepository by demo {
            override var accountId = "41"
            override suspend fun restoreSession() = "A"
            override suspend fun getCurrentArtist() = owner
            override suspend fun loadEditableProfile(ownerId: String) = EditableProfile(owner, ProfileFields(owner.name))
            override suspend fun saveProfile(original: EditableProfile, change: ProfileChange): EditableProfile {
                writes++
                withContext(NonCancellable) { gate.await() }
                return original.copy(artist = owner.copy(name = "late"))
            }
            override suspend fun login(token: String, refreshToken: String?): String {
                accountId = "42"
                return "B"
            }
        })
        assertEquals("photo", vm.uiState.value.accountAvatarUrl)
        vm.openProfileEditor()
        repeat(2) { vm.saveProfile(ProfileChange.Metadata(ProfileFields("late"))) }
        assertEquals(1, writes)
        assertTrue(vm.uiState.value.profileEditor!!.saving)
        vm.login("fixture")
        gate.complete(Unit)
        assertNull(vm.uiState.value.profileEditor)
        assertNull(vm.uiState.value.accountAvatarUrl)
        assertEquals("B", vm.uiState.value.accountName)
    }

    @Test fun wifiOnlyDoesNotStartUnverifiedTransfersAndLogoutCancelsRunningOnes() {
        val gate = CompletableDeferred<Unit>()
        var started = 0
        var cancelled = false
        val vm = model(object : CatalogRepository by demo {
            override val accountId = "41"
            override suspend fun restoreSession() = "A"
            override suspend fun downloadTrack(trackId: String): String? {
                started++
                try { gate.await() } finally { cancelled = true }
                return null
            }
        })
        vm.updatePlayerSettings(PlayerSettings(wifiOnly = true))
        vm.downloadTrack("t1")
        assertEquals(0, started)
        assertEquals(UiMessage(R.string.wifi_required), vm.uiState.value.snackbarMessage)
        vm.resetPreferences()
        vm.downloadTrack("t1")
        assertEquals(1, started)
        vm.logout()
        assertTrue(cancelled)
        assertTrue(vm.uiState.value.downloadingTrackIds.isEmpty())
    }

    @Test fun changingAvatarDoesNotTurnConcurrentServerChangesIntoDraftEdits() = runBlocking {
        val owner = demo.getArtists().first().copy(id = "41")
        val before = EditableProfile(owner, ProfileFields(owner.name, city = "A"))
        val after = EditableProfile(owner.copy(avatarUrl = "new"), before.fields.copy(city = "B"))
        val vm = model(object : CatalogRepository by demo {
            override val accountId = owner.id
            override suspend fun restoreSession() = owner.name
            override suspend fun getCurrentArtist() = owner
            override suspend fun loadEditableProfile(ownerId: String) = before
            override suspend fun saveProfile(original: EditableProfile, change: ProfileChange) = after
        })
        vm.openProfileEditor()
        vm.saveProfile(ProfileChange.Avatar(byteArrayOf(1)))
        assertEquals("new", vm.uiState.value.accountAvatarUrl)
        val baseline = vm.uiState.value.profileEditor!!.profile!!
        assertEquals("new", baseline.artist.avatarUrl)
        assertEquals(before.fields, baseline.fields)
    }

    @Test fun clearingHistoriesDoesNotChangePlaybackOrPreferences() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.submitSearch("query")
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        val queue = vm.uiState.value.queueTrackIds
        assertTrue(vm.uiState.value.historyTrackIds.isNotEmpty())
        vm.clearSearchHistory()
        assertTrue(vm.uiState.value.recentSearches.isEmpty())
        assertEquals("", vm.uiState.value.searchQuery)
        vm.clearListeningHistory()
        assertTrue(vm.uiState.value.historyTrackIds.isEmpty())
        assertEquals(queue, vm.uiState.value.queueTrackIds)
        assertTrue(vm.uiState.value.isPlaying)
        assertFalse(ProfileFields("   ").valid)
        assertFalse(ProfileFields("valid", countryCode = "XX").valid)
    }

    @Test fun directLoginRejectsLateSearchAndStreamForTheSameQueryAndId() {
        val searchGate = CompletableDeferred<Unit>()
        val streamGate = CompletableDeferred<Unit>()
        val vm = model(object : CatalogRepository by demo {
            override var accountId: String? = "41"
            override suspend fun restoreSession() = "A"
            override suspend fun login(token: String, refreshToken: String?): String {
                accountId = "42"
                return "B"
            }
            override suspend fun getStreamUrl(trackId: String): String {
                withContext(NonCancellable) { streamGate.await() }
                return "old-stream"
            }
            override suspend fun search(query: String): SearchResults {
                if (accountId != "41") return SearchResults(emptyList(), emptyList(), emptyList())
                withContext(NonCancellable) { searchGate.await() }
                return SearchResults(listOf(demo.getAllTracks().first().copy(id = "late")), emptyList(), emptyList())
            }
        })
        vm.submitSearch("same")
        vm.playTrack("t1", listOf("t2"))
        vm.login("fixture")
        vm.submitSearch("same")
        searchGate.complete(Unit)
        streamGate.complete(Unit)
        assertEquals("42", vm.uiState.value.accountId)
        assertFalse("late" in vm.uiState.value.tracksById)
        assertTrue(vm.uiState.value.remoteSearchTrackIds.isEmpty())
        assertNull(player.media)
        assertFalse(vm.uiState.value.isPlaying)
    }

    @Test fun failedLogoutKeepsRetryAvailableAndDoesNotConfirmSuccess() {
        var attempts = 0
        val vm = model(object : CatalogRepository by demo {
            override val accountId = "41"
            override suspend fun restoreSession() = "A"
            override suspend fun logout() { if (++attempts == 1) throw IOException() }
        })
        vm.submitSearch("private")
        vm.logout()
        assertEquals("A", vm.uiState.value.accountName)
        assertTrue(vm.uiState.value.recentSearches.isEmpty())
        assertEquals(UiMessage(R.string.notice_logout_failed), vm.uiState.value.snackbarMessage)
        vm.logout()
        assertNull(vm.uiState.value.accountName)
        assertEquals(UiMessage(R.string.notice_signed_out), vm.uiState.value.snackbarMessage)
    }

    @Test fun lateMutationResultsCannotRepopulateLoggedOutAccount() {
        val gate = CompletableDeferred<Boolean>()
        val vm = model(object : CatalogRepository by demo {
            override suspend fun setReposted(trackId: String, reposted: Boolean) = gate.await()
            override suspend fun setFollowing(artistId: String, following: Boolean) = gate.await()
            override suspend fun createPlaylist(title: String) =
                demo.getPlaylists().first().copy(id = if (gate.await()) "late" else "never")
        })
        vm.toggleRepost("t1")
        vm.openArtist("a1")
        vm.toggleFollowArtist()
        vm.createPlaylist("late")
        vm.logout()
        gate.complete(true)
        assertNull(vm.uiState.value.selectedArtist)
        assertFalse(vm.uiState.value.tracksById.getValue("t1").isReposted)
        assertTrue(vm.uiState.value.playlists.none { it.id == "late" })
    }

    @Test fun unavailableLikeDoesNotInterruptMusicOrStopTheQueue() {
        val vm = model(object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map {
                if (it.id == "t2") it.copy(isLiked = true, restriction = TrackRestriction.REGION) else it
            }
            override suspend fun getRelatedTracks(trackId: String) = demo.getAllTracks().filter { it.id == "t2" }
            override suspend fun getStreamUrl(trackId: String) = trackId
        })
        vm.playTrack("t1", listOf("t1", "t2", "t3"))
        vm.playTrack("t2")
        assertEquals("t1", player.media)
        assertEquals("t1", vm.uiState.value.currentTrackId)
        assertEquals(UiMessage(R.string.notice_region), vm.uiState.value.snackbarMessage)
        assertTrue(vm.uiState.value.libraryTracks.any { it.id == "t2" })
        vm.addToQueueNext("t2")
        assertEquals(listOf("t3"), vm.uiState.value.queueTrackIds)
        vm.skipNext()
        assertEquals("t3", player.media)
    }
}
