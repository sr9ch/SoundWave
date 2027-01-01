package dev.soundwave.app

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.ui.components.CompactTrack
import dev.soundwave.app.ui.components.TrackRow
import dev.soundwave.app.ui.sheets.TrackInfoSheet
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.ThemeMode
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.theme.SoundWaveTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackMenuDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val callbacks = mutableListOf<String>()

    private val friend = LikedByUser("42", "Friend", null)

    private fun render(english: Boolean = false, downloaded: Boolean = true, likers: List<LikedByUser> = listOf(friend)) {
        val song = runBlocking { DemoCatalogRepository().getAllTracks().first() }.copy(
            id = "15", artistId = "84", title = "Pulse", artist = "Studio",
            permalinkUrl = "https://soundcloud.com/studio/pulse", isLiked = true,
            localPath = if (downloaded) "offline" else null,
        )
        val appearance = if (english) AppearanceSettings(language = AppLanguage.ENGLISH, themeMode = ThemeMode.LIGHT)
            else AppearanceSettings()
        compose.setContent {
            var track by remember { mutableStateOf(song) }
            SoundWaveTheme(appearance) {
                TrackInfoSheet(
                    track = track, signedIn = true, likedBy = likers,
                    isDownloading = false, filter = null, onFilter = {}, playlists = emptyList(),
                    onDismiss = { callbacks += "dismiss" }, onDownload = { callbacks += "download" },
                    onDeleteDownload = { callbacks += "delete" }, onAddToPlaylist = {}, onSaveTrack = {},
                    onArtist = { callbacks += it }, onComments = { callbacks += "comments" }, onRepost = {},
                    onLike = { track = track.copy(isLiked = !track.isLiked) }, onQueueNext = { callbacks += "next" },
                    onQueueLast = { callbacks += "last" }, onStation = { callbacks += "station" },
                )
            }
        }
        compose.onNodeWithTag("vinyl_header").assertIsDisplayed()
    }

    @Test fun ownLikeAloneHasNoSocialLine() {
        render(likers = emptyList())
        compose.onNodeWithText("Понравилось:", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Понравилось:", substring = true).assertDoesNotExist()
    }

    @Test fun threeAvatarsHaveALocalizedSummary() {
        render(english = true, likers = listOf(friend, friend.copy(id = "43", name = "DM 90"),
            friend.copy(id = "44", name = "Third")))
        compose.onNodeWithText("liked by Friend, DM 90 and others").assertIsDisplayed()
    }

    @Test fun twoFriendsHaveARussianSummary() {
        render(likers = listOf(friend, friend.copy(id = "43", name = "DM 90")))
        compose.onNodeWithText("Понравилось: Friend и DM 90").assertIsDisplayed()
    }

    @Test fun threeOverlappingAvatarsFollowDurationBelowArtist() {
        val song = runBlocking { DemoCatalogRepository().getAllTracks().first() }.copy(
            artist = "Studio", durationMs = 157_000, isPreview = false, restriction = null,
        )
        val users = listOf(friend, friend.copy(id = "43", name = "Second"), friend.copy(id = "44", name = "Third"))
        compose.setContent {
            SoundWaveTheme(AppearanceSettings()) {
                TrackRow(song, false, false, {}, {}, {}, Modifier.width(340.dp), users)
            }
        }
        val artist = compose.onNodeWithText("Studio", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val duration = compose.onNodeWithText("· 2:37", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val stack = compose.onNodeWithContentDescription("Понравилось: Friend, Second, Third", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(stack.top >= artist.bottom && stack.left >= duration.right)
        val width = stack.right - stack.left
        assertTrue(width > 36.dp && width < 54.dp)
    }

    @Test fun longArtistEllipsizesBeforeTheLikerBadge() {
        val song = runBlocking { DemoCatalogRepository().getAllTracks().first() }.copy(
            artist = "Studio".repeat(60), isPreview = false,
        )
        compose.setContent {
            SoundWaveTheme(AppearanceSettings()) {
                CompactTrack(song, false, false, {}, Modifier.width(220.dp), listOf(friend)) {}
            }
        }
        val artist = compose.onNodeWithText(song.artist, useUnmergedTree = true)
        val layout = mutableListOf<TextLayoutResult>()
        artist.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertTrue(layout.single().isLineEllipsized(0))
        val badge = compose.onNodeWithContentDescription("Понравилось: Friend", useUnmergedTree = true)
        badge.assertIsDisplayed().assertWidthIsAtLeast(18.dp)
        assertTrue(artist.getUnclippedBoundsInRoot().right <= badge.getUnclippedBoundsInRoot().left)
    }

    @Test fun downloadedSongUsesOneRowAndMatchesTheActionOrder() {
        render()
        compose.onNodeWithContentDescription("Понравилось: Friend").assertIsDisplayed()
        val menu = compose.onNodeWithTag("track_menu").fetchSemanticsNode().boundsInRoot
        val header = compose.onNodeWithTag("vinyl_header").fetchSemanticsNode().boundsInRoot
        assertEquals(menu.width, header.width, 1f)
        listOf("Написать", "Ссылка", "SMS", "X", "Telegram").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        val actions = listOf("В избранном", "Слушать следующим", "В конец очереди", "Добавить в плейлист", "Скачано",
            "Запустить станцию", "Перейти к профилю артиста", "Посмотреть комментарии", "Репост в SoundCloud",
            "О треке", "Пожаловаться")
        val positions = actions.map { compose.onNodeWithText(it).getUnclippedBoundsInRoot().top }
        assertTrue("Action order: $positions", positions.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithText("Удалить скачанное").assertDoesNotExist()
        compose.onNodeWithText("Скачано").performScrollTo().performClick()
        compose.onNodeWithText("Удалить скачанное").assertIsDisplayed()
        compose.onNodeWithText("Обновить офлайн-файл").performClick()
        compose.onNodeWithText("В избранном").performScrollTo().performClick()
        compose.onNodeWithText("Нравится").assertExists()
        compose.onNodeWithContentDescription("Понравилось: Friend").assertExists()
        compose.onNodeWithText("В конец очереди").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("download", "last", "dismiss"), callbacks) }
    }

    @Test fun lightThemeEnglishMenuScrollsToStationAndReport() {
        render(english = true, downloaded = false)
        compose.onNodeWithContentDescription("liked by Friend").assertIsDisplayed()
        compose.onNodeWithText("Download").assertExists()
        compose.onNodeWithText("Report").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Behind this track").assertIsDisplayed()
        compose.onNodeWithText("Start station").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("station", "dismiss"), callbacks) }
    }

    @Test fun horizontalShareRowOpensOfflineQrCode() {
        render()
        compose.onNodeWithTag("track_share").performScrollToNode(hasText("QR-код"))
        compose.onNodeWithText("QR-код").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("track_qr").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("track_qr").assertIsDisplayed()
    }
}
