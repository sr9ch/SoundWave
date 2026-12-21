package dev.soundwave.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingsTest {
    @Test fun repostCreateAndRemoveUseTheSameTrackUrnAndNeverRetryRejectedWrites() = runBlocking {
        val requests = mutableListOf<String>()
        val account = SoundCloudAccount { request ->
            requests += "${request.method} ${request.url}"
            if (request.method == "POST") throw SoundCloudStatusException(403)
            ""
        }
        val failure = runCatching { account.repost(12345678901uL, true) }.exceptionOrNull()
        assertEquals(403, (failure as SoundCloudStatusException).status)
        account.repost(12345678901uL, false)
        val url = "https://api.soundcloud.com/reposts/tracks/soundcloud:tracks:12345678901"
        assertEquals(listOf("POST $url", "DELETE $url"), requests)
    }

    @Test fun followsAndUnfollowsTheSameUserOnTheAccountApi() {
        val follow = followingRequest("12345678901", true)
        val unfollow = followingRequest("soundcloud:users:12345678901", false)
        assertEquals("https://api.soundcloud.com/me/followings/soundcloud:users:12345678901", follow.url.toString())
        assertEquals(follow.url, unfollow.url)
        assertEquals("PUT", follow.method)
        assertEquals(0L, follow.body!!.contentLength())
        assertEquals("DELETE", unfollow.method)
        assertNull(unfollow.body)
        assertEquals("200", followingsPage(200).url.queryParameter("offset"))
        assertEquals("/me/followings", followingsPage(0).url.encodedPath)
    }

    @Test fun rejectsInvalidOrNonUserTargets() {
        for (invalid in listOf("0", "-2", "23/34", "soundcloud:tracks:31", "test")) {
            assertTrue(runCatching { followingRequest(invalid, true) }.isFailure)
        }
    }
}
