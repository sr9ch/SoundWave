package dev.soundwave.app.ui.state

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsTest {
    @Test fun legacyThemesMigrateToModeAndPalettes() {
        assertEquals(AppearanceSettings(), AppearanceSettings.fromPreferences(emptyMap<String, Any>()))
        val expected = mapOf(
            "BLACK" to Triple(ThemeMode.DARK, DarkPalette.CLASSIC, LightPalette.CLASSIC),
            "WHITE" to Triple(ThemeMode.LIGHT, DarkPalette.CLASSIC, LightPalette.CLASSIC),
            "SYSTEM" to Triple(ThemeMode.SYSTEM, DarkPalette.CLASSIC, LightPalette.CLASSIC),
            "VANTABLACK" to Triple(ThemeMode.DARK, DarkPalette.VANTABLACK, LightPalette.CLASSIC),
            "GRUVBOX" to Triple(ThemeMode.DARK, DarkPalette.GRUVBOX_DARK, LightPalette.CLASSIC),
            "CATPPUCCIN_MOCHA" to Triple(ThemeMode.DARK, DarkPalette.CATPPUCCIN_MOCHA, LightPalette.CLASSIC),
            "CATPPUCCIN_LATTE" to Triple(ThemeMode.LIGHT, DarkPalette.CLASSIC, LightPalette.CATPPUCCIN_LATTE),
            "TOKYO_NIGHT" to Triple(ThemeMode.DARK, DarkPalette.TOKYO_NIGHT, LightPalette.CLASSIC),
            "NORD" to Triple(ThemeMode.DARK, DarkPalette.NORD, LightPalette.CLASSIC),
            "DRACULA" to Triple(ThemeMode.DARK, DarkPalette.DRACULA, LightPalette.CLASSIC),
            "ROSE_PINE" to Triple(ThemeMode.DARK, DarkPalette.ROSE_PINE, LightPalette.CLASSIC),
        )
        for ((legacy, triple) in expected) {
            val loaded = AppearanceSettings.fromPreferences(mapOf("app_theme" to legacy, "app_accent" to "SAGE"))
            assertEquals(legacy, triple.first, loaded.themeMode)
            assertEquals(legacy, triple.second, loaded.darkPalette)
            assertEquals(legacy, triple.third, loaded.lightPalette)
            assertEquals(AccentColor.SAGE, loaded.accent)
            assertEquals(AppIcon.DEFAULT, loaded.appIcon)
            assertFalse(loaded.matchIconToTheme)
        }
    }

    @Test fun newKeysTakePrecedenceAndMalformedFieldsFallBackIndependently() {
        val values = mapOf(
            "app_theme_mode" to false,
            "app_dark_palette" to "BROKEN",
            "app_light_palette" to 123,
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
                "app_dark_palette" to "GRUVBOX_DARK",
                "app_light_palette" to "GRUVBOX_LIGHT",
                "app_icon_match_theme" to true,
            ),
        )
        assertEquals(ThemeMode.SYSTEM, mixed.themeMode)
        assertEquals(DarkPalette.GRUVBOX_DARK, mixed.darkPalette)
        assertEquals(LightPalette.GRUVBOX_LIGHT, mixed.lightPalette)
        assertEquals(AppIcon.GRUVBOX, mixed.activeIcon(systemDark = true))
        assertEquals(AppIcon.GRUVBOX_LIGHT, mixed.activeIcon(systemDark = false))
    }

    @Test fun preferencesRoundTripIncludingSeparatePalettesAndIcons() {
        val values = mutableMapOf<String, Any>()
        val type = SharedPreferences.Editor::class.java
        val editor = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            check(method.name.startsWith("put"))
            values[args[0] as String] = args[1]
            proxy
        } as SharedPreferences.Editor
        val settings = AppearanceSettings(
            language = AppLanguage.ENGLISH,
            themeMode = ThemeMode.SYSTEM,
            darkPalette = DarkPalette.VANTABLACK,
            lightPalette = LightPalette.VANTAWHITE,
            accent = AccentColor.THEME,
            customAccentRgb = 0x123456,
            appIcon = AppIcon.BLUE,
            matchIconToTheme = true,
        )
        settings.writeTo(editor)
        assertEquals("SYSTEM", values["app_theme_mode"])
        assertEquals("VANTABLACK", values["app_dark_palette"])
        assertEquals("VANTAWHITE", values["app_light_palette"])
        assertEquals("BLUE", values["app_icon"])
        assertEquals(true, values["app_icon_match_theme"])
        assertEquals(settings, AppearanceSettings.fromPreferences(values))
        AppearanceSettings().writeTo(editor)
        assertEquals(AppearanceSettings(), AppearanceSettings.fromPreferences(values))
    }

    @Test fun paletteSelectionUpdatesThemeAccentAndRespectsMode() {
        val manual = AppearanceSettings(accent = AccentColor.CUSTOM, appIcon = AppIcon.SAGE)
        val gruvbox = manual.selectDarkPalette(DarkPalette.GRUVBOX_DARK).selectLightPalette(LightPalette.GRUVBOX_LIGHT)
        assertEquals(DarkPalette.GRUVBOX_DARK, gruvbox.darkPalette)
        assertEquals(LightPalette.GRUVBOX_LIGHT, gruvbox.lightPalette)
        assertEquals(AccentColor.THEME, gruvbox.accent)
        assertEquals(AppIcon.SAGE, gruvbox.activeIcon(systemDark = true))
        assertEquals(AppIcon.SAGE, gruvbox.activeIcon(systemDark = false))

        val matched = gruvbox.copy(themeMode = ThemeMode.SYSTEM, matchIconToTheme = true)
        assertTrue(matched.isDark(systemDark = true))
        assertFalse(matched.isDark(systemDark = false))
        assertEquals(AppIcon.GRUVBOX, matched.activeIcon(systemDark = true))
        assertEquals(AppIcon.GRUVBOX_LIGHT, matched.activeIcon(systemDark = false))
        assertEquals(AppIcon.GRUVBOX, matched.selectMode(ThemeMode.DARK).activeIcon(systemDark = false))
        assertEquals(AppIcon.GRUVBOX_LIGHT, matched.selectMode(ThemeMode.LIGHT).activeIcon(systemDark = true))

        assertEquals(AccentColor.CUSTOM, manual.selectDarkPalette(DarkPalette.CLASSIC).accent)
        assertEquals(AccentColor.CUSTOM, manual.selectLightPalette(LightPalette.CLASSIC).accent)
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
