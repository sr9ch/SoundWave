package dev.soundwave.app.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateViewModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val apk get() = folder.root.resolve("SoundWave.apk")
    private val preferences = object : UpdatePreferences {
        override var ignoredVersion: String? = null
        override var lastSuccess = 0L
    }
    private val sixHours = TimeUnit.HOURS.toMillis(6)
    private var now = 1_800_000_000_000L
    private var release = AppRelease("1.2.0", "https://example.invalid/app.apk", 3, "a".repeat(64))
    private var checks = 0
    private var downloads = 0
    private var checkRelease: suspend () -> AppRelease = { release }
    private var transfer: suspend ((Int) -> Unit) -> Unit = { it(100) }
    private val source = object : ReleaseSource {
        override suspend fun latest(): AppRelease {
            checks++
            return checkRelease()
        }

        override suspend fun download(release: AppRelease, destination: File, onProgress: (Int) -> Unit) {
            downloads++
            transfer(onProgress)
            destination.writeText("apk")
        }
    }

    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun teardown() = Dispatchers.resetMain()

    private fun model(verify: suspend (File, AppRelease) -> Unit = { _, _ -> }) =
        UpdateViewModel(source, preferences, "1.1.0", apk, verify) { now }

    @Test fun ignoreSurvivesRestartButAllowsManualCheckAndNextRelease() {
        val first = model()
        first.checkAutomatically()
        assertEquals(UpdateStage.AVAILABLE, first.state.value.stage)
        first.ignore()
        assertFalse(first.state.value.visible)
        assertEquals("1.2.0", preferences.ignoredVersion)

        val reopened = model()
        now += sixHours
        reopened.checkAutomatically()
        assertEquals(2, checks)
        assertFalse(reopened.state.value.visible)
        reopened.checkManually()
        assertEquals(3, checks)
        assertTrue(reopened.state.value.visible)
        assertEquals(release, reopened.state.value.release)
        reopened.dismiss()
        assertEquals("1.2.0", preferences.ignoredVersion)

        release = release.copy(version = "1.2.1")
        now += sixHours
        reopened.checkAutomatically()
        assertTrue(reopened.state.value.visible)
        assertEquals(release, reopened.state.value.release)
    }

    @Test fun laterDoesNotIgnoreAndAutomaticIntervalSurvivesRestart() {
        val first = model()
        first.checkAutomatically()
        first.dismiss()
        assertNull(preferences.ignoredVersion)
        assertEquals(now, preferences.lastSuccess)
        val reopened = model()
        now += sixHours - 1
        reopened.checkAutomatically()
        assertEquals(1, checks)
        now++
        reopened.checkAutomatically()
        assertEquals(2, checks)
        assertTrue(reopened.state.value.visible)
        now += sixHours
        reopened.checkAutomatically()
        assertEquals(2, checks)
    }

    @Test fun installedVersionIsSilentUnlessManuallyRequested() {
        release = release.copy(version = "1.1.0")
        val vm = model()
        vm.checkAutomatically()
        assertFalse(vm.state.value.visible)
        vm.checkManually()
        assertTrue(vm.state.value.visible)
        assertEquals(UpdateStage.CURRENT, vm.state.value.stage)
        assertNull(vm.state.value.release)
    }

    @Test fun offlineAutomaticCheckStaysSilentAndRetriesAfterFifteenMinutes() {
        checkRelease = { throw IOException("offline") }
        val vm = model()
        vm.checkAutomatically()
        assertFalse(vm.state.value.visible)
        assertNull(vm.state.value.message)
        assertEquals(0L, preferences.lastSuccess)
        now += TimeUnit.MINUTES.toMillis(15) - 1
        vm.checkAutomatically()
        assertEquals(1, checks)
        now++
        checkRelease = { release }
        vm.checkAutomatically()
        assertEquals(2, checks)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        assertEquals(now, preferences.lastSuccess)
    }

    @Test fun manualCheckJoinsPendingAutomaticRequestAndOverridesIgnoredVersion() {
        val response = CompletableDeferred<AppRelease>()
        preferences.ignoredVersion = release.version
        checkRelease = { response.await() }
        val vm = model()
        vm.checkAutomatically()
        assertFalse(vm.state.value.visible)
        vm.checkAutomatically()
        vm.checkManually()
        vm.checkManually()
        assertEquals(UpdateStage.CHECKING, vm.state.value.stage)
        assertTrue(vm.state.value.visible)
        assertEquals(1, checks)
        response.complete(release)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        assertTrue(vm.state.value.visible)
        assertEquals(1, checks)
    }

    @Test fun joinedManualCheckShowsNetworkFailureAndCanRetryImmediately() {
        val response = CompletableDeferred<AppRelease>()
        checkRelease = { response.await() }
        val vm = model()
        vm.checkAutomatically()
        vm.checkManually()
        response.completeExceptionally(IOException("offline"))
        assertEquals(1, checks)
        assertEquals(UpdateStage.ERROR, vm.state.value.stage)
        assertTrue(vm.state.value.visible)
        assertFalse(vm.state.value.message.isNullOrBlank())
        checkRelease = { release }
        vm.checkManually()
        assertEquals(2, checks)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
    }

    @Test fun cancellingPartialDownloadAllowsRetryAndIgnoresLateCompletion() {
        val gate = CompletableDeferred<Unit>()
        transfer = { report ->
            report(42)
            gate.await()
            report(100)
        }
        var verifications = 0
        val vm = model { file, candidate ->
            assertEquals(apk, file)
            assertEquals(release, candidate)
            assertTrue(file.isFile)
            verifications++
        }
        vm.checkManually()
        vm.download()
        vm.download()
        vm.checkManually()
        assertEquals(1, checks)
        assertEquals(1, downloads)
        assertEquals(UpdateStage.DOWNLOADING, vm.state.value.stage)
        assertEquals(42, vm.state.value.progress)
        vm.cancelDownload()
        gate.complete(Unit)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        assertEquals(0, vm.state.value.progress)
        assertFalse(apk.exists())
        assertEquals(0, verifications)
        vm.download()
        assertEquals(2, downloads)
        assertEquals(1, verifications)
        assertEquals(UpdateStage.READY, vm.state.value.stage)
        assertEquals(100, vm.state.value.progress)
    }

    @Test fun signatureFailureDeletesDownloadedApkAndNeverOffersInstallation() = runBlocking {
        val reason = "Некорректная подпись"
        val vm = model { file, _ ->
            assertTrue(file.isFile)
            throw UpdateValidationException(reason)
        }
        vm.checkManually()
        vm.download()
        // The rejected file is removed on Dispatchers.IO before reporting the failure.
        val failure = withTimeout(5_000) { vm.state.first { it.stage == UpdateStage.ERROR } }
        assertTrue(failure.visible)
        assertEquals(reason, failure.message)
        assertFalse(apk.exists())
        vm.checkManually()
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
    }

    @Test fun onlyAnExistingVerifiedFileForTheSameAssetCanBeReused() {
        val vm = model()
        vm.checkManually()
        vm.download()
        vm.dismiss()
        vm.checkManually()
        assertEquals(UpdateStage.READY, vm.state.value.stage)
        release = release.copy(sha256 = "b".repeat(64))
        vm.checkManually()
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        vm.download()
        assertTrue(apk.delete())
        vm.checkManually()
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
    }
}
