package dev.soundwave.app.ui.screens

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import dev.soundwave.app.ui.theme.readableAccent

internal fun genreColor(slug: String?, accent: Color, dark: Boolean, elevatedSurface: Color): Color {
    val key = slug.orEmpty().lowercase().filter { it.isLetterOrDigit() }
    val color = when (key) {
        "", "all", "allgenres", "allmusic" -> accent
        "hiphop", "hiphoprap", "rap" -> Color(0xFFBB88FF)
        "house" -> Color(0xFFFF62AC)
        "trap" -> Color(0xFFFF845E)
        "electronic", "edm" -> Color(0xFF43D6E4)
        "pop" -> Color(0xFFFF7490)
        "rock", "alternativerock" -> Color(0xFFFFB348)
        "ambient" -> Color(0xFF64DFB4)
        "rnb", "rb", "rbsoul" -> Color(0xFFE690F9)
        "techno" -> Color(0xFF8AABFF)
        "dance", "danceedm" -> Color(0xFFCBDE59)
        "drumbass", "dnb" -> Color(0xFF60BEFF)
        else -> Color.hsv(Math.floorMod(key.hashCode(), 360).toFloat(), .58f, .98f)
    }
    return color.readableAccent(dark, elevatedSurface)
}

internal fun Modifier.genreGlow(color: Color, dark: Boolean) = drawWithCache {
    val radius = size.width * .68f
    if (radius <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}
    val brush = Brush.radialGradient(
        0f to color.copy(alpha = if (dark) .24f else .12f),
        .52f to color.copy(alpha = if (dark) .17f else .075f),
        1f to color.copy(alpha = 0f),
        center = size.center, radius = radius,
    )
    onDrawBehind {
        scale(1f, size.height * .5f / radius) { drawCircle(brush, radius) }
    }
}
