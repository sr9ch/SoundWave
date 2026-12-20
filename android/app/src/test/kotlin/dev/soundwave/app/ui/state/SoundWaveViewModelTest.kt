package dev.soundwave.app.ui.state

import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.playback.AudioPlayer
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.ArtworkPalette
import dev.soundwave.app.domain.ArtworkPattern
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.EqPreset
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.domain.LibrarySection
import dev.soundwave.app.domain.LibrarySort
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.SearchResults
import dev.soundwave.app.domain.SleepTimerOption
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatTrackCount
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SoundWaveViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialCatalogAndPlayerLoaded() {
        val vm = SoundWaveViewModel(DemoCatalogRepository(), ioDispatcher = dispatcher)
        val state = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.isNotEmpty() }
            }
        }
        assertTrue(state.tracksById.size >= 8)
        assertEquals("t1", state.currentTrackId)
        assertTrue(state.likedTrackCount > 0)
    }

    @Test
    fun searchAndFeedFilteringWork() {
        val vm = SoundWaveViewModel(DemoCatalogRepository(), ioDispatcher = dispatcher)
        vm.setSearchQuery("OPUS")
        assertTrue(vm.uiState.value.searchResults.tracks.all { it.audioFormat.codec == "OPUS" })

        vm.setFeedFilter(FeedFilter.LONG_SETS)
        assertEquals(FeedFilter.LONG_SETS, vm.uiState.value.feedFilter)
        assertTrue(vm.uiState.value.filteredFeedItems.all { it.isLongSet })
    }

    @Test
    fun audioLabAndTimedCommentsUpdateState() {
        val vm = SoundWaveViewModel(DemoCatalogRepository(), ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.currentTrackId != null }
            }
        }
        vm.selectEqPreset(EqPreset.VOCAL)
        assertEquals(EqPreset.VOCAL, vm.uiState.value.audioLab.activePreset)

        vm.updatePlaybackSpeed(0.85f)
        assertEquals(0.85f, vm.uiState.value.audioLab.playbackSpeed, 0.001f)

        vm.setSleepTimer(SleepTimerOption.MIN_15)
        assertEquals(SleepTimerOption.MIN_15, vm.uiState.value.audioLab.sleepTimer)

        val beforeCount = vm.uiState.value.currentComments.size
        vm.postTimedComment("Отличный бас")
        assertEquals(beforeCount + 1, vm.uiState.value.currentComments.size)
        assertFalse(vm.uiState.value.currentComments.none { it.body == "Отличный бас" })
    }

    @Test
    fun offlineDownloadLifecycleAndLocalPlaybackWork() {
        val tempAudio = File.createTempFile("soundwave_offline_test_", ".m4a").apply {
            writeBytes(ByteArray(2048) { 1 })
            deleteOnExit()
        }
        val demo = DemoCatalogRepository()
        val savedDownloads = mutableListOf<Track>()
        var streamCalls = 0
        val repo = object : CatalogRepository by demo {
            override suspend fun downloadTrack(trackId: String): String? {
                if (trackId == "fail_null") return null
                if (trackId == "fail_err") error("network down")
                val base = demo.getAllTracks().first { it.id == trackId }
                val local = base.copy(localPath = tempAudio.absolutePath)
                savedDownloads.removeAll { it.id == trackId }
                savedDownloads.add(local)
                return tempAudio.absolutePath
            }

            override suspend fun getDownloads(): List<Track> = savedDownloads.toList()

            override suspend fun deleteDownload(trackId: String): Boolean =
                savedDownloads.removeAll { it.id == trackId }

            override suspend fun getStreamUrl(trackId: String): String? {
                streamCalls++
                return "https://example.invalid/$trackId.m3u8"
            }
        }
        var lastPlayedUrl: String? = null
        val fakePlayer = object : AudioPlayer {
            override var listener: AudioPlayer.Listener? = null
            override fun play(
                url: String,
                positionMs: Long,
                playWhenReady: Boolean,
                title: String?,
                artist: String?,
                artworkUrl: String?,
            ) {
                lastPlayedUrl = url
            }

            override fun pause() = Unit
            override fun resume() = Unit
            override fun seekTo(positionMs: Long) = Unit
            override fun setSpeed(speed: Float, pitch: Float) = Unit
            override fun setVolume(volume: Float) = Unit
            override fun stop() = Unit
            override fun release() = Unit
        }

        val vm = SoundWaveViewModel(repo, fakePlayer, ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.isNotEmpty() && it.playlists.isNotEmpty() }
            }
        }

        // Successful download updates localPath & downloads list and clears busy set.
        vm.downloadTrack("t1")
        val afterDownload = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { it.downloads.any { d -> d.id == "t1" } && it.downloadingTrackIds.isEmpty() }
            }
        }
        assertEquals(tempAudio.absolutePath, afterDownload.tracksById["t1"]?.localPath)

        // Playing a downloaded track uses the local file URI directly without hitting network streamUrl.
        val callsBefore = streamCalls
        vm.playTrack("t1")
        runBlocking {
            withTimeout(5_000) {
                while (lastPlayedUrl == null) kotlinx.coroutines.delay(10)
            }
        }
        assertEquals(callsBefore, streamCalls)
        assertTrue(lastPlayedUrl!!.startsWith("file:"))

        // Failed / null download surfaces error snackbar instead of false "Saved".
        vm.downloadTrack("fail_null")
        val afterNull = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { it.downloadingTrackIds.isEmpty() && it.snackbarMessage?.contains("не удалось") == true }
            }
        }
        assertTrue(afterNull.snackbarMessage!!.contains("не удалось"))

        // Delete download clears localPath and removes from downloads list.
        vm.deleteDownload("t1")
        val afterDelete = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { it.downloads.isEmpty() }
            }
        }
        assertNull(afterDelete.tracksById["t1"]?.localPath)
    }

    @Test
    fun navigationSheetsQueueAndExportDoNotCrash() {
        val vm = SoundWaveViewModel(DemoCatalogRepository(), ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.isNotEmpty() && it.playlists.isNotEmpty() }
            }
        }

        for (tab in AppTab.entries) vm.selectTab(tab)
        for (section in LibrarySection.entries) vm.setLibrarySection(section)
        for (sort in LibrarySort.entries) vm.setLibrarySort(sort)
        for (sheet in ActiveModalSheet.entries) vm.openSheet(sheet)
        vm.dismissSheet()

        vm.openNowPlaying()
        assertTrue(vm.uiState.value.isNowPlayingOpen)
        vm.closeNowPlaying()
        assertFalse(vm.uiState.value.isNowPlayingOpen)

        vm.addToQueueNext("t2")
        vm.addToQueueNext("t3")
        vm.moveQueueItem(0, 1)
        vm.removeFromQueue(0)
        vm.toggleShuffle()
        vm.cycleRepeatMode()
        vm.toggleAutoplayRadio()
        vm.skipNext()
        vm.skipPrevious()

        val firstArtist = vm.uiState.value.artists.firstOrNull()
        assertNotNull(firstArtist)
        vm.openArtist(firstArtist!!.id, firstArtist.name, firstArtist.handle)
        assertEquals(firstArtist.id, vm.uiState.value.selectedArtist?.id)
        vm.closeArtist()
        assertNull(vm.uiState.value.selectedArtist)

        val firstPlaylist = vm.uiState.value.playlists.firstOrNull()
        assertNotNull(firstPlaylist)
        vm.openPlaylist(firstPlaylist!!.id)
        assertEquals(firstPlaylist.id, vm.uiState.value.selectedPlaylistId)
        vm.closePlaylist()
        assertNull(vm.uiState.value.selectedPlaylistId)
    }

    @Test
    fun playTrackSlicesQueueAfterSelectedAndSkipPreviousPopsHistoryStack() {
        val vm = SoundWaveViewModel(DemoCatalogRepository(), ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.size >= 5 }
            }
        }

        vm.playTrack("t2", listOf("t1", "t2", "t3", "t4", "t3", "t5"))
        assertEquals("t2", vm.uiState.value.currentTrackId)
        assertEquals(listOf("t3", "t4", "t5"), vm.uiState.value.queueTrackIds)

        vm.skipNext()
        assertEquals("t3", vm.uiState.value.currentTrackId)
        vm.skipNext()
        assertEquals("t4", vm.uiState.value.currentTrackId)

        // Multi-step skipPrevious pops history stack (t4 -> t3 -> t2)
        vm.skipPrevious()
        assertEquals("t3", vm.uiState.value.currentTrackId)
        vm.skipPrevious()
        assertEquals("t2", vm.uiState.value.currentTrackId)
    }

    @Test
    fun togglePlayPauseCancelsInFlightStreamResolution() {
        val demo = DemoCatalogRepository()
        val streamGate = CompletableDeferred<String?>()
        val repo = object : CatalogRepository by demo {
            override suspend fun getStreamUrl(trackId: String): String? = streamGate.await()
        }
        var playCalls = 0
        val fakePlayer = object : AudioPlayer {
            override var listener: AudioPlayer.Listener? = null
            override fun play(
                url: String,
                positionMs: Long,
                playWhenReady: Boolean,
                title: String?,
                artist: String?,
                artworkUrl: String?,
            ) {
                playCalls++
            }

            override fun pause() = Unit
            override fun resume() = Unit
            override fun seekTo(positionMs: Long) = Unit
            override fun setSpeed(speed: Float, pitch: Float) = Unit
            override fun setVolume(volume: Float) = Unit
            override fun stop() = Unit
            override fun release() = Unit
        }

        val vm = SoundWaveViewModel(repo, fakePlayer, ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.isNotEmpty() && it.playlists.isNotEmpty() }
            }
        }

        vm.playTrack("t2")
        assertTrue(vm.uiState.value.isPlaying)
        // Pause while stream resolution is still in flight.
        vm.togglePlayPause()
        assertFalse(vm.uiState.value.isPlaying)
        // Even once the network resolves, player.play must NOT start.
        streamGate.complete("https://example.invalid/t2.m3u8")
        dispatcher.scheduler.runCurrent()
        assertEquals(0, playCalls)
        assertFalse(vm.uiState.value.isPlaying)
    }

    @Test
    fun autoplayRadioUsesRelatedTracksWhenQueueEnds() {
        val demo = DemoCatalogRepository()
        val repo = object : CatalogRepository by demo {
            override suspend fun getRelatedTracks(trackId: String): List<Track> {
                val all = demo.getAllTracks()
                return listOfNotNull(
                    all.firstOrNull { it.id == "t6" },
                    all.firstOrNull { it.id == "t7" },
                )
            }
        }
        val vm = SoundWaveViewModel(repo, ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.size >= 7 }
            }
        }

        // Play t1 with empty queue and Autoplay Radio on -> skipNext asks getRelatedTracks("t1").
        vm.playTrack("t1", emptyList())
        assertTrue(vm.uiState.value.queueTrackIds.isEmpty())
        vm.skipNext()
        val afterRadio = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { it.currentTrackId == "t6" }
            }
        }
        assertEquals("t6", afterRadio.currentTrackId)
        assertEquals(listOf("t7"), afterRadio.queueTrackIds)
    }

    @Test
    fun remoteSearchPreservesServerResultsWithoutLiteralSubstringMatch() {
        val demo = DemoCatalogRepository()
        val remotePlaylist = Playlist(
            id = "p_remote_only",
            title = "Server Playlist",
            subtitle = "1 трек",
            curator = "Remote",
            trackIds = listOf("t4"),
            artworkPalette = ArtworkPalette(
                primary = androidx.compose.ui.graphics.Color(0xFFFF5500),
                secondary = androidx.compose.ui.graphics.Color(0xFFCC3300),
                accent = androidx.compose.ui.graphics.Color(0xFFFF8844),
                pattern = ArtworkPattern.VINYL_RINGS,
                glyph = "R",
            ),
        )
        val repo = object : CatalogRepository by demo {
            override suspend fun search(query: String): SearchResults {
                val match = demo.getAllTracks().first { it.id == "t4" }
                return SearchResults(tracks = listOf(match), artists = emptyList(), playlists = listOf(remotePlaylist))
            }
        }
        val vm = SoundWaveViewModel(repo, ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.tracksById.isNotEmpty() && it.playlists.isNotEmpty() }
            }
        }
        val libraryCountBefore = vm.uiState.value.playlists.size

        vm.setSearchQuery("необычный_серверный_запрос")
        vm.submitSearch("необычный_серверный_запрос")
        val afterSearch = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isSearching && it.searchCompletedQuery == "необычный_серверный_запрос" }
            }
        }
        assertTrue(afterSearch.searchResults.tracks.any { it.id == "t4" })
        assertTrue(afterSearch.searchResults.playlists.any { it.id == "p_remote_only" })
        // Remote search playlists must NOT pollute the user's personal Library playlists list.
        assertEquals(libraryCountBefore, afterSearch.playlists.size)
        assertFalse(afterSearch.playlists.any { it.id == "p_remote_only" })
    }

    @Test
    fun openPlaylistHydratesStubAndSaveQueueCreatesPlaylist() {
        val demo = DemoCatalogRepository()
        val palette = ArtworkPalette(
            primary = androidx.compose.ui.graphics.Color(0xFFFF5500),
            secondary = androidx.compose.ui.graphics.Color(0xFFCC3300),
            accent = androidx.compose.ui.graphics.Color(0xFFFF8844),
            pattern = ArtworkPattern.VINYL_RINGS,
            glyph = "SW",
        )
        val stubPlaylist = Playlist(
            id = "p_stub",
            title = "Search Stub Set",
            subtitle = "2 трека",
            curator = "DJ Test",
            trackIds = emptyList(),
            artworkPalette = palette,
            tracks = emptyList(),
        )
        val repo = object : CatalogRepository by demo {
            override suspend fun getPlaylists(): List<Playlist> = listOf(stubPlaylist)
            override suspend fun getPlaylist(playlistId: String): Playlist? {
                if (playlistId != "p_stub") return demo.getPlaylist(playlistId)
                val tracks = demo.getAllTracks().take(2)
                return stubPlaylist.copy(trackIds = tracks.map { it.id }, tracks = tracks)
            }

            override suspend fun createPlaylistWithTracks(title: String, trackIds: List<String>): Playlist {
                val tracks = demo.getAllTracks().filter { it.id in trackIds }
                return Playlist(
                    id = "p_saved",
                    title = title,
                    subtitle = formatTrackCount(tracks.size),
                    curator = "Вы",
                    trackIds = tracks.map { it.id },
                    artworkPalette = palette,
                    tracks = tracks,
                )
            }
        }
        val vm = SoundWaveViewModel(repo, ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.playlists.any { p -> p.id == "p_stub" } }
            }
        }

        vm.openPlaylist("p_stub")
        val hydrated = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { state ->
                    !state.isPlaylistLoading &&
                        state.playlists.firstOrNull { it.id == state.selectedPlaylistId }?.tracks?.size == 2
                }
            }
        }
        val opened = hydrated.playlists.firstOrNull { it.id == hydrated.selectedPlaylistId }
        assertEquals(2, opened?.tracks?.size)

        vm.playTrack("t1", listOf("t2", "t3"))
        vm.saveQueueAsPlaylist("Ночная очередь")
        val saved = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { it.playlists.any { p -> p.id == "p_saved" } }
            }
        }
        val created = saved.playlists.first { it.id == "p_saved" }
        assertEquals("Ночная очередь", created.title)
        assertEquals(listOf("t1", "t2", "t3"), created.trackIds)
    }

    @Test
    fun logoutClearsAccountFlagsAndHistory() {
        val demo = DemoCatalogRepository()
        var loggedOut = false
        val repo = object : CatalogRepository by demo {
            override suspend fun getAllTracks(): List<Track> =
                if (loggedOut) demo.getAllTracks().map { it.copy(isLiked = false, isReposted = false) }
                else demo.getAllTracks()

            override suspend fun getArtists() = if (loggedOut) emptyList() else demo.getArtists()
            override suspend fun getPlaylists() = if (loggedOut) emptyList() else demo.getPlaylists()
            override suspend fun logout() {
                loggedOut = true
            }
        }
        val vm = SoundWaveViewModel(repo, ioDispatcher = dispatcher)
        runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { !it.isLoading && it.likedTrackCount > 0 }
            }
        }

        vm.playTrack("t2")
        assertTrue(vm.uiState.value.historyTrackIds.isNotEmpty())

        vm.logout()
        val afterLogout = runBlocking {
            withTimeout(5_000) {
                vm.uiState.first { loggedOut && !it.isLoading && it.likedTrackCount == 0 && it.historyTrackIds.isEmpty() }
            }
        }
        assertNull(afterLogout.accountName)
        assertTrue(afterLogout.historyTrackIds.isEmpty())
        assertTrue(afterLogout.tracksById.values.none { it.isLiked || it.isReposted })
        assertTrue(afterLogout.artists.isEmpty())
    }

    @Test
    fun russianPluralizationFormatsTrackCountsCorrectly() {
        assertEquals("0 треков", formatTrackCount(0))
        assertEquals("1 трек", formatTrackCount(1))
        assertEquals("2 трека", formatTrackCount(2))
        assertEquals("4 трека", formatTrackCount(4))
        assertEquals("5 треков", formatTrackCount(5))
        assertEquals("11 треков", formatTrackCount(11))
        assertEquals("14 треков", formatTrackCount(14))
        assertEquals("21 трек", formatTrackCount(21))
        assertEquals("22 трека", formatTrackCount(22))
        assertEquals("25 треков", formatTrackCount(25))
        assertEquals("101 трек", formatTrackCount(101))
        assertEquals("111 треков", formatTrackCount(111))
    }
}
