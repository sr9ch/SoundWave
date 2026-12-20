package dev.soundwave.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class AppRelease(val version: String, val url: String, val size: Long, val sha256: String)

internal interface ReleaseSource {
    suspend fun latest(): AppRelease
    suspend fun download(release: AppRelease, destination: File, onProgress: (Int) -> Unit)
}

private const val REPO = "sr9ch/SoundWave"
private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
private const val MAX_APK_SIZE = 256L * 1024 * 1024
private val stableVersion = Regex("""(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}""")
private val hexDigest = Regex("[0-9a-f]{64}")

internal fun isNewerVersion(candidate: String, installed: String): Boolean {
    val remote = candidate.removePrefix("v")
    val local = installed.removePrefix("v").substringBefore('-').substringBefore('+')
    if (!stableVersion.matches(remote) || !stableVersion.matches(local)) return false
    val parts = remote.split('.').zip(local.split('.'))
    val (next, current) = parts.firstOrNull { (a, b) -> a != b } ?: return false
    return next.toInt() > current.toInt()
}

private fun AppRelease.validate() {
    val expected = "https://github.com/$REPO/releases/download/v$version/SoundWave-v$version.apk"
    if (!stableVersion.matches(version) || url != expected || size !in 1..MAX_APK_SIZE || !hexDigest.matches(sha256)) {
        throw IOException("Некорректные данные обновления")
    }
}

/** Separate client so the music service's cookies and account headers never accompany an update. */
internal class GitHubReleases(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build(),
) : ReleaseSource {
    override suspend fun latest(): AppRelease = fetch(LATEST) { body ->
        if (body.source().request(1024L * 1024 + 1)) throw IOException("Слишком большой ответ GitHub")
        try {
            val root = JSONObject(body.string())
            val tag = root.getString("tag_name")
            if (root.getBoolean("draft") || root.getBoolean("prerelease") || !tag.startsWith("v")) {
                throw IOException("Не найден стабильный выпуск")
            }
            val assets = root.getJSONArray("assets")
            val apk = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.singleOrNull {
                it.optString("name") == "SoundWave-$tag.apk" && it.optString("state") == "uploaded"
            } ?: throw IOException("APK обновления недоступен")
            val digest = apk.getString("digest")
            if (!digest.startsWith("sha256:")) throw IOException("Нет контрольной суммы обновления")
            AppRelease(
                version = tag.removePrefix("v"),
                url = apk.getString("browser_download_url"),
                size = apk.getLong("size"),
                sha256 = digest.removePrefix("sha256:").lowercase(),
            ).also { it.validate() }
        } catch (e: JSONException) {
            throw IOException("Неполный ответ GitHub", e)
        }
    }

    override suspend fun download(release: AppRelease, destination: File, onProgress: (Int) -> Unit) {
        release.validate()
        val context = currentCoroutineContext()
        fetch(release.url) { body ->
            val length = body.contentLength()
            if (length >= 0 && length != release.size) throw IOException("Размер APK не совпадает")
            val directory = destination.absoluteFile.parentFile ?: throw IOException("Нет папки обновлений")
            Files.createDirectories(directory.toPath())
            val temp = File.createTempFile("soundwave-", ".part", directory)
            try {
                val sha = MessageDigest.getInstance("SHA-256")
                val input = body.byteStream()
                val buffer = ByteArray(32 * 1024)
                var bytes = 0L
                var percent = 0
                onProgress(0)
                temp.outputStream().use { output ->
                    while (true) {
                        context.ensureActive()
                        val n = input.read(buffer)
                        if (n == -1) break
                        bytes += n
                        if (bytes > release.size) throw IOException("Размер APK не совпадает")
                        sha.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        val progress = (bytes * 100 / release.size).toInt().coerceAtMost(99)
                        if (progress != percent) {
                            onProgress(progress)
                            percent = progress
                        }
                    }
                }
                if (bytes != release.size || sha.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
                    throw IOException("Не удалось проверить целостность APK")
                }
                context.ensureActive()
                Files.move(temp.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                onProgress(100)
            } finally {
                temp.delete()
            }
        }
    }

    private suspend fun <T> fetch(url: String, read: (ResponseBody) -> T): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", "SoundWave-Android")
            .header("Accept", if (url == LATEST) "application/vnd.github+json" else "application/octet-stream")
            .build()
        val call = http.newCall(request)
        call.timeout().timeout(if (url == LATEST) 20L else 600L, TimeUnit.SECONDS)
        // Keep cancellation attached until the entire body has been consumed and closed.
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching {
                call.execute().use { response ->
                    if (response.code != 200) throw IOException("GitHub HTTP ${response.code}")
                    read(response.body ?: throw IOException("Пустой ответ GitHub"))
                }
            })
        }
    }
}
