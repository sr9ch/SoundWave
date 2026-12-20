package dev.soundwave.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class UpdateFileProvider : FileProvider()

internal class UpdateValidationException(message: String) : IOException(message)

internal fun updateFile(context: Context) = File(context.cacheDir, "updates/SoundWave.apk")

@Suppress("DEPRECATION")
private fun PackageInfo.currentSigners(): Set<Signature> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners?.toSet().orEmpty()
    } else {
        signatures?.toSet().orEmpty()
    }

/** Verify the current signing key as well as the SHA-256 checked during download. */
internal fun checkUpdatePackage(installed: PackageInfo, candidate: PackageInfo, version: String) {
    if (candidate.packageName != installed.packageName || candidate.versionName != version) {
        throw UpdateValidationException("Файл не соответствует приложению или версии обновления.")
    }
    if (PackageInfoCompat.getLongVersionCode(candidate) <= PackageInfoCompat.getLongVersionCode(installed)) {
        throw UpdateValidationException("Установлена более новая или такая же сборка.")
    }
    val signers = installed.currentSigners()
    if (signers.isEmpty() || signers != candidate.currentSigners()) {
        throw UpdateValidationException("Подпись APK не совпадает с установленным SoundWave.")
    }
}

// Android 9/10 collect archive certificates only when GET_SIGNATURES is set.
// Also request SigningInfo to compare the actual current signers on API 28+.
@Suppress("DEPRECATION")
internal val archiveSigningFlags: Int
    get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }

@Suppress("DEPRECATION")
internal suspend fun verifyUpdate(context: Context, apk: File, release: AppRelease) = withContext(Dispatchers.IO) {
    val flags = archiveSigningFlags
    val packages = context.packageManager
    val current = packages.getPackageInfo(context.packageName, flags)
    val next = packages.getPackageArchiveInfo(apk.absolutePath, flags)
        ?: throw UpdateValidationException("Не удалось прочитать загруженный APK.")
    checkUpdatePackage(current, next, release.version)
}

internal fun installationIntent(context: Context, apk: File): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
