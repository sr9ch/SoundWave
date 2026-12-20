package dev.soundwave.app.data

import dev.soundwave.app.domain.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException

internal class SoundCloudStatusException(
    val status: Int,
    val captcha: Boolean = false,
) : Exception("SoundCloud HTTP $status")

/** Metadata only. Audio files remain in the downloads manifest. */
interface DeviceFavorites {
    suspend fun read(owner: String): List<Track>
    suspend fun write(owner: String, tracks: List<Track>)
}

internal class FileDeviceFavorites(
    private val directory: File,
    private val prefix: String = "favorites",
) : DeviceFavorites {
    private fun file(owner: String): File {
        require(owner == "guest" || owner.toULongOrNull() != null)
        return File(directory, "${prefix}_$owner.json")
    }

    override suspend fun read(owner: String): List<Track> = withContext(Dispatchers.IO) {
        val target = file(owner)
        if (!target.exists()) emptyList() else parseCachedTracks(JSONArray(target.readText()))
    }

    override suspend fun write(owner: String, tracks: List<Track>) = withContext(Dispatchers.IO) {
        val target = file(owner)
        val tmp = File(directory, "${target.name}.tmp")
        try {
            tmp.writeText(encodeCachedTracks(tracks).toString())
            if (!tmp.renameTo(target)) throw IOException("Не удалось сохранить избранное")
        } finally {
            tmp.delete()
        }
    }
}
