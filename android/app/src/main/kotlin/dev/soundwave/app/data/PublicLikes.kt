package dev.soundwave.app.data

import dev.soundwave.app.domain.TrackLikersPage
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** Public api-v2 reads only. Never follow a server-supplied URL or forward its other parameters. */
internal class PublicLikes(private val fetch: suspend (String, Array<out Pair<String, String>>) -> Any) {
    private val query = arrayOf("limit" to "200", "linked_partitioning" to "1")

    suspend fun recent(userId: Long): Set<String> {
        require(userId > 0)
        return parseSocialIds(fetch("users/$userId/track_likes", query), "tracks")
    }

    suspend fun likers(trackId: Long, offset: String?): TrackLikersPage {
        require(trackId > 0)
        val path = "tracks/$trackId/likers"
        val page = fetch(path, if (offset == null) query else query + ("offset" to offset))
        val base = "https://api-v2.soundcloud.com/$path".toHttpUrl()
        val next = (page as? JSONObject)?.text("next_href")?.let(base::resolve)
            ?.takeIf { it.isHttps && it.host == base.host && it.port == base.port && it.encodedPath == base.encodedPath }
            ?.queryParameter("offset")?.takeIf { it.isNotBlank() }
        return TrackLikersPage(parseSocialIds(page, "users"), next)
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
