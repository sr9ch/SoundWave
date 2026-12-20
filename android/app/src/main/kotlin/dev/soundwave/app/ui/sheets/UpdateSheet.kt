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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.theme.AccentOrange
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
) {
    val title = when (state.stage) {
        UpdateStage.CHECKING -> "Проверка обновлений"
        UpdateStage.CURRENT -> "Обновлений нет"
        UpdateStage.AVAILABLE -> "Доступно обновление"
        UpdateStage.DOWNLOADING -> "Загрузка обновления"
        UpdateStage.READY -> "Обновление готово"
        UpdateStage.ERROR -> "Не удалось обновить SoundWave"
    }
    PlayerSheet(title, onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (state.stage) {
                UpdateStage.CHECKING -> {
                    UpdateDetail("Ищем новую версию на GitHub…")
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentOrange,
                        trackColor = BorderSubtle,
                    )
                }
                UpdateStage.CURRENT -> {
                    UpdateDetail("Установлена последняя версия SoundWave ${BuildConfig.VERSION_NAME}.")
                    PrimaryButton("Готово", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }
                UpdateStage.AVAILABLE -> {
                    val release = checkNotNull(state.release)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "SoundWave ${release.version} · %.1f МБ".format(release.size / (1024.0 * 1024.0)),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                        )
                        UpdateDetail("Сейчас установлена версия ${BuildConfig.VERSION_NAME}. Файл загрузится с GitHub.")
                    }
                    UpdateActions(onDownload, onDismiss, onIgnore)
                }
                UpdateStage.DOWNLOADING -> {
                    val percent = state.progress.coerceIn(0, 100)
                    UpdateDetail("SoundWave ${state.release?.version.orEmpty()} · $percent%")
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentOrange,
                        trackColor = BorderSubtle,
                    )
                    SecondaryButton("Отменить", onClick = onCancel, modifier = Modifier.fillMaxWidth())
                }
                UpdateStage.READY -> {
                    UpdateDetail(
                        "Подтверди обновление в Android. Если потребуется, разреши установку приложений из SoundWave.",
                    )
                    PrimaryButton("Установить", onClick = onInstall, modifier = Modifier.fillMaxWidth())
                }
                UpdateStage.ERROR -> {
                    UpdateDetail(state.message ?: "Проверь подключение к интернету и попробуй снова.")
                    PrimaryButton("Повторить", onClick = onRetry, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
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
                    PrimaryButton("Обновить", onClick = onDownload, modifier = Modifier.fillMaxWidth())
                    SecondaryButton("Позже", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Обновить", onClick = onDownload, modifier = Modifier.weight(1f))
                    SecondaryButton("Позже", onClick = onDismiss, modifier = Modifier.weight(1f))
                }
            }
        }
        TextButton(onClick = onIgnore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Больше не показывать эту версию", color = TextSecondary, textAlign = TextAlign.Center)
        }
    }
}
