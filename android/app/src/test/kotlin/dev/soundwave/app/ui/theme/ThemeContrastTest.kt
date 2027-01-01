package dev.soundwave.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AppThemeFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun assertReadable(label: String, ink: Color, fill: Color) {
        val a = ink.luminance() + 0.05f
        val b = fill.luminance() + 0.05f
        val ratio = maxOf(a, b) / minOf(a, b)
        assertTrue("$label: $ink on $fill = $ratio", ratio >= 4.5f)
    }

    @Test fun allUniversalThemePairsMeetWcagWithEveryAccent() {
        for (family in AppThemeFamily.entries) {
            for (dark in listOf(true, false)) {
                val palette = family.palette(dark)
                val name = "${if (dark) "DARK" else "LIGHT"}:${family.name}"
                if (dark) assertTrue(name, palette.dark) else assertFalse(name, palette.dark)
                for (choice in AccentColor.entries) {
                    val colors = SoundWaveColors(palette, choice)
                    val label = "$name / $choice"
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
    }

    @Test fun customAndSystemTonesUseTheActualElevatedSurface() {
        for (family in AppThemeFamily.entries) {
            for (dark in listOf(true, false)) {
                val palette = family.palette(dark)
                val name = "${if (dark) "DARK" else "LIGHT"}:${family.name}"
                val surface = palette.surfaceElevated
                val samples = listOf(Color.White, Color.Black, Color.Gray, surface, Color(0xFFFF5500), palette.defaultAccent)
                for (color in samples) {
                    val adjusted = color.readableAccent(palette.dark, surface)
                    assertReadable(name, adjusted, surface)
                    assertEquals(adjusted, adjusted.readableAccent(palette.dark, surface))
                    val tones = AccentTones(color)
                    for (choice in listOf(AccentColor.SYSTEM, AccentColor.CUSTOM)) {
                        val colors = SoundWaveColors(palette, choice, system = tones, custom = tones)
                        assertEquals(adjusted, colors.accent)
                        assertReadable("$name $choice", colors.materialColors().onPrimary, adjusted)
                    }
                }
            }
        }
    }

    @Test fun signatureDarkColorsAreNotShifted() {
        val defaults = listOf(0xFF5500, 0xE4E4E7, 0xFE8019, 0xCBA6F7, 0x7AA2F7, 0x88C0D0)
        assertEquals(defaults.size, AppThemeFamily.entries.size)
        for ((family, rgb) in AppThemeFamily.entries.zip(defaults)) {
            val palette = family.palette(dark = true)
            assertEquals(Color(rgb or 0xFF000000.toInt()), palette.defaultAccent)
            assertEquals(palette.defaultAccent, SoundWaveColors(palette, AccentColor.THEME).accent)
        }
    }
}
