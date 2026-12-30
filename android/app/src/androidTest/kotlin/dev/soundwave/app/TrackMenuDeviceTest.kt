package dev.soundwave.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.DemoCatalogRepository
import dev.soundwave.app.ui.sheets.TrackInfoSheet
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.AppTheme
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

    private fun render(english: Boolean = false, downloaded: Boolean = true) {
        val song = runBlocking { DemoCatalogRepository().getAllTracks().first() }.copy(
            id = "15", artistId = "84", title = "Pulse", artist = "Studio",
            permalinkUrl = "https://soundcloud.com/studio/pulse", isLiked = true,
            localPath = if (downloaded) "offline" else null,
        )
        val appearance = if (english) AppearanceSettings(language = AppLanguage.ENGLISH, theme = AppTheme.WHITE)
            else AppearanceSettings()
        compose.setContent {
            var track by remember { mutableStateOf(song) }
            SoundWaveTheme(appearance) {
                TrackInfoSheet(
                    track = track, signedIn = true, accountName = "Listener", avatarUrl = null,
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

    @Test fun downloadedSongUsesOneRowAndMatchesTheActionOrder() {
        render()
        compose.onNodeWithText("Понравилось: Listener").assertIsDisplayed()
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
        compose.onNodeWithText("Понравилось: Listener").assertDoesNotExist()
        compose.onNodeWithText("В конец очереди").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("download", "last", "dismiss"), callbacks) }
    }

    @Test fun lightThemeEnglishMenuScrollsToStationAndReport() {
        render(english = true, downloaded = false)
        compose.onNodeWithText("liked by Listener").assertIsDisplayed()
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
