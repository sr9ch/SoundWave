package dev.soundwave.app.ui.state

import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.StreamUnavailableException
import dev.soundwave.app.data.playback.AudioPlayer
import dev.soundwave.app.data.playback.NoopAudioPlayer
import dev.soundwave.app.data.playback.SoundCloudConnectionException
import dev.soundwave.app.data.playback.SoundCloudSelectionException
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import java.io.IOException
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
class SoundCloudFallbackTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val demo = DemoCatalogRepository()

    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun teardown() = Dispatchers.resetMain()

    private class Player(private val accept: suspend () -> Boolean = { true }) : AudioPlayer by NoopAudioPlayer {
        override var listener: AudioPlayer.Listener? = null
        val requests = mutableListOf<String>()
        var media: String? = null
        var pauses = 0
        var resumes = 0

        override suspend fun playViaSoundCloud(track: Track, positionMs: Long): Boolean {
            requests += track.id
            if (!accept()) return false
            media = "soundcloud:${track.id}"
            return true
        }

        override fun play(
            url: String,
            positionMs: Long,
            playWhenReady: Boolean,
            title: String?,
            artist: String?,
            artworkUrl: String?,
        ) { media = url }

        override fun stop() { media = null }
        override fun pause() { pauses++ }
        override fun resume() { resumes++ }
    }

    private fun model(
        player: Player,
        failure: Exception = StreamUnavailableException(TrackRestriction.UNSUPPORTED),
        preview: Boolean = false,
    ): SoundWaveViewModel {
        val repository = object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map {
                if (it.id == "t2") it.copy(isPreview = preview) else it
            }
            override suspend fun getStreamUrl(trackId: String) = if (trackId == "t2") throw failure else trackId
            override suspend fun getPreviewUrl(trackId: String): String = throw failure
        }
        return SoundWaveViewModel(repository, player, ioDispatcher = dispatcher).also {
            if (it.uiState.value.autoplayRadio) it.toggleAutoplayRadio()
        }
    }

    @Test fun manualFallbackPausesAndResumesWithoutStartingAnotherSearch() {
        val player = Player()
        val vm = model(player)
        vm.playTrack("t2", listOf("t2", "t3"))
        assertEquals("soundcloud:t2", player.media)
        assertTrue(vm.uiState.value.isPlaying)
        assertTrue(vm.uiState.value.playingViaSoundCloud)
        assertNull(vm.uiState.value.snackbarTrackUrl)
        vm.togglePlayPause()
        assertFalse(vm.uiState.value.isPlaying)
        assertEquals(1, player.pauses)
        vm.togglePlayPause()
        assertTrue(vm.uiState.value.isPlaying)
        assertEquals(1, player.resumes)
        assertEquals(listOf("t2"), player.requests)
        assertEquals(listOf("t3"), vm.uiState.value.queueTrackIds)
    }

    @Test fun nextTriesSoundCloudBeforeSkippingAndOnlyRecordsSuccessfulPlayback() {
        for (accepted in listOf(true, false)) {
            val player = Player { accepted }
            val vm = model(player)
            vm.playTrack("t1", listOf("t1", "t2", "t3", "t4"))
            vm.skipNext()
            assertEquals(listOf("t2"), player.requests)
            if (accepted) {
                assertEquals("soundcloud:t2", player.media)
                assertEquals(listOf("t3", "t4"), vm.uiState.value.queueTrackIds)
                player.listener!!.onEnded()
            }
            assertEquals("t3", player.media)
            assertFalse(vm.uiState.value.playingViaSoundCloud)
            assertEquals(listOf("t4"), vm.uiState.value.queueTrackIds)
            assertEquals(accepted, "t2" in vm.uiState.value.historyTrackIds)
        }
    }

    @Test fun knownUnsupportedRecordingCanUseTheAppFromTheQueueButBlockedTracksCannot() {
        val player = Player()
        val repository = object : CatalogRepository by demo {
            override suspend fun getAllTracks() = demo.getAllTracks().map {
                val link = "https://soundcloud.com/test/${it.id}"
                when (it.id) {
                    "t2" -> it.copy(restriction = TrackRestriction.UNSUPPORTED, permalinkUrl = link)
                    "t3" -> it.copy(restriction = TrackRestriction.REGION, permalinkUrl = link)
                    else -> it
                }
            }
            override suspend fun getStreamUrl(trackId: String): String {
                check(trackId != "t2" && trackId != "t3")
                return trackId
            }
        }
        val vm = SoundWaveViewModel(repository, player, ioDispatcher = dispatcher)
        if (vm.uiState.value.autoplayRadio) vm.toggleAutoplayRadio()
        vm.playTrack("t1", listOf("t1", "t2", "t3", "t4"))
        assertEquals(listOf("t2", "t4"), vm.uiState.value.queueTrackIds)
        vm.skipNext()
        assertEquals("soundcloud:t2", player.media)
        vm.skipNext()
        assertEquals("t4", player.media)
    }

    @Test fun wrongRecordingOrRejectedConnectionStopsManualSelectionButNotTheQueue() {
        for (error in listOf(SoundCloudSelectionException(), SoundCloudConnectionException())) {
            val player = Player { throw error }
            val vm = model(player)
            vm.playTrack("t2", listOf("t2", "t3"))
            assertFalse(vm.uiState.value.isPlaying)
            assertFalse(vm.uiState.value.playingViaSoundCloud)
            assertTrue(vm.uiState.value.snackbarMessage.orEmpty().contains("SoundCloud"))
            vm.playTrack("t1", listOf("t1", "t2", "t3"))
            vm.skipNext()
            assertEquals("t3", player.media)
            assertFalse("t2" == vm.uiState.value.historyTrackIds.first())
        }
    }

    @Test fun restrictionsPreviewsAndTransientFailuresNeverStartSoundCloud() {
        val failures = listOf(
            StreamUnavailableException(TrackRestriction.BLOCKED),
            StreamUnavailableException(TrackRestriction.REGION),
            StreamUnavailableException(TrackRestriction.PREVIEW_ONLY),
            StreamUnavailableException(TrackRestriction.MISSING),
            SoundCloudStatusException(401), SoundCloudStatusException(403), SoundCloudStatusException(429),
            IOException(),
        )
        val player = Player()
        for (failure in failures) model(player, failure).playTrack("t2")
        model(player, preview = true).playTrack("t2")
        assertTrue(player.requests.isEmpty())
        assertNull(player.media)
    }

    @Test fun pauseOrNextCancelsPendingSoundCloudPlayback() {
        for (skip in listOf(false, true)) {
            val ready = CompletableDeferred<Boolean>()
            val player = Player { ready.await() }
            val vm = model(player)
            vm.playTrack("t2", listOf("t2", "t3", "t4"))
            assertEquals(listOf("t2"), player.requests)
            if (skip) vm.skipNext() else vm.togglePlayPause()
            ready.complete(true)
            assertEquals(if (skip) "t3" else null, player.media)
            assertEquals(if (skip) "t3" else "t2", vm.uiState.value.currentTrackId)
            assertEquals(skip, vm.uiState.value.isPlaying)
        }
    }
}
