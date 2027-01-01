package dev.soundwave.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.DarkPalette
import dev.soundwave.app.ui.state.LightPalette

// White text must stay legible even when the cover beneath it is entirely white.
internal val ArtworkScrim = Color.Black.copy(alpha = .60f)
internal val ArtworkSecondary = Color.White.copy(alpha = .90f)

// Preserve the original swatches for previews. Contrast correction only happens at use time.
@Immutable
internal class ThemePalette(
    val dark: Boolean,
    val bgCanvas: Color,
    val surfaceBase: Color,
    val surfaceElevated: Color,
    val surfaceHigh: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val defaultAccent: Color,
    val statusOffline: Color,
    val statusError: Color,
)

private val Black = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF000000), surfaceBase = Color(0xFF121212),
    surfaceElevated = Color(0xFF202020), surfaceHigh = Color(0xFF2A2A2A),
    borderSubtle = Color(0xFF333333), textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFB5B5B5), textMuted = Color(0xFF939393),
    defaultAccent = Color(0xFFFF5500), statusOffline = Color(0xFF34D399),
    statusError = Color(0xFFF87171),
)

private val White = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFFFFFFF), surfaceBase = Color(0xFFFAFAFA),
    surfaceElevated = Color(0xFFEFEFF1), surfaceHigh = Color(0xFFE3E3E6),
    borderSubtle = Color(0xFFD1D1D4), textPrimary = Color(0xFF111113),
    textSecondary = Color(0xFF505056), textMuted = Color(0xFF64646B),
    defaultAccent = Color(0xFFFF5500), statusOffline = Color(0xFF087453),
    statusError = Color(0xFFB32332),
)

private val Vantablack = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF000000), surfaceBase = Color(0xFF060606),
    surfaceElevated = Color(0xFF0F0F10), surfaceHigh = Color(0xFF19191B),
    borderSubtle = Color(0xFF222225), textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFA8A8AE), textMuted = Color(0xFF7E7E86),
    defaultAccent = Color(0xFFE4E4E7), statusOffline = Color(0xFF34D399),
    statusError = Color(0xFFF87171),
)

private val Gruvbox = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF282828), surfaceBase = Color(0xFF1D2021),
    surfaceElevated = Color(0xFF3C3836), surfaceHigh = Color(0xFF504945),
    borderSubtle = Color(0xFF665C54), textPrimary = Color(0xFFEBDBB2),
    textSecondary = Color(0xFFD5C4A1), textMuted = Color(0xFFA89984),
    defaultAccent = Color(0xFFFE8019), statusOffline = Color(0xFFB8BB26),
    statusError = Color(0xFFFB4934),
)

private val CatppuccinMocha = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF1E1E2E), surfaceBase = Color(0xFF181825),
    surfaceElevated = Color(0xFF313244), surfaceHigh = Color(0xFF45475A),
    borderSubtle = Color(0xFF585B70), textPrimary = Color(0xFFCDD6F4),
    textSecondary = Color(0xFFBAC2DE), textMuted = Color(0xFFA6ADC8),
    defaultAccent = Color(0xFFCBA6F7), statusOffline = Color(0xFFA6E3A1),
    statusError = Color(0xFFF38BA8),
)

private val CatppuccinLatte = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFEFF1F5), surfaceBase = Color(0xFFE6E9EF),
    surfaceElevated = Color(0xFFCCD0DA), surfaceHigh = Color(0xFFBCC0CC),
    borderSubtle = Color(0xFFACB0BE), textPrimary = Color(0xFF4C4F69),
    textSecondary = Color(0xFF5C5F77), textMuted = Color(0xFF6C6F85),
    defaultAccent = Color(0xFF8839EF), statusOffline = Color(0xFF40A02B),
    statusError = Color(0xFFD20F39),
)

private val TokyoNight = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF1A1B26), surfaceBase = Color(0xFF16161E),
    surfaceElevated = Color(0xFF24283B), surfaceHigh = Color(0xFF2F3549),
    borderSubtle = Color(0xFF3B4261), textPrimary = Color(0xFFC0CAF5),
    textSecondary = Color(0xFFA9B1D6), textMuted = Color(0xFF7E84A4),
    defaultAccent = Color(0xFF7AA2F7), statusOffline = Color(0xFF9ECE6A),
    statusError = Color(0xFFF7768E),
)

private val Nord = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF2E3440), surfaceBase = Color(0xFF272C36),
    surfaceElevated = Color(0xFF3B4252), surfaceHigh = Color(0xFF434C5E),
    borderSubtle = Color(0xFF4C566A), textPrimary = Color(0xFFECEFF4),
    textSecondary = Color(0xFFD8DEE9), textMuted = Color(0xFFA8B2C5),
    defaultAccent = Color(0xFF88C0D0), statusOffline = Color(0xFFA3BE8C),
    statusError = Color(0xFFBF616A),
)

private val Dracula = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF282A36), surfaceBase = Color(0xFF21222C),
    surfaceElevated = Color(0xFF343746), surfaceHigh = Color(0xFF44475A),
    borderSubtle = Color(0xFF6272A4), textPrimary = Color(0xFFF8F8F2),
    textSecondary = Color(0xFFC7C9D6), textMuted = Color(0xFF9AA0BA),
    defaultAccent = Color(0xFFBD93F9), statusOffline = Color(0xFF50FA7B),
    statusError = Color(0xFFFF5555),
)

private val RosePine = ThemePalette(
    dark = true,
    bgCanvas = Color(0xFF191724), surfaceBase = Color(0xFF1F1D2E),
    surfaceElevated = Color(0xFF26233A), surfaceHigh = Color(0xFF403D52),
    borderSubtle = Color(0xFF524F67), textPrimary = Color(0xFFE0DEF4),
    textSecondary = Color(0xFFB8B4CF), textMuted = Color(0xFF908CAA),
    defaultAccent = Color(0xFFEBBCBA), statusOffline = Color(0xFF9CCFD8),
    statusError = Color(0xFFEB6F92),
)

private val Vantawhite = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFFFFFFF), surfaceBase = Color(0xFFFAFAFA),
    surfaceElevated = Color(0xFFF1F1F4), surfaceHigh = Color(0xFFE4E4E7),
    borderSubtle = Color(0xFFD4D4D8), textPrimary = Color(0xFF09090B),
    textSecondary = Color(0xFF3F3F46), textMuted = Color(0xFF52525B),
    defaultAccent = Color(0xFF18181B), statusOffline = Color(0xFF087453),
    statusError = Color(0xFFB32332),
)

private val GruvboxLight = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFFBF1C7), surfaceBase = Color(0xFFF2E5BC),
    surfaceElevated = Color(0xFFEBDBB2), surfaceHigh = Color(0xFFD5C4A1),
    borderSubtle = Color(0xFFBDAE93), textPrimary = Color(0xFF3C3836),
    textSecondary = Color(0xFF504945), textMuted = Color(0xFF665C54),
    defaultAccent = Color(0xFFAF3A03), statusOffline = Color(0xFF5D6B09),
    statusError = Color(0xFF9D0006),
)

private val RosePineDawn = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFFAF4ED), surfaceBase = Color(0xFFFFFAF3),
    surfaceElevated = Color(0xFFF2E9E1), surfaceHigh = Color(0xFFDFDAD9),
    borderSubtle = Color(0xFFCECACD), textPrimary = Color(0xFF464261),
    textSecondary = Color(0xFF575279), textMuted = Color(0xFF6E6A86),
    defaultAccent = Color(0xFFB44B68), statusOffline = Color(0xFF286983),
    statusError = Color(0xFFA93B5C),
)

private val TokyoNightDay = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFE1E2E7), surfaceBase = Color(0xFFD5D6DB),
    surfaceElevated = Color(0xFFC8C9D1), surfaceHigh = Color(0xFFB7B8C4),
    borderSubtle = Color(0xFFA8AECB), textPrimary = Color(0xFF24283B),
    textSecondary = Color(0xFF374162), textMuted = Color(0xFF4C5675),
    defaultAccent = Color(0xFF2158B5), statusOffline = Color(0xFF3D6421),
    statusError = Color(0xFFB51B4B),
)

private val NordLight = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFECEFF4), surfaceBase = Color(0xFFE5E9F0),
    surfaceElevated = Color(0xFFD8DEE9), surfaceHigh = Color(0xFFC8D0DF),
    borderSubtle = Color(0xFFB6C0D2), textPrimary = Color(0xFF2E3440),
    textSecondary = Color(0xFF3B4252), textMuted = Color(0xFF4C566A),
    defaultAccent = Color(0xFF3A6190), statusOffline = Color(0xFF3D6538),
    statusError = Color(0xFF9E2F3A),
)

private val SolarizedLight = ThemePalette(
    dark = false,
    bgCanvas = Color(0xFFFDF6E3), surfaceBase = Color(0xFFEEE8D5),
    surfaceElevated = Color(0xFFE5DEC9), surfaceHigh = Color(0xFFD6CEB8),
    borderSubtle = Color(0xFFC6BFA9), textPrimary = Color(0xFF073642),
    textSecondary = Color(0xFF2E4A52), textMuted = Color(0xFF4F6268),
    defaultAccent = Color(0xFF1A6FA8), statusOffline = Color(0xFF516B00),
    statusError = Color(0xFFB22820),
)

internal fun DarkPalette.palette(): ThemePalette = when (this) {
    DarkPalette.CLASSIC -> Black
    DarkPalette.VANTABLACK -> Vantablack
    DarkPalette.GRUVBOX_DARK -> Gruvbox
    DarkPalette.CATPPUCCIN_MOCHA -> CatppuccinMocha
    DarkPalette.TOKYO_NIGHT -> TokyoNight
    DarkPalette.NORD -> Nord
    DarkPalette.DRACULA -> Dracula
    DarkPalette.ROSE_PINE -> RosePine
}

internal fun LightPalette.palette(): ThemePalette = when (this) {
    LightPalette.CLASSIC -> White
    LightPalette.VANTAWHITE -> Vantawhite
    LightPalette.GRUVBOX_LIGHT -> GruvboxLight
    LightPalette.CATPPUCCIN_LATTE -> CatppuccinLatte
    LightPalette.ROSE_PINE_DAWN -> RosePineDawn
    LightPalette.TOKYO_NIGHT_DAY -> TokyoNightDay
    LightPalette.NORD_LIGHT -> NordLight
    LightPalette.SOLARIZED_LIGHT -> SolarizedLight
}

internal fun AppearanceSettings.effectivePalette(systemDark: Boolean): ThemePalette =
    if (isDark(systemDark)) darkPalette.palette() else lightPalette.palette()

// Pick the ink with the larger WCAG contrast ratio on an opaque fill.
internal fun Color.contrastingInk(): Color {
    val value = luminance() + 0.05f
    return if (value / 0.05f >= 1.05f / value) Color.Black else Color.White
}

// Elevated menus are the strictest of canvas, base and elevated for each palette.
internal fun Color.readableAccent(dark: Boolean, elevatedSurface: Color): Color {
    val background = elevatedSurface.luminance() + 0.05f
    fun readable(color: Color): Boolean {
        val foreground = color.luminance() + 0.05f
        return (if (dark) foreground / background else background / foreground) >= 4.5f
    }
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
internal class AccentTones(val onDark: Color, val onLight: Color = onDark)

private val Orange = AccentTones(Color(0xFFFF5500), Color(0xFFC54100))

@Immutable
internal class SoundWaveColors(
    private val palette: ThemePalette,
    choice: AccentColor,
    private val system: AccentTones = Orange,
    private val custom: AccentTones = Orange,
) {
    val dark = palette.dark
    val bgCanvas = palette.bgCanvas
    val surfaceBase = palette.surfaceBase
    val surfaceElevated = palette.surfaceElevated
    val surfaceHigh = palette.surfaceHigh
    val borderSubtle = palette.borderSubtle
    val textPrimary = palette.textPrimary.readableAccent(dark, surfaceElevated)
    val textSecondary = palette.textSecondary.readableAccent(dark, surfaceElevated)
    val textMuted = palette.textMuted.readableAccent(dark, surfaceElevated)
    val statusOffline = palette.statusOffline
    val statusError = palette.statusError

    private fun tones(choice: AccentColor): AccentTones = when (choice) {
        AccentColor.THEME -> if (palette == Black || palette == White) Orange else AccentTones(palette.defaultAccent)
        AccentColor.ORANGE -> Orange
        AccentColor.BLUE -> AccentTones(Color(0xFF86A9C9), Color(0xFF3D6689))
        AccentColor.SAGE -> AccentTones(Color(0xFF8EB6A0), Color(0xFF406E57))
        AccentColor.LAVENDER -> AccentTones(Color(0xFFB4A0CE), Color(0xFF705791))
        AccentColor.ROSE -> AccentTones(Color(0xFFD19BA6), Color(0xFF934D60))
        AccentColor.MONO -> AccentTones(Color.White, Color(0xFF27272A))
        AccentColor.CRIMSON -> AccentTones(Color(0xFFFF5476), Color(0xFFB71040))
        AccentColor.CORAL -> AccentTones(Color(0xFFFF806C), Color(0xFFB83D32))
        AccentColor.AMBER -> AccentTones(Color(0xFFFFAB36), Color(0xFF985300))
        AccentColor.GOLD -> AccentTones(Color(0xFFFFD75C), Color(0xFF826400))
        AccentColor.PEACH -> AccentTones(Color(0xFFFFBA94), Color(0xFFA15336))
        AccentColor.EMERALD -> AccentTones(Color(0xFF43D68F), Color(0xFF087345))
        AccentColor.TEAL -> AccentTones(Color(0xFF39C8B8), Color(0xFF006F69))
        AccentColor.CYAN -> AccentTones(Color(0xFF55D8F3), Color(0xFF006C89))
        AccentColor.INDIGO -> AccentTones(Color(0xFF929CFF), Color(0xFF4749B8))
        AccentColor.VIOLET -> AccentTones(Color(0xFFB785FF), Color(0xFF7434C7))
        AccentColor.MAGENTA -> AccentTones(Color(0xFFF579DB), Color(0xFFA12185))
        AccentColor.SYSTEM -> system
        AccentColor.CUSTOM -> custom
    }

    fun swatch(choice: AccentColor): Color {
        val tones = tones(choice)
        return (if (dark) tones.onDark else tones.onLight).readableAccent(dark, surfaceElevated)
    }

    val accent = swatch(choice)
    val inverseAccent = if (dark) tones(choice).onLight.readableAccent(false, White.surfaceElevated)
        else tones(choice).onDark.readableAccent(true, Black.surfaceElevated)
    val accentOnArtwork = if (dark) accent else inverseAccent
    val accentStrong = if (dark && choice == AccentColor.ORANGE) Color(0xFFFF7722).readableAccent(dark, surfaceElevated)
        else lerp(accent, textPrimary, 0.18f)
    val accentSoft = accent.copy(alpha = if (dark) 0.16f else 0.10f)
}

internal val LocalSoundWaveColors = staticCompositionLocalOf { SoundWaveColors(Black, AccentColor.ORANGE) }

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
