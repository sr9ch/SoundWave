package dev.soundwave.app.data

import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.sc_ffi.FfiException
import java.io.IOException

class PlaybackStreamsTest {
    @Test fun prefetchedAndAlternateUrlsAreScopedToTheSelectedQuality() = runBlocking {
        val streams = PlaybackStreams()
        assertEquals("best", streams.resolve(7u, { "best" }, null))
        assertEquals("small", streams.resolve(7u, { "small" }, null, StreamQuality.DATA_SAVER))
        streams.rememberAlternate(7u, "other", StreamQuality.DATA_SAVER)
        assertEquals("best", streams.resolve(7u, { error("not cached") }, null))
        assertEquals("other", streams.resolve(7u, { error("not cached") }, null, StreamQuality.DATA_SAVER))
    }

    @Test fun latePrefetchKeepsTheAlternateChosenDuringResolution() = runBlocking {
        var time = 0L
        val streams = PlaybackStreams { time }
        val result = streams.resolve(7u, {
            streams.rememberAlternate(7u, "working")
            "stale"
        }, null)
        assertEquals("working", result)
        assertEquals("working", streams.resolve(7u, { error("cache miss") }, null))
        time = 120_000L
        assertEquals("renewed", streams.resolve(7u, { "renewed" }, null))
    }

    @Test fun oldFailureNeverEvictsANewerSource() = runBlocking {
        val streams = PlaybackStreams()
        assertEquals("first", streams.resolve(7u, { "first" }, null))
        streams.invalidate(7u, "first")
        assertEquals("second", streams.resolve(7u, { "second" }, null))
        streams.rememberAlternate(7u, "alternate")
        streams.invalidate(7u, "second")
        assertEquals("alternate", streams.resolve(7u, { "third" }, null))
    }

    @Test fun pairedPlaybackChecksExplicitAccountFormatsWhenWebHasNoFullStream() = runBlocking {
        for (error in listOf(
            FfiException.Drm(7u), FfiException.Preview(7u), FfiException.NoStream(7u),
            FfiException.Api(403u, ""), FfiException.Api(404u, ""), FfiException.Api(410u, ""),
        )) {
            val streams = PlaybackStreams()
            val url = streams.resolve(7u, { throw error }, { "account-stream" })
            assertEquals("account-stream", url)
        }
    }

    @Test fun accountRestrictionsTakePriorityAndEmptyResponsesKeepOriginalReason() = runBlocking {
        val streams = PlaybackStreams()
        val protected = runCatching { streams.resolve(7u, { throw FfiException.Drm(7u) }, { null }) }
        assertEquals(TrackRestriction.UNSUPPORTED, (protected.exceptionOrNull() as StreamUnavailableException).reason)
        val region = runCatching {
            streams.resolve(7u, { throw FfiException.NoStream(7u) }, {
                throw StreamUnavailableException(TrackRestriction.REGION)
            })
        }
        assertEquals(TrackRestriction.REGION, (region.exceptionOrNull() as StreamUnavailableException).reason)
        val preview = runCatching { streams.resolve(7u, { throw FfiException.Preview(7u) }, null) }
        assertEquals(TrackRestriction.PREVIEW_ONLY, (preview.exceptionOrNull() as StreamUnavailableException).reason)
    }

    @Test fun onlyMissingAccountRenditionsAreSkippableAfterAllFormatsFail() = runBlocking {
        val streams = PlaybackStreams()
        for (status in listOf(404, 410, 401, 403, 429, 503)) {
            val attempted = mutableListOf<String>()
            val failure = runCatching {
                streams.resolve(7u, { throw FfiException.Drm(7u) }, {
                    resolveMobileMediaUrl(listOf("progressive", "hls")) {
                        attempted.add(it)
                        throw SoundCloudStatusException(status)
                    }
                })
            }.exceptionOrNull()
            if (status == 404 || status == 410) {
                assertEquals(listOf("progressive", "hls"), attempted)
                assertEquals(TrackRestriction.UNSUPPORTED, (failure as StreamUnavailableException).reason)
            } else {
                assertEquals(listOf("progressive"), attempted)
                assertEquals(status, (failure as SoundCloudStatusException).status)
            }
        }
    }

    @Test fun prefetchReusesAccountStreamOnlyWithinTheSameSessionAndTtl() = runBlocking {
        var now = 0L
        var requests = 0
        val account = PlaybackStreams { now }
        suspend fun load(streams: PlaybackStreams) =
            streams.resolve(7u, { throw FfiException.Drm(7u) }, { "url-${++requests}" })
        assertEquals("url-1", load(account))
        now += 5_000L
        assertEquals("url-1", load(account))
        assertEquals("url-2", load(PlaybackStreams { now }))
        now += 120_000L
        assertEquals("url-3", load(account))
    }

    @Test fun accountIsNotQueriedOnNetworkAuthOrRateLimitErrors() = runBlocking {
        val streams = PlaybackStreams()
        for (error in listOf(
            FfiException.Auth(""), FfiException.Api(401u, ""), FfiException.Api(429u, ""),
            FfiException.Api(503u, ""), FfiException.Network(""),
        )) {
            val failure = runCatching {
                streams.resolve(7u, { throw error }, { error("Unexpected account request") })
            }.exceptionOrNull()
            when (error) {
                is FfiException.Network -> assertTrue(failure is IOException)
                is FfiException.Api -> assertEquals(error.status.toInt(), (failure as SoundCloudStatusException).status)
                else -> assertEquals(401, (failure as SoundCloudStatusException).status)
            }
        }
    }
}
