package dev.soundwave.app.ui.sheets

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.SingletonImageLoader
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.R
import dev.soundwave.app.ui.state.PlayerSettings
import dev.soundwave.app.ui.state.SoundWaveUiState
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DownloadsSettings(state: SoundWaveUiState, update: (PlayerSettings) -> Unit, export: () -> Unit) {
    val context = LocalContext.current
    val downloads = state.downloads
    val size by produceState<Long?>(null, downloads) {
        value = withContext(Dispatchers.IO) { downloads.mapNotNull { it.localPath }.distinct().sumOf { File(it).length() } }
    }
    SectionTitle(stringResource(R.string.download_summary, downloads.size,
        size?.let { Formatter.formatShortFileSize(context, it) } ?: stringResource(R.string.loading)))
    Explanation(stringResource(R.string.downloads_device_hint))
    val settings = state.playerSettings
    ToggleRow(stringResource(R.string.wifi_only), settings.wifiOnly, { update(settings.copy(wifiOnly = !settings.wifiOnly)) },
        stringResource(R.string.wifi_hint))
    when {
        Build.VERSION.SDK_INT < 29 -> Explanation(stringResource(R.string.export_unsupported))
        state.exportingDownloads -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> SettingsLink(stringResource(R.string.export_music), downloads.isNotEmpty(), export)
    }
    ArtworkCache()
}

@Composable
private fun ArtworkCache() {
    val context = LocalContext.current
    var size by remember { mutableStateOf<Long?>(null) }
    var failed by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(clearing) {
        try {
            size = withContext(Dispatchers.IO) {
                // Only Coil's dedicated artwork_cache. Never traverse the app cache or files directory.
                val loader = SingletonImageLoader.get(context)
                if (clearing) {
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
                loader.diskCache?.size ?: 0L
            }
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally { clearing = false }
    }
    SectionTitle(stringResource(R.string.artwork_cache))
    when {
        clearing -> LinearProgressIndicator(Modifier.fillMaxWidth())
        failed -> Explanation(stringResource(R.string.cache_error))
        else -> Explanation(size?.let { Formatter.formatShortFileSize(context, it) } ?: stringResource(R.string.loading))
    }
    SettingsLink(stringResource(R.string.clear_cache), !clearing) { confirm = true }
    if (confirm) ConfirmAction(R.string.clear_cache, R.string.cache_hint, { confirm = false }) { clearing = true }
}

@Composable
internal fun PrivacySettings(state: SoundWaveUiState, onClearSearch: () -> Unit, onClearHistory: () -> Unit) {
    var clear by remember(state.accountId) { mutableStateOf<Int?>(null) }
    SectionTitle(stringResource(R.string.likes))
    Explanation(when {
        state.accountName == null && state.accountId == null -> stringResource(R.string.cloud_signed_out)
        state.isLoadingLikes -> stringResource(R.string.cloud_syncing)
        state.likesError != null || state.cloudLikeIds == null -> stringResource(R.string.cloud_unknown)
        else -> stringResource(R.string.cloud_count, state.cloudLikeIds.size)
    })
    Explanation(stringResource(R.string.local_count, state.localLikeIds.size))
    SectionTitle(stringResource(R.string.history))
    Explanation(stringResource(R.string.history_scope))
    SettingsLink(stringResource(R.string.clear_recent_searches), state.recentSearches.isNotEmpty() || state.searchQuery.isNotEmpty()) {
        clear = R.string.clear_recent_searches
    }
    SettingsLink(stringResource(R.string.clear_listening), state.historyTrackIds.isNotEmpty()) { clear = R.string.clear_listening }
    clear?.let { action ->
        ConfirmAction(R.string.clear, action, { clear = null },
            if (action == R.string.clear_listening) onClearHistory else onClearSearch)
    }
}

@Composable
internal fun NotificationSettings() {
    val context = LocalContext.current
    val resources = LocalResources.current
    var enabled by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        allowed = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    SectionTitle(stringResource(if (enabled && allowed) R.string.notifications_on else R.string.notifications_off))
    if (Build.VERSION.SDK_INT >= 33) Explanation(stringResource(if (allowed) R.string.permission_yes else R.string.permission_no))
    SettingsLink(stringResource(R.string.system_notifications)) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        runCatching { context.startActivity(intent) }.recoverCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
        }.onFailure { context.message(resources.getString(R.string.action_failed)) }
    }
}

@Composable
internal fun SupportSettings() {
    val context = LocalContext.current
    val resources = LocalResources.current
    Explanation(stringResource(R.string.support_hint))
    SettingsLink(stringResource(R.string.issues)) {
        val url = "https://github.com/sr9ch/SoundWave/issues".toUri()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url)) }
            .onFailure { context.message(resources.getString(R.string.action_failed)) }
    }
}

@Composable
internal fun LegalSettings() {
    val context = LocalContext.current
    var license by remember { mutableStateOf<String?>(null) }
    Explanation(stringResource(R.string.independent))
    SettingsLink(stringResource(R.string.mit_license)) { license = "MIT-SoundWave.txt" }
    SettingsLink(stringResource(R.string.font_license)) { license = "OFL-InterTight.txt" }
    license?.let { asset ->
        val body by produceState<String?>(null, asset) {
            value = withContext(Dispatchers.IO) { context.assets.open("licenses/$asset").bufferedReader().use { it.readText() } }
        }
        AlertDialog(onDismissRequest = { license = null }, text = {
            Text(body ?: stringResource(R.string.loading), Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()))
        }, confirmButton = { TextButton(onClick = { license = null }) { Text(stringResource(R.string.close)) } })
    }
}

/** Deliberately no Context, account, model, logs, network data or user-provided strings. */
internal fun safeDiagnostics(): String =
    "SoundWave ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_TYPE}\nAndroid API ${Build.VERSION.SDK_INT}"

@Composable
internal fun TroubleshootingSettings(reset: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var confirm by remember { mutableStateOf(false) }
    val diagnostics = safeDiagnostics()
    Explanation(diagnostics)
    SettingsLink(stringResource(R.string.copy_diagnostics)) {
        runCatching {
            checkNotNull(context.getSystemService(ClipboardManager::class.java))
                .setPrimaryClip(ClipData.newPlainText("SoundWave", diagnostics))
            if (Build.VERSION.SDK_INT < 33) context.message(resources.getString(R.string.diagnostics_copied))
        }.onFailure { context.message(resources.getString(R.string.action_failed)) }
    }
    ArtworkCache()
    SettingsLink(stringResource(R.string.reset_preferences)) { confirm = true }
    if (confirm) ConfirmAction(R.string.reset_preferences, R.string.reset_hint, { confirm = false }, reset)
}

private fun Context.message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
