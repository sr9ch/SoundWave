package dev.soundwave.app.ui.state

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.R
import dev.soundwave.app.data.CloudLikesCache
import dev.soundwave.app.data.CloudLikesSnapshot
import dev.soundwave.app.data.DeviceFavorites
import dev.soundwave.app.data.FileCloudLikesCache
import dev.soundwave.app.data.FileDeviceFavorites
import dev.soundwave.app.data.FileSocialLikesCache
import dev.soundwave.app.data.LikeEdit
import dev.soundwave.app.data.RustCatalogRepository
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.StreamUnavailableException
import dev.soundwave.app.data.UnconfirmedProfile
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.data.parseJsonArtist
import dev.soundwave.app.data.WifiRequired
import dev.soundwave.app.data.downloadOnWifi
import dev.soundwave.app.data.entityId
import dev.soundwave.app.data.looksLikeLink
import dev.soundwave.app.data.playback.AudioDspController
import dev.soundwave.app.data.playback.AudioPlayer
import dev.soundwave.app.data.playback.Media3AudioPlayer
import dev.soundwave.app.data.playback.NoopAudioPlayer
import dev.soundwave.app.data.playback.playFeedExcerpt
import dev.soundwave.app.data.publicTrackLink
import dev.soundwave.app.data.text
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.AudioLabConfig
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.EqPreset
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.GenreTile
import dev.soundwave.app.domain.HomeCard
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.HomeLayout
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.LibrarySection
import dev.soundwave.app.domain.LibrarySort
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileConnections
import dev.soundwave.app.domain.RepeatMode
import dev.soundwave.app.domain.SearchResults
import dev.soundwave.app.domain.SearchTab
import dev.soundwave.app.domain.SleepTimerOption
import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.playback.PlaybackCommandBridge
import dev.soundwave.app.ui.placeholderTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import uniffi.sc_ffi.FfiException
import java.io.File
import java.io.IOException
import kotlin.math.abs

// API exceptions can include a server response, signed URL or account data.
private fun Throwable.catalogMessage(): UiMessage = when (this) {
    is FfiException.Api -> UiMessage(R.string.notice_http, status.toInt())
    is SoundCloudStatusException -> UiMessage(R.string.notice_http, status)
    is FfiException.Auth -> UiMessage(R.string.notice_login)
    is FfiException.Preview -> UiMessage(R.string.restriction_preview)
    is FfiException.Drm, is FfiException.NoStream -> UiMessage(R.string.restriction_unsupported)
    is IOException, is FfiException.Network -> UiMessage(R.string.notice_no_network)
    is FfiException.Io -> UiMessage(R.string.notice_file_failed)
    else -> UiMessage(R.string.notice_retry_later)
}

enum class ActiveModalSheet {
    NONE,
    AUDIO_LAB,
    QUEUE,
    COMMENTS,
    TRACK_INFO,
    EXPORT_BACKUP,
}

enum class PlaylistLibraryState(@get:StringRes val errorMessage: Int? = null) {
    LOADING,
    READY,
    FAILED(R.string.playlists_failed),
    UNAUTHORIZED(R.string.playlists_unauthorized),
    FORBIDDEN(R.string.playlists_forbidden),
    RATE_LIMITED(R.string.playlists_limit),
    NETWORK_ERROR(R.string.playlists_network),
    INVALID_RESPONSE(R.string.playlists_invalid),
}

/** Null IDs while loading; an empty list means no chart is available. */
data class GenreChart(val genre: ChartGenre, val trackIds: List<String>? = null)

data class PlayerSettings(
    val tapToPlayPause: Boolean = true,
    val swipeToSkip: Boolean = true,
    val showTimedComments: Boolean = true,
    val quality: StreamQuality = StreamQuality.BEST,
    val wifiOnly: Boolean = false,
)

data class SoundWaveUiState(
    val activeTab: AppTab = AppTab.HOME,
    val tracksById: Map<String, Track> = emptyMap(),
    val homeFeed: HomeFeedData = HomeFeedData(emptyList(), emptyList(), emptyList()),
    val genreChart: GenreChart? = null,
    val feedItems: List<FeedItem> = emptyList(),
    internal val likedByTrack: Map<String, List<LikedByUser>> = emptyMap(),
    val feedFilter: FeedFilter = FeedFilter.ALL,
    val discoverMix: Playlist? = null,
    val feedPreviewId: String? = null,
    val trackInfoId: String? = null,
    val showFeedFilters: Boolean = false,
    val feedCommentsId: String? = null,
    val playlists: List<Playlist> = emptyList(),
    val playlistLibraryState: PlaylistLibraryState = PlaylistLibraryState.LOADING,
    val artists: List<ArtistSummary> = emptyList(),
    val genres: List<GenreTile> = emptyList(),
    val commentsByTrack: Map<String, List<TimedComment>> = emptyMap(),
    val failedCommentLoads: Set<String> = emptySet(),
    val commentDrafts: Map<String, String> = emptyMap(),
    val sendingComments: Set<String> = emptySet(),
    val searchQuery: String = "",
    val searchTab: SearchTab = SearchTab.ALL,
    val isSearching: Boolean = false,
    val searchCompletedQuery: String? = null,
    val searchError: UiMessage? = null,
    val remoteSearchTrackIds: List<String> = emptyList(),
    val remoteSearchArtists: List<ArtistSummary> = emptyList(),
    val remoteSearchPlaylists: List<Playlist> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val localLikeIds: Set<String> = emptySet(),
    val cloudLikeIds: List<String>? = null,
    val isLoadingLikes: Boolean = false,
    val likesError: UiMessage? = null,
    val isLibrarySectionOpen: Boolean = false,
    val librarySection: LibrarySection = LibrarySection.LIKED,
    val librarySort: LibrarySort = LibrarySort.RECENT,
    val historyTrackIds: List<String> = emptyList(),
    // Player
    val currentTrackId: String? = null,
    val queueTrackIds: List<String> = emptyList(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val autoplayRadio: Boolean = true,
    val playerSettings: PlayerSettings = PlayerSettings(),
    val appearance: AppearanceSettings = AppearanceSettings(),
    val pendingIconRestart: Boolean = false,
    val audioLab: AudioLabConfig = AudioLabConfig(),
    // Navigation & Overlays
    val isNowPlayingOpen: Boolean = false,
    val activeSheet: ActiveModalSheet = ActiveModalSheet.NONE,
    val selectedPlaylistId: String? = null,
    val isPlaylistLoading: Boolean = false,
    val snackbarMessage: UiMessage? = null,
    val trackNotice: Pair<UiMessage, String?>? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val accountName: String? = null,
    val accountId: String? = null,
    val accountProfile: ArtistSummary? = null,
    val profileEditor: ProfileEditorState? = null,
    // Artist profile overlay
    val selectedArtist: ArtistSummary? = null,
    val isOwnProfile: Boolean = false,
    val artistTracks: List<Track> = emptyList(),
    val profileRepostIds: List<String> = emptyList(),
    val profilePostsFailed: Boolean = false,
    val publicArtistPlaylists: List<Playlist> = emptyList(),
    val isArtistLoading: Boolean = false,
    // Offline library
    val downloads: List<Track> = emptyList(),
    val downloadingTrackIds: Set<String> = emptySet(),
    val exportingDownloads: Boolean = false,
) {
    val accountAvatarUrl: String?
        get() = accountProfile?.takeIf { accountName != null && it.id == accountId }?.avatarUrl

    val snackbarTrackUrl: String?
        get() = trackNotice?.takeIf { it.first == snackbarMessage }?.second

    val currentTrack: Track?
        get() = currentTrackId?.let { tracksById[it] }

    /** A track title or artist handle alone cannot identify a follow target. */
    val currentTrackFollowTarget: ArtistSummary?
        get() = currentTrack?.let(::followTarget)

    fun likedBy(trackId: String): List<LikedByUser> {
        if (accountName == null || accountId == null) return emptyList()
        val users = likedByTrack[trackId] ?: return emptyList()
        val seen = hashSetOf(accountId)
        return if (users.all { seen.add(it.id) }) users else users.filterNot { it.id == accountId }.distinctBy { it.id }
    }

    fun followTarget(track: Track): ArtistSummary? {
        val id = track.artistId?.removePrefix("soundcloud:users:")?.toULongOrNull()
            ?.takeIf { it > 0uL }?.toString() ?: return null
        if (id == accountId || (isOwnProfile && selectedArtist?.id == id)) return null
        return selectedArtist?.takeIf { it.id == id }
            ?: artists.firstOrNull { it.id == id }
            ?: remoteSearchArtists.firstOrNull { it.id == id }
            ?: ArtistSummary(
                id = id,
                name = track.artist,
                handle = track.artistHandle,
                followersLabel = "",
                isVerified = track.isVerifiedArtist,
                accent = track.artworkPalette.primary,
                avatarUrl = track.artistAvatarUrl,
            )
    }

    // Pairing exposes the owner's sets through the library, not the public artist endpoint.
    // Derive them here so a late sync, edit or logout cannot leave a stale profile snapshot.
    val artistPlaylists: List<Playlist>
        get() = when {
            !isOwnProfile -> publicArtistPlaylists
            accountId == null || selectedArtist?.id != accountId -> emptyList()
            else -> playlists.filter { it.canEdit && !it.isStation && !it.isPersonalized }
        }

    fun findPlaylist(id: String): Playlist? =
        playlists.firstOrNull { it.id == id }
            ?: publicArtistPlaylists.firstOrNull { it.id == id }
            ?: remoteSearchPlaylists.firstOrNull { it.id == id }
            ?: homeFeed.recommendedPlaylists[id]
            ?: homeFeed.stations.firstOrNull { it.id == id }

    // Home can suggest a current track even before the user presses play.
    val startedTrack: Track?
        get() = currentTrack?.takeIf { isPlaying || positionMs > 0L || historyTrackIds.firstOrNull() == it.id }

    val queueTracks: List<Track>
        get() = queueTrackIds.mapNotNull { tracksById[it] }

    val commentsTrackId: String?
        get() = if (activeSheet == ActiveModalSheet.COMMENTS) feedCommentsId ?: currentTrackId else currentTrackId

    val currentComments: List<TimedComment>
        get() = commentsTrackId?.let { commentsByTrack[it].orEmpty() }.orEmpty()
            .sortedBy { it.timestampMs }

    /** Only SoundCloud shelves and actual chart/quick pick IDs. Never recycle search, likes or Following. */
    val discoverTrackIds: List<String>
        get() = buildSet {
            for (section in homeFeed.sections) {
                if (section.layout != HomeLayout.SHORTCUTS) addAll(section.trackIds)
            }
            addAll(homeFeed.trendingTrackIds)
            addAll(homeFeed.quickPickTrackIds)
            discoverMix?.let { addAll(it.trackIds) }
        }.filter { tracksById[it]?.isAvailable == true }

    val filteredFeedItems: List<FeedItem>
        get() = feedItems.filter { item ->
            val track = tracksById[item.trackId] ?: return@filter false
            when (feedFilter) {
                FeedFilter.ALL -> true
                FeedFilter.ORIGINALS -> item.repostedBy == null
                FeedFilter.REPOSTS -> item.repostedBy != null
                FeedFilter.LONG_SETS -> item.isLongSet || track.durationMs >= 20 * 60_000L
            }
        }

    val searchResults: SearchResults
        get() {
            val trimmed = searchQuery.trim()
            val q = trimmed.lowercase()
            if (q.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
            if (searchCompletedQuery != null && searchCompletedQuery.equals(trimmed, ignoreCase = true)) {
                val remoteTracks = remoteSearchTrackIds.mapNotNull { tracksById[it] }
                val playlistsById = playlists.associateBy { it.id }
                val remotePl = remoteSearchPlaylists.map { result ->
                    val local = playlistsById[result.id] ?: return@map result
                    if (local.artworkUrl == null) local.copy(artworkUrl = result.artworkUrl) else local
                }
                return SearchResults(
                    tracks = remoteTracks,
                    artists = remoteSearchArtists,
                    playlists = remotePl,
                )
            }
            val matchingTracks = tracksById.values.filter { track ->
                track.title.lowercase().contains(q) ||
                    track.artist.lowercase().contains(q) ||
                    track.genre.lowercase().contains(q) ||
                    track.audioFormat.codec.lowercase().contains(q) ||
                    track.tags.any { it.lowercase().contains(q) }
            }
            val matchingArtists = artists.filter {
                it.name.lowercase().contains(q) || it.handle.lowercase().contains(q)
            }
            val matchingPlaylists = playlists.filter {
                it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
            }
            return SearchResults(matchingTracks, matchingArtists, matchingPlaylists)
        }

    val libraryTracks: List<Track>
        get() {
            val base = when (librarySection) {
                LibrarySection.LIKED -> {
                    // The ordered local set is independent of the order the catalog was loaded.
                    val local = localLikeIds.mapNotNull(tracksById::get)
                    val cloud = cloudLikeIds?.mapNotNull(tracksById::get)
                        ?: tracksById.values.filter { it.isLiked && it.id !in localLikeIds }
                    local + cloud
                }
                LibrarySection.HISTORY -> historyTrackIds.mapNotNull { tracksById[it] }
                LibrarySection.DOWNLOADED -> downloads.map { tracksById[it.id] ?: it }
                LibrarySection.PLAYLISTS, LibrarySection.FOLLOWING -> emptyList()
            }

            return when (librarySort) {
                LibrarySort.RECENT -> base
                LibrarySort.TITLE -> base.sortedBy { it.title.lowercase() }
                LibrarySort.ARTIST -> base.sortedBy { it.artist.lowercase() }
                LibrarySort.DURATION -> base.sortedByDescending { it.durationMs }
            }
        }

    val likedTrackCount: Int
        get() = tracksById.values.count { it.isLiked }
}

/** Bound only after the stable owner ID is known. Unscoped 1.2.0 data has no trustworthy owner. */
internal class AccountHistory(private val prefs: SharedPreferences, owner: String) {
    private val searches = "recent_searches:$owner"
    private val tracks = "history_track_ids:$owner"

    fun read(): Pair<List<String>, List<String>> {
        if (prefs.contains("recent_searches") || prefs.contains("history_track_ids")) {
            prefs.edit { remove("recent_searches"); remove("history_track_ids") }
        }
        fun readList(key: String, limit: Int): List<String> = runCatching {
            val items = JSONArray(prefs.getString(key, null) ?: return emptyList())
            (0 until minOf(limit, items.length())).mapNotNull { (items.opt(it) as? String)?.takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList())
        return readList(searches, 8) to readList(tracks, 30)
    }

    fun saveRecents(values: List<String>) = prefs.edit { putString(searches, JSONArray(values.take(8)).toString()) }
    fun saveHistory(ids: List<String>) = prefs.edit { putString(tracks, JSONArray(ids.take(30)).toString()) }
}

class SoundWaveViewModel(
    private val repository: CatalogRepository = RustCatalogRepository(),
    private val player: AudioPlayer = NoopAudioPlayer,
    private val appContext: Context? = null,
    private val favorites: DeviceFavorites? = appContext?.let { FileDeviceFavorites(it.noBackupFilesDir) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cloudCache: CloudLikesCache? = appContext?.let { FileCloudLikesCache(it.noBackupFilesDir) },
    private val playExcerpt: suspend (String) -> Unit = { playFeedExcerpt(requireNotNull(appContext), it) },
    private val socialRequestIntervalMs: Long = SOCIAL_REQUEST_INTERVAL_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

    // Track the launcher alias actually enabled in PackageManager so changing icon
    // never kills/restarts the running app mid-session.
    private val initialInstalledIcon: AppIcon? =
        appContext?.let { ctx -> runCatching { AppIconManager.current(ctx) }.getOrDefault(AppIcon.DEFAULT) }
    private var appliedLauncherIcon: AppIcon? = initialInstalledIcon

    private val _uiState = MutableStateFlow(
        run {
            val loaded = appContext?.let(AppearanceSettings::load) ?: AppearanceSettings()
            val pending = appContext != null && initialInstalledIcon != null &&
                loaded.activeIcon(isSystemDark(appContext)) != initialInstalledIcon
            SoundWaveUiState(appearance = loaded, pendingIconRestart = pending)
        },
    )
    val uiState: StateFlow<SoundWaveUiState> = _uiState.asStateFlow()

    // Non-Compose labels sent to the media service or used as missing metadata.
    private val localizedResources get() = appContext?.let { _uiState.value.appearance.language.resources(it) }

    /**
     * High-frequency playback position stream decoupled from [uiState] so
     * 250ms playback ticks never trigger full-screen recompositions.
     */
    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private val favoritesMutex = Mutex()
    private var favoritesOwner: String? = null
    private var history: AccountHistory? = null
    private var likesJob: Job? = null
    private var accountEpoch = 0L
    private val pendingReposts = mutableSetOf<Pair<Long, String>>()
    private val pendingFollows = mutableSetOf<Pair<Long, String>>()
    private val repostEdits = mutableMapOf<String, Boolean>()
    private var cloudReposts: Set<String>? = null
    private val followEdits = mutableMapOf<String, Boolean>()
    private val commentsLoading = mutableSetOf<Pair<Long, String>>()
    private var playlistRevision = 0L
    private val playlistEdits = mutableMapOf<String, Long>()
    private val pendingLikes = mutableSetOf<Pair<Long, String>>()
    private val pendingAdds = linkedMapOf<String, Track>()
    private val likeEdits = mutableMapOf<String, LikeEdit>()

    private var sessionJob: Job? = null
    private var catalogJob: Job? = null
    private var chartJob: Job? = null
    private var downloadsJob: Job? = null
    private val transfers = mutableSetOf<Job>()
    private var playlistPlaybackJob: Job? = null
    private var queueEdited = false
    private var waitingForRadio = false
    private var playbackJob: Job? = null
    private var feedPreviewJob: Job? = null
    private var prefetchJob: Job? = null
    private var radioJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var searchJob: Job? = null
    private var debounceSearchJob: Job? = null
    private var accountSectionsJob: Job? = null
    private val socialCache = appContext?.let { FileSocialLikesCache(it.cacheDir) }
    private var followingsLoaded = false
    private var socialLikes: SocialLikesSession? = null
    private var artistLoadJob: Job? = null
    private var profileEditorJob: Job? = null
    private var profileRevision = 0L
    private var parentProfile: ArtistSummary? = null
    private var playlistLoadJob: Job? = null
    private var hasPreparedMedia = false
    // Keep signed URLs only while their request is active, outside persisted/UI state.
    private class PlayingSource(
        val trackId: String,
        val url: String,
        val historyBeforeNext: List<String>?,
        val alternate: Boolean,
    )
    private var playingSource: PlayingSource? = null
    private var crossfadeStartFromZero = false
    private var sleepTimerDeadlineMs: Long? = null
    private var lastAppliedVolume = 1f

    init {
        player.listener = object : AudioPlayer.Listener {
            override fun onProgress(positionMs: Long, durationMs: Long) {
                if (!hasPreparedMedia) return
                val state = _uiState.value
                val current = state.currentTrack
                // Preview metadata can describe the full song until Media3 knows the clip length.
                val useMediaDuration = current != null && durationMs > 0L &&
                    (current.durationMs <= 0L || current.isPreview)
                if (current != null && useMediaDuration && current.durationMs != durationMs) {
                    _uiState.update { s ->
                        val t = s.tracksById[current.id] ?: return@update s
                        s.copy(tracksById = s.tracksById + (current.id to t.copy(durationMs = durationMs)))
                    }
                }
                val trackDuration = if (useMediaDuration) durationMs else current?.durationMs ?: durationMs
                val clampedPos = if (trackDuration > 0L) positionMs.coerceIn(0L, trackDuration) else positionMs.coerceAtLeast(0L)
                _playbackPositionMs.value = clampedPos

                applyCrossfadeVolume(clampedPos, trackDuration, state.audioLab.crossfadeSeconds)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!hasPreparedMedia) return
                if (isPlaying) stopFeedPreview()
                if (_uiState.value.isPlaying != isPlaying) {
                    _uiState.update {
                        it.copy(isPlaying = isPlaying, positionMs = _playbackPositionMs.value)
                    }
                }
            }

            override fun onEnded() {
                if (!hasPreparedMedia) return
                hasPreparedMedia = false
                playingSource = null
                val state = _uiState.value
                if (!state.isPlaying) {
                    _playbackPositionMs.value = 0L
                    _uiState.update { it.copy(positionMs = 0L) }
                    return
                }
                if (state.audioLab.sleepTimer == SleepTimerOption.END_OF_TRACK) {
                    sleepTimerDeadlineMs = null
                    _uiState.update {
                        it.copy(
                            isPlaying = false,
                            positionMs = 0L,
                            audioLab = it.audioLab.copy(
                                sleepTimer = SleepTimerOption.OFF,
                                sleepTimerRemainingSec = null,
                            ),
                            snackbarMessage = UiMessage(R.string.notice_stopped),
                        )
                    }
                    _playbackPositionMs.value = 0L
                } else if (state.repeatMode == RepeatMode.ONE && state.currentTrackId != null) {
                    startPlayback(state.currentTrackId)
                } else {
                    skipNext()
                }
            }

            override fun onSourceUnavailable(message: String) {
                if (!hasPreparedMedia) return
                val failed = playingSource
                val state = _uiState.value
                if (failed == null || !state.isPlaying || state.currentTrackId != failed.trackId) {
                    onError(message)
                    return
                }
                startPlayback(failed.trackId, _playbackPositionMs.value, failed.historyBeforeNext, failed)
            }

            override fun onError(message: String) {
                if (!hasPreparedMedia) return
                hasPreparedMedia = false
                playingSource = null
                _uiState.update {
                    it.copy(isPlaying = false, snackbarMessage = UiMessage(R.string.notice_audio))
                }
            }
        }

        PlaybackCommandBridge.onNext = { skipNext() }
        PlaybackCommandBridge.onPrevious = { skipPrevious() }
        PlaybackCommandBridge.onToggleLike = {
            _uiState.value.currentTrackId?.let(::toggleLike)
        }

        loadPersistedState()
        // Instant startup: hydrate local downloads + disk-cached home first, then refresh live.
        refreshDownloads()
        hydrateThenRefreshCatalog()
        sessionJob = viewModelScope.launch { restoreAccount() }
    }

    private fun loadPersistedState() {
        val ctx = appContext ?: return
        viewModelScope.launch(ioDispatcher) {
            val values = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).all
            val savedLab = (values[KEY_AUDIO_LAB] as? String)?.let(::decodeAudioLab)
            val shuffle = values[KEY_SHUFFLE] as? Boolean ?: false
            val repeat = (values[KEY_REPEAT] as? String)
                ?.let { runCatching { RepeatMode.valueOf(it) }.getOrNull() }
                ?: RepeatMode.OFF
            val autoplay = values[KEY_AUTOPLAY] as? Boolean ?: true
            val playerSettings = PlayerSettings(
                tapToPlayPause = values[KEY_TAP_PLAY_PAUSE] as? Boolean ?: true,
                swipeToSkip = values[KEY_SWIPE_SKIP] as? Boolean ?: true,
                showTimedComments = values[KEY_TIMED_COMMENTS] as? Boolean ?: true,
                quality = StreamQuality.entries.firstOrNull { it.name == values[KEY_QUALITY] } ?: StreamQuality.BEST,
                wifiOnly = values[KEY_WIFI_ONLY] as? Boolean ?: false,
            )

            repository.setStreamQuality(playerSettings.quality)
            _uiState.update { state ->
                state.copy(
                    audioLab = savedLab ?: state.audioLab,
                    shuffleEnabled = shuffle,
                    repeatMode = repeat,
                    autoplayRadio = autoplay,
                    playerSettings = playerSettings,
                )
            }
            savedLab?.let { lab ->
                applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
                applyDspReplayGain(lab.replayGainEnabled)
            }
        }
    }

    private fun persistRecents(recents: List<String>) { history?.saveRecents(recents) }

    private fun persistHistory(historyIds: List<String>) { history?.saveHistory(historyIds) }

    private fun persistPlaybackPrefs(state: SoundWaveUiState) {
        val ctx = appContext ?: return
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_SHUFFLE, state.shuffleEnabled)
            putString(KEY_REPEAT, state.repeatMode.name)
            putBoolean(KEY_AUTOPLAY, state.autoplayRadio)
        }
    }

    private fun persistAudioLab(lab: AudioLabConfig) {
        val ctx = appContext ?: return
        val encoded = JSONObject()
            .put("eqEnabled", lab.eqEnabled)
            .put("preset", lab.activePreset?.name ?: "")
            .put("bands", JSONArray().apply { lab.eqBandsDb.forEach { put(it.toDouble()) } })
            .put("speed", lab.playbackSpeed.toDouble())
            .put("pitchLock", lab.pitchLock)
            .put("replayGain", lab.replayGainEnabled)
            .put("crossfade", lab.crossfadeSeconds)
            .toString()
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_AUDIO_LAB, encoded)
        }
    }

    private fun decodeAudioLab(raw: String): AudioLabConfig? = runCatching {
        val json = JSONObject(raw)
        val presetName = json.optString("preset")
        val preset = presetName.takeIf { it.isNotBlank() }?.let {
            runCatching { EqPreset.valueOf(it) }.getOrNull()
        }
        val bandsJson = json.optJSONArray("bands")
        val bands = if (bandsJson != null && bandsJson.length() == 5) {
            List(5) { idx -> bandsJson.optDouble(idx, 0.0).toFloat().coerceIn(-12f, 12f) }
        } else {
            EqPreset.FLAT.bandsDb
        }
        AudioLabConfig(
            eqEnabled = json.optBoolean("eqEnabled", false),
            activePreset = preset,
            eqBandsDb = bands,
            playbackSpeed = json.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2.0f),
            pitchLock = json.optBoolean("pitchLock", true),
            replayGainEnabled = json.optBoolean("replayGain", true),
            crossfadeSeconds = json.optInt("crossfade", 0).coerceIn(0, 12),
        )
    }.getOrNull()

    private suspend fun restoreAccount() {
        val epoch = accountEpoch
        val restored = try {
            withContext(ioDispatcher) { repository.restoreSession() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            if (epoch == accountEpoch) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_no_network)) }
                loadFavorites(repository.accountId, epoch)
            }
            return
        } catch (_: Exception) {
            if (epoch == accountEpoch) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_session_failed)) }
            }
            return
        }
        if (epoch != accountEpoch) return
        if (restored != null) {
            _uiState.update { it.copy(accountName = restored) }
            loadFavorites(repository.accountId, epoch)
            loadAccountPhoto(epoch)
            refreshCatalog(force = true, manual = false)
            return
        }
        if (appContext != null) {
            WebMutationClient.hydrateSession()
            if (WebMutationClient.hasOfficialSession()) {
                // Show the correct saved library immediately, even while /me is offline.
                val knownOwner = WebMutationClient.officialAccountId?.toString()
                loadFavorites(knownOwner, epoch)
                refreshLikes()
                val user = runCatching { WebMutationClient.officialUserJson() }.getOrNull()
                if (epoch != accountEpoch) return
                val name = user?.text("username")
                if (!name.isNullOrBlank()) {
                    val profile = parseJsonArtist(user, isFollowing = false)
                    if (knownOwner != null && profile?.id != knownOwner) return
                    _uiState.update { it.copy(accountName = name, accountProfile = profile) }
                    if (knownOwner == null) {
                        loadFavorites(user.profileId(), epoch)
                        refreshLikes()
                    }
                    // Paired restore, unlike legacy login, does not reload the catalog.
                    // The feed and followings may have arrived before /me.
                    if (epoch == accountEpoch) refreshSocialLikes()
                    return
                }
                // A missing profile can be a temporary network failure. Keep the saved
                // session and never substitute a guest library for an unidentified account.
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_profile_failed)) }
                return
            }
        }
        if (appContext != null && WebMutationClient.hasOfficialSessionHint()) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_session_failed)) }
            return
        }
        loadFavorites(GUEST, epoch)
    }

    private fun JSONObject.profileId(): String? = entityId("users")?.toString()

    private fun switchAccount() {
        accountEpoch++
        profileEditorJob?.cancel()
        profileRevision++
        favoritesOwner = null
        history = null
        downloadsJob?.cancel()
        transfers.toList().forEach { it.cancel() }
        transfers.clear()
        likesJob?.cancel()
        chartJob?.cancel()
        likeEdits.clear()
        pendingAdds.clear()
        parentProfile = null
        repostEdits.clear()
        cloudReposts = null
        playlistEdits.clear()
        followEdits.clear()
        followingsLoaded = false
        catalogJob?.cancel()
        accountSectionsJob?.cancel()
        socialLikes?.close()
        socialLikes = null
        searchJob?.cancel()
        debounceSearchJob?.cancel()
        playlistLoadJob?.cancel()
        artistLoadJob?.cancel()
        resetPlayback(replacing = false)
        queueEdited = false
        sleepTimerJob?.cancel()
        sleepTimerDeadlineMs = null
        // Start clean rather than carrying new account-specific fields over by default.
        _uiState.update { state ->
            val offline = state.downloads.filter { !it.localPath.isNullOrBlank() }
                .map { it.copy(isLiked = false, isReposted = false) }
            SoundWaveUiState(
                activeTab = state.activeTab,
                librarySort = state.librarySort,
                downloads = offline,
                tracksById = offline.associateBy { it.id },
                appearance = state.appearance,
                playerSettings = state.playerSettings,
                shuffleEnabled = state.shuffleEnabled,
                repeatMode = state.repeatMode,
                autoplayRadio = state.autoplayRadio,
                audioLab = state.audioLab.copy(sleepTimer = SleepTimerOption.OFF, sleepTimerRemainingSec = null),
            )
        }
        PlaybackCommandBridge.notifyLikedState(false)
    }

    private suspend fun loadFavorites(owner: String?, epoch: Long) {
        if (owner == null || epoch != accountEpoch) return
        val scoped = appContext?.let { AccountHistory(it.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE), owner) }
        val previousHistory = scoped?.let { withContext(ioDispatcher) { it.read() } }
        if (epoch != accountEpoch) return
        history = scoped
        _uiState.update { state ->
            state.copy(
                accountId = owner.takeUnless { it == GUEST },
                recentSearches = state.recentSearches.ifEmpty { previousHistory?.first.orEmpty() },
                historyTrackIds = state.historyTrackIds.ifEmpty { previousHistory?.second.orEmpty() },
            )
        }
        // Hydrate only the last confirmed roster of this owner, never over a live response.
        if (socialCache != null && owner != GUEST && !followingsLoaded) {
            val cached = try {
                withContext(ioDispatcher) { socialCache.followings(owner) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                android.util.Log.w("SoundWave", "social roster read failed")
                emptyList()
            }
            if (epoch != accountEpoch) return
            if (!followingsLoaded && cached.isNotEmpty()) {
                _uiState.update { state ->
                    state.copy(artists = (cached.map { it.withFollowState() } + state.artists).distinctBy { it.id })
                }
                refreshSocialLikes()
            }
        }
        favoritesMutex.withLock {
            // A confirmed like is cached separately: an unlike must still go to SoundCloud.
            val cloud = try {
                if (owner != GUEST) cloudCache?.read(owner) else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // The network can rebuild a damaged cache.
            }
            val local = readFavorites(owner)
            if (epoch != accountEpoch) return
            favoritesOwner = owner
            if (cloud != null && (cloud.tracks.isNotEmpty() || cloud.edits.isNotEmpty())) {
                likeEdits.putAll(cloud.edits)
                // An interrupted re-like supersedes the earlier confirmed unlike.
                for (track in cloud.pendingAdds) likeEdits.remove(track.id)
                applyCloudLikes(cloud.tracks)
            }
            // Process death can interrupt a POST. Preserve the tap locally without replaying
            // a mutation. A matching server entry will promote it on the next successful read.
            val interrupted = cloud?.pendingAdds.orEmpty().asReversed()
            val saved = (interrupted + local).distinctBy { it.id }
            if (saved.isNotEmpty()) {
                _uiState.update { state ->
                    val localIds = saved.mapTo(linkedSetOf()) { it.id } - state.cloudLikeIds.orEmpty().toSet()
                    val tracks = state.tracksById.toMutableMap()
                    for (track in saved) {
                        if (track.id in localIds) tracks[track.id] = (tracks[track.id] ?: track).copy(isLiked = true)
                    }
                    state.copy(tracksById = tracks, localLikeIds = localIds)
                }
                if (interrupted.isNotEmpty() && writeFavorites(owner, _uiState.value.localLikeIds) && epoch == accountEpoch) {
                    // Once the local copy exists, do not resurrect it after an offline unlike.
                    persistCloudLikes(owner)
                }
            }
            _uiState.value.currentTrack?.let { PlaybackCommandBridge.notifyLikedState(it.isLiked) }
        }
    }

    private suspend fun readFavorites(owner: String): List<Track> = try {
        favorites?.read(owner).orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_favorites_failed)) }
        emptyList()
    }

    private fun refreshLikes() {
        val owner = favoritesOwner?.takeUnless { it == GUEST } ?: return
        val epoch = accountEpoch
        likesJob?.cancel()
        likesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingLikes = true, likesError = null) }
            val editsAtStart = likeEdits.toMap()
            val result = try {
                withContext(ioDispatcher) { repository.getLikedTracks() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch) return@launch
                val error = when ((e as? SoundCloudStatusException)?.status) {
                    401 -> UiMessage(R.string.notice_likes_login)
                    429 -> UiMessage(R.string.notice_rate_limit)
                    else -> UiMessage(R.string.notice_likes_refresh)
                }
                _uiState.update { it.copy(isLoadingLikes = false, likesError = error) }
                return@launch
            }
            currentCoroutineContext().ensureActive()
            if (epoch != accountEpoch) return@launch
            if (result == null) {
                _uiState.update { it.copy(isLoadingLikes = false) }
                return@launch
            }
            favoritesMutex.withLock {
                if (epoch != accountEpoch) return@launch
                val oldLocal = _uiState.value.localLikeIds
                // A successful POST can precede its appearance in the collections snapshot.
                // Stop protecting it once observed, or after a short grace period so external
                // changes can still win. Never acknowledge a newer edit with an older read.
                val remoteIds = result.mapTo(hashSetOf()) { it.id }
                val now = nowMs()
                likeEdits.entries.removeAll { (id, edit) ->
                    editsAtStart[id] === edit &&
                        (edit.liked == (id in remoteIds) || now - edit.atMs !in 0L until LIKE_SYNC_GRACE_MS)
                }
                applyCloudLikes(result)
                val state = _uiState.value
                state.currentTrack?.let { PlaybackCommandBridge.notifyLikedState(it.isLiked) }
                persistCloudLikes(owner)
                if (epoch != accountEpoch) return@launch
                if (oldLocal != state.localLikeIds) {
                    // A previously offline favorite has since been liked in SoundCloud.
                    writeFavorites(owner, state.localLikeIds)
                }
            }
        }
    }

    /** Keep server order independent of the order tracks happened to enter the catalog. */
    private fun applyCloudLikes(remote: List<Track>) {
        val server = remote.mapTo(linkedSetOf()) { it.id }
        val state = _uiState.value
        val local = state.localLikeIds - server
        // A concurrent re-like also moves the song to the front, even if an older
        // snapshot still contains it at its original position.
        val pending = likeEdits.filterValues { it.liked }.keys.reversed()
        val cloud = pending + server.filterNot(likeEdits::containsKey)
        val liked = local + cloud
        val tracks = state.mergeTracks(remote, accountSnapshot = true).mapValues { (id, track) ->
            val value = id in liked
            if (track.isLiked == value) track else track.copy(isLiked = value)
        }
        _uiState.update {
            it.copy(
                tracksById = tracks,
                localLikeIds = local,
                cloudLikeIds = cloud,
                isLoadingLikes = false,
                likesError = null,
                // The queue may already exist when signed-in playback policy arrives.
                queueTrackIds = tracks.playableQueue(it.queueTrackIds, it.currentTrackId, allowReplay = true),
            )
        }
    }

    /** Called under favoritesMutex so disk order matches UI mutations. */
    private suspend fun persistCloudLikes(owner: String) {
        val cache = cloudCache ?: return
        val state = _uiState.value
        val snapshot = CloudLikesSnapshot(
            tracks = state.cloudLikeIds.orEmpty().mapNotNull(state.tracksById::get),
            edits = likeEdits.toMap(),
            pendingAdds = pendingAdds.values.toList(),
        )
        try {
            cache.write(owner, snapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (favoritesOwner == owner) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_likes_save)) }
            }
        }
    }

    private suspend fun writeFavorites(owner: String, ids: Collection<String>): Boolean {
        val store = favorites ?: return false
        return try {
            store.write(owner, ids.mapNotNull(_uiState.value.tracksById::get))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (favoritesOwner == owner) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_likes_save)) }
            }
            false
        }
    }

    /** Catalog, playlists and search may contain older copies of the same track. */
    private fun SoundWaveUiState.mergeTracks(
        incoming: Iterable<Track>,
        accountSnapshot: Boolean = false,
    ): Map<String, Track> {
        val merged = tracksById.toMutableMap()
        for (track in incoming) {
            val old = merged[track.id]
            val decision = likeEdits[track.id]?.liked
            // Public charts, search and radio do not know the account's playback policy.
            if (!accountSnapshot && old?.isLiked == true && cloudLikeIds != null && track.id !in localLikeIds &&
                track.restriction != null && track.localPath == null
            ) continue
            if (!accountSnapshot && old != null && (old.restriction != null || old.isPreview) &&
                track.restriction == null && !track.isPreview && track.localPath == null
            ) continue
            if (old != null && track.restriction == TrackRestriction.MISSING) {
                // A missing metadata row should not replace a known title or offline file.
                merged[track.id] = old.copy(restriction = track.restriction)
                continue
            }
            // Only a new likes snapshot or a successful edit may change an authoritative heart.
            val liked = decision ?: if (cloudLikeIds != null) old?.isLiked == true else old?.isLiked == true || track.isLiked
            val reposted = repostEdits[track.id] ?: cloudReposts?.contains(track.id)
                ?: (old?.isReposted == true || track.isReposted)
            merged[track.id] = if (old == null) track.copy(isLiked = liked, isReposted = reposted) else track.copy(
                artworkUrl = track.artworkUrl ?: old.artworkUrl,
                artistAvatarUrl = track.artistAvatarUrl ?: old.artistAvatarUrl,
                isLiked = liked,
                likesCount = if (decision != null) old.likesCount else track.likesCount,
                localPath = old.localPath ?: track.localPath,
                isReposted = reposted,
                commentsCount = maxOf(old.commentsCount, track.commentsCount),
            )
        }
        return merged
    }

    override fun onCleared() {
        PlaybackCommandBridge.onNext = null
        PlaybackCommandBridge.onPrevious = null
        PlaybackCommandBridge.onToggleLike = null
        catalogJob?.cancel()
        downloadsJob?.cancel()
        playlistPlaybackJob?.cancel()
        playbackJob?.cancel()
        prefetchJob?.cancel()
        radioJob?.cancel()
        sleepTimerJob?.cancel()
        searchJob?.cancel()
        debounceSearchJob?.cancel()
        accountSectionsJob?.cancel()
        socialLikes?.close()
        socialLikes = null
        artistLoadJob?.cancel()
        playlistLoadJob?.cancel()
        player.release()
        (repository as? AutoCloseable)?.close()
        super.onCleared()
    }

    /** Creates the production graph: Rust catalog + ExoPlayer audio. */
    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val app = context.applicationContext
            val musicDir = File(app.getExternalFilesDir(null) ?: app.filesDir, "Music")
            return SoundWaveViewModel(
                repository = RustCatalogRepository(
                    downloadDir = musicDir,
                    appContext = app,
                ),
                player = Media3AudioPlayer(app),
                appContext = app,
            ) as T
        }
    }

    private fun hydrateThenRefreshCatalog() {
        catalogJob = viewModelScope.launch {
            val cached = runCatching { repository.getCachedHome() }.getOrNull()
            currentCoroutineContext().ensureActive()
            if (cached != null) {
                val (cachedTracks, cachedHome) = cached
                applyCatalogSnapshot(cachedTracks, cachedHome)
            }
            refreshCatalogInternal(force = false, showRefreshing = false)
        }
    }

    fun selectChartGenre(genre: ChartGenre?) {
        chartJob?.cancel()
        _uiState.update { it.copy(genreChart = genre?.let(::GenreChart)) }
        if (genre == null) return
        chartJob = viewModelScope.launch {
            val tracks = try {
                withContext(ioDispatcher) { repository.getTrending(genre) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            _uiState.update { state ->
                val merged = state.mergeTracks(tracks)
                val ids = tracks.map { it.id }.distinct()
                state.copy(tracksById = merged, genreChart = GenreChart(genre, ids))
            }
        }
    }

    fun refreshCatalog(force: Boolean = true, manual: Boolean = true) {
        if (favoritesOwner == null && appContext != null && WebMutationClient.hasOfficialSession()) {
            // /me can fail during the first pairing. A refresh should recover without another login.
            val epoch = accountEpoch
            viewModelScope.launch {
                val user = runCatching { WebMutationClient.officialUserJson() }.getOrNull() ?: return@launch
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch || favoritesOwner != null) return@launch
                loadFavorites(user.profileId(), epoch)
                if (epoch != accountEpoch) return@launch
                val profile = parseJsonArtist(user, isFollowing = false)
                _uiState.update { it.copy(accountName = profile?.name ?: "SoundCloud", accountProfile = profile) }
                refreshSocialLikes()
                refreshLikes()
            }
        } else refreshLikes()
        catalogJob?.cancel()
        accountSectionsJob?.cancel()
        catalogJob = viewModelScope.launch {
            refreshCatalogInternal(force = force, showRefreshing = force, syncLikes = manual && force)
        }
    }

    private suspend fun refreshCatalogInternal(force: Boolean, showRefreshing: Boolean, syncLikes: Boolean = false) = coroutineScope {
        val epoch = accountEpoch
        if (force) {
            repository.invalidateCache()
            // Home filters are scoped to this response; don't replay an old action on refresh.
            if (_uiState.value.homeFeed.sections.isNotEmpty()) selectChartGenre(null)
            else _uiState.value.genreChart?.let { selectChartGenre(it.genre) }
        }
        _uiState.update { state ->
            state.copy(
                isLoading = state.tracksById.isEmpty() && !showRefreshing,
                isRefreshing = showRefreshing,
            )
        }
        launch { loadPlaylistLibrary(epoch) }
        val tracks = runCatching {
            withContext(ioDispatcher) { repository.getAllTracks() }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            if (epoch != accountEpoch) return@coroutineScope
            android.util.Log.e("SoundWave", "catalog refresh failed: ${error.javaClass.simpleName}")
            scheduleAccountSections(syncLikes)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    snackbarMessage = if (it.tracksById.isEmpty()) {
                        UiMessage(R.string.notice_catalog_failed, error.catalogMessage())
                    } else {
                        UiMessage(R.string.notice_catalog_refresh)
                    },
                )
            }
            return@coroutineScope
        }
        val home = runCatching {
            withContext(ioDispatcher) { repository.getHomeFeed() }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            // Never fabricate a chart or recommendations from unordered catalog metadata.
            _uiState.value.homeFeed
        }
        currentCoroutineContext().ensureActive()
        if (epoch != accountEpoch) return@coroutineScope
        applyCatalogSnapshot(tracks, home)
        android.util.Log.i("SoundWave", "catalog loaded: tracks=${tracks.size}")
        loadComments(_uiState.value.currentTrackId)
        scheduleAccountSections(syncLikes)
        // Some accounts only get playlist cards. Resolve one real recommendation, without
        // treating it as a saved playlist, editing Home or replacing the playback queue.
        if (_uiState.value.discoverTrackIds.isEmpty()) loadDiscoverMix(home, epoch)
    }

    private suspend fun loadDiscoverMix(home: HomeFeedData, epoch: Long) {
        val mix = home.sections.asSequence().filter { it.layout != HomeLayout.SHORTCUTS }
            .flatMap { it.cards.asSequence() }.filterIsInstance<HomeCard.Collection>()
            .mapNotNull { home.recommendedPlaylists[it.id] }.firstOrNull { !it.isStation } ?: return
        val full = try {
            withContext(ioDispatcher) { repository.getPlaylist(mix.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // Discover shows Retry. Never fill it with unrelated library or search tracks.
        } ?: return
        currentCoroutineContext().ensureActive()
        if (epoch != accountEpoch || full.id != mix.id || full.tracks.isEmpty()) return
        _uiState.update { state ->
            val tracks = state.mergeTracks(full.tracks)
            state.copy(tracksById = tracks, discoverMix = mix.copy(trackIds = full.tracks.map { it.id }))
        }
    }

    private fun scheduleAccountSections(syncLikes: Boolean) {
        accountSectionsJob?.cancel()
        accountSectionsJob = viewModelScope.launch { loadAccountSections(syncLikes) }
    }

    /** Preserve server order and keep a queue of excerpts separate from full tracks. */
    private fun Map<String, Track>.playableQueue(
        ids: List<String>, currentId: String?, allowReplay: Boolean = false,
    ): List<String> {
        val preview = currentId?.let(::get)?.isPreview == true
        // Building a queue drops the seed. An explicit Play Next/Last can add it back once.
        return ids.filter { id ->
            (allowReplay || id != currentId) && get(id)?.let { it.isAvailable && it.isPreview == preview } == true
        }
    }

    private fun applyCatalogSnapshot(
        tracks: List<Track>,
        home: HomeFeedData,
    ) {
        _uiState.update { state ->
            val mergedTracks = mergeWithDownloads(tracks, state.downloads)
            val allTracks = state.mergeTracks(mergedTracks.values)
            // The initially suggested track and queue must belong to one shelf, never a
            // concatenation of the chart, personal recommendations and followings.
            val suggested = home.sections.firstOrNull { section ->
                section.layout != HomeLayout.TRENDING && section.trackIds.any { allTracks[it]?.isAvailable == true }
            }?.trackIds
            val currentId = state.currentTrackId?.takeIf {
                it in allTracks && (queueEdited || home.sections.isEmpty() || it in (suggested ?: home.trendingTrackIds))
            } ?: (suggested ?: home.quickPickTrackIds).firstOrNull { allTracks[it]?.isAvailable == true }
                ?: tracks.firstOrNull { allTracks[it.id]?.isAvailable == true }?.id
            val nextQueue = if (queueEdited) {
                state.queueTrackIds
            } else {
                allTracks.playableQueue(suggested ?: home.trendingTrackIds, currentId).distinct()
            }
            state.copy(
                tracksById = allTracks,
                homeFeed = home,
                discoverMix = null,
                currentTrackId = currentId,
                queueTrackIds = nextQueue,
                isLoading = false,
                isRefreshing = false,
            )
        }
        _uiState.value.currentTrack?.let { PlaybackCommandBridge.notifyLikedState(it.isLiked) }
    }

    /** Preserves rich API metadata while attaching `localPath` from offline downloads. */
    private fun mergeWithDownloads(
        apiTracks: List<Track>,
        downloads: List<Track>,
    ): Map<String, Track> {
        val downloadsById = downloads.associateBy { it.id }
        val result = LinkedHashMap<String, Track>(apiTracks.size + downloads.size)
        for (track in apiTracks) {
            val local = downloadsById[track.id]
            result[track.id] = if (local?.localPath != null) {
                track.copy(localPath = local.localPath)
            } else {
                track
            }
        }
        for (dl in downloads) {
            if (!result.containsKey(dl.id)) {
                result[dl.id] = dl
            }
        }
        return result
    }

    private suspend fun loadPlaylistLibrary(epoch: Long) {
        val revision = playlistRevision
        _uiState.update { it.copy(playlistLibraryState = PlaylistLibraryState.LOADING) }
        val playlists = try {
            withContext(ioDispatcher) { repository.getPlaylists().distinctBy { it.id } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (epoch != accountEpoch) return
            val failure = when (e) {
                is SoundCloudStatusException -> when (e.status) {
                    401 -> PlaylistLibraryState.UNAUTHORIZED
                    403 -> PlaylistLibraryState.FORBIDDEN
                    429 -> PlaylistLibraryState.RATE_LIMITED
                    else -> PlaylistLibraryState.FAILED
                }
                is IOException -> PlaylistLibraryState.NETWORK_ERROR
                is JSONException -> PlaylistLibraryState.INVALID_RESPONSE
                else -> PlaylistLibraryState.FAILED
            }
            // Exception messages can contain URLs or JSON from the user's library.
            val reason = if (e is SoundCloudStatusException) "HTTP ${e.status}" else failure.name
            android.util.Log.w("SoundWave", "playlist load failed: $reason")
            _uiState.update { it.copy(playlistLibraryState = failure) }
            return
        }
        if (epoch != accountEpoch) return
        if (BuildConfig.DEBUG) android.util.Log.i("SoundWave", "playlists loaded: ${playlists.size}")
        _uiState.update { state ->
            // A slow library request must not undo changes made while it was loading.
            val edited = state.playlists.filter { (playlistEdits[it.id] ?: 0L) > revision }
            val current = if (edited.isEmpty()) playlists else (edited + playlists).distinctBy { it.id }
            state.copy(
                tracksById = state.mergeTracks(current.flatMap { it.tracks }),
                playlists = current,
                playlistLibraryState = PlaylistLibraryState.READY,
            )
        }
    }

    private suspend fun loadAccountSections(syncLikes: Boolean) = coroutineScope {
        val epoch = accountEpoch
        launch {
            val ids = runCatching { withContext(ioDispatcher) { repository.getRepostedTrackIds() } }
                .getOrNull() ?: return@launch
            currentCoroutineContext().ensureActive()
            if (epoch != accountEpoch) return@launch
            cloudReposts = ids
            repostEdits.entries.removeAll { (id, value) -> (id in ids) == value }
            _uiState.update { state ->
                state.copy(tracksById = state.tracksById.mapValues { (id, track) ->
                    val reposted = repostEdits[id] ?: (id in ids)
                    if (track.isReposted == reposted) track else track.copy(isReposted = reposted)
                })
            }
        }
        val feedDef = async(ioDispatcher) { runCatching { repository.getFollowingFeed() }.getOrDefault(emptyList()) }
        val artistsDef = async(ioDispatcher) { runCatching { repository.getArtists() }.getOrNull() }
        val genresDef = async(ioDispatcher) { runCatching { repository.getGenreTiles() }.getOrDefault(emptyList()) }

        val snapshot = artistsDef.await()
        val artists = snapshot ?: _uiState.value.artists
        val artistsById = artists.associateBy { it.id }
        val feed = feedDef.await().map { item ->
            val actor = item.reposterId?.let(artistsById::get) ?: return@map item
            item.copy(repostedBy = actor.name, reposterAvatarUrl = actor.avatarUrl ?: item.reposterAvatarUrl)
        }
        val genres = genresDef.await()
        currentCoroutineContext().ensureActive()
        if (epoch != accountEpoch) return@coroutineScope
        android.util.Log.i(
            "SoundWave",
            "account sections: feed=${feed.size} artists=${artists.size}",
        )
        _uiState.update { state ->
            val feedTracks = feed.mapNotNull { it.track }
            // A recent confirmed follow may not have propagated to the list yet.
            val confirmed = state.artists.filter { followEdits[it.id] == true }
            val refreshed = (artists + confirmed).distinctBy { it.id }.map { it.withFollowState() }
            val following = refreshed.associate { it.id to it.isFollowing }
            state.copy(
                tracksById = state.mergeTracks(feedTracks),
                feedItems = feed,
                likedByTrack = if (state.artists == refreshed) state.likedByTrack else emptyMap(),
                artists = refreshed,
                selectedArtist = state.selectedArtist?.let { it.withFollowState(following[it.id]) },
                remoteSearchArtists = state.remoteSearchArtists.map { it.withFollowState(following[it.id]) },
                genres = genres,
            )
        }
        if (snapshot != null) followingsLoaded = true
        refreshSocialLikes(force = syncLikes)
    }

    private fun socialOwner(): String? {
        val state = _uiState.value
        val owner = state.accountId ?: return null
        // A paired restore can hydrate the index while /me is pending. likedBy() still
        // requires a signed-in name, and no public scan runs before that point.
        val source = if (appContext != null && WebMutationClient.hasOfficialSession()) {
            WebMutationClient.officialAccountId?.toString()
        } else repository.accountId?.takeIf { state.accountName != null }
        return owner.takeIf { it == source }
    }

    private fun refreshSocialLikes(force: Boolean = false) {
        val owner = socialOwner() ?: return
        val session = socialLikes ?: SocialLikesSession(
            viewModelScope, repository, ioDispatcher, _uiState, isCurrent = { owner == socialOwner() },
            cache = socialCache, now = nowMs, requestIntervalMs = socialRequestIntervalMs,
        ).also { socialLikes = it }
        val sync = _uiState.value.accountName != null && (followingsLoaded || followEdits.isNotEmpty())
        session.refresh(force = force, sync = sync)
    }

    fun login(token: String, refreshToken: String? = null) {
        sessionJob?.cancel()
        sessionJob = viewModelScope.launch {
            runCatching { checkNotNull(repository.login(token, refreshToken)) }
                .onSuccess { name ->
                    currentCoroutineContext().ensureActive()
                    switchAccount()
                    val showGreeting = repository.consumeLoginGreeting()
                    _uiState.update {
                        it.copy(
                            accountName = name,
                            snackbarMessage = if (showGreeting) {
                                UiMessage(R.string.notice_signed_in, name)
                            } else {
                                null
                            },
                        )
                    }
                    loadFavorites(repository.accountId, accountEpoch)
                    loadAccountPhoto(accountEpoch)
                    refreshCatalog(force = true, manual = false)
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _uiState.update {
                        it.copy(snackbarMessage = UiMessage(R.string.notice_login_failed))
                    }
                }
        }
    }

    fun loginOfficial(mobileToken: String) {
        sessionJob?.cancel()
        sessionJob = viewModelScope.launch {
            try {
                WebMutationClient.acceptOfficialSession(mobileToken, WebMutationClient.currentDataDomeCookie())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_login_save)) }
                return@launch
            }
            switchAccount()
            val user = runCatching { WebMutationClient.officialUserJson() }.getOrNull()
            currentCoroutineContext().ensureActive()
            val name = user?.text("username")
            if (BuildConfig.DEBUG) {
                android.util.Log.i("SoundWave", "official login: hasName=${!name.isNullOrBlank()}")
            }
            _uiState.update {
                it.copy(
                    accountName = name ?: "SoundCloud",
                    accountProfile = user?.let { row -> parseJsonArtist(row, isFollowing = false) },
                    snackbarMessage = name?.let { value -> UiMessage(R.string.notice_signed_in, value) },
                )
            }
            loadFavorites(user?.profileId(), accountEpoch)
            refreshCatalog(force = true, manual = false)
        }
    }

    fun logout() {
        sessionJob?.cancel()
        sessionJob = viewModelScope.launch {
            val previousName = _uiState.value.accountName
            persistHistory(emptyList())
            switchAccount()
            val mobileCleared = appContext == null || runCatching { WebMutationClient.clearMobileToken() }.isSuccess
            val sessionCleared = runCatching { repository.logout() }.isSuccess
            currentCoroutineContext().ensureActive()
            if (!mobileCleared || !sessionCleared) {
                // Keep the logout action available for retry; don't load a guest library on a failed logout.
                _uiState.update { it.copy(accountName = previousName, snackbarMessage = UiMessage(R.string.notice_logout_failed)) }
                return@launch
            }
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_signed_out)) }
            loadFavorites(GUEST, accountEpoch)
            refreshCatalog(force = true, manual = false)
        }
    }

    private fun unavailable(trackId: String): Boolean {
        val track = _uiState.value.tracksById[trackId] ?: return true
        if (track.isAvailable) return false
        _uiState.update { it.copy(snackbarMessage = track.restriction?.let { UiMessage(it.playbackMessageRes) }, trackNotice = null) }
        return true
    }

    private fun launchTransfer(block: suspend () -> Unit) {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) { block() }
        transfers.add(job)
        job.invokeOnCompletion { transfers.remove(job) }
        job.start()
    }

    fun downloadTrack(trackId: String) {
        if (_uiState.value.tracksById[trackId]?.isAvailable == false && unavailable(trackId)) return
        if (_uiState.value.tracksById[trackId]?.isPreview == true) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_download_preview)) }
            return
        }
        if (trackId in _uiState.value.downloadingTrackIds) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_already_downloading)) }
            return
        }
        val epoch = accountEpoch
        val wifiOnly = _uiState.value.playerSettings.wifiOnly
        launchTransfer {
            _uiState.update {
                it.copy(
                    downloadingTrackIds = it.downloadingTrackIds + trackId,
                    snackbarMessage = UiMessage(R.string.notice_downloading),
                )
            }
            try {
                val path = withContext(ioDispatcher) {
                    if (wifiOnly) downloadOnWifi(appContext) { repository.downloadTrack(trackId) }
                    else repository.downloadTrack(trackId)
                }
                if (epoch != accountEpoch) return@launchTransfer
                if (path.isNullOrBlank()) {
                    _uiState.update {
                        it.copy(snackbarMessage = UiMessage(R.string.notice_download_empty))
                    }
                    return@launchTransfer
                }
                val name = path.substringAfterLast('/')
                _uiState.update { state ->
                    val updatedTrack = state.tracksById[trackId]?.copy(localPath = path)
                    state.copy(
                        tracksById = if (updatedTrack != null) state.tracksById + (trackId to updatedTrack) else state.tracksById,
                        snackbarMessage = UiMessage(R.string.notice_saved_offline, name),
                    )
                }
                refreshDownloads()
            } catch (_: WifiRequired) {
                if (epoch == accountEpoch) _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.wifi_required)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (epoch != accountEpoch) return@launchTransfer
                android.util.Log.e("SoundWave", "download failed: ${error.javaClass.simpleName}")
                val detail = error.catalogMessage()
                _uiState.update {
                    it.copy(snackbarMessage = UiMessage(R.string.notice_download_failed, detail))
                }
            } finally {
                if (epoch == accountEpoch) _uiState.update { it.copy(downloadingTrackIds = it.downloadingTrackIds - trackId) }
            }
        }
    }

    fun refreshDownloads() {
        downloadsJob?.cancel()
        downloadsJob = viewModelScope.launch {
            val list = try {
                withContext(ioDispatcher) { repository.getDownloads() }.distinctBy { it.id }
                    .map { it.copy(isLiked = false, isReposted = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_downloads_failed)) }
                return@launch
            }
            _uiState.update { state ->
                val updatedMap = state.tracksById.toMutableMap()
                val available = list.mapTo(hashSetOf()) { it.id }
                for (removed in state.downloads) {
                    if (removed.id !in available) {
                        updatedMap[removed.id]?.let { updatedMap[removed.id] = it.copy(localPath = null) }
                    }
                }
                for (dl in list) {
                    val existing = updatedMap[dl.id]
                    updatedMap[dl.id] = if (existing != null) {
                        existing.copy(localPath = dl.localPath)
                    } else {
                        dl
                    }
                }
                val fallbackCurrentId = state.currentTrackId ?: list.firstOrNull()?.id
                val fallbackQueue = if (state.queueTrackIds.isEmpty() && state.currentTrackId == null && list.size > 1) {
                    list.drop(1).map { it.id }
                } else {
                    state.queueTrackIds
                }
                state.copy(
                    downloads = list,
                    tracksById = updatedMap,
                    currentTrackId = fallbackCurrentId,
                    queueTrackIds = fallbackQueue,
                )
            }
        }
    }

    fun deleteDownload(trackId: String) {
        viewModelScope.launch {
            val ok = withContext(ioDispatcher) {
                runCatching { repository.deleteDownload(trackId) }.getOrDefault(false)
            }
            if (ok) {
                _uiState.update { state ->
                    val updatedTrack = state.tracksById[trackId]?.copy(localPath = null)
                    state.copy(
                        downloads = state.downloads.filterNot { it.id == trackId },
                        tracksById = if (updatedTrack != null) state.tracksById + (trackId to updatedTrack) else state.tracksById,
                        snackbarMessage = UiMessage(R.string.notice_download_removed),
                    )
                }
                refreshDownloads()
            } else {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_remove_failed)) }
            }
        }
    }

    fun exportDownloads() {
        if (_uiState.value.exportingDownloads) return
        val epoch = accountEpoch
        launchTransfer {
            _uiState.update { it.copy(exportingDownloads = true) }
            try {
                val count = withContext(ioDispatcher) { repository.exportDownloads() }
                if (epoch != accountEpoch) return@launchTransfer
                val message = if (count > 0) UiMessage(R.string.notice_exported, count) else UiMessage(R.string.notice_no_export)
                _uiState.update { it.copy(snackbarMessage = message) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (epoch == accountEpoch) _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_file_failed)) }
            } finally {
                if (epoch == accountEpoch) _uiState.update { it.copy(exportingDownloads = false) }
            }
        }
    }

    /** A null response is not a confirmation. Never surface request URLs or response bodies. */
    private suspend fun <T : Any> accountWrite(
        epoch: Long,
        failure: UiMessage,
        request: suspend () -> T?,
    ): T? {
        var message = failure
        val result = try {
            request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = when (e) {
                is SoundCloudStatusException -> when (e.status) {
                    401 -> UiMessage(R.string.notice_login_401)
                    403 -> if (e.captcha) UiMessage(R.string.notice_captcha) else UiMessage(R.string.notice_forbidden)
                    429 -> UiMessage(R.string.notice_too_many)
                    else -> UiMessage(R.string.notice_write_failure, failure, e.status)
                }
                is IOException -> UiMessage(R.string.notice_check_later)
                else -> failure
            }
            null
        }
        currentCoroutineContext().ensureActive()
        if (epoch != accountEpoch) return null
        if (result == null) _uiState.update { it.copy(snackbarMessage = message) }
        return result
    }

    fun createPlaylist(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val epoch = accountEpoch
        viewModelScope.launch {
            val playlist = accountWrite(epoch, UiMessage(R.string.notice_create_failed)) {
                repository.createPlaylist(clean)
            } ?: return@launch
            playlistEdits[playlist.id] = ++playlistRevision
            _uiState.update { state ->
                state.copy(
                    playlists = listOf(playlist) + state.playlists.filterNot { it.id == playlist.id },
                    activeTab = AppTab.LIBRARY,
                    isLibrarySectionOpen = true,
                    librarySection = LibrarySection.PLAYLISTS,
                    snackbarMessage = UiMessage(R.string.notice_created, playlist.title.ifBlank { UiMessage(R.string.untitled_playlist) }),
                )
            }
        }
    }

    fun saveQueueAsPlaylist(title: String) {
        val state = _uiState.value
        savePlaylist(title, listOfNotNull(state.currentTrackId) + state.queueTrackIds)
    }

    fun saveTrackAsPlaylist(title: String, trackId: String) {
        if (trackId !in _uiState.value.tracksById || trackId.toULongOrNull() == null) return
        savePlaylist(title, listOf(trackId), singleTrack = true)
    }

    private fun savePlaylist(title: String, trackIds: List<String>, singleTrack: Boolean = false) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        if (trackIds.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_queue_empty)) }
            return
        }
        val epoch = accountEpoch
        viewModelScope.launch {
            val failure = if (singleTrack) R.string.notice_create_failed else R.string.notice_queue_failed
            val created = accountWrite(epoch, UiMessage(failure)) {
                repository.createPlaylistWithTracks(clean, trackIds)
            } ?: return@launch
            // A newly created playlist can be returned as a stub. Read once, never retry the POST.
            val saved = if (!created.isPartial && created.trackIds == trackIds) created else try {
                repository.getPlaylist(created.id)?.takeIf { it.id == created.id } ?: created
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                created
            }
            currentCoroutineContext().ensureActive()
            if (epoch != accountEpoch) return@launch
            val confirmed = !saved.isPartial && saved.trackIds == trackIds
            playlistEdits[saved.id] = ++playlistRevision
            _uiState.update { s ->
                val playlist = if (confirmed && saved.tracks.isEmpty()) {
                    val tracks = saved.trackIds.mapNotNull(s.tracksById::get)
                    saved.copy(
                        tracks = tracks,
                        isPartial = tracks.size != saved.trackIds.size,
                        reportedTrackCount = saved.trackIds.size,
                        artworkUrl = saved.artworkUrl ?: tracks.firstOrNull()?.artworkUrl,
                    )
                } else saved
                s.copy(
                    playlists = listOf(playlist) + s.playlists.filterNot { it.id == playlist.id },
                    snackbarMessage = if (confirmed) {
                        UiMessage(
                            if (singleTrack) R.string.notice_created else R.string.notice_queue_saved,
                            playlist.title.ifBlank { UiMessage(R.string.untitled_playlist) },
                        )
                    } else {
                        UiMessage(R.string.notice_queue_unconfirmed)
                    },
                )
            }
        }
    }

    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        updatePlaylistTrack(playlistId, trackId, add = true)
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        updatePlaylistTrack(playlistId, trackId, add = false)
    }

    private fun updatePlaylistTrack(playlistId: String, trackId: String, add: Boolean) {
        val source = _uiState.value.playlists.firstOrNull { it.id == playlistId }
        if (source?.canEdit != true) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_read_only)) }
            return
        }
        val epoch = accountEpoch
        viewModelScope.launch {
            accountWrite(epoch, if (add) UiMessage(R.string.notice_add_failed) else UiMessage(R.string.notice_remove_track_failed)) {
                val confirmed = if (add) repository.addTrackToPlaylist(playlistId, trackId)
                    else repository.removeTrackFromPlaylist(playlistId, trackId)
                confirmed.takeIf { it }
            } ?: return@launch
            playlistEdits[playlistId] = ++playlistRevision
            _uiState.update { state ->
                val playlist = state.playlists.firstOrNull { it.id == playlistId } ?: source
                val track = state.tracksById[trackId]
                val updated = if ((trackId in playlist.trackIds) == add) playlist else {
                    val ids = if (add) playlist.trackIds + trackId else playlist.trackIds.filterNot { it == trackId }
                    val rows = if (add) playlist.tracks + listOfNotNull(track) else playlist.tracks.filterNot { it.id == trackId }
                    playlist.copy(
                        trackIds = ids,
                        tracks = rows,
                        isPartial = playlist.isPartial || rows.size != ids.size,
                        reportedTrackCount = if (playlist.isPartial) playlist.reportedTrackCount else ids.size,
                        artworkUrl = playlist.artworkUrl ?: rows.firstOrNull()?.artworkUrl,
                    )
                }
                val playlists = if (state.playlists.none { it.id == playlistId }) state.playlists + updated
                    else state.playlists.map { if (it.id == playlistId) updated else it }
                state.copy(
                    playlists = playlists,
                    snackbarMessage = when {
                        !add -> UiMessage(R.string.notice_removed)
                        trackId in source.trackIds -> UiMessage(R.string.notice_already_added)
                        else -> UiMessage(R.string.notice_added)
                    },
                )
            }
        }
    }

    private fun loadComments(trackId: String?) {
        val state = _uiState.value
        if (!state.playerSettings.showTimedComments && state.activeSheet != ActiveModalSheet.COMMENTS) return
        if (trackId == null || (trackId in state.commentsByTrack && trackId !in state.failedCommentLoads)) return
        val epoch = accountEpoch
        val key = epoch to trackId
        if (!commentsLoading.add(key)) return
        _uiState.update { it.copy(failedCommentLoads = it.failedCommentLoads - trackId) }
        viewModelScope.launch {
            try {
                val comments = withContext(ioDispatcher) { repository.getCommentsForTrack(trackId) }
                if (epoch != accountEpoch) return@launch
                _uiState.update { state ->
                    // Keep comments posted while the first page was in flight.
                    val merged = (state.commentsByTrack[trackId].orEmpty() + comments).distinctBy { it.id }
                    state.withComments(trackId, merged)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (epoch == accountEpoch) {
                    _uiState.update { it.copy(failedCommentLoads = it.failedCommentLoads + trackId) }
                }
            } finally {
                commentsLoading.remove(key)
            }
        }
    }

    private fun SoundWaveUiState.withComments(
        trackId: String,
        rows: List<TimedComment>,
        delta: Int = 0,
    ): SoundWaveUiState {
        val track = tracksById[trackId] ?: return this
        // The API returns a page of comments, while commentsCount covers the entire track.
        val total = maxOf(rows.size, track.commentsCount + delta)
        return copy(
            commentsByTrack = commentsByTrack + (trackId to rows),
            tracksById = tracksById + (trackId to track.copy(commentsCount = total)),
        )
    }

    @OptIn(UnstableApi::class)
    private fun applyDspEqualizer(enabled: Boolean, bandsDb: List<Float>) {
        AudioDspController.setEqualizer(enabled, bandsDb)
    }

    @OptIn(UnstableApi::class)
    private fun applyDspReplayGain(enabled: Boolean) {
        AudioDspController.setReplayGainEnabled(enabled)
    }

    private fun cancelPendingPlayback() {
        playbackJob?.cancel()
        playlistPlaybackJob?.cancel()
        radioJob?.cancel()
        waitingForRadio = false
        prefetchJob?.cancel()
    }

    private fun stopFeedPreview() {
        val job = feedPreviewJob ?: return
        feedPreviewJob = null
        job.cancel()
        _uiState.update { it.copy(feedPreviewId = null) }
    }

    /** Null silences an excerpt on scroll, tab change or backgrounding. No previews autoplay. */
    fun toggleFeedPreview(trackId: String?) {
        val state = _uiState.value
        stopFeedPreview()
        if (trackId == null || trackId == state.feedPreviewId || state.activeTab != AppTab.FEED) return
        val track = state.tracksById[trackId] ?: return
        if (unavailable(trackId)) return
        if (state.isPlaying) {
            togglePlayPause()
            if (state.currentTrackId == trackId) return
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                // Reuse the account's normal availability, offline and preview-only policy.
                val url = playbackUrl(track)
                currentCoroutineContext().ensureActive()
                playExcerpt(checkNotNull(url?.takeIf { it.isNotBlank() }))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_preview_failed)) }
            } finally {
                if (feedPreviewJob === coroutineContext[Job]) {
                    feedPreviewJob = null
                    _uiState.update { it.copy(feedPreviewId = null) }
                }
            }
        }
        feedPreviewJob = job
        _uiState.update { it.copy(feedPreviewId = trackId) }
        job.start()
    }

    private fun resetPlayback(replacing: Boolean) {
        stopFeedPreview()
        cancelPendingPlayback()
        val wasPrepared = hasPreparedMedia
        hasPreparedMedia = false
        playingSource = null
        if (!replacing) player.stop() else if (wasPrepared) player.beginTrackChange()
        _playbackPositionMs.value = 0L
    }

    private suspend fun playbackUrl(track: Track): String? = withContext(ioDispatcher) {
        val file = track.localPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        when {
            file != null -> runCatching { android.net.Uri.fromFile(file).toString() }.getOrElse { file.toURI().toString() }
            track.restriction != null -> throw StreamUnavailableException(track.restriction)
            track.isPreview -> repository.getPreviewUrl(track.id)
            else -> repository.getStreamUrl(track.id)
        }
    }

    private fun startPlayback(
        trackId: String,
        positionMs: Long = 0L,
        historyBeforeNext: List<String>? = null,
        failedSource: PlayingSource? = null,
    ) {
        resetPlayback(replacing = true)
        queueEdited = true
        _playbackPositionMs.value = positionMs
        _uiState.update { it.copy(isPlaying = true, positionMs = positionMs) }
        // A controller callback can synchronously replace this job during player.play().
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var id = trackId
            while (true) {
                val requested = _uiState.value.tracksById[id] ?: return@launch
                PlaybackCommandBridge.notifyLikedState(requested.isLiked)
                val retry = failedSource?.takeIf { it.trackId == id }
                var failure: Exception? = null
                val url = try {
                    when {
                        retry == null -> playbackUrl(requested)
                        requested.restriction != null -> throw StreamUnavailableException(requested.restriction)
                        retry.alternate || !retry.url.startsWith("https://", ignoreCase = true) -> null
                        else -> withContext(ioDispatcher) {
                            repository.getAlternateStreamUrl(requested.id, retry.url, requested.isPreview)
                        }?.takeUnless { it == retry.url }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    null
                }
                currentCoroutineContext().ensureActive()
                if (!url.isNullOrBlank()) {
                    playResolved(requested, PlayingSource(id, url, historyBeforeNext, alternate = retry != null))
                    return@launch
                }
                // Only advance an existing queue when this track has no usable source.
                // A manual selection, network loss or expired login must never scan the queue.
                // A null initial lookup alone does not establish that the track is missing.
                val unavailable = (retry != null && failure == null) || failure is StreamUnavailableException ||
                    (failure is SoundCloudStatusException && failure.status in listOf(404, 410))
                if (historyBeforeNext != null && unavailable) {
                    val state = _uiState.value
                    // A late stream failure must not restore history cleared while resolving this track.
                    val previous = historyBeforeNext.takeIf { state.historyTrackIds.isNotEmpty() }.orEmpty()
                    val next = advanceToNextTrack(state.copy(historyTrackIds = previous), requeueCurrent = false)
                    _uiState.value = next
                    persistHistory(next.historyTrackIds)
                    _playbackPositionMs.value = 0L
                    if (next.isPlaying && next.currentTrackId != null) {
                        id = next.currentTrackId
                        continue
                    }
                }
                val reason = when (failure) {
                    is StreamUnavailableException -> UiMessage(failure.reason.playbackMessageRes)
                    is SoundCloudStatusException -> when (failure.status) {
                        401 -> UiMessage(R.string.notice_login)
                        403 -> UiMessage(R.string.notice_play_denied)
                        429 -> UiMessage(R.string.notice_rate_limit)
                        else -> null
                    }
                    is IOException -> UiMessage(R.string.notice_retry_connection)
                    else -> null
                }
                val fallback = if (requested.isPreview) UiMessage(R.string.notice_preview_failed) else UiMessage(R.string.notice_stream_failed)
                player.stop()
                _uiState.update { it.copy(isPlaying = false, snackbarMessage = reason ?: fallback, trackNotice = null) }
                return@launch
            }
        }
        playbackJob = job
        job.start()
    }

    private fun playResolved(track: Track, source: PlayingSource) {
        val lab = _uiState.value.audioLab
        player.setSpeed(lab.playbackSpeed, if (lab.pitchLock) 1f else lab.playbackSpeed)
        // The user can scrub while the stream URL is still being resolved.
        val startPosition = _playbackPositionMs.value
        crossfadeStartFromZero = startPosition == 0L
        val startVolume = if (lab.crossfadeSeconds > 0 && crossfadeStartFromZero) 0f else 1f
        setPlayerVolume(startVolume)
        applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
        applyDspReplayGain(lab.replayGainEnabled)
        playingSource = source
        hasPreparedMedia = true
        val resources = localizedResources
        val title = track.title.ifBlank { resources?.getString(track.placeholderTitle).orEmpty() }
        player.play(
            url = source.url,
            positionMs = startPosition,
            playWhenReady = true,
            title = if (track.isPreview) resources?.getString(R.string.preview_artist, title) ?: title else title,
            artist = track.artist.ifBlank { resources?.getString(R.string.unknown_artist).orEmpty() },
            artworkUrl = track.artworkUrl,
        )
        if (!hasPreparedMedia || playingSource !== source) return
        onTrackStarted(track)
    }

    private fun onTrackStarted(track: Track) {
        prefetchNextTrack()
        if (!track.isPreview) replenishAutoplayRadioIfLow(track.id)
        loadComments(track.id)
    }

    /** Give the current stream a head start, then warm the next track. */
    private fun prefetchNextTrack() {
        prefetchJob?.cancel()
        val state = _uiState.value
        val nextId = state.queueTrackIds.firstOrNull() ?: return
        if (state.tracksById[nextId]?.let { it.isAvailable && !it.isPreview } != true) return
        prefetchJob = viewModelScope.launch(ioDispatcher) {
            delay(400L)
            repository.prefetchStreamUrl(nextId)
        }
    }

    /** A manual station replaces the queue only after SoundCloud returns playable suggestions. */
    fun startStation(seed: String) {
        val before = _uiState.value
        if (unavailable(seed) || before.tracksById[seed]?.isPreview != false) return
        val epoch = accountEpoch
        playlistPlaybackJob?.cancel()
        playlistPlaybackJob = viewModelScope.launch {
            val related = try {
                withContext(ioDispatcher) { repository.getRelatedTracks(seed) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            val state = _uiState.value
            if (epoch != accountEpoch || state.currentTrackId != before.currentTrackId || unavailable(seed)) return@launch
            val candidates = related.filter { it.id != seed && it.isAvailable && !it.isPreview }.distinctBy { it.id }
            val tracks = state.mergeTracks(candidates)
            val queue = tracks.playableQueue(candidates.map { it.id }, seed)
            if (queue.isEmpty()) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.station_unavailable)) }
                return@launch
            }
            if (state.currentTrackId == seed && state.isPlaying && !waitingForRadio) {
                // Keep the position of a seed that is already playing.
                radioJob?.cancel()
                queueEdited = true
                _uiState.update {
                    it.copy(tracksById = tracks, queueTrackIds = queue, snackbarMessage = UiMessage(R.string.station_started))
                }
                prefetchNextTrack()
            } else {
                _uiState.update { it.copy(tracksById = tracks) }
                playTrack(seed, queue)
            }
        }
    }

    /** When Autoplay Radio is enabled and the queue is nearly empty, fetch SoundCloud related tracks. */
    private fun replenishAutoplayRadioIfLow(seedTrackId: String) {
        val state = _uiState.value
        if (!state.autoplayRadio || state.repeatMode != RepeatMode.OFF || state.queueTrackIds.size >= 2) return
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            val related = withContext(ioDispatcher) {
                runCatching { repository.getRelatedTracks(seedTrackId) }.getOrDefault(emptyList())
            }
            currentCoroutineContext().ensureActive()
            if (related.isEmpty()) return@launch
            _uiState.update { s ->
                if (!s.autoplayRadio || s.repeatMode != RepeatMode.OFF || s.currentTrackId != seedTrackId) return@update s
                val seen = (s.historyTrackIds + s.queueTrackIds + listOfNotNull(s.currentTrackId)).toHashSet()
                val fresh = related.filter { candidate ->
                    val known = s.tracksById[candidate.id] ?: candidate
                    candidate.id !in seen && known.isAvailable && !known.isPreview
                }
                if (fresh.isEmpty()) return@update s
                s.copy(
                    tracksById = s.mergeTracks(fresh),
                    queueTrackIds = (s.queueTrackIds + fresh.map { it.id }).distinct(),
                )
            }
            prefetchNextTrack()
        }
    }

    private fun setPlayerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        if (abs(clamped - lastAppliedVolume) < 0.01f) return
        lastAppliedVolume = clamped
        player.setVolume(clamped)
    }

    private fun applyCrossfadeVolume(positionMs: Long, durationMs: Long, crossfadeSeconds: Int) {
        val windowMs = crossfadeSeconds * 1000L
        if (windowMs <= 0L || durationMs <= 0L) {
            setPlayerVolume(1f)
            return
        }
        val fadeIn = if (crossfadeStartFromZero) {
            (positionMs.toFloat() / windowMs).coerceIn(0f, 1f)
        } else {
            1f
        }
        val remaining = (durationMs - positionMs).coerceAtLeast(0L)
        val fadeOut = (remaining.toFloat() / windowMs).coerceIn(0f, 1f)
        setPlayerVolume(minOf(fadeIn, fadeOut))
    }

    fun selectTab(tab: AppTab) {
        if (tab != AppTab.FEED) stopFeedPreview()
        _uiState.update {
            it.copy(activeTab = tab, selectedPlaylistId = null, isLibrarySectionOpen = false)
        }
    }

    /** Opens a full-screen artist profile and loads their public catalog. */
    fun openArtist(
        artistId: String,
        fallbackName: String? = null,
        fallbackHandle: String? = null,
    ) {
        val state = _uiState.value
        val remote = state.remoteSearchArtists.firstOrNull { it.id == artistId }
        val existing = state.artists.firstOrNull { it.id == artistId } ?: remote
        val artist = existing ?: ArtistSummary(
            id = artistId,
            name = fallbackName ?: localizedResources?.getString(R.string.artist) ?: "Artist",
            handle = fallbackHandle ?: "@${(fallbackName ?: artistId).lowercase().replace(" ", "")}",
            followersLabel = "",
            isVerified = false,
            accent = Color.hsv((((artistId.hashCode().toLong() * 53L) % 360L + 360L) % 360L).toFloat(), 0.62f, 0.90f),
        )
        val avatar = artist.avatarUrl ?: remote?.avatarUrl
            ?: state.tracksById.values.firstOrNull { it.artistId == artistId && it.artistAvatarUrl != null }?.artistAvatarUrl
        openArtistProfile(artist.withFollowState().copy(avatarUrl = avatar), own = artistId == state.accountId)
    }

    private fun loadAccountPhoto(epoch: Long) {
        val owner = _uiState.value.accountId ?: return
        val revision = profileRevision
        viewModelScope.launch {
            val profile = runCatching { withContext(ioDispatcher) { repository.getCurrentArtist() } }.getOrNull()
            if (profile?.id != owner || epoch != accountEpoch || revision != profileRevision) return@launch
            _uiState.update { state ->
                if (state.accountId == owner && state.accountProfile == null) state.copy(accountProfile = profile) else state
            }
        }
    }

    fun openProfileEditor() {
        val state = _uiState.value
        if (state.accountName == null || state.profileEditor?.saving == true) return
        val owner = state.accountId
        if (owner == null) {
            _uiState.update { it.copy(profileEditor = ProfileEditorState(error = R.string.profile_auth_error)) }
            return
        }
        val epoch = accountEpoch
        profileEditorJob?.cancel()
        _uiState.update { it.copy(profileEditor = ProfileEditorState()) }
        profileEditorJob = viewModelScope.launch {
            try {
                val profile = withContext(ioDispatcher) { repository.loadEditableProfile(owner) }
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch) return@launch
                if (profile.artist.id != owner) throw UnconfirmedProfile()
                publishProfile(profile.artist, ProfileEditorState(profile))
                // The compact mobile /me can omit visuals, especially when entering via Settings.
                // Enrich only the banner; a late public read must not replace any editable fields.
                if (_uiState.value.accountProfile?.bannerUrl == null) {
                    val banner = runCatching { withContext(ioDispatcher) { repository.getArtistProfile(owner) } }
                        .getOrNull()?.takeIf { it.id == owner }?.bannerUrl ?: return@launch
                    currentCoroutineContext().ensureActive()
                    if (epoch == accountEpoch) _uiState.update { current ->
                        val artist = current.accountProfile ?: return@update current
                        if (artist.id != owner || artist.bannerUrl != null) current
                        else current.copy(accountProfile = artist.copy(bannerUrl = banner))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (epoch == accountEpoch) _uiState.update {
                    it.copy(profileEditor = ProfileEditorState(error = e.profileError(saving = false)))
                }
            }
        }
    }

    fun dismissProfileEditor() {
        if (_uiState.value.profileEditor?.saving == true) return
        profileEditorJob?.cancel()
        _uiState.update { it.copy(profileEditor = null) }
    }

    fun saveProfile(change: ProfileChange) {
        val state = _uiState.value
        val editor = state.profileEditor ?: return
        val original = editor.profile ?: return
        if (editor.saving || state.accountId != original.artist.id || state.accountName == null) return
        val epoch = accountEpoch
        _uiState.update { it.copy(profileEditor = editor.copy(saving = true, error = null)) }
        profileEditorJob = viewModelScope.launch {
            try {
                val result = withContext(ioDispatcher) { repository.saveProfile(original, change) }
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch) return@launch
                if (result.artist.id != original.artist.id) throw UnconfirmedProfile()
                // Keep the draft and its original baseline. Replacing it with newer server fields
                // would make an unrelated remote edit look like a local change on the next save.
                val keepEditing = if (change is ProfileChange.Avatar) {
                    ProfileEditorState(original.copy(artist = result.artist))
                } else null
                publishProfile(result.artist, keepEditing)
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.profile_saved)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch) return@launch
                val actual = (e as? UnconfirmedProfile)?.actual?.takeIf { it.artist.id == original.artist.id }
                val failed = editor.copy(error = e.profileError(saving = true))
                if (actual != null) publishProfile(actual.artist, failed)
                else _uiState.update { it.copy(profileEditor = failed) }
            }
        }
    }

    private fun publishProfile(profile: ArtistSummary, editor: ProfileEditorState?) {
        profileRevision++
        _uiState.update { state ->
            if (profile.id != state.accountId) return@update state
            val previous = state.selectedArtist?.takeIf { state.isOwnProfile } ?: state.accountProfile
            val owner = profile.copy(
                bannerUrl = profile.bannerUrl ?: previous?.bannerUrl,
                profileUrl = profile.profileUrl ?: previous?.profileUrl,
                followersLabel = profile.followersLabel.ifBlank { previous?.followersLabel.orEmpty() },
                followingsLabel = profile.followingsLabel ?: previous?.followingsLabel,
            )
            state.copy(
                accountName = owner.name,
                accountProfile = owner,
                selectedArtist = if (state.isOwnProfile && state.selectedArtist?.id == owner.id) owner else state.selectedArtist,
                profileEditor = editor,
            )
        }
    }

    fun openMyProfile() {
        val epoch = accountEpoch
        artistLoadJob?.cancel()
        artistLoadJob = viewModelScope.launch {
            val artist = _uiState.value.accountProfile ?: runCatching { repository.getCurrentArtist() }.getOrNull()
            currentCoroutineContext().ensureActive()
            if (epoch != accountEpoch) return@launch
            if (artist == null) {
                _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_profile_failed)) }
                return@launch
            }
            if (_uiState.value.accountId?.let { it != artist.id } == true) return@launch
            _uiState.update { it.copy(accountId = artist.id, accountProfile = artist) }
            refreshSocialLikes()
            openArtistProfile(artist, own = true)
        }
    }

    fun refreshProfile() {
        val state = _uiState.value
        if (!state.isOwnProfile || state.accountId == null) return
        val artist = state.selectedArtist?.takeIf { it.id == state.accountId } ?: return
        openArtistProfile(artist, own = true)
        // Do not reload Home or replace its chart filter and playback queue on return from editing.
        if (!state.isLoadingLikes) refreshLikes()
        if (state.playlistLibraryState != PlaylistLibraryState.LOADING) {
            val epoch = accountEpoch
            viewModelScope.launch { loadPlaylistLibrary(epoch) }
        }
    }

    suspend fun profileConnections(kind: ProfileConnections): List<ArtistSummary> {
        check(_uiState.value.isOwnProfile)
        val epoch = accountEpoch
        val rows = try {
            withContext(ioDispatcher) { repository.getProfileConnections(kind) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (kind != ProfileConnections.FOLLOWING) throw e
            _uiState.value.artists.filter { it.isFollowing }.ifEmpty { throw e }
        }
        val state = _uiState.value
        if (epoch != accountEpoch || !state.isOwnProfile) throw CancellationException("Profile closed")
        val followed = state.artists.filter { it.isFollowing }.mapTo(hashSetOf()) { it.id }
        return rows.map { it.withFollowState(it.isFollowing || it.id in followed) }
    }

    fun openProfileConnection(artist: ArtistSummary) {
        val state = _uiState.value
        if (!state.isOwnProfile || artist.id == state.accountId) return
        parentProfile = state.selectedArtist
        openArtistProfile(artist.withFollowState())
    }

    private fun openArtistProfile(artist: ArtistSummary, own: Boolean = false) {
        if (own) parentProfile = null
        val artistId = artist.id
        val revision = profileRevision
        artistLoadJob?.cancel()
        _uiState.update {
            it.copy(
                selectedArtist = artist,
                isOwnProfile = own,
                isNowPlayingOpen = false,
                artistTracks = emptyList(),
                profileRepostIds = emptyList(),
                profilePostsFailed = false,
                publicArtistPlaylists = emptyList(),
                isArtistLoading = true,
            )
        }
        artistLoadJob = viewModelScope.launch {
            val profile = async(ioDispatcher) {
                runCatching { repository.getArtistProfile(artistId) }.getOrNull()?.takeIf { it.id == artistId }
            }
            val posts = async(ioDispatcher) {
                runCatching { if (own) repository.getProfilePosts() else null }
            }
            val tracks = async(ioDispatcher) {
                posts.await().getOrNull()?.uploads ?: runCatching { repository.getArtistTracks(artistId) }.getOrDefault(emptyList())
            }
            val playlists = async(ioDispatcher) {
                if (own) emptyList() else runCatching { repository.getArtistPlaylists(artistId) }.getOrDefault(emptyList())
            }
            // Do not make the header wait for the track list or the playlist endpoint.
            profile.await()?.let { details ->
                _uiState.update { state ->
                    val current = state.selectedArtist?.takeIf { it.id == artistId } ?: return@update state
                    if (own && revision != profileRevision) {
                        // A newer /me read won the race. Only import the public banner.
                        val updated = current.copy(bannerUrl = details.bannerUrl ?: current.bannerUrl)
                        return@update state.copy(selectedArtist = updated, accountProfile = updated)
                    }
                    val hydrated = details.copy(
                        isFollowing = current.isFollowing,
                        avatarUrl = details.avatarUrl ?: current.avatarUrl,
                        bannerUrl = details.bannerUrl ?: current.bannerUrl,
                        city = details.city ?: current.city,
                        country = details.country ?: current.country,
                        description = details.description,
                        profileUrl = details.profileUrl ?: current.profileUrl,
                        followersLabel = details.followersLabel.ifBlank { current.followersLabel },
                        followingsLabel = details.followingsLabel ?: current.followingsLabel,
                    )
                    state.copy(
                        selectedArtist = hydrated,
                        accountProfile = if (own) hydrated else state.accountProfile,
                        accountName = if (own && state.accountName != null) hydrated.name else state.accountName,
                        artists = if (own) state.artists else state.artists.map { if (it.id == artistId) hydrated else it },
                    )
                }
            }
            val rows = tracks.await().distinctBy { it.id }
            val sets = playlists.await()
            val result = posts.await()
            currentCoroutineContext().ensureActive()
            val reposts = result.getOrNull()?.reposts
            val repostIds = reposts?.mapTo(linkedSetOf()) { it.id }
            if (own && repostIds != null) cloudReposts = repostIds
            _uiState.update { state ->
                val current = state.selectedArtist?.takeIf { it.id == artistId } ?: return@update state
                val avatar = current.avatarUrl ?: rows.firstNotNullOfOrNull { if (it.artistId == artistId) it.artistAvatarUrl else null }
                state.copy(
                    selectedArtist = current.copy(avatarUrl = avatar),
                    accountProfile = if (own) current.copy(avatarUrl = avatar) else state.accountProfile,
                    artistTracks = rows,
                    profileRepostIds = if (own) orderedReposts(cloudReposts.orEmpty()) else emptyList(),
                    profilePostsFailed = result.isFailure,
                    publicArtistPlaylists = sets,
                    isArtistLoading = false,
                    tracksById = state.mergeTracks(rows + reposts.orEmpty()),
                )
            }
        }
    }

    private fun orderedReposts(ids: Set<String>): List<String> =
        (repostEdits.filterValues { it }.keys.reversed() + ids).distinct().filter { repostEdits[it] != false }

    fun closeArtist() {
        parentProfile?.takeIf { it.id == _uiState.value.accountId }?.let {
            openArtistProfile(it, own = true)
            return
        }
        artistLoadJob?.cancel()
        _uiState.update {
            it.copy(
                selectedArtist = null,
                isOwnProfile = false,
                artistTracks = emptyList(),
                profileRepostIds = emptyList(),
                profilePostsFailed = false,
                publicArtistPlaylists = emptyList(),
                isArtistLoading = false,
            )
        }
    }

    private fun ArtistSummary.withFollowState(known: Boolean? = null): ArtistSummary {
        val following = followEdits[id] ?: known ?: isFollowing
        return if (following == isFollowing) this else copy(isFollowing = following)
    }

    fun toggleFollowArtist() {
        val state = _uiState.value
        if (state.isOwnProfile) return
        toggleFollow(state.selectedArtist ?: return)
    }

    fun toggleTrackArtistFollow(trackId: String) {
        val state = _uiState.value
        if (state.currentTrackId != trackId) return
        toggleFollow(state.currentTrackFollowTarget ?: return)
    }

    fun toggleDiscoverFollow(trackId: String) {
        val state = _uiState.value
        if (state.accountName == null || trackId !in state.discoverTrackIds) return
        val track = state.tracksById[trackId] ?: return
        toggleFollow(state.followTarget(track) ?: return)
    }

    private fun toggleFollow(artist: ArtistSummary) {
        if (artist.id == _uiState.value.accountId) return
        val epoch = accountEpoch
        val key = epoch to artist.id
        if (!pendingFollows.add(key)) return
        val target = !artist.isFollowing
        viewModelScope.launch {
            try {
                val failure = try {
                    if (repository.setFollowing(artist.id, target) == target) null
                    else UiMessage(R.string.notice_follow_denied)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SoundCloudStatusException) {
                    when (e.status) {
                        401 -> UiMessage(R.string.notice_login_401)
                        403 -> if (e.captcha) UiMessage(R.string.notice_captcha)
                            else UiMessage(R.string.notice_follow_forbidden)
                        429 -> UiMessage(R.string.notice_too_many)
                        else -> UiMessage(R.string.notice_follow_failed, e.status)
                    }
                } catch (_: IOException) {
                    UiMessage(R.string.notice_retry_connection)
                } catch (_: Exception) {
                    UiMessage(R.string.notice_follow_retry)
                }
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch) return@launch
                if (failure != null) {
                    _uiState.update { it.copy(snackbarMessage = failure) }
                    return@launch
                }
                followEdits[artist.id] = target
                _uiState.update { state ->
                    fun update(item: ArtistSummary) =
                        if (item.id == artist.id) item.copy(isFollowing = target) else item
                    val artists = if (target && state.artists.none { it.id == artist.id }) {
                        state.artists + artist.copy(isFollowing = true)
                    } else state.artists.map(::update)
                    state.copy(
                        selectedArtist = state.selectedArtist?.let(::update),
                        artists = artists,
                        likedByTrack = if (target) state.likedByTrack else emptyMap(),
                        remoteSearchArtists = state.remoteSearchArtists.map(::update),
                        snackbarMessage = if (target) UiMessage(R.string.notice_followed, artist.name)
                            else UiMessage(R.string.notice_unfollowed, artist.name),
                    )
                }
                refreshSocialLikes()
            } finally {
                pendingFollows.remove(key)
            }
        }
    }

    fun playTrack(trackId: String, queue: List<String>? = null) = selectTrack(trackId, queue, null)

    private fun selectTrack(trackId: String, queue: List<String>?, historyBeforeNext: List<String>?) {
        if (unavailable(trackId)) return
        var updatedHistory: List<String> = emptyList()
        _uiState.update { state ->
            val track = state.tracksById[trackId] ?: return@update state
            val newHistory = (listOf(trackId) + state.historyTrackIds.filterNot { it == trackId }).take(30)
            updatedHistory = newHistory
            val newQueue = if (queue != null) {
                val idx = queue.indexOf(trackId)
                val sliced = if (idx >= 0) queue.drop(idx + 1) else queue
                state.tracksById.playableQueue(sliced, trackId).distinct()
            } else {
                state.tracksById.playableQueue(state.queueTrackIds, trackId)
            }
            state.copy(
                currentTrackId = track.id,
                queueTrackIds = newQueue,
                historyTrackIds = newHistory,
                isPlaying = true,
                positionMs = 0L,
            )
        }
        if (updatedHistory.isNotEmpty()) persistHistory(updatedHistory)
        startPlayback(trackId, historyBeforeNext = historyBeforeNext)
    }

    /** Use posts in profile order. Never substitute Home recommendations or liked tracks. */
    fun playProfile(shuffle: Boolean) {
        val state = _uiState.value
        if (!state.isOwnProfile || state.accountId != state.selectedArtist?.id) return
        val ids = state.artistTracks.map { it.id } + state.profileRepostIds
        val available = ids.distinct().mapNotNull(state.tracksById::get).filter { it.isAvailable }
        if (available.isEmpty()) {
            val sets = state.artistPlaylists.filter { it.isPartial || it.trackIds.isNotEmpty() || it.tracks.isNotEmpty() }
            val playlist = if (shuffle) sets.randomOrNull() else sets.firstOrNull()
            if (playlist != null) playPlaylist(playlist.id, shuffle)
            else _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_profile_empty)) }
            return
        }
        startCollection(available, shuffle)
    }

    private fun startCollection(available: List<Track>, shuffle: Boolean?) {
        val full = available.filterNot { it.isPreview }
        val ids = full.ifEmpty { available }.map { it.id }.distinct()
        if (shuffle != null && shuffle != _uiState.value.shuffleEnabled) toggleShuffle()
        val queue = if (shuffle == true) ids.shuffled() else ids
        playTrack(queue.first(), queue.drop(1))
    }

    private fun playLoadedPlaylist(playlist: Playlist, shuffle: Boolean?) {
        val available = playlist.tracks.mapNotNull { _uiState.value.tracksById[it.id] }.filter { it.isAvailable }
        if (available.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_playlist_empty)) }
            return
        }
        startCollection(available, shuffle)
        val label = if (available.all { it.isPreview }) R.string.notice_previews else R.string.notice_playing
        _uiState.update { it.copy(snackbarMessage = UiMessage(label, playlist.title.ifBlank { UiMessage(R.string.untitled_playlist) })) }
    }

    fun playPlaylist(playlistId: String) = playPlaylist(playlistId, shuffle = null)

    private fun playPlaylist(playlistId: String, shuffle: Boolean?) {
        val state = _uiState.value
        val playlist = state.findPlaylist(playlistId) ?: return
        if (!playlist.isPartial && playlist.tracks.isNotEmpty()) {
            _uiState.update { s ->
                s.copy(tracksById = s.mergeTracks(playlist.tracks))
            }
            playLoadedPlaylist(playlist, shuffle)
            return
        }
        val knownIds = playlist.trackIds.filter { state.tracksById.containsKey(it) }
        if (!playlist.isPartial && knownIds.isNotEmpty() && knownIds.size == playlist.trackIds.size) {
            playLoadedPlaylist(playlist.copy(tracks = knownIds.mapNotNull(state.tracksById::get)), shuffle)
            return
        }
        // Only the most recent playback request may take over the player.
        playlistPlaybackJob?.cancel()
        playlistPlaybackJob = viewModelScope.launch {
            val full = runCatching { repository.getPlaylist(playlistId) }.getOrNull()
            currentCoroutineContext().ensureActive()
            if (full == null || full.tracks.isEmpty()) {
                val message = if (full == null) UiMessage(R.string.notice_playlist_failed) else UiMessage(R.string.notice_playlist_empty)
                _uiState.update { it.copy(snackbarMessage = message) }
                return@launch
            }
            _uiState.update { s -> s.replacePlaylistInPlace(playlistId, full) }
            playLoadedPlaylist(full, shuffle)
        }
    }

    fun openPlaylist(playlistId: String) {
        val state = _uiState.value
        val playlist = state.findPlaylist(playlistId) ?: return
        playlistLoadJob?.cancel()
        val needsHydration = playlist.isPartial || playlist.tracks.isEmpty()
        _uiState.update { s ->
            s.copy(
                tracksById = if (playlist.tracks.isNotEmpty()) {
                    s.mergeTracks(playlist.tracks)
                } else {
                    s.tracksById
                },
                selectedPlaylistId = playlistId,
                isPlaylistLoading = needsHydration,
            )
        }
        if (needsHydration) {
            playlistLoadJob = viewModelScope.launch {
                val full = runCatching { repository.getPlaylist(playlistId) }.getOrNull()
                currentCoroutineContext().ensureActive()
                _uiState.update { s ->
                    if (s.selectedPlaylistId != playlistId) return@update s
                    if (full == null) {
                        s.copy(isPlaylistLoading = false, snackbarMessage = UiMessage(R.string.notice_playlist_failed))
                    } else {
                        s.replacePlaylistInPlace(playlistId, full).copy(isPlaylistLoading = false)
                    }
                }
            }
        }
    }

    private fun SoundWaveUiState.replacePlaylistInPlace(playlistId: String, full: Playlist): SoundWaveUiState {
        fun update(old: Playlist) = if (old.id != playlistId) old else full.copy(
            canEdit = old.canEdit,
            isPersonalized = old.isPersonalized || full.isPersonalized,
            isStation = old.isStation || full.isStation,
            artworkUrl = full.artworkUrl ?: old.artworkUrl,
        )
        return copy(
            tracksById = mergeTracks(full.tracks),
            playlists = playlists.map(::update),
            publicArtistPlaylists = publicArtistPlaylists.map(::update),
            remoteSearchPlaylists = remoteSearchPlaylists.map(::update),
            homeFeed = homeFeed.copy(
                stations = homeFeed.stations.map(::update),
                recommendedPlaylists = homeFeed.recommendedPlaylists.mapValues { update(it.value) },
            ),
        )
    }

    fun closePlaylist() {
        playlistLoadJob?.cancel()
        _uiState.update { it.copy(selectedPlaylistId = null, isPlaylistLoading = false) }
    }

    private fun pausePlayback() {
        cancelPendingPlayback()
        // During resolution the session still holds the previous item, not the selection.
        if (hasPreparedMedia) player.pause() else player.stop()
    }

    fun togglePlayPause() {
        stopFeedPreview()
        val state = _uiState.value
        if (state.isPlaying) {
            pausePlayback()
            _uiState.update { it.copy(isPlaying = false, positionMs = _playbackPositionMs.value) }
        } else {
            val currentId = state.currentTrackId ?: return
            if (unavailable(currentId)) return
            if (!hasPreparedMedia) {
                startPlayback(currentId, _playbackPositionMs.value)
            } else {
                _uiState.update { it.copy(isPlaying = true) }
                player.resume()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val max = _uiState.value.currentTrack?.durationMs ?: return
        val clamped = positionMs.coerceIn(0L, max.coerceAtLeast(0L))
        crossfadeStartFromZero = false
        _playbackPositionMs.value = clamped
        if (hasPreparedMedia) {
            player.seekTo(clamped)
        }
        _uiState.update { it.copy(positionMs = clamped) }
    }

    fun seekToFraction(fraction: Float) {
        if (!fraction.isFinite()) return
        val duration = _uiState.value.currentTrack?.durationMs ?: return
        seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun skipNext() {
        queueEdited = true
        var nextId: String? = null
        var needRelatedRadioSeed: String? = null
        var updatedHistory: List<String>? = null
        val historyBeforeNext = _uiState.value.historyTrackIds
        _uiState.update { state ->
            if (state.currentTrackId != null && state.tracksById.playableQueue(state.queueTrackIds, state.currentTrackId, allowReplay = true).isEmpty()) {
                if (state.repeatMode == RepeatMode.ALL) {
                    nextId = state.currentTrackId
                    return@update state.copy(queueTrackIds = emptyList(), isPlaying = true, positionMs = 0L)
                }
                if (state.autoplayRadio && state.currentTrack?.isPreview != true) {
                    needRelatedRadioSeed = state.currentTrackId
                    return@update state.copy(queueTrackIds = emptyList(), isPlaying = true, positionMs = 0L)
                }
            }
            val next = advanceToNextTrack(state)
            nextId = next.currentTrackId.takeIf { next.isPlaying }
            if (next.historyTrackIds != state.historyTrackIds) {
                updatedHistory = next.historyTrackIds
            }
            next
        }
        updatedHistory?.let(::persistHistory)
        val seed = needRelatedRadioSeed
        if (seed != null) {
            resetPlayback(replacing = true)
            // Queue is empty with Autoplay Radio enabled: fetch real related tracks first,
            // falling back to local catalog tracks if offline or empty.
            waitingForRadio = true
            radioJob = viewModelScope.launch {
                val related = withContext(ioDispatcher) {
                    runCatching { repository.getRelatedTracks(seed) }.getOrDefault(emptyList())
                }
                currentCoroutineContext().ensureActive()
                waitingForRadio = false
                val currentState = _uiState.value
                if (currentState.queueTrackIds.isNotEmpty()) {
                    skipNext()
                    return@launch
                }
                val recent = currentState.historyTrackIds.toHashSet()
                val usable = related.filter { candidate ->
                    val known = currentState.tracksById[candidate.id] ?: candidate
                    candidate.id != seed && known.isAvailable && !known.isPreview
                }
                val picked = usable.filterNot { it.id in recent }.ifEmpty { usable }
                val first = picked.firstOrNull()
                if (first != null) {
                    _uiState.update { s ->
                        s.copy(tracksById = s.mergeTracks(picked))
                    }
                    selectTrack(first.id, picked.drop(1).map { it.id }, historyBeforeNext)
                } else {
                    val candidates = currentState.tracksById.values.filter { it.id != seed && it.isAvailable && !it.isPreview }
                    val fallback = (candidates.firstOrNull { it.id !in recent } ?: candidates.firstOrNull())?.id
                    if (fallback != null) {
                        selectTrack(fallback, emptyList(), historyBeforeNext)
                    } else {
                        player.stop()
                        _uiState.update { it.copy(isPlaying = false, positionMs = 0L) }
                    }
                }
            }
        } else if (nextId != null) {
            startPlayback(nextId, historyBeforeNext = historyBeforeNext)
        } else {
            resetPlayback(replacing = false)
        }
    }

    fun skipPrevious() {
        cancelRadio()
        playlistPlaybackJob?.cancel()
        val state = _uiState.value
        if (_playbackPositionMs.value > 4_000L) {
            _playbackPositionMs.value = 0L
            if (hasPreparedMedia) player.seekTo(0L)
            _uiState.update { it.copy(positionMs = 0L) }
            return
        }
        val poppedHistory = state.historyTrackIds.drop(1).dropWhile { state.tracksById[it]?.isAvailable != true }
        val previousId = poppedHistory.firstOrNull()
        if (previousId != null) {
            _uiState.update {
                it.copy(
                    currentTrackId = previousId,
                    historyTrackIds = poppedHistory,
                    queueTrackIds = it.tracksById.playableQueue(
                        (listOfNotNull(it.currentTrackId) + it.queueTrackIds).distinct(), previousId, allowReplay = true,
                    ),
                    positionMs = 0L,
                    isPlaying = true,
                )
            }
            persistHistory(poppedHistory)
            startPlayback(previousId)
        } else {
            _playbackPositionMs.value = 0L
            if (hasPreparedMedia) player.seekTo(0L)
            _uiState.update { it.copy(positionMs = 0L) }
        }
    }

    private fun advanceToNextTrack(state: SoundWaveUiState, requeueCurrent: Boolean = true): SoundWaveUiState {
        val available = state.tracksById.playableQueue(state.queueTrackIds, state.currentTrackId, allowReplay = true)
        val nextId = if (state.shuffleEnabled) available.randomOrNull() else available.firstOrNull()

        if (nextId != null) {
            val remaining = available.filterNot { it == nextId }
            val updatedQueue = if (requeueCurrent && state.repeatMode == RepeatMode.ALL && state.currentTrackId != null) {
                (remaining + state.currentTrackId).distinct()
            } else {
                remaining
            }
            val newHistory = (listOf(nextId) + state.historyTrackIds.filterNot { it == nextId }).take(30)
            return state.copy(
                currentTrackId = nextId,
                queueTrackIds = updatedQueue,
                historyTrackIds = newHistory,
                positionMs = 0L,
                isPlaying = true,
            )
        }

        return state.copy(isPlaying = false, positionMs = 0L, queueTrackIds = emptyList())
    }

    fun toggleShuffle() {
        _uiState.update { state ->
            state.copy(shuffleEnabled = !state.shuffleEnabled).also(::persistPlaybackPrefs)
        }
    }

    fun cycleRepeatMode() {
        _uiState.update { state ->
            val next = when (state.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            state.copy(repeatMode = next).also(::persistPlaybackPrefs)
        }
    }

    fun toggleLike(trackId: String) {
        val state = _uiState.value
        val track = state.tracksById[trackId] ?: return
        val epoch = accountEpoch
        val owner = favoritesOwner
        if (owner == null) {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_favorites_unavailable)) }
            return
        }
        val key = epoch to trackId
        if (!pendingLikes.add(key)) return
        viewModelScope.launch {
            try {
                if (trackId in state.localLikeIds) {
                    saveLocalFavorite(owner, epoch, track, add = false, reason = null)
                    return@launch
                }
                val desired = !track.isLiked
                if (desired && owner != GUEST && cloudCache != null) {
                    favoritesMutex.withLock {
                        if (epoch != accountEpoch) return@launch
                        pendingAdds[trackId] = track
                        persistCloudLikes(owner)
                    }
                    if (epoch != accountEpoch) return@launch
                }
                val failure = if (owner == GUEST) {
                    UiMessage(R.string.notice_guest)
                } else {
                    try {
                        if (repository.setLiked(trackId, desired) == desired) null else UiMessage(R.string.notice_denied)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SoundCloudStatusException) {
                        when {
                            e.captcha -> UiMessage(R.string.notice_captcha)
                            e.status == 401 -> UiMessage(R.string.notice_requires_login)
                            else -> UiMessage(R.string.notice_rejected, e.status)
                        }
                    } catch (_: IOException) {
                        UiMessage(R.string.notice_no_network)
                    } catch (_: Exception) {
                        UiMessage(R.string.notice_unconfirmed)
                    }
                }
                if (epoch != accountEpoch) return@launch
                when {
                    failure == null -> favoritesMutex.withLock {
                        if (epoch != accountEpoch) return@launch
                        pendingAdds.remove(trackId)
                        updateFavorite(trackId, desired, local = false, changeCount = true)
                        persistCloudLikes(owner)
                    }
                    desired -> {
                        saveLocalFavorite(owner, epoch, track, add = true, reason = failure)
                        favoritesMutex.withLock {
                            if (epoch == accountEpoch && pendingAdds.remove(trackId) != null) persistCloudLikes(owner)
                        }
                    }
                    else -> trackNotice(track, UiMessage(R.string.notice_unlike_failed, failure))
                }
            } finally {
                pendingLikes.remove(key)
            }
        }
    }

    private fun trackNotice(track: Track, message: UiMessage) {
        val url = track.permalinkUrl?.takeIf { it.startsWith("https://soundcloud.com/") }
        _uiState.update {
            it.copy(snackbarMessage = message, trackNotice = message to url)
        }
    }

    private suspend fun saveLocalFavorite(
        owner: String,
        epoch: Long,
        track: Track,
        add: Boolean,
        reason: UiMessage?,
    ) = favoritesMutex.withLock {
        if (epoch != accountEpoch) return@withLock
        val state = _uiState.value
        // A concurrent sync may already have confirmed the POST whose response
        // was lost, or promoted this local favorite to the account.
        if (track.id in state.cloudLikeIds.orEmpty()) return@withLock
        val ids = if (add) setOf(track.id) + state.localLikeIds else state.localLikeIds - track.id
        val saved = ids.mapNotNull { state.tracksById[it] }
        try {
            checkNotNull(favorites).write(owner, saved)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (epoch == accountEpoch) {
                val message = if (add) UiMessage(R.string.notice_favorite_failure, checkNotNull(reason)) else UiMessage(R.string.notice_remove_favorite_failure)
                trackNotice(track, message)
            }
            return@withLock
        }
        if (epoch != accountEpoch) return@withLock
        updateFavorite(track.id, liked = add, local = add, changeCount = false)
        if (add) {
            trackNotice(track, UiMessage(R.string.notice_local_only, checkNotNull(reason)))
        } else {
            _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.notice_local_removed), trackNotice = null) }
        }
    }

    private fun updateFavorite(trackId: String, liked: Boolean, local: Boolean, changeCount: Boolean) {
        likeEdits.remove(trackId)
        if (changeCount) likeEdits[trackId] = LikeEdit(liked, nowMs())
        _uiState.update { state ->
            val current = state.tracksById[trackId] ?: return@update state
            val delta = if (!changeCount || current.isLiked == liked) 0L else if (liked) 1L else -1L
            state.copy(
                tracksById = state.tracksById + (trackId to current.copy(
                    isLiked = liked,
                    likesCount = (current.likesCount + delta).coerceAtLeast(0L),
                )),
                localLikeIds = if (local) setOf(trackId) + state.localLikeIds else state.localLikeIds - trackId,
                cloudLikeIds = if (!changeCount) state.cloudLikeIds else {
                    val cloud = state.cloudLikeIds ?: state.tracksById.values
                        .filter { it.isLiked && it.id !in state.localLikeIds }.map { it.id }
                    if (liked) listOf(trackId) + (cloud - trackId) else cloud - trackId
                },
            )
        }
        if (_uiState.value.currentTrackId == trackId) PlaybackCommandBridge.notifyLikedState(liked)
    }

    fun toggleRepost(trackId: String) {
        val original = _uiState.value.tracksById[trackId] ?: return
        val epoch = accountEpoch
        val key = epoch to trackId
        if (!pendingReposts.add(key)) return
        val target = !original.isReposted
        viewModelScope.launch {
            try {
                val reposted = accountWrite(epoch, UiMessage(R.string.notice_repost_failed)) {
                    repository.setReposted(trackId, target).takeIf { it == target }
                } ?: return@launch
                repostEdits[trackId] = reposted
                _uiState.update { state ->
                    val current = state.tracksById[trackId] ?: return@update state
                    state.copy(
                        tracksById = state.tracksById + (trackId to current.copy(isReposted = reposted)),
                        profileRepostIds = when {
                            !state.isOwnProfile -> state.profileRepostIds
                            reposted -> listOf(trackId) + (state.profileRepostIds - trackId)
                            else -> state.profileRepostIds - trackId
                        },
                        snackbarMessage = if (reposted) UiMessage(R.string.notice_reposted) else UiMessage(R.string.notice_repost_removed),
                    )
                }
            } finally {
                pendingReposts.remove(key)
            }
        }
    }

    // Explicit edits supersede pending playback requests. Background radio fills do not.
    private fun beginQueueEdit() {
        playlistPlaybackJob?.cancel()
        queueEdited = true
    }

    fun addToQueueNext(trackId: String) = enqueue(trackId, first = true)

    fun addToQueueLast(trackId: String) = enqueue(trackId, first = false)

    private fun enqueue(trackId: String, first: Boolean) {
        if (unavailable(trackId)) return
        val snapshot = _uiState.value
        if (snapshot.currentTrack?.isPreview == true || snapshot.tracksById[trackId]?.isPreview == true) return
        beginQueueEdit()
        _uiState.update { state ->
            val track = state.tracksById[trackId] ?: return@update state
            val cleaned = state.queueTrackIds.filterNot { it == trackId }
            state.copy(
                queueTrackIds = if (first) listOf(trackId) + cleaned else cleaned + trackId,
                snackbarMessage = UiMessage(
                    if (first) R.string.notice_queue_next else R.string.notice_queue_last,
                    track.title.ifBlank { UiMessage(track.placeholderTitle) },
                ),
            )
        }
        prefetchNextTrack()
    }

    fun moveQueueItem(fromId: String, toId: String) {
        val snapshot = _uiState.value
        if (fromId == toId || fromId !in snapshot.queueTrackIds || toId !in snapshot.queueTrackIds) return
        beginQueueEdit()
        _uiState.update { state ->
            // The player can advance or resolve a missing row during a gesture.
            val ids = state.queueTrackIds
            val from = ids.indexOf(fromId)
            val to = ids.indexOf(toId)
            if (from < 0 || to < 0) state
            else state.copy(queueTrackIds = ids.toMutableList().apply { add(to, removeAt(from)) })
        }
    }

    fun removeFromQueue(id: String) {
        if (id !in _uiState.value.queueTrackIds) return
        beginQueueEdit()
        _uiState.update { it.copy(queueTrackIds = it.queueTrackIds - id) }
    }

    fun clearQueue() {
        beginQueueEdit()
        cancelRadio()
        prefetchJob?.cancel()
        _uiState.update { it.copy(queueTrackIds = emptyList(), snackbarMessage = UiMessage(R.string.notice_queue_cleared)) }
    }

    private fun cancelRadio() {
        radioJob?.cancel()
        if (waitingForRadio) {
            waitingForRadio = false
            player.stop()
            _uiState.update { it.copy(isPlaying = false) }
        }
    }

    fun toggleAutoplayRadio() {
        if (_uiState.value.autoplayRadio) cancelRadio()
        _uiState.update { state ->
            state.copy(autoplayRadio = !state.autoplayRadio).also(::persistPlaybackPrefs)
        }
    }

    // Serialize launcher writes off the UI thread, including rapid theme changes and reset.
    private val iconDispatcher = ioDispatcher.limitedParallelism(1)

    fun updateAppearance(settings: AppearanceSettings) {
        val previous = _uiState.value.appearance
        val context = appContext
        if (context == null) {
            _uiState.update { it.copy(appearance = settings) }
            return
        }
        settings.save(context)
        val systemDark = isSystemDark(context)
        val targetIcon = settings.activeIcon(systemDark)
        val installed = appliedLauncherIcon ?: runCatching { AppIconManager.current(context) }.getOrDefault(AppIcon.DEFAULT).also {
            appliedLauncherIcon = it
        }
        val needsRestart = targetIcon != installed
        val iconChoiceChanged = settings.appIcon != previous.appIcon ||
            settings.matchIconToTheme != previous.matchIconToTheme ||
            settings.activeIcon(systemDark) != previous.activeIcon(systemDark)
        _uiState.update { state ->
            state.copy(
                appearance = settings,
                pendingIconRestart = needsRestart,
                snackbarMessage = if (needsRestart && iconChoiceChanged) UiMessage(R.string.icon_restart_required)
                    else state.snackbarMessage,
            )
        }
    }

    /** Applies any queued launcher icon change without restarting. Safe to call when backgrounded/exiting. */
    suspend fun applyPendingIconIfNeeded(): AppIcon? {
        val context = appContext ?: return null
        val targetIcon = _uiState.value.appearance.activeIcon(isSystemDark(context))
        val installed = appliedLauncherIcon ?: runCatching { AppIconManager.current(context) }.getOrDefault(AppIcon.DEFAULT).also {
            appliedLauncherIcon = it
        }
        if (targetIcon == installed) {
            _uiState.update { it.copy(pendingIconRestart = false) }
            return targetIcon
        }
        return try {
            withContext(iconDispatcher) { AppIconManager.apply(context, targetIcon) }
            appliedLauncherIcon = targetIcon
            _uiState.update { it.copy(pendingIconRestart = false) }
            targetIcon
        } catch (e: CancellationException) {
            throw e
        } catch (failure: RuntimeException) {
            android.util.Log.w("SoundWave", "Launcher icon change failed", failure)
            val current = _uiState.value.appearance
            if (current.activeIcon(isSystemDark(context)) == targetIcon) {
                val restored = current.copy(appIcon = installed, matchIconToTheme = false)
                restored.save(context)
                _uiState.update {
                    it.copy(
                        appearance = restored,
                        pendingIconRestart = false,
                        snackbarMessage = UiMessage(R.string.icon_change_failed),
                    )
                }
            }
            null
        }
    }

    /** Explicit user-requested restart to apply the pending launcher icon immediately. */
    fun restartForIconChange(onRestart: (AppIcon) -> Unit) {
        viewModelScope.launch {
            val applied = applyPendingIconIfNeeded()
            if (applied != null) onRestart(applied)
        }
    }

    fun updatePlayerSettings(settings: PlayerSettings) {
        val enableComments = settings.showTimedComments && !_uiState.value.playerSettings.showTimedComments
        if (settings.quality != _uiState.value.playerSettings.quality) {
            prefetchJob?.cancel()
            repository.setStreamQuality(settings.quality)
        }
        _uiState.update { it.copy(playerSettings = settings) }
        appContext?.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)?.edit {
            putBoolean(KEY_TAP_PLAY_PAUSE, settings.tapToPlayPause)
            putBoolean(KEY_SWIPE_SKIP, settings.swipeToSkip)
            putBoolean(KEY_TIMED_COMMENTS, settings.showTimedComments)
            putString(KEY_QUALITY, settings.quality.name)
            putBoolean(KEY_WIFI_ONLY, settings.wifiOnly)
        }
        if (enableComments) loadComments(_uiState.value.currentTrackId)
    }

    fun setFeedFilter(filter: FeedFilter) {
        _uiState.update { it.copy(feedFilter = filter) }
    }

    fun setSearchQuery(query: String) {
        debounceSearchJob?.cancel()
        _uiState.update {
            it.copy(
                searchQuery = query,
                searchError = null,
                searchCompletedQuery = null,
            )
        }
        val clean = query.trim()
        if (clean.length >= 2) {
            debounceSearchJob = viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                executeRemoteSearch(clean, recordRecent = false)
            }
        } else {
            searchJob?.cancel()
            _uiState.update { it.copy(isSearching = false) }
        }
    }

    fun submitSearch(query: String) {
        debounceSearchJob?.cancel()
        val clean = query.trim()
        if (clean.isEmpty()) {
            searchJob?.cancel()
            _uiState.update {
                it.copy(
                    searchQuery = "",
                    isSearching = false,
                    searchCompletedQuery = null,
                    searchError = null,
                )
            }
            return
        }
        executeRemoteSearch(clean, recordRecent = true)
    }

    private fun executeRemoteSearch(clean: String, recordRecent: Boolean) {
        searchJob?.cancel()
        _uiState.update { state ->
            val recent = if (looksLikeLink(clean)) publicTrackLink(clean) else clean
            val updatedRecents = if (recordRecent && recent != null) {
                (listOf(recent) + state.recentSearches.filterNot { it.equals(recent, ignoreCase = true) }).take(8)
                    .also(::persistRecents)
            } else {
                state.recentSearches
            }
            state.copy(
                searchQuery = if (recordRecent) clean else state.searchQuery,
                recentSearches = updatedRecents,
                isSearching = true,
                searchCompletedQuery = null,
                searchError = null,
            )
        }
        searchJob = viewModelScope.launch {
            runCatching { withContext(ioDispatcher) { repository.search(clean) } }
                .onSuccess { results ->
                    currentCoroutineContext().ensureActive()
                    _uiState.update { state ->
                        if (state.searchQuery.trim() != clean) return@update state
                        val following = state.artists.associate { it.id to it.isFollowing }
                        val hits = results.artists.distinctBy { it.id }.map { it.withFollowState(following[it.id]) }
                        state.copy(
                            tracksById = state.mergeTracks(results.tracks, accountSnapshot = results.accountTrackAccess),
                            artists = (state.artists + hits).distinctBy { it.id },
                            remoteSearchTrackIds = results.tracks.map { it.id }.distinct(),
                            remoteSearchArtists = hits,
                            remoteSearchPlaylists = results.playlists.distinctBy { it.id },
                            isSearching = false,
                            searchCompletedQuery = clean,
                            searchError = null,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    currentCoroutineContext().ensureActive()
                    android.util.Log.e("SoundWave", "search failed: ${error.javaClass.simpleName}")
                    val message = error.catalogMessage()
                    _uiState.update { state ->
                        if (state.searchQuery.trim() != clean) return@update state
                        state.copy(
                            isSearching = false,
                            searchCompletedQuery = null,
                            searchError = message,
                            snackbarMessage = UiMessage(R.string.notice_search_failed, message),
                        )
                    }
                }
        }
    }

    fun clearSearchHistory() {
        searchJob?.cancel()
        debounceSearchJob?.cancel()
        persistRecents(emptyList())
        _uiState.update {
            it.copy(
                recentSearches = emptyList(), searchQuery = "", searchCompletedQuery = null, isSearching = false,
                remoteSearchArtists = emptyList(), remoteSearchPlaylists = emptyList(), remoteSearchTrackIds = emptyList(),
                searchError = null, snackbarMessage = UiMessage(R.string.search_cleared),
            )
        }
    }

    fun clearListeningHistory() {
        persistHistory(emptyList())
        _uiState.update { it.copy(historyTrackIds = emptyList(), snackbarMessage = UiMessage(R.string.listening_cleared)) }
    }

    /** Only UI toggles; do not clear shared preferences containing account histories. */
    fun resetPreferences() {
        updateAppearance(AppearanceSettings())
        updatePlayerSettings(PlayerSettings())
        if (!_uiState.value.autoplayRadio) toggleAutoplayRadio()
        _uiState.update { it.copy(snackbarMessage = UiMessage(R.string.preferences_reset)) }
    }

    fun removeRecentSearch(term: String) {
        _uiState.update { state ->
            val updated = state.recentSearches.filterNot { r -> r == term }
            persistRecents(updated)
            state.copy(recentSearches = updated)
        }
    }

    fun setSearchTab(tab: SearchTab) {
        _uiState.update { it.copy(searchTab = tab) }
    }

    fun setLibrarySection(section: LibrarySection) {
        if (section == LibrarySection.LIKED && likesJob?.isActive != true) refreshLikes()
        _uiState.update { it.copy(librarySection = section, isLibrarySectionOpen = true) }
    }

    fun closeLibrarySection() {
        _uiState.update { it.copy(isLibrarySectionOpen = false) }
    }

    fun setLibrarySort(sort: LibrarySort) {
        _uiState.update { it.copy(librarySort = sort) }
    }

    fun openNowPlaying() {
        _uiState.update { it.copy(isNowPlayingOpen = true) }
    }

    fun closeNowPlaying() {
        _uiState.update { it.withoutSheet().copy(isNowPlayingOpen = false) }
    }

    fun openTrackInfo(id: String, fromFollowing: Boolean) {
        _uiState.update { state ->
            if (id !in state.tracksById) state
            else state.copy(
                activeSheet = ActiveModalSheet.TRACK_INFO, trackInfoId = id,
                showFeedFilters = fromFollowing, feedCommentsId = null,
            )
        }
        socialLikes?.resolveMenuLiker()
    }

    fun openTrackInfo(id: String) = openTrackInfo(id, fromFollowing = false)

    fun openSheet(sheet: ActiveModalSheet) {
        _uiState.update {
            it.copy(
                activeSheet = sheet,
                feedCommentsId = null,
                showFeedFilters = false,
                trackInfoId = it.currentTrackId.takeIf { sheet == ActiveModalSheet.TRACK_INFO },
            )
        }
        socialLikes?.resolveMenuLiker()
        if (sheet == ActiveModalSheet.COMMENTS) {
            loadComments(_uiState.value.currentTrackId)
        }
    }

    // Opening a card's comments must not start audio, change the queue or target the mini player.
    fun openFeedComments(trackId: String) {
        if (trackId !in _uiState.value.tracksById) return
        _uiState.update { it.withoutSheet().copy(activeSheet = ActiveModalSheet.COMMENTS, feedCommentsId = trackId) }
        loadComments(trackId)
    }

    private fun SoundWaveUiState.withoutSheet() = copy(
        activeSheet = ActiveModalSheet.NONE, trackInfoId = null, showFeedFilters = false, feedCommentsId = null,
    )

    fun dismissSheet() {
        _uiState.update { it.withoutSheet() }
    }

    // Audio Lab DSP Controls
    fun toggleEqEnabled() {
        _uiState.update { state ->
            state.copy(audioLab = state.audioLab.copy(eqEnabled = !state.audioLab.eqEnabled))
        }
        val lab = _uiState.value.audioLab
        applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
        persistAudioLab(lab)
    }

    fun selectEqPreset(preset: EqPreset) {
        _uiState.update { state ->
            state.copy(
                audioLab = state.audioLab.copy(
                    eqEnabled = true,
                    activePreset = preset,
                    eqBandsDb = preset.bandsDb,
                ),
            )
        }
        val lab = _uiState.value.audioLab
        applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
        persistAudioLab(lab)
    }

    fun updateEqBand(bandIndex: Int, valueDb: Float) {
        _uiState.update { state ->
            val updated = state.audioLab.eqBandsDb.toMutableList()
            if (bandIndex in updated.indices) {
                updated[bandIndex] = valueDb.coerceIn(-12f, 12f)
            }
            state.copy(
                audioLab = state.audioLab.copy(
                    eqEnabled = true,
                    activePreset = null,
                    eqBandsDb = updated,
                ),
            )
        }
        val lab = _uiState.value.audioLab
        applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
        persistAudioLab(lab)
    }

    fun updatePlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _uiState.update { state ->
            state.copy(
                audioLab = state.audioLab.copy(playbackSpeed = clamped),
            )
        }
        val lab = _uiState.value.audioLab
        player.setSpeed(clamped, if (lab.pitchLock) 1f else clamped)
        persistAudioLab(lab)
    }

    fun togglePitchLock() {
        _uiState.update { state ->
            state.copy(audioLab = state.audioLab.copy(pitchLock = !state.audioLab.pitchLock))
        }
        val lab = _uiState.value.audioLab
        player.setSpeed(lab.playbackSpeed, if (lab.pitchLock) 1f else lab.playbackSpeed)
        persistAudioLab(lab)
    }

    fun toggleReplayGain() {
        _uiState.update { state ->
            state.copy(audioLab = state.audioLab.copy(replayGainEnabled = !state.audioLab.replayGainEnabled))
        }
        val lab = _uiState.value.audioLab
        applyDspReplayGain(lab.replayGainEnabled)
        persistAudioLab(lab)
    }

    fun updateCrossfade(seconds: Int) {
        _uiState.update { state ->
            state.copy(audioLab = state.audioLab.copy(crossfadeSeconds = seconds.coerceIn(0, 12)))
        }
        val lab = _uiState.value.audioLab
        if (lab.crossfadeSeconds == 0) setPlayerVolume(1f)
        persistAudioLab(lab)
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        val seconds = option.seconds?.takeIf { it > 0 }
        sleepTimerDeadlineMs = seconds?.let { SystemClock.elapsedRealtime() + it * 1000L }
        _uiState.update { state ->
            state.copy(
                audioLab = state.audioLab.copy(
                    sleepTimer = option,
                    sleepTimerRemainingSec = seconds,
                ),
                snackbarMessage = when (option) {
                    SleepTimerOption.OFF -> UiMessage(R.string.notice_timer_off)
                    SleepTimerOption.END_OF_TRACK -> UiMessage(R.string.notice_timer_end)
                    else -> UiMessage(R.string.notice_timer_minutes, checkNotNull(option.seconds) / 60)
                },
            )
        }
        val deadline = sleepTimerDeadlineMs
        if (deadline != null) {
            sleepTimerJob = viewModelScope.launch {
                while (true) {
                    val remainingSec = ((deadline - SystemClock.elapsedRealtime() + 999L) / 1000L).toInt()
                    if (remainingSec <= 0) {
                        sleepTimerDeadlineMs = null
                        pausePlayback()
                        _uiState.update {
                            it.copy(
                                isPlaying = false,
                                positionMs = _playbackPositionMs.value,
                                audioLab = it.audioLab.copy(
                                    sleepTimer = SleepTimerOption.OFF,
                                    sleepTimerRemainingSec = null,
                                ),
                                snackbarMessage = UiMessage(R.string.notice_timer_stopped),
                            )
                        }
                        break
                    }
                    _uiState.update { state ->
                        if (state.audioLab.sleepTimerRemainingSec == remainingSec) state
                        else state.copy(audioLab = state.audioLab.copy(sleepTimerRemainingSec = remainingSec))
                    }
                    delay(1_000L)
                }
            }
        }
    }

    fun editCommentDraft(text: String) {
        _uiState.update { state ->
            val id = state.commentsTrackId ?: return@update state
            state.copy(
                commentDrafts = if (text.isEmpty()) state.commentDrafts - id else state.commentDrafts + (id to text),
            )
        }
    }

    fun postTimedComment(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val current = _uiState.value
        val trackId = current.commentsTrackId ?: return
        if (trackId in current.sendingComments || !current.tracksById.containsKey(trackId)) return
        val timestamp = if (trackId == current.currentTrackId) _playbackPositionMs.value else 0L
        val epoch = accountEpoch
        _uiState.update { state ->
            state.copy(
                sendingComments = state.sendingComments + trackId,
                commentDrafts = state.commentDrafts + (trackId to text),
            )
        }
        viewModelScope.launch {
            try {
                val saved = accountWrite(epoch, UiMessage(R.string.notice_comment_failed)) {
                    repository.postComment(trackId, clean, timestamp)?.takeIf { it.trackId == trackId }
                } ?: return@launch
                _uiState.update { state ->
                    // A concurrent first page can already include the new comment.
                    val rows = state.commentsByTrack[trackId].orEmpty()
                    val updated = if (rows.any { it.id == saved.id }) state
                        else state.withComments(trackId, rows + saved, delta = 1)
                    if (updated.commentDrafts[trackId] == text) {
                        updated.copy(commentDrafts = updated.commentDrafts - trackId)
                    } else updated
                }
            } finally {
                if (epoch == accountEpoch) {
                    _uiState.update { it.copy(sendingComments = it.sendingComments - trackId) }
                }
            }
        }
    }

    fun exportLibraryJsonPreview(): String {
        val state = _uiState.value
        val liked = state.tracksById.values.filter { it.isLiked }
        val tracksJson = JSONArray()
        for (t in liked) {
            tracksJson.put(
                JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .put("duration_ms", t.durationMs)
                    .put("device_only", t.id in state.localLikeIds),
            )
        }
        val playlistsJson = JSONArray()
        for (pl in state.playlists) {
            playlistsJson.put(
                JSONObject()
                    .put("id", pl.id)
                    .put("title", pl.title)
                    .put("track_count", pl.trackIds.size),
            )
        }
        return JSONObject()
            .put("app", "SoundWave")
            .put("liked_count", liked.size)
            .put("playlists_count", state.playlists.size)
            .put("downloads_count", state.downloads.size)
            .put("tracks", tracksJson)
            .put("playlists", playlistsJson)
            .toString(2)
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null, trackNotice = null) }
    }

    private companion object {
        const val GUEST = "guest"
        const val LIKE_SYNC_GRACE_MS = 120_000L
        const val KEY_AUDIO_LAB = "audio_lab_config"
        const val KEY_SHUFFLE = "shuffle_enabled"
        const val KEY_REPEAT = "repeat_mode"
        const val KEY_AUTOPLAY = "autoplay_radio"
        const val KEY_TAP_PLAY_PAUSE = "tap_play_pause"
        const val KEY_SWIPE_SKIP = "swipe_skip"
        const val KEY_TIMED_COMMENTS = "timed_comments"
        const val KEY_QUALITY = "stream_quality"
        const val KEY_WIFI_ONLY = "wifi_only"
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
