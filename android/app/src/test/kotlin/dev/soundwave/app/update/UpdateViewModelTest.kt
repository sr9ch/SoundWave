package dev.soundwave.app.update

import dev.soundwave.app.R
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
        override var lastSuccess: UpdateTime? = null
        override var lastAttempt: UpdateTime? = null
        override var includePreviews: Boolean = false
    }
    private val sixHours = TimeUnit.HOURS.toMillis(6)
    private var now = 1_800_000_000_000L
    private var wallOffset = 0L
    private var boot = 1
    private var elapsedBase = now - 60_000
    private var release = AppRelease("1.2.0", "https://example.invalid/app.apk", 3, "a".repeat(64))
    private var checks = 0
    private var lastIncludePreviews = false
    private var downloads = 0
    private var checkRelease: suspend (Boolean) -> AppRelease = { release }
    private var transfer: suspend ((Int) -> Unit) -> Unit = { it(100) }
    private val source = object : ReleaseSource {
        override suspend fun latest(includePreviews: Boolean): AppRelease {
            checks++
            lastIncludePreviews = includePreviews
            return checkRelease(includePreviews)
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
        UpdateViewModel(source, preferences, "1.1.0", apk, verify) {
            UpdateTime(now + wallOffset, now - elapsedBase, boot)
        }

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
        assertEquals(now, preferences.lastSuccess?.wallMs)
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

    @Test fun clockJumpsCannotBypassOrExtendTheSuccessWindow() {
        model().checkAutomatically()
        wallOffset--
        model().checkAutomatically()
        assertEquals(1, checks)
        wallOffset = sixHours * 2
        now += sixHours - 1
        model().checkAutomatically()
        assertEquals(1, checks)
        wallOffset = -sixHours
        now++
        model().checkAutomatically()
        assertEquals(2, checks)
    }

    @Test fun failedCheckWaitsFromCompletionAcrossRecreationAndClockChanges() {
        val delay = TimeUnit.MINUTES.toMillis(15)
        checkRelease = { _ ->
            now += delay
            throw IOException("offline")
        }
        model().checkAutomatically()
        wallOffset--
        model().checkAutomatically()
        assertEquals(1, checks)
        now += delay - 1
        wallOffset = sixHours
        model().checkAutomatically()
        assertEquals(1, checks)
        now++
        model().checkAutomatically()
        assertEquals(2, checks)
        model().checkManually()
        assertEquals(3, checks)
    }

    @Test fun rebootRecoversOnlyRemainingTimeAndThenIgnoresClockChanges() {
        model().checkAutomatically()
        now += sixHours - 100
        boot++
        elapsedBase = now
        model().checkAutomatically()
        assertEquals(1, checks)
        wallOffset = -sixHours
        now += 100
        model().checkAutomatically()
        assertEquals(2, checks)
    }

    @Test fun futureTimestampAfterRebootDoesNotBlockChecksForever() {
        model().checkAutomatically()
        boot++
        elapsedBase = now
        wallOffset = -TimeUnit.DAYS.toMillis(7)
        model().checkAutomatically()
        now += sixHours - 1
        model().checkAutomatically()
        assertEquals(1, checks)
        now++
        model().checkAutomatically()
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
        checkRelease = { _ -> throw IOException("offline") }
        val vm = model()
        vm.checkAutomatically()
        assertFalse(vm.state.value.visible)
        assertNull(vm.state.value.messageRes)
        assertNull(preferences.lastSuccess)
        now += TimeUnit.MINUTES.toMillis(15) - 1
        vm.checkAutomatically()
        assertEquals(1, checks)
        now++
        checkRelease = { _ -> release }
        vm.checkAutomatically()
        assertEquals(2, checks)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        assertEquals(now, preferences.lastSuccess?.wallMs)
    }

    @Test fun manualCheckJoinsPendingAutomaticRequestAndOverridesIgnoredVersion() {
        val response = CompletableDeferred<AppRelease>()
        preferences.ignoredVersion = release.version
        checkRelease = { _ -> response.await() }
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
        checkRelease = { _ -> response.await() }
        val vm = model()
        vm.checkAutomatically()
        vm.checkManually()
        response.completeExceptionally(IOException("offline"))
        assertEquals(1, checks)
        assertEquals(UpdateStage.ERROR, vm.state.value.stage)
        assertTrue(vm.state.value.visible)
        assertEquals(R.string.update_error_check, vm.state.value.messageRes)
        checkRelease = { _ -> release }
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
        val reason = R.string.update_error_signature
        val vm = model { file, _ ->
            assertTrue(file.isFile)
            throw UpdateValidationException(reason)
        }
        vm.checkManually()
        vm.download()
        // The rejected file is removed on Dispatchers.IO before reporting the failure.
        val failure = withTimeout(5_000) { vm.state.first { it.stage == UpdateStage.ERROR } }
        assertTrue(failure.visible)
        assertEquals(reason, failure.messageRes)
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

    @Test fun enablingPreviewBuildsClearsCooldownAndChecksPreviewsImmediately() {
        val preview = AppRelease(
            "1.2.0-preview.1",
            "https://example.invalid/preview.apk",
            3,
            "c".repeat(64),
            isPreview = true,
        )
        checkRelease = { previews -> if (previews) preview else release.copy(version = "1.1.0") }
        val vm = model()
        vm.checkManually()
        assertEquals(UpdateStage.CURRENT, vm.state.value.stage)
        assertFalse(vm.state.value.includePreviews)
        assertFalse(lastIncludePreviews)
        vm.setIncludePreviews(true)
        assertTrue(preferences.includePreviews)
        assertTrue(lastIncludePreviews)
        assertTrue(vm.state.value.includePreviews)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        assertEquals(preview, vm.state.value.release)
        vm.setIncludePreviews(false)
        assertFalse(preferences.includePreviews)
        assertFalse(lastIncludePreviews)
        assertEquals(UpdateStage.CURRENT, vm.state.value.stage)
    }

    @Test fun optingOutCancelsAnInFlightPreviewAndChecksStable() {
        val gate = CompletableDeferred<Unit>()
        preferences.includePreviews = true
        checkRelease = { previews ->
            if (previews) release.copy(version = "1.3.0-preview.1", isPreview = true) else release
        }
        transfer = { report -> report(50); gate.await(); report(100) }
        val vm = model()
        vm.checkManually()
        vm.download()
        assertEquals(UpdateStage.DOWNLOADING, vm.state.value.stage)
        vm.setIncludePreviews(false)
        gate.complete(Unit)
        assertEquals(UpdateStage.AVAILABLE, vm.state.value.stage)
        assertEquals(release, vm.state.value.release)
        assertFalse(vm.state.value.includePreviews)
        assertFalse(apk.exists())
    }

    @Test fun togglingPreviewsCancelsBackgroundCheckAndPreservesSettingAfterDownload() {
        val pending = CompletableDeferred<AppRelease>()
        checkRelease = { pending.await() }
        val vm = model()
        vm.checkAutomatically()
        assertEquals(UpdateStage.CHECKING, vm.state.value.stage)
        assertFalse(vm.state.value.visible)
        vm.setIncludePreviews(true)
        pending.complete(release)
        assertNull(preferences.lastSuccess)
        assertNull(preferences.lastAttempt)
        assertTrue(vm.state.value.includePreviews)
        assertEquals(UpdateStage.CURRENT, vm.state.value.stage)

        val gate = CompletableDeferred<Unit>()
        checkRelease = { _ -> release }
        transfer = { report ->
            report(50)
            gate.await()
            report(100)
        }
        vm.checkManually()
        vm.download()
        assertEquals(UpdateStage.DOWNLOADING, vm.state.value.stage)
        vm.setIncludePreviews(false)
        assertFalse(vm.state.value.includePreviews)
        gate.complete(Unit)
        assertEquals(UpdateStage.READY, vm.state.value.stage)
        assertFalse(vm.state.value.includePreviews)
    }
}
