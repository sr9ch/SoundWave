package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.R
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.update.UpdateStage
import dev.soundwave.app.update.UpdateUiState

@Composable
internal fun UpdateSheet(
    state: UpdateUiState,
    onDismiss: () -> Unit,
    onIgnore: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onTogglePreviews: (Boolean) -> Unit = {},
) {
    val isPreview = state.release?.isPreview == true
    val title = when (state.stage) {
        UpdateStage.CHECKING -> stringResource(R.string.check_updates)
        UpdateStage.CURRENT -> stringResource(R.string.no_updates)
        UpdateStage.AVAILABLE -> stringResource(if (isPreview) R.string.preview_update_available else R.string.update_available)
        UpdateStage.DOWNLOADING -> stringResource(R.string.update_downloading)
        UpdateStage.READY -> stringResource(R.string.update_ready)
        UpdateStage.ERROR -> stringResource(R.string.update_failed)
    }
    PlayerSheet(title, onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (state.stage) {
                UpdateStage.CHECKING -> {
                    UpdateDetail(stringResource(R.string.looking_for_update))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = BorderSubtle,
                    )
                }
                UpdateStage.CURRENT -> {
                    UpdateDetail(stringResource(R.string.up_to_date, BuildConfig.VERSION_NAME))
                    PreviewChannelRow(state.includePreviews, onTogglePreviews)
                    PrimaryButton(stringResource(R.string.done), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }
                UpdateStage.AVAILABLE -> {
                    val release = checkNotNull(state.release)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val sizeMb = release.size / (1024.0 * 1024.0)
                        Text(
                            text = if (release.isPreview) {
                                stringResource(R.string.preview_version_size, release.version, sizeMb)
                            } else {
                                stringResource(R.string.version_size, release.version, sizeMb)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        UpdateDetail(stringResource(R.string.update_source, BuildConfig.VERSION_NAME))
                    }
                    PreviewChannelRow(state.includePreviews, onTogglePreviews)
                    UpdateActions(onDownload, onDismiss, onIgnore)
                }
                UpdateStage.DOWNLOADING -> {
                    val percent = state.progress.coerceIn(0, 100)
                    UpdateDetail("SoundWave ${state.release?.version.orEmpty()} · $percent%")
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = BorderSubtle,
                    )
                    SecondaryButton(stringResource(R.string.cancel_download), onClick = onCancel, modifier = Modifier.fillMaxWidth())
                }
                UpdateStage.READY -> {
                    UpdateDetail(
                        stringResource(R.string.confirm_update),
                    )
                    PrimaryButton(stringResource(R.string.install), onClick = onInstall, modifier = Modifier.fillMaxWidth())
                }
                UpdateStage.ERROR -> {
                    UpdateDetail(stringResource(state.messageRes ?: R.string.check_connection))
                    PreviewChannelRow(state.includePreviews, onTogglePreviews)
                    PrimaryButton(stringResource(R.string.retry), onClick = onRetry, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun PreviewChannelRow(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    ToggleRow(
        title = stringResource(R.string.preview_builds),
        checked = enabled,
        onToggle = { onToggle(!enabled) },
        subtitle = stringResource(R.string.preview_builds_hint),
    )
}

@Composable
private fun UpdateDetail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
}

@Composable
private fun UpdateActions(onDownload: () -> Unit, onDismiss: () -> Unit, onIgnore: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 264.dp * LocalDensity.current.fontScale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(stringResource(R.string.update), onClick = onDownload, modifier = Modifier.fillMaxWidth())
                    SecondaryButton(stringResource(R.string.later), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton(stringResource(R.string.update), onClick = onDownload, modifier = Modifier.weight(1f))
                    SecondaryButton(stringResource(R.string.later), onClick = onDismiss, modifier = Modifier.weight(1f))
                }
            }
        }
        TextButton(onClick = onIgnore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ignore_version), color = TextSecondary, textAlign = TextAlign.Center)
        }
    }
}
