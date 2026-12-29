package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.PairedPlaylists
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.StreamUnavailableException
import dev.soundwave.app.data.WebMutationClient.Result
import dev.soundwave.app.data.allowedStreamPaths
import dev.soundwave.app.data.mediaTarget
import dev.soundwave.app.data.mobileRequestUrl
import dev.soundwave.app.data.previewPaths
import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PairedPlaylistsTest {
    private fun paired(
        get: suspend (String) -> Result,
        post: suspend (String, String) -> Result = { _, _ -> error("Unexpected POST") },
    ) = PairedPlaylists(apiV2 = { error("No web API needed for pairing") }, mobile = get, mobilePost = post)

    private val onePost = Result(200, """{"collection":[{"playlist_post":{"target_urn":"soundcloud:playlists:42"}}]}""")
    private val metadata = Result(200, """{"collection":[{"urn":"soundcloud:playlists:42","title":"personal",
        "sharing":"private","track_count":2,"_embedded":{"user":{"username":"owner"}}}]}""")

    @Test fun profilePostsSeparateUploadsFromRepostsAndKeepServerOrderWithoutAddingLikes() = runBlocking {
        val route = "/you/posts_and_reposts/tracks"
        val source = paired(get = { path ->
            when (path) {
                "$route?limit=50" -> Result(200, """{"collection":[
                    {"track_repost":{"target_urn":"soundcloud:tracks:9"}},
                    {"track_post":{"target_urn":"soundcloud:tracks:8"}}],
                    "_links":{"next":{"href":"https://example.invalid/ignored?cursor=b&other=unused"}}}""")
                "$route?cursor=b" -> Result(200, """{"collection":[
                    {"track_repost":{"target_urn":"soundcloud:tracks:9"}},
                    {"track_repost":{"target_urn":"soundcloud:tracks:6"}},
                    {"track_repost":{"target_urn":"soundcloud:tracks:7"}}]}""")
                else -> error("Unexpected route")
            }
        }, post = { path, body ->
            assertEquals("/tracks/fetch", path)
            assertEquals(4, JSONObject(body).getJSONArray("urns").length())
            Result(200, """{"collection":[{"id":7,"title":"Seven"},{"id":9,"title":"Nine"},
                {"id":8,"title":"Private upload","sharing":"private"}]}""")
        })
        val posts = source.profilePosts()
        assertEquals(listOf("8"), posts.uploads.map { it.id })
        assertEquals(listOf("9", "6", "7"), posts.reposts.map { it.id })
        assertEquals(TrackRestriction.MISSING, posts.reposts[1].restriction)
        assertFalse(posts.reposts.any { it.isLiked })
    }

    @Test fun mobilePairingResolvesPostsThenLikesWithoutRepostsAlbumsOrDuplicates() = runBlocking {
        val source = paired(get = { path ->
            assertEquals("/you/posts_and_reposts/playlists?limit=50", path)
            Result(200, """{"collection":[
                {"playlist_post":{"target_urn":"soundcloud:playlists:42"}},
                {"playlist_repost":{"target_urn":"soundcloud:playlists:50"}},
                {"playlist_post":{"target_urn":"soundcloud:tracks:9"}}],"_links":{}}""")
        }, post = { path, body ->
            when (path) {
                "/playlists/fetch" -> {
                    val urns = JSONObject(body).getJSONArray("urns")
                    if (urns.length() == 1) {
                        assertEquals("soundcloud:playlists:42", urns.getString(0))
                        metadata
                    } else {
                        assertEquals(3, urns.length())
                        Result(200, """{"collection":[
                            {"urn":"soundcloud:system-playlists:artist-stations:12","title":"radio","feature_name":"artist-stations"},
                            {"urn":"soundcloud:playlists:30","title":"album","is_album":true},
                            {"urn":"soundcloud:playlists:29","title":"saved"}]}""")
                    }
                }
                "/you/update_collections/v2" -> {
                    assertEquals(0, JSONObject(body).getJSONObject("snapshot").getJSONObject("likes").getJSONArray("playlists").length())
                    Result(200, """{"collections_updates":{"likes":{"playlists":[
                        {"action":"add","target_urn":"soundcloud:playlists:42"},
                        {"action":"ADD","target_urn":"soundcloud:playlists:29"},
                        {"action":"add","target_urn":"soundcloud:playlists:25"},
                        {"action":"remove","target_urn":"soundcloud:playlists:25"},
                        {"action":"add","target_urn":"soundcloud:playlists:30"},
                        {"action":"add","target_urn":"soundcloud:system-playlists:artist-stations:12"}]}}}""")
                }
                else -> error("Unexpected request")
            }
        })
        val sets = source.library(null)
        assertEquals(listOf("personal", "saved", "radio"), sets.map { it.title })
        assertEquals(listOf(true, false, false), sets.map { it.canEdit })
        assertEquals("owner", sets.first().curator)
        assertTrue(sets.first().isPartial)
        assertTrue(sets.last().isStation)
    }

    @Test fun privatePlaylistsMatchNumericMetadataEvenWithoutUrn() = runBlocking {
        val source = paired(get = { onePost }, post = { path, _ ->
            when (path) {
                "/playlists/fetch" -> Result(200, """{"collection":[
                    {"id":91,"title":"other"},{"id":42,"title":"mine","sharing":"private"}]}""")
                "/you/update_collections/v2" -> Result(200, """{"collections_updates":{"likes":{"playlists":[]}}}""")
                else -> error("Unexpected POST")
            }
        })
        val playlist = source.library(7).single()
        assertEquals("42", playlist.id)
        assertTrue(playlist.canEdit)
    }

    @Test fun laterPostsFailureKeepsTheFirstPageOfPrivatePlaylists() = runBlocking {
        val source = paired(get = { path ->
            if (path.endsWith("?cursor=b")) Result(503, "") else Result(200, """{
                "collection":[{"playlist_post":{"target_urn":"soundcloud:playlists:42"}}],
                "_links":{"next":{"href":"?cursor=b"}}}""")
        }, post = { path, _ ->
            assertEquals("/playlists/fetch", path)
            metadata
        })
        assertEquals("42", source.library(7).single().id)
    }

    @Test fun paginatedPostsAndLikesAreBatchedAndKeepTheirOrder() = runBlocking {
        val batches = mutableListOf<Int>()
        var pages = 0
        val source = paired(get = { path ->
            if (path.endsWith("?cursor=b")) onePost else Result(200, """{"collection":[],"_links":{"next":{
                "href":"https://unrelated.example/different?cursor=b&client_id=no&access_token=no"}}}""")
        }, post = { path, body ->
            when (path) {
                "/you/update_collections/v2" -> Result(404, "")
                "/you/update_collections/v3" -> {
                    pages++
                    if (pages == 1) {
                        val likes = (1..11).joinToString(",") { """{"action":"add","target_urn":"soundcloud:playlists:$it"}""" }
                        Result(200, """{"collections_updates":{"likes":{"playlists":[$likes]}},"cursor":{"playlists":{"timestamp":"1"}}}""")
                    } else {
                        assertEquals("1", JSONObject(body).getJSONObject("cursor").getJSONObject("playlists").getString("timestamp"))
                        Result(200, """{"collections_updates":{"likes":{"playlists":[{"action":"add","target_urn":"soundcloud:playlists:12"}]}}}""")
                    }
                }
                "/playlists/fetch" -> {
                    val urns = JSONObject(body).getJSONArray("urns")
                    batches.add(urns.length())
                    val items = (0 until urns.length()).reversed().joinToString(",") {
                        """{"urn":"${urns.getString(it)}","title":"set"}"""
                    }
                    Result(200, """{"collection":[$items]}""")
                }
                else -> error("Unexpected request")
            }
        })
        assertEquals(listOf("42") + (1..12).map(Int::toString), source.library(7).map { it.id })
        assertEquals(listOf(1, 10, 2), batches)
        assertEquals(2, pages)
    }

    @Test fun mobileInfoReadsNestedTrackPagesPreservesDuplicatesAndReportsUnavailableSlots() = runBlocking {
        val source = paired(get = { path ->
            when (path) {
                "/playlists/soundcloud:playlists:42/info" -> Result(200, """{
                    "playlist":{"urn":"soundcloud:playlists:42","title":"personal","track_count":5},
                    "tracks":{"collection":[{"urn":"soundcloud:tracks:1","title":"first",
                        "artwork_url_template":"https://img.example/cover-{size}.jpg",
                        "_embedded":{"user":{"username":"artist"},"stats":{"playback_count":12}}},
                        {"urn":"soundcloud:tracks:2","title":"preview","policy":"SNIP"}],
                        "_links":{"next":{"href":"https://other.example/unused?offset=2&secret_token=no"}}}}
                """)
                "/playlists/soundcloud:playlists:42/tracks?offset=2" -> Result(200, """{"collection":[
                    {"urn":"soundcloud:tracks:3","title":"second"},
                    {"urn":"soundcloud:tracks:1","title":"first"},
                    {"urn":"soundcloud:tracks:4","title":"blocked","policy":"BLOCK"}],
                    "_links":{"next":{"href":"?offset=2"}}}""")
                else -> error("Unexpected GET")
            }
        })
        val set = checkNotNull(source.playlist("42"))
        assertEquals(listOf("1", "3", "1"), set.trackIds)
        assertEquals(2, set.unavailableTrackCount)
        assertFalse(set.isPartial)
        assertEquals("artist", set.tracks.first().artist)
        assertEquals(12L, set.tracks.first().playsCount)
        assertEquals("https://img.example/cover-large.jpg", set.tracks.first().artworkUrl)
    }

    @Test fun mobileDetailFillsTrackReferencesInOrderAndSkipsRestrictedSlots() = runBlocking {
        val source = paired(get = { path ->
            when (path) {
                "/playlists/soundcloud:playlists:42/info" -> Result(200, """{
                    "playlist":{"id":42,"title":"personal","track_count":10},
                    "tracks":{"collection":[{"id":1,"title":"first"},{"urn":"soundcloud:tracks:2"},
                        {"id":3},{"id":2},{"id":4,"policy":"SNIP"},{"id":5,"policy":"BLOCK"},
                        {"id":6,"snipped":true},{"id":7,"blocked":true},
                        {"id":8,"title":"preview","snipped":true},{"id":9,"title":"blocked","blocked":true}]}}""")
                else -> error("Unexpected GET: $path")
            }
        }, post = { path, body ->
            assertEquals("/tracks/fetch", path)
            val urns = JSONObject(body).getJSONArray("urns")
            assertEquals(listOf("soundcloud:tracks:2", "soundcloud:tracks:3"), List(urns.length()) { urns.getString(it) })
            Result(200, """{"collection":[
                {"id":3,"title":"third"},{"urn":"soundcloud:tracks:2","title":"second"}]}""")
        })
        val playlist = checkNotNull(source.playlist("42"))
        assertEquals(listOf("1", "2", "3", "2"), playlist.trackIds)
        assertEquals(6, playlist.unavailableTrackCount)
        assertFalse(playlist.isPartial)
    }

    @Test fun laterTrackFailureKeepsLoadedSongsAndAllowsRetry() = runBlocking {
        val source = paired(get = { path ->
            if (path.endsWith("/info")) Result(200, """{
                "playlist":{"id":42,"title":"personal","track_count":2},
                "tracks":{"collection":[{"id":1,"title":"first"}],"_links":{"next":{"href":"?offset=1"}}}}""")
            else Result(503, "")
        })
        val playlist = checkNotNull(source.playlist("42"))
        assertEquals(listOf("1"), playlist.trackIds)
        assertTrue(playlist.isPartial)
        assertEquals(0, playlist.unavailableTrackCount)
    }

    @Test fun pairedAlbumUsesOnlyExplicitMobileExcerpts() = runBlocking {
        val track = """{"urn":"soundcloud:tracks:7","title":"Intro","snipped":true,"policy":"SNIP",
            "snip_duration":30000,"full_duration":275435,"media":{"transcodings":[
                {"snipped":true,"format":{"protocol":"hls"},
                 "url":"https://api-mobile.soundcloud.com/media/7/abc/preview/hls"},
                {"snipped":false,"format":{"protocol":"progressive"},
                 "url":"https://api-mobile.soundcloud.com/media/7/abc/stream/progressive"}]}}"""
        val source = paired(get = {
            Result(200, """{"playlist":{"id":42,"title":"Album","track_count":1},"tracks":{"collection":[$track]}}""")
        }, post = { path, _ ->
            assertEquals("/tracks/fetch", path)
            Result(200, """{"collection":[$track]}""")
        })
        val album = checkNotNull(source.playlist("42"))
        assertEquals(0, album.unavailableTrackCount)
        assertTrue(album.tracks.single().isPreview)
        assertEquals(30_000L, album.tracks.single().durationMs)
        assertEquals(listOf("/media/7/abc/preview/hls"), source.previewPaths(7))
        assertTrue(source.previewPaths(8).isEmpty())
        assertTrue(JSONObject(track).put("blocked", true).previewPaths().isEmpty())
        assertTrue(JSONObject(track.replace("api-mobile.soundcloud.com", "other.example")).previewPaths().isEmpty())
        assertTrue(JSONObject(track.replace("/preview/", "/stream/")).previewPaths().isEmpty())
    }

    @Test fun modernAudioTargetsStayOnTheMediaCdnAndSeparateFromPreviews() {
        val cdn = "https://playback.media-streaming.soundcloud.cloud"
        val low = "$cdn/96/playlist.m3u8"
        val high = "$cdn/160/playlist.m3u8?x=3"
        val rows = JSONObject().put("hls_aac_160_url", high).put("hls_aac_96_url", low)
        assertEquals(high, rows.mediaTarget(false).toString())
        assertEquals(low, rows.mediaTarget(false, quality = StreamQuality.DATA_SAVER).toString())
        assertEquals(low, rows.mediaTarget(false, high.substringBefore('?') + "?x=1").toString())
        assertEquals(null, rows.mediaTarget(true, high))
        assertEquals(null, rows.mediaTarget(true))
        rows.put("hls_aac_160_url", "$cdn.example.org/path")
        assertEquals(low, rows.mediaTarget(false).toString())
        rows.put("hls_aac_96_url", "http://cf-media.sndcdn.com/untrusted")
        rows.put("preview_mp3_128_url", "https://cf-preview-media.sndcdn.com/clip")
        assertEquals(null, rows.mediaTarget(false))
        val clip = "https://cf-preview-media.sndcdn.com/clip"
        assertEquals(clip, rows.put("url", clip).mediaTarget(true).toString())
    }

    @Test fun streamRequestsKeepEncodedParametersAndIncludeOneClientId() {
        val base = "https://api-mobile.soundcloud.com"
        val path = "/tracks/soundcloud:tracks:7/streams/https"
        val track = JSONObject().put("id", 7).put("policy", "ALLOW")
            .put("stream_url", "$base$path?format=json&app_version=123&app_locale=en%2DUS&client_id=")
        val target = mobileRequestUrl(base, track.allowedStreamPaths().single(), "test")
        assertEquals(path, target.encodedPath)
        assertEquals("format=json&app_version=123&app_locale=en%2DUS&client_id=test", target.encodedQuery)
        val media = mobileRequestUrl(base, "/media/7/a/stream/hls?other_client_id=x&quality=hi%2Blow", "test")
        assertEquals("other_client_id=x&quality=hi%2Blow&client_id=test", media.encodedQuery)
        assertEquals(listOf("test"), mobileRequestUrl(base, "$path?client_id=x&client_id=y", "test")
            .queryParameterValues("client_id"))
        track.put("stream_url", "$base$path?format=json&token=bad")
        assertTrue(track.allowedStreamPaths().isEmpty())
    }

    @Test fun accountPrefersHlsAndKeepsTheOriginalPaths() {
        val track = JSONObject("""{"id":7,"access":"playable","media":{"transcodings":[
            {"format":{"protocol":"progressive"},"url":"https://api-mobile.soundcloud.com/media/7/a/stream/progressive"},
            {"format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/7/b/stream/hls?format=json"},
            {"preset":"aac_96k","format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/7/c/stream/hls"},
            {"preset":"aac_160k","format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/7/d/stream/hls"}
        ]}}""")
        assertEquals(
            listOf(
                "/media/7/d/stream/hls", "/media/7/c/stream/hls",
                "/media/7/b/stream/hls?format=json", "/media/7/a/stream/progressive",
            ),
            track.allowedStreamPaths(),
        )
        assertEquals("/media/7/c/stream/hls", track.allowedStreamPaths(StreamQuality.DATA_SAVER).first())
        assertTrue(track.put("policy", "BLOCK").allowedStreamPaths().isEmpty())
        assertTrue(track.put("policy", "ALLOW").put("access", "preview").allowedStreamPaths().isEmpty())
    }

    @Test fun possibleRegionRequiresProtectedAlternativesAndAllOpenEndpointsMissing() = runBlocking {
        for (id in listOf(327L, 3_900_000_123L)) {
            val row = JSONObject("""{"id":$id,"policy":"MONETIZE","media":{"transcodings":[
                {"format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/$id/a/stream/hls"},
                {"format":{"protocol":"progressive"},"url":"https://api-mobile.soundcloud.com/media/$id/b/stream/progressive"},
                {"format":{"protocol":"ctr-encrypted-hls"}}
            ]},"stream_url":"https://api-mobile.soundcloud.com/tracks/soundcloud:tracks:$id/streams/https"}""")
            val source = paired(get = { error("Unexpected GET") }, post = { _, _ -> Result(200, "[$row]") })
            var attempts = 0
            val denied = runCatching {
                source.fullStreamUrl(id) { attempts++; throw SoundCloudStatusException(404) }
            }.exceptionOrNull()
            assertEquals(3, attempts)
            assertEquals(TrackRestriction.POSSIBLE_REGION, (denied as StreamUnavailableException).reason)
            assertEquals("ok", source.fullStreamUrl(id) {
                if (it.startsWith("/media/")) throw SoundCloudStatusException(404)
                "ok"
            })
            for (status in listOf(401, 403, 410, 429, 503)) {
                val failure = runCatching { source.fullStreamUrl(id) { throw SoundCloudStatusException(status) } }
                assertEquals(status, (failure.exceptionOrNull() as SoundCloudStatusException).status)
            }
            val mixed = runCatching {
                source.fullStreamUrl(id) {
                    if (it.endsWith("hls")) throw java.io.IOException()
                    throw SoundCloudStatusException(404)
                }
            }
            assertTrue(mixed.exceptionOrNull() is java.io.IOException)
            row.getJSONObject("media").getJSONArray("transcodings").remove(2)
            val plain = runCatching { source.fullStreamUrl(id) { throw SoundCloudStatusException(404) } }
            assertEquals(404, (plain.exceptionOrNull() as SoundCloudStatusException).status)
            row.put("geo_blocked", true)
            val geo = runCatching { source.fullStreamUrl(id) { error("No audio request on explicit block") } }
            assertEquals(TrackRestriction.REGION, (geo.exceptionOrNull() as StreamUnavailableException).reason)
        }
    }

    @Test fun accountStreamsOnlyUseAuthorizedFullFormatsForTheRequestedTrack() = runBlocking {
        val track = JSONObject("""{"id":7,"policy":"ALLOW","media":{"transcodings":[
            {"format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/7/abc/stream/hls"},
            {"format":{"protocol":"ctr-hls"},"url":"https://api-mobile.soundcloud.com/media/7/ctr/stream/hls"},
            {"format":{"protocol":"hls"},"url":"https://other.example/media/7/abc/stream/hls"},
            {"format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/7/abc/preview/hls"},
            {"snipped":true,"format":{"protocol":"hls"},"url":"https://api-mobile.soundcloud.com/media/7/clip/stream/hls"}
        ]}}""")
        val source = paired(get = { error("Unexpected GET") }, post = { path, _ ->
            assertEquals("/tracks/fetch", path)
            Result(200, """{"collection":[$track]}""")
        })
        assertEquals(listOf("/media/7/abc/stream/hls"), source.fullTrack(7).allowedStreamPaths())
        assertTrue(source.previewPaths(7).isEmpty())
        val base = "https://api-mobile.soundcloud.com"
        val path = "/tracks/soundcloud:tracks:7/streams/https"
        for (invalid in listOf(
            "https://example.org$path", "$base$path?token=bad", "$base$path/extra",
            "$base${path.replace(":7", ":8")}", "$base${path.replace("/https", "/preview")}",
        )) {
            track.put("stream_url", invalid)
            assertEquals(listOf("/media/7/abc/stream/hls"), source.fullTrack(7).allowedStreamPaths())
        }
        track.put("stream_url", "$base$path")
        assertEquals(listOf("/media/7/abc/stream/hls", path), source.fullTrack(7).allowedStreamPaths())
        suspend fun restriction(id: Long) = (runCatching { source.fullTrack(id) }
            .exceptionOrNull() as StreamUnavailableException).reason
        assertEquals(TrackRestriction.MISSING, restriction(8))
        track.put("policy", "SNIP")
        assertEquals(TrackRestriction.PREVIEW_ONLY, restriction(7))
        track.put("policy", "BLOCK")
        assertEquals(TrackRestriction.BLOCKED, restriction(7))
        track.put("policy", "ALLOW").put("geo_blocked", true)
        assertEquals(TrackRestriction.REGION, restriction(7))
    }

    @Test fun genrePlaylistReadsAccountRankingInOrderAcrossPages() = runBlocking {
        val urn = "soundcloud:system-playlists:trending-by-genre:hip-hop"
        val source = paired(get = { path ->
            when (path) {
                "/playlists/$urn/info" -> Result(200, """{"playlist":{"urn":"$urn"},"tracks":{
                    "collection":[{"urn":"soundcloud:tracks:9"},{"id":4,"policy":"SNIP"}],
                    "_links":{"next":{"href":"?cursor=two"}}}}""")
                "/playlists/$urn/tracks?cursor=two" -> Result(200, """{"collection":[{"id":4},{"id":1}]}""")
                else -> error("Unexpected path")
            }
        })
        assertEquals(listOf(9L, 4L, 1L), source.chartIds("hip-hop", 3))
        assertEquals(null, source.chartIds("bad/path", 3))
        assertEquals(null, paired(get = { Result(404, "") }).chartIds("hip-hop", 3))
        assertEquals(null, paired(get = { Result(200, """{"playlist":{"id":10}}""") }).chartIds("hip-hop", 3))
        val interrupted = paired(get = { path ->
            if (path.endsWith("/info")) Result(200, """{"playlist":{"urn":"$urn"},"tracks":{
                "collection":[{"id":9}],"_links":{"next":{"href":"?cursor=two"}}}}""")
            else Result(503, "")
        })
        assertEquals(null, interrupted.chartIds("hip-hop", 3))
    }

    @Test fun pairedStationUsesItsFullUrn() = runBlocking {
        val id = "soundcloud:system-playlists:artist-stations:12"
        val source = paired(get = { path ->
            assertEquals("/playlists/$id/info", path)
            Result(200, """{"playlist":{"urn":"$id","title":"station"},"tracks":{"collection":[]}}""")
        })
        assertFalse(checkNotNull(source.playlist(id)).canEdit)
        assertEquals(null, source.playlist("$id/other"))
    }

    @Test fun savedRateLimitDoesNotHidePreviouslyFetchedPrivatePlaylists() = runBlocking {
        val source = paired(get = { onePost }, post = { path, _ ->
            if (path == "/playlists/fetch") metadata else Result(429, "")
        })
        assertEquals("42", source.library(7).single().id)
    }

    @Test fun cancellationAndThrottlingDoNotRetryOtherRoutes() = runBlocking {
        val source = paired(get = { Result(429, "") })
        val failure = runCatching { source.library(7) }.exceptionOrNull()
        assertEquals(429, (failure as SoundCloudStatusException).status)
        val cancelled = paired(get = { onePost }, post = { path, _ ->
            if (path == "/playlists/fetch") metadata else throw CancellationException()
        })
        assertTrue(runCatching { cancelled.library(7) }.exceptionOrNull() is CancellationException)
    }

    @Test fun emptyPersonalCollectionStillLoadsSavedPlaylists() = runBlocking {
        val source = paired(get = { Result(200, """{"collection":[]}""") }, post = { path, _ ->
            if (path == "/playlists/fetch") metadata else Result(200, """{"collections_updates":{"likes":{
                "playlists":[{"action":"add","target_urn":"soundcloud:playlists:42"}]}}}""")
        })
        assertFalse(source.library(7).single().canEdit)
    }

    private fun legacy(apiV2: suspend (String) -> Result, mobile: suspend (String) -> Result) =
        PairedPlaylists(
            apiV2 = apiV2,
            mobile = { path ->
                if (path.startsWith("/you/") || path.endsWith("/info")) Result(404, "") else mobile(path)
            },
            mobilePost = { _, _ -> error("Unexpected POST") },
        )

    @Test fun libraryIncludesPrivateAndSavedPlaylistsInOrderAcrossPages() = runBlocking {
        val paths = mutableListOf<String>()
        val source = legacy(apiV2 = { path ->
            paths.add(path)
            if (paths.size == 1) Result(200, """{
                "collection": [
                    {"type":"playlist","playlist":{"id":12,"title":"old","sharing":"private",
                        "user":{"id":7},"track_count":2,"tracks":[{"id":8,"title":"Track"},{"id":9}]}},
                    {"type":"playlist-like","playlist":{"urn":"soundcloud:playlists:15","title":"saved",
                        "user":{"urn":"soundcloud:users:9"}}},
                    {"kind":"track","id":17,"title":"Not a playlist"}
                ],"next_href":"https://api-v2.soundcloud.com/me/library/all?offset=50&client_id=unused"
            }""") else Result(200, """{
                "collection":[{"id":12,"title":"duplicate"},
                    {"system_playlist":{"kind":"system-playlist","title":"Playback",
                        "urn":"soundcloud:system-playlists:playback:12"}}],"next_href":null
            }""")
        }, mobile = { error("Unexpected fallback") })
        val list = source.library(7)
        assertEquals(listOf("old", "saved", "Playback"), list.map { it.title })
        assertTrue(list.first().canEdit)
        assertTrue(list.first().isPartial)
        assertFalse(list[1].canEdit)
        assertFalse(list.last().canEdit)
        assertEquals("soundcloud:system-playlists:playback:12", list.last().id)
        assertEquals(2, paths.size)
        assertTrue(paths.all { it.startsWith("/me/library/all?") })
        assertTrue(paths.last().contains("offset=50"))
        assertFalse(paths.last().contains("client_id"))
    }

    @Test fun mobileFallbackReadsOwnPrivateSetsWithUrns() = runBlocking {
        val source = legacy(apiV2 = { Result(404, "") }, mobile = { path ->
            assertTrue(path.startsWith("/me/playlists?"))
            Result(200, """[{"urn":"soundcloud:playlists:42","sharing":"private","title":"phonk"}]""")
        })
        val list = source.library(null)
        assertEquals("42", list.single().id)
        assertTrue(list.single().canEdit)
    }

    @Test fun emptyLibraryChecksOwnPrivateSetsBeforeReportingNoPlaylists() = runBlocking {
        val source = legacy(apiV2 = { Result(200, """{"collection":[]}""") }, mobile = { path ->
            assertTrue(path.startsWith("/me/playlists?"))
            Result(200, """{"collection":[{"id":33,"title":"private set","sharing":"private"}]}""")
        })
        assertEquals("33", source.library(7).single().id)
    }

    @Test fun rejectedSessionDoesNotLookLikeAnEmptyLibrary() = runBlocking {
        val source = legacy(apiV2 = { Result(401, "") }, mobile = { Result(401, "") })
        val exception = runCatching { source.library(7) }.exceptionOrNull()
        assertEquals(401, (exception as SoundCloudStatusException).status)
    }

    @Test fun privateDetailHydratesTrackStubsInBatchesWithoutLosingOrderOrRepeats() = runBlocking {
        val ids = (1..55).toList() + 1
        val stubs = ids.joinToString(",") { """{"urn":"soundcloud:tracks:$it"}""" }
        val batches = mutableListOf<Int>()
        val source = legacy(apiV2 = { path ->
            if (path == "/playlists/42") {
                Result(200, """{"id":42,"title":"random","track_count":57,
                    "tracks":[{"id":88,"title":"first"},$stubs]}""")
            } else {
                assertTrue(path.startsWith("/tracks?ids="))
                val batch = path.substringAfter('=').split(',')
                batches.add(batch.size)
                Result(200, batch.reversed().joinToString(",", "[", "]") { """{"id":$it,"title":"song $it"}""" })
            }
        }, mobile = { error("Unexpected fallback") })
        val playlist = checkNotNull(source.playlist("42"))
        assertEquals(listOf(50, 5), batches)
        assertEquals(listOf("88") + ids.map { it.toString() }, playlist.trackIds)
        assertFalse(playlist.isPartial)
    }
}
