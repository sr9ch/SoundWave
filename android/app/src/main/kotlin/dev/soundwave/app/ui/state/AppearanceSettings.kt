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

enum class AppTheme(@get:StringRes val label: Int, val icon: AppIcon) {
    BLACK(R.string.theme_black, AppIcon.DEFAULT),
    WHITE(R.string.theme_white, AppIcon.WHITE),
    SYSTEM(R.string.theme_system, AppIcon.DEFAULT),
    VANTABLACK(R.string.theme_vantablack, AppIcon.VANTABLACK),
    GRUVBOX(R.string.theme_gruvbox, AppIcon.GRUVBOX),
    CATPPUCCIN_MOCHA(R.string.theme_catppuccin_mocha, AppIcon.CATPPUCCIN),
    CATPPUCCIN_LATTE(R.string.theme_catppuccin_latte, AppIcon.CATPPUCCIN),
    TOKYO_NIGHT(R.string.theme_tokyo_night, AppIcon.TOKYO_NIGHT),
    NORD(R.string.theme_nord, AppIcon.NORD),
    DRACULA(R.string.theme_dracula, AppIcon.DRACULA),
    ROSE_PINE(R.string.theme_rose_pine, AppIcon.ROSE_PINE);

    companion object {
        val basic = listOf(BLACK, WHITE, SYSTEM)
        val collection = entries - basic.toSet()
    }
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
    val theme: AppTheme = AppTheme.BLACK,
    val accent: AccentColor = AccentColor.ORANGE,
    // Keep the original RGB, not the shade adjusted for a particular background.
    val customAccentRgb: Int = DEFAULT_CUSTOM_RGB,
    val appIcon: AppIcon = AppIcon.DEFAULT,
    val matchIconToTheme: Boolean = false,
) {
    // Keep the manual choice so turning off theme matching restores it.
    val effectiveIcon: AppIcon get() = if (matchIconToTheme) theme.icon else appIcon

    fun selectTheme(theme: AppTheme) = copy(
        theme = theme,
        accent = if (theme in AppTheme.basic) accent else AccentColor.THEME,
    )

    fun save(context: Context) {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            writeTo(this)
        }
    }

    internal fun writeTo(editor: SharedPreferences.Editor) {
        with(editor) {
            putString(LANGUAGE, language.tag)
            putString(THEME, theme.name)
            putString(ACCENT, accent.name)
            putInt(CUSTOM_RGB, customAccentRgb)
            putString(ICON, appIcon.name)
            putBoolean(MATCH_ICON, matchIconToTheme)
        }
    }

    companion object {
        internal const val LANGUAGE = "app_language"
        private const val THEME = "app_theme"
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
            val theme = values[THEME] as? String
            val accent = values[ACCENT] as? String
            return AppearanceSettings(
                language = AppLanguage.entries.find { it.tag == language } ?: AppLanguage.RUSSIAN,
                theme = AppTheme.entries.find { it.name == theme } ?: AppTheme.BLACK,
                accent = AccentColor.entries.find { it.name == accent } ?: AccentColor.ORANGE,
                appIcon = AppIcon.entries.find { it.name == values[ICON] } ?: AppIcon.DEFAULT,
                matchIconToTheme = values[MATCH_ICON] as? Boolean ?: false,
                customAccentRgb = (values[CUSTOM_RGB] as? Int)?.takeIf { it in 0..0xFFFFFF } ?: DEFAULT_CUSTOM_RGB,
            )
        }
    }
}

internal const val UI_PREFS = "sc_ui_prefs"
