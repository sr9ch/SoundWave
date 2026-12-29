package dev.soundwave.app.data

import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import uniffi.sc_ffi.FfiException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** In-memory URLs for one login only. Never share signed media URLs across pairings. */
internal class PlaybackStreams(
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(val url: String, val expiresAt: Long)
    private data class Key(val id: ULong, val quality: StreamQuality)
    private val urls = ConcurrentHashMap<Key, Entry>()

    fun invalidate(id: ULong, failedUrl: String, quality: StreamQuality = StreamQuality.BEST) {
        val key = Key(id, quality)
        urls[key]?.takeIf { it.url == failedUrl }?.let { urls.remove(key, it) }
    }

    fun rememberAlternate(id: ULong, url: String, quality: StreamQuality = StreamQuality.BEST) {
        val key = Key(id, quality)
        urls[key] = Entry(url, now() + 120_000L)
    }

    suspend fun resolve(
        id: ULong,
        web: suspend () -> String,
        account: (suspend () -> String?)?,
        quality: StreamQuality = StreamQuality.BEST,
    ): String {
        val key = Key(id, quality)
        val start = now()
        val previous = urls[key]
        previous?.takeIf { it.expiresAt > start }?.let { return it.url }
        val url = try {
            web().takeIf(String::isNotBlank) ?: throw FfiException.NoStream(id)
        } catch (e: FfiException) {
            val reason = when (e) {
                is FfiException.NoStream, is FfiException.Drm -> TrackRestriction.UNSUPPORTED
                is FfiException.Preview -> TrackRestriction.PREVIEW_ONLY
                is FfiException.Auth -> throw SoundCloudStatusException(401)
                is FfiException.Network -> throw IOException("SoundCloud unavailable", e)
                is FfiException.Api -> when (val status = e.status.toInt()) {
                    403 -> if (account == null) throw SoundCloudStatusException(status) else TrackRestriction.BLOCKED
                    404, 410 -> TrackRestriction.MISSING
                    else -> throw SoundCloudStatusException(status)
                }
                else -> throw e
            }
            // A public listing may be preview-only or protected while the paired account
            // has a separate, explicitly authorized progressive or HLS rendition.
            currentCoroutineContext().ensureActive()
            val pairedUrl = try {
                account?.invoke()
            } catch (failure: SoundCloudStatusException) {
                // SoundCloud can list a rendition whose media endpoint is already gone.
                // Only treat it as unavailable once the account has exhausted all formats.
                if (failure.status != 404 && failure.status != 410) throw failure
                null
            }
            currentCoroutineContext().ensureActive()
            pairedUrl?.takeIf(String::isNotBlank) ?: throw StreamUnavailableException(reason)
        }
        currentCoroutineContext().ensureActive()
        // A slow prefetch must not overwrite an alternate selected after playback failed.
        val finished = now()
        urls.forEach { (k, entry) -> if (entry.expiresAt <= finished) urls.remove(k, entry) }
        val fresh = Entry(url, finished + if (account == null) 600_000L else 120_000L)
        return (urls.putIfAbsent(key, fresh) ?: fresh).url
    }
}
