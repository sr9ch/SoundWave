package dev.soundwave.app.ui.state

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.core.content.edit
import dev.soundwave.app.R
import java.util.Locale

enum class AppLanguage(val tag: String) {
    RUSSIAN("ru"), ENGLISH("en");

    fun resources(context: Context): Resources {
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return context.createConfigurationContext(config).resources
    }
}

enum class ThemeMode(@get:StringRes val label: Int) {
    DARK(R.string.mode_dark),
    LIGHT(R.string.mode_light),
    SYSTEM(R.string.theme_system),
}

enum class DarkPalette(@get:StringRes val label: Int, val icon: AppIcon) {
    CLASSIC(R.string.palette_classic_dark, AppIcon.DEFAULT),
    VANTABLACK(R.string.theme_vantablack, AppIcon.VANTABLACK),
    GRUVBOX_DARK(R.string.theme_gruvbox_dark, AppIcon.GRUVBOX),
    CATPPUCCIN_MOCHA(R.string.theme_catppuccin_mocha, AppIcon.CATPPUCCIN),
    TOKYO_NIGHT(R.string.theme_tokyo_night, AppIcon.TOKYO_NIGHT),
    NORD(R.string.theme_nord, AppIcon.NORD),
    DRACULA(R.string.theme_dracula, AppIcon.DRACULA),
    ROSE_PINE(R.string.theme_rose_pine, AppIcon.ROSE_PINE),
}

enum class LightPalette(@get:StringRes val label: Int, val icon: AppIcon) {
    CLASSIC(R.string.palette_classic_light, AppIcon.WHITE),
    VANTAWHITE(R.string.theme_vantawhite, AppIcon.VANTAWHITE),
    GRUVBOX_LIGHT(R.string.theme_gruvbox_light, AppIcon.GRUVBOX_LIGHT),
    CATPPUCCIN_LATTE(R.string.theme_catppuccin_latte, AppIcon.CATPPUCCIN),
    ROSE_PINE_DAWN(R.string.theme_rose_pine_dawn, AppIcon.ROSE_PINE),
    TOKYO_NIGHT_DAY(R.string.theme_tokyo_night_day, AppIcon.TOKYO_NIGHT),
    NORD_LIGHT(R.string.theme_nord_light, AppIcon.NORD),
    SOLARIZED_LIGHT(R.string.theme_solarized_light, AppIcon.DEFAULT),
}

enum class AccentGroup(@get:StringRes val label: Int) {
    CLASSIC(R.string.accent_classic), WARM(R.string.accent_warm), COOL(R.string.accent_cool),
}

enum class AccentColor(@get:StringRes val label: Int, val group: AccentGroup? = null) {
    ORANGE(R.string.orange, AccentGroup.CLASSIC),
    BLUE(R.string.blue, AccentGroup.CLASSIC),
    SAGE(R.string.sage, AccentGroup.CLASSIC),
    LAVENDER(R.string.lavender, AccentGroup.CLASSIC),
    ROSE(R.string.rose, AccentGroup.CLASSIC),
    MONO(R.string.accent_mono, AccentGroup.CLASSIC),
    CRIMSON(R.string.accent_crimson, AccentGroup.WARM),
    CORAL(R.string.accent_coral, AccentGroup.WARM),
    AMBER(R.string.accent_amber, AccentGroup.WARM),
    GOLD(R.string.accent_gold, AccentGroup.WARM),
    PEACH(R.string.accent_peach, AccentGroup.WARM),
    EMERALD(R.string.accent_emerald, AccentGroup.COOL),
    TEAL(R.string.accent_teal, AccentGroup.COOL),
    CYAN(R.string.accent_cyan, AccentGroup.COOL),
    INDIGO(R.string.accent_indigo, AccentGroup.COOL),
    VIOLET(R.string.accent_violet, AccentGroup.COOL),
    MAGENTA(R.string.accent_magenta, AccentGroup.COOL),
    THEME(R.string.accent_theme), SYSTEM(R.string.accent_system), CUSTOM(R.string.accent_custom);

    companion object {
        val presets = entries.filter { it.group != null }
    }
}

data class AppearanceSettings(
    val language: AppLanguage = AppLanguage.RUSSIAN,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val darkPalette: DarkPalette = DarkPalette.CLASSIC,
    val lightPalette: LightPalette = LightPalette.CLASSIC,
    val accent: AccentColor = AccentColor.ORANGE,
    // Keep the original RGB, not the shade adjusted for a particular background.
    val customAccentRgb: Int = DEFAULT_CUSTOM_RGB,
    val appIcon: AppIcon = AppIcon.DEFAULT,
    val matchIconToTheme: Boolean = false,
) {
    fun isDark(systemDark: Boolean): Boolean = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }

    fun activeIcon(systemDark: Boolean): AppIcon {
        if (!matchIconToTheme) return appIcon
        return if (isDark(systemDark)) darkPalette.icon else lightPalette.icon
    }

    // Keep the manual choice so turning off theme matching restores it.
    val effectiveIcon: AppIcon get() = activeIcon(systemDark = themeMode != ThemeMode.LIGHT)

    fun selectMode(mode: ThemeMode) = copy(themeMode = mode)

    fun selectDarkPalette(palette: DarkPalette) = copy(
        darkPalette = palette,
        accent = if (palette == DarkPalette.CLASSIC) accent else AccentColor.THEME,
    )

    fun selectLightPalette(palette: LightPalette) = copy(
        lightPalette = palette,
        accent = if (palette == LightPalette.CLASSIC) accent else AccentColor.THEME,
    )

    fun save(context: Context) {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            writeTo(this)
        }
    }

    internal fun writeTo(editor: SharedPreferences.Editor) {
        with(editor) {
            putString(LANGUAGE, language.tag)
            putString(THEME_MODE, themeMode.name)
            putString(DARK_PALETTE, darkPalette.name)
            putString(LIGHT_PALETTE, lightPalette.name)
            putString(ACCENT, accent.name)
            putInt(CUSTOM_RGB, customAccentRgb)
            putString(ICON, appIcon.name)
            putBoolean(MATCH_ICON, matchIconToTheme)
        }
    }

    companion object {
        internal const val LANGUAGE = "app_language"
        private const val LEGACY_THEME = "app_theme"
        private const val THEME_MODE = "app_theme_mode"
        private const val DARK_PALETTE = "app_dark_palette"
        private const val LIGHT_PALETTE = "app_light_palette"
        private const val ACCENT = "app_accent"
        private const val CUSTOM_RGB = "app_custom_accent_rgb"
        private const val ICON = "app_icon"
        private const val MATCH_ICON = "app_icon_match_theme"
        private const val DEFAULT_CUSTOM_RGB = 0xFF5500

        fun load(context: Context): AppearanceSettings =
            fromPreferences(context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).all)

        internal fun fromPreferences(values: Map<String, *>): AppearanceSettings {
            // A stale or malformed preference must not prevent either the UI or playback service starting.
            val language = values[LANGUAGE] as? String
            val accent = values[ACCENT] as? String
            val rawMode = values[THEME_MODE] as? String
            val rawDark = values[DARK_PALETTE] as? String
            val rawLight = values[LIGHT_PALETTE] as? String
            val hasNewTheme = rawMode != null || rawDark != null || rawLight != null
            val (mode, dark, light) = if (hasNewTheme) {
                Triple(
                    ThemeMode.entries.find { it.name == rawMode } ?: ThemeMode.DARK,
                    DarkPalette.entries.find { it.name == rawDark } ?: DarkPalette.CLASSIC,
                    LightPalette.entries.find { it.name == rawLight } ?: LightPalette.CLASSIC,
                )
            } else {
                migrateLegacyTheme(values[LEGACY_THEME] as? String)
            }
            return AppearanceSettings(
                language = AppLanguage.entries.find { it.tag == language } ?: AppLanguage.RUSSIAN,
                themeMode = mode,
                darkPalette = dark,
                lightPalette = light,
                accent = AccentColor.entries.find { it.name == accent } ?: AccentColor.ORANGE,
                appIcon = AppIcon.entries.find { it.name == values[ICON] } ?: AppIcon.DEFAULT,
                matchIconToTheme = values[MATCH_ICON] as? Boolean ?: false,
                customAccentRgb = (values[CUSTOM_RGB] as? Int)?.takeIf { it in 0..0xFFFFFF } ?: DEFAULT_CUSTOM_RGB,
            )
        }

        private fun migrateLegacyTheme(legacy: String?): Triple<ThemeMode, DarkPalette, LightPalette> = when (legacy) {
            "WHITE" -> Triple(ThemeMode.LIGHT, DarkPalette.CLASSIC, LightPalette.CLASSIC)
            "SYSTEM" -> Triple(ThemeMode.SYSTEM, DarkPalette.CLASSIC, LightPalette.CLASSIC)
            "VANTABLACK" -> Triple(ThemeMode.DARK, DarkPalette.VANTABLACK, LightPalette.CLASSIC)
            "GRUVBOX" -> Triple(ThemeMode.DARK, DarkPalette.GRUVBOX_DARK, LightPalette.CLASSIC)
            "CATPPUCCIN_MOCHA" -> Triple(ThemeMode.DARK, DarkPalette.CATPPUCCIN_MOCHA, LightPalette.CLASSIC)
            "CATPPUCCIN_LATTE" -> Triple(ThemeMode.LIGHT, DarkPalette.CLASSIC, LightPalette.CATPPUCCIN_LATTE)
            "TOKYO_NIGHT" -> Triple(ThemeMode.DARK, DarkPalette.TOKYO_NIGHT, LightPalette.CLASSIC)
            "NORD" -> Triple(ThemeMode.DARK, DarkPalette.NORD, LightPalette.CLASSIC)
            "DRACULA" -> Triple(ThemeMode.DARK, DarkPalette.DRACULA, LightPalette.CLASSIC)
            "ROSE_PINE" -> Triple(ThemeMode.DARK, DarkPalette.ROSE_PINE, LightPalette.CLASSIC)
            else -> Triple(ThemeMode.DARK, DarkPalette.CLASSIC, LightPalette.CLASSIC)
        }
    }
}

internal const val UI_PREFS = "sc_ui_prefs"
