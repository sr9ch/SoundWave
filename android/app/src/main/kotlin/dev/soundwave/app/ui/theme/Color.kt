package dev.soundwave.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Core OLED Dark Surfaces (SoundCloud heritage, precision console craft)
val BgCanvas = Color(0xFF000000)
val SurfaceBase = Color(0xFF121212)
val SurfaceElevated = Color(0xFF202020)
val SurfaceHigh = Color(0xFF2A2A2A)
val BorderSubtle = Color(0xFF333333)

// Signature SoundCloud Orange Accent — used with restraint
val AccentOrange = Color(0xFFFF5500)
val AccentOrangeBright = Color(0xFFFF7722)
val AccentOrangePressed = Color(0xFFE04800)
val AccentOrangeSoft = Color(0x29FF5500) // ~16%

// High-Contrast Ink Hierarchy
val TextPrimary = Color(0xFFFFFFFF)
val TextSecondary = Color(0xFFB5B5B5)
val TextMuted = Color(0xFF939393)

// Semantic Status
val StatusOffline = Color(0xFF34D399)
val StatusOfflineSoft = Color(0x2434D399)
val StatusWarning = Color(0xFFF59E0B)
val StatusWarningSoft = Color(0x24F59E0B)
val StatusError = Color(0xFFF87171)

// Waveform
val WaveformPlayed = AccentOrange
val WaveformPlayedReflection = Color(0x66FF5500)
val WaveformUnplayed = Color(0x61FFFFFF) // 38%
val WaveformUnplayedReflection = Color(0x24FFFFFF)

@Immutable
data class SoundWaveColors(
    val bgCanvas: Color = BgCanvas,
    val surfaceBase: Color = SurfaceBase,
    val surfaceElevated: Color = SurfaceElevated,
    val surfaceHigh: Color = SurfaceHigh,
    val borderSubtle: Color = BorderSubtle,
    val accent: Color = AccentOrange,
    val accentBright: Color = AccentOrangeBright,
    val accentSoft: Color = AccentOrangeSoft,
    val textPrimary: Color = TextPrimary,
    val textSecondary: Color = TextSecondary,
    val textMuted: Color = TextMuted,
    val statusOffline: Color = StatusOffline,
    val statusOfflineSoft: Color = StatusOfflineSoft,
    val statusWarning: Color = StatusWarning,
    val statusWarningSoft: Color = StatusWarningSoft,
    val statusError: Color = StatusError,
)

val LocalSoundWaveColors = staticCompositionLocalOf { SoundWaveColors() }
