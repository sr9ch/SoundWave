package dev.soundwave.app.data

import dev.soundwave.app.domain.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException

internal class SoundCloudStatusException(
    val status: Int,
    val captcha: Boolean = false,
    val retryAfterMs: Long? = null,
) : Exception("SoundCloud HTTP $status")

/** Metadata only. Audio files remain in the downloads manifest. */
interface DeviceFavorites {
    suspend fun read(owner: String): List<Track>
    suspend fun write(owner: String, tracks: List<Track>)
}

internal class FileDeviceFavorites(private val directory: File) : DeviceFavorites {
    private fun file(owner: String): File {
        require(owner == "guest" || owner.toULongOrNull() != null)
        return File(directory, "favorites_$owner.json")
    }

    override suspend fun read(owner: String): List<Track> = withContext(Dispatchers.IO) {
        val target = file(owner)
        if (!target.exists()) emptyList() else parseCachedTracks(JSONArray(target.readText()))
    }

    override suspend fun write(owner: String, tracks: List<Track>) = withContext(Dispatchers.IO) {
        file(owner).replaceContents(encodeCachedTracks(tracks).toString())
    }
}

// Use identity to distinguish an unlike/re-like during a read, even in the same millisecond.
class LikeEdit(val liked: Boolean, val atMs: Long)

data class CloudLikesSnapshot(
    val tracks: List<Track> = emptyList(),
    val edits: Map<String, LikeEdit> = emptyMap(),
    val pendingAdds: List<Track> = emptyList(),
)

interface CloudLikesCache {
    suspend fun read(owner: String): CloudLikesSnapshot
    suspend fun write(owner: String, snapshot: CloudLikesSnapshot)
}

/** The list, edits awaiting a matching server snapshot and interrupted additions move together. */
internal class FileCloudLikesCache(private val directory: File) : CloudLikesCache {
    private fun file(owner: String): File {
        require(owner.toULongOrNull() != null)
        return File(directory, "cloud_likes_$owner.json")
    }

    override suspend fun read(owner: String): CloudLikesSnapshot = withContext(Dispatchers.IO) {
        val target = file(owner)
        if (!target.exists()) return@withContext CloudLikesSnapshot()
        val raw = JSONTokener(target.readText()).nextValue()
        // 1.1.4 stored a bare array of tracks.
        if (raw is JSONArray) return@withContext CloudLikesSnapshot(parseCachedTracks(raw))
        val root = raw as JSONObject
        val edits = root.getJSONArray("edits")
        CloudLikesSnapshot(
            tracks = parseCachedTracks(root.getJSONArray("tracks")),
            edits = buildMap {
                for (i in 0 until edits.length()) {
                    val edit = edits.getJSONObject(i)
                    put(edit.getString("id"), LikeEdit(edit.getBoolean("liked"), edit.getLong("at")))
                }
            },
            pendingAdds = parseCachedTracks(root.optJSONArray("pendingAdds")),
        )
    }

    override suspend fun write(owner: String, snapshot: CloudLikesSnapshot) = withContext(Dispatchers.IO) {
        val edits = JSONArray()
        snapshot.edits.forEach { (id, edit) ->
            edits.put(JSONObject().put("id", id).put("liked", edit.liked).put("at", edit.atMs))
        }
        val root = JSONObject().put("tracks", encodeCachedTracks(snapshot.tracks))
            .put("edits", edits)
            .put("pendingAdds", encodeCachedTracks(snapshot.pendingAdds))
        file(owner).replaceContents(root.toString())
    }
}

private fun File.replaceContents(contents: String) {
    val tmp = File(parentFile, "$name.tmp")
    try {
        tmp.writeText(contents)
        if (!tmp.renameTo(this)) throw IOException("Не удалось сохранить избранное")
    } finally {
        tmp.delete()
    }
}
