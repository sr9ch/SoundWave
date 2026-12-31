package dev.soundwave.app.update

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class GitHubReleasesTest {
    @get:Rule val folder = TemporaryFolder()
    private val destination get() = folder.root.resolve("updates/app.apk")
    private val release = AppRelease(
        "1.2.0",
        "https://github.com/sr9ch/SoundWave/releases/download/v1.2.0/SoundWave-v1.2.0.apk",
        3L,
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
    )
    private var calls = 0

    private fun source(data: String, status: Int = 200) = GitHubReleases(
        OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val request = chain.request()
            assertEquals(release.url, request.url.toString())
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(data.toResponseBody()).build()
        }.build(),
    )

    @Test fun comparisonRejectsMalformedBuildMetadataAndDuplicatePrefixes() {
        for (invalid in listOf("2.0.0+", "2.0.0+a..b", "2.0.0+build+1", "vv2.0.0")) {
            assertFalse(invalid, isNewerVersion(invalid, "1.0.0", includePreviews = true))
        }
        assertEquals(0, compareVersions("v2.0.0-preview.9+build.007", "2.0.0-preview.9"))
        assertTrue(isNewerVersion("2.0.0+arm64-v8a", "2.0.0-rc.9"))
    }

    @Test fun comparesNumericComponentsAndExcludesPreviewsByDefault() {
        assertTrue(isNewerVersion("1.10.0", "1.9.9"))
        assertTrue(isNewerVersion("v2.0.0", "1.10.7"))
        assertTrue(isNewerVersion("1.1.1", "1.1.0-preview.1"))
        assertTrue(isNewerVersion("1.2.0", "1.2.0-preview.1"))
        for (invalid in listOf("1.1.0", "1.0.9", "1.2", "1.2.0-preview.1", "1.2.0-rc.1", "x", "1.01.4", "999999999999.0.0")) {
            assertFalse(invalid, isNewerVersion(invalid, "1.1.0"))
        }
    }

    @Test fun comparesSemVerPreviewBuildsWhenEnabled() {
        assertTrue(isNewerVersion("1.3.0-preview.1", "1.2.2", includePreviews = true))
        assertTrue(isNewerVersion("1.3.0-preview.2", "1.3.0-preview.1", includePreviews = true))
        assertTrue(isNewerVersion("1.3.0-preview.10", "1.3.0-preview.2", includePreviews = true))
        assertTrue(isNewerVersion("1.3.0", "1.3.0-preview.10", includePreviews = true))
        assertTrue(isNewerVersion("1.3.0-preview.1", "1.3.0-preview", includePreviews = true))
        assertFalse(isNewerVersion("1.2.2", "1.3.0-preview.1", includePreviews = true))
        assertFalse(isNewerVersion("1.3.0-preview.1", "1.3.0-preview.1", includePreviews = true))
        assertFalse(isNewerVersion("1.3.0-preview.1", "1.3.0", includePreviews = true))
        assertFalse(isNewerVersion("1.3.0-preview.01", "1.2.2", includePreviews = true))
        assertFalse(isNewerVersion("1.3.0-", "1.2.2", includePreviews = true))
    }

    @Test fun allowsValidPreviewReleaseDownloadAndRejectsBadPreviewUrl() = runBlocking {
        val preview = AppRelease(
            "1.3.0-preview.1",
            "https://github.com/sr9ch/SoundWave/releases/download/v1.3.0-preview.1/SoundWave-v1.3.0-preview.1.apk",
            3L,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            isPreview = true,
        )
        val okClient = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val request = chain.request()
            assertEquals(preview.url, request.url.toString())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body("abc".toResponseBody()).build()
        }.build()
        GitHubReleases(okClient).download(preview, destination) {}
        assertEquals("abc", destination.readText())
        assertEquals(1, calls)

        val badPreview = preview.copy(
            url = "https://github.com/sr9ch/SoundWave/releases/download/v1.3.0-preview.2/SoundWave-v1.3.0-preview.2.apk",
        )
        assertTrue(runCatching { GitHubReleases(okClient).download(badPreview, destination) {} }.exceptionOrNull() is IOException)
        assertEquals(1, calls)
    }

    @Test fun verifiedDownloadReplacesPreviousFileOnlyOnSuccess() = runBlocking {
        destination.parentFile!!.mkdirs()
        destination.writeText("previous")
        val progress = mutableListOf<Int>()
        source("abc").download(release, destination) {
            if (it < 100) assertEquals("previous", destination.readText())
            progress.add(it)
        }
        assertEquals("abc", destination.readText())
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.sorted().distinct(), progress)
        assertEquals(listOf(destination.name), destination.parentFile!!.list()!!.toList())
    }

    @Test fun badLengthOrDigestLeavesOldApkIntactAndCanBeRetried() = runBlocking {
        destination.parentFile!!.mkdirs()
        destination.writeText("previous")
        for (body in listOf("ab", "abd", "abcd")) {
            val error = runCatching { source(body).download(release, destination) {} }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals("previous", destination.readText())
            assertEquals(listOf(destination.name), destination.parentFile!!.list()!!.toList())
        }
        source("abc").download(release, destination) {}
        assertEquals("abc", destination.readText())
    }

    @Test fun cancellationBeforeVerificationRemovesPartialFile() = runBlocking {
        val job = launch {
            source("abc").download(release, destination) { if (it > 0) cancel() }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(destination.exists())
        assertTrue(destination.parentFile!!.list()!!.isEmpty())
    }

    @Test fun untrustedUrlsAndExcessiveSizesAreRejectedBeforeNetwork() = runBlocking {
        val invalid = listOf(
            release.copy(url = release.url.replace("github.com", "github.com.example")),
            release.copy(url = release.url.replace("https:", "http:")),
            release.copy(size = 0),
            release.copy(size = Long.MAX_VALUE),
            release.copy(sha256 = ""),
        )
        for (asset in invalid) {
            assertTrue(runCatching { source("abc").download(asset, destination) {} }.exceptionOrNull() is IOException)
        }
        assertEquals(0, calls)
    }

    @Test fun rateLimitDoesNotTriggerAnotherRequest() = runBlocking {
        val error = runCatching { source("abc", 429).download(release, destination) {} }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(1, calls)
        assertFalse(destination.exists())
    }
}
