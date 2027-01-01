package dev.soundwave.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun assertReadable(label: String, ink: Color, fill: Color) {
        val a = ink.luminance() + 0.05f
        val b = fill.luminance() + 0.05f
        val ratio = maxOf(a, b) / minOf(a, b)
        assertTrue("$label: $ink on $fill = $ratio", ratio >= 4.5f)
    }

    @Test fun allThemesAndAccentsMeetWcagOnCardsMenusAndButtons() {
        for (theme in AppTheme.entries) for (night in listOf(true, false)) {
            val palette = theme.palette(night)
            val dark = when (theme) {
                AppTheme.WHITE, AppTheme.CATPPUCCIN_LATTE -> false
                AppTheme.SYSTEM -> night
                else -> true
            }
            assertEquals(theme.name, dark, palette.dark)
            for (choice in AccentColor.entries) {
                val colors = SoundWaveColors(palette, choice)
                val label = "$theme / $choice (night=$night)"
                for (surface in listOf(colors.bgCanvas, colors.surfaceBase, colors.surfaceElevated)) {
                    assertReadable("$label primary", colors.textPrimary, surface)
                    assertReadable("$label secondary", colors.textSecondary, surface)
                    assertReadable("$label muted", colors.textMuted, surface)
                    assertReadable("$label accent", colors.accent, surface)
                }
                val material = colors.materialColors()
                assertEquals(colors.accent, material.primary)
                assertReadable("$label onPrimary", material.onPrimary, material.primary)
            }
        }
    }

    @Test fun customAndSystemTonesUseTheActualElevatedSurface() {
        for (theme in AppTheme.entries) {
            val palette = theme.palette(systemDark = false)
            val surface = palette.surfaceElevated
            val samples = listOf(Color.White, Color.Black, Color.Gray, surface, Color(0xFFFF5500), palette.defaultAccent)
            for (color in samples) {
                val adjusted = color.readableAccent(palette.dark, surface)
                assertReadable(theme.name, adjusted, surface)
                assertEquals(adjusted, adjusted.readableAccent(palette.dark, surface))
                val tones = AccentTones(color)
                for (choice in listOf(AccentColor.SYSTEM, AccentColor.CUSTOM)) {
                    val colors = SoundWaveColors(palette, choice, system = tones, custom = tones)
                    assertEquals(adjusted, colors.accent)
                    assertReadable("$theme $choice", colors.materialColors().onPrimary, adjusted)
                }
            }
        }
    }

    @Test fun readableSignatureColorsAreNotChanged() {
        val defaults = listOf(0xFF5500, 0xFF5500, 0xFF5500, 0xE4E4E7, 0xFE8019, 0xCBA6F7, 0x8839EF,
            0x7AA2F7, 0x88C0D0, 0xBD93F9, 0xEBBCBA)
        assertEquals(defaults.size, AppTheme.entries.size)
        for ((theme, rgb) in AppTheme.entries.zip(defaults)) {
            val palette = theme.palette(systemDark = true)
            assertEquals(Color(rgb or 0xFF000000.toInt()), palette.defaultAccent)
            val colors = SoundWaveColors(palette, AccentColor.THEME)
            if (palette.dark) assertEquals(palette.defaultAccent, colors.accent)
        }
    }
}
