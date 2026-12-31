package dev.soundwave.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class AppRelease(
    val version: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val isPreview: Boolean = false,
)

internal interface ReleaseSource {
    suspend fun latest(includePreviews: Boolean = false): AppRelease
    suspend fun download(release: AppRelease, destination: File, onProgress: (Int) -> Unit)
}

private const val REPO = "sr9ch/SoundWave"
private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
private const val RELEASES = "https://api.github.com/repos/$REPO/releases?per_page=20"
private const val MAX_APK_SIZE = 256L * 1024 * 1024
private val stableVersion = Regex("""(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}""")
private val releaseVersion = Regex(
    """(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}(?:-(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)(?:\.(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*))*)?""",
)
private val numericId = Regex("""0|[1-9][0-9]*""")
private val hexDigest = Regex("[0-9a-f]{64}")

private val buildMetadata = Regex("""[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*""")

private fun comparableVersion(value: String): String? {
    if ('+' in value && !buildMetadata.matches(value.substringAfter('+'))) return null
    return value.removePrefix("v").substringBefore('+').takeIf(releaseVersion::matches)
}

internal fun compareVersions(left: String, right: String): Int? {
    val a = comparableVersion(left) ?: return null
    val b = comparableVersion(right) ?: return null
    val aCore = a.substringBefore('-').split('.').map(String::toInt)
    val bCore = b.substringBefore('-').split('.').map(String::toInt)
    for (i in 0 until 3) {
        if (aCore[i] != bCore[i]) return aCore[i].compareTo(bCore[i])
    }
    val aPre = if ('-' in a) a.substringAfter('-').split('.') else null
    val bPre = if ('-' in b) b.substringAfter('-').split('.') else null
    if (aPre == null && bPre == null) return 0
    if (aPre == null) return 1
    if (bPre == null) return -1
    val count = minOf(aPre.size, bPre.size)
    for (i in 0 until count) {
        val pa = aPre[i]
        val pb = bPre[i]
        if (pa == pb) continue
        val aNum = numericId.matches(pa)
        val bNum = numericId.matches(pb)
        return when {
            aNum && bNum -> pa.toBigInteger().compareTo(pb.toBigInteger())
            aNum -> -1
            bNum -> 1
            else -> pa.compareTo(pb)
        }
    }
    return aPre.size.compareTo(bPre.size)
}

internal fun isNewerVersion(candidate: String, installed: String, includePreviews: Boolean = false): Boolean {
    if (!includePreviews && '-' in candidate.substringBefore('+')) return false
    val cmp = compareVersions(candidate, installed) ?: return false
    return cmp > 0
}

private fun AppRelease.validate() {
    val expected = "https://github.com/$REPO/releases/download/v$version/SoundWave-v$version.apk"
    if (!releaseVersion.matches(version) || url != expected || size !in 1..MAX_APK_SIZE || !hexDigest.matches(sha256)) {
        throw IOException("Некорректные данные обновления")
    }
}

private fun parseRelease(root: JSONObject, allowPreview: Boolean): AppRelease {
    val tag = root.getString("tag_name")
    val prerelease = root.getBoolean("prerelease")
    if (root.getBoolean("draft") || !tag.startsWith("v")) {
        throw IOException("Не найден подходящий выпуск")
    }
    val version = tag.removePrefix("v")
    val isPreview = prerelease || '-' in version
    if (!allowPreview && (isPreview || !stableVersion.matches(version))) {
        throw IOException("Не найден стабильный выпуск")
    }
    if (allowPreview && !releaseVersion.matches(version)) {
        throw IOException("Не найден подходящий выпуск")
    }
    val assets = root.getJSONArray("assets")
    val apk = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.singleOrNull {
        it.optString("name") == "SoundWave-$tag.apk" && it.optString("state") == "uploaded"
    } ?: throw IOException("APK обновления недоступен")
    val digest = apk.getString("digest")
    if (!digest.startsWith("sha256:")) throw IOException("Нет контрольной суммы обновления")
    return AppRelease(
        version = version,
        url = apk.getString("browser_download_url"),
        size = apk.getLong("size"),
        sha256 = digest.removePrefix("sha256:").lowercase(),
        isPreview = isPreview,
    ).also { it.validate() }
}

/** Separate client so the music service's cookies and account headers never accompany an update. */
internal class GitHubReleases(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build(),
) : ReleaseSource {
    override suspend fun latest(includePreviews: Boolean): AppRelease {
        val url = if (includePreviews) RELEASES else LATEST
        return fetch(url) { body ->
            val maxBytes = if (includePreviews) 4L * 1024 * 1024 else 1024L * 1024
            if (body.source().request(maxBytes + 1)) throw IOException("Слишком большой ответ GitHub")
            try {
                if (!includePreviews) {
                    parseRelease(JSONObject(body.string()), allowPreview = false)
                } else {
                    val array = JSONArray(body.string())
                    var best: AppRelease? = null
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val candidate = try {
                            parseRelease(item, allowPreview = true)
                        } catch (_: IOException) {
                            continue
                        } catch (_: JSONException) {
                            continue
                        }
                        if (best == null || (compareVersions(candidate.version, best.version) ?: 0) > 0) {
                            best = candidate
                        }
                    }
                    best ?: throw IOException("Не найден подходящий выпуск")
                }
            } catch (e: JSONException) {
                throw IOException("Неполный ответ GitHub", e)
            }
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
        val isApi = url == LATEST || url == RELEASES
        val request = Request.Builder().url(url)
            .header("User-Agent", "SoundWave-Android")
            .header("Accept", if (isApi) "application/vnd.github+json" else "application/octet-stream")
            .build()
        val call = http.newCall(request)
        call.timeout().timeout(if (isApi) 20L else 600L, TimeUnit.SECONDS)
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
