package dev.soundwave.app.data

import dev.soundwave.app.domain.EditableProfile
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileFields
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.Base64
import java.util.Locale

internal class UnconfirmedProfile(val actual: EditableProfile? = null) : Exception()
internal class ProfileReadDenied : Exception()

/** The web editor sends a flat JSON object, not the public API's user wrapper.
 * Always read back from the same authenticated session; a 2xx alone is not proof of a change.
 */
internal class ProfileApi(
    private val owner: String,
    private val readPaired: (suspend () -> WebMutationClient.Result)? = null,
    private val webRequest: suspend (method: String, path: String, body: String?) -> WebMutationClient.Result,
) {
    private suspend fun call(method: String, path: String, body: JSONObject? = null, afterWrite: Boolean = false): String {
        currentCoroutineContext().ensureActive()
        val response = if (method == "GET" && readPaired != null) {
            readPaired()
        } else {
            webRequest(method, path, body?.toString())
        }
        currentCoroutineContext().ensureActive()
        if (!response.ok) {
            val captcha = response.status == 403 && response.body.contains("captcha", true)
            if (afterWrite && !captcha) throw UnconfirmedProfile()
            if (method == "GET" && response.status == 403 && !captcha) throw ProfileReadDenied()
            throw SoundCloudStatusException(response.status, captcha)
        }
        return response.body
    }

    private suspend fun me(afterWrite: Boolean = false): JSONObject {
        val root = JSONObject(call("GET", "/me", afterWrite = afterWrite))
        val row = root.optJSONObject("user") ?: root
        if (row.entityId("users")?.toString() != owner || row.text("username") == null) throw UnconfirmedProfile()
        return row
    }

    suspend fun load(): EditableProfile = me().snapshot()

    suspend fun save(original: EditableProfile, change: ProfileChange): EditableProfile {
        require(original.artist.id == owner)
        // A newly paired session or a simultaneous web edit must not receive someone else's draft.
        val current = me().snapshot()
        when (change) {
            is ProfileChange.Metadata -> {
                require(change.fields.valid)
                val before = original.fields.payload()
                val patch = change.fields.payload().filter { (key, value) -> before[key] != value }
                require(patch.isNotEmpty())
                val fresh = current.fields.payload()
                if (patch.keys.any { fresh[it] != before[it] }) throw UnconfirmedProfile(current)
                call("PUT", "/me", JSONObject(patch))
                val row = me(afterWrite = true)
                val saved = row.snapshot()
                val actual = saved.fields.payload()
                if (patch.any { (key, value) -> !row.hasProfileField(key) || actual[key] != value }) throw UnconfirmedProfile(saved)
                return saved
            }
            is ProfileChange.Avatar -> {
                require(change.jpeg.size in 1..MAX_AVATAR_BYTES)
                if (current.artist.avatarUrl != original.artist.avatarUrl) throw UnconfirmedProfile(current)
                val image = JSONObject().put("image_data", Base64.getEncoder().encodeToString(change.jpeg))
                val reply = call("PUT", "/me/profile/avatar", image)
                val expected = reply.takeIf { it.isNotBlank() }?.let { JSONObject(it).text("avatar_url") }
                // SoundCloud may still be transcoding the upload. Only retry reads, never the PUT.
                var saved = me(afterWrite = true).snapshot()
                for (waitMs in listOf(500L, 1_000L)) {
                    if (saved.artist.avatarUrl != current.artist.avatarUrl && saved.artist.avatarUrl != null) break
                    delay(waitMs)
                    saved = me(afterWrite = true).snapshot()
                }
                val url = saved.artist.avatarUrl
                if (url == null || url == current.artist.avatarUrl || (expected != null && url != expected)) {
                    throw UnconfirmedProfile(saved)
                }
                return saved
            }
        }
    }

    // Mobile /me may nest the location; the web editor always writes flat fields.
    private fun JSONObject.hasProfileField(key: String): Boolean = has(key) ||
        (key in locationKeys && optJSONObject("location")?.has(key) == true)

    private fun JSONObject.locationValue(key: String): String? =
        if (has(key)) sessionValue(key) else optJSONObject("location")?.sessionValue(key)

    private fun JSONObject.snapshot(): EditableProfile {
        val artist = parseJsonArtist(this, isFollowing = false) ?: throw UnconfirmedProfile()
        val fields = ProfileFields(
            username = artist.name,
            description = text("description").orEmpty(),
            city = locationValue("city").orEmpty(),
            countryCode = locationValue("country_code")?.uppercase(Locale.ROOT).orEmpty(),
            firstName = text("first_name").orEmpty(),
            lastName = text("last_name").orEmpty(),
        )
        val avatar = artist.avatarUrl?.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.port == 443 && it.host.endsWith(".sndcdn.com") && it.username.isEmpty() && it.password.isEmpty()
        }
        return EditableProfile(artist.copy(avatarUrl = avatar?.toString()), fields)
    }

    private fun ProfileFields.payload() = mapOf(
        "username" to username, "description" to description, "city" to city,
        "country_code" to countryCode, "first_name" to firstName, "last_name" to lastName,
    )

    companion object {
        const val MAX_AVATAR_BYTES = 2 * 1024 * 1024
        private val locationKeys = setOf("city", "country_code")
    }
}
