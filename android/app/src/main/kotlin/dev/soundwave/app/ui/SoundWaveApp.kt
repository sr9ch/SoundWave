package dev.soundwave.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.soundwave.app.R
import dev.soundwave.app.SoundWaveApplication
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.ChartGenre
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileConnections
import dev.soundwave.app.ui.components.CreatePlaylistDialog
import dev.soundwave.app.ui.components.MiniPlayerBar
import dev.soundwave.app.ui.screens.ArtistScreen
import dev.soundwave.app.ui.screens.FeedActions
import dev.soundwave.app.ui.screens.FeedScreen
import dev.soundwave.app.ui.screens.HomeScreen
import dev.soundwave.app.ui.screens.LibraryScreen
import dev.soundwave.app.ui.screens.MyProfileScreen
import dev.soundwave.app.ui.screens.PlaylistScreen
import dev.soundwave.app.ui.screens.ProfileEditorDialog
import dev.soundwave.app.ui.screens.SearchScreen
import dev.soundwave.app.ui.sheets.AudioLabSheet
import dev.soundwave.app.ui.sheets.CommentsSheet
import dev.soundwave.app.ui.sheets.ExportBackupSheet
import dev.soundwave.app.ui.sheets.LocalSheetSnackbarHost
import dev.soundwave.app.ui.sheets.NowPlayingScreen
import dev.soundwave.app.ui.sheets.PairingLoginScreen
import dev.soundwave.app.ui.sheets.QueueSheet
import dev.soundwave.app.ui.sheets.SettingsScreen
import dev.soundwave.app.ui.sheets.TrackInfoSheet
import dev.soundwave.app.ui.state.ActiveModalSheet
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.PlayerSettings
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.state.SoundWaveViewModel
import dev.soundwave.app.ui.state.UI_PREFS
import dev.soundwave.app.ui.theme.AccentStrong
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.MotionTokens
import dev.soundwave.app.ui.theme.SoundWaveTheme
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.update.UpdateHost
import dev.soundwave.app.update.UpdateViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val KEY_LOGIN_DISMISSED = "login_prompt_dismissed"

private class LastValueHolder<T>(var value: T)

@Composable
fun SoundWaveApp(
    startWithLogin: Boolean = false,
    openNowPlayingSignal: Int = 0,
    onPlaybackStarted: () -> Unit = {},
) {
    val context = LocalContext.current
    val application = context.applicationContext as SoundWaveApplication
    val updates: UpdateViewModel = viewModel(
        factory = remember(application) { UpdateViewModel.Factory(application) },
    )
    val viewModel: SoundWaveViewModel = viewModel(
        viewModelStoreOwner = application,
        factory = remember(application) { SoundWaveViewModel.Factory(application) },
    )
    DisposableEffect(application, viewModel) {
        application.attachClient(viewModel)
        onDispose { application.detachClient(viewModel) }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SoundWaveTheme(state.appearance) {
        SoundWaveHost(state, viewModel, updates, startWithLogin, openNowPlayingSignal, onPlaybackStarted)
    }
}

@Composable
private fun SoundWaveHost(
    state: SoundWaveUiState,
    viewModel: SoundWaveViewModel,
    updates: UpdateViewModel,
    startWithLogin: Boolean,
    openNowPlayingSignal: Int,
    onPlaybackStarted: () -> Unit,
) {
    val context = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    val resources = LocalResources.current
    val onRestartForIcon = remember(viewModel, activity, context) {
        {
            viewModel.restartForIconChange { applied ->
                val component = dev.soundwave.app.ui.state.AppIconManager.component(context, applied)
                val restartIntent = runCatching { android.content.Intent.makeRestartActivityTask(component) }
                    .getOrNull()
                    ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
                if (restartIntent != null) {
                    restartIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    runCatching { (activity ?: context).startActivity(restartIntent) }
                }
                activity?.finishAffinity()
            }
        }
    }
    val includePreviews by remember(updates) {
        updates.state.map { it.includePreviews }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    // Collected as a State object (not delegated) so reading `.value` happens
    // strictly inside Draw/leaf scopes without recomposing the root app tree!
    val positionMsState = viewModel.playbackPositionMs.collectAsStateWithLifecycle()
    val positionMsProvider = remember(positionMsState) { { positionMsState.value } }

    val snackbarHostState = remember { SnackbarHostState() }
    var showLogin by rememberSaveable {
        val dismissedBefore = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOGIN_DISMISSED, false)
        mutableStateOf(
            startWithLogin || (!WebMutationClient.hasOfficialSessionHint() && !dismissedBefore),
        )
    }

    val lastNowPlayingSignal = remember { LastValueHolder(0) }
    val lastPlayingState = remember { LastValueHolder(false) }
    SideEffect {
        if (openNowPlayingSignal > lastNowPlayingSignal.value && state.currentTrackId != null) {
            lastNowPlayingSignal.value = openNowPlayingSignal
            viewModel.openNowPlaying()
        }
        if (state.isPlaying && !lastPlayingState.value) {
            onPlaybackStarted()
        }
        lastPlayingState.value = state.isPlaying
    }

    LaunchedEffect(state.snackbarMessage, state.snackbarTrackUrl, state.pendingIconRestart, resources) {
        val msg = state.snackbarMessage
        if (msg != null) {
            val url = state.snackbarTrackUrl
            val isIconRestart = url == null &&
                msg == dev.soundwave.app.ui.state.UiMessage(R.string.icon_restart_required) &&
                state.pendingIconRestart
            val result = snackbarHostState.showSnackbar(
                message = msg.resolve(resources),
                actionLabel = when {
                    url != null -> resources.getString(R.string.open_soundcloud)
                    isIconRestart -> resources.getString(R.string.restart_app)
                    else -> null
                },
                duration = if (url == null && !isIconRestart) SnackbarDuration.Short else SnackbarDuration.Long,
            )
            when {
                url != null && result == SnackbarResult.ActionPerformed -> context.openSoundCloudTrack(url, resources)
                isIconRestart && result == SnackbarResult.ActionPerformed -> onRestartForIcon()
            }
            viewModel.clearSnackbar()
        }
    }

    BackHandler(
        enabled = showLogin ||
            state.activeSheet != ActiveModalSheet.NONE ||
            state.isNowPlayingOpen ||
            state.selectedArtist != null ||
            state.selectedPlaylistId != null ||
            (state.activeTab == AppTab.LIBRARY && state.isLibrarySectionOpen) ||
            (state.activeTab == AppTab.SEARCH && state.searchQuery.isNotEmpty()),
    ) {
        when {
            showLogin -> {
                context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
                    putBoolean(KEY_LOGIN_DISMISSED, true)
                }
                showLogin = false
            }
            state.activeSheet != ActiveModalSheet.NONE -> viewModel.dismissSheet()
            state.isNowPlayingOpen -> viewModel.closeNowPlaying()
            state.selectedPlaylistId != null -> viewModel.closePlaylist()
            state.selectedArtist != null -> viewModel.closeArtist()
            state.activeTab == AppTab.LIBRARY -> viewModel.closeLibrarySection()
            state.activeTab == AppTab.SEARCH -> viewModel.setSearchQuery("")
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SoundWaveContent(
            state = state,
            modifier = if (showLogin) Modifier.clearAndSetSemantics { } else Modifier,
            positionMsProvider = positionMsProvider,
            snackbarHostState = snackbarHostState,
            onSelectTab = viewModel::selectTab,
            onPlayTrack = viewModel::playTrack,
            onPlayPlaylist = viewModel::playPlaylist,
            onTogglePlayPause = viewModel::togglePlayPause,
            onSkipNext = viewModel::skipNext,
            onSkipPrevious = viewModel::skipPrevious,
            onSeekFraction = viewModel::seekToFraction,
            onSeekMs = viewModel::seekTo,
            onToggleShuffle = viewModel::toggleShuffle,
            onCycleRepeat = viewModel::cycleRepeatMode,
            onToggleLike = viewModel::toggleLike,
            onToggleRepost = viewModel::toggleRepost,
            onQueueNext = viewModel::addToQueueNext,
            onQueueLast = viewModel::addToQueueLast,
            onStartStation = viewModel::startStation,
            onOpenTrackMenu = viewModel::openTrackInfo,
            onMoveQueueItem = viewModel::moveQueueItem,
            onRemoveQueueItem = viewModel::removeFromQueue,
            onClearQueue = viewModel::clearQueue,
            onToggleAutoplay = viewModel::toggleAutoplayRadio,
            onPlayerSettingsChange = viewModel::updatePlayerSettings,
            onAppearanceChange = viewModel::updateAppearance,
            onRestartForIcon = onRestartForIcon,
            onSelectFeedFilter = viewModel::setFeedFilter,
            onFeedPreview = viewModel::toggleFeedPreview,
            onDiscoverFollow = viewModel::toggleDiscoverFollow,
            onFeedComments = viewModel::openFeedComments,
            onSearchQueryChange = viewModel::setSearchQuery,
            onSubmitSearch = viewModel::submitSearch,
            onRemoveRecentSearch = viewModel::removeRecentSearch,
            onSelectSearchTab = viewModel::setSearchTab,
            onSelectLibrarySection = viewModel::setLibrarySection,
            onCloseLibrarySection = viewModel::closeLibrarySection,
            onSelectLibrarySort = viewModel::setLibrarySort,
            onOpenNowPlaying = viewModel::openNowPlaying,
            onCloseNowPlaying = viewModel::closeNowPlaying,
            onOpenSheet = viewModel::openSheet,
            onDismissSheet = viewModel::dismissSheet,
            onToggleEq = viewModel::toggleEqEnabled,
            onSelectEqPreset = viewModel::selectEqPreset,
            onUpdateEqBand = viewModel::updateEqBand,
            onUpdateSpeed = viewModel::updatePlaybackSpeed,
            onTogglePitchLock = viewModel::togglePitchLock,
            onToggleReplayGain = viewModel::toggleReplayGain,
            onUpdateCrossfade = viewModel::updateCrossfade,
            onSelectSleepTimer = viewModel::setSleepTimer,
            onEditCommentDraft = viewModel::editCommentDraft,
            onPostComment = viewModel::postTimedComment,
            exportJsonProvider = viewModel::exportLibraryJsonPreview,
            onRefreshHome = { viewModel.refreshCatalog(force = true) },
            onChartGenre = viewModel::selectChartGenre,
            onLoginClick = { showLogin = true },
            onLogout = viewModel::logout,
            onEditProfile = viewModel::openProfileEditor,
            onDismissProfileEditor = viewModel::dismissProfileEditor,
            onSaveProfile = viewModel::saveProfile,
            onClearSearch = viewModel::clearSearchHistory,
            onClearHistory = viewModel::clearListeningHistory,
            onResetPreferences = viewModel::resetPreferences,
            onOpenProfile = viewModel::openMyProfile,
            onRefreshProfile = viewModel::refreshProfile,
            onPlayProfile = viewModel::playProfile,
            loadProfileConnections = viewModel::profileConnections,
            onOpenProfileConnection = viewModel::openProfileConnection,
            onCheckUpdates = updates::checkManually,
            includePreviews = includePreviews,
            onTogglePreviews = updates::setIncludePreviews,
            onDownloadTrack = viewModel::downloadTrack,
            onDeleteDownload = viewModel::deleteDownload,
            onExportDownloads = viewModel::exportDownloads,
            onCreatePlaylist = viewModel::createPlaylist,
            onSaveTrack = viewModel::saveTrackAsPlaylist,
            onSaveQueueAsPlaylist = viewModel::saveQueueAsPlaylist,
            onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
            onOpenArtist = { id, name, handle -> viewModel.openArtist(id, name, handle) },
            onCloseArtist = viewModel::closeArtist,
            onToggleFollowArtist = viewModel::toggleFollowArtist,
            onToggleTrackArtistFollow = viewModel::toggleTrackArtistFollow,
            onOpenPlaylist = viewModel::openPlaylist,
            onClosePlaylist = viewModel::closePlaylist,
        )

        UpdateHost(updates, canShow = !showLogin && state.activeSheet == ActiveModalSheet.NONE && state.profileEditor == null)

        AnimatedVisibility(
            visible = showLogin,
            enter = slideInVertically(MotionTokens.drawerTween(MotionTokens.DURATION_PLAYER_ENTER_MS)) { it / 3 } +
                fadeIn(MotionTokens.easeOutTween(220)),
            exit = slideOutVertically(MotionTokens.drawerTween(MotionTokens.DURATION_PLAYER_EXIT_MS)) { it / 3 } +
                fadeOut(MotionTokens.easeOutTween(180)),
        ) {
            PairingLoginScreen(
                onMobileToken = { token ->
                    // The exiting screen can finish polling after the user chose to skip.
                    if (showLogin) {
                        viewModel.loginOfficial(token)
                        showLogin = false
                    }
                },
                onClose = {
                    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
                        putBoolean(KEY_LOGIN_DISMISSED, true)
                    }
                    showLogin = false
                },
            )
        }
    }
}

@Composable
fun SoundWaveContent(
    state: SoundWaveUiState,
    modifier: Modifier = Modifier,
    positionMsProvider: () -> Long = { state.positionMs },
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onSelectTab: (AppTab) -> Unit = {},
    onPlayTrack: (String, List<String>?) -> Unit = { _, _ -> },
    onPlayPlaylist: (String) -> Unit = {},
    onTogglePlayPause: () -> Unit = {},
    onSkipNext: () -> Unit = {},
    onSkipPrevious: () -> Unit = {},
    onSeekFraction: (Float) -> Unit = {},
    onSeekMs: (Long) -> Unit = {},
    onToggleShuffle: () -> Unit = {},
    onCycleRepeat: () -> Unit = {},
    onToggleLike: (String) -> Unit = {},
    onToggleRepost: (String) -> Unit = {},
    onQueueNext: (String) -> Unit = {},
    onQueueLast: (String) -> Unit = {},
    onStartStation: (String) -> Unit = {},
    onOpenTrackMenu: (String, Boolean) -> Unit = { _, _ -> },
    onMoveQueueItem: (String, String) -> Unit = { _, _ -> },
    onRemoveQueueItem: (String) -> Unit = {},
    onClearQueue: () -> Unit = {},
    onToggleAutoplay: () -> Unit = {},
    onPlayerSettingsChange: (PlayerSettings) -> Unit = {},
    onAppearanceChange: (AppearanceSettings) -> Unit = {},
    onRestartForIcon: () -> Unit = {},
    onSelectFeedFilter: (dev.soundwave.app.domain.FeedFilter) -> Unit = {},
    onFeedPreview: (String?) -> Unit = {},
    onDiscoverFollow: (String) -> Unit = {},
    onFeedComments: (String) -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onSubmitSearch: (String) -> Unit = {},
    onRemoveRecentSearch: (String) -> Unit = {},
    onSelectSearchTab: (dev.soundwave.app.domain.SearchTab) -> Unit = {},
    onCloseLibrarySection: () -> Unit = {},
    onSelectLibrarySection: (dev.soundwave.app.domain.LibrarySection) -> Unit = {},
    onSelectLibrarySort: (dev.soundwave.app.domain.LibrarySort) -> Unit = {},
    onOpenNowPlaying: () -> Unit = {},
    onCloseNowPlaying: () -> Unit = {},
    onOpenSheet: (ActiveModalSheet) -> Unit = {},
    onTrackInfo: (String) -> Unit = { onOpenTrackMenu(it, false) },
    onDismissSheet: () -> Unit = {},
    onToggleEq: () -> Unit = {},
    onSelectEqPreset: (dev.soundwave.app.domain.EqPreset) -> Unit = {},
    onUpdateEqBand: (Int, Float) -> Unit = { _, _ -> },
    onUpdateSpeed: (Float) -> Unit = {},
    onTogglePitchLock: () -> Unit = {},
    onToggleReplayGain: () -> Unit = {},
    onUpdateCrossfade: (Int) -> Unit = {},
    onSelectSleepTimer: (dev.soundwave.app.domain.SleepTimerOption) -> Unit = {},
    onEditCommentDraft: (String) -> Unit = {},
    onPostComment: (String) -> Unit = {},
    exportJsonProvider: () -> String = { "{}" },
    onRefreshHome: () -> Unit = {},
    onChartGenre: (ChartGenre?) -> Unit = {},
    onLoginClick: () -> Unit = {},
    onLogout: () -> Unit = {},
    onEditProfile: () -> Unit = {},
    onDismissProfileEditor: () -> Unit = {},
    onSaveProfile: (ProfileChange) -> Unit = {},
    onClearSearch: () -> Unit = {},
    onClearHistory: () -> Unit = {},
    onResetPreferences: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onRefreshProfile: () -> Unit = {},
    onPlayProfile: (Boolean) -> Unit = {},
    loadProfileConnections: suspend (ProfileConnections) -> List<ArtistSummary> = { emptyList() },
    onOpenProfileConnection: (ArtistSummary) -> Unit = {},
    onCheckUpdates: () -> Unit = {},
    includePreviews: Boolean = false,
    onTogglePreviews: (Boolean) -> Unit = {},
    onDownloadTrack: (String) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    onExportDownloads: () -> Unit = {},
    onCreatePlaylist: (String) -> Unit = {},
    onSaveTrack: (String, String) -> Unit = { _, _ -> },
    onSaveQueueAsPlaylist: (String) -> Unit = {},
    onAddTrackToPlaylist: (String, String) -> Unit = { _, _ -> },
    onOpenArtist: (String, String?, String?) -> Unit = { _, _, _ -> },
    onCloseArtist: () -> Unit = {},
    onToggleFollowArtist: () -> Unit = {},
    onToggleTrackArtistFollow: (String) -> Unit = {},
    onOpenPlaylist: (String) -> Unit = {},
    onClosePlaylist: () -> Unit = {},
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(BgCanvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        var creatingPlaylist by rememberSaveable { mutableStateOf(false) }
        val onCreateClick: () -> Unit = {
            if (state.accountName == null) onLoginClick() else creatingPlaylist = true
        }
        if (creatingPlaylist) {
            CreatePlaylistDialog(
                onDismiss = { creatingPlaylist = false },
                onCreate = { title ->
                    creatingPlaylist = false
                    onCreatePlaylist(title)
                },
            )
        }
        var showSettings by rememberSaveable(state.activeTab) { mutableStateOf(false) }
        val settingsContent: (@Composable (PaddingValues) -> Unit)? = if (!showSettings) null else { padding ->
            SettingsScreen(
                state = state,
                padding = padding,
                onClose = { showSettings = false },
                onLogin = { showSettings = false; onLoginClick() },
                onLogout = { showSettings = false; onLogout() },
                onEdit = onEditProfile,
                onToggleAutoplay = onToggleAutoplay,
                onSettingsChange = onPlayerSettingsChange,
                onAppearanceChange = onAppearanceChange,
                onRestartForIcon = onRestartForIcon,
                onAudioLab = { onOpenSheet(ActiveModalSheet.AUDIO_LAB) },
                onExport = onExportDownloads,
                onClearSearch = onClearSearch,
                onClearHistory = onClearHistory,
                onCheckUpdates = onCheckUpdates,
                includePreviews = includePreviews,
                onTogglePreviews = onTogglePreviews,
                onReset = onResetPreferences,
            )
        }
        state.profileEditor?.let { editor ->
            ProfileEditorDialog(editor, onEditProfile, onDismissProfileEditor, onSaveProfile,
                bannerUrl = state.accountProfile?.takeIf { it.id == editor.profile?.artist?.id }?.bannerUrl)
        }
        val feedActions = FeedActions(
            selectFilter = onSelectFeedFilter, refresh = onRefreshHome, login = onLoginClick,
            play = onPlayTrack, togglePlay = onTogglePlayPause, preview = onFeedPreview,
            like = onToggleLike, menu = onOpenTrackMenu,
            comments = onFeedComments, add = onAddTrackToPlaylist,
            openArtist = onOpenArtist, follow = onDiscoverFollow,
        )
        val miniPlayer: @Composable (Modifier) -> Unit = { barModifier ->
            state.currentTrack?.let { track ->
                MiniPlayerBar(
                    track = track,
                    isPlaying = state.isPlaying,
                    positionMsProvider = positionMsProvider,
                    onExpand = onOpenNowPlaying,
                    onTogglePlayPause = onTogglePlayPause,
                    onToggleLike = { onToggleLike(track.id) },
                    isFollowingArtist = state.currentTrackFollowTarget?.isFollowing,
                    onToggleArtistFollow = { onToggleTrackArtistFollow(track.id) },
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    modifier = barModifier,
                )
            }
        }
        val isExpandedWidth = maxWidth >= 600.dp
        val isPlayerOverlayVisible = state.isNowPlayingOpen && state.currentTrack != null
        val activePlaylist = state.selectedPlaylistId?.let(state::findPlaylist)
        val isDetailOverlayVisible = state.selectedArtist != null || activePlaylist != null
        // A refresh or a late search result can remove the open playlist.
        if (state.selectedPlaylistId != null && activePlaylist == null) {
            LaunchedEffect(state.selectedPlaylistId) { onClosePlaylist() }
        }
        val focusManager = LocalFocusManager.current
        LaunchedEffect(isDetailOverlayVisible, isPlayerOverlayVisible) {
            if (isDetailOverlayVisible || isPlayerOverlayVisible) focusManager.clearFocus()
        }
        val backdropScaleState = animateFloatAsState(
            targetValue = if (isPlayerOverlayVisible) 0.94f else 1f,
            animationSpec = MotionTokens.drawerTween(MotionTokens.DURATION_PLAYER_ENTER_MS),
            label = "backdrop_scale",
        )
        // Draw a scrim directly instead of setting graphicsLayer.alpha < 1f on the
        // entire Scaffold tree, avoiding a full-screen offscreen FBO allocation per frame!
        val backdropScrimState = animateFloatAsState(
            targetValue = when {
                isPlayerOverlayVisible -> 0.40f
                isDetailOverlayVisible -> 0.22f
                else -> 0f
            },
            animationSpec = MotionTokens.easeOutTween(MotionTokens.DURATION_OVERLAY_ENTER_MS),
            label = "backdrop_scrim",
        )
        val backdropShiftState = animateFloatAsState(
            targetValue = if (isDetailOverlayVisible) -56f else 0f,
            animationSpec = MotionTokens.drawerTween(MotionTokens.DURATION_OVERLAY_ENTER_MS),
            label = "backdrop_shift",
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isPlayerOverlayVisible || isDetailOverlayVisible) Modifier.clearAndSetSemantics { } else Modifier)
                .graphicsLayer {
                    val s = backdropScaleState.value
                    scaleX = s
                    scaleY = s
                    translationX = backdropShiftState.value
                }
                .drawWithContent {
                    drawContent()
                    val scrim = backdropScrimState.value
                    if (scrim > 0.005f) {
                        drawRect(Color.Black.copy(alpha = scrim))
                    }
                },
        ) {
        if (isExpandedWidth) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = BgCanvas,
                    contentColor = TextPrimary,
                    modifier = Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding()
                        .verticalScroll(rememberScrollState()),
                ) {
                    AppTab.entries.forEach { tab ->
                        if (tab == AppTab.SEARCH) CreateAction(onCreateClick)
                        val selected = state.activeTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { onSelectTab(tab) },
                            icon = { Icon(tabIcon(tab, selected), contentDescription = null) },
                            label = { Text(stringResource(tab.labelRes)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = TextPrimary,
                                selectedTextColor = TextPrimary,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = TextMuted,
                                unselectedTextColor = TextMuted,
                            ),
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Scaffold(
                        containerColor = BgCanvas,
                    ) { innerPadding ->
                        ActiveTabContent(
                            state = state,
                            feedActions = feedActions,
                            contentPadding = PaddingValues(
                                top = innerPadding.calculateTopPadding(),
                                bottom = innerPadding.calculateBottomPadding() + if (state.currentTrack != null) 80.dp else 0.dp,
                            ),
                            onPlayTrack = onPlayTrack,
                            onPlayPlaylist = onPlayPlaylist,
                            onToggleLike = onToggleLike,
                            onTrackInfo = onTrackInfo,
                            onOpenSheet = onOpenSheet,
                            onRefreshHome = onRefreshHome,
                            onChartGenre = onChartGenre,
                            onSearchQueryChange = onSearchQueryChange,
                            onSubmitSearch = onSubmitSearch,
                            onRemoveRecentSearch = onRemoveRecentSearch,
                            onSelectSearchTab = onSelectSearchTab,
                            onSelectLibrarySection = onSelectLibrarySection,
                            onCloseLibrarySection = onCloseLibrarySection,
                            onSelectTab = onSelectTab,
                            onSelectLibrarySort = onSelectLibrarySort,
                            onSelectArtistFromLibrary = { id -> onOpenArtist(id, null, null) },
                            onExportDownloads = onExportDownloads,
                            onCreatePlaylist = onCreatePlaylist,
                            onLoginClick = onLoginClick,
                            onOpenSettings = { showSettings = true },
                            onOpenProfile = onOpenProfile,
                            settingsContent = settingsContent,
                            onOpenArtist = onOpenArtist,
                            onOpenPlaylist = onOpenPlaylist,
                        )
                    }
                    miniPlayer(
                        Modifier.align(Alignment.BottomEnd).navigationBarsPadding().widthIn(max = 444.dp),
                    )
                }
            }
        } else {
            Scaffold(
                containerColor = BgCanvas,
                bottomBar = {
                    Column(modifier = Modifier.background(BgCanvas)) {
                        AnimatedVisibility(
                            visible = state.currentTrack != null,
                            enter = slideInVertically(MotionTokens.easeOutTween(220)) { it / 2 } +
                                fadeIn(MotionTokens.easeOutTween(180)),
                            exit = slideOutVertically(MotionTokens.easeOutTween(180)) { it / 2 } +
                                fadeOut(MotionTokens.easeOutTween(140)),
                        ) {
                            miniPlayer(Modifier)
                        }
                        if (state.currentTrack == null) {
                            HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                        }
                        SoundWaveNavigation(state.activeTab, onSelectTab, onCreateClick)
                    }
                },
            ) { innerPadding ->
                ActiveTabContent(
                    state = state,
                    feedActions = feedActions,
                    contentPadding = innerPadding,
                    onPlayTrack = onPlayTrack,
                    onPlayPlaylist = onPlayPlaylist,
                    onToggleLike = onToggleLike,
                    onTrackInfo = onTrackInfo,
                    onOpenSheet = onOpenSheet,
                    onRefreshHome = onRefreshHome,
                    onChartGenre = onChartGenre,
                    onSearchQueryChange = onSearchQueryChange,
                    onSubmitSearch = onSubmitSearch,
                    onRemoveRecentSearch = onRemoveRecentSearch,
                    onSelectSearchTab = onSelectSearchTab,
                    onSelectLibrarySection = onSelectLibrarySection,
                    onCloseLibrarySection = onCloseLibrarySection,
                    onSelectTab = onSelectTab,
                    onSelectLibrarySort = onSelectLibrarySort,
                    onSelectArtistFromLibrary = { id -> onOpenArtist(id, null, null) },
                    onExportDownloads = onExportDownloads,
                    onCreatePlaylist = onCreatePlaylist,
                    onLoginClick = onLoginClick,
                    onOpenSettings = { showSettings = true },
                    onOpenProfile = onOpenProfile,
                    settingsContent = settingsContent,
                    onOpenArtist = onOpenArtist,
                    onOpenPlaylist = onOpenPlaylist,
                )
            }
        }
        }

        val startedTrack = state.startedTrack

        // Keep last visible Artist / Playlist during exit animation using a non-snapshot holder
        // so composition never writes to MutableState.
        val lastArtistHolder = remember(state.accountId, state.accountName != null) { LastValueHolder(state.selectedArtist to state.isOwnProfile) }
        if (state.selectedArtist != null) lastArtistHolder.value = state.selectedArtist to state.isOwnProfile
        AnimatedVisibility(
            visible = state.selectedArtist != null,
            modifier = if (activePlaylist != null || isPlayerOverlayVisible) Modifier.clearAndSetSemantics { } else Modifier,
            enter = slideInHorizontally(MotionTokens.drawerTween(MotionTokens.DURATION_OVERLAY_ENTER_MS)) { it } +
                fadeIn(MotionTokens.easeOutTween(220)),
            exit = slideOutHorizontally(MotionTokens.drawerTween(MotionTokens.DURATION_OVERLAY_EXIT_MS)) { it } +
                fadeOut(MotionTokens.easeOutTween(180)),
        ) {
            val (shownArtist, ownProfile) = lastArtistHolder.value
            shownArtist?.let { artist ->
                if (ownProfile) {
                    Column(Modifier.fillMaxSize().background(SurfaceBase).navigationBarsPadding()) {
                        MyProfileScreen(
                            modifier = Modifier.weight(1f),
                            artist = artist,
                            state = state,
                            onBack = onCloseArtist,
                            onRefresh = onRefreshProfile,
                            onEdit = onEditProfile,
                            loadConnections = loadProfileConnections,
                            onOpenConnection = onOpenProfileConnection,
                            onPlayProfile = onPlayProfile,
                            onTogglePlayPause = onTogglePlayPause,
                            onPlayTrack = onPlayTrack,
                            onOpenPlaylist = onOpenPlaylist,
                            onTrackInfo = onTrackInfo,
                        )
                        miniPlayer(Modifier)
                        SoundWaveNavigation(state.activeTab, { tab -> onCloseArtist(); onSelectTab(tab) }, onCreateClick)
                    }
                    return@let
                }
                val controlsCurrent = startedTrack != null &&
                    (startedTrack.artistId == artist.id || state.artistTracks.any { it.id == startedTrack.id })
                Column(Modifier.fillMaxSize().background(BgCanvas).navigationBarsPadding()) {
                    ArtistScreen(
                        likedBy = state::likedBy,
                        modifier = Modifier.weight(1f),
                        artist = artist,
                        tracks = state.artistTracks.map { state.tracksById[it.id] ?: it },
                        playlists = state.artistPlaylists,
                        isLoading = state.isArtistLoading,
                        currentTrackId = state.currentTrackId,
                        isPlaying = state.isPlaying,
                        onBack = onCloseArtist,
                        onToggleFollow = onToggleFollowArtist,
                        onPlayTrack = onPlayTrack,
                        onToggleArtistPlayback = onTogglePlayPause.takeIf { controlsCurrent },
                        onPlayPlaylist = onPlayPlaylist,
                        onOpenPlaylist = onOpenPlaylist,
                        onToggleLike = onToggleLike,
                        onTrackInfo = onTrackInfo,
                    )
                    miniPlayer(Modifier)
                }
            }
        }

        val lastPlaylistHolder = remember(state.accountId, state.accountName != null) { LastValueHolder(activePlaylist) }
        if (activePlaylist != null) lastPlaylistHolder.value = activePlaylist
        AnimatedVisibility(
            visible = activePlaylist != null,
            modifier = if (isPlayerOverlayVisible) Modifier.clearAndSetSemantics { } else Modifier,
            enter = slideInHorizontally(MotionTokens.drawerTween(MotionTokens.DURATION_OVERLAY_ENTER_MS)) { it } +
                fadeIn(MotionTokens.easeOutTween(220)),
            exit = slideOutHorizontally(MotionTokens.drawerTween(MotionTokens.DURATION_OVERLAY_EXIT_MS)) { it } +
                fadeOut(MotionTokens.easeOutTween(180)),
        ) {
            lastPlaylistHolder.value?.let { playlist ->
                val controlsCurrent = startedTrack != null && playlist.tracks.any { it.id == startedTrack.id }
                Column(Modifier.fillMaxSize().background(BgCanvas).navigationBarsPadding()) {
                    PlaylistScreen(
                        likedBy = state::likedBy,
                        modifier = Modifier.weight(1f),
                        playlist = playlist.copy(tracks = playlist.tracks.map { state.tracksById[it.id] ?: it }),
                        currentTrackId = state.currentTrackId,
                        isPlaying = state.isPlaying,
                        onBack = onClosePlaylist,
                        onPlayAll = { onPlayPlaylist(playlist.id) },
                        onTogglePlaylistPlayback = onTogglePlayPause.takeIf { controlsCurrent },
                        onPlayTrack = onPlayTrack,
                        onToggleLike = onToggleLike,
                        onTrackInfo = onTrackInfo,
                        isLoading = state.isPlaylistLoading,
                    )
                    miniPlayer(Modifier)
                }
            }
        }

        // Full-Screen Immersive Now Playing Overlay
        AnimatedVisibility(
            visible = isPlayerOverlayVisible,
            enter = slideInVertically(MotionTokens.drawerTween(MotionTokens.DURATION_PLAYER_ENTER_MS)) { it } +
                fadeIn(MotionTokens.easeOutTween(160)),
            exit = slideOutVertically(MotionTokens.drawerTween(MotionTokens.DURATION_PLAYER_EXIT_MS)) { it } +
                fadeOut(MotionTokens.easeOutTween(130)),
        ) {
            NowPlayingScreen(
                state = state,
                positionMsProvider = positionMsProvider,
                onCollapse = onCloseNowPlaying,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
                onSeekFraction = onSeekFraction,
                onToggleShuffle = onToggleShuffle,
                onCycleRepeat = onCycleRepeat,
                onToggleLike = { state.currentTrackId?.let(onToggleLike) },
                onOpenSheet = onOpenSheet,
                onDownload = { state.currentTrackId?.let(onDownloadTrack) },
                onOpenArtist = { id, name, handle ->
                    if (activePlaylist != null) onClosePlaylist()
                    onOpenArtist(id, name, handle)
                },
            )
        }

        val infoTrack = state.tracksById[state.trackInfoId ?: state.currentTrackId]
        val commentTrack = state.tracksById[state.commentsTrackId]
        if ((state.activeSheet == ActiveModalSheet.COMMENTS && commentTrack == null) ||
            (state.activeSheet == ActiveModalSheet.TRACK_INFO && infoTrack == null)) {
            LaunchedEffect(state.activeSheet) { onDismissSheet() }
        } else {
            val sheetSnackbar: @Composable () -> Unit = { SoundWaveSnackbarHost(snackbarHostState) }
            CompositionLocalProvider(LocalSheetSnackbarHost provides sheetSnackbar) {
                when (state.activeSheet) {
                    ActiveModalSheet.AUDIO_LAB -> AudioLabSheet(
                        config = state.audioLab,
                        onDismiss = onDismissSheet,
                        onToggleEq = onToggleEq,
                        onSelectPreset = onSelectEqPreset,
                        onUpdateBand = onUpdateEqBand,
                        onUpdateSpeed = onUpdateSpeed,
                        onTogglePitchLock = onTogglePitchLock,
                        onToggleReplayGain = onToggleReplayGain,
                        onUpdateCrossfade = onUpdateCrossfade,
                        onSelectSleepTimer = onSelectSleepTimer,
                    )

                    ActiveModalSheet.QUEUE -> QueueSheet(
                        state = state,
                        onToggleShuffle = onToggleShuffle,
                        onCycleRepeat = onCycleRepeat,
                        onTrackInfo = onTrackInfo,
                        onTogglePlayback = onTogglePlayPause,
                        onDismiss = onDismissSheet,
                        onPlayFromQueue = { id -> onPlayTrack(id, null) },
                        onMoveItem = onMoveQueueItem,
                        onRemoveItem = onRemoveQueueItem,
                        onClearQueue = onClearQueue,
                        onToggleAutoplay = onToggleAutoplay,
                        onSaveQueueAsPlaylist = onSaveQueueAsPlaylist,
                    )

                    ActiveModalSheet.COMMENTS -> commentTrack?.let { track ->
                        key(track.id) {
                            val current = track.id == state.currentTrackId
                            CommentsSheet(
                                comments = state.currentComments,
                                draft = state.commentDrafts[track.id].orEmpty(),
                                sending = track.id in state.sendingComments,
                                onEditDraft = onEditCommentDraft,
                                total = track.commentsCount,
                                loaded = track.id in state.commentsByTrack,
                                failed = track.id in state.failedCommentLoads,
                                onRetry = {
                                    if (state.feedCommentsId != null) onFeedComments(track.id)
                                    else onOpenSheet(ActiveModalSheet.COMMENTS)
                                },
                                durationMs = if (track.isAvailable) track.durationMs else 0L,
                                positionMsProvider = { if (current) positionMsProvider() else 0L },
                                onDismiss = onDismissSheet,
                                onSeekToComment = { time ->
                                    if (!current) onPlayTrack(track.id, null)
                                    onSeekMs(time)
                                },
                                onPostComment = onPostComment,
                            )
                        }
                    }

                    ActiveModalSheet.TRACK_INFO -> infoTrack?.let { track ->
                        key(track.id) {
                            TrackInfoSheet(
                                track = track,
                                previewQueue = state.currentTrack?.isPreview == true,
                                signedIn = state.accountId != null || state.accountName != null,
                                likedBy = state.likedBy(track.id),
                                filter = state.feedFilter.takeIf { state.showFeedFilters },
                                onFilter = onSelectFeedFilter,
                                onArtist = { id ->
                                    onDismissSheet()
                                    if (state.isNowPlayingOpen) onCloseNowPlaying()
                                    if (activePlaylist != null) onClosePlaylist()
                                    onOpenArtist(id, track.artist, track.artistHandle)
                                },
                                onComments = { onFeedComments(track.id) },
                                onRepost = { onToggleRepost(track.id) },
                                onLike = { onToggleLike(track.id) },
                                onQueueNext = { onQueueNext(track.id) },
                                onQueueLast = { onQueueLast(track.id) },
                                onStation = { onStartStation(track.id) },
                                onSaveTrack = { name ->
                                    onSaveTrack(name, track.id)
                                    onDismissSheet()
                                },
                                isDownloading = track.id in state.downloadingTrackIds,
                                onDismiss = onDismissSheet,
                                onDownload = { onDownloadTrack(track.id) },
                                onDeleteDownload = {
                                    onDeleteDownload(track.id)
                                    onDismissSheet()
                                },
                                playlists = state.playlists.filter { it.canEdit && !it.isStation && !it.isPersonalized },
                                onAddToPlaylist = { playlistId ->
                                    onAddTrackToPlaylist(playlistId, track.id)
                                    onDismissSheet()
                                },
                            )
                        }
                    }

                    ActiveModalSheet.EXPORT_BACKUP -> {
                        val backupJson = remember(state.tracksById, state.localLikeIds, state.playlists, state.downloads) {
                            exportJsonProvider()
                        }
                        ExportBackupSheet(
                            jsonPreview = backupJson,
                            onDismiss = onDismissSheet,
                        )
                    }

                    ActiveModalSheet.NONE -> Unit
                }
            }
        }

        if (state.activeSheet == ActiveModalSheet.NONE) {
            // Keep feedback above full-screen player and profile overlays, too.
            val bottomGap = when {
                isPlayerOverlayVisible -> if (isExpandedWidth) 64.dp else 150.dp
                state.isOwnProfile && activePlaylist == null -> if (state.currentTrack != null) 130.dp else 56.dp
                isDetailOverlayVisible || isExpandedWidth -> if (state.currentTrack != null) 74.dp else 12.dp
                state.currentTrack != null -> 130.dp
                else -> 56.dp
            }
            SoundWaveSnackbarHost(
                hostState = snackbarHostState,
                modifier = if (state.activeTab == AppTab.FEED && !isPlayerOverlayVisible && !isDetailOverlayVisible) {
                    // Leave the entire right-hand action column reachable while a message is shown.
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 60.dp, end = 60.dp)
                } else {
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = bottomGap)
                },
            )
        }
    }
}

@Composable
private fun SoundWaveSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        Snackbar(
            snackbarData = data,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary,
            actionColor = AccentStrong,
        )
    }
}

@Composable
private fun ActiveTabContent(
    state: SoundWaveUiState,
    feedActions: FeedActions,
    contentPadding: PaddingValues,
    onPlayTrack: (String, List<String>?) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onToggleLike: (String) -> Unit,
    onTrackInfo: (String) -> Unit,
    onOpenSheet: (ActiveModalSheet) -> Unit,
    onSelectTab: (AppTab) -> Unit,
    onRefreshHome: () -> Unit,
    onChartGenre: (ChartGenre?) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onSelectSearchTab: (dev.soundwave.app.domain.SearchTab) -> Unit,
    onCloseLibrarySection: () -> Unit = {},
    onSelectLibrarySection: (dev.soundwave.app.domain.LibrarySection) -> Unit,
    onSelectLibrarySort: (dev.soundwave.app.domain.LibrarySort) -> Unit,
    onSelectArtistFromLibrary: (String) -> Unit,
    onExportDownloads: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onLoginClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProfile: () -> Unit,
    settingsContent: (@Composable (PaddingValues) -> Unit)?,
    onOpenArtist: (String, String?, String?) -> Unit,
    onOpenPlaylist: (String) -> Unit,
) {
    val tabState = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = state.activeTab,
        transitionSpec = {
            val forward = targetState.ordinal >= initialState.ordinal
            val enter = slideInHorizontally(MotionTokens.easeOutTween(MotionTokens.DURATION_TAB_MS)) {
                if (forward) it / 10 else -it / 10
            } + fadeIn(MotionTokens.easeOutTween(MotionTokens.DURATION_TAB_MS))
            val exit = fadeOut(MotionTokens.easeOutTween(MotionTokens.DURATION_FAST_MS))
            enter togetherWith exit
        },
        label = "tab_transition",
    ) { tab ->
        if (tab == AppTab.LIBRARY && settingsContent != null) {
            settingsContent(contentPadding)
            return@AnimatedContent
        }
        tabState.SaveableStateProvider(tab) {
            when (tab) {
                AppTab.HOME -> HomeScreen(
                    state = state,
                    contentPadding = contentPadding,
                    onPlayTrack = onPlayTrack,
                    onPlayPlaylist = onPlayPlaylist,
                    onTrackInfo = onTrackInfo,
                    onOpenAudioLab = { onOpenSheet(ActiveModalSheet.AUDIO_LAB) },
                    onRefresh = onRefreshHome,
                    onChartGenre = onChartGenre,
                    onOpenProfile = if (state.accountName == null) onLoginClick else onOpenProfile,
                    onOpenQueue = { onOpenSheet(ActiveModalSheet.QUEUE) },
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenLikes = {
                        onSelectTab(AppTab.LIBRARY)
                        onSelectLibrarySection(dev.soundwave.app.domain.LibrarySection.LIKED)
                    },
                )

                AppTab.FEED -> FeedScreen(state, contentPadding, feedActions)

                AppTab.SEARCH -> SearchScreen(
                    state = state,
                    contentPadding = contentPadding,
                    onQueryChange = onSearchQueryChange,
                    onSubmitSearch = onSubmitSearch,
                    onRemoveRecent = onRemoveRecentSearch,
                    onSelectSearchTab = onSelectSearchTab,
                    onPlayTrack = onPlayTrack,
                    onPlayPlaylist = onPlayPlaylist,
                    onToggleLike = onToggleLike,
                    onTrackInfo = onTrackInfo,
                    onOpenArtist = { id -> onOpenArtist(id, null, null) },
                    onOpenPlaylist = onOpenPlaylist,
                )

                AppTab.LIBRARY -> LibraryScreen(
                    state = state,
                    contentPadding = contentPadding,
                    onSelectSection = onSelectLibrarySection,
                    onRefresh = onRefreshHome,
                    onCloseSection = onCloseLibrarySection,
                    onSelectSort = onSelectLibrarySort,
                    onPlayTrack = onPlayTrack,
                    onPlayPlaylist = onPlayPlaylist,
                    onOpenPlaylist = onOpenPlaylist,
                    onSelectArtist = onSelectArtistFromLibrary,
                    onToggleLike = onToggleLike,
                    onTrackInfo = onTrackInfo,
                    onOpenExportBackup = { onOpenSheet(ActiveModalSheet.EXPORT_BACKUP) },
                    onOpenSettings = onOpenSettings,
                    onExportDownloads = onExportDownloads,
                    onCreatePlaylist = onCreatePlaylist,
                    onLoginClick = onLoginClick,
                    onOpenProfile = onOpenProfile,
                )
            }
        }
    }
}

internal fun tabIcon(tab: AppTab, selected: Boolean): ImageVector = when (tab) {
    AppTab.HOME -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
    AppTab.FEED -> if (selected) Icons.Rounded.DynamicFeed else Icons.Outlined.DynamicFeed
    AppTab.SEARCH -> if (selected) Icons.Rounded.Search else Icons.Outlined.Search
    AppTab.LIBRARY -> if (selected) Icons.Rounded.LibraryMusic else Icons.Outlined.LibraryMusic
}

// =========================================================================
// Compose Previews for Visual Verification (`android preview render`)
// =========================================================================

private fun samplePreviewState(
    tab: AppTab = AppTab.HOME,
    nowPlaying: Boolean = false,
): SoundWaveUiState = kotlinx.coroutines.runBlocking {
    val repo = dev.soundwave.app.data.DemoCatalogRepository()
    val tracks = repo.getAllTracks()
    SoundWaveUiState(
        activeTab = tab,
        tracksById = tracks.associateBy { it.id },
        homeFeed = repo.getHomeFeed(),
        feedItems = repo.getFollowingFeed(),
        playlists = repo.getPlaylists(),
        artists = repo.getArtists(),
        genres = repo.getGenreTiles(),
        commentsByTrack = tracks.associate { it.id to repo.getCommentsForTrack(it.id) },
        currentTrackId = tracks.firstOrNull()?.id,
        positionMs = 69_000L,
        isPlaying = true,
        isNowPlayingOpen = nowPlaying,
    )
}

@Preview(name = "Home_Phone", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0D0D0F)
@Composable
fun PreviewHomePhone() {
    SoundWaveTheme {
        SoundWaveContent(state = samplePreviewState(AppTab.HOME))
    }
}

@Preview(name = "Feed_Phone", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0D0D0F)
@Composable
fun PreviewFeedPhone() {
    SoundWaveTheme {
        SoundWaveContent(state = samplePreviewState(AppTab.FEED))
    }
}

@Preview(name = "Search_Phone", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0D0D0F)
@Composable
fun PreviewSearchPhone() {
    SoundWaveTheme {
        SoundWaveContent(state = samplePreviewState(AppTab.SEARCH))
    }
}

@Preview(name = "Library_Phone", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0D0D0F)
@Composable
fun PreviewLibraryPhone() {
    SoundWaveTheme {
        SoundWaveContent(state = samplePreviewState(AppTab.LIBRARY))
    }
}

@Preview(name = "NowPlaying_Phone", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0D0D0F)
@Composable
fun PreviewNowPlayingPhone() {
    SoundWaveTheme {
        SoundWaveContent(state = samplePreviewState(AppTab.HOME, nowPlaying = true))
    }
}

@Preview(name = "Home_Tablet", widthDp = 840, heightDp = 640, showBackground = true, backgroundColor = 0xFF0D0D0F)
@Composable
fun PreviewHomeTablet() {
    SoundWaveTheme {
        SoundWaveContent(state = samplePreviewState(AppTab.HOME))
    }
}
