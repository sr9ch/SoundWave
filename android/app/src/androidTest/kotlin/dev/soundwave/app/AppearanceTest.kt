package dev.soundwave.app

import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.AppTheme
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.UiMessage
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.SoundWaveTheme
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.timeAgo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun systemThemeFollowsNightModeAndExplicitThemesOverrideIt() {
        val night = mutableStateOf(false)
        val theme = mutableStateOf(AppTheme.SYSTEM)
        val accent = mutableStateOf(AccentColor.ORANGE)
        var background = Color.Unspecified
        var ink = Color.Unspecified
        var tint = Color.Unspecified
        compose.setContent {
            val config = Configuration(LocalConfiguration.current)
            val mode = if (night.value) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            CompositionLocalProvider(LocalConfiguration provides config) {
                SoundWaveTheme(AppearanceSettings(theme = theme.value, accent = accent.value)) {
                    background = BgCanvas
                    ink = TextPrimary
                    tint = Accent
                }
            }
        }
        compose.runOnIdle {
            assertEquals(Color.White, background)
            assertNotEquals(ink, background)
            night.value = true
        }
        compose.runOnIdle {
            assertEquals(Color.Black, background)
            assertEquals(Color(0xFFFF5500), tint)
            theme.value = AppTheme.WHITE
        }
        compose.runOnIdle {
            assertEquals(Color.White, background)
            theme.value = AppTheme.BLACK
            night.value = false
        }
        val colors = mutableSetOf<Color>()
        for (choice in AccentColor.presets) {
            compose.runOnIdle { accent.value = choice }
            compose.runOnIdle {
                assertEquals(Color.Black, background)
                assertEquals(Color.White, ink)
                colors.add(tint)
            }
        }
        assertEquals(5, colors.size)
    }

    @Test fun customAndSystemAccentsRespectTheSelectedBackground() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val appearance = mutableStateOf(AppearanceSettings(accent = AccentColor.CUSTOM, customAccentRgb = 0x018FE5))
        var tint = Color.Unspecified
        compose.setContent {
            SoundWaveTheme(appearance.value) { tint = Accent }
        }
        compose.runOnIdle {
            assertEquals(Color(0xFF018FE5), tint)
            appearance.value = appearance.value.copy(customAccentRgb = 0x000000)
        }
        compose.runOnIdle {
            assertTrue(tint.luminance() > 0.18f)
            appearance.value = appearance.value.copy(theme = AppTheme.WHITE, customAccentRgb = 0xFFFFFF)
        }
        compose.runOnIdle {
            assertTrue(tint.luminance() < 0.18f)
            appearance.value = appearance.value.copy(accent = AccentColor.SYSTEM)
        }
        compose.runOnIdle {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) assertEquals(dynamicLightColorScheme(context).primary, tint)
            else assertTrue(tint.luminance() < 0.18f)
            appearance.value = appearance.value.copy(theme = AppTheme.BLACK)
        }
        compose.runOnIdle {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) assertEquals(dynamicDarkColorScheme(context).primary, tint)
            else assertTrue(tint.luminance() > 0.18f)
        }
    }

    @Test fun preferencesRoundTripAndMessagesUseTheSelectedLanguage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val before = AppearanceSettings.load(context)
        val chosen = AppearanceSettings(AppLanguage.ENGLISH, AppTheme.SYSTEM, AccentColor.CUSTOM, 0x018FE5)
        try {
            chosen.save(context)
            assertEquals(chosen, AppearanceSettings.load(context))
            val system = chosen.copy(accent = AccentColor.SYSTEM)
            system.save(context)
            assertEquals(system, AppearanceSettings.load(context))
            val message = UiMessage(R.string.notice_search_failed, UiMessage(R.string.notice_http, 429))
            assertEquals("Search failed: SoundCloud HTTP 429", message.resolve(AppLanguage.ENGLISH.resources(context)))
            assertEquals("Поиск не удался: SoundCloud HTTP 429", message.resolve(AppLanguage.RUSSIAN.resources(context)))
        } finally {
            before.save(context)
        }
    }

    @Test
    fun localizedTrackCountsAndDates() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ru = AppLanguage.RUSSIAN.resources(context)
        val en = AppLanguage.ENGLISH.resources(context)
        val now = java.time.Instant.now()
        assertEquals("2 ч.", ru.timeAgo(now.minusSeconds(7200), now))
        assertEquals("2 h", en.timeAgo(now.minusSeconds(7200), now))
        assertEquals("1 track", en.getQuantityString(R.plurals.tracks, 1, 1))
        assertEquals("21 tracks", en.getQuantityString(R.plurals.tracks, 21, 21))
        fun formatTrackCount(n: Int) = ru.getQuantityString(R.plurals.tracks, n, n)
        assertEquals("0 треков", formatTrackCount(0))
        assertEquals("1 трек", formatTrackCount(1))
        assertEquals("2 трека", formatTrackCount(2))
        assertEquals("4 трека", formatTrackCount(4))
        assertEquals("5 треков", formatTrackCount(5))
        assertEquals("11 треков", formatTrackCount(11))
        assertEquals("14 треков", formatTrackCount(14))
        assertEquals("21 трек", formatTrackCount(21))
        assertEquals("22 трека", formatTrackCount(22))
        assertEquals("25 треков", formatTrackCount(25))
        assertEquals("101 трек", formatTrackCount(101))
        assertEquals("111 треков", formatTrackCount(111))
    }
}
