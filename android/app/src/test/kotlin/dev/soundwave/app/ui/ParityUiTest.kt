package dev.soundwave.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.ui.screens.genreColor
import dev.soundwave.app.ui.sheets.nearestQueueRow
import dev.soundwave.app.ui.sheets.trackActions
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.ArtworkScrim
import dev.soundwave.app.ui.theme.ArtworkSecondary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ParityUiTest {
    private val track = runBlocking { DemoCatalogRepository().getAllTracks().first() }
        .copy(id = "42", artistId = "77", localPath = null, permalinkUrl = "https://soundcloud.com/artist/song")

    @Test fun artworkLabelsRemainReadableEvenOnAWhiteCover() {
        val background = ArtworkScrim.compositeOver(Color.White)
        for (ink in listOf(Color.White, ArtworkSecondary)) {
            val contrast = (ink.compositeOver(background).luminance() + .05f) / (background.luminance() + .05f)
            assertTrue("$ink contrast $contrast", contrast >= 4.5f)
        }
    }

    @Test fun suggestedTrackHasNoPlaybackBadgeUntilStarted() {
        val suggested = SoundWaveUiState(currentTrackId = track.id, tracksById = mapOf(track.id to track))
        assertNull(suggested.startedTrack)
        assertEquals(track, suggested.copy(isPlaying = true).startedTrack)
        assertEquals(track, suggested.copy(historyTrackIds = listOf(track.id)).startedTrack)
        assertEquals(track, suggested.copy(positionMs = 100L).startedTrack)
    }

    @Test fun chartNamesAndFallbackMatchAcrossLoads() {
        val accent = Color(0xFFFF8800)
        fun color(key: String?) = genreColor(key, accent, true, Color.Black)
        assertEquals(color("HIP HOP"), color("hip-hop"))
        assertEquals(color(null), color("all-genres"))
        assertEquals(color("Jazz Fusion"), color("jazz-fusion"))
        assertEquals(Color(0xFFFF62AC), color("HOUSE"))
        val keys = listOf("hip-hop", "trap", "electronic", "pop", "rock", "ambient", "r&b", "techno", "house")
        assertEquals(keys.size, keys.map(::color).distinct().size)
    }

    @Test fun genreTextContrastsWithBothCanvases() {
        for (genre in listOf("hip-hop", "house", "dance", "r&b", "all-genres", "future-garage")) {
            for (dark in listOf(false, true)) {
                val lum = genreColor(genre, Color.Yellow, dark, if (dark) Color.Black else Color.White).luminance()
                val contrast = if (dark) (lum + .05f) / .05f else 1.05f / (lum + .05f)
                assertTrue("$genre $dark", contrast >= 4.5f)
            }
        }
    }

    @Test fun dragUsesClosestVisibleCenterAndNeverInventsAnIndex() {
        val visible = listOf("42" to -10f, "73" to 55f, "18" to 141f)
        assertEquals("42", nearestQueueRow(0f, visible))
        assertEquals("73", nearestQueueRow(91f, visible))
        assertEquals("18", nearestQueueRow(165f, visible))
        assertNull(nearestQueueRow(12f, emptyList()))
    }

    @Test fun trackMenuSeparatesAccountAndPlaybackActions() {
        val guest = trackActions(track, false)
        assertTrue(guest.comments && guest.download)
        assertEquals("77", guest.artist)
        assertEquals(track.permalinkUrl, guest.link)
        assertFalse(guest.accountActions)
        assertTrue(trackActions(track, true).accountActions)
        assertFalse(trackActions(track.copy(isPreview = true), true).download)
        assertFalse(trackActions(track.copy(restriction = TrackRestriction.POSSIBLE_REGION), true).download)
        val local = trackActions(track.copy(id = "local_1", localPath = "/music", artistId = null, permalinkUrl = null), true)
        assertTrue(local.offline)
        assertFalse(local.comments || local.accountActions || local.download)
        assertNull(local.artist)
        assertNull(local.link)
    }

    @Test fun sharingRequiresAPublicSoundCloudTrackLink() {
        for (link in listOf("invalid", "http://soundcloud.com/u/t", "https://soundcloud.com.evil.example/u/t",
            "https://u@soundcloud.com/u/t", "https://soundcloud.com:8443/u/t", "https://soundcloud.com/u")) {
            assertNull(trackActions(track.copy(permalinkUrl = link), true).link)
        }
    }
}
