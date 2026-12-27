package dev.soundwave.app.data

import androidx.compose.ui.graphics.Color
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.ArtworkPalette
import dev.soundwave.app.domain.ArtworkPattern
import dev.soundwave.app.domain.AudioFormatInfo
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.GenreTile
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class DemoCatalogRepository : CatalogRepository {

    private val today = Instant.now().truncatedTo(ChronoUnit.HOURS)

    private val tracks: List<Track> = listOf(
        Track(
            id = "t1",
            title = "Midnight Overpass (VIP Mix)",
            artist = "KROWN",
            artistHandle = "@krown_audio",
            isVerifiedArtist = true,
            genre = "Electronic",
            durationMs = 248_000L,
            playsCount = 412_800L,
            likesCount = 19_400L,
            commentsCount = 4,
            isLiked = true,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF1F162C),
                secondary = Color(0xFFFF5500),
                accent = Color(0xFFFFA04D),
                pattern = ArtworkPattern.SUN_HORIZON,
                glyph = "KR",
            ),
            waveform = generateMusicalWaveform(seed = 11, dropAt = 0.28f),
            audioFormat = AudioFormatInfo(
                codec = "OPUS",
                bitrateKbps = 160,
                sampleRateHz = 48000,
                bpm = 132,
                musicalKey = "F min",
            ),
            uploadedAt = today.minus(3, ChronoUnit.HOURS),
            tags = listOf("ukg", "electronic", "vip", "nightdrive"),
        ),
        Track(
            id = "t2",
            title = "Concrete Echoes — Live @ Mutabor",
            artist = "SORA // 04",
            artistHandle = "@sora04",
            isVerifiedArtist = true,
            genre = "Techno",
            durationMs = 2_610_000L,
            playsCount = 98_500L,
            likesCount = 6_210L,
            commentsCount = 3,
            isLiked = true,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF162126),
                secondary = Color(0xFF38BDF8),
                accent = Color(0xFFE0F2FE),
                pattern = ArtworkPattern.VINYL_RINGS,
                glyph = "04",
            ),
            waveform = generateMusicalWaveform(seed = 23, dropAt = 0.18f),
            audioFormat = AudioFormatInfo(
                codec = "AAC",
                bitrateKbps = 256,
                sampleRateHz = 44100,
                bpm = 138,
                musicalKey = "A min",
            ),
            uploadedAt = today.minus(8, ChronoUnit.HOURS),
            tags = listOf("techno", "live set", "hypnotic"),
        ),
        Track(
            id = "t3",
            title = "Velvet Static (24-bit Master)",
            artist = "mira.wav",
            artistHandle = "@mirawav",
            isVerifiedArtist = false,
            genre = "Breakcore",
            durationMs = 194_000L,
            playsCount = 64_200L,
            likesCount = 4_890L,
            commentsCount = 2,
            isLiked = false,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF23131A),
                secondary = Color(0xFFF43F5E),
                accent = Color(0xFFFDA4AF),
                pattern = ArtworkPattern.DIAGONAL_NOISE,
                glyph = "MW",
            ),
            waveform = generateMusicalWaveform(seed = 37, dropAt = 0.22f),
            audioFormat = AudioFormatInfo(
                codec = "AAC",
                bitrateKbps = 256,
                sampleRateHz = 48000,
                bpm = 172,
                musicalKey = "C# min",
            ),
            uploadedAt = today.minus(1, ChronoUnit.DAYS),
            tags = listOf("breakcore", "dnb", "jungle"),
        ),
        Track(
            id = "t4",
            title = "Rain on Tramline 7",
            artist = "NORDIC TAPE",
            artistHandle = "@nordictape",
            isVerifiedArtist = false,
            genre = "Ambient",
            durationMs = 312_000L,
            playsCount = 152_000L,
            likesCount = 11_300L,
            commentsCount = 2,
            isLiked = true,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF10221E),
                secondary = Color(0xFF34D399),
                accent = Color(0xFFA7F3D0),
                pattern = ArtworkPattern.ORBIT_ARC,
                glyph = "NT",
            ),
            waveform = generateMusicalWaveform(seed = 41, dropAt = 0.42f),
            audioFormat = AudioFormatInfo(
                codec = "OPUS",
                bitrateKbps = 160,
                sampleRateHz = 44100,
                bpm = 84,
                musicalKey = "D maj",
            ),
            uploadedAt = today.minus(2, ChronoUnit.DAYS),
            tags = listOf("ambient", "tape", "focus", "rain"),
        ),
        Track(
            id = "t5",
            title = "NO SIGNAL IN TUNNEL (feat. YUN)",
            artist = "DUSK99",
            artistHandle = "@dusk99",
            isVerifiedArtist = true,
            genre = "Hip-Hop",
            durationMs = 171_000L,
            playsCount = 720_400L,
            likesCount = 34_100L,
            commentsCount = 3,
            isLiked = true,
            isReposted = true,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF261A10),
                secondary = Color(0xFFF59E0B),
                accent = Color(0xFFFDE68A),
                pattern = ArtworkPattern.SPLIT_MONO,
                glyph = "99",
            ),
            waveform = generateMusicalWaveform(seed = 53, dropAt = 0.16f),
            audioFormat = AudioFormatInfo(
                codec = "MP3",
                bitrateKbps = 128,
                sampleRateHz = 44100,
                bpm = 146,
                musicalKey = "G min",
            ),
            uploadedAt = today.minus(3, ChronoUnit.DAYS),
            tags = listOf("underground", "rap", "trap", "808"),
        ),
        Track(
            id = "t6",
            title = "Subzero Dubplate [Unreleased]",
            artist = "Hertz & Vale",
            artistHandle = "@hertzvale",
            isVerifiedArtist = true,
            genre = "Drum & Bass",
            durationMs = 286_000L,
            playsCount = 218_900L,
            likesCount = 12_700L,
            commentsCount = 2,
            isLiked = false,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF15182B),
                secondary = Color(0xFF818CF8),
                accent = Color(0xFFC7D2FE),
                pattern = ArtworkPattern.PULSE_GRID,
                glyph = "HV",
            ),
            waveform = generateMusicalWaveform(seed = 67, dropAt = 0.30f),
            audioFormat = AudioFormatInfo(
                codec = "OPUS",
                bitrateKbps = 160,
                sampleRateHz = 48000,
                bpm = 174,
                musicalKey = "E min",
            ),
            uploadedAt = today.minus(4, ChronoUnit.DAYS),
            tags = listOf("dnb", "liquid", "dubplate"),
        ),
        Track(
            id = "t7",
            title = "Tape Loop #14 (3AM Cassette)",
            artist = "lumen_room",
            artistHandle = "@lumenroom",
            isVerifiedArtist = false,
            genre = "Lo-Fi",
            durationMs = 158_000L,
            playsCount = 87_100L,
            likesCount = 5_420L,
            commentsCount = 1,
            isLiked = false,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF241B19),
                secondary = Color(0xFFFB7185),
                accent = Color(0xFFFFD6A5),
                pattern = ArtworkPattern.VINYL_RINGS,
                glyph = "LR",
            ),
            waveform = generateMusicalWaveform(seed = 71, dropAt = 0.25f),
            audioFormat = AudioFormatInfo(
                codec = "MP3",
                bitrateKbps = 128,
                sampleRateHz = 44100,
                bpm = 78,
                musicalKey = "Bb maj",
            ),
            uploadedAt = today.minus(5, ChronoUnit.DAYS),
            tags = listOf("lofi", "beats", "study", "cassette"),
        ),
        Track(
            id = "t8",
            title = "Drift Telemetry (Phonk Edit)",
            artist = "KAZE.FM",
            artistHandle = "@kazefm",
            isVerifiedArtist = true,
            genre = "Phonk",
            durationMs = 142_000L,
            playsCount = 1_340_000L,
            likesCount = 68_500L,
            commentsCount = 2,
            isLiked = true,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF1F1212),
                secondary = Color(0xFFEF4444),
                accent = Color(0xFFFF8A5B),
                pattern = ArtworkPattern.DIAGONAL_NOISE,
                glyph = "KZ",
            ),
            waveform = generateMusicalWaveform(seed = 83, dropAt = 0.14f),
            audioFormat = AudioFormatInfo(
                codec = "OPUS",
                bitrateKbps = 160,
                sampleRateHz = 48000,
                bpm = 126,
                musicalKey = "D min",
            ),
            uploadedAt = today.minus(7, ChronoUnit.DAYS),
            tags = listOf("phonk", "drift", "memphis", "car"),
        ),
        Track(
            id = "t9",
            title = "Afterhours Radio Ep. 42",
            artist = "KROWN",
            artistHandle = "@krown_audio",
            isVerifiedArtist = true,
            genre = "Electronic",
            durationMs = 3_420_000L,
            playsCount = 185_300L,
            likesCount = 9_120L,
            commentsCount = 2,
            isLiked = false,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF171A21),
                secondary = Color(0xFFFF5500),
                accent = Color(0xFF60A5FA),
                pattern = ArtworkPattern.ORBIT_ARC,
                glyph = "42",
            ),
            waveform = generateMusicalWaveform(seed = 97, dropAt = 0.20f),
            audioFormat = AudioFormatInfo(
                codec = "AAC",
                bitrateKbps = 256,
                sampleRateHz = 48000,
                bpm = 130,
                musicalKey = "G min",
            ),
            uploadedAt = today.minus(7, ChronoUnit.DAYS),
            tags = listOf("radio", "mix", "ukg", "house"),
        ),
        Track(
            id = "t10",
            title = "Glass Skyline (Demo v3)",
            artist = "NORDIC TAPE",
            artistHandle = "@nordictape",
            isVerifiedArtist = false,
            genre = "Ambient",
            durationMs = 224_000L,
            playsCount = 41_900L,
            likesCount = 3_080L,
            commentsCount = 1,
            isLiked = false,
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF121D26),
                secondary = Color(0xFF2DD4BF),
                accent = Color(0xFF99F6E4),
                pattern = ArtworkPattern.PULSE_GRID,
                glyph = "GS",
            ),
            waveform = generateMusicalWaveform(seed = 109, dropAt = 0.35f),
            audioFormat = AudioFormatInfo(
                codec = "OPUS",
                bitrateKbps = 160,
                sampleRateHz = 48000,
                bpm = 96,
                musicalKey = "A maj",
            ),
            uploadedAt = today.minus(14, ChronoUnit.DAYS),
            tags = listOf("ambient", "synth", "demo"),
        ),
    )

    private val playlists: List<Playlist> = listOf(
        Playlist(
            id = "p1",
            title = "Daily Drops",
            subtitle = "Свежий андеграунд под твой вкус",
            curator = "SoundWave Mix",
            trackIds = listOf("t1", "t5", "t6", "t8", "t3"),
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF24140D),
                secondary = Color(0xFFFF5500),
                accent = Color(0xFFFF9E5E),
                pattern = ArtworkPattern.SUN_HORIZON,
                glyph = "DD",
            ),
            isStation = true,
        ),
        Playlist(
            id = "p2",
            title = "Night Drive Essentials",
            subtitle = "Плотный бас, UKG и ночной синт",
            curator = "Твой плейлист",
            trackIds = listOf("t1", "t3", "t4", "t5", "t7", "t10"),
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF0E211C),
                secondary = Color(0xFF34D399),
                accent = Color(0xFFA7F3D0),
                pattern = ArtworkPattern.ORBIT_ARC,
                glyph = "ND",
            ),
            isStation = false,
        ),
        Playlist(
            id = "p3",
            title = "Late Night Club Sets",
            subtitle = "Длинные миксы и лайвы 20+ мин",
            curator = "KROWN · SORA",
            trackIds = listOf("t2", "t9", "t6"),
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF141829),
                secondary = Color(0xFF38BDF8),
                accent = Color(0xFF818CF8),
                pattern = ArtworkPattern.VINYL_RINGS,
                glyph = "LN",
            ),
            isStation = true,
        ),
        Playlist(
            id = "p4",
            title = "Focus / Synth Tape",
            subtitle = "Эмбиент и кассетный lo-fi для кода",
            curator = "Твой плейлист",
            trackIds = listOf("t4", "t7", "t10"),
            artworkPalette = ArtworkPalette(
                primary = Color(0xFF211724),
                secondary = Color(0xFFC084FC),
                accent = Color(0xFFF5D0FE),
                pattern = ArtworkPattern.PULSE_GRID,
                glyph = "FS",
            ),
            isStation = false,
        ),
    )

    private val feedItems: List<FeedItem> = listOf(
        FeedItem(
            id = "f1",
            trackId = "t1",
            repostedBy = null,
            postedAt = today.minus(3, ChronoUnit.HOURS),
            caption = "Финальный VIP-мастер перед релизом на виниле. Слушать в наушниках.",
        ),
        FeedItem(
            id = "f2",
            trackId = "t5",
            repostedBy = "KROWN",
            postedAt = today.minus(6, ChronoUnit.HOURS),
            caption = "Жёсткий 808 и переход на 1:05 — огонь.",
        ),
        FeedItem(
            id = "f3",
            trackId = "t2",
            repostedBy = null,
            postedAt = today.minus(8, ChronoUnit.HOURS),
            caption = "Запись субботнего сета целиком без склеек.",
            isLongSet = true,
        ),
        FeedItem(
            id = "f4",
            trackId = "t3",
            repostedBy = "Hertz & Vale",
            postedAt = today.minus(1, ChronoUnit.DAYS),
            caption = "Свежий 24-bit мастер с брейкбит-разгонкой в финале.",
        ),
        FeedItem(
            id = "f5",
            trackId = "t9",
            repostedBy = null,
            postedAt = today.minus(7, ChronoUnit.DAYS),
            caption = "42-й выпуск ночного радиошоу + треклист в комментариях.",
            isLongSet = true,
        ),
    )

    private val artists: List<ArtistSummary> = listOf(
        ArtistSummary("a1", "KROWN", "@krown_audio", "148K", true, Color(0xFFFF5500)),
        ArtistSummary("a2", "SORA // 04", "@sora04", "62K", true, Color(0xFF38BDF8)),
        ArtistSummary("a3", "DUSK99", "@dusk99", "310K", true, Color(0xFFF59E0B)),
        ArtistSummary("a4", "mira.wav", "@mirawav", "29K", false, Color(0xFFF43F5E)),
        ArtistSummary("a5", "NORDIC TAPE", "@nordictape", "51K", false, Color(0xFF34D399)),
        ArtistSummary("a6", "Hertz & Vale", "@hertzvale", "94K", true, Color(0xFF818CF8)),
    )

    private val genres: List<GenreTile> = listOf(
        GenreTile("g1", "Electronic", "Electronic", "UKG · House · Bass", Color(0xFFFF5500)),
        GenreTile("g2", "Phonk", "Phonk", "Drift · Memphis · 808", Color(0xFFEF4444)),
        GenreTile("g3", "Techno", "Techno", "Live Sets · Hypnotic", Color(0xFF38BDF8)),
        GenreTile("g4", "Hip-Hop", "Hip-Hop", "Underground · Trap", Color(0xFFF59E0B)),
        GenreTile("g5", "Breakcore", "Breakcore", "Jungle · Amen · DnB", Color(0xFFF43F5E)),
        GenreTile("g6", "Ambient", "Ambient", "Tape · Synth · Focus", Color(0xFF34D399)),
        GenreTile("g7", "Drum & Bass", "Drum & Bass", "Liquid · Dubplates", Color(0xFF818CF8)),
        GenreTile("g8", "Lo-Fi", "Lo-Fi", "Cassette · 3AM Beats", Color(0xFFC084FC)),
    )

    private val commentsByTrack: Map<String, List<TimedComment>> = mapOf(
        "t1" to listOf(
            TimedComment("c1", "t1", "danil_k", "Вступление с этим ревербом просто космос", 18_000L, today.minus(2, ChronoUnit.HOURS), Color(0xFF38BDF8)),
            TimedComment("c2", "t1", "alx.prod", "Дроп на 1:09 сносит голову!!", 69_000L, today.minus(1, ChronoUnit.HOURS), Color(0xFFFF5500)),
            TimedComment("c3", "t1", "v_synth", "Бас-линия через Club Bass EQ звучит чисто", 134_000L, today.minus(45, ChronoUnit.MINUTES), Color(0xFF34D399)),
            TimedComment("c4", "t1", "krown_audio", "Спасибо всем, скоро выложу стемы", 198_000L, today.minus(20, ChronoUnit.MINUTES), Color(0xFFF59E0B)),
        ),
        "t2" to listOf(
            TimedComment("c5", "t2", "nina_m", "ID трека на 12:40 пожалуйста!", 760_000L, today.minus(6, ChronoUnit.HOURS), Color(0xFFC084FC)),
            TimedComment("c6", "t2", "rave_arch", "Переход на 24:15 лучший за весь сет", 1_455_000L, today.minus(4, ChronoUnit.HOURS), Color(0xFF38BDF8)),
            TimedComment("c7", "t2", "sora04", "Это unreleased от Hertz & Vale", 1_470_000L, today.minus(3, ChronoUnit.HOURS), Color(0xFFFF5500)),
        ),
        "t5" to listOf(
            TimedComment("c8", "t5", "moscow_tape", "В замедлении 0.85x вообще другой вайб", 32_000L, today.minus(2, ChronoUnit.DAYS), Color(0xFFF59E0B)),
            TimedComment("c9", "t5", "k0stya", "Партия YUN с 1:05 — 10/10", 65_000L, today.minus(1, ChronoUnit.DAYS), Color(0xFFF43F5E)),
            TimedComment("c10", "t5", "dusk99", "Второй куплет записали с первого дубля", 118_000L, today.minus(18, ChronoUnit.HOURS), Color(0xFF34D399)),
        ),
    )

    override suspend fun getAllTracks(): List<Track> = tracks

    override suspend fun getHomeFeed(): HomeFeedData = HomeFeedData(
        quickPickTrackIds = listOf("t1", "t5", "t3", "t4"),
        stations = playlists,
        trendingTrackIds = listOf("t1", "t8", "t6", "t3", "t2", "t7", "t10"),
    )

    override suspend fun getFollowingFeed(): List<FeedItem> = feedItems

    override suspend fun getPlaylists(): List<Playlist> = playlists

    override suspend fun getPlaylist(playlistId: String): Playlist? {
        val pl = playlists.firstOrNull { it.id == playlistId } ?: return null
        val byId = tracks.associateBy { it.id }
        return pl.copy(tracks = pl.trackIds.mapNotNull { byId[it] })
    }

    override suspend fun getRelatedTracks(trackId: String): List<Track> {
        val current = tracks.firstOrNull { it.id == trackId }
        val sameGenre = tracks.filter { it.id != trackId && it.genre == current?.genre }
        val others = tracks.filter { it.id != trackId && it.genre != current?.genre }
        return sameGenre + others
    }

    override suspend fun getArtists(): List<ArtistSummary> = artists

    override suspend fun getGenreTiles(): List<GenreTile> = genres

    override suspend fun getCommentsForTrack(trackId: String): List<TimedComment> =
        commentsByTrack[trackId] ?: listOf(
            TimedComment(
                id = "default_$trackId",
                trackId = trackId,
                author = "listener_01",
                body = "Отличный звук на этом моменте",
                timestampMs = 42_000L,
                postedAt = today.minus(1, ChronoUnit.DAYS),
                avatarColor = Color(0xFFFF5500),
            ),
        )

    override suspend fun postComment(
        trackId: String,
        body: String,
        timestampMs: Long,
    ): TimedComment = TimedComment(
        id = "local_${System.currentTimeMillis()}",
        trackId = trackId,
        author = "ты",
        body = body,
        timestampMs = timestampMs,
        postedAt = Instant.now(),
        avatarColor = Color(0xFFFF5500),
    )

    private fun generateMusicalWaveform(seed: Int, dropAt: Float, bars: Int = 72): List<Float> {
        return List(bars) { index ->
            val progress = index.toFloat() / bars.toFloat()
            val envelope = when {
                progress < dropAt -> 0.25f + (progress / dropAt) * 0.45f
                progress < 0.62f -> 0.72f + 0.22f * sin((progress - dropAt) * 14f)
                progress < 0.74f -> 0.42f
                progress < 0.92f -> 0.84f
                else -> 0.84f * (1f - (progress - 0.92f) / 0.09f).coerceAtLeast(0.18f)
            }
            val harmonic = abs(sin((index * 1.73 + seed * 0.61) * PI / 4.2)).toFloat() * 0.35f
            val micro = abs(sin((index * 4.1 + seed) * 0.87)).toFloat() * 0.18f
            (envelope * 0.68f + harmonic + micro).coerceIn(0.12f, 1.0f)
        }
    }
}
