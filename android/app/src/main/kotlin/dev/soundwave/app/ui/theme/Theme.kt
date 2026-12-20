package dev.soundwave.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

private val SoundWaveDarkColorScheme = darkColorScheme(
    primary = AccentOrange,
    inversePrimary = AccentOrangeBright,
    onPrimary = BgCanvas,
    primaryContainer = AccentOrangeSoft,
    onPrimaryContainer = AccentOrangeBright,
    secondary = TextSecondary,
    onSecondary = BgCanvas,
    secondaryContainer = SurfaceElevated,
    onSecondaryContainer = TextPrimary,
    tertiary = StatusOffline,
    onTertiary = BgCanvas,
    background = BgCanvas,
    onBackground = TextPrimary,
    surface = SurfaceBase,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = BgCanvas,
    surfaceContainerLow = SurfaceBase,
    surfaceContainer = SurfaceBase,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceHigh,
    outline = BorderSubtle,
    outlineVariant = Color(0xFF202026),
    error = StatusError,
    onError = BgCanvas,
)

@Composable
fun SoundWaveTheme(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalSoundWaveColors provides SoundWaveColors()) {
        MaterialTheme(
            colorScheme = SoundWaveDarkColorScheme,
            typography = SoundWaveTypography,
            content = content,
        )
    }
}
