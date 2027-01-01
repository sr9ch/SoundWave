package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.LikedByUser
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.components.LikersAvatarStack
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.theme.ArtworkScrim
import dev.soundwave.app.ui.theme.ArtworkSecondary

@Composable
internal fun VinylHeader(track: Track, likedBy: List<LikedByUser>, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).testTag("vinyl_header")
        .semantics { dismiss { onDismiss(); true } }) {
        // Below Android 12 blur is a no-op. Use the artwork palette instead of sharp text behind the title.
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            ArtworkTile(track.artworkPalette, Modifier.matchParentSize().blur(28.dp), track.artworkUrl,
                cornerRadius = 0.dp, showMonogram = false)
        } else {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(
                listOf(track.artworkPalette.primary, track.artworkPalette.secondary),
            )))
        }
        Box(Modifier.matchParentSize().background(ArtworkScrim))
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(32.dp, 4.dp)
            .background(Color.White.copy(alpha = .6f), CircleShape))
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                // The sleeve covers the left half of the record, including at compact window sizes.
                Box(Modifier.widthIn(max = 320.dp).fillMaxWidth(.5f).aspectRatio(1.56f)) {
                    Box(Modifier.fillMaxHeight(.90f).aspectRatio(1f).align(Alignment.CenterEnd)
                        .shadow(7.dp, CircleShape), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val black = Color(0xFF080809)
                            val sheen = Color(0xFF39393B)
                            drawCircle(Brush.sweepGradient(listOf(black, sheen, black, black, sheen, black)))
                            repeat(12) {
                                drawCircle(Color.Black.copy(alpha = .35f), size.minDimension * (.294f + it * .017f),
                                    style = Stroke(.6.dp.toPx()))
                            }
                        }
                        ArtworkTile(track.artworkPalette, Modifier.fillMaxSize(.55f).clip(CircleShape),
                            track.artworkUrl, showMonogram = false)
                        Box(Modifier.fillMaxSize(.18f).background(Color(0xFF303030), CircleShape))
                    }
                    ArtworkTile(track.artworkPalette, Modifier.fillMaxHeight().aspectRatio(1f)
                        .shadow(8.dp, RoundedCornerShape(9.dp)), track.artworkUrl, cornerRadius = 9.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(track.displayTitle(), style = MaterialTheme.typography.titleMedium, color = Color.White,
                        fontSize = 16.sp, letterSpacing = .25.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.displayArtist(), style = MaterialTheme.typography.bodyMedium,
                        color = ArtworkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (likedBy.isNotEmpty()) {
                val template = stringResource(when (likedBy.size) {
                    1 -> R.string.track_liked_by
                    2 -> R.string.track_liked_by_two
                    else -> R.string.track_liked_by_others
                })
                val line = formatLikedBy(template, likedBy)
                Row(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = line.text },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LikersAvatarStack(likedBy, size = 26.dp, describe = false)
                    Text(line, color = Color.White, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val likerPlaceholder = Regex("%([12])\\\$s")

/** Style the placeholders, never interpret user names as formatting or markup. */
internal fun formatLikedBy(template: String, users: List<LikedByUser>) = buildAnnotatedString {
    val bold = SpanStyle(fontWeight = FontWeight.Bold)
    var start = 0
    for (match in likerPlaceholder.findAll(template)) {
        append(template.substring(start, match.range.first))
        withStyle(bold) { append(users[match.groupValues[1].toInt() - 1].name) }
        start = match.range.last + 1
    }
    if (start < template.length) withStyle(bold) { append(template.substring(start)) }
}
