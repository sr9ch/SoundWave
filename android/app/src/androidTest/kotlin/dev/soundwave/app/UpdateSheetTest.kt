package dev.soundwave.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.ui.sheets.UpdateSheet
import dev.soundwave.app.ui.theme.SoundWaveTheme
import dev.soundwave.app.update.AppRelease
import dev.soundwave.app.update.UpdateStage
import dev.soundwave.app.update.UpdateUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drive the sheet with fixture states. This test never downloads or starts an installer. */
@RunWith(AndroidJUnit4::class)
class UpdateSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun notificationActionsAndInstallationStaySeparate() {
        val release = AppRelease("1.2.0", "https://example.invalid/update.apk", 15_000_000L, "a".repeat(64))
        val state = mutableStateOf(UpdateUiState(stage = UpdateStage.AVAILABLE, release = release, visible = true))
        val actions = mutableListOf<String>()
        compose.setContent {
            SoundWaveTheme {
                UpdateSheet(
                    state = state.value,
                    onDismiss = { actions.add("dismiss") },
                    onIgnore = { actions.add("ignore") },
                    onDownload = { actions.add("download") },
                    onCancel = { actions.add("cancel") },
                    onInstall = { actions.add("install") },
                    onRetry = { actions.add("retry") },
                )
            }
        }

        fun tap(label: String) {
            val button = compose.onNodeWithText(label)
            if (!button.isDisplayed()) button.performScrollTo()
            button.assertIsDisplayed().performClick()
        }

        compose.onNodeWithText("SoundWave 1.2.0", substring = true).assertIsDisplayed()
        tap("Позже")
        tap("Больше не показывать эту версию")
        tap("Обновить")
        compose.runOnIdle {
            assertEquals(listOf("dismiss", "ignore", "download"), actions)
            state.value = state.value.copy(stage = UpdateStage.DOWNLOADING, progress = 42)
        }
        compose.onNodeWithText("42%", substring = true).assertIsDisplayed()
        tap("Отменить")
        compose.runOnIdle { state.value = state.value.copy(stage = UpdateStage.ERROR, messageRes = R.string.notice_no_network) }
        compose.onNodeWithText("Нет связи с SoundCloud").assertIsDisplayed()
        tap("Повторить")
        compose.runOnIdle { state.value = state.value.copy(stage = UpdateStage.READY) }
        tap("Установить")
        compose.runOnIdle { assertEquals(listOf("cancel", "retry", "install"), actions.takeLast(3)) }
    }
}
