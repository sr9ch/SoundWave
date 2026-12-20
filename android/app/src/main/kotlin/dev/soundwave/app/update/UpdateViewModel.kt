package dev.soundwave.app.update

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.soundwave.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

internal enum class UpdateStage { CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, ERROR }

internal data class UpdateUiState(
    val stage: UpdateStage = UpdateStage.CURRENT,
    val release: AppRelease? = null,
    val progress: Int = 0,
    val message: String? = null,
    val visible: Boolean = false,
)

internal interface UpdatePreferences {
    var ignoredVersion: String?
    var lastSuccess: Long
}

internal class DeviceUpdatePreferences(context: Context) : UpdatePreferences {
    private val prefs = context.getSharedPreferences("soundwave_updates", Context.MODE_PRIVATE)

    override var ignoredVersion: String?
        get() = prefs.getString("ignored", null)
        set(value) = prefs.edit { putString("ignored", value) }

    override var lastSuccess: Long
        get() = prefs.getLong("checked_at", 0L)
        set(value) = prefs.edit { putLong("checked_at", value) }
}

internal class UpdateViewModel(
    private val source: ReleaseSource,
    private val preferences: UpdatePreferences,
    private val installed: String,
    val apk: File,
    private val verify: suspend (File, AppRelease) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutableState = MutableStateFlow(UpdateUiState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var lastAttempt = 0L
    private var verified: AppRelease? = null

    fun checkAutomatically() {
        if (state.value.visible || operation?.isActive == true) return
        val time = now()
        fun recent(timestamp: Long, period: Long) = timestamp > 0 && time - timestamp in 0 until period
        if (recent(preferences.lastSuccess, TimeUnit.HOURS.toMillis(6)) ||
            recent(lastAttempt, RETRY_INTERVAL_MS)
        ) return
        check(manual = false)
    }

    fun checkManually() {
        if (state.value.stage == UpdateStage.DOWNLOADING) return
        if (operation?.isActive == true && state.value.stage == UpdateStage.CHECKING) {
            mutableState.update { it.copy(visible = true) }
            return
        }
        check(manual = true)
    }

    private fun check(manual: Boolean) {
        lastAttempt = now()
        mutableState.value = UpdateUiState(UpdateStage.CHECKING, visible = manual)
        operation = viewModelScope.launch {
            try {
                val release = source.latest()
                currentCoroutineContext().ensureActive()
                val explicit = state.value.visible
                preferences.lastSuccess = now()
                mutableState.value = when {
                    !isNewerVersion(release.version, installed) -> UpdateUiState(visible = explicit)
                    !explicit && release.version == preferences.ignoredVersion -> UpdateUiState()
                    release == verified && apk.isFile ->
                        UpdateUiState(UpdateStage.READY, release, progress = 100, visible = true)
                    else -> UpdateUiState(UpdateStage.AVAILABLE, release, visible = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                // An unavailable update service must not interrupt listening.
                mutableState.value = if (state.value.visible) {
                    UpdateUiState(UpdateStage.ERROR, message = "Не удалось проверить обновления на GitHub.", visible = true)
                } else UpdateUiState()
            }
        }
    }

    fun ignore() {
        val current = state.value
        if (current.stage != UpdateStage.AVAILABLE) return
        preferences.ignoredVersion = current.release?.version
        dismiss()
    }

    fun dismiss() {
        operation?.cancel()
        mutableState.value = UpdateUiState()
    }

    fun cancelDownload() {
        if (state.value.stage != UpdateStage.DOWNLOADING) return
        operation?.cancel()
        mutableState.update { it.copy(stage = UpdateStage.AVAILABLE, progress = 0) }
    }

    fun download() {
        val current = state.value
        val release = current.release ?: return
        if (current.stage != UpdateStage.AVAILABLE) return
        verified = null
        mutableState.value = current.copy(stage = UpdateStage.DOWNLOADING, progress = 0)
        operation = viewModelScope.launch {
            try {
                val job = currentCoroutineContext()
                source.download(release, apk) { percent ->
                    job.ensureActive()
                    mutableState.update {
                        if (it.stage == UpdateStage.DOWNLOADING && it.release == release) {
                            it.copy(progress = percent.coerceIn(0, 100))
                        } else it
                    }
                }
                job.ensureActive()
                verify(apk, release)
                job.ensureActive()
                verified = release
                mutableState.value = current.copy(stage = UpdateStage.READY, progress = 100)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                withContext(Dispatchers.IO) { apk.delete() }
                val detail = (e as? UpdateValidationException)?.message
                fail(detail ?: "Не удалось скачать обновление. Проверь подключение и свободное место.")
            }
        }
    }

    fun fail(message: String) {
        verified = null
        mutableState.value = UpdateUiState(UpdateStage.ERROR, message = message, visible = true)
    }

    class Factory(private val app: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val context = app.applicationContext
            return UpdateViewModel(
                source = GitHubReleases(),
                preferences = DeviceUpdatePreferences(context),
                installed = BuildConfig.VERSION_NAME,
                apk = updateFile(context),
                verify = { apk, release -> verifyUpdate(context, apk, release) },
            ) as T
        }
    }

    companion object {
        val RETRY_INTERVAL_MS = TimeUnit.MINUTES.toMillis(15)
    }
}
