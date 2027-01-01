package dev.soundwave.app.data

import dev.soundwave.app.domain.SocialCursor
import dev.soundwave.app.domain.SocialPage
import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** Public api-v2 reads only. Never follow a server-supplied URL or forward its other parameters. */
internal class PublicLikes(private val fetch: suspend (String, Array<out Pair<String, String>>) -> Any) {
    private val query = arrayOf("limit" to "200", "linked_partitioning" to "1")

    suspend fun trackLikes(userId: Long, cursor: SocialCursor?): SocialPage {
        require(userId > 0)
        return page("users/$userId/track_likes", "tracks", cursor)
    }

    suspend fun likers(trackId: Long, cursor: SocialCursor?): SocialPage {
        require(trackId > 0)
        return page("tracks/$trackId/likers", "users", cursor)
    }

    private suspend fun page(path: String, kind: String, cursor: SocialCursor?): SocialPage {
        val response = fetch(path, if (cursor == null) query else query + (cursor.key to cursor.value))
        val href = (response as? JSONObject)?.text("next_href")
        val next = href?.let { continuation(path, it) }
        return SocialPage(parseSocialIds(response, kind), next, invalidContinuation = href != null && next == null)
    }

    private fun continuation(path: String, href: String): SocialCursor? {
        // Check the raw path too: resolving dot segments must not turn a different path into ours.
        val raw = runCatching { URI(href) }.getOrNull() ?: return null
        if (raw.rawPath != "/$path" && !href.startsWith('?')) return null
        val base = "https://api-v2.soundcloud.com/$path".toHttpUrl()
        val next = base.resolve(href) ?: return null
        if (!next.isHttps || next.host != base.host || next.port != 443 || next.encodedPath != base.encodedPath ||
            raw.rawUserInfo != null || raw.fragment != null) return null
        val key = listOf("cursor", "offset").singleOrNull { it in next.queryParameterNames } ?: return null
        val value = next.queryParameterValues(key).singleOrNull() ?: return null
        return if (value.isBlank() || value.length > 2048) null else SocialCursor(key, value)
    }
}

internal fun parseSocialIds(page: Any, kind: String): Set<String> {
    val rows = (page as? JSONObject)?.getJSONArray("collection") ?: page as JSONArray
    return buildSet {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            // Likes can wrap a track. The wrapper's ID is not a track ID.
            val entity = if (kind == "tracks" && row.has("track")) row.optJSONObject("track") ?: continue else row
            if (entity.text("kind") != kind.dropLast(1)) continue
            entity.entityId(kind)?.let { add(it.toString()) }
        }
    }
}
