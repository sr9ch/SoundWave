package dev.soundwave.app.ui.state

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.data.RustCatalogRepository
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.data.playback.AudioDspController
import dev.soundwave.app.data.playback.AudioPlayer
import dev.soundwave.app.data.playback.Media3AudioPlayer
import dev.soundwave.app.data.playback.NoopAudioPlayer
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.AudioLabConfig
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.EqPreset
import dev.soundwave.app.domain.FeedFilter
import dev.soundwave.app.domain.FeedItem
import dev.soundwave.app.domain.GenreTile
import dev.soundwave.app.domain.HomeFeedData
import dev.soundwave.app.domain.LibrarySection
import dev.soundwave.app.domain.LibrarySort
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.RepeatMode
import dev.soundwave.app.domain.SearchResults
import dev.soundwave.app.domain.SearchTab
import dev.soundwave.app.domain.SleepTimerOption
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.formatTrackCount
import dev.soundwave.app.playback.PlaybackCommandBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

enum class ActiveModalSheet {
    NONE,
    AUDIO_LAB,
    QUEUE,
    COMMENTS,
    TRACK_INFO,
    EXPORT_BACKUP,
}

data class SoundWaveUiState(
    val activeTab: AppTab = AppTab.HOME,
    val tracksById: Map<String, Track> = emptyMap(),
    val homeFeed: HomeFeedData = HomeFeedData(emptyList(), emptyList(), emptyList()),
    val feedItems: List<FeedItem> = emptyList(),
    val feedFilter: FeedFilter = FeedFilter.ALL,
    val playlists: List<Playlist> = emptyList(),
    val artists: List<ArtistSummary> = emptyList(),
    val genres: List<GenreTile> = emptyList(),
    val commentsByTrack: Map<String, List<TimedComment>> = emptyMap(),
    val searchQuery: String = "",
    val searchTab: SearchTab = SearchTab.ALL,
    val isSearching: Boolean = false,
    val searchCompletedQuery: String? = null,
    val searchError: String? = null,
    val remoteSearchTrackIds: List<String> = emptyList(),
    val remoteSearchArtists: List<ArtistSummary> = emptyList(),
    val remoteSearchPlaylists: List<Playlist> = emptyList(),
    val recentSearches: List<String> = emptyList(),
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
    val audioLab: AudioLabConfig = AudioLabConfig(),
    // Navigation & Overlays
    val isNowPlayingOpen: Boolean = false,
    val activeSheet: ActiveModalSheet = ActiveModalSheet.NONE,
    val selectedPlaylistId: String? = null,
    val isPlaylistLoading: Boolean = false,
    val snackbarMessage: String? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val accountName: String? = null,
    // Artist profile overlay
    val selectedArtist: ArtistSummary? = null,
    val isOwnProfile: Boolean = false,
    val artistTracks: List<Track> = emptyList(),
    val artistPlaylists: List<Playlist> = emptyList(),
    val isArtistLoading: Boolean = false,
    // Offline library
    val downloads: List<Track> = emptyList(),
    val downloadingTrackIds: Set<String> = emptySet(),
) {
    val currentTrack: Track?
        get() = currentTrackId?.let { tracksById[it] }

    val queueTracks: List<Track>
        get() = queueTrackIds.mapNotNull { tracksById[it] }

    val currentComments: List<TimedComment>
        get() = currentTrackId?.let { commentsByTrack[it].orEmpty() }.orEmpty()
            .sortedBy { it.timestampMs }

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
                val remotePl = remoteSearchPlaylists.map { playlistsById[it.id] ?: it }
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
                LibrarySection.LIKED -> tracksById.values.filter { it.isLiked }
                LibrarySection.HISTORY -> historyTrackIds.mapNotNull { tracksById[it] }
                LibrarySection.DOWNLOADED -> downloads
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

class SoundWaveViewModel(
    private val repository: CatalogRepository = RustCatalogRepository(),
    private val player: AudioPlayer = NoopAudioPlayer,
    private val appContext: Context? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SoundWaveUiState())
    val uiState: StateFlow<SoundWaveUiState> = _uiState.asStateFlow()

    /**
     * High-frequency playback position stream decoupled from [uiState] so
     * 250ms playback ticks never trigger full-screen recompositions.
     */
    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private var playbackJob: Job? = null
    private var prefetchJob: Job? = null
    private var radioJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var searchJob: Job? = null
    private var debounceSearchJob: Job? = null
    private var accountSectionsJob: Job? = null
    private var artistLoadJob: Job? = null
    private var playlistLoadJob: Job? = null
    private var hasPreparedMedia = false
    private var crossfadeStartFromZero = false
    private var sleepTimerDeadlineMs: Long? = null
    private var lastAppliedVolume = 1f

    init {
        player.listener = object : AudioPlayer.Listener {
            override fun onProgress(positionMs: Long, durationMs: Long) {
                val state = _uiState.value
                val current = state.currentTrack
                if (current != null && current.durationMs <= 0L && durationMs > 0L) {
                    _uiState.update { s ->
                        val t = s.tracksById[current.id] ?: return@update s
                        s.copy(tracksById = s.tracksById + (current.id to t.copy(durationMs = durationMs)))
                    }
                }
                val trackDuration = current?.durationMs?.takeIf { it > 0L } ?: durationMs
                val clampedPos = if (trackDuration > 0L) positionMs.coerceIn(0L, trackDuration) else positionMs.coerceAtLeast(0L)
                _playbackPositionMs.value = clampedPos

                applyCrossfadeVolume(clampedPos, trackDuration, state.audioLab.crossfadeSeconds)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (_uiState.value.isPlaying != isPlaying) {
                    _uiState.update {
                        it.copy(isPlaying = isPlaying, positionMs = _playbackPositionMs.value)
                    }
                }
            }

            override fun onEnded() {
                hasPreparedMedia = false
                val state = _uiState.value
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
                            snackbarMessage = "Остановлено по окончании трека",
                        )
                    }
                    _playbackPositionMs.value = 0L
                } else if (state.repeatMode == RepeatMode.ONE && state.currentTrackId != null) {
                    startPlayback(state.currentTrackId)
                } else {
                    skipNext()
                }
            }

            override fun onError(message: String) {
                _uiState.update {
                    it.copy(isPlaying = false, snackbarMessage = "Аудио: $message")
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
        viewModelScope.launch { restoreAccount() }
    }

    private fun loadPersistedState() {
        val ctx = appContext ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            val savedRecents = prefs.getString(KEY_RECENT_SEARCHES, null)?.let { raw ->
                runCatching {
                    val arr = JSONArray(raw)
                    buildList {
                        for (i in 0 until arr.length()) {
                            arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }.getOrDefault(emptyList())
            }.orEmpty()
            val savedHistory = prefs.getString(KEY_HISTORY_IDS, null)?.let { raw ->
                runCatching {
                    val arr = JSONArray(raw)
                    buildList {
                        for (i in 0 until arr.length()) {
                            arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }.getOrDefault(emptyList())
            }.orEmpty()
            val savedLab = prefs.getString(KEY_AUDIO_LAB, null)?.let(::decodeAudioLab)
            val shuffle = prefs.getBoolean(KEY_SHUFFLE, false)
            val repeat = prefs.getString(KEY_REPEAT, null)
                ?.let { runCatching { RepeatMode.valueOf(it) }.getOrNull() }
                ?: RepeatMode.OFF
            val autoplay = prefs.getBoolean(KEY_AUTOPLAY, true)

            _uiState.update { state ->
                state.copy(
                    recentSearches = if (state.recentSearches.isEmpty()) savedRecents else state.recentSearches,
                    historyTrackIds = if (state.historyTrackIds.isEmpty()) savedHistory else state.historyTrackIds,
                    audioLab = savedLab ?: state.audioLab,
                    shuffleEnabled = shuffle,
                    repeatMode = repeat,
                    autoplayRadio = autoplay,
                )
            }
            savedLab?.let { lab ->
                applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
                applyDspReplayGain(lab.replayGainEnabled)
            }
        }
    }

    private fun persistRecents(recents: List<String>) {
        val ctx = appContext ?: return
        val arr = JSONArray().apply { recents.forEach(::put) }
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_RECENT_SEARCHES, arr.toString())
        }
    }

    private fun persistHistory(historyIds: List<String>) {
        val ctx = appContext ?: return
        val arr = JSONArray().apply { historyIds.take(30).forEach(::put) }
        ctx.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_HISTORY_IDS, arr.toString())
        }
    }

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
        val restored = withContext(Dispatchers.IO) {
            runCatching { repository.restoreSession() }.getOrNull()
        }
        if (restored != null) {
            _uiState.update { it.copy(accountName = restored) }
            refreshCatalog(force = true)
            return
        }
        WebMutationClient.hydrateSession()
        if (!WebMutationClient.hasOfficialSession()) return
        val name = runCatching { WebMutationClient.officialAccountName() }.getOrNull()
        if (!name.isNullOrBlank()) {
            _uiState.update { it.copy(accountName = name) }
        } else {
            WebMutationClient.clearMobileToken()
        }
    }

    override fun onCleared() {
        PlaybackCommandBridge.onNext = null
        PlaybackCommandBridge.onPrevious = null
        PlaybackCommandBridge.onToggleLike = null
        playbackJob?.cancel()
        prefetchJob?.cancel()
        radioJob?.cancel()
        sleepTimerJob?.cancel()
        searchJob?.cancel()
        debounceSearchJob?.cancel()
        accountSectionsJob?.cancel()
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
        viewModelScope.launch {
            val cached = runCatching { repository.getCachedHome() }.getOrNull()
            if (cached != null) {
                val (cachedTracks, cachedHome) = cached
                applyCatalogSnapshot(cachedTracks, cachedHome, fromCache = true)
            }
            refreshCatalogInternal(force = false, showRefreshing = false)
        }
    }

    fun refreshCatalog(force: Boolean = true) {
        viewModelScope.launch {
            refreshCatalogInternal(force = force, showRefreshing = force)
        }
    }

    private suspend fun refreshCatalogInternal(force: Boolean, showRefreshing: Boolean) {
        if (force) repository.invalidateCache()
        _uiState.update { state ->
            state.copy(
                isLoading = state.tracksById.isEmpty() && !showRefreshing,
                isRefreshing = showRefreshing,
            )
        }
        val tracks = runCatching {
            withContext(Dispatchers.IO) { repository.getAllTracks() }
        }.getOrElse { error ->
            android.util.Log.e("SoundWave", "catalog refresh failed", error)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    snackbarMessage = if (it.tracksById.isEmpty()) {
                        "Каталог не загрузился: ${error.message ?: "сеть"}"
                    } else {
                        "Не удалось обновить каталог"
                    },
                )
            }
            return
        }
        val home = runCatching {
            withContext(Dispatchers.IO) { repository.getHomeFeed() }
        }.getOrElse {
            HomeFeedData(
                quickPickTrackIds = tracks.take(8).map { track -> track.id },
                stations = emptyList(),
                trendingTrackIds = tracks.map { track -> track.id },
            )
        }
        applyCatalogSnapshot(tracks, home, fromCache = false)
        android.util.Log.i("SoundWave", "catalog loaded: tracks=${tracks.size}")
        loadComments(_uiState.value.currentTrackId)
        scheduleAccountSections()
    }

    private fun scheduleAccountSections() {
        accountSectionsJob?.cancel()
        accountSectionsJob = viewModelScope.launch { loadAccountSections() }
    }

    private fun applyCatalogSnapshot(
        tracks: List<Track>,
        home: HomeFeedData,
        fromCache: Boolean,
    ) {
        _uiState.update { state ->
            val mergedTracks = mergeWithDownloads(tracks, state.downloads)
            val currentId = state.currentTrackId
                ?.takeIf { mergedTracks.containsKey(it) }
                ?: home.quickPickTrackIds.firstOrNull { mergedTracks.containsKey(it) }
                ?: tracks.firstOrNull()?.id
            val nextQueue = if (state.queueTrackIds.isNotEmpty() && state.isPlaying) {
                state.queueTrackIds
            } else {
                home.trendingTrackIds.filter { mergedTracks.containsKey(it) && it != currentId }
            }
            state.copy(
                tracksById = state.tracksById + mergedTracks,
                homeFeed = home,
                currentTrackId = currentId,
                queueTrackIds = nextQueue,
                isLoading = if (fromCache) false else false,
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

    private suspend fun loadAccountSections() = coroutineScope {
        val feedDef = async(Dispatchers.IO) { runCatching { repository.getFollowingFeed() }.getOrDefault(emptyList()) }
        val playlistsDef = async(Dispatchers.IO) { runCatching { repository.getPlaylists() }.getOrDefault(emptyList()) }
        val artistsDef = async(Dispatchers.IO) { runCatching { repository.getArtists() }.getOrDefault(emptyList()) }
        val genresDef = async(Dispatchers.IO) { runCatching { repository.getGenreTiles() }.getOrDefault(emptyList()) }

        val feed = feedDef.await()
        val playlists = playlistsDef.await()
        val artists = artistsDef.await()
        val genres = genresDef.await()
        android.util.Log.i(
            "SoundWave",
            "account sections: feed=${feed.size} playlists=${playlists.size} artists=${artists.size}",
        )
        _uiState.update { state ->
            val playlistTracks = playlists.flatMap { it.tracks }.associateBy { it.id }
            val feedTracks = feed.mapNotNull { it.track }.associateBy { it.id }
            // Preserve localPath/liked state on existing tracks while adding newly discovered feed tracks.
            val combined = LinkedHashMap<String, Track>(state.tracksById.size + feedTracks.size + playlistTracks.size)
            combined.putAll(playlistTracks)
            combined.putAll(feedTracks)
            for ((id, existing) in state.tracksById) {
                val fresh = combined[id]
                combined[id] = if (fresh != null) {
                    fresh.copy(
                        isLiked = existing.isLiked || fresh.isLiked,
                        isReposted = existing.isReposted || fresh.isReposted,
                        localPath = existing.localPath ?: fresh.localPath,
                    )
                } else {
                    existing
                }
            }
            state.copy(
                tracksById = combined,
                feedItems = feed,
                playlists = playlists,
                artists = artists,
                genres = genres,
            )
        }
    }

    fun login(token: String, refreshToken: String? = null) {
        viewModelScope.launch {
            runCatching { repository.login(token, refreshToken) }
                .onSuccess { name ->
                    val showGreeting = repository.consumeLoginGreeting()
                    _uiState.update {
                        it.copy(
                            accountName = name ?: "SoundCloud",
                            snackbarMessage = if (showGreeting) {
                                "Вы вошли как ${name ?: "SoundCloud"}"
                            } else {
                                null
                            },
                        )
                    }
                    refreshCatalog(force = true)
                }
                .onFailure { error ->
                    android.util.Log.e("SoundWave", "login failed", error)
                    _uiState.update {
                        it.copy(snackbarMessage = "Вход не удался: ${error.message ?: "токен отклонён"}")
                    }
                }
        }
    }

    fun loginOfficial(mobileToken: String) {
        viewModelScope.launch {
            WebMutationClient.acceptOfficialSession(mobileToken, WebMutationClient.currentDataDomeCookie())
            val name = runCatching { WebMutationClient.officialAccountName() }.getOrNull()
            if (BuildConfig.DEBUG) {
                android.util.Log.i("SoundWave", "official login: hasName=${!name.isNullOrBlank()}")
            }
            _uiState.update {
                it.copy(
                    accountName = name ?: "SoundCloud",
                    snackbarMessage = name?.let { value -> "Вы вошли как $value" },
                )
            }
            refreshCatalog(force = true)
        }
    }

    fun logout() {
        viewModelScope.launch {
            WebMutationClient.clearMobileToken()
            runCatching { repository.logout() }
            persistHistory(emptyList())
            _uiState.update { state ->
                val cleanedTracks = state.tracksById.mapValues { (_, t) ->
                    t.copy(isLiked = false, isReposted = false)
                }
                state.copy(
                    accountName = null,
                    tracksById = cleanedTracks,
                    feedItems = emptyList(),
                    playlists = emptyList(),
                    artists = emptyList(),
                    selectedArtist = null,
                    isOwnProfile = false,
                    selectedPlaylistId = null,
                    historyTrackIds = emptyList(),
                    remoteSearchTrackIds = emptyList(),
                    remoteSearchArtists = emptyList(),
                    remoteSearchPlaylists = emptyList(),
                    searchCompletedQuery = null,
                    snackbarMessage = "Вы вышли из аккаунта",
                )
            }
            PlaybackCommandBridge.notifyLikedState(false)
            refreshCatalog(force = true)
        }
    }

    fun downloadTrack(trackId: String) {
        if (trackId in _uiState.value.downloadingTrackIds) {
            _uiState.update { it.copy(snackbarMessage = "Трек уже скачивается…") }
            return
        }
        android.util.Log.i("SoundWave", "download requested: $trackId")
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    downloadingTrackIds = it.downloadingTrackIds + trackId,
                    snackbarMessage = "Скачивание трека…",
                )
            }
            try {
                val path = withContext(Dispatchers.IO) { repository.downloadTrack(trackId) }
                if (path.isNullOrBlank()) {
                    _uiState.update {
                        it.copy(snackbarMessage = "Скачать не удалось: пустой ответ")
                    }
                    return@launch
                }
                val name = path.substringAfterLast('/')
                _uiState.update { state ->
                    val updatedTrack = state.tracksById[trackId]?.copy(localPath = path)
                    state.copy(
                        tracksById = if (updatedTrack != null) state.tracksById + (trackId to updatedTrack) else state.tracksById,
                        snackbarMessage = "Сохранено для офлайна: $name",
                    )
                }
                refreshDownloads()
            } catch (error: Exception) {
                android.util.Log.e("SoundWave", "download failed", error)
                val detail = error.message?.take(80) ?: "проверь сеть"
                _uiState.update {
                    it.copy(snackbarMessage = "Скачать не удалось: $detail")
                }
            } finally {
                _uiState.update { it.copy(downloadingTrackIds = it.downloadingTrackIds - trackId) }
            }
        }
    }

    fun refreshDownloads() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { repository.getDownloads() }.getOrDefault(emptyList())
            }
            _uiState.update { state ->
                val updatedMap = state.tracksById.toMutableMap()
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
            val ok = withContext(Dispatchers.IO) {
                runCatching { repository.deleteDownload(trackId) }.getOrDefault(false)
            }
            if (ok) {
                _uiState.update { state ->
                    val updatedTrack = state.tracksById[trackId]?.copy(localPath = null)
                    state.copy(
                        downloads = state.downloads.filterNot { it.id == trackId },
                        tracksById = if (updatedTrack != null) state.tracksById + (trackId to updatedTrack) else state.tracksById,
                        snackbarMessage = "Скачанный трек удалён",
                    )
                }
            }
        }
    }

    fun exportDownloads() {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) {
                runCatching { repository.exportDownloads() }.getOrDefault(0)
            }
            val message = if (count > 0) {
                "Экспортировано в Music/SoundWave: $count"
            } else {
                "Нечего экспортировать или нужен Android 10+"
            }
            _uiState.update { it.copy(snackbarMessage = message) }
        }
    }

    fun createPlaylist(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val playlist = runCatching { repository.createPlaylist(clean) }.getOrNull()
            if (playlist != null) {
                _uiState.update { state ->
                    state.copy(
                        playlists = listOf(playlist) + state.playlists,
                        librarySection = LibrarySection.PLAYLISTS,
                        snackbarMessage = "Плейлист «${playlist.title}» создан",
                    )
                }
            } else {
                _uiState.update { it.copy(snackbarMessage = "Не удалось создать плейлист — нужен вход") }
            }
        }
    }

    fun saveQueueAsPlaylist(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val state = _uiState.value
        val trackIds = (listOfNotNull(state.currentTrackId) + state.queueTrackIds).distinct()
        if (trackIds.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "Очередь пуста") }
            return
        }
        viewModelScope.launch {
            val created = runCatching {
                repository.createPlaylistWithTracks(clean, trackIds)
            }.getOrNull()
            if (created != null) {
                val hydratedTracks = trackIds.mapNotNull { _uiState.value.tracksById[it] }
                val uiPlaylist = if (created.tracks.isEmpty() && hydratedTracks.isNotEmpty()) {
                    created.copy(
                        trackIds = hydratedTracks.map { it.id },
                        tracks = hydratedTracks,
                        subtitle = formatTrackCount(hydratedTracks.size),
                        artworkUrl = created.artworkUrl ?: hydratedTracks.firstOrNull()?.artworkUrl,
                    )
                } else {
                    created
                }
                _uiState.update { s ->
                    s.copy(
                        playlists = listOf(uiPlaylist) + s.playlists.filterNot { it.id == uiPlaylist.id },
                        snackbarMessage = "Очередь сохранена в «${uiPlaylist.title}»",
                    )
                }
            } else {
                _uiState.update { it.copy(snackbarMessage = "Не удалось сохранить плейлист — нужен вход") }
            }
        }
    }

    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        viewModelScope.launch {
            val ok = runCatching { repository.addTrackToPlaylist(playlistId, trackId) }.getOrDefault(false)
            _uiState.update { state ->
                val track = state.tracksById[trackId]
                val updatedPlaylists = if (ok && track != null) {
                    state.playlists.map { pl ->
                        if (pl.id == playlistId && trackId !in pl.trackIds) {
                            val nextTracks = pl.tracks + track
                            pl.copy(
                                trackIds = pl.trackIds + trackId,
                                tracks = nextTracks,
                                subtitle = formatTrackCount(nextTracks.size),
                                artworkUrl = pl.artworkUrl ?: track.artworkUrl,
                            )
                        } else {
                            pl
                        }
                    }
                } else {
                    state.playlists
                }
                state.copy(
                    playlists = updatedPlaylists,
                    snackbarMessage = if (ok) "Трек добавлен в плейлист" else "Не удалось добавить трек",
                )
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        viewModelScope.launch {
            val ok = runCatching { repository.removeTrackFromPlaylist(playlistId, trackId) }.getOrDefault(false)
            _uiState.update { state ->
                val updatedPlaylists = if (ok) {
                    state.playlists.map { pl ->
                        if (pl.id == playlistId) {
                            val nextTracks = pl.tracks.filterNot { it.id == trackId }
                            pl.copy(
                                trackIds = pl.trackIds.filterNot { it == trackId },
                                tracks = nextTracks,
                                subtitle = formatTrackCount(nextTracks.size),
                            )
                        } else {
                            pl
                        }
                    }
                } else {
                    state.playlists
                }
                state.copy(
                    playlists = updatedPlaylists,
                    snackbarMessage = if (ok) "Трек убран из плейлиста" else "Не удалось обновить плейлист",
                )
            }
        }
    }

    private fun loadComments(trackId: String?) {
        if (trackId == null || _uiState.value.commentsByTrack.containsKey(trackId)) return
        viewModelScope.launch {
            val comments = withContext(Dispatchers.IO) {
                runCatching { repository.getCommentsForTrack(trackId) }.getOrDefault(emptyList())
            }
            _uiState.update { state ->
                val track = state.tracksById[trackId]
                state.copy(
                    commentsByTrack = state.commentsByTrack + (trackId to comments),
                    tracksById = if (track == null) state.tracksById else {
                        state.tracksById + (trackId to track.copy(commentsCount = maxOf(track.commentsCount, comments.size)))
                    },
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun applyDspEqualizer(enabled: Boolean, bandsDb: List<Float>) {
        AudioDspController.setEqualizer(enabled, bandsDb)
    }

    @OptIn(UnstableApi::class)
    private fun applyDspReplayGain(enabled: Boolean) {
        AudioDspController.setReplayGainEnabled(enabled)
    }

    private fun startPlayback(trackId: String, positionMs: Long = 0L) {
        playbackJob?.cancel()
        _playbackPositionMs.value = positionMs
        _uiState.value.tracksById[trackId]?.let { PlaybackCommandBridge.notifyLikedState(it.isLiked) }
        loadComments(trackId)

        playbackJob = viewModelScope.launch {
            val localPath = _uiState.value.tracksById[trackId]?.localPath
            val url = withContext(Dispatchers.IO) {
                val localFile = localPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                if (localFile != null) {
                    runCatching { android.net.Uri.fromFile(localFile).toString() }
                        .getOrElse { localFile.toURI().toString() }
                } else {
                    try {
                        repository.getStreamUrl(trackId)
                    } catch (error: Exception) {
                        android.util.Log.e("SoundWave", "stream resolve failed for $trackId", error)
                        null
                    }
                }
            }
            if (url.isNullOrBlank()) {
                _uiState.update {
                    it.copy(isPlaying = false, snackbarMessage = "Поток недоступен для этого трека")
                }
                return@launch
            }
            val lab = _uiState.value.audioLab
            val track = _uiState.value.tracksById[trackId]
            player.setSpeed(lab.playbackSpeed, if (lab.pitchLock) 1f else lab.playbackSpeed)
            crossfadeStartFromZero = positionMs == 0L
            val startVolume = if (lab.crossfadeSeconds > 0 && crossfadeStartFromZero) 0f else 1f
            setPlayerVolume(startVolume)
            applyDspEqualizer(lab.eqEnabled, lab.eqBandsDb)
            applyDspReplayGain(lab.replayGainEnabled)
            player.play(
                url = url,
                positionMs = positionMs,
                playWhenReady = true,
                title = track?.title,
                artist = track?.artist,
                artworkUrl = track?.artworkUrl,
            )
            hasPreparedMedia = true
            prefetchNextTrack()
            replenishAutoplayRadioIfLow(trackId)
        }
    }

    /** Pre-resolves the next queued track's CDN stream URL so Skip Next is instant. */
    private fun prefetchNextTrack() {
        val nextId = _uiState.value.queueTrackIds.firstOrNull() ?: return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(1_200L)
            repository.prefetchStreamUrl(nextId)
        }
    }

    /** When Autoplay Radio is enabled and the queue is nearly empty, fetch SoundCloud related tracks. */
    private fun replenishAutoplayRadioIfLow(seedTrackId: String) {
        val state = _uiState.value
        if (!state.autoplayRadio || state.queueTrackIds.size >= 2) return
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            val related = withContext(Dispatchers.IO) {
                runCatching { repository.getRelatedTracks(seedTrackId) }.getOrDefault(emptyList())
            }
            if (related.isEmpty()) return@launch
            _uiState.update { s ->
                if (!s.autoplayRadio) return@update s
                val seen = (s.historyTrackIds + s.queueTrackIds + listOfNotNull(s.currentTrackId)).toHashSet()
                val fresh = related.filter { it.id !in seen }
                if (fresh.isEmpty()) return@update s
                s.copy(
                    tracksById = s.tracksById + fresh.associateBy { it.id },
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
        _uiState.update { it.copy(activeTab = tab, selectedPlaylistId = null) }
    }

    /** Opens a full-screen artist profile and loads their public catalog. */
    fun openArtist(
        artistId: String,
        fallbackName: String? = null,
        fallbackHandle: String? = null,
    ) {
        val existing = _uiState.value.artists.firstOrNull { it.id == artistId }
            ?: _uiState.value.remoteSearchArtists.firstOrNull { it.id == artistId }
        val artist = existing ?: ArtistSummary(
            id = artistId,
            name = fallbackName ?: "Артист",
            handle = fallbackHandle ?: "@${(fallbackName ?: artistId).lowercase().replace(" ", "")}",
            followersLabel = "",
            isVerified = false,
            accent = Color.hsv((((artistId.hashCode().toLong() * 53L) % 360L + 360L) % 360L).toFloat(), 0.62f, 0.90f),
        )
        openArtistProfile(artist)
    }

    fun openMyProfile() {
        viewModelScope.launch {
            val artist = runCatching { repository.getCurrentArtist() }.getOrNull() ?: return@launch
            _uiState.update { state ->
                state.copy(artists = (state.artists + artist).distinctBy { it.id })
            }
            openArtistProfile(artist, own = true)
        }
    }

    private fun openArtistProfile(artist: ArtistSummary, own: Boolean = false) {
        val artistId = artist.id
        artistLoadJob?.cancel()
        _uiState.update {
            it.copy(
                selectedArtist = artist,
                isOwnProfile = own,
                isNowPlayingOpen = false,
                artistTracks = emptyList(),
                artistPlaylists = emptyList(),
                isArtistLoading = true,
            )
        }
        artistLoadJob = viewModelScope.launch {
            val (profile, tracks, playlists) = coroutineScope {
                val profileDef = async(Dispatchers.IO) {
                    runCatching { repository.getArtistProfile(artistId) }.getOrNull()
                }
                val tracksDef = async(Dispatchers.IO) {
                    runCatching { repository.getArtistTracks(artistId) }.getOrDefault(emptyList())
                }
                val playlistsDef = async(Dispatchers.IO) {
                    runCatching { repository.getArtistPlaylists(artistId) }.getOrDefault(emptyList())
                }
                Triple(profileDef.await(), tracksDef.await(), playlistsDef.await())
            }
            _uiState.update { state ->
                if (state.selectedArtist?.id != artistId) return@update state
                val hydratedArtist = if (profile != null) {
                    profile.copy(isFollowing = state.selectedArtist.isFollowing)
                } else {
                    state.selectedArtist
                }
                state.copy(
                    selectedArtist = hydratedArtist,
                    artists = state.artists.map { if (it.id == artistId) hydratedArtist else it },
                    artistTracks = tracks,
                    artistPlaylists = playlists,
                    isArtistLoading = false,
                    tracksById = state.tracksById + tracks.associateBy { it.id },
                )
            }
        }
    }

    fun closeArtist() {
        artistLoadJob?.cancel()
        _uiState.update {
            it.copy(
                selectedArtist = null,
                isOwnProfile = false,
                artistTracks = emptyList(),
                artistPlaylists = emptyList(),
                isArtistLoading = false,
            )
        }
    }

    fun toggleFollowArtist() {
        val artist = _uiState.value.selectedArtist ?: return
        val target = !artist.isFollowing
        _uiState.update { state ->
            state.copy(
                selectedArtist = artist.copy(isFollowing = target),
                artists = state.artists.map { if (it.id == artist.id) it.copy(isFollowing = target) else it },
            )
        }
        viewModelScope.launch {
            runCatching { repository.setFollowing(artist.id, target) }
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            snackbarMessage = if (target) {
                                "Вы подписались на ${artist.name}"
                            } else {
                                "Вы отписались от ${artist.name}"
                            },
                        )
                    }
                }
                .onFailure { error ->
                    android.util.Log.e("SoundWave", "follow failed", error)
                    _uiState.update { state ->
                        state.copy(
                            selectedArtist = if (state.selectedArtist?.id == artist.id) {
                                state.selectedArtist.copy(isFollowing = !target)
                            } else {
                                state.selectedArtist
                            },
                            artists = state.artists.map {
                                if (it.id == artist.id) it.copy(isFollowing = !target) else it
                            },
                            snackbarMessage = "Подписка не сохранилась",
                        )
                    }
                }
        }
    }

    fun playTrack(trackId: String, queue: List<String>? = null) {
        if (!_uiState.value.tracksById.containsKey(trackId)) return
        var updatedHistory: List<String> = emptyList()
        _uiState.update { state ->
            val track = state.tracksById[trackId] ?: return@update state
            val newHistory = (listOf(trackId) + state.historyTrackIds.filterNot { it == trackId }).take(30)
            updatedHistory = newHistory
            val newQueue = if (queue != null) {
                val idx = queue.indexOf(trackId)
                val sliced = if (idx >= 0) queue.drop(idx + 1) else queue
                sliced.filterNot { it == trackId }.distinct()
            } else {
                state.queueTrackIds.filterNot { it == trackId }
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
        startPlayback(trackId)
    }

    fun playPlaylist(playlistId: String) {
        val state = _uiState.value
        val playlist = state.playlists.firstOrNull { it.id == playlistId }
            ?: state.artistPlaylists.firstOrNull { it.id == playlistId }
            ?: state.remoteSearchPlaylists.firstOrNull { it.id == playlistId }
            ?: return
        if (playlist.tracks.isNotEmpty()) {
            _uiState.update { s ->
                s.copy(tracksById = s.tracksById + playlist.tracks.associateBy { it.id })
            }
            val ids = playlist.tracks.map { it.id }
            playTrack(ids.first(), ids.drop(1))
            _uiState.update { it.copy(snackbarMessage = "Воспроизведение: ${playlist.title}") }
            return
        }
        val knownIds = playlist.trackIds.filter { state.tracksById.containsKey(it) }
        if (knownIds.isNotEmpty()) {
            playTrack(knownIds.first(), knownIds.drop(1))
            _uiState.update { it.copy(snackbarMessage = "Воспроизведение: ${playlist.title}") }
            return
        }
        // Playlist arrived without inlined tracks (e.g. from search); hydrate first.
        viewModelScope.launch {
            val full = runCatching { repository.getPlaylist(playlistId) }.getOrNull()
            if (full == null || full.tracks.isEmpty()) {
                _uiState.update { it.copy(snackbarMessage = "В плейлисте нет доступных треков") }
                return@launch
            }
            _uiState.update { s -> s.replacePlaylistInPlace(playlistId, full) }
            val ids = full.tracks.map { it.id }
            playTrack(ids.first(), ids.drop(1))
            _uiState.update { it.copy(snackbarMessage = "Воспроизведение: ${full.title}") }
        }
    }

    fun openPlaylist(playlistId: String) {
        val state = _uiState.value
        val playlist = state.playlists.firstOrNull { it.id == playlistId }
            ?: state.artistPlaylists.firstOrNull { it.id == playlistId }
            ?: state.remoteSearchPlaylists.firstOrNull { it.id == playlistId }
            ?: return
        playlistLoadJob?.cancel()
        val needsHydration = playlist.tracks.isEmpty()
        _uiState.update { s ->
            s.copy(
                tracksById = if (playlist.tracks.isNotEmpty()) {
                    s.tracksById + playlist.tracks.associateBy { it.id }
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
                _uiState.update { s ->
                    if (s.selectedPlaylistId != playlistId) return@update s
                    if (full == null) {
                        s.copy(isPlaylistLoading = false)
                    } else {
                        s.replacePlaylistInPlace(playlistId, full).copy(isPlaylistLoading = false)
                    }
                }
            }
        }
    }

    private fun SoundWaveUiState.replacePlaylistInPlace(playlistId: String, full: Playlist): SoundWaveUiState = copy(
        tracksById = tracksById + full.tracks.associateBy { it.id },
        playlists = playlists.map { if (it.id == playlistId) full else it },
        artistPlaylists = artistPlaylists.map { if (it.id == playlistId) full else it },
        remoteSearchPlaylists = remoteSearchPlaylists.map { if (it.id == playlistId) full else it },
    )

    fun closePlaylist() {
        playlistLoadJob?.cancel()
        _uiState.update { it.copy(selectedPlaylistId = null, isPlaylistLoading = false) }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        if (state.isPlaying) {
            // Cancel any in-flight stream resolution so playback cannot start after Pause.
            playbackJob?.cancel()
            player.pause()
            _uiState.update { it.copy(isPlaying = false, positionMs = _playbackPositionMs.value) }
        } else {
            val currentId = state.currentTrackId ?: return
            if (!hasPreparedMedia) {
                startPlayback(currentId, _playbackPositionMs.value)
            } else {
                player.resume()
            }
            _uiState.update { it.copy(isPlaying = true) }
        }
    }

    fun seekTo(positionMs: Long) {
        val max = _uiState.value.currentTrack?.durationMs ?: return
        val clamped = positionMs.coerceIn(0L, max)
        crossfadeStartFromZero = false
        _playbackPositionMs.value = clamped
        if (hasPreparedMedia) {
            player.seekTo(clamped)
        }
        _uiState.update { it.copy(positionMs = clamped) }
    }

    fun seekToFraction(fraction: Float) {
        val duration = _uiState.value.currentTrack?.durationMs ?: return
        seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun skipNext() {
        var nextId: String? = null
        var needRelatedRadioSeed: String? = null
        var updatedHistory: List<String>? = null
        _uiState.update { state ->
            if (state.queueTrackIds.isEmpty() && state.autoplayRadio && state.currentTrackId != null) {
                needRelatedRadioSeed = state.currentTrackId
                return@update state
            }
            val next = advanceToNextTrack(state)
            nextId = next.currentTrackId.takeIf { next.isPlaying }
            if (next.historyTrackIds != state.historyTrackIds) {
                updatedHistory = next.historyTrackIds
            }
            next
        }
        updatedHistory?.let(::persistHistory)
        _playbackPositionMs.value = 0L
        val seed = needRelatedRadioSeed
        if (seed != null) {
            // Queue is empty with Autoplay Radio enabled: fetch real related tracks first,
            // falling back to local catalog tracks if offline or empty.
            radioJob?.cancel()
            radioJob = viewModelScope.launch {
                val related = withContext(Dispatchers.IO) {
                    runCatching { repository.getRelatedTracks(seed) }.getOrDefault(emptyList())
                }
                val currentState = _uiState.value
                val recent = currentState.historyTrackIds.toHashSet()
                val picked = related.filter { it.id != seed && it.id !in recent }
                    .ifEmpty { related.filter { it.id != seed } }
                val first = picked.firstOrNull()
                if (first != null) {
                    _uiState.update { s ->
                        s.copy(tracksById = s.tracksById + picked.associateBy { it.id })
                    }
                    playTrack(first.id, picked.drop(1).map { it.id })
                } else {
                    val fallback = currentState.tracksById.keys
                        .firstOrNull { it != seed && it !in recent }
                        ?: currentState.tracksById.keys.firstOrNull { it != seed }
                    if (fallback != null) {
                        playTrack(fallback)
                    } else {
                        _uiState.update { it.copy(isPlaying = false, positionMs = 0L) }
                    }
                }
            }
        } else {
            nextId?.let { startPlayback(it) }
        }
    }

    fun skipPrevious() {
        val state = _uiState.value
        if (_playbackPositionMs.value > 4_000L) {
            _playbackPositionMs.value = 0L
            if (hasPreparedMedia) player.seekTo(0L)
            _uiState.update { it.copy(positionMs = 0L) }
            return
        }
        val previousId = state.historyTrackIds.getOrNull(1)
            ?.takeIf { state.tracksById.containsKey(it) }
        if (previousId != null) {
            val poppedHistory = state.historyTrackIds.drop(1)
            _uiState.update {
                it.copy(
                    currentTrackId = previousId,
                    historyTrackIds = poppedHistory,
                    queueTrackIds = (listOfNotNull(it.currentTrackId) + it.queueTrackIds).distinct(),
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

    private fun advanceToNextTrack(state: SoundWaveUiState): SoundWaveUiState {
        val nextId = if (state.shuffleEnabled && state.queueTrackIds.isNotEmpty()) {
            state.queueTrackIds.random()
        } else {
            state.queueTrackIds.firstOrNull()
        }

        if (nextId != null) {
            val remaining = state.queueTrackIds.filterNot { it == nextId }
            val updatedQueue = if (state.repeatMode == RepeatMode.ALL && state.currentTrackId != null) {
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

        if (state.autoplayRadio) {
            val recent = state.historyTrackIds.toHashSet()
            val candidate = state.tracksById.keys.firstOrNull { it != state.currentTrackId && it !in recent }
                ?: state.tracksById.keys.firstOrNull { it != state.currentTrackId }
            if (candidate != null) {
                val newHistory = (listOf(candidate) + state.historyTrackIds.filterNot { it == candidate }).take(30)
                return state.copy(
                    currentTrackId = candidate,
                    historyTrackIds = newHistory,
                    positionMs = 0L,
                    isPlaying = true,
                )
            }
        }
        return state.copy(isPlaying = false, positionMs = 0L)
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
        val original = _uiState.value.tracksById[trackId] ?: return
        val nextLiked = !original.isLiked
        val delta = if (nextLiked) 1L else -1L
        _uiState.update { state ->
            val current = state.tracksById[trackId] ?: return@update state
            state.copy(
                tracksById = state.tracksById + (trackId to current.copy(
                    isLiked = nextLiked,
                    likesCount = (current.likesCount + delta).coerceAtLeast(0L),
                )),
            )
        }
        if (_uiState.value.currentTrackId == trackId) {
            PlaybackCommandBridge.notifyLikedState(nextLiked)
        }
        viewModelScope.launch {
            runCatching { repository.setLiked(trackId, nextLiked) }
                .onFailure {
                    android.util.Log.e("SoundWave", "like failed: $trackId -> $nextLiked", it)
                    _uiState.update { state ->
                        val current = state.tracksById[trackId] ?: return@update state
                        state.copy(
                            tracksById = state.tracksById + (trackId to current.copy(
                                isLiked = !nextLiked,
                                likesCount = (current.likesCount - delta).coerceAtLeast(0L),
                            )),
                            snackbarMessage = "Лайк не сохранился",
                        )
                    }
                    if (_uiState.value.currentTrackId == trackId) {
                        PlaybackCommandBridge.notifyLikedState(!nextLiked)
                    }
                }
        }
    }

    fun toggleRepost(trackId: String) {
        val original = _uiState.value.tracksById[trackId] ?: return
        val nextRepost = !original.isReposted
        _uiState.update { state ->
            val current = state.tracksById[trackId] ?: return@update state
            state.copy(
                tracksById = state.tracksById + (trackId to current.copy(isReposted = nextRepost)),
                snackbarMessage = if (nextRepost) "Репост добавлен в твой профиль" else "Репост убран",
            )
        }
        viewModelScope.launch {
            runCatching { repository.setReposted(trackId, nextRepost) }
                .onFailure {
                    _uiState.update { state ->
                        val current = state.tracksById[trackId] ?: return@update state
                        state.copy(
                            tracksById = state.tracksById + (trackId to current.copy(isReposted = !nextRepost)),
                            snackbarMessage = "Репост не сохранился",
                        )
                    }
                }
        }
    }

    fun addToQueueNext(trackId: String) {
        _uiState.update { state ->
            val track = state.tracksById[trackId] ?: return@update state
            val cleaned = state.queueTrackIds.filterNot { it == trackId }
            state.copy(
                queueTrackIds = listOf(trackId) + cleaned,
                snackbarMessage = "Следующим в очереди: ${track.title}",
            )
        }
        prefetchNextTrack()
    }

    fun moveQueueItem(index: Int, delta: Int) {
        _uiState.update { state ->
            val target = index + delta
            if (index !in state.queueTrackIds.indices || target !in state.queueTrackIds.indices) {
                return@update state
            }
            val mutable = state.queueTrackIds.toMutableList()
            val item = mutable.removeAt(index)
            mutable.add(target, item)
            state.copy(queueTrackIds = mutable)
        }
    }

    fun removeFromQueue(index: Int) {
        _uiState.update { state ->
            if (index !in state.queueTrackIds.indices) return@update state
            val mutable = state.queueTrackIds.toMutableList()
            mutable.removeAt(index)
            state.copy(queueTrackIds = mutable)
        }
    }

    fun clearQueue() {
        _uiState.update { it.copy(queueTrackIds = emptyList(), snackbarMessage = "Очередь очищена") }
    }

    fun toggleAutoplayRadio() {
        _uiState.update { state ->
            state.copy(autoplayRadio = !state.autoplayRadio).also(::persistPlaybackPrefs)
        }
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
            val updatedRecents = if (recordRecent) {
                (listOf(clean) + state.recentSearches.filterNot { it.equals(clean, ignoreCase = true) }).take(8)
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
            runCatching { withContext(Dispatchers.IO) { repository.search(clean) } }
                .onSuccess { results ->
                    _uiState.update { state ->
                        if (state.searchQuery.trim() != clean) return@update state
                        val mergedTracks = LinkedHashMap(state.tracksById)
                        for (track in results.tracks) {
                            val existing = mergedTracks[track.id]
                            mergedTracks[track.id] = if (existing != null) {
                                track.copy(
                                    isLiked = existing.isLiked || track.isLiked,
                                    isReposted = existing.isReposted || track.isReposted,
                                    localPath = existing.localPath ?: track.localPath,
                                )
                            } else {
                                track
                            }
                        }
                        state.copy(
                            tracksById = mergedTracks,
                            artists = (state.artists + results.artists).distinctBy { it.id },
                            remoteSearchTrackIds = results.tracks.map { it.id },
                            remoteSearchArtists = results.artists,
                            remoteSearchPlaylists = results.playlists,
                            isSearching = false,
                            searchCompletedQuery = clean,
                            searchError = null,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    android.util.Log.e("SoundWave", "search failed: $clean", error)
                    val message = error.message ?: "сеть"
                    _uiState.update { state ->
                        if (state.searchQuery.trim() != clean) return@update state
                        state.copy(
                            isSearching = false,
                            searchCompletedQuery = null,
                            searchError = message,
                            snackbarMessage = "Поиск не удался: $message",
                        )
                    }
                }
        }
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
        _uiState.update { it.copy(librarySection = section) }
    }

    fun setLibrarySort(sort: LibrarySort) {
        _uiState.update { it.copy(librarySort = sort) }
    }

    fun openNowPlaying() {
        _uiState.update { it.copy(isNowPlayingOpen = true) }
    }

    fun closeNowPlaying() {
        _uiState.update { it.copy(isNowPlayingOpen = false, activeSheet = ActiveModalSheet.NONE) }
    }

    fun openSheet(sheet: ActiveModalSheet) {
        _uiState.update { it.copy(activeSheet = sheet) }
        if (sheet == ActiveModalSheet.COMMENTS) {
            loadComments(_uiState.value.currentTrackId)
        }
    }

    fun dismissSheet() {
        _uiState.update { it.copy(activeSheet = ActiveModalSheet.NONE) }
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
                    SleepTimerOption.OFF -> "Таймер сна выключен"
                    SleepTimerOption.END_OF_TRACK -> "Остановка после текущего трека"
                    else -> "Таймер сна: ${option.label}"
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
                        playbackJob?.cancel()
                        player.pause()
                        _uiState.update {
                            it.copy(
                                isPlaying = false,
                                positionMs = _playbackPositionMs.value,
                                audioLab = it.audioLab.copy(
                                    sleepTimer = SleepTimerOption.OFF,
                                    sleepTimerRemainingSec = null,
                                ),
                                snackbarMessage = "Таймер сна остановил воспроизведение",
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

    fun postTimedComment(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val current = _uiState.value
        val trackId = current.currentTrackId ?: return
        if (!current.tracksById.containsKey(trackId)) return
        val timestamp = _playbackPositionMs.value
        val tempId = "local_${System.currentTimeMillis()}"
        val optimistic = TimedComment(
            id = tempId,
            trackId = trackId,
            author = current.accountName ?: "ты",
            body = clean,
            timestampMs = timestamp,
            postedAgo = "сейчас",
            avatarColor = Color(0xFFFF5500),
        )
        _uiState.update { state ->
            val updatedList = (state.commentsByTrack[trackId].orEmpty() + optimistic)
                .sortedBy { it.timestampMs }
            val latestTrack = state.tracksById[trackId]
            state.copy(
                commentsByTrack = state.commentsByTrack + (trackId to updatedList),
                tracksById = if (latestTrack != null) {
                    state.tracksById + (trackId to latestTrack.copy(commentsCount = updatedList.size))
                } else {
                    state.tracksById
                },
            )
        }
        viewModelScope.launch {
            val saved = runCatching { repository.postComment(trackId, clean, timestamp) }.getOrNull()
            _uiState.update { state ->
                val existing = state.commentsByTrack[trackId].orEmpty()
                val latestTrack = state.tracksById[trackId]
                if (saved != null) {
                    val updated = existing.map { if (it.id == tempId) saved else it }
                        .sortedBy { it.timestampMs }
                    state.copy(
                        commentsByTrack = state.commentsByTrack + (trackId to updated),
                        tracksById = if (latestTrack != null) {
                            state.tracksById + (trackId to latestTrack.copy(commentsCount = updated.size))
                        } else {
                            state.tracksById
                        },
                    )
                } else {
                    val updated = existing.filterNot { it.id == tempId }
                    state.copy(
                        commentsByTrack = state.commentsByTrack + (trackId to updated),
                        tracksById = if (latestTrack != null) {
                            state.tracksById + (trackId to latestTrack.copy(commentsCount = updated.size))
                        } else {
                            state.tracksById
                        },
                        snackbarMessage = "Комментарий не отправлен — нужен вход в аккаунт",
                    )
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
                    .put("duration_ms", t.durationMs),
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
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private companion object {
        const val UI_PREFS = "sc_ui_prefs"
        const val KEY_RECENT_SEARCHES = "recent_searches"
        const val KEY_HISTORY_IDS = "history_track_ids"
        const val KEY_AUDIO_LAB = "audio_lab_config"
        const val KEY_SHUFFLE = "shuffle_enabled"
        const val KEY_REPEAT = "repeat_mode"
        const val KEY_AUTOPLAY = "autoplay_radio"
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
