package dev.soundwave.app.data

import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import uniffi.sc_ffi.FfiException
import uniffi.sc_ffi.FfiResolved
import uniffi.sc_ffi.FfiTrack

private val linkPattern = Regex("""(?i)://|(?:^|\s)(?:https?:|//|www\.|(?:[a-z0-9-]+\.)+[a-z]{2,}/)""")
private val trackPattern = Regex("""(?i)https://(?:www\.|m\.)?soundcloud\.com/([a-z0-9_-]+/[a-z0-9_-]+)/?""")

internal fun looksLikeLink(query: String): Boolean = linkPattern.containsMatchIn(query)

/** Rebuild a public permalink. Never pass a pasted query, fragment or private path to the catalog. */
internal fun publicTrackLink(query: String): String? {
    val base = query.trim().substringBefore('?').substringBefore('#')
    val path = trackPattern.matchEntire(base)?.groupValues?.get(1) ?: return null
    return "https://soundcloud.com/$path"
}

internal suspend fun resolveTrackLink(
    query: String,
    resolve: suspend (String) -> FfiResolved,
    accountTrack: (suspend (Long) -> JSONObject?)? = null,
): Track? {
    val link = publicTrackLink(query) ?: return null
    val resolved = try {
        resolve(link)
    } catch (e: FfiException.Api) {
        if (e.status.toInt() in listOf(404, 410)) return null
        throw SoundCloudStatusException(e.status.toInt())
    }
    val web = (resolved as? FfiResolved.Track)?.v1 ?: return null
    val id = web.id.toLong().takeIf { it > 0L } ?: return null
    if (!web.secretToken.isNullOrEmpty()) return null
    val original = web.toUi().copy(permalinkUrl = link, restriction = web.linkRestriction())
    if (accountTrack == null) return original

    // The anonymous listing can be protected or preview-only while the account
    // supplies an ordinary rendition. Only look up the exact track returned by resolve.
    currentCoroutineContext().ensureActive()
    val row = try {
        accountTrack(id)?.takeIf { it.trackId() == id }
    } catch (e: SoundCloudStatusException) {
        when (e.status) {
            403 -> return original.copy(restriction = TrackRestriction.BLOCKED)
            404, 410 -> null
            else -> throw e
        }
    } ?: return original.copy(restriction = original.restriction ?: TrackRestriction.MISSING)

    val paired = parseJsonTrack(row, allowPreviews = true, keepUnavailable = true)
    val restriction = when {
        paired?.isPreview == true -> null
        paired?.restriction != null -> paired.restriction
        row.trackRestriction() != null -> row.trackRestriction()
        row.allowedStreamPaths().isEmpty() -> TrackRestriction.UNSUPPORTED
        else -> null
    }
    return (paired ?: original).copy(permalinkUrl = link, restriction = restriction)
}

private fun FfiTrack.linkRestriction(): TrackRestriction? = when {
    policy == "BLOCK" -> TrackRestriction.BLOCKED
    isSnippet || policy == "SNIP" -> TrackRestriction.PREVIEW_ONLY
    !streamable -> TrackRestriction.BLOCKED
    policy !in setOf("ALLOW", "MONETIZE", "AD_SUPPORTED") -> TrackRestriction.UNSUPPORTED
    transcodings.none { !it.drm && !it.snipped && !it.preset.startsWith("abr") &&
        it.protocol in setOf("progressive", "hls")
    } -> TrackRestriction.UNSUPPORTED
    else -> null
}
