package dev.soundwave.app.update

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.R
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
    @get:StringRes val messageRes: Int? = null,
    val visible: Boolean = false,
    val includePreviews: Boolean = false,
)

internal data class UpdateTime(val wallMs: Long, val elapsedMs: Long, val boot: Int)

internal interface UpdatePreferences {
    var ignoredVersion: String?
    var lastSuccess: UpdateTime?
    var lastAttempt: UpdateTime?
    var includePreviews: Boolean
}

internal class DeviceUpdatePreferences(context: Context) : UpdatePreferences {
    private val prefs = context.getSharedPreferences("soundwave_updates", Context.MODE_PRIVATE)

    override var ignoredVersion: String?
        get() = prefs.getString("ignored", null)
        set(value) = prefs.edit { putString("ignored", value) }

    override var lastSuccess: UpdateTime?
        get() = readTime("checked_at")
        set(value) = writeTime("checked_at", value)

    override var lastAttempt: UpdateTime?
        get() = readTime("attempted_at")
        set(value) = writeTime("attempted_at", value)

    override var includePreviews: Boolean
        get() = prefs.getBoolean("include_previews", false)
        set(value) = prefs.edit { putBoolean("include_previews", value) }

    private fun readTime(key: String): UpdateTime? {
        if (!prefs.contains(key)) return null
        // Releases before 1.1.8 stored only the wall clock in checked_at.
        return UpdateTime(prefs.getLong(key, 0), prefs.getLong("${key}_elapsed", 0), prefs.getInt("${key}_boot", -2))
    }

    private fun writeTime(key: String, time: UpdateTime?) = prefs.edit {
        if (time == null) {
            remove(key)
            remove("${key}_elapsed")
            remove("${key}_boot")
        } else {
            putLong(key, time.wallMs)
            putLong("${key}_elapsed", time.elapsedMs)
            putInt("${key}_boot", time.boot)
        }
    }
}

internal class UpdateViewModel(
    private val source: ReleaseSource,
    private val preferences: UpdatePreferences,
    private val installed: String,
    val apk: File,
    private val verify: suspend (File, AppRelease) -> Unit,
    private val now: () -> UpdateTime,
) : ViewModel() {
    private val mutableState = MutableStateFlow(UpdateUiState(includePreviews = preferences.includePreviews))
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var verified: AppRelease? = null

    fun setIncludePreviews(enabled: Boolean) {
        if (preferences.includePreviews == enabled) return
        preferences.includePreviews = enabled
        preferences.lastSuccess = null
        preferences.lastAttempt = null
        // Keep a stable download across channel changes, but never offer an
        // in-flight preview for installation once the user opts out.
        if (state.value.stage == UpdateStage.DOWNLOADING && (enabled || state.value.release?.isPreview != true)) {
            mutableState.update { it.copy(includePreviews = enabled) }
            return
        }
        operation?.cancel()
        if (state.value.visible) {
            check(manual = true)
        } else {
            mutableState.value = UpdateUiState(includePreviews = enabled)
        }
    }

    fun checkAutomatically() {
        if (state.value.visible || operation?.isActive == true) return
        val time = now()
        fun recent(previous: UpdateTime?, period: Long, save: (UpdateTime?) -> Unit): Boolean {
            if (previous == null) return false
            if (previous.boot == time.boot && time.elapsedMs >= previous.elapsedMs) {
                if (time.elapsedMs - previous.elapsedMs < period) return true
            } else {
                // After a reboot, recover the remaining delay once. A clock set back
                // before the saved date can delay checks by at most one full period.
                val age = (time.wallMs - previous.wallMs).coerceAtLeast(0)
                if (age < period) {
                    save(time.copy(wallMs = time.wallMs - age, elapsedMs = time.elapsedMs - age))
                    return true
                }
            }
            save(null)
            return false
        }
        if (recent(preferences.lastSuccess, TimeUnit.HOURS.toMillis(6)) { preferences.lastSuccess = it }) return
        if (recent(preferences.lastAttempt, RETRY_INTERVAL_MS) { preferences.lastAttempt = it }) return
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
        val includePreviews = preferences.includePreviews
        preferences.lastAttempt = now()
        mutableState.value = UpdateUiState(UpdateStage.CHECKING, visible = manual, includePreviews = includePreviews)
        operation = viewModelScope.launch {
            try {
                val release = source.latest(includePreviews)
                currentCoroutineContext().ensureActive()
                if (preferences.includePreviews != includePreviews) return@launch
                val explicit = state.value.visible
                preferences.lastSuccess = now()
                preferences.lastAttempt = null
                mutableState.value = when {
                    !isNewerVersion(release.version, installed, includePreviews) ->
                        UpdateUiState(visible = explicit, includePreviews = includePreviews)
                    !explicit && release.version == preferences.ignoredVersion ->
                        UpdateUiState(includePreviews = includePreviews)
                    release == verified && apk.isFile ->
                        UpdateUiState(UpdateStage.READY, release, progress = 100, visible = true, includePreviews = includePreviews)
                    else ->
                        UpdateUiState(UpdateStage.AVAILABLE, release, visible = true, includePreviews = includePreviews)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                if (preferences.includePreviews != includePreviews) return@launch
                preferences.lastAttempt = now()
                // An unavailable update service must not interrupt listening.
                mutableState.value = if (state.value.visible) {
                    UpdateUiState(
                        UpdateStage.ERROR,
                        messageRes = R.string.update_error_check,
                        visible = true,
                        includePreviews = includePreviews,
                    )
                } else UpdateUiState(includePreviews = includePreviews)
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
        mutableState.value = UpdateUiState(includePreviews = preferences.includePreviews)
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
                mutableState.update {
                    it.copy(
                        stage = UpdateStage.READY,
                        release = release,
                        progress = 100,
                        visible = true,
                        includePreviews = preferences.includePreviews,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                withContext(Dispatchers.IO) { apk.delete() }
                val detail = (e as? UpdateValidationException)?.messageRes
                fail(detail ?: R.string.update_error_download)
            }
        }
    }

    fun fail(@StringRes messageRes: Int) {
        verified = null
        mutableState.value = UpdateUiState(
            UpdateStage.ERROR,
            messageRes = messageRes,
            visible = true,
            includePreviews = preferences.includePreviews,
        )
    }

    class Factory(private val app: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val context = app.applicationContext
            val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
            return UpdateViewModel(
                source = GitHubReleases(),
                preferences = DeviceUpdatePreferences(context),
                installed = BuildConfig.VERSION_NAME,
                apk = updateFile(context),
                verify = { apk, release -> verifyUpdate(context, apk, release) },
                now = { UpdateTime(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot) },
            ) as T
        }
    }

    companion object {
        val RETRY_INTERVAL_MS = TimeUnit.MINUTES.toMillis(15)
    }
}
