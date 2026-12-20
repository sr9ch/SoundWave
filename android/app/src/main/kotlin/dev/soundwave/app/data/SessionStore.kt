package dev.soundwave.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.soundwave.app.BuildConfig

data class StoredSession(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAt: Long?,
    val userId: Long?,
)

data class StoredOfficialSession(
    val token: String,
    val datadome: String?,
    val userId: Long? = null,
)

/**
 * Encrypted at rest with a key from Android Keystore. Stores both the web
 * OAuth session and the official mobile pairing session so no token ever rests
 * in plaintext SharedPreferences.
 *
 * If Keystore is temporarily unavailable, leave the file intact. The caller
 * can retry later without writing any credentials to plaintext preferences.
 */
@Suppress("DEPRECATION")
class SessionStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy { createEncryptedPrefs(appContext) }

    fun load(): StoredSession? {
        val access = prefs.getString(KEY_ACCESS, null)?.takeIf { it.isNotBlank() }
        if (access == null) {
            if (BuildConfig.DEBUG) Log.i(TAG, "session store: empty")
            return null
        }
        val stored = StoredSession(
            accessToken = access,
            refreshToken = prefs.getString(KEY_REFRESH, null),
            expiresAt = prefs.getLong(KEY_EXPIRES, 0L).takeIf { it > 0L },
            userId = prefs.getLong(KEY_USER, 0L).takeIf { it > 0L },
        )
        if (BuildConfig.DEBUG) {
            Log.i(
                TAG,
                "session store: hasToken=true hasRefresh=${stored.refreshToken != null} user=${stored.userId}",
            )
        }
        return stored
    }

    fun save(accessToken: String, refreshToken: String?, expiresAt: Long?, userId: Long?) {
        prefs.edit {
            putString(KEY_ACCESS, accessToken)
            putString(KEY_REFRESH, refreshToken)
            putLong(KEY_EXPIRES, expiresAt ?: 0L)
            putLong(KEY_USER, userId ?: 0L)
        }
    }

    fun loadOfficial(): StoredOfficialSession? {
        val encryptedToken = prefs.getString(KEY_OFFICIAL_TOKEN, null)?.takeIf { it.isNotBlank() }
        if (encryptedToken != null) {
            val dd = prefs.getString(KEY_OFFICIAL_DATADOME, null)?.takeIf { it.isNotBlank() }
            val userId = prefs.getLong(KEY_OFFICIAL_USER, 0L).takeIf { it > 0L }
            return StoredOfficialSession(encryptedToken, dd, userId)
        }

        // One-time migration from legacy plaintext sc_official prefs, then wipe plaintext.
        val legacy = appContext.getSharedPreferences(LEGACY_OFFICIAL_FILE, Context.MODE_PRIVATE)
        val legacyToken = legacy.getString("token", null)?.takeIf { it.isNotBlank() } ?: return null
        val legacyDd = legacy.getString("datadome", null)?.removePrefix("datadome=")?.takeIf { it.isNotBlank() }
        saveOfficial(legacyToken, legacyDd)
        legacy.edit { clear() }
        appContext.deleteSharedPreferences(LEGACY_OFFICIAL_FILE)
        return StoredOfficialSession(legacyToken, legacyDd)
    }

    fun saveOfficial(token: String, datadome: String?) {
        val cleanDd = datadome?.removePrefix("datadome=")?.takeIf { it.isNotBlank() }
        prefs.edit(commit = true) {
            putString(KEY_OFFICIAL_TOKEN, token)
            putString(KEY_OFFICIAL_DATADOME, cleanDd)
            remove(KEY_OFFICIAL_USER)
        }
    }

    fun saveOfficialUserId(id: Long) {
        prefs.edit { putLong(KEY_OFFICIAL_USER, id) }
    }

    fun clearOfficial() {
        prefs.edit {
            remove(KEY_OFFICIAL_TOKEN)
            remove(KEY_OFFICIAL_DATADOME)
            remove(KEY_OFFICIAL_USER)
        }
        appContext.getSharedPreferences(LEGACY_OFFICIAL_FILE, Context.MODE_PRIVATE).edit { clear() }
    }

    /** True until the account has been restored or greeted once on this install. */
    fun greetingShown(): Boolean = prefs.getBoolean(KEY_GREETING_SHOWN, false)

    fun markGreetingShown() {
        prefs.edit { putBoolean(KEY_GREETING_SHOWN, true) }
    }

    fun clear() {
        prefs.edit {
            remove(KEY_ACCESS)
            remove(KEY_REFRESH)
            remove(KEY_EXPIRES)
            remove(KEY_USER)
        }
    }

    private companion object {
        const val TAG = "SoundWave"
        const val FILE_NAME = "sc_session"
        const val LEGACY_OFFICIAL_FILE = "sc_official"
        const val KEY_GREETING_SHOWN = "greeting_shown"
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_EXPIRES = "expires_at"
        const val KEY_USER = "user_id"
        const val KEY_OFFICIAL_USER = "official_user_id"
        const val KEY_OFFICIAL_TOKEN = "official_token"
        const val KEY_OFFICIAL_DATADOME = "official_datadome"

        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}
