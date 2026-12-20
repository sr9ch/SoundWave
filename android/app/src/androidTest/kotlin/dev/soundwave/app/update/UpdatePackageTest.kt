package dev.soundwave.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class UpdatePackageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val packages = context.packageManager
    private val flags = archiveSigningFlags

    @Test fun installedSigningKeyAndIncreasingBuildCodeAreRequired() {
        val installed = packages.getPackageInfo(context.packageName, flags)
        val candidate = checkNotNull(packages.getPackageArchiveInfo(context.applicationInfo.sourceDir, flags))
        val version = checkNotNull(candidate.versionName)
        fun rejected(info: PackageInfo, tag: String = version) {
            val failure = runCatching { checkUpdatePackage(info, candidate, tag) }.exceptionOrNull()
            assertTrue(failure is UpdateValidationException)
        }
        rejected(installed)
        installed.versionCode--
        checkUpdatePackage(installed, candidate, version)
        rejected(installed, "wrong-version")
        val unrelated = packages.getPackageInfo("android", flags)
        unrelated.versionCode = installed.versionCode
        unrelated.packageName = installed.packageName
        rejected(unrelated)
        installed.packageName = "another.app"
        rejected(installed)
    }

    @Test fun installerReceivesOnlyAReadGrantForTheUpdateDirectory() {
        val dir = checkNotNull(updateFile(context).parentFile)
        dir.mkdirs()
        val file = File.createTempFile("update-test", ".apk", dir)
        try {
            file.writeText("test")
            val intent = installationIntent(context, file)
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("application/vnd.android.package-archive", intent.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            assertEquals("content", intent.data?.scheme)
            assertEquals("${context.packageName}.updates", intent.data?.authority)
            val text = context.contentResolver.openInputStream(checkNotNull(intent.data))
                ?.bufferedReader()?.use { it.readText() }
            assertEquals("test", text)
            assertTrue(runCatching { installationIntent(context, File(context.cacheDir, "other")) }.isFailure)
        } finally {
            file.delete()
        }
    }
}
