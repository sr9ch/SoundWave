package dev.soundwave.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.soundwave.app.R
import dev.soundwave.app.domain.ArtistSummary
import dev.soundwave.app.domain.ProfileConnections
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import kotlinx.coroutines.CancellationException

private fun Context.chooseAudioOutput(resources: android.content.res.Resources) {
    if (Build.VERSION.SDK_INT >= 34 && runCatching { MediaRouter2.getInstance(this).showSystemOutputSwitcher() }
            .getOrDefault(false)) return
    for (action in listOf(Settings.ACTION_CAST_SETTINGS, Settings.ACTION_BLUETOOTH_SETTINGS)) {
        if (runCatching { startActivity(Intent(action)) }.isSuccess) return
    }
    Toast.makeText(this, resources.getString(R.string.no_device_picker), Toast.LENGTH_SHORT).show()
}

private fun Context.profileIntent(url: String): Intent {
    val web = Intent(Intent.ACTION_VIEW, url.toUri())
    val app = Intent(web).setPackage("com.soundcloud.android")
    return if (app.resolveActivity(packageManager) != null) app else web
}

/** SoundCloud's public /me is read-only. Hand editing to the owner in SoundCloud. */
@Composable
internal fun rememberProfileEditor(url: String?, onReturn: () -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val resources = LocalResources.current
    val editor = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { onReturn() }
    if (url == null) return null
    return {
        runCatching { editor.launch(context.profileIntent(url)) }
            .onSuccess { Toast.makeText(context, resources.getString(R.string.edit_profile_help), Toast.LENGTH_LONG).show() }
            .onFailure { Toast.makeText(context, resources.getString(R.string.cannot_open_soundcloud), Toast.LENGTH_SHORT).show() }
    }
}

@Composable
internal fun ProfileToolbar(artist: ArtistSummary, collapsed: Boolean, onBack: () -> Unit, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var menu by remember(artist.id) { mutableStateOf(false) }
    Row(
        Modifier.widthIn(max = 720.dp).fillMaxWidth().background(if (collapsed) SurfaceBase else Color.Transparent)
            .statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileIcon(Icons.AutoMirrored.Rounded.ArrowBack, resources.getString(R.string.back), onBack)
        Text(if (collapsed) artist.name else "", Modifier.weight(1f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextPrimary)
        ProfileIcon(Icons.Outlined.Cast, resources.getString(R.string.audio_output), { context.chooseAudioOutput(resources) })
        Spacer(Modifier.width(8.dp))
        Box {
            ProfileIcon(Icons.Rounded.MoreVert, resources.getString(R.string.profile_menu)) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                artist.profileUrl?.let { url ->
                    DropdownMenuItem(text = { Text(resources.getString(R.string.share_profile)) }, onClick = {
                        menu = false
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                        runCatching { context.startActivity(Intent.createChooser(send, resources.getString(R.string.share_profile))) }
                            .onFailure { Toast.makeText(context, resources.getString(R.string.share_failed), Toast.LENGTH_SHORT).show() }
                    })
                    DropdownMenuItem(text = { Text(resources.getString(R.string.copy_link)) }, onClick = {
                        menu = false
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("SoundCloud", url))
                        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, resources.getString(R.string.link_copied), Toast.LENGTH_SHORT).show()
                    })
                    DropdownMenuItem(text = { Text(resources.getString(R.string.open_soundcloud)) }, onClick = {
                        menu = false
                        runCatching { context.startActivity(context.profileIntent(url)) }
                            .onFailure { Toast.makeText(context, resources.getString(R.string.cannot_open_soundcloud), Toast.LENGTH_SHORT).show() }
                    })
                }
                DropdownMenuItem(text = { Text(resources.getString(R.string.refresh_profile)) }, onClick = { menu = false; onRefresh() })
            }
        }
    }
}

@Composable
private fun ProfileIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Box(Modifier.size(32.dp).background(Color.Black.copy(alpha = 0.78f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = Color.White)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileConnectionsSheet(
    kind: ProfileConnections,
    load: suspend (ProfileConnections) -> List<ArtistSummary>,
    onClose: () -> Unit,
    onSelect: (ArtistSummary) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var people by remember { mutableStateOf<List<ArtistSummary>?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(kind, attempt) {
        error = false
        try {
            people = load(kind)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = SurfaceBase,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(stringResource(kind.labelRes), Modifier.padding(16.dp), style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        val rows = people
        when {
            error -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.list_failed), color = TextSecondary)
                PrimaryButton(text = stringResource(R.string.retry), onClick = { attempt++ })
            }
            rows == null -> CollectionLoading()
            rows.isEmpty() -> Text(stringResource(R.string.empty_list), Modifier.padding(16.dp), color = TextSecondary)
            else -> LazyColumn { items(rows, key = { it.id }) { person -> ArtistRow(person) { onSelect(person) } } }
        }
    }
}
