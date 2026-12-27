package dev.soundwave.app.ui.state

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.core.content.edit
import java.util.Locale

enum class AppLanguage(val tag: String) {
    RUSSIAN("ru"), ENGLISH("en");

    fun resources(context: Context): Resources {
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return context.createConfigurationContext(config).resources
    }
}

enum class AppTheme { BLACK, WHITE, SYSTEM }
enum class AccentColor {
    ORANGE, BLUE, SAGE, LAVENDER, ROSE, SYSTEM, CUSTOM;

    companion object {
        val presets = entries.filterNot { it == SYSTEM || it == CUSTOM }
    }
}

data class AppearanceSettings(
    val language: AppLanguage = AppLanguage.RUSSIAN,
    val theme: AppTheme = AppTheme.BLACK,
    val accent: AccentColor = AccentColor.ORANGE,
    // Keep the original RGB, not the shade adjusted for a particular background.
    val customAccentRgb: Int = DEFAULT_CUSTOM_RGB,
) {
    fun save(context: Context) {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit {
            putString(LANGUAGE, language.tag)
            putString(THEME, theme.name)
            putString(ACCENT, accent.name)
            putInt(CUSTOM_RGB, customAccentRgb)
        }
    }

    companion object {
        internal const val LANGUAGE = "app_language"
        private const val THEME = "app_theme"
        private const val ACCENT = "app_accent"
        private const val CUSTOM_RGB = "app_custom_accent_rgb"
        private const val DEFAULT_CUSTOM_RGB = 0xFF5500

        fun load(context: Context): AppearanceSettings {
            val prefs = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            val language = prefs.getString(LANGUAGE, null)
            val theme = prefs.getString(THEME, null)
            val accent = prefs.getString(ACCENT, null)
            return AppearanceSettings(
                language = AppLanguage.entries.find { it.tag == language } ?: AppLanguage.RUSSIAN,
                theme = AppTheme.entries.find { it.name == theme } ?: AppTheme.BLACK,
                accent = AccentColor.entries.find { it.name == accent } ?: AccentColor.ORANGE,
                customAccentRgb = prefs.getInt(CUSTOM_RGB, DEFAULT_CUSTOM_RGB) and 0xFFFFFF,
            )
        }
    }
}

internal const val UI_PREFS = "sc_ui_prefs"
