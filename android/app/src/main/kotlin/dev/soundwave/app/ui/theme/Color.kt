package dev.soundwave.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.soundwave.app.ui.state.AccentColor

// White text must stay legible even when the cover beneath it is entirely white.
internal val ArtworkScrim = Color.Black.copy(alpha = .60f)
internal val ArtworkSecondary = Color.White.copy(alpha = .90f)

private val DarkSurface = Color(0xFF121212)
private val LightSurface = Color(0xFFFAFAFA)
private val DarkElevated = Color(0xFF202020)
private val LightElevated = Color(0xFFEFEFF1)

// Accents also color small text. Only adjust a chosen shade when it would be hard to read.
internal fun Color.readableAccent(dark: Boolean): Color {
    // Elevated menus are lighter in dark mode and darker in light mode. The stricter
    // threshold covers both surfaces without changing the saved color or the default orange.
    val surface = if (dark) DarkElevated else LightElevated
    val limit = if (dark) (surface.luminance() + 0.05f) * 4.5f else (surface.luminance() + 0.05f) / 4.5f
    fun readable(color: Color) = if (dark) color.luminance() + 0.05f >= limit else color.luminance() + 0.05f <= limit
    if (readable(this)) return this
    val ink = if (dark) Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(8) {
        val mid = (low + high) / 2f
        if (readable(lerp(this, ink, mid))) high = mid else low = mid
    }
    return lerp(this, ink, high)
}

@Immutable
internal class AccentTones(dark: Color, light: Color = dark) {
    val onDark = dark.readableAccent(true)
    val onLight = light.readableAccent(false)
}

private val Orange = AccentTones(Color(0xFFFF5500), Color(0xFFC54100))

@Immutable
internal class SoundWaveColors(
    val dark: Boolean,
    choice: AccentColor,
    private val system: AccentTones = Orange,
    private val custom: AccentTones = Orange,
) {
    private fun tones(choice: AccentColor): AccentTones = when (choice) {
        AccentColor.ORANGE -> Orange
        AccentColor.BLUE -> AccentTones(Color(0xFF86A9C9), Color(0xFF3D6689))
        AccentColor.SAGE -> AccentTones(Color(0xFF8EB6A0), Color(0xFF406E57))
        AccentColor.LAVENDER -> AccentTones(Color(0xFFB4A0CE), Color(0xFF705791))
        AccentColor.ROSE -> AccentTones(Color(0xFFD19BA6), Color(0xFF934D60))
        AccentColor.SYSTEM -> system
        AccentColor.CUSTOM -> custom
    }

    fun swatch(choice: AccentColor): Color = if (dark) tones(choice).onDark else tones(choice).onLight

    val bgCanvas = if (dark) Color.Black else Color.White
    val surfaceBase = if (dark) DarkSurface else LightSurface
    val surfaceElevated = if (dark) DarkElevated else LightElevated
    val surfaceHigh = if (dark) Color(0xFF2A2A2A) else Color(0xFFE3E3E6)
    val borderSubtle = if (dark) Color(0xFF333333) else Color(0xFFD1D1D4)
    val textPrimary = if (dark) Color.White else Color(0xFF111113)
    val textSecondary = if (dark) Color(0xFFB5B5B5) else Color(0xFF505056)
    val textMuted = if (dark) Color(0xFF939393) else Color(0xFF64646B)
    private val selected = tones(choice)
    val accent = if (dark) selected.onDark else selected.onLight
    val inverseAccent = if (dark) selected.onLight else selected.onDark
    val accentOnArtwork = selected.onDark
    val accentStrong = if (dark && choice == AccentColor.ORANGE) Color(0xFFFF7722)
        else lerp(accent, textPrimary, 0.18f)
    val accentSoft = accent.copy(alpha = if (dark) 0.16f else 0.10f)
    val statusOffline = if (dark) Color(0xFF34D399) else Color(0xFF087453)
    val statusError = if (dark) Color(0xFFF87171) else Color(0xFFB32332)
}

internal val LocalSoundWaveColors = staticCompositionLocalOf { SoundWaveColors(true, AccentColor.ORANGE) }

val BgCanvas @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.bgCanvas
val SurfaceBase @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.surfaceBase
val SurfaceElevated @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.surfaceElevated
val SurfaceHigh @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.surfaceHigh
val BorderSubtle @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.borderSubtle
val TextPrimary @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.textPrimary
val TextSecondary @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.textSecondary
val TextMuted @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.textMuted
val Accent @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.accent
val AccentOnArtwork @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.accentOnArtwork
val AccentStrong @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.accentStrong
val AccentSoft @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.accentSoft
val StatusOffline @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.statusOffline
val StatusError @Composable @ReadOnlyComposable get() = LocalSoundWaveColors.current.statusError
