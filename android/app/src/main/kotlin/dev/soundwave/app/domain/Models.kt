package dev.soundwave.app.domain

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class ArtworkPalette(
    val primary: Color,
    val secondary: Color,
    val accent: Color,
    val pattern: ArtworkPattern,
    val glyph: String,
)

enum class ArtworkPattern {
    VINYL_RINGS,
    DIAGONAL_NOISE,
    PULSE_GRID,
    SUN_HORIZON,
    SPLIT_MONO,
    ORBIT_ARC,
}

@Immutable
data class AudioFormatInfo(
    val codec: String,
    val bitrateKbps: Int,
    val sampleRateHz: Int = 48000,
    val bpm: Int? = null,
    val musicalKey: String? = null,
) {
    val shortBadge: String
        get() = "$codec ${bitrateKbps}k"
}

enum class TrackRestriction(val label: String) {
    REGION("Недоступно в вашей стране"),
    POSSIBLE_REGION("Возможны региональные ограничения"),
    BLOCKED("Недоступно в SoundCloud"),
    PREVIEW_ONLY("Доступен только фрагмент"),
    UNSUPPORTED("Нет поддерживаемого потока"),
    MISSING("Трек недоступен");

    val playbackMessage: String
        get() = when (this) {
            REGION -> "Трек недоступен в вашем регионе. Обход уже в работе."
            POSSIBLE_REGION -> "Возможны региональные ограничения. Обход уже в работе."
            else -> label
        }
}

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val artistHandle: String,
    val artistId: String? = null,
    val artistAvatarUrl: String? = null,
    val isVerifiedArtist: Boolean = false,
    val genre: String,
    val durationMs: Long,
    val playsCount: Long,
    val likesCount: Long,
    val commentsCount: Int,
    val isLiked: Boolean = false,
    val isReposted: Boolean = false,
    val artworkUrl: String? = null,
    val artworkPalette: ArtworkPalette,
    val waveform: List<Float>,
    val audioFormat: AudioFormatInfo,
    val uploadedAgo: String,
    val tags: List<String> = emptyList(),
    val localPath: String? = null,
    val permalinkUrl: String? = null,
    val isPreview: Boolean = false,
    val restriction: TrackRestriction? = null,
) {
    val isAvailable: Boolean get() = restriction == null || localPath != null
}

@Immutable
data class TimedComment(
    val id: String,
    val trackId: String,
    val author: String,
    val body: String,
    val timestampMs: Long,
    val postedAgo: String,
    val avatarColor: Color,
    val authorAvatarUrl: String? = null,
)

data class Playlist(
    val id: String,
    val title: String,
    val subtitle: String,
    val curator: String,
    val trackIds: List<String>,
    val artworkPalette: ArtworkPalette,
    val artworkUrl: String? = null,
    val isStation: Boolean = false,
    val isPersonalized: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val isPartial: Boolean = false,
    val unavailableTrackCount: Int = 0,
    val canEdit: Boolean = true,
)

data class FeedItem(
    val id: String,
    val trackId: String,
    val repostedBy: String? = null,
    val postedAgo: String,
    val caption: String? = null,
    val isLongSet: Boolean = false,
    val track: Track? = null,
    val reposterId: String? = null,
)

@Immutable
data class GenreTile(
    val id: String,
    val label: String,
    val query: String,
    val subtitle: String,
    val tint: Color,
)

@Immutable
data class ArtistSummary(
    val id: String,
    val name: String,
    val handle: String,
    val followersLabel: String,
    val isVerified: Boolean,
    val accent: Color,
    val isFollowing: Boolean = false,
    val city: String? = null,
    val trackCount: Int = 0,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val followingsLabel: String? = null,
    val country: String? = null,
    val description: String? = null,
    val profileUrl: String? = null,
)

/** Posts, unlike likes or the following feed, belong to the signed-in profile. */
data class ProfilePosts(val uploads: List<Track>, val reposts: List<Track>)

enum class ProfileConnections(val label: String) {
    FOLLOWERS("Подписчики"), FOLLOWING("Подписки"),
}

enum class AppTab(val label: String) {
    HOME("Главная"),
    FEED("Лента"),
    SEARCH("Поиск"),
    LIBRARY("Библиотека"),
}

@Immutable
data class ChartGenre(val slug: String, val label: String)

enum class FeedFilter(val label: String) {
    ALL("Все"),
    ORIGINALS("Оригиналы"),
    REPOSTS("Репосты"),
    LONG_SETS("Сеты 20м+"),
}

enum class SearchTab(val label: String) {
    ALL("Все"),
    TRACKS("Треки"),
    ARTISTS("Артисты"),
    PLAYLISTS("Плейлисты"),
}

enum class LibrarySection(val label: String) {
    LIKED("Лайки"),
    PLAYLISTS("Плейлисты"),
    DOWNLOADED("Скачанные"),
    HISTORY("История"),
    FOLLOWING("Подписки"),
}

enum class LibrarySort(val label: String) {
    RECENT("Сначала новые"),
    TITLE("По названию"),
    ARTIST("По артисту"),
    DURATION("По длительности"),
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

enum class EqPreset(val label: String, val bandsDb: List<Float>) {
    FLAT("Flat", listOf(0f, 0f, 0f, 0f, 0f)),
    CLUB_BASS("Club Bass", listOf(5.5f, 3.0f, -0.5f, 1.5f, 3.0f)),
    VOCAL("Vocal", listOf(-1.5f, 1.0f, 4.0f, 3.5f, 1.0f)),
    LATE_NIGHT("Late Night", listOf(2.5f, 1.5f, 0f, -1.5f, -2.5f)),
    ELECTRONIC("Electronic", listOf(4.5f, 1.5f, -1.0f, 2.5f, 4.0f)),
}

enum class SleepTimerOption(val label: String, val seconds: Int?) {
    OFF("Выкл", null),
    MIN_15("15 мин", 15 * 60),
    MIN_30("30 мин", 30 * 60),
    MIN_45("45 мин", 45 * 60),
    MIN_60("60 мин", 60 * 60),
    END_OF_TRACK("Конец трека", -1),
}

@Immutable
data class AudioLabConfig(
    val eqEnabled: Boolean = false,
    val activePreset: EqPreset? = EqPreset.FLAT,
    val eqBandsDb: List<Float> = EqPreset.FLAT.bandsDb, // 60Hz, 230Hz, 910Hz, 3.6kHz, 14kHz
    val playbackSpeed: Float = 1.0f,
    val pitchLock: Boolean = true,
    val replayGainEnabled: Boolean = true,
    val crossfadeSeconds: Int = 0,
    val sleepTimer: SleepTimerOption = SleepTimerOption.OFF,
    val sleepTimerRemainingSec: Int? = null,
) {
    val hasActiveModifiers: Boolean
        get() = (eqEnabled && eqBandsDb.any { kotlin.math.abs(it) > 0.2f }) ||
            kotlin.math.abs(playbackSpeed - 1.0f) > 0.02f ||
            !pitchLock ||
            sleepTimer != SleepTimerOption.OFF
}

enum class HomeLayout { SHORTCUTS, TRENDING, TRACKS, PAIR, CAROUSEL }

/** A track and a playlist can have the same numeric ID, even in one row. */
sealed interface HomeCard {
    data class Song(val id: String) : HomeCard
    data class Collection(val id: String, val caption: String? = null) : HomeCard
}

@Immutable
data class HomeSection(
    val urn: String,
    val title: String,
    val layout: HomeLayout,
    val cards: List<HomeCard>,
) {
    val trackIds = cards.filterIsInstance<HomeCard.Song>().map { it.id }
}

@Immutable
data class HomeFeedData(
    val quickPickTrackIds: List<String>,
    val stations: List<Playlist>,
    val trendingTrackIds: List<String>,
    val chartGenres: List<ChartGenre> = emptyList(),
    val selectedGenre: ChartGenre? = null,
    val sections: List<HomeSection> = emptyList(),
    val recommendedPlaylists: Map<String, Playlist> = emptyMap(),
)

@Immutable
data class SearchResults(
    val tracks: List<Track>,
    val artists: List<ArtistSummary>,
    val playlists: List<Playlist>,
    /** A permalink was checked against the paired account, beyond the public catalog. */
    val accountTrackAccess: Boolean = false,
)

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000.0).removeSuffix(".0M").let {
        if (it.endsWith("M")) it else "${it}M"
    }
    count >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", count / 1_000.0).removeSuffix(".0K").let {
        if (it.endsWith("K")) it else "${it}K"
    }
    else -> count.toString()
}

fun formatTrackCount(count: Int): String {
    val n = kotlin.math.abs(count) % 100
    val d = n % 10
    val word = when {
        n in 11..19 -> "треков"
        d == 1 -> "трек"
        d in 2..4 -> "трека"
        else -> "треков"
    }
    return "$count $word"
}
