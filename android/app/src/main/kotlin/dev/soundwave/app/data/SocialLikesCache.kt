package dev.soundwave.app.data

import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.SocialCursor
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

internal data class ProfileLikes(
    val trackIds: Set<String>,
    val headComplete: Boolean,
    val syncedAtMs: Long,
    val resume: SocialCursor? = null,
)

/** Blocking operations, called on the session's IO dispatcher. Only the roster confirms follows. */
internal interface SocialLikesCache {
    fun followings(owner: String): List<ArtistSummary>
    fun retain(owner: String, following: List<ArtistSummary>)
    fun read(owner: String, id: String): ProfileLikes?
    fun write(owner: String, id: String, likes: ProfileLikes)
}

/** One atomic roster and independent profile checkpoints: never rewrite the whole index per page. */
internal class FileSocialLikesCache(private val directory: File) : SocialLikesCache {
    private fun numeric(id: String): Long = id.toLong().also { require(it > 0 && it.toString() == id) }
    private fun folder(owner: String) = File(directory, "social_v1_${numeric(owner)}")
    private fun profile(owner: String, id: String): File {
        require(id != owner)
        return File(folder(owner), "${numeric(id)}.likes")
    }

    override fun followings(owner: String): List<ArtistSummary> {
        val file = File(folder(owner), "following")
        if (!file.isFile) return emptyList()
        return DataInputStream(file.inputStream().buffered()).use { input ->
            buildList {
                repeat(input.readInt()) {
                    val id = input.readLong()
                    val name = input.readUTF()
                    val handle = input.readUTF()
                    val avatar = input.readUTF().ifBlank { null }
                    if (id > 0 && id.toString() != owner) add(ArtistSummary(id.toString(), name, handle, "", false,
                        accentFor(id), isFollowing = true, avatarUrl = avatar))
                }
            }
        }
    }

    override fun retain(owner: String, following: List<ArtistSummary>) {
        val users = following.filter { it.isFollowing && it.id != owner }.associateBy { it.id }
        val dir = folder(owner)
        File(dir, "following").replace { out ->
            out.writeInt(users.size)
            for ((id, user) in users) {
                out.writeLong(numeric(id))
                out.writeUTF(user.name)
                out.writeUTF(user.handle)
                out.writeUTF(user.avatarUrl.orEmpty())
            }
        }
        dir.listFiles()?.forEach { file ->
            if (file.extension == "likes" && file.nameWithoutExtension !in users && !file.delete()) {
                throw IOException("Cannot prune social cache")
            }
        }
    }

    override fun read(owner: String, id: String): ProfileLikes? {
        val file = profile(owner, id)
        if (!file.isFile) return null
        return DataInputStream(file.inputStream().buffered()).use { input ->
            val synced = input.readLong()
            val complete = input.readBoolean()
            val resume = if (input.readBoolean()) SocialCursor(input.readUTF(), input.readUTF()) else null
            val ids = buildSet { repeat(input.readInt()) { add(input.readLong().also { require(it > 0) }.toString()) } }
            ProfileLikes(ids, complete, synced, resume)
        }
    }

    override fun write(owner: String, id: String, likes: ProfileLikes) = profile(owner, id).replace { out ->
        out.writeLong(likes.syncedAtMs)
        out.writeBoolean(likes.headComplete)
        out.writeBoolean(likes.resume != null)
        likes.resume?.let { out.writeUTF(it.key); out.writeUTF(it.value) }
        out.writeInt(likes.trackIds.size)
        likes.trackIds.forEach { out.writeLong(numeric(it)) }
    }

    private fun File.replace(write: (DataOutputStream) -> Unit) {
        parentFile?.mkdirs()
        val temp = File.createTempFile("social", ".tmp", parentFile)
        try {
            DataOutputStream(temp.outputStream().buffered()).use(write)
            if (!temp.renameTo(this)) throw IOException("Cannot replace social cache")
        } finally {
            temp.delete()
        }
    }
}
