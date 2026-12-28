package dev.soundwave.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.annotation.WorkerThread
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
class SessionStore internal constructor(
    encryptedPrefs: () -> SharedPreferences,
    legacyPrefs: () -> SharedPreferences,
) {
    constructor(context: Context) : this(
        { createEncryptedPrefs(context.applicationContext) },
        { context.applicationContext.getSharedPreferences(LEGACY_OFFICIAL_FILE, Context.MODE_PRIVATE) },
    )

    private val prefs by lazy(encryptedPrefs)
    private val legacy by lazy(legacyPrefs)

    @WorkerThread
    @SuppressLint("UseKtx") // KTX edit(commit = true) discards the result needed to protect migration.
    private fun SharedPreferences.commitChanges(changes: SharedPreferences.Editor.() -> Unit): Boolean =
        edit().apply(changes).commit()

    @WorkerThread
    private fun commitSession(vararg keys: String, changes: SharedPreferences.Editor.() -> Unit) {
        val before = prefs.all
        if (prefs.commitChanges(changes)) return
        // Android publishes the in-memory change even if the disk write failed. A second
        // SessionStore in this process must not see an uncommitted migration as complete.
        val restored = prefs.commitChanges {
            for (key in keys) {
                when (val value = before[key]) {
                    is String -> putString(key, value)
                    is Long -> putLong(key, value)
                    else -> remove(key)
                }
            }
        }
        check(restored) { "Could not restore session preferences" }
        error("Could not persist session preferences")
    }

    @WorkerThread
    private fun clearLegacy() {
        check(legacy.commitChanges { clear() }) { "Could not clear legacy session" }
    }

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
                "session store: hasToken=true hasRefresh=${stored.refreshToken != null}",
            )
        }
        return stored
    }

    @WorkerThread
    fun save(accessToken: String, refreshToken: String?, expiresAt: Long?, userId: Long?) {
        commitSession(KEY_ACCESS, KEY_REFRESH, KEY_EXPIRES, KEY_USER) {
            putString(KEY_ACCESS, accessToken)
            putString(KEY_REFRESH, refreshToken)
            putLong(KEY_EXPIRES, expiresAt ?: 0L)
            putLong(KEY_USER, userId ?: 0L)
        }
    }

    @WorkerThread
    fun loadOfficial(): StoredOfficialSession? {
        val encryptedToken = prefs.getString(KEY_OFFICIAL_TOKEN, null)?.takeIf { it.isNotBlank() }
        if (encryptedToken != null) {
            val dd = prefs.getString(KEY_OFFICIAL_DATADOME, null)?.takeIf { it.isNotBlank() }
            val userId = prefs.getLong(KEY_OFFICIAL_USER, 0L).takeIf { it > 0L }
            // A previous run may have stopped between the durable write and legacy cleanup.
            if (legacy.contains("token")) clearLegacy()
            return StoredOfficialSession(encryptedToken, dd, userId)
        }

        // One-time migration from legacy plaintext sc_official prefs, then wipe plaintext.
        val legacyToken = legacy.getString("token", null)?.takeIf { it.isNotBlank() } ?: return null
        val legacyDd = legacy.getString("datadome", null)?.removePrefix("datadome=")?.takeIf { it.isNotBlank() }
        saveOfficial(legacyToken, legacyDd)
        clearLegacy()
        return StoredOfficialSession(legacyToken, legacyDd)
    }

    @WorkerThread
    fun saveOfficial(token: String, datadome: String?) {
        val cleanDd = datadome?.removePrefix("datadome=")?.takeIf { it.isNotBlank() }
        commitSession(KEY_OFFICIAL_TOKEN, KEY_OFFICIAL_DATADOME, KEY_OFFICIAL_USER) {
            putString(KEY_OFFICIAL_TOKEN, token)
            putString(KEY_OFFICIAL_DATADOME, cleanDd)
            remove(KEY_OFFICIAL_USER)
        }
    }

    @WorkerThread
    fun saveOfficialUserId(id: Long) {
        commitSession(KEY_OFFICIAL_USER) { putLong(KEY_OFFICIAL_USER, id) }
    }

    @WorkerThread
    fun clearOfficial() {
        // Never allow an older plaintext login to reappear after logout.
        clearLegacy()
        commitSession(KEY_OFFICIAL_TOKEN, KEY_OFFICIAL_DATADOME, KEY_OFFICIAL_USER) {
            remove(KEY_OFFICIAL_TOKEN)
            remove(KEY_OFFICIAL_DATADOME)
            remove(KEY_OFFICIAL_USER)
        }
    }

    /** True until the account has been restored or greeted once on this install. */
    fun greetingShown(): Boolean = prefs.getBoolean(KEY_GREETING_SHOWN, false)

    fun markGreetingShown() {
        prefs.edit { putBoolean(KEY_GREETING_SHOWN, true) }
    }

    @WorkerThread
    fun clear() {
        commitSession(KEY_ACCESS, KEY_REFRESH, KEY_EXPIRES, KEY_USER) {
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
