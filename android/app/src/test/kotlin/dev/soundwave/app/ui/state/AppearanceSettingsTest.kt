package dev.soundwave.app.ui.state

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsTest {
    @Test fun oldNamesLoadWithoutNewKeys() {
        assertEquals(AppearanceSettings(), AppearanceSettings.fromPreferences(emptyMap<String, Any>()))
        for (theme in listOf("BLACK", "WHITE", "SYSTEM")) {
            for (accent in listOf("ORANGE", "BLUE", "SAGE", "LAVENDER", "ROSE", "SYSTEM", "CUSTOM")) {
                val loaded = AppearanceSettings.fromPreferences(mapOf("app_theme" to theme, "app_accent" to accent))
                assertEquals(theme, loaded.theme.name)
                assertEquals(accent, loaded.accent.name)
                assertEquals(AppIcon.DEFAULT, loaded.appIcon)
                assertFalse(loaded.matchIconToTheme)
            }
        }
    }

    @Test fun malformedFieldsFallBackIndependently() {
        val values = mapOf("app_theme" to false, "app_accent" to "obsolete", "app_custom_accent_rgb" to 0x1000000,
            "app_icon" to "UNKNOWN", "app_icon_match_theme" to "true", "app_language" to "en")
        assertEquals(AppearanceSettings(language = AppLanguage.ENGLISH), AppearanceSettings.fromPreferences(values))
        val mixed = AppearanceSettings.fromPreferences(mapOf("app_icon" to 42, "app_icon_match_theme" to true, "app_theme" to "NORD"))
        assertEquals(AppIcon.DEFAULT, mixed.appIcon)
        assertEquals(AppIcon.NORD, mixed.effectiveIcon)
    }

    @Test fun preferencesRoundTripIncludingManualIconAndMatching() {
        val values = mutableMapOf<String, Any>()
        val type = SharedPreferences.Editor::class.java
        val editor = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            check(method.name.startsWith("put"))
            values[args[0] as String] = args[1]
            proxy
        } as SharedPreferences.Editor
        val settings = AppearanceSettings(AppLanguage.ENGLISH, AppTheme.CATPPUCCIN_LATTE, AccentColor.THEME,
            customAccentRgb = 0x123456, appIcon = AppIcon.BLUE, matchIconToTheme = true)
        settings.writeTo(editor)
        assertEquals("BLUE", values["app_icon"])
        assertEquals(true, values["app_icon_match_theme"])
        assertEquals(settings, AppearanceSettings.fromPreferences(values))
        AppearanceSettings().writeTo(editor)
        assertEquals(AppearanceSettings(), AppearanceSettings.fromPreferences(values))
    }

    @Test fun themeSelectionRespectsOverridesAndMapsEveryIcon() {
        val manual = AppearanceSettings(accent = AccentColor.CUSTOM, appIcon = AppIcon.SAGE)
        val expected = mapOf(
            AppTheme.BLACK to AppIcon.DEFAULT, AppTheme.SYSTEM to AppIcon.DEFAULT, AppTheme.WHITE to AppIcon.WHITE,
            AppTheme.VANTABLACK to AppIcon.VANTABLACK, AppTheme.GRUVBOX to AppIcon.GRUVBOX,
            AppTheme.CATPPUCCIN_MOCHA to AppIcon.CATPPUCCIN, AppTheme.CATPPUCCIN_LATTE to AppIcon.CATPPUCCIN,
            AppTheme.TOKYO_NIGHT to AppIcon.TOKYO_NIGHT, AppTheme.NORD to AppIcon.NORD,
            AppTheme.DRACULA to AppIcon.DRACULA, AppTheme.ROSE_PINE to AppIcon.ROSE_PINE,
        )
        for (theme in AppTheme.entries) {
            val chosen = manual.selectTheme(theme)
            assertEquals(AppIcon.SAGE, chosen.effectiveIcon)
            assertEquals(expected[theme], chosen.copy(matchIconToTheme = true).effectiveIcon)
            val basic = theme in listOf(AppTheme.BLACK, AppTheme.WHITE, AppTheme.SYSTEM)
            assertEquals(if (basic) AccentColor.CUSTOM else AccentColor.THEME, chosen.accent)
            assertEquals(chosen.accent, chosen.selectTheme(AppTheme.BLACK).accent)
        }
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
