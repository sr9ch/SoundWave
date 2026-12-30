package dev.soundwave.app.ui.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.domain.Track
import dev.soundwave.app.ui.components.ArtworkTile
import dev.soundwave.app.ui.displayArtist
import dev.soundwave.app.ui.displayTitle
import dev.soundwave.app.ui.openSoundCloudTrack
import dev.soundwave.app.ui.theme.*

@Composable
internal fun VinylHeader(track: Track, dismiss: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SurfaceElevated)) {
        ArtworkTile(track.artworkPalette, Modifier.matchParentSize().blur(28.dp),
            track.artworkUrl, showMonogram = false)
        val tint = SurfaceBase
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
            tint.copy(alpha = .46f), tint.copy(alpha = .88f),
        ))))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.widthIn(max = 390.dp).fillMaxWidth(.44f).aspectRatio(1.55f)) {
                Box(Modifier.fillMaxHeight(.91f).aspectRatio(1f).align(Alignment.CenterEnd)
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
                    Box(Modifier.fillMaxSize(.14f).background(Color(0xFF303030), CircleShape))
                }
                ArtworkTile(track.artworkPalette, Modifier.fillMaxHeight().aspectRatio(1f)
                    .shadow(7.dp, RoundedCornerShape(9.dp)), track.artworkUrl, cornerRadius = 9.dp)
            }
            Column(Modifier.weight(1f).padding(top = 18.dp)) {
                Text(track.displayTitle(), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(track.displayArtist(), style = MaterialTheme.typography.bodyLarge,
                    color = TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(dismiss, Modifier.align(Alignment.TopEnd)) {
            Icon(Icons.Rounded.Close, stringResource(R.string.close), Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun ShareTargets(link: String) {
    val context = LocalContext.current
    val resources = LocalResources.current
    fun toast(label: Int) = Toast.makeText(context, resources.getString(label), Toast.LENGTH_SHORT).show()
    fun share(telegram: Boolean) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        if (telegram) {
            val result = runCatching { context.startActivity(Intent(intent).setPackage("org.telegram.messenger")) }
            if (result.isSuccess) return
        }
        runCatching { context.startActivity(Intent.createChooser(intent, resources.getString(R.string.share_track))) }
            .onFailure { toast(R.string.share_failed) }
    }
    Text(stringResource(R.string.share_label).uppercase(), Modifier.padding(top = 18.dp, bottom = 10.dp),
        style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.Bold)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            ShareButton(stringResource(R.string.copy_link), Icons.Rounded.ContentCopy) {
                runCatching {
                    val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                    clipboard.setPrimaryClip(ClipData.newPlainText(resources.getString(R.string.share_track), link))
                }.onSuccess { toast(R.string.link_copied) }.onFailure { toast(R.string.share_failed) }
            }
        }
        item { ShareButton(stringResource(R.string.share_label), Icons.Rounded.Share) { share(false) } }
        item { ShareButton("Telegram", Icons.AutoMirrored.Rounded.Send, Color(0xFF229ED9), Color.White) { share(true) } }
        item {
            ShareButton(stringResource(R.string.open_soundcloud), Icons.AutoMirrored.Rounded.OpenInNew) {
                context.openSoundCloudTrack(link, resources)
            }
        }
    }
}

@Composable
private fun ShareButton(
    label: String, icon: ImageVector, background: Color = SurfaceHigh,
    tint: Color = TextPrimary, action: () -> Unit,
) {
    Column(Modifier.widthIn(min = 70.dp, max = 120.dp).clickable(role = Role.Button, onClick = action),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(50.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(25.dp), tint)
        }
        Text(label, style = MaterialTheme.typography.labelMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
