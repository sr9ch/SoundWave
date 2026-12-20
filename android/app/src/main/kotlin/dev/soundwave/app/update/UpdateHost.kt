package dev.soundwave.app.update

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.soundwave.app.ui.sheets.UpdateSheet
import kotlinx.coroutines.delay

@Composable
internal fun UpdateHost(model: UpdateViewModel, canShow: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(owner, model) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.checkAutomatically()
                delay(UpdateViewModel.RETRY_INTERVAL_MS)
            }
        }
    }

    fun openInstaller() {
        if (model.state.value.stage != UpdateStage.READY) return
        if (!model.apk.isFile) {
            model.fail("Файл обновления удалён. Скачай его ещё раз.")
            return
        }
        try {
            context.startActivity(installationIntent(context, model.apk))
        } catch (_: ActivityNotFoundException) {
            model.fail("На устройстве нет установщика APK.")
        } catch (_: SecurityException) {
            model.fail("Android запретил установку приложений из SoundWave.")
        }
    }

    val requestInstallAccess = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        // This settings screen does not report the toggle in its result code.
        if (context.packageManager.canRequestPackageInstalls()) openInstaller()
    }

    if (canShow && state.visible) {
        UpdateSheet(
            state = state,
            onDismiss = model::dismiss,
            onIgnore = model::ignore,
            onDownload = model::download,
            onCancel = model::cancelDownload,
            onInstall = {
                if (context.packageManager.canRequestPackageInstalls()) {
                    openInstaller()
                } else {
                    val settings = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", context.packageName, null),
                    )
                    try {
                        requestInstallAccess.launch(settings)
                    } catch (_: ActivityNotFoundException) {
                        openInstaller()
                    } catch (_: SecurityException) {
                        model.fail("Android не разрешил открыть настройки установки.")
                    }
                }
            },
            onRetry = model::checkManually,
        )
    }
}
