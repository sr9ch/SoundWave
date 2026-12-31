package dev.soundwave.app.ui

import com.google.zxing.qrcode.decoder.Decoder
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.ui.sheets.trackActions
import dev.soundwave.app.ui.sheets.trackQr
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TrackMenuTest {
    private val track = runBlocking { DemoCatalogRepository().getAllTracks().first() }.copy(
        id = "42", artistId = "soundcloud:users:88", localPath = null,
        permalinkUrl = "https://soundcloud.com/artist/song",
    )

    @Test fun sharingRejectsAmbiguousPortsAndDisguisedPrivatePaths() {
        for (link in listOf("https://soundcloud.com:/a/b", "https://soundcloud.com:0443/a/b",
            "https://soundcloud.com/a/b%2Fs-private", "https://soundcloud.com/a/%2e%2e",
            "https://soundcloud.com/a//b", "https://soundcloud.com/a/b%0a", "javascript:alert(1)")) {
            assertNull(link, trackActions(track.copy(permalinkUrl = link), true).link)
        }
        for (link in listOf("https://soundcloud.com:443/a/b", "https://m.soundcloud.com/a/песня")) {
            assertEquals(link, trackActions(track.copy(permalinkUrl = link), true).link)
        }
    }

    @Test fun sharingUsesOnlyPublicTrackLinks() {
        val guest = trackActions(track, false)
        assertEquals(track.permalinkUrl, guest.link)
        assertEquals("88", guest.artist)
        assertTrue(guest.comments)
        assertFalse(guest.accountActions)
        assertTrue(trackActions(track, true).accountActions)
        for (link in listOf(null, "https://soundcloud.com/artist", "https://soundcloud.com.evil.test/a/b",
            "https://user@soundcloud.com/a/b", "file:///a/b", "https://soundcloud.com/a/b/s-private",
            "https://soundcloud.com/a/b?secret_token=private")) {
            assertNull(trackActions(track.copy(permalinkUrl = link), true).link)
        }
    }

    @Test fun restrictedPreviewAndOfflineTracksNeverOfferInvalidDownloads() {
        for (variant in listOf(track.copy(isPreview = true), track.copy(restriction = TrackRestriction.MISSING))) {
            val actions = trackActions(variant, true)
            assertFalse(actions.download)
            assertFalse(actions.station)
        }
        val local = trackActions(track.copy(id = "local", localPath = "local-file"), true)
        assertTrue(local.offline)
        assertFalse(local.download || local.comments || local.accountActions || local.station)
        assertTrue(trackActions(track, false).download)
        assertTrue(trackActions(track, false).station)
    }

    @Test fun shareQrDecodesToTheExactLink() {
        for (link in listOf(track.permalinkUrl!!, "https://soundcloud.com/art/песня")) {
            val code = trackQr(link)
            // Decode the original modules, excluding the white quiet zone on all four sides.
            val (left, top, width, height) = code.enclosingRectangle
            val modules = Array(height) { y -> BooleanArray(width) { x -> code[left + x, top + y] } }
            assertEquals(link, Decoder().decode(modules).text)
        }
    }
}
