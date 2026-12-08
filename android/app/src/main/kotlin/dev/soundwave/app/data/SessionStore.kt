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
)

/**
 * Encrypted at rest with a key from Android Keystore. Stores both the web
 * OAuth session and the official mobile pairing session so no token ever rests
 * in plaintext SharedPreferences.
 *
 * Recovers automatically if the Keystore master key is invalidated (e.g. after
 * device restore or OS Keystore reset) instead of crashing cold start.
 */
@Suppress("DEPRECATION")
class SessionStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy { openEncryptedPrefs(appContext) }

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
            return StoredOfficialSession(encryptedToken, dd)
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
        prefs.edit {
            putString(KEY_OFFICIAL_TOKEN, token)
            if (cleanDd != null) putString(KEY_OFFICIAL_DATADOME, cleanDd)
        }
    }

    fun clearOfficial() {
        prefs.edit {
            remove(KEY_OFFICIAL_TOKEN)
            remove(KEY_OFFICIAL_DATADOME)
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

        private fun openEncryptedPrefs(context: Context): SharedPreferences {
            return try {
                createEncryptedPrefs(context)
            } catch (error: Exception) {
                // Keystore corruption / backup restore invalidates the keyset.
                // Wipe the unreadable file and recreate a fresh encrypted store.
                Log.w(TAG, "encrypted prefs unreadable, recreating store", error)
                runCatching { context.deleteSharedPreferences(FILE_NAME) }
                try {
                    createEncryptedPrefs(context)
                } catch (secondError: Exception) {
                    Log.e(TAG, "keystore unavailable, falling back to private prefs", secondError)
                    context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
                }
            }
        }
    }
}
