package dev.soundwave.app.data

import dev.soundwave.app.domain.SocialCursor
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublicLikesTest {
    @Test fun recentUsesTrackLikesAndOnlyReadsTypedNestedTrackIds() = runBlocking {
        val api = PublicLikes { path, query ->
            assertEquals("users/42/track_likes", path)
            assertEquals(mapOf("limit" to "200", "linked_partitioning" to "1"), query.toMap())
            JSONObject("""{"collection":[
                {"created_at":"2026-12-01T10:00:00Z","kind":"like","track":{
                    "kind":"track","id":12345678901,"urn":"soundcloud:tracks:12345678901","user":{"id":4}}},
                {"id":99,"track":{"kind":"track","urn":"soundcloud:tracks:5"}},
                {"kind":"like","track":{"kind":"track","id":6,"urn":"soundcloud:tracks:7"}},
                {"kind":"like","track":{"kind":"track","id":"x"}},
                {"kind":"like","playlist":{"kind":"playlist","id":8}},
                {"kind":"like","track":null}
            ],"next_href":"?offset=other"}""")
        }
        assertEquals(setOf("12345678901", "5"), api.trackLikes(42, null).ids)
    }

    @Test fun directUserRowsAndOnlyTheOpaqueOffsetFromNextHref() = runBlocking {
        val api = PublicLikes { path, query ->
            assertEquals("tracks/10/likers", path)
            val params = query.toMap()
            assertEquals("200", params["limit"])
            if (params["offset"] == null) {
                JSONObject("""{"collection":[
                    {"kind":"user","id":8,"urn":"soundcloud:users:8","avatar_url":"https://i1.sndcdn.com/a"},
                    {"kind":"user","id":4,"urn":"soundcloud:users:5"},
                    {"kind":"user","id":"not-a-number"}, {"kind":"track","id":6}, {"id":7}
                ],"next_href":"https://api-v2.soundcloud.com/tracks/10/likers?offset=a%2Bb%3D&limit=1&extra=ignore"}""")
            } else {
                assertEquals(mapOf("limit" to "200", "linked_partitioning" to "1", "offset" to "a+b="), params)
                JSONObject("""{"collection":[{"kind":"user","urn":"soundcloud:users:9"}],"next_href":null}""")
            }
        }
        val first = api.likers(10, null)
        assertEquals(setOf("8"), first.ids)
        assertEquals(SocialCursor("offset", "a+b="), first.next)
        val last = api.likers(10, first.next)
        assertEquals(setOf("9"), last.ids)
        assertNull(last.next)
    }

    @Test fun stopsOnForeignOrMissingContinuation() = runBlocking {
        for (next in listOf("https://other.invalid/tracks/10/likers?offset=x", "/tracks/11/likers?offset=x", "?offset=", "")) {
            val api = PublicLikes { _, _ -> JSONObject("""{"collection":[],"next_href":"$next"}""") }
            assertNull(api.likers(10, null).next)
        }
    }

    @Test fun trackLikesOnlyReplaysOpaquePaginationOnTheOriginalPath() = runBlocking {
        val path = "users/42/track_likes"
        for (key in listOf("cursor", "offset")) {
            val api = PublicLikes { actual, query ->
                assertEquals(path, actual)
                if (query.size == 2) {
                    JSONObject("""{"collection":[],"next_href":"https://api-v2.soundcloud.com:443/$path?$key=ab%2B%2F%3D&limit=2&extra=x&client_id=bad"}""")
                } else {
                    assertEquals(mapOf("limit" to "200", "linked_partitioning" to "1", key to "ab+/="), query.toMap())
                    JSONObject("""{"collection":[{"track":{"kind":"track","id":123}}]}""")
                }
            }
            val next = api.trackLikes(42, null).next
            assertEquals(SocialCursor(key, "ab+/="), next)
            assertEquals(setOf("123"), api.trackLikes(42, next).ids)
        }
    }

    @Test fun trackLikesRejectsForeignOrAmbiguousContinuation() = runBlocking {
        val host = "api-v2.soundcloud.com"
        val path = "/users/42/track_likes?offset=x"
        for (href in listOf("https://$host.evil$path", "http://$host$path", "https://$host:444$path",
            "https://other@$host$path", "/users/43/track_likes?cursor=x", "/a/..$path", "?offset=x&cursor=y",
            "?offset=x&offset=y", "?cursor=", "?other=x", "?offset=x#fragment")) {
            val api = PublicLikes { _, _ -> JSONObject("""{"collection":[],"next_href":"$href"}""") }
            val result = api.trackLikes(42, null)
            assertNull(href, result.next)
            assertEquals(href, true, result.invalidContinuation)
        }
    }
}
