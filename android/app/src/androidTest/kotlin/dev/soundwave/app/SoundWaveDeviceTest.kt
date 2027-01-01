package dev.soundwave.app

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.data.DeviceFavorites
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.StreamUnavailableException
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.domain.CatalogRepository
import dev.soundwave.app.domain.EditableProfile
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileConnections
import dev.soundwave.app.domain.ProfileFields
import dev.soundwave.app.domain.ProfilePosts
import dev.soundwave.app.domain.RepeatMode
import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.ui.SoundWaveContent
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.ActiveModalSheet
import dev.soundwave.app.ui.state.AppIcon
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.ThemeMode
import dev.soundwave.app.ui.state.AppThemeFamily
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.SoundWaveViewModel
import dev.soundwave.app.ui.state.UiMessage
import dev.soundwave.app.ui.theme.SoundWaveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Compose surfaces and ViewModel, with no live account, player, media files or network. */
@RunWith(AndroidJUnit4::class)
class SoundWaveDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val catalog = DeviceCatalog()
    private lateinit var model: SoundWaveViewModel
    private val queued = mutableListOf<String>()
    private val seekFractions = mutableListOf<Float>()
    private val state get() = model.uiState.value

    @Before
    fun renderClient() {
        compose.setContent {
            val vm = viewModel<SoundWaveViewModel> {
                SoundWaveViewModel(repository = catalog, favorites = catalog, playExcerpt = { kotlinx.coroutines.awaitCancellation() })
            }
            model = vm
            val ui by vm.uiState.collectAsState()
            SoundWaveTheme(ui.appearance) {
                SoundWaveContent(
                    state = ui,
                    onSelectTab = vm::selectTab,
                    onPlayTrack = vm::playTrack,
                    onTogglePlayPause = vm::togglePlayPause,
                    onSkipNext = vm::skipNext,
                    onSkipPrevious = vm::skipPrevious,
                    onToggleShuffle = vm::toggleShuffle,
                    onCycleRepeat = vm::cycleRepeatMode,
                    onToggleAutoplay = vm::toggleAutoplayRadio,
                    onPlayerSettingsChange = vm::updatePlayerSettings,
                    onAppearanceChange = vm::updateAppearance,
                    onSeekFraction = { fraction ->
                        seekFractions.add(fraction)
                        vm.seekToFraction(fraction)
                    },
                    onSeekMs = vm::seekTo,
                    onToggleLike = vm::toggleLike,
                    onToggleRepost = vm::toggleRepost,
                    onOpenTrackMenu = vm::openTrackInfo,
                    onQueueLast = vm::addToQueueLast,
                    onStartStation = vm::startStation,
                    onSaveTrack = vm::saveTrackAsPlaylist,
                    onQueueNext = { id ->
                        queued.add(id)
                        vm.addToQueueNext(id)
                    },
                    onSelectFeedFilter = vm::setFeedFilter,
                    onFeedPreview = vm::toggleFeedPreview,
                    onDiscoverFollow = vm::toggleDiscoverFollow,
                    onFeedComments = vm::openFeedComments,
                    onOpenProfile = vm::openMyProfile,
                    onLogout = vm::logout,
                    onEditProfile = vm::openProfileEditor,
                    onDismissProfileEditor = vm::dismissProfileEditor,
                    onSaveProfile = vm::saveProfile,
                    onResetPreferences = vm::resetPreferences,
                    onClearSearch = vm::clearSearchHistory,
                    onClearHistory = vm::clearListeningHistory,
                    onRefreshProfile = vm::refreshProfile,
                    onPlayProfile = vm::playProfile,
                    loadProfileConnections = vm::profileConnections,
                    onOpenProfileConnection = vm::openProfileConnection,
                    onOpenPlaylist = vm::openPlaylist,
                    onRefreshHome = { vm.refreshCatalog() },
                    onOpenArtist = vm::openArtist,
                    onCloseArtist = vm::closeArtist,
                    onClosePlaylist = vm::closePlaylist,
                    onToggleFollowArtist = vm::toggleFollowArtist,
                    onToggleTrackArtistFollow = vm::toggleTrackArtistFollow,
                    onOpenNowPlaying = vm::openNowPlaying,
                    onCloseNowPlaying = vm::closeNowPlaying,
                    onOpenSheet = vm::openSheet,
                    onTrackInfo = vm::openTrackInfo,
                    onMoveQueueItem = vm::moveQueueItem,
                    onRemoveQueueItem = vm::removeFromQueue,
                    onClearQueue = vm::clearQueue,
                    onDeleteDownload = vm::deleteDownload,
                    onDismissSheet = vm::dismissSheet,
                    onEditCommentDraft = vm::editCommentDraft,
                    onPostComment = vm::postTimedComment,
                    onSelectLibrarySection = vm::setLibrarySection,
                    onCloseLibrarySection = vm::closeLibrarySection,
                    onCreatePlaylist = vm::createPlaylist,
                    onSaveQueueAsPlaylist = vm::saveQueueAsPlaylist,
                    onAddTrackToPlaylist = vm::addTrackToPlaylist,
                    onDownloadTrack = vm::downloadTrack,
                    onExportDownloads = vm::exportDownloads,
                    exportJsonProvider = vm::exportLibraryJsonPreview,
                )
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            state.accountName == "demo" && state.currentTrackId == "t1" &&
                state.playlists.isNotEmpty() && state.feedItems.isNotEmpty() && !state.isRefreshing
        }
    }

    private fun tapText(text: String) = compose.onNodeWithText(text).performClick()
    private fun miniPlayer() = compose.onNodeWithTag("mini_player").assertIsDisplayed()
    private fun tapIcon(label: String) {
        val button = if (state.activeTab == AppTab.FEED) {
            // Scrolling a short viewport may compose another card with the same actions.
            compose.onAllNodesWithContentDescription(label)[0]
        } else compose.onNodeWithContentDescription(label)
        // The landscape feed can be shorter than its controls. Bring the real touch target into view.
        if (!button.isDisplayed()) button.performScrollTo()
        button.assertIsDisplayed().performClick()
    }
    private fun enter(text: String) = compose.onNode(hasSetTextAction()).performTextReplacement(text)

    @Test
    fun feedFilterRepostAndQueue() {
        tapText("Лента")
        compose.onNodeWithTag("feed_following").assertIsSelected()
        compose.onNodeWithText("Сеты 20м+").assertDoesNotExist()
        compose.onNodeWithTag("feed_menu_t1").performClick()
        compose.onNodeWithText("Фильтры").performScrollTo().performClick()
        tapText("Сеты 20м+")
        compose.runOnIdle { assertEquals("102", state.filteredFeedItems.first().trackId) }
        compose.onNodeWithTag("feed_menu_102").performClick()
        compose.onNodeWithText("Репост в SoundCloud").performScrollTo().performClick()
        compose.waitUntil(5_000) { state.tracksById.getValue("102").isReposted }
        compose.onNodeWithText("Слушать следующим").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("Feed action should enqueue the displayed track once", listOf("102"), queued)
            assertEquals("102", state.queueTrackIds.first())
        }
        compose.onNodeWithTag("feed_menu_102").performClick()
        compose.onNodeWithText("Отменить репост").performScrollTo().performClick()
        compose.waitUntil(5_000) { !state.tracksById.getValue("102").isReposted }
        compose.runOnIdle { assertEquals("t1", state.currentTrackId) }
    }

    @Test
    fun discoverAndFollowingKeepTheMiniPlayerWhilePreviewingAndAdding() {
        tapText("Лента")
        val queue = state.queueTrackIds
        compose.onNodeWithTag("following_list").assertIsDisplayed()
        compose.onNodeWithTag("feed_sound_t1").performClick()
        compose.waitUntil(5_000) { state.feedPreviewId == "t1" }
        compose.onNodeWithTag("feed_discover").performClick().assertIsSelected()
        compose.onNodeWithTag("discover_pages").assertIsDisplayed()
        compose.runOnIdle { assertEquals(null, state.feedPreviewId) }
        compose.onNodeWithTag("discover_preview").performClick()
        compose.waitUntil(5_000) { state.feedPreviewId == "t1" }
        val follow = compose.onNodeWithTag("discover_follow")
        if (!follow.isDisplayed()) follow.performScrollTo()
        follow.performClick()
        compose.waitUntil(5_000) { state.currentTrackFollowTarget?.isFollowing == true }
        tapIcon("Добавить в плейлист")
        compose.onNodeWithTag("feed_playlists").assertIsDisplayed()
        tapIcon("Закрыть")
        compose.onNodeWithTag("feed_following").performClick()
        miniPlayer()
        compose.runOnIdle {
            assertEquals(null, state.feedPreviewId)
            assertEquals(queue, state.queueTrackIds)
        }
    }

    @Test
    fun deniedLikeSavesLocallyAndRemovalDoesNotRetryServer() {
        tapText("Лента")
        val count = state.tracksById.getValue("t1").likesCount
        tapIcon("Нравится")
        compose.runOnIdle {
            assertEquals(setOf("t1"), state.localLikeIds)
            assertEquals("t1", catalog.saved.single().id)
            assertEquals(count, state.tracksById.getValue("t1").likesCount)
            assertEquals(UiMessage(R.string.notice_local_only, UiMessage(R.string.notice_rejected, 403)), state.snackbarMessage)
        }
        tapIcon("Убрать из понравившихся")
        compose.runOnIdle {
            assertTrue(state.localLikeIds.isEmpty())
            assertTrue(catalog.saved.isEmpty())
            assertEquals(1, catalog.likeAttempts)
        }
    }

    @Test
    fun timedCommentReplacesOptimisticRow() {
        compose.runOnIdle { model.seekTo(12_000L) }
        tapText("Лента")
        tapIcon("Комментарии")
        enter("  Проверка времени  ")
        tapIcon("Отправить комментарий")
        compose.runOnIdle {
            val posted = state.currentComments.single { it.body == "Проверка времени" }
            assertEquals("confirmed", posted.id)
            assertEquals(12_000L, posted.timestampMs)
            assertEquals("t1", posted.trackId)
        }
    }

    @Test
    fun rejectedCommentKeepsTextForExplicitRetry() {
        compose.runOnIdle {
            catalog.rejectComment = true
            model.openSheet(ActiveModalSheet.COMMENTS)
        }
        val text = "Сохранить до отправки"
        enter(text)
        tapIcon("Отправить комментарий")
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(UiMessage(R.string.notice_forbidden), state.snackbarMessage)
            assertTrue(state.currentComments.none { it.body == text })
            catalog.rejectComment = false
        }
        tapIcon("Отправить комментарий")
        compose.onNodeWithContentDescription("Отправить комментарий").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, state.currentComments.count { it.body == text }) }
    }

    @Test
    fun commentDraftStaysWithItsTrack() {
        compose.runOnIdle { model.openSheet(ActiveModalSheet.COMMENTS) }
        enter("Для первого трека")
        compose.runOnIdle { model.playTrack("t2") }
        compose.onNodeWithText("Для первого трека").assertDoesNotExist()
        compose.onNodeWithContentDescription("Отправить комментарий").assertIsNotEnabled()
    }

    @Test
    fun unknownDurationDisablesWaveformAndCommentSeeking() {
        compose.runOnIdle {
            model.playTrack("t10")
            model.openNowPlaying()
        }
        val waveform = compose.onNodeWithContentDescription("Дорожка перемотки трека", substring = true)
        if (!waveform.isDisplayed()) waveform.performScrollTo()
        waveform.assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(0L, state.currentTrack!!.durationMs)
            assertTrue(seekFractions.isEmpty())
            model.openSheet(ActiveModalSheet.COMMENTS)
        }
        compose.waitUntil(timeoutMillis = 5_000) { state.currentComments.isNotEmpty() }
        compose.onNodeWithText(state.currentComments.first().body).assertIsNotEnabled()
    }

    @Test
    fun secondOccurrenceStartsTheQueueAtTheTappedRow() {
        compose.runOnIdle {
            if (state.autoplayRadio) model.toggleAutoplayRadio()
            model.openPlaylist("repeated")
        }
        // Item 0 is the cover. Items 1 and 3 are the same track.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        val title = state.tracksById.getValue("t2").title
        compose.onAllNodesWithText(title).onLast().performClick()
        compose.runOnIdle {
            assertEquals("t2", state.currentTrackId)
            assertEquals(listOf("t4"), state.queueTrackIds)
            model.seekTo(12_000L)
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        tapIcon("Приостановить трек плейлиста")
        compose.runOnIdle { assertFalse(state.isPlaying) }
        tapIcon("Продолжить трек плейлиста")
        compose.runOnIdle {
            assertTrue(state.isPlaying)
            assertEquals("t2", state.currentTrackId)
            assertEquals(12_000L, state.positionMs)
            assertEquals(listOf("t4"), state.queueTrackIds)
        }
    }

    @Test
    fun playlistRowStartsPlaybackWithControlsBelowTheScrollableList() {
        compose.runOnIdle {
            if (state.autoplayRadio) model.toggleAutoplayRadio()
            model.openPlaylist("repeated")
        }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(2)
        compose.onNodeWithText(state.tracksById.getValue("t3").title)
            .assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals("t3", state.currentTrackId) }

        list.performScrollToIndex(4)
        val pause = compose.onNodeWithContentDescription("Пауза").assertIsDisplayed()
        assertTrue(list.fetchSemanticsNode().boundsInRoot.bottom <= pause.fetchSemanticsNode().boundsInRoot.top)
        pause.performTouchInput { click() }
        compose.onNodeWithContentDescription("Играть").assertIsDisplayed().performTouchInput { click() }
        miniPlayer().performTouchInput { swipeLeft() }
        compose.runOnIdle {
            assertEquals("repeated", state.selectedPlaylistId)
            assertEquals("t2", state.currentTrackId)
            assertTrue(state.isPlaying)
        }
    }

    @Test
    fun miniPlayerContinuesPastARegionRestrictedTrackWithoutAnotherPlayTap() {
        compose.runOnIdle {
            if (state.autoplayRadio) model.toggleAutoplayRadio()
            catalog.restrictedId = "t3"
            model.playTrack("t1", listOf("t1", "t2", "t3", "t4"))
        }
        for (nextId in listOf("t2", "t4")) {
            miniPlayer().performTouchInput { swipeLeft() }
            compose.waitUntil(5_000) { state.currentTrackId == nextId && state.isPlaying }
            compose.onNodeWithContentDescription("Пауза").assertIsDisplayed()
        }
        compose.runOnIdle {
            assertFalse("t3" in state.historyTrackIds)
            model.playTrack("t3")
        }
        compose.waitUntil(5_000) { state.snackbarMessage == UiMessage(TrackRestriction.POSSIBLE_REGION.playbackMessageRes) }
        compose.runOnIdle {
            assertFalse(state.isPlaying)
            assertEquals(null, state.snackbarTrackUrl)
        }
    }

    @Test
    fun playlistMiniPlayerExpandsAndReturnsToTheSamePlaylist() {
        compose.runOnIdle {
            model.openPlaylist("repeated")
            model.playTrack("t2")
        }
        miniPlayer().performClick()
        compose.onNodeWithContentDescription("Свернуть плеер").assertIsDisplayed().performClick()
        miniPlayer()
        compose.runOnIdle { assertEquals("repeated", state.selectedPlaylistId) }
    }

    @Test
    fun ownProfileHasBannerAndOpensAuthoredPlaylistWithoutUploadedTracks() {
        tapIcon("Мой профиль")
        compose.waitUntil(5_000) { state.isOwnProfile && !state.isArtistLoading }
        compose.onNodeWithContentDescription("Баннер профиля").assertIsDisplayed()
        compose.onNodeWithText("Здесь пока нет доступных треков и плейлистов").assertDoesNotExist()
        compose.onNodeWithText("Daily Drops").assertDoesNotExist()
        compose.onNodeWithText("Night Drive Essentials").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("p2", state.selectedPlaylistId) }
        miniPlayer()
    }

    @Test
    fun ownProfileOpensBothConnectionListsAndReturnsFromArtist() {
        tapIcon("Мой профиль")
        compose.waitUntil(5_000) { state.isOwnProfile && !state.isArtistLoading }
        compose.onNodeWithText("Paris, France").assertIsDisplayed()
        compose.onNodeWithContentDescription("Выбрать устройство воспроизведения").assertIsDisplayed()
        compose.onNodeWithContentDescription("Редактировать профиль").assertIsDisplayed()
        tapText("2 подписчика")
        compose.waitUntil(5_000) { compose.onNodeWithText("Follower example").isDisplayed() }
        tapText("Follower example")
        compose.runOnIdle { assertEquals("301", state.selectedArtist?.id) }
        tapIcon("Назад")
        compose.waitUntil(5_000) { state.isOwnProfile && !state.isArtistLoading }
        tapText("1 подписка")
        compose.waitUntil(5_000) { compose.onNodeWithText("Followed example").isDisplayed() }
        tapText("Followed example")
        compose.runOnIdle { assertEquals("302", state.selectedArtist?.id) }
        tapIcon("Назад")
        tapIcon("Меню профиля")
        compose.onNodeWithText("Поделиться профилем").assertIsDisplayed()
        val queue = state.queueTrackIds
        compose.runOnIdle { catalog.updatedLocation = "Rennes" }
        tapText("Обновить профиль")
        compose.waitUntil(5_000) { state.selectedArtist?.city == "Rennes" }
        compose.onNodeWithText("Rennes, France").assertIsDisplayed()
        compose.runOnIdle { assertEquals(queue, state.queueTrackIds) }
        miniPlayer()
        tapText("Библиотека")
        compose.runOnIdle {
            assertEquals(null, state.selectedArtist)
            assertEquals(AppTab.LIBRARY, state.activeTab)
        }
    }

    @Test
    fun ownProfilePlaysRepostsWithoutUploadsAndOpensAll() {
        tapIcon("Мой профиль")
        compose.waitUntil(5_000) { state.isOwnProfile && !state.isArtistLoading }
        tapIcon("Слушать профиль")
        compose.runOnIdle {
            assertEquals("t3", state.currentTrackId)
            assertEquals(listOf("t4", "t5", "t6"), state.queueTrackIds)
        }
        tapIcon("Приостановить профиль")
        compose.runOnIdle { assertFalse(state.isPlaying) }
        tapIcon("Перемешать треки профиля")
        compose.runOnIdle { assertTrue(state.shuffleEnabled && state.isPlaying) }
        compose.onNodeWithTag("profile_content").performScrollToNode(hasText("Репосты"))
        compose.onNodeWithText("Репосты").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Смотреть все").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertFalse(state.isNowPlayingOpen) }
        // Shuffle can put the same title in the mini-player behind this sheet.
        val fourth = compose.onNode(hasText("Profile song 4") and hasAnyAncestor(hasTestTag("profile_all_tracks")))
        compose.waitUntil(5_000) { fourth.isDisplayed() }
        fourth.performClick()
        compose.runOnIdle { assertEquals("t6", state.currentTrackId) }
    }

    @Test
    fun profileDistinguishesPlaylistFailureFromAnEmptyAccountAndRetries() {
        compose.runOnIdle {
            catalog.failPlaylistLoad = true
            model.refreshCatalog()
            model.openMyProfile()
        }
        compose.waitUntil(5_000) { state.isOwnProfile && state.playlistLibraryState.errorMessage != null }
        compose.onNodeWithText("Здесь пока нет доступных треков и плейлистов").assertDoesNotExist()
        compose.runOnIdle { catalog.failPlaylistLoad = false }
        tapText("Повторить")
        compose.waitUntil(5_000) { state.playlistLibraryState == dev.soundwave.app.ui.state.PlaylistLibraryState.READY }
        compose.onNodeWithText("Night Drive Essentials").assertIsDisplayed()
    }

    @Test
    fun artistControlsPauseAndResumeTheSelectedTrackWithoutRestartingTheList() {
        compose.runOnIdle {
            if (state.autoplayRadio) model.toggleAutoplayRadio()
            model.openArtist("a1")
        }
        compose.waitUntil(timeoutMillis = 5_000) { !state.isArtistLoading && state.artistTracks.size == 3 }
        val list = compose.onNode(hasScrollToIndexAction())
        // The profile header and the tracks section title precede the three rows.
        list.performScrollToIndex(3)
        compose.onNodeWithText(state.artistTracks[1].title).assertIsDisplayed().performTouchInput { click() }
        miniPlayer()
        compose.onNodeWithContentDescription("Пауза").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("t3", state.currentTrackId)
            assertTrue(state.isPlaying)
            model.seekTo(12_000L)
        }

        list.performScrollToIndex(0)
        tapIcon("Приостановить трек артиста")
        compose.onNodeWithContentDescription("Играть").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(state.isPlaying)
            assertEquals("t3", state.currentTrackId)
            assertEquals(12_000L, state.positionMs)
        }
        tapIcon("Продолжить трек артиста")
        compose.onNodeWithContentDescription("Пауза").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(state.isPlaying)
            assertEquals("a1", state.selectedArtist?.id)
            assertEquals("t3", state.currentTrackId)
            assertEquals(12_000L, state.positionMs)
            assertEquals(listOf("t4"), state.queueTrackIds)
        }
    }

    @Test
    fun miniPlayerFollowsTheCurrentArtistWithoutNavigatingAndReflectsProfileChanges() {
        compose.onNodeWithContentDescription("Следующий трек").assertDoesNotExist()
        compose.onNodeWithContentDescription("Подписаться на KROWN").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(null, state.selectedArtist)
            assertFalse(state.isNowPlayingOpen)
            assertTrue(state.artists.single { it.id == "101" }.isFollowing)
            model.openArtist("101")
        }
        compose.onNodeWithContentDescription("Отписаться от KROWN").assertIsDisplayed()
        tapText("Вы подписаны")
        compose.onNodeWithContentDescription("Подписаться на KROWN").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(state.artists.single { it.id == "101" }.isFollowing)
            assertFalse(state.selectedArtist!!.isFollowing)
        }
    }

    @Test
    fun miniPlayerSwipesBackAndHidesFollowForSelfAndUnknownArtist() {
        compose.runOnIdle {
            if (state.autoplayRadio) model.toggleAutoplayRadio()
            model.playTrack("t1", listOf("t1", "t2", "t3"))
        }
        miniPlayer().performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals("t2", state.currentTrackId) }
        compose.onNodeWithContentDescription("Подписаться на ", substring = true).assertDoesNotExist()
        miniPlayer().performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals("t3", state.currentTrackId) }
        compose.onNodeWithContentDescription("Подписаться на ", substring = true).assertDoesNotExist()
        miniPlayer().performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals("t2", state.currentTrackId) }
    }

    @Test
    fun followAndUnfollowArtist() {
        compose.runOnIdle { model.openArtist("a1") }
        tapText("Подписаться")
        compose.runOnIdle { assertTrue(state.artists.single { it.id == "a1" }.isFollowing) }
        tapText("Вы подписаны")
        compose.runOnIdle { assertFalse(state.selectedArtist!!.isFollowing) }
    }

    @Test
    fun createPlaylistWithTrimmedName() {
        tapIcon("Создать плейлист")
        compose.onNodeWithText("Создать").assertIsNotEnabled()
        enter("  Новый микс  ")
        tapText("Создать")
        compose.runOnIdle {
            assertEquals(AppTab.LIBRARY, state.activeTab)
            assertEquals("Новый микс", state.playlists.first().title)
        }
    }

    @Test
    fun transportSlotCornersTriggerOnlyTheirOwnButton() {
        compose.runOnIdle {
            model.toggleAutoplayRadio()
            model.playTrack("t1", listOf("t1", "t2"))
            model.openNowPlaying()
        }
        fun tapCorner(label: String) {
            val slot = compose.onNodeWithContentDescription(label)
            if (!slot.isDisplayed()) slot.performScrollTo()
            slot.assertHeightIsAtLeast(56.dp).performTouchInput { click(Offset(4f, 4f)) }
        }
        tapCorner("Перемешать")
        compose.runOnIdle { assertTrue(state.shuffleEnabled && state.isPlaying) }
        tapCorner("Следующий трек")
        compose.runOnIdle { assertEquals("t2", state.currentTrackId) }
        tapCorner("Предыдущий трек")
        compose.runOnIdle { assertEquals("t1", state.currentTrackId) }
        tapCorner("Повтор")
        compose.runOnIdle { assertTrue(state.repeatMode != RepeatMode.OFF && state.isPlaying) }
        tapCorner("Пауза")
        compose.runOnIdle { assertFalse(state.isPlaying) }
        tapCorner("Воспроизвести")
        compose.runOnIdle { assertTrue(state.isPlaying) }
    }

    @Test
    fun switchingAppearanceAndLanguageKeepsPlaybackAndTranslatesOtherScreens() {
        // Two upcoming tracks keep autoplay from fetching more while we change appearance.
        val queue = listOf("t2", "t3")
        compose.runOnIdle { model.playTrack("t1", listOf("t1") + queue) }
        tapText("Библиотека")
        tapIcon("Настройки")
        tapText("Оформление")
        compose.onNodeWithText("Тёмная").assertIsSelected()
        compose.onNodeWithContentDescription("Оранжевый").performScrollTo().assertIsSelected()
        compose.onNodeWithText("Светлая").performScrollTo().performClick()
        tapIcon("Шалфейный")
        tapIcon("Назад")
        tapText("Язык")
        tapText("English")
        tapIcon("Back")
        tapText("Appearance")
        compose.onNodeWithText("Light").assertIsSelected()
        compose.onNodeWithContentDescription("Sage").assertIsSelected()
        compose.onNodeWithText("Appearance").assertExists()
        tapIcon("Back")
        tapText("Playback")
        compose.onNodeWithText("Autoplay").performScrollTo().assertIsOn()
        tapIcon("Back")
        tapText("Player gestures")
        compose.onNodeWithText("Swipe to skip").performScrollTo().assertIsOn()
        tapIcon("Back")
        tapIcon("Back")
        compose.onNodeWithText("Listening history").assertExists()
        compose.runOnIdle {
            assertEquals(AppearanceSettings(AppLanguage.ENGLISH, ThemeMode.LIGHT, accent = AccentColor.SAGE), state.appearance)
            assertEquals("t1", state.currentTrackId)
            assertEquals(queue, state.queueTrackIds)
            assertTrue(state.isPlaying)
            model.openNowPlaying()
        }
        tapIcon("Next track")
        compose.runOnIdle {
            assertEquals("t2", state.currentTrackId)
            model.closeNowPlaying()
        }
        tapIcon("Settings")
        tapText("Appearance")
        tapText("System")
        tapIcon("Back")
        tapText("Language")
        tapText("Русский")
        tapIcon("Назад")
        tapText("Оформление")
        compose.onNodeWithText("Система").assertIsSelected()
        compose.onNodeWithContentDescription("Шалфейный").assertIsSelected()
    }

    @Test
    fun themeSelectionPreservesFamilyAcrossModesAndDefersIconSwitch() {
        tapText("Библиотека")
        tapIcon("Настройки")
        tapText("Оформление")
        compose.onNodeWithText("Тёмная").performScrollTo().performClick()
        compose.onNodeWithText("Gruvbox Dark").performScrollTo().performClick()
        compose.onNodeWithText("По теме").assertIsSelected()
        compose.onNodeWithText("Светлая").performScrollTo().performClick()
        compose.onNodeWithText("Gruvbox Light").assertIsSelected()
        compose.onNodeWithText("Dracula").assertDoesNotExist()
        compose.onNodeWithText("Solarized Light").assertDoesNotExist()
        tapIcon("Коралловый")
        compose.onNodeWithText("Подбирать под тему").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Иконка: Gruvbox Light").assertIsSelected()
        compose.onNodeWithText("Тёмная").performScrollTo().performClick()
        compose.onNodeWithText("Gruvbox Dark").assertIsSelected()
        compose.onNodeWithContentDescription("Иконка: Gruvbox Dark").assertIsSelected()
        compose.onNodeWithText("Система").performScrollTo().performClick()
        compose.onNodeWithText("Gruvbox").assertIsSelected()
        compose.onNodeWithText("Тёмные палитры").assertDoesNotExist()
        compose.onNodeWithText("Светлые палитры").assertDoesNotExist()
        tapIcon("Иконка: Nord")
        compose.onNodeWithText("Подбирать под тему").assertIsOff()
        compose.runOnIdle {
            assertEquals(AppThemeFamily.GRUVBOX, state.appearance.themeFamily)
            assertEquals(AppIcon.NORD, state.appearance.effectiveIcon)
            model.resetPreferences()
            assertEquals(AppearanceSettings(), state.appearance)
        }
    }

    @Test
    fun customAccentValidatesHexAndKeepsTheSavedColorWhileUsingSystem() {
        tapText("Библиотека")
        tapIcon("Настройки")
        tapText("Оформление")
        compose.onNodeWithText("Свой цвет").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Яркость").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithText("000000").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("ZZZZZZ")
        compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("#018fe5" + "F".repeat(4096))
        compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("#018fe5")
        tapText("Сохранить")
        compose.onNodeWithText("Свой цвет").assertIsSelected()
        compose.runOnIdle {
            assertEquals(AccentColor.CUSTOM, state.appearance.accent)
            assertEquals(0x018FE5, state.appearance.customAccentRgb)
        }
        compose.onNodeWithText("Цвет системы").performScrollTo().performClick()
        compose.onNodeWithText("Цвет системы").assertIsSelected()
        compose.onNodeWithText("Свой цвет").performScrollTo().performClick()
        compose.onNodeWithText("018FE5").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("CC5500")
        tapText("Отмена")
        compose.runOnIdle {
            assertEquals(AccentColor.SYSTEM, state.appearance.accent)
            assertEquals(0x018FE5, state.appearance.customAccentRgb)
        }
    }

    @Test
    fun playerSettingsDisableGesturesButKeepButtonsAndCommentList() {
        tapText("Библиотека")
        compose.onNodeWithText("История прослушивания").assertExists()
        tapIcon("Настройки")
        for ((page, toggles) in listOf(
            "Воспроизведение" to listOf("Автовоспроизведение", "Комментарии на дорожке"),
            "Жесты плеера" to listOf("Нажатие на обложку", "Переключение свайпом"),
        )) {
            tapText(page)
            for (setting in toggles) {
                compose.onNodeWithText(setting).performScrollTo().assertIsOn().performClick().assertIsOff()
            }
            tapIcon("Назад")
        }
        tapIcon("Назад")
        compose.runOnIdle {
            model.playTrack("t1", listOf("t1", "t2"))
            model.openNowPlaying()
        }
        compose.waitUntil(5_000) { state.currentComments.isNotEmpty() }
        compose.onNodeWithText(state.currentComments.first().body, substring = true).assertDoesNotExist()
        val artwork = compose.onNodeWithText(state.currentTrack!!.title)
        artwork.performTouchInput { click() }
        compose.runOnIdle { assertTrue(state.isPlaying) }
        artwork.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals("t1", state.currentTrackId) }
        tapIcon("Очередь")
        compose.onNodeWithText("Автовоспроизведение").assertIsOff()
        tapIcon("Закрыть")
        tapIcon("Следующий трек")
        compose.runOnIdle { assertEquals("t2", state.currentTrackId) }
        tapIcon("Комментарии")
        compose.waitUntil(5_000) { state.currentComments.isNotEmpty() }
        compose.onNodeWithText(state.currentComments.first().body).assertExists()
    }

    @Test
    fun editorOpensFromPencilAndSettingsAndUpdatesBothToolbars() {
        fun photo() = compose.onNodeWithTag("account_photo", useUnmergedTree = true)
        compose.waitUntil(5_000) { photo().isDisplayed() }
        tapIcon("Мой профиль")
        compose.waitUntil(5_000) { state.isOwnProfile && !state.isArtistLoading }
        tapIcon("Редактировать профиль")
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.onNodeWithTag("profile_editor").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Profile example")).performTextReplacement("New owner")
        tapText("Сохранить")
        compose.waitUntil(5_000) { state.profileEditor == null && state.selectedArtist?.name == "New owner" }
        tapIcon("Назад")
        tapText("Библиотека")
        compose.waitUntil(5_000) { photo().isDisplayed() }
        compose.onNodeWithContentDescription("Аккаунт New owner").assertIsDisplayed()
        compose.onNodeWithText("Выйти из аккаунта").assertDoesNotExist()
        tapIcon("Настройки")
        tapText("Аккаунт")
        compose.onNodeWithText("Мой профиль · @example").assertIsDisplayed()
        tapText("Редактировать профиль")
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.onNode(hasSetTextAction() and hasText("New owner")).performTextReplacement("Discard me")
        compose.onNodeWithTag("editor_back").performClick()
        compose.runOnIdle { assertEquals("New owner", state.accountName) }
        tapIcon("Назад")
        compose.onNodeWithText("Выйти из аккаунта").performScrollTo().performClick()
        compose.onAllNodesWithText("Выйти из аккаунта").onLast().performClick()
        compose.waitUntil(5_000) { state.accountName == null }
        compose.onNodeWithTag("account_fallback", useUnmergedTree = true).assertIsDisplayed()
        tapIcon("Настройки")
        compose.onNodeWithText("Выйти из аккаунта").assertDoesNotExist()
        tapText("Аккаунт")
        compose.onNodeWithText("Гость").assertIsDisplayed()
    }

    @Test
    fun editorBannerExplainsRestrictionAndBioNeedsExplicitSave() {
        compose.runOnIdle { model.openProfileEditor() }
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        compose.onNodeWithText("5/35").assertExists()
        compose.onNodeWithTag("avatar_camera").assertIsDisplayed()
        compose.onNodeWithTag("banner_camera").performClick()
        compose.onNodeWithText("Через API SoundCloud", substring = true).assertIsDisplayed()
        tapText("Закрыть")
        compose.onNodeWithTag("profile_bio").performScrollTo().performClick()
        compose.onNodeWithTag("bio_input").performTextReplacement("One\nTwo")
        tapText("Готово")
        compose.runOnIdle { assertEquals("", state.profileEditor!!.profile!!.fields.description) }
        tapText("Сохранить")
        compose.waitUntil(5_000) { state.profileEditor == null }
        compose.runOnIdle { model.openProfileEditor() }
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.runOnIdle { assertEquals("One\nTwo", state.profileEditor!!.profile!!.fields.description) }
    }

    @Test
    fun countryPickerKeepsDraftAndSavesOnlyAfterConfirmation() {
        fun field() = compose.onNodeWithTag("profile_country")
        fun option(name: String) = compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("country_list")))
        fun backToEditor() {
            compose.onNodeWithTag("profile_page_back")
                .assertIsDisplayed().performClick()
        }
        fun openPicker(current: String) {
            field().performScrollTo().performClick()
            compose.waitUntil(5_000) { option(current).isDisplayed() }
            option(current).assertIsSelected()
        }
        tapText("Библиотека")
        tapIcon("Настройки")
        tapText("Аккаунт")
        tapText("Редактировать профиль")
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.onNode(hasSetTextAction() and hasText("Paris")).performTextReplacement("Amsterdam")
        openPicker("Франция")
        backToEditor()
        compose.onNode(hasSetTextAction() and hasText("Amsterdam")).assertExists()
        openPicker("Франция")
        compose.onNodeWithTag("country_list").performScrollToKey("NL")
        option("Нидерланды").performClick()
        compose.onNodeWithText("Нидерланды").assertIsDisplayed()
        compose.runOnIdle { assertEquals("FR", state.profileEditor?.profile?.fields?.countryCode) }
        openPicker("Нидерланды")
        backToEditor()
        tapText("Сохранить")
        compose.waitUntil(5_000) { state.profileEditor == null }
        tapText("Редактировать профиль")
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.runOnIdle {
            assertEquals("NL", state.profileEditor?.profile?.fields?.countryCode)
            assertEquals("Amsterdam", state.profileEditor?.profile?.fields?.city)
        }
        openPicker("Нидерланды")
        compose.onNodeWithTag("country_list").performScrollToIndex(0)
        option("Не указывать").performClick()
        compose.onNodeWithText("Не указывать").assertIsDisplayed()
        compose.onNodeWithTag("editor_back").performClick()
        tapText("Редактировать профиль")
        compose.waitUntil(5_000) { state.profileEditor?.profile != null }
        compose.runOnIdle { assertEquals("NL", state.profileEditor?.profile?.fields?.countryCode) }
    }

    @Test
    fun settingsPagesAndStorageControlsAreReachableWithoutLeavingPlayback() {
        compose.runOnIdle { model.playTrack("t1", listOf("t1", "t2", "t3")) }
        tapText("Библиотека")
        tapIcon("Настройки")
        fun section(name: String) = compose.onNodeWithText(name).performScrollTo().assertIsDisplayed().performClick()
        section("Качество стриминга")
        tapText("Экономия трафика")
        compose.runOnIdle { assertEquals(StreamQuality.DATA_SAVER, state.playerSettings.quality) }
        tapIcon("Назад")
        section("Загрузки")
        tapText("Загружать только по Wi-Fi")
        compose.runOnIdle { assertTrue(state.playerSettings.wifiOnly) }
        tapText("Очистить кеш")
        tapText("Отмена")
        tapIcon("Назад")
        for ((name, detail) in listOf(
            "Конфиденциальность и общение" to "Очистить историю поиска",
            "Уведомления" to "Настройки уведомлений Android",
            "Обновления" to "Проверить обновления на GitHub",
            "Поддержка" to "Открыть GitHub Issues",
        )) {
            section(name)
            compose.onNodeWithText(detail).performScrollTo().assertIsDisplayed()
            miniPlayer()
            tapIcon("Назад")
        }
        section("Правовая информация")
        for (license in listOf("SoundWave · лицензия MIT", "Шрифт Inter Tight · SIL Open Font License")) {
            tapText(license)
            compose.waitUntil(5_000) { compose.onNodeWithText("Copyright", substring = true).isDisplayed() }
            tapText("Закрыть")
        }
        tapIcon("Назад")
        section("Устранение неполадок")
        compose.onNodeWithText("Android API", substring = true).assertIsDisplayed()
        tapText("Сбросить настройки")
        compose.onAllNodesWithText("Сбросить настройки").onLast().performClick()
        compose.runOnIdle {
            assertEquals(StreamQuality.BEST, state.playerSettings.quality)
            assertFalse(state.playerSettings.wifiOnly)
            assertTrue(state.isPlaying)
            assertEquals("demo", state.accountName)
        }
    }

    @Test
    fun settingsExportAndPrivacyActionsPreserveDownloadsAndPlayback() {
        compose.runOnIdle {
            model.playTrack("t1", listOf("t1", "t2", "t3"))
            model.submitSearch("example")
            model.downloadTrack("t1")
        }
        compose.waitUntil(5_000) { state.downloads.size == 1 && !state.isSearching }
        val queue = state.queueTrackIds
        tapText("Библиотека")
        tapIcon("Настройки")
        compose.onNodeWithText("Загрузки").performScrollTo().performClick()
        compose.onNodeWithText("Экспортировать в Music/SoundWave").performScrollTo().performClick()
        compose.waitUntil(5_000) { state.snackbarMessage == UiMessage(R.string.notice_exported, 1) }
        compose.onNodeWithText("Очистить кеш").performScrollTo().performClick()
        compose.onAllNodesWithText("Очистить кеш").onLast().performClick()
        tapIcon("Назад")
        compose.onNodeWithText("Конфиденциальность и общение").performScrollTo().performClick()
        for (action in listOf("Очистить историю поиска", "Очистить историю прослушивания")) {
            compose.onNodeWithText(action).performScrollTo().performClick()
            tapText("Очистить")
        }
        compose.runOnIdle {
            assertTrue(state.recentSearches.isEmpty())
            assertTrue(state.historyTrackIds.isEmpty())
            assertEquals(queue, state.queueTrackIds)
            assertTrue(state.isPlaying)
            assertEquals("t1", state.downloads.single().id)
            assertEquals("demo", state.accountName)
        }
    }

    @Test
    fun dragQueueByHandleAndOpenCurrentTrackMenu() {
        compose.runOnIdle {
            model.playTrack("t1", listOf("t1", "t2", "t3", "t4"))
            model.openSheet(ActiveModalSheet.QUEUE)
        }
        val title = state.tracksById.getValue("t2").title
        compose.onNodeWithContentDescription("Перетащить или открыть действия для «$title»")
            .performTouchInput { swipe(center, center + Offset(0f, height * 1.4f), durationMillis = 300) }
        compose.runOnIdle {
            assertEquals("t1", state.currentTrackId)
            assertEquals(listOf("t3", "t2", "t4"), state.queueTrackIds)
        }
        compose.onAllNodesWithContentDescription("Меню трека").onLast().performClick()
        compose.runOnIdle { assertEquals("t1", state.trackInfoId) }
        compose.onNodeWithText("О треке").performScrollTo().performClick()
        compose.onNodeWithText("Частота").assertExists()
    }

    @Test
    fun saveQueueInPlayOrder() {
        val expected = listOf("t1") + state.queueTrackIds
        compose.runOnIdle { model.openNowPlaying() }
        tapIcon("Очередь")
        tapText("В плейлист")
        enter("Очередь на вечер")
        tapText("Сохранить")
        compose.runOnIdle {
            val playlist = state.playlists.single { it.title == "Очередь на вечер" }
            assertEquals(expected, playlist.trackIds)
            assertEquals(expected, playlist.tracks.map { it.id })
        }
    }

    @Test
    fun downloadAndExportThroughOfflineLibrary() {
        compose.runOnIdle { model.openNowPlaying() }
        tapIcon("Скачать")
        compose.waitUntil(timeoutMillis = 5_000) { state.downloads.singleOrNull()?.id == "t1" }
        compose.onNodeWithContentDescription("Скачано").assertIsDisplayed()
        tapIcon("Свернуть плеер")
        tapText("Библиотека")
        tapText("Скачанные")
        tapText("Экспортировать в Music/SoundWave")
        compose.waitUntil(timeoutMillis = 5_000) {
            state.snackbarMessage == UiMessage(R.string.notice_exported, 1)
        }
    }

    private class DeviceCatalog(
        private val demo: DemoCatalogRepository = DemoCatalogRepository(),
    ) : CatalogRepository by demo, DeviceFavorites {
        override val accountId = "42"
        override suspend fun restoreSession() = "demo"
        var restrictedId: String? = null
        override suspend fun getStreamUrl(trackId: String): String {
            if (trackId == restrictedId) throw StreamUnavailableException(TrackRestriction.POSSIBLE_REGION)
            return "memory://$trackId"
        }

        // The feed copy uses a server-style id so it supports account actions (such as repost).
        override suspend fun getFollowingFeed() = demo.getFollowingFeed().map {
            if (it.trackId == "t2") it.copy(trackId = "102") else it
        }

        override suspend fun getAllTracks() = demo.getAllTracks().map {
            it.copy(
                artistId = when (it.id) {
                    "t1" -> "101"
                    "t2" -> accountId
                    else -> it.artistId
                },
                isLiked = false,
                isReposted = false,
                durationMs = if (it.id == "t10") 0L else it.durationMs,
            )
        }.let { tracks ->
            tracks + tracks.first { it.id == "t2" }.copy(id = "102", title = "Session 102",
                permalinkUrl = "https://soundcloud.com/artist/session-102")
        }

        override suspend fun getArtistTracks(artistId: String): List<Track> {
            if (artistId != "a1") return emptyList()
            val tracks = getAllTracks().associateBy { it.id }
            return listOf("t2", "t3", "t4").map { id ->
                tracks.getValue(id).copy(artistId = artistId, artist = "KROWN", artistHandle = "@krown_audio")
            }
        }

        private var fields = ProfileFields("Profile example", city = "Paris", countryCode = "FR")
        override suspend fun loadEditableProfile(ownerId: String): EditableProfile {
            check(ownerId == accountId)
            return EditableProfile(getCurrentArtist(), fields)
        }
        override suspend fun saveProfile(original: EditableProfile, change: ProfileChange): EditableProfile {
            fields = (change as ProfileChange.Metadata).fields
            return loadEditableProfile(accountId)
        }
        override suspend fun getCurrentArtist() = demo.getArtists().first().copy(
            id = accountId, name = fields.username, city = fields.city, country = "France", isVerified = false,
            avatarUrl = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.daily_mix}",
            followersLabel = "2", followingsLabel = "1", profileUrl = "https://soundcloud.com/example",
        )
        override suspend fun getProfileConnections(kind: ProfileConnections) = listOf(
            if (kind == ProfileConnections.FOLLOWERS) getCurrentArtist().copy(id = "301", name = "Follower example")
            else getCurrentArtist().copy(id = "302", name = "Followed example", isFollowing = true),
        )
        override suspend fun getProfilePosts() = ProfilePosts(
            emptyList(), getAllTracks().drop(2).take(4).mapIndexed { i, track -> track.copy(title = "Profile song ${i + 1}") },
        )
        var updatedLocation = "Paris"
        override suspend fun getArtistProfile(artistId: String) = if (artistId == accountId) {
            getCurrentArtist().copy(city = updatedLocation, bannerUrl = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.daily_mix}")
        } else null

        var failPlaylistLoad = false
        override suspend fun getPlaylists(): List<Playlist> {
            if (failPlaylistLoad) throw java.io.IOException()
            val playlists = demo.getPlaylists()
            val tracksById = getAllTracks().associateBy { it.id }
            val ids = listOf("t2", "t3", "t2", "t4")
            return playlists + playlists.first().copy(
                id = "repeated",
                title = "Повторяющийся трек",
                trackIds = ids,
                tracks = ids.map(tracksById::getValue),
                isStation = false,
            )
        }

        var likeAttempts = 0
        override suspend fun setLiked(trackId: String, liked: Boolean): Boolean {
            likeAttempts++
            throw SoundCloudStatusException(403)
        }

        var saved: List<Track> = emptyList()
        override suspend fun read(owner: String) = saved
        override suspend fun write(owner: String, tracks: List<Track>) {
            check(owner == accountId)
            saved = tracks
        }

        var rejectComment = false
        override suspend fun postComment(trackId: String, body: String, timestampMs: Long): TimedComment {
            if (rejectComment) throw SoundCloudStatusException(403)
            return demo.postComment(trackId, body, timestampMs).copy(id = "confirmed")
        }

        override suspend fun createPlaylist(title: String): Playlist =
            demo.getPlaylists().first().copy(
                id = "created",
                title = title,
                isStation = false,
                trackIds = emptyList(),
                tracks = emptyList(),
            )

        override suspend fun createPlaylistWithTracks(title: String, trackIds: List<String>) =
            createPlaylist(title).copy(trackIds = trackIds)

        @Volatile private var offline: List<Track> = emptyList()
        override suspend fun downloadTrack(trackId: String): String {
            val path = "memory://$trackId"
            offline = listOf(getAllTracks().single { it.id == trackId }.copy(localPath = path))
            return path
        }

        override suspend fun getDownloads() = offline
        override suspend fun exportDownloads() = offline.size
    }
}
