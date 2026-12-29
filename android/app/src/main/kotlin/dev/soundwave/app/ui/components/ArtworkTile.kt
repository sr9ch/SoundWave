package dev.soundwave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.soundwave.app.domain.ArtworkPalette
import dev.soundwave.app.domain.ArtworkPattern
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val SC_ARTWORK_SIZE_REGEX =
    Regex("-(large|small|t67x67|badge|mini|tiny|crop)\\.(jpg|jpeg|png|webp)$")
private val Shape0 = RoundedCornerShape(0.dp)
private val Shape6 = RoundedCornerShape(6.dp)
private val Shape8 = RoundedCornerShape(8.dp)
private val Shape10 = RoundedCornerShape(10.dp)
private val Shape12 = RoundedCornerShape(12.dp)
private val Shape14 = RoundedCornerShape(14.dp)

private fun cachedRoundedShape(radius: Dp): RoundedCornerShape = when (radius) {
    0.dp -> Shape0
    6.dp -> Shape6
    8.dp -> Shape8
    10.dp -> Shape10
    12.dp -> Shape12
    14.dp -> Shape14
    else -> RoundedCornerShape(radius)
}

/**
 * Upgrades low-res SoundCloud thumbnail URLs (`-large.jpg` = 100x100) to crisp
 * `t300x300` (list rows) or `t500x500` (Now Playing / Hero cards / Artist header).
 */
internal fun soundCloudImageUrls(rawUrl: String?, highRes: Boolean = false): List<String> {
    val clean = rawUrl?.trim()?.takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
        ?.replace("{size}", "large") ?: return emptyList()
    val url = clean.toHttpUrlOrNull()
    if (url == null || !url.host.endsWith(".sndcdn.com")) return listOf(clean)
    val target = if (highRes) "t500x500" else "t300x300"
    val path = SC_ARTWORK_SIZE_REGEX.replace(url.encodedPath, "-$target.$2")
    if (path == url.encodedPath) return listOf(clean)
    return listOf(url.newBuilder().encodedPath(path).build().toString(), clean)
}

@Composable
private fun SoundCloudImage(urls: List<String>, onFailure: () -> Unit = {}) {
    var index by remember(urls) { mutableIntStateOf(0) }
    val model = urls.getOrNull(index) ?: return
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = {
            if (index < urls.lastIndex) index++ else onFailure()
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Album artwork tile with real Coil [AsyncImage] layered over a cached
 * procedural studio fallback so rows never flash blank while scrolling or offline.
 */
@Composable
fun ArtworkTile(
    palette: ArtworkPalette,
    modifier: Modifier = Modifier,
    artworkUrl: String? = null,
    highRes: Boolean = false,
    cornerRadius: Dp = 6.dp,
    showMonogram: Boolean = true,
    monogramSizeSp: Float = 16f,
) {
    val shape = cachedRoundedShape(cornerRadius)
    val urls = remember(artworkUrl, highRes) { soundCloudImageUrls(artworkUrl, highRes) }
    var loadFailed by remember(urls) { mutableStateOf(false) }

    if (urls.isNotEmpty() && !loadFailed) {
        // Fast path for real SoundCloud artwork: dark studio gradient placeholder + direct AsyncImage.
        // Zero procedural overdraw and zero onSuccess recomposition during scroll; falls back to
        // procedural studio art automatically if the image CDN is offline or fails.
        Box(
            modifier = modifier
                .clip(shape)
                .drawWithCache {
                    val placeholder = Brush.linearGradient(
                        colors = listOf(
                            palette.primary.copy(alpha = 0.78f),
                            palette.primary.copy(alpha = 0.45f),
                            Color(0xFF141418),
                        ),
                    )
                    onDrawBehind { drawRect(placeholder) }
                }
                .border(0.5.dp, Color.White.copy(alpha = 0.08f), shape),
        ) {
            SoundCloudImage(urls) { loadFailed = true }
        }
        return
    }

    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val bgBrush = Brush.linearGradient(
                    colors = listOf(palette.primary, palette.primary.copy(alpha = 0.85f), Color(0xFF0A0A0D)),
                )
                val sunBrush = if (palette.pattern == ArtworkPattern.SUN_HORIZON) {
                    Brush.radialGradient(
                        colors = listOf(palette.secondary, palette.accent.copy(alpha = 0.15f), Color.Transparent),
                        center = Offset(w * 0.55f, h * 0.48f),
                        radius = (w * 0.52f).coerceAtLeast(1f),
                    )
                } else {
                    null
                }
                onDrawBehind {
                    drawRect(brush = bgBrush)
                    when (palette.pattern) {
                        ArtworkPattern.SUN_HORIZON -> {
                            if (sunBrush != null) {
                                drawCircle(
                                    brush = sunBrush,
                                    radius = w * 0.44f,
                                    center = Offset(w * 0.55f, h * 0.48f),
                                )
                            }
                            for (i in 0..5) {
                                val y = h * (0.58f + i * 0.07f)
                                drawLine(
                                    color = palette.primary.copy(alpha = 0.85f),
                                    start = Offset(0f, y),
                                    end = Offset(w, y),
                                    strokeWidth = (h * 0.028f).coerceAtLeast(1.5f),
                                )
                            }
                        }

                        ArtworkPattern.VINYL_RINGS -> {
                            val center = Offset(w * 0.62f, h * 0.52f)
                            for (r in 1..4) {
                                drawCircle(
                                    color = palette.secondary.copy(alpha = 0.52f - r * 0.09f),
                                    radius = w * (0.14f * r),
                                    center = center,
                                    style = Stroke(width = (w * 0.025f).coerceAtLeast(1.5f)),
                                )
                            }
                            drawCircle(
                                color = palette.accent,
                                radius = w * 0.08f,
                                center = center,
                            )
                        }

                        ArtworkPattern.DIAGONAL_NOISE -> {
                            for (i in -2..6) {
                                val x = i * (w * 0.22f)
                                drawLine(
                                    color = palette.secondary.copy(alpha = if (i % 2 == 0) 0.72f else 0.25f),
                                    start = Offset(x, h),
                                    end = Offset(x + w * 0.45f, 0f),
                                    strokeWidth = (w * 0.08f).coerceAtLeast(3f),
                                )
                            }
                        }

                        ArtworkPattern.PULSE_GRID -> {
                            val cols = 5
                            val rows = 5
                            val cellW = w / cols
                            val cellH = h / rows
                            for (c in 0 until cols) {
                                for (r in 0 until rows) {
                                    if ((c + r) % 2 == 0) {
                                        drawRect(
                                            color = palette.secondary.copy(alpha = 0.14f + (r * 0.12f)),
                                            topLeft = Offset(c * cellW + 2f, r * cellH + 2f),
                                            size = Size((cellW - 4f).coerceAtLeast(0f), (cellH - 4f).coerceAtLeast(0f)),
                                        )
                                    }
                                }
                            }
                            drawLine(
                                color = palette.accent.copy(alpha = 0.7f),
                                start = Offset(w * 0.12f, h * 0.76f),
                                end = Offset(w * 0.88f, h * 0.76f),
                                strokeWidth = (h * 0.03f).coerceAtLeast(2f),
                                cap = StrokeCap.Round,
                            )
                        }

                        ArtworkPattern.SPLIT_MONO -> {
                            drawRect(
                                color = palette.secondary.copy(alpha = 0.85f),
                                topLeft = Offset(w * 0.54f, 0f),
                                size = Size(w * 0.46f, h),
                            )
                            drawCircle(
                                color = palette.primary,
                                radius = w * 0.22f,
                                center = Offset(w * 0.54f, h * 0.5f),
                            )
                            drawCircle(
                                color = palette.accent,
                                radius = w * 0.10f,
                                center = Offset(w * 0.54f, h * 0.5f),
                            )
                        }

                        ArtworkPattern.ORBIT_ARC -> {
                            drawArc(
                                color = palette.secondary.copy(alpha = 0.75f),
                                startAngle = -140f,
                                sweepAngle = 220f,
                                useCenter = false,
                                topLeft = Offset(w * 0.12f, h * 0.12f),
                                size = Size(w * 0.76f, h * 0.76f),
                                style = Stroke(width = (w * 0.06f).coerceAtLeast(2f), cap = StrokeCap.Round),
                            )
                            drawCircle(
                                color = palette.accent,
                                radius = w * 0.09f,
                                center = Offset(w * 0.78f, h * 0.30f),
                            )
                        }
                    }
                }
            }
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), shape),
    ) {
        if (showMonogram) {
            Text(
                text = palette.glyph,
                color = Color.White.copy(alpha = 0.90f),
                fontSize = monogramSizeSp.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

/** The button's accessibility label is independent of Coil's loading/error state. */
@Composable
internal fun AccountAvatar(url: String?, label: String, size: Dp = 32.dp) {
    val photo = url?.takeUnless { it.isBlank() || it.contains("/default_avatar") }
    var loaded by remember(photo) { mutableStateOf(false) }
    Box(
        Modifier.size(size).clip(CircleShape).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Icon(Icons.Outlined.AccountCircle, null, Modifier.fillMaxSize().testTag("account_fallback"), tint = TextSecondary)
        }
        if (photo != null) {
            AsyncImage(
                model = photo,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().then(if (loaded) Modifier.testTag("account_photo") else Modifier),
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { loaded = false },
            )
        }
    }
}

/**
 * Circular avatar for artists and commenters: renders the real SoundCloud
 * profile photo via Coil with an instant tinted initials fallback underneath.
 */
@Composable
fun AvatarImage(
    name: String,
    avatarUrl: String?,
    accent: Color,
    modifier: Modifier = Modifier,
    highRes: Boolean = false,
    initialsCount: Int = 1,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelMedium,
) {
    val urls = remember(avatarUrl, highRes) { soundCloudImageUrls(avatarUrl, highRes) }
    val initials = remember(name, initialsCount) {
        name.trim().take(initialsCount).uppercase().ifBlank { "?" }
    }
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.24f))
            .border(1.dp, accent.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = textStyle,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        SoundCloudImage(urls)
    }
}
