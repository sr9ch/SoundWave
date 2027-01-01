package dev.soundwave.app.ui.state

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsTest {
    @Test fun legacyThemesMigrateToModeAndUniversalFamily() {
        assertEquals(AppearanceSettings(), AppearanceSettings.fromPreferences(emptyMap<String, Any>()))
        val expected = mapOf(
            "BLACK" to (ThemeMode.DARK to AppThemeFamily.CLASSIC),
            "WHITE" to (ThemeMode.LIGHT to AppThemeFamily.CLASSIC),
            "SYSTEM" to (ThemeMode.SYSTEM to AppThemeFamily.CLASSIC),
            "VANTABLACK" to (ThemeMode.DARK to AppThemeFamily.VANTA),
            "GRUVBOX" to (ThemeMode.DARK to AppThemeFamily.GRUVBOX),
            "CATPPUCCIN_MOCHA" to (ThemeMode.DARK to AppThemeFamily.CATPPUCCIN),
            "CATPPUCCIN_LATTE" to (ThemeMode.LIGHT to AppThemeFamily.CATPPUCCIN),
            "TOKYO_NIGHT" to (ThemeMode.DARK to AppThemeFamily.TOKYO_NIGHT),
            "NORD" to (ThemeMode.DARK to AppThemeFamily.NORD),
            "DRACULA" to (ThemeMode.DARK to AppThemeFamily.CLASSIC),
            "ROSE_PINE" to (ThemeMode.DARK to AppThemeFamily.CLASSIC),
        )
        for ((legacy, pair) in expected) {
            val loaded = AppearanceSettings.fromPreferences(mapOf("app_theme" to legacy, "app_accent" to "SAGE"))
            assertEquals(legacy, pair.first, loaded.themeMode)
            assertEquals(legacy, pair.second, loaded.themeFamily)
            assertEquals(AccentColor.SAGE, loaded.accent)
            assertEquals(AppIcon.DEFAULT, loaded.appIcon)
            assertFalse(loaded.matchIconToTheme)
        }
    }

    @Test fun legacySplitPalettesMigrateKeepingActiveVariantFamily() {
        val darkPref = AppearanceSettings.fromPreferences(
            mapOf(
                "app_theme_mode" to "DARK",
                "app_dark_palette" to "GRUVBOX_DARK",
                "app_light_palette" to "SOLARIZED_LIGHT",
            ),
        )
        assertEquals(ThemeMode.DARK, darkPref.themeMode)
        assertEquals(AppThemeFamily.GRUVBOX, darkPref.themeFamily)

        val lightPref = AppearanceSettings.fromPreferences(
            mapOf(
                "app_theme_mode" to "LIGHT",
                "app_dark_palette" to "DRACULA",
                "app_light_palette" to "CATPPUCCIN_LATTE",
            ),
        )
        assertEquals(ThemeMode.LIGHT, lightPref.themeMode)
        assertEquals(AppThemeFamily.CATPPUCCIN, lightPref.themeFamily)

        val removedLight = AppearanceSettings.fromPreferences(
            mapOf(
                "app_theme_mode" to "LIGHT",
                "app_dark_palette" to "VANTABLACK",
                "app_light_palette" to "SOLARIZED_LIGHT",
            ),
        )
        assertEquals(AppThemeFamily.CLASSIC, removedLight.themeFamily)

        val removedFallback = AppearanceSettings.fromPreferences(
            mapOf(
                "app_theme_mode" to "DARK",
                "app_dark_palette" to "ROSE_PINE",
                "app_light_palette" to "VANTAWHITE",
            ),
        )
        assertEquals(AppThemeFamily.CLASSIC, removedFallback.themeFamily)
    }

    @Test fun newKeysTakePrecedenceAndMalformedFieldsFallBackIndependently() {
        val values = mapOf(
            "app_theme_mode" to false,
            "app_theme_family" to "BROKEN",
            "app_accent" to "obsolete",
            "app_custom_accent_rgb" to 0x1000000,
            "app_icon" to "UNKNOWN",
            "app_icon_match_theme" to "true",
            "app_language" to "en",
        )
        assertEquals(AppearanceSettings(language = AppLanguage.ENGLISH), AppearanceSettings.fromPreferences(values))

        val mixed = AppearanceSettings.fromPreferences(
            mapOf(
                "app_theme" to "DRACULA",
                "app_theme_mode" to "SYSTEM",
                "app_theme_family" to "GRUVBOX",
                "app_dark_palette" to "VANTABLACK",
                "app_icon_match_theme" to true,
            ),
        )
        assertEquals(ThemeMode.SYSTEM, mixed.themeMode)
        assertEquals(AppThemeFamily.GRUVBOX, mixed.themeFamily)
        assertEquals(AppIcon.GRUVBOX, mixed.activeIcon(systemDark = true))
        assertEquals(AppIcon.GRUVBOX_LIGHT, mixed.activeIcon(systemDark = false))
    }

    @Test fun preferencesRoundTripAndCleanUpLegacySplitKeys() {
        val values = mutableMapOf<String, Any>(
            "app_dark_palette" to "DRACULA",
            "app_light_palette" to "SOLARIZED_LIGHT",
        )
        val type = SharedPreferences.Editor::class.java
        val editor = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when {
                method.name == "remove" -> values.remove(args[0] as String)
                method.name.startsWith("put") -> values[args[0] as String] = args[1]
                else -> error("Unexpected editor method ${method.name}")
            }
            proxy
        } as SharedPreferences.Editor
        val settings = AppearanceSettings(
            language = AppLanguage.ENGLISH,
            themeMode = ThemeMode.SYSTEM,
            themeFamily = AppThemeFamily.VANTA,
            accent = AccentColor.THEME,
            customAccentRgb = 0x123456,
            appIcon = AppIcon.BLUE,
            matchIconToTheme = true,
        )
        settings.writeTo(editor)
        assertEquals("SYSTEM", values["app_theme_mode"])
        assertEquals("VANTA", values["app_theme_family"])
        assertFalse(values.containsKey("app_dark_palette"))
        assertFalse(values.containsKey("app_light_palette"))
        assertEquals("BLUE", values["app_icon"])
        assertEquals(true, values["app_icon_match_theme"])
        assertEquals(settings, AppearanceSettings.fromPreferences(values))
        AppearanceSettings().writeTo(editor)
        assertEquals(AppearanceSettings(), AppearanceSettings.fromPreferences(values))
    }

    @Test fun switchingModePreservesUniversalThemeFamilyAndUpdatesMatchingIcon() {
        val manual = AppearanceSettings(accent = AccentColor.CUSTOM, appIcon = AppIcon.SAGE)
        val gruvbox = manual.selectTheme(AppThemeFamily.GRUVBOX)
        assertEquals(AppThemeFamily.GRUVBOX, gruvbox.themeFamily)
        assertEquals(AccentColor.THEME, gruvbox.accent)
        assertEquals(AppThemeFamily.GRUVBOX, gruvbox.selectMode(ThemeMode.LIGHT).themeFamily)
        assertEquals(AppThemeFamily.GRUVBOX, gruvbox.selectMode(ThemeMode.SYSTEM).themeFamily)
        assertEquals(AppIcon.SAGE, gruvbox.activeIcon(systemDark = true))
        assertEquals(AppIcon.SAGE, gruvbox.activeIcon(systemDark = false))

        val matched = gruvbox.copy(themeMode = ThemeMode.SYSTEM, matchIconToTheme = true)
        assertTrue(matched.isDark(systemDark = true))
        assertFalse(matched.isDark(systemDark = false))
        assertEquals(AppIcon.GRUVBOX, matched.activeIcon(systemDark = true))
        assertEquals(AppIcon.GRUVBOX_LIGHT, matched.activeIcon(systemDark = false))
        assertEquals(AppIcon.GRUVBOX, matched.selectMode(ThemeMode.DARK).activeIcon(systemDark = false))
        assertEquals(AppIcon.GRUVBOX_LIGHT, matched.selectMode(ThemeMode.LIGHT).activeIcon(systemDark = true))

        assertEquals(AccentColor.CUSTOM, manual.selectTheme(AppThemeFamily.CLASSIC).accent)
        assertEquals(6, AppThemeFamily.entries.size)
    }

    @Test fun presetGroupsAreCompleteAndDisjoint() {
        val groups = AccentColor.presets.groupBy { it.group }
        assertEquals(listOf(AccentColor.ORANGE, AccentColor.BLUE, AccentColor.SAGE, AccentColor.LAVENDER,
            AccentColor.ROSE, AccentColor.MONO), groups[AccentGroup.CLASSIC])
        assertEquals(listOf(AccentColor.CRIMSON, AccentColor.CORAL, AccentColor.AMBER, AccentColor.GOLD,
            AccentColor.PEACH), groups[AccentGroup.WARM])
        assertEquals(listOf(AccentColor.EMERALD, AccentColor.TEAL, AccentColor.CYAN, AccentColor.INDIGO,
            AccentColor.VIOLET, AccentColor.MAGENTA), groups[AccentGroup.COOL])
        val all = groups.values.flatten() + listOf(AccentColor.THEME, AccentColor.SYSTEM, AccentColor.CUSTOM)
        assertEquals(AccentColor.entries.toSet(), all.toSet())
        assertEquals(all.size, all.distinct().size)
    }

    @Test fun failedEnableLeavesTheOldAliasAlone() {
        val writes = mutableListOf<Pair<AppIcon, Boolean>>()
        assertThrows(IllegalStateException::class.java) {
            AppIconManager.switchTo(AppIcon.GRUVBOX, { it == AppIcon.DEFAULT }) { icon, on -> writes += icon to on }
        }
        assertEquals(listOf(AppIcon.GRUVBOX to true), writes)
    }

    @Test fun launcherAlwaysHasAnEntryAndRepeatedSelectionIsANoOp() {
        val enabled = mutableSetOf(AppIcon.DEFAULT)
        val writes = mutableListOf<Pair<AppIcon, Boolean>>()
        fun change(target: AppIcon) = AppIconManager.switchTo(target, enabled::contains) { icon, on ->
            if (on) enabled.add(icon) else enabled.remove(icon)
            writes += icon to on
            assertTrue(enabled.isNotEmpty())
        }
        change(AppIcon.DEFAULT)
        assertTrue(writes.isEmpty())
        for (icon in AppIcon.entries.drop(1) + AppIcon.DEFAULT) {
            val previous = enabled.single()
            change(icon)
            change(icon)
            assertEquals(listOf(icon to true, previous to false), writes)
            assertEquals(icon, enabled.single())
            writes.clear()
        }
        enabled += AppIcon.ROSE
        change(AppIcon.DEFAULT)
        assertEquals(listOf(AppIcon.ROSE to false), writes)
    }
}
