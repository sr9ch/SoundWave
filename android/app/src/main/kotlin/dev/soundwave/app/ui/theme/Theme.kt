package dev.soundwave.app.ui.theme

import android.content.Context
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.res.use
import androidx.core.view.WindowCompat
import dev.soundwave.app.ui.state.AppearanceSettings

private fun systemAccent(context: Context): AccentTones {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return AccentTones(dynamicDarkColorScheme(context).primary, dynamicLightColorScheme(context).primary)
    }
    return context.obtainStyledAttributes(intArrayOf(android.R.attr.colorAccent)).use {
        AccentTones(Color(it.getColor(0, 0xFFFF5500.toInt())))
    }
}

internal fun SoundWaveColors.materialColors() = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = accent,
    inversePrimary = inverseAccent,
    onPrimary = accent.contrastingInk(),
    primaryContainer = accentSoft,
    onPrimaryContainer = accentStrong,
    secondary = textSecondary,
    onSecondary = bgCanvas,
    secondaryContainer = surfaceElevated,
    onSecondaryContainer = textPrimary,
    tertiary = statusOffline,
    onTertiary = bgCanvas,
    background = bgCanvas,
    onBackground = textPrimary,
    surface = surfaceBase,
    onSurface = textPrimary,
    surfaceTint = accent,
    surfaceVariant = surfaceElevated,
    onSurfaceVariant = textSecondary,
    surfaceContainerLowest = bgCanvas,
    surfaceContainerLow = surfaceBase,
    surfaceContainer = surfaceBase,
    surfaceContainerHigh = surfaceElevated,
    surfaceContainerHighest = surfaceHigh,
    outline = borderSubtle,
    outlineVariant = surfaceElevated,
    error = statusError,
    onError = bgCanvas,
)

@Composable
fun SoundWaveTheme(
    appearance: AppearanceSettings = AppearanceSettings(),
    content: @Composable () -> Unit,
) {
    val palette = appearance.effectivePalette(isSystemInDarkTheme())
    val context = LocalContext.current
    // Android updates color resources when the wallpaper or the system palette changes.
    val system = remember(context, LocalConfiguration.current) { systemAccent(context) }
    val custom = remember(appearance.customAccentRgb) { AccentTones(Color(appearance.customAccentRgb or 0xFF000000.toInt())) }
    val colors = remember(palette, appearance.accent, system, custom) {
        SoundWaveColors(palette, appearance.accent, system, custom)
    }
    val window = LocalActivity.current?.window
    DisposableEffect(window, colors.dark) {
        window?.let {
            val controller = WindowCompat.getInsetsController(it, it.decorView)
            controller.isAppearanceLightStatusBars = !colors.dark
            controller.isAppearanceLightNavigationBars = !colors.dark
        }
        onDispose { }
    }
    // Override only resources. Keep the Activity for intents, login and media controls.
    val resources = remember(context, LocalConfiguration.current, appearance.language) {
        appearance.language.resources(context)
    }
    CompositionLocalProvider(LocalSoundWaveColors provides colors, LocalResources provides resources) {
        MaterialTheme(
            colorScheme = remember(colors) { colors.materialColors() },
            typography = SoundWaveTypography,
            content = content,
        )
    }
}
