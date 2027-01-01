package dev.soundwave.app.ui.state

import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.LikedByUser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only the followings list or a confirmed follow sets isFollowing, not catalog membership. */
internal fun SoundWaveUiState.followedUsers(): Sequence<ArtistSummary> {
    val owner = accountId?.toLongOrNull()?.takeIf { it > 0 } ?: return emptySequence()
    return artists.asSequence().filter { artist ->
        val id = artist.id.toLongOrNull()
        artist.isFollowing && id != null && id > 0 && id != owner && artist.name.isNotBlank()
    }
}

internal fun ArtistSummary.asLiker(): LikedByUser {
    val avatar = avatarUrl?.trim()?.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() && it.host.endsWith(".sndcdn.com")
    }
    return LikedByUser(id, name.trim(), avatar?.toString())
}
