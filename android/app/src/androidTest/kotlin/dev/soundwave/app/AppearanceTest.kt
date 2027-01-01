package dev.soundwave.app

import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.AdaptiveIconDrawable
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
import dev.soundwave.app.data.encodeCachedTracks
import dev.soundwave.app.data.parseCachedTracks
import dev.soundwave.app.data.parseJsonPlaylist
import dev.soundwave.app.data.parseJsonTrack
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayCount
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.gainLabel
import dev.soundwave.app.ui.speedLabel
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AppIcon
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.DarkPalette
import dev.soundwave.app.ui.state.LightPalette
import dev.soundwave.app.ui.state.ThemeMode
import dev.soundwave.app.ui.state.UI_PREFS
import dev.soundwave.app.ui.state.UiMessage
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentTones
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.SoundWaveColors
import dev.soundwave.app.ui.theme.SoundWaveTheme
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.effectivePalette
import dev.soundwave.app.ui.timeAgo
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyLauncherAliasTargetsMainAndLoadsItsAdaptiveLayers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (icon in AppIcon.entries) {
            val name = MainActivity::class.java.name + icon.aliasSuffix
            val info = context.packageManager.getActivityInfo(ComponentName(context, name), PackageManager.MATCH_DISABLED_COMPONENTS)
            assertEquals(MainActivity::class.java.name, info.targetActivity)
            assertEquals(icon.drawable, info.icon)
            val adaptive = context.getDrawable(info.icon) as AdaptiveIconDrawable
            checkNotNull(adaptive.background)
            checkNotNull(adaptive.foreground)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) checkNotNull(adaptive.monochrome)
        }
    }

    @Test fun systemThemeFollowsNightModeAndExplicitThemesOverrideIt() {
        val night = mutableStateOf(false)
        val theme = mutableStateOf(ThemeMode.SYSTEM)
        val accent = mutableStateOf(AccentColor.ORANGE)
        var background = Color.Unspecified
        var ink = Color.Unspecified
        var tint = Color.Unspecified
        compose.setContent {
            val config = Configuration(LocalConfiguration.current)
            val mode = if (night.value) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            CompositionLocalProvider(LocalConfiguration provides config) {
                SoundWaveTheme(AppearanceSettings(themeMode = theme.value, accent = accent.value)) {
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
            theme.value = ThemeMode.LIGHT
        }
        compose.runOnIdle {
            assertEquals(Color.White, background)
            theme.value = ThemeMode.DARK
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
        assertEquals(AccentColor.presets.size, colors.size)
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
            appearance.value = appearance.value.copy(themeMode = ThemeMode.LIGHT, customAccentRgb = 0xFFFFFF)
        }
        compose.runOnIdle {
            assertTrue(tint.luminance() < 0.18f)
            appearance.value = appearance.value.copy(accent = AccentColor.SYSTEM)
        }
        compose.runOnIdle {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) assertEquals(dynamicLightColorScheme(context).primary, tint)
            else assertTrue(tint.luminance() < 0.18f)
            appearance.value = appearance.value.copy(themeMode = ThemeMode.DARK)
        }
        compose.runOnIdle {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) assertEquals(dynamicDarkColorScheme(context).primary, tint)
            else assertTrue(tint.luminance() > 0.18f)
        }
    }

    @Test fun normalAccentTextHasEnoughContrastOnCardsAndMenus() {
        for (dark in listOf(false, true)) {
            for (rgb in listOf(0x000000, 0xFFFFFF, 0x737373, 0x7D7D7D, 0x018FE5, 0xFFDDEE, 0x148128)) {
                val tones = AccentTones(Color(rgb or 0xFF000000.toInt()))
                for (choice in AccentColor.entries) {
                    val colors = SoundWaveColors(AppearanceSettings(themeMode = ThemeMode.SYSTEM).effectivePalette(dark), choice, system = tones, custom = tones)
                    for (surface in listOf(colors.surfaceBase, colors.surfaceElevated)) {
                        val a = colors.accent.luminance() + 0.05f
                        val b = surface.luminance() + 0.05f
                        assertTrue("$choice $rgb dark=$dark on $surface", maxOf(a, b) / minOf(a, b) >= 4.5f)
                    }
                }
            }
        }
    }

    @Test fun cachedPlaceholdersFollowLanguageButRealNamesAreUnchanged() {
        val legacy = parseCachedTracks(JSONArray("""[
            {"id":"1","title":"Недоступный трек","artist":"SoundCloud","restriction":"MISSING"},
            {"id":"2","title":"Original","artist":"Unknown","artistHandle":"@unknown"}
        ]"""))
        val real = checkNotNull(parseJsonTrack(JSONObject("""{"id":3,"title":"Недоступный трек",
            "user":{"username":"Unknown"}}""")))
        val stored = parseCachedTracks(encodeCachedTracks(legacy + real))
        val playlist = checkNotNull(parseJsonPlaylist(JSONObject("""{"id":4}""")))
        val language = mutableStateOf(AppLanguage.RUSSIAN)
        var labels = emptyList<String>()
        compose.setContent {
            SoundWaveTheme(AppearanceSettings(language = language.value)) {
                labels = listOf(
                    stored[0].displayTitle(), stored[1].displayArtist(), playlist.displayTitle(), displayCount(1500L),
                    stored[2].displayTitle(), stored[2].displayArtist(), playlist.copy(title = "Untitled playlist").displayTitle(),
                )
            }
        }
        val literal = listOf("Недоступный трек", "Unknown", "Untitled playlist")
        compose.runOnIdle {
            assertEquals(listOf("Недоступный трек", "Неизвестный артист", "Плейлист без названия", "1,5K") + literal, labels)
            language.value = AppLanguage.ENGLISH
        }
        compose.runOnIdle {
            assertEquals(listOf("Unavailable track", "Unknown artist", "Untitled playlist", "1.5K") + literal, labels)
        }
    }

    @Test fun wrongPreferenceTypesFallBackIndependently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val before = AppearanceSettings.load(context)
        val prefs = context.getSharedPreferences(UI_PREFS, 0)
        val chosen = AppearanceSettings(AppLanguage.ENGLISH, ThemeMode.LIGHT, accent = AccentColor.CUSTOM)
        try {
            chosen.save(context)
            prefs.edit().putString("app_custom_accent_rgb", "bad").apply()
            assertEquals(chosen, AppearanceSettings.load(context))
            prefs.edit().putInt("app_language", 0).putBoolean("app_theme_mode", false)
                .putInt("app_accent", 42).putInt("app_custom_accent_rgb", 0x238989).apply()
            assertEquals(AppearanceSettings(customAccentRgb = 0x238989), AppearanceSettings.load(context))
        } finally {
            before.save(context)
        }
    }

    @Test fun preferencesRoundTripAndMessagesUseTheSelectedLanguage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val before = AppearanceSettings.load(context)
        val chosen = AppearanceSettings(AppLanguage.ENGLISH, ThemeMode.SYSTEM, DarkPalette.GRUVBOX_DARK,
            LightPalette.GRUVBOX_LIGHT, AccentColor.CUSTOM, 0x018FE5, appIcon = AppIcon.SAGE, matchIconToTheme = true)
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
        assertEquals("1,25×", ru.speedLabel(1.25f))
        assertEquals("1.25×", en.speedLabel(1.25f))
        assertEquals("+2,5", ru.gainLabel(2.5f))
        assertEquals("+2.5", en.gainLabel(2.5f))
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
