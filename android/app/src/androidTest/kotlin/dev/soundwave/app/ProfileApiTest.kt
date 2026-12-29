package dev.soundwave.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soundwave.app.data.ProfileApi
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.UnconfirmedProfile
import dev.soundwave.app.data.WebMutationClient.Result
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.domain.ProfileFields
import dev.soundwave.app.ui.state.profileError
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Recording transport: no real account, keys, or network. */
@RunWith(AndroidJUnit4::class)
class ProfileApiTest {
    private val me = JSONObject("""{"id":42,"username":"Initial","permalink":"example","private_data":"not-for-put"}""")

    @Test fun pairedSessionUsesFreshMobileProfileForLoadPreflightAndReadback() = runBlocking {
        val location = JSONObject().put("city", "Paris").put("country_code", "fr")
        me.put("location", location)
        var reads = 0
        var writes = 0
        val api = ProfileApi("42", readPaired = {
            reads++
            Result(200, JSONObject().put("user", me).toString())
        }) { method, path, body ->
            // Regression: a paired session must not require a web GET /me to open the editor.
            assertEquals("PUT", method)
            assertEquals("/me", path)
            val patch = JSONObject(checkNotNull(body))
            assertEquals(1, patch.length())
            location.put("city", patch.getString("city"))
            writes++
            Result(204, "")
        }
        val original = api.load()
        assertEquals(0, writes)
        assertEquals("Paris", original.fields.city)
        assertEquals("FR", original.fields.countryCode)
        val saved = api.save(original, ProfileChange.Metadata(original.fields.copy(city = "Lyon")))
        assertEquals("Lyon", saved.fields.city)
        assertEquals(3, reads)
        assertEquals(1, writes)
        me.put("id", 43)
        val late = runCatching { api.save(saved, ProfileChange.Metadata(original.fields)) }.exceptionOrNull()
        assertTrue(late is UnconfirmedProfile)
        assertEquals(1, writes)
    }

    @Test fun editingBioCannotClearOrSendHiddenNames() = runBlocking {
        me.put("first_name", "First").put("last_name", "Last")
        val api = ProfileApi("42", readPaired = { Result(200, me.toString()) }) { _, _, body ->
            val patch = JSONObject(checkNotNull(body))
            assertEquals(setOf("description"), patch.keys().asSequence().toSet())
            me.put("description", patch.getString("description"))
            Result(204, "")
        }
        val profile = api.load()
        val edited = profile.fields.applyEdits(ProfileFields("Initial", description = "One\nTwo"))
        val result = api.save(profile, ProfileChange.Metadata(edited))
        assertEquals(profile.fields.copy(description = "One\nTwo"), result.fields)
    }

    @Test fun countryChangeAndRemovalOnlySendCountryCode() = runBlocking {
        val location = JSONObject().put("city", "Amsterdam").put("country_code", "fr")
        me.put("location", location)
        val codes = mutableListOf<String>()
        val api = ProfileApi("42", readPaired = { Result(200, me.toString()) }) { method, path, body ->
            assertEquals("PUT", method)
            assertEquals("/me", path)
            val patch = JSONObject(checkNotNull(body))
            assertEquals(1, patch.length())
            val code = patch.getString("country_code")
            codes += code
            location.put("country_code", code.ifEmpty { JSONObject.NULL })
            Result(204, "")
        }
        var profile = api.load()
        for (code in listOf("NL", "")) {
            profile = api.save(profile, ProfileChange.Metadata(profile.fields.copy(countryCode = code)))
            assertEquals(code, profile.fields.countryCode)
            assertEquals("Amsterdam", profile.fields.city)
        }
        assertEquals(listOf("NL", ""), codes)
    }

    @Test fun deniedReadDoesNotClaimEditingIsForbiddenOrResubmitAWrittenChange() = runBlocking {
        var denied = true
        var writes = 0
        val api = ProfileApi("42", readPaired = {
            if (denied) Result(403, "private details") else Result(200, me.toString())
        }) { _, _, _ ->
            writes++
            denied = true
            Result(204, "")
        }
        val failure = runCatching { api.load() }.exceptionOrNull() as Exception
        assertEquals(R.string.profile_read_denied, failure.profileError(saving = false))
        denied = false
        val original = api.load()
        val change = ProfileChange.Metadata(original.fields.copy(firstName = "Example"))
        denied = true
        val preflight = runCatching { api.save(original, change) }.exceptionOrNull() as Exception
        assertEquals(R.string.profile_read_denied, preflight.profileError(saving = true))
        assertEquals(0, writes)
        denied = false
        val verification = runCatching { api.save(original, change) }.exceptionOrNull() as Exception
        assertEquals(R.string.profile_unconfirmed, verification.profileError(saving = true))
        assertEquals(1, writes)
    }

    @Test fun actualWriteDenialKeepsItsOwnErrorAndDoesNotRetry() = runBlocking {
        var writes = 0
        val api = ProfileApi("42", readPaired = { Result(200, me.toString()) }) { _, _, _ ->
            writes++
            Result(403, "denied")
        }
        val original = api.load()
        val failure = runCatching {
            api.save(original, ProfileChange.Metadata(original.fields.copy(firstName = "Example")))
        }.exceptionOrNull() as Exception
        assertEquals(R.string.profile_forbidden, failure.profileError(saving = true))
        assertEquals(1, writes)
    }

    @Test fun onlyChangedFieldsAreSentAndReadBack() = runBlocking {
        var writes = 0
        val api = ProfileApi("42") { method, path, body ->
            assertEquals("/me", path)
            if (method == "GET") Result(200, me.toString()) else {
                assertEquals("PUT", method)
                val patch = JSONObject(checkNotNull(body))
                val keys = patch.keys().asSequence().toSet()
                if (writes++ == 0) {
                    assertEquals(setOf("username", "city", "country_code", "first_name", "last_name", "description"), keys)
                } else assertEquals(setOf("description"), keys)
                keys.forEach { me.put(it, patch.getString(it)) }
                Result(204, "")
            }
        }
        val expected = ProfileFields("Changed", "Line 1\nLine 2", "Paris", "FR", "First", "Last")
        val saved = api.save(api.load(), ProfileChange.Metadata(expected))
        assertEquals(expected, saved.fields)
        assertEquals(expected.username, saved.artist.name)
        assertEquals("", api.save(saved, ProfileChange.Metadata(expected.copy(description = ""))).fields.description)
        assertEquals(2, writes)
    }

    @Test fun ignoredChangesAndWrongOwnerAreNotSuccess() = runBlocking {
        var writes = 0
        val api = ProfileApi("42") { method, _, _ ->
            if (method == "PUT") writes++
            Result(200, me.toString())
        }
        val old = api.load()
        val change = ProfileChange.Metadata(old.fields.copy(username = "New"))
        suspend fun reject() = assertTrue(runCatching { api.save(old, change) }.exceptionOrNull() is UnconfirmedProfile)
        reject() // 200 OK but unchanged
        me.put("username", "Changed elsewhere")
        reject()
        me.put("id", 43)
        reject()
        assertEquals(1, writes)
    }

    @Test fun serverDenialsAreLocalizedAndDoNotExposeResponses() = runBlocking {
        for ((status, message) in listOf(401 to R.string.profile_auth_error, 403 to R.string.notice_captcha,
            405 to R.string.profile_unavailable, 422 to R.string.profile_invalid, 429 to R.string.notice_too_many)) {
            val api = ProfileApi("42") { method, _, _ ->
                if (method == "GET") Result(200, me.toString()) else Result(status, "captcha and private error details")
            }
            val old = api.load()
            val e = runCatching { api.save(old, ProfileChange.Metadata(old.fields.copy(city = "London"))) }.exceptionOrNull()
            assertTrue(e is SoundCloudStatusException)
            assertEquals(message, (e as SoundCloudStatusException).profileError(saving = true))
        }
    }

    @Test fun processingAvatarRetriesOnlyTheOwnerRead() = runBlocking {
        val url = "https://i1.sndcdn.com/new-large.jpg"
        var writes = 0
        var readsAfterUpload = 0
        val api = ProfileApi("42") { method, _, _ ->
            if (method == "PUT") {
                writes++
                Result(200, JSONObject().put("avatar_url", url).toString())
            } else {
                if (writes > 0 && ++readsAfterUpload == 2) me.put("avatar_url", url)
                Result(200, me.toString())
            }
        }
        val saved = api.save(api.load(), ProfileChange.Avatar(byteArrayOf(1)))
        assertEquals(url, saved.artist.avatarUrl)
        assertEquals(1, writes)
        assertEquals(2, readsAfterUpload)
    }

    @Test fun avatarRequiresNewTrustedUrlFromOwnerReadback() = runBlocking {
        val api = ProfileApi("42") { method, path, body ->
            if (method == "PUT") {
                assertEquals("/me/profile/avatar", path)
                val json = JSONObject(checkNotNull(body))
                assertEquals(1, json.length())
                assertEquals("AQID", json.getString("image_data"))
                me.put("avatar_url", "https://i1.sndcdn.com/test-large.jpg")
            }
            Result(200, me.toString())
        }
        val change = ProfileChange.Avatar(byteArrayOf(1, 2, 3))
        val saved = api.save(api.load(), change)
        assertEquals("https://i1.sndcdn.com/test-large.jpg", saved.artist.avatarUrl)
        assertTrue(runCatching { api.save(saved, change) }.exceptionOrNull() is UnconfirmedProfile)
    }
}
