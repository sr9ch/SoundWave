package dev.soundwave.app.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/** Exercise the platform JSON parser with the actual GitHub asset naming convention, offline. */
@RunWith(AndroidJUnit4::class)
class GitHubReleasesTest {
    private val url = "https://github.com/sr9ch/SoundWave/releases/download/v1.0.0/SoundWave-v1.0.0.apk"
    private val digest = "227eee5c7424da8704a73d212b9a6d046fae767b8208f7908d6bb2e1f144bec2"
    private val release = """
        {"tag_name":"v1.0.0","draft":false,"prerelease":false,"assets":[
          {"name":"SoundWave-v1.0.0.aab","state":"uploaded"},
          {"name":"SoundWave-v1.0.0.apk","state":"uploaded","size":13683799,
           "digest":"sha256:$digest","browser_download_url":"$url"}
        ]}
    """.trimIndent()

    private suspend fun latest(body: String): AppRelease {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://api.github.com/repos/sr9ch/SoundWave/releases/latest", request.url.toString())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body.toResponseBody()).build()
        }.build()
        return GitHubReleases(client).latest()
    }

    @Test fun selectsOnlyThePublishedSignedApk() = runBlocking {
        assertEquals(AppRelease("1.0.0", url, 13_683_799, digest), latest(release))
    }

    @Test fun rejectsIncompleteDraftAndMismatchedAssets() = runBlocking {
        for (invalid in listOf(
            "{}",
            release.replace("\"draft\":false", "\"draft\":true"),
            release.replace("\"prerelease\":false", "\"prerelease\":true"),
            release.replace(".apk", "-unsigned.apk"),
            release.replace(url, "https://example.org/update.apk"),
            release.replace("sha256:$digest", "sha256:abc"),
            release.replace("uploaded", "open"),
        )) {
            assertTrue(runCatching { latest(invalid) }.exceptionOrNull() is IOException)
        }
    }
}
