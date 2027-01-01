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

enum class AppThemeFamily(
    @get:StringRes val familyLabel: Int,
    @get:StringRes val darkLabel: Int,
    @get:StringRes val lightLabel: Int,
    val darkIcon: AppIcon,
    val lightIcon: AppIcon,
) {
    CLASSIC(R.string.palette_classic, R.string.palette_classic_dark, R.string.palette_classic_light, AppIcon.DEFAULT, AppIcon.WHITE),
    VANTA(R.string.theme_vanta, R.string.theme_vantablack, R.string.theme_vantawhite, AppIcon.VANTABLACK, AppIcon.VANTAWHITE),
    GRUVBOX(R.string.theme_gruvbox, R.string.theme_gruvbox_dark, R.string.theme_gruvbox_light, AppIcon.GRUVBOX, AppIcon.GRUVBOX_LIGHT),
    CATPPUCCIN(R.string.icon_catppuccin, R.string.theme_catppuccin_mocha, R.string.theme_catppuccin_latte, AppIcon.CATPPUCCIN, AppIcon.CATPPUCCIN),
    TOKYO_NIGHT(R.string.theme_tokyo_night, R.string.theme_tokyo_night, R.string.theme_tokyo_night_day, AppIcon.TOKYO_NIGHT, AppIcon.TOKYO_NIGHT),
    NORD(R.string.theme_nord, R.string.theme_nord, R.string.theme_nord_light, AppIcon.NORD, AppIcon.NORD);

    @StringRes
    fun variantLabel(dark: Boolean): Int = if (dark) darkLabel else lightLabel

    fun icon(dark: Boolean): AppIcon = if (dark) darkIcon else lightIcon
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
    val themeFamily: AppThemeFamily = AppThemeFamily.CLASSIC,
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
        return themeFamily.icon(isDark(systemDark))
    }

    // Keep the manual choice so turning off theme matching restores it.
    val effectiveIcon: AppIcon get() = activeIcon(systemDark = themeMode != ThemeMode.LIGHT)

    fun selectMode(mode: ThemeMode) = copy(themeMode = mode)

    fun selectTheme(family: AppThemeFamily) = copy(
        themeFamily = family,
        accent = if (family == AppThemeFamily.CLASSIC) accent else AccentColor.THEME,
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
            putString(THEME_FAMILY, themeFamily.name)
            remove(LEGACY_DARK_PALETTE)
            remove(LEGACY_LIGHT_PALETTE)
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
        private const val THEME_FAMILY = "app_theme_family"
        private const val LEGACY_DARK_PALETTE = "app_dark_palette"
        private const val LEGACY_LIGHT_PALETTE = "app_light_palette"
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
            val rawFamily = values[THEME_FAMILY] as? String
            val rawDark = values[LEGACY_DARK_PALETTE] as? String
            val rawLight = values[LEGACY_LIGHT_PALETTE] as? String
            val hasNewKeys = rawMode != null || rawFamily != null || rawDark != null || rawLight != null
            val (mode, family) = if (hasNewKeys) {
                val resolvedMode = ThemeMode.entries.find { it.name == rawMode } ?: ThemeMode.DARK
                val resolvedFamily = AppThemeFamily.entries.find { it.name == rawFamily }
                    ?: migrateLegacyPalettePair(resolvedMode, rawDark, rawLight)
                resolvedMode to resolvedFamily
            } else {
                migrateLegacyTheme(values[LEGACY_THEME] as? String)
            }
            return AppearanceSettings(
                language = AppLanguage.entries.find { it.tag == language } ?: AppLanguage.RUSSIAN,
                themeMode = mode,
                themeFamily = family,
                accent = AccentColor.entries.find { it.name == accent } ?: AccentColor.ORANGE,
                appIcon = AppIcon.entries.find { it.name == values[ICON] } ?: AppIcon.DEFAULT,
                matchIconToTheme = values[MATCH_ICON] as? Boolean ?: false,
                customAccentRgb = (values[CUSTOM_RGB] as? Int)?.takeIf { it in 0..0xFFFFFF } ?: DEFAULT_CUSTOM_RGB,
            )
        }

        private fun migrateLegacyPalettePair(mode: ThemeMode, rawDark: String?, rawLight: String?): AppThemeFamily {
            val primary = if (mode == ThemeMode.LIGHT) rawLight else rawDark
            val secondary = if (mode == ThemeMode.LIGHT) rawDark else rawLight
            return mapLegacyPalette(primary) ?: mapLegacyPalette(secondary) ?: AppThemeFamily.CLASSIC
        }

        private fun mapLegacyPalette(raw: String?): AppThemeFamily? = when (raw) {
            "CLASSIC" -> AppThemeFamily.CLASSIC
            "VANTABLACK", "VANTAWHITE" -> AppThemeFamily.VANTA
            "GRUVBOX_DARK", "GRUVBOX_LIGHT" -> AppThemeFamily.GRUVBOX
            "CATPPUCCIN_MOCHA", "CATPPUCCIN_LATTE" -> AppThemeFamily.CATPPUCCIN
            "TOKYO_NIGHT", "TOKYO_NIGHT_DAY" -> AppThemeFamily.TOKYO_NIGHT
            "NORD", "NORD_LIGHT" -> AppThemeFamily.NORD
            "DRACULA", "ROSE_PINE", "ROSE_PINE_DAWN", "SOLARIZED_LIGHT" -> AppThemeFamily.CLASSIC
            else -> null
        }

        private fun migrateLegacyTheme(legacy: String?): Pair<ThemeMode, AppThemeFamily> = when (legacy) {
            "WHITE" -> ThemeMode.LIGHT to AppThemeFamily.CLASSIC
            "SYSTEM" -> ThemeMode.SYSTEM to AppThemeFamily.CLASSIC
            "VANTABLACK" -> ThemeMode.DARK to AppThemeFamily.VANTA
            "GRUVBOX" -> ThemeMode.DARK to AppThemeFamily.GRUVBOX
            "CATPPUCCIN_MOCHA" -> ThemeMode.DARK to AppThemeFamily.CATPPUCCIN
            "CATPPUCCIN_LATTE" -> ThemeMode.LIGHT to AppThemeFamily.CATPPUCCIN
            "TOKYO_NIGHT" -> ThemeMode.DARK to AppThemeFamily.TOKYO_NIGHT
            "NORD" -> ThemeMode.DARK to AppThemeFamily.NORD
            else -> ThemeMode.DARK to AppThemeFamily.CLASSIC
        }
    }
}

internal const val UI_PREFS = "sc_ui_prefs"
