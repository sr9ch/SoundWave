package dev.soundwave.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkTileTest {
    @Test fun upgradedCoverHasOriginalFallbackAndKeepsQueryIntact() {
        val raw = "https://i1.sndcdn.com/artworks-123-large.jpg?key=abc-large.jpg"
        val upgraded = "https://i1.sndcdn.com/artworks-123-t500x500.jpg?key=abc-large.jpg"
        assertEquals(listOf(upgraded, raw), soundCloudImageUrls(raw, highRes = true))
        assertEquals(listOf(upgraded), soundCloudImageUrls(upgraded))
    }

    @Test fun templatesResolveWithoutRewritingExternalImageUrls() {
        val base = "https://i1.sndcdn.com/avatars-123-"
        assertEquals(
            listOf(base + "t300x300.jpg", base + "large.jpg"),
            soundCloudImageUrls(base + "{size}.jpg"),
        )
        val external = "https://images.example/album-large.jpg"
        assertEquals(listOf(external), soundCloudImageUrls(external))
        assertTrue(soundCloudImageUrls("null").isEmpty())
    }
}
