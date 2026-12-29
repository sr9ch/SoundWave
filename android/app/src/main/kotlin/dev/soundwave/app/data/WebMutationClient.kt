package dev.soundwave.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.webkit.CookieManager
import androidx.core.content.edit
import co.datadome.sdk.DataDomeInterceptor
import co.datadome.sdk.DataDomeSDK
import co.datadome.sdk.DataDomeSDKListener
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.domain.StreamQuality
import java.math.BigInteger
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/**
 * SoundCloud account mutations and official pairing auth client.
 *
 * Uses Android Keystore-backed [SessionStore] for session persistence so no
 * OAuth tokens are written to plaintext SharedPreferences. Cold-start [init]
 * is zero-I/O; encrypted session hydration happens asynchronously off the main
 * thread via [hydrateSession].
 */
object WebMutationClient {

    data class Result(val status: Int, val body: String) {
        val ok: Boolean get() = status in 200..299
    }

    private const val TAG = "SoundWave"
    private const val BASE = "https://api-mobile.soundcloud.com"
    private const val DATADOME_KEY = "7FC6D561817844F25B65CDD97F28A1"
    private const val HINT_PREFS = "sc_session_hint"
    private const val KEY_HAS_SESSION_HINT = "has_official_session"

    /** Public SoundCloud Android TV client identifiers used for pairing/mutations. */
    const val CLIENT_ID = "nvCx0RFcGkeJvu3OX4Eu1ttc8j43WmQR"
    const val LINK_CLIENT_SECRET = "gLzgELh5yKWxeaijgAy2ClT2F8FlsPJv"
    const val LEGACY_CLIENT_ID = "6okBIAuBlUlhk5hgAzNx6ESc16wSsY5d"
    const val LEGACY_CLIENT_SECRET = "Z5iu74w7Qa0G2m91Ymi0QgN8c0sECYYo"
    private const val AUTH_BASE = "https://api-auth.soundcloud.com"
    private const val APP_VERSION = "2026.12.02-tv-release"
    private const val APP_VERSION_CODE = "385007"
    private const val APP_ENVIRONMENT = "prod"
    private const val ACCEPT = "application/json; charset=utf-8"
    private const val APP_LOCALE = "en"
    private const val ACCEPT_LANGUAGE = "en-US,en;q=0.9"
    private const val REQUESTED_FEATURES = "system_playlist_in_library=true"
    private val USER_AGENT: String by lazy { buildUserAgent() }

    private fun buildUserAgent(): String {
        val parts = Build.VERSION.RELEASE.orEmpty().split('.').map { it.filter(Char::isDigit) }.toMutableList()
        while (parts.size < 3) parts.add("0")
        val version = parts.joinToString(".")
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val device = when {
            model.isBlank() && manufacturer.isBlank() -> "unknown device"
            model.isBlank() -> manufacturer
            manufacturer.isBlank() || model.contains(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
        val ascii = Normalizer.normalize(device, Normalizer.Form.NFD)
            .replace(Regex("[^\\x00-\\x7F]"), "")
        return "SoundCloud/$APP_VERSION (Android $version; $ascii)"
    }

    @SuppressLint("HardwareIds")
    private fun officialUdid(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()
        if (androidId.isNullOrBlank()) return "unknown"
        return runCatching {
            val digest = MessageDigest.getInstance("MD5").digest(androidId.toByteArray(Charsets.UTF_8))
            String.format(Locale.US, "%032x", BigInteger(1, digest))
        }.getOrDefault("unknown")
    }

    private val json = "application/json; charset=UTF-8".toMediaType()
    private val lock = Any()
    private val meMutex = Mutex()
    private val hydrateMutex = Mutex()

    @Volatile private var appContext: Context? = null
    @Volatile private var sessionStore: SessionStore? = null
    @Volatile private var hydrated = false
    @Volatile private var hasSessionHint = false
    @Volatile private var client: OkHttpClient? = null
    @Volatile private var plainClient: OkHttpClient? = null
    @Volatile private var udid: String? = null
    @Volatile private var mobileToken: String? = null
    @Volatile private var mobileTokenSource: String? = null
    @Volatile private var officialToken: String? = null
    @Volatile private var officialDataDome: String? = null
    @Volatile private var cachedOfficialMeJson: String? = null
    @Volatile var officialAccountId: Long? = null
        private set
    @Volatile internal var pairedStreams: PlaybackStreams? = null
        private set

    fun http(): OkHttpClient? = client

    /**
     * Lazy shared plain OkHttpClient reused across API calls and Coil artwork
     * loading. Never constructed on the main thread during cold start.
     */
    fun sharedHttpClient(): OkHttpClient {
        plainClient?.let { return it }
        return synchronized(lock) {
            plainClient ?: OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .build()
                .also { plainClient = it }
        }
    }

    /** Fast non-blocking hint usable on the main thread before encrypted hydration completes. */
    fun hasOfficialSessionHint(): Boolean = officialToken != null || hasSessionHint

    fun hasOfficialSession(): Boolean = officialToken != null

    /**
     * Ultra-fast cold-start init: saves appContext and reads a single boolean
     * UI hint. EncryptedSharedPreferences / Keystore decryption runs off the
     * main thread in [hydrateSession].
     */
    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        hasSessionHint = app.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAS_SESSION_HINT, false) ||
            app.getSharedPreferences("sc_official", Context.MODE_PRIVATE).contains("token")
    }

    private fun store(): SessionStore? {
        sessionStore?.let { return it }
        val ctx = appContext ?: return null
        return synchronized(lock) {
            sessionStore ?: SessionStore(ctx).also { sessionStore = it }
        }
    }

    /** Loads encrypted official session from Android Keystore off the main thread. */
    suspend fun hydrateSession() {
        if (hydrated) return
        hydrateMutex.withLock {
            if (hydrated) return
            withContext(Dispatchers.IO) {
                val storage = store() ?: return@withContext
                val loaded = try {
                    storage.loadOfficial()
                } catch (_: Exception) {
                    Log.w(TAG, "Encrypted session is currently unavailable")
                    return@withContext
                }
                if (loaded != null && officialToken == null) {
                    officialAccountId = loaded.userId
                    officialToken = loaded.token
                    pairedStreams = PlaybackStreams()
                    if (officialDataDome == null) officialDataDome = loaded.datadome
                    setSessionHint(true)
                } else if (officialToken == null) {
                    setSessionHint(false)
                }
                hydrated = true
                if (BuildConfig.DEBUG) {
                    Log.i(TAG, "mutation client hydrated: official=${officialToken != null}")
                }
            }
        }
    }

    private fun setSessionHint(present: Boolean) {
        hasSessionHint = present
        appContext?.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)?.edit {
            putBoolean(KEY_HAS_SESSION_HINT, present)
        }
    }

    suspend fun acceptOfficialSession(token: String, datadome: String?) = hydrateMutex.withLock {
        require(token.isNotBlank() && !token.equals("null", ignoreCase = true))
        val cleanCookie = datadome?.takeIf { it.isNotBlank() }?.removePrefix("datadome=")
        withContext(Dispatchers.IO) {
            checkNotNull(store()).saveOfficial(token, cleanCookie)
            cachedOfficialMeJson = null
            officialAccountId = null
            officialDataDome = cleanCookie
            officialToken = token
            pairedStreams = PlaybackStreams()
            hydrated = true
            setSessionHint(true)
        }
    }

    suspend fun clearMobileToken() = hydrateMutex.withLock {
        withContext(Dispatchers.IO) {
            officialToken = null
            pairedStreams = null
            officialDataDome = null
            officialAccountId = null
            cachedOfficialMeJson = null
            mobileToken = null
            mobileTokenSource = null
            hydrated = true
            setSessionHint(false)
            store()?.clearOfficial()
        }
    }

    suspend fun officialUserJson(): JSONObject? {
        hydrateSession()
        val owner = officialToken ?: return null
        return meMutex.withLock {
            if (owner != officialToken) return@withLock null
            cachedOfficialMeJson?.let { return@withLock JSONObject(it) }
            val result = requestOfficial("GET", "/me", null)
            if (!result.ok) return@withLock null
            val root = runCatching { JSONObject(result.body) }.getOrNull() ?: return@withLock null
            val user = root.optJSONObject("user") ?: root
            val id = user.entityId("users") ?: return@withLock null
            // A profile request may finish after logout or a new pairing.
            hydrateMutex.withLock publish@{
                if (owner != officialToken) return@publish null
                cachedOfficialMeJson = user.toString()
                officialAccountId = id
                withContext(Dispatchers.IO) { runCatching { store()?.saveOfficialUserId(id) } }
                user
            }
        }
    }

    suspend fun officialAccountName(): String? {
        val user = officialUserJson() ?: return null
        return user.text("username")
    }

    internal suspend fun accountApi(legacyToken: String? = null): SoundCloudAccount {
        hydrateSession()
        val paired = officialToken
        val owner = paired ?: legacyToken ?: throw SoundCloudStatusException(401)
        return SoundCloudAccount { request ->
            withContext(Dispatchers.IO) {
                if (paired != officialToken) throw kotlinx.coroutines.CancellationException("Account changed")
                require(request.url.isHttps && request.url.host == "api.soundcloud.com" && request.url.port == 443)
                val authenticated = request.newBuilder()
                    .header("Authorization", "OAuth $owner")
                    .header("Accept", "application/json; charset=utf-8")
                    .build()
                sharedHttpClient().newCall(authenticated).execute().use { response ->
                    if (paired != officialToken) throw kotlinx.coroutines.CancellationException("Account changed")
                    if (!response.isSuccessful) {
                        val challenge = response.code == 403 && response.peekBody(2048).string().contains("captcha", true)
                        throw SoundCloudStatusException(response.code, challenge)
                    }
                    response.body?.string().orEmpty()
                }
            }
        }
    }

    suspend fun requestApiV2(
        method: String,
        path: String,
        webClientId: String,
        body: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        hydrateSession()
        val token = officialToken ?: throw SoundCloudStatusException(401)
        executeV2(method, path, webClientId, body, token, officialDataDome)
    }

    /** Pin credentials for the entire read/write/read sequence, including a legacy web login. */
    internal fun profileApi(
        owner: String,
        webClientId: suspend () -> String,
        legacyToken: String?,
        stillActive: () -> Boolean,
    ): ProfileApi {
        val paired = officialToken
        val token = paired ?: legacyToken ?: throw SoundCloudStatusException(401)
        val cookie = if (paired != null) officialDataDome else null
        fun checkOwner() {
            if (paired != officialToken || !stillActive() ||
                (paired != null && officialAccountId?.toString() != owner)
            ) throw SoundCloudStatusException(401)
        }
        // A paired login can read the mobile /me while web /me rejects the same GET.
        // Bypass the identity cache, not the owner checks: save needs a fresh read on both sides.
        val readPaired: (suspend () -> Result)? = if (paired == null) null else suspend {
            checkOwner()
            val result = withOfficialResponse("GET", "/me", null, expectedToken = paired) { response ->
                Result(response.code, response.body?.string().orEmpty())
            }
            checkOwner()
            result
        }
        return ProfileApi(owner, readPaired) { method, path, body ->
            withContext(Dispatchers.IO) {
                checkOwner()
                val clientId = webClientId()
                checkOwner()
                val result = executeV2(method, path, clientId, body, token, cookie)
                checkOwner()
                if (paired != null && method == "PUT" && result.ok) {
                    meMutex.withLock {
                        checkOwner()
                        cachedOfficialMeJson = null
                    }
                }
                result
            }
        }
    }

    private fun executeV2(
        method: String,
        path: String,
        webClientId: String,
        body: String?,
        token: String,
        cookie: String?,
    ): Result {
        val http = sharedHttpClient().newBuilder().followRedirects(false)
            .retryOnConnectionFailure(method.equals("GET", ignoreCase = true)).build()
        require(path.startsWith('/') && !path.startsWith("//"))
        val base = "https://api-v2.soundcloud.com$path"
        val sep = if (base.contains('?')) '&' else '?'
        val url = if (base.contains("client_id=")) base else "$base${sep}client_id=$webClientId"
        val verb = method.uppercase(Locale.US)
        val payload = body?.toRequestBody(json)
            ?: if (verb == "POST" || verb == "PUT" || verb == "PATCH") ByteArray(0).toRequestBody(null) else null
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "OAuth $token")
            .header("Accept", "application/json, text/plain, */*")
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://soundcloud.com")
            .header("Referer", "https://soundcloud.com/")
            .apply {
                if (!cookie.isNullOrBlank()) header("Cookie", "datadome=$cookie")
            }
            .method(verb, payload)
            .build()
        return http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "api-v2 official: $verb -> ${response.code} (${text.length} bytes)")
            }
            Result(response.code, text)
        }
    }

    private fun resolveUdid(): String {
        udid?.let { return it }
        val ctx = appContext ?: return "unknown"
        return officialUdid(ctx).also { udid = it }
    }

    /**
     * The SDK handles mobile API calls and the legacy web-token path. Building it
     * lazily off the main thread keeps cold launch fast.
     */
    private suspend fun dataDomeClient(): OkHttpClient = withContext(Dispatchers.IO) {
        synchronized(lock) {
            client ?: buildClient(appContext ?: throw IllegalStateException("mutation client не инициализирован"))
                .also { client = it }
        }
    }

    private fun buildClient(context: Context): OkHttpClient {
        val app = context as android.app.Application
        // Official Android TV 2026.12.02 passes its app version (not the SDK
        // version) as the third argument to DataDomeSDK.with.
        val sdk = DataDomeSDK.with(app, DATADOME_KEY, APP_VERSION)
            .listener(object : DataDomeSDKListener() {
                override fun onError(errno: Int, error: String?) {
                    if (BuildConfig.DEBUG) Log.e(TAG, "datadome error $errno: $error")
                }

                override fun onCaptchaSuccess() {
                    super.onCaptchaSuccess()
                    if (BuildConfig.DEBUG) Log.i(TAG, "datadome captcha solved")
                }

                override fun onCaptchaLoaded() {
                    super.onCaptchaLoaded()
                    if (BuildConfig.DEBUG) Log.i(TAG, "datadome captcha loaded")
                }

                override fun onCaptchaCancelled() {
                    super.onCaptchaCancelled()
                    if (BuildConfig.DEBUG) Log.i(TAG, "datadome captcha cancelled")
                }
            })
            .backBehaviour(DataDomeSDK.BackBehaviour.GO_BACKGROUND)
            .activateDatadomeLogger(BuildConfig.DEBUG)

        val interceptor = DataDomeInterceptor(app, sdk)
        return OkHttpClient.Builder()
            .cookieJar(interceptor.getDataDomeCookieJar(SoundCloudCookieJar))
            .addInterceptor(interceptor)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    fun deviceId(): String = resolveUdid()

    suspend fun createPairingCode(): Result {
        val payload = JSONObject().put(
            "device",
            JSONObject()
                .put("id", deviceId())
                .put("type", "television")
                .put("name", "SoundWave"),
        ).toString()
        return requestPublic("POST", "/pairing/codes", payload, CLIENT_ID)
    }

    suspend fun exchangePairing(code: String, pollToken: String): Result {
        val payload = JSONObject()
            .put("client_id", CLIENT_ID)
            .put("scope", "* non-expiring")
            .put("pairing_code", code)
            .put("poll_token", pollToken)
            .toString()
        return requestPublic("POST", "/sign_in/pairing", payload, CLIENT_ID)
    }

    suspend fun pollPairingCode(code: String, pollToken: String): Result =
        requestPublic(
            "GET",
            "/pairing/codes/${Uri.encode(code)}?poll_token=${Uri.encode(pollToken)}",
            null,
            CLIENT_ID,
        )

    fun currentDataDomeCookie(): String? = officialDataDome

    suspend fun requestPublic(
        method: String,
        path: String,
        body: String? = null,
        clientId: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        val http = sharedHttpClient()
        require(path.startsWith('/') && !path.startsWith("//"))
        val base = BASE + path
        val url = clientId?.let {
            val sep = if (base.contains('?')) '&' else '?'
            "$base${sep}client_id=$it"
        } ?: base
        val verb = method.uppercase(Locale.US)
        val payload = body?.toRequestBody(json)
            ?: if (verb == "POST" || verb == "PUT" || verb == "PATCH") {
                ByteArray(0).toRequestBody(null)
            } else {
                null
            }
        val request = Request.Builder()
            .url(url)
            .header("Accept", ACCEPT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("User-Agent", USER_AGENT)
            .header("App-Version", APP_VERSION_CODE)
            .header("App-Locale", APP_LOCALE)
            .header("App-Environment", APP_ENVIRONMENT)
            .header("App-Requested-Features", REQUESTED_FEATURES)
            .header("UDID", resolveUdid())
            .method(verb, payload)
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "public result: $verb -> ${response.code}")
            }
            Result(response.code, text)
        }
    }

    suspend fun requestOfficial(
        method: String,
        path: String,
        body: String? = null,
    ): Result = withOfficialResponse(method, path, body) { response ->
        val text = response.body?.string().orEmpty()
        if (BuildConfig.DEBUG) {
            val challenge = response.header("X-DD-B") != null
            Log.i(TAG, "official result: $method -> ${response.code}${if (challenge) " (background challenge)" else ""}")
        }
        Result(response.code, text)
    }

    // Let OkHttp follow the authorized media redirect, then pass only the CDN URL to Media3.
    // Never read a progressive audio response as text or pass account headers to the player.
    internal suspend fun mediaUrl(path: String): String? = mediaUrl(path, null)

    internal suspend fun mediaUrl(
        path: String,
        excludedUrl: String?,
        quality: StreamQuality = StreamQuality.BEST,
    ): String? = withOfficialResponse("GET", path, null) { response ->
        if (!response.isSuccessful) throw SoundCloudStatusException(response.code)
        val body = response.body
        val target = if (body?.contentType()?.subtype == "json") {
            JSONObject(body.string()).mediaTarget(preview = "/preview/" in path, excludedUrl = excludedUrl, quality = quality)
        } else {
            response.request.url
        }
        target?.takeIf { it.isSoundCloudMedia(excludedUrl) }?.toString()
    }

    // Home uses SoundCloud's GraphQL service, not the REST media host. Keep both origins
    // fixed: a server-provided filter or cursor may only be sent inside the JSON body.
    private fun mobileApiBase(path: String) = if (path == HOME_QUERY_PATH) "https://graph.soundcloud.com" else BASE

    private suspend fun <T> withOfficialResponse(
        method: String,
        path: String,
        body: String?,
        expectedToken: String? = null,
        read: (Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        hydrateSession()
        val token = officialToken ?: throw SoundCloudStatusException(401)
        if (expectedToken != null && token != expectedToken) throw SoundCloudStatusException(401)
        val verb = method.uppercase(Locale.US)
        // DataDome protects official mobile API traffic. Use the SDK-enabled
        // client for every official request (reads and writes), like the
        // official app: it attaches its headers/cookie, shows the challenge
        // when required, and retries after it is solved.
        val http = dataDomeClient()
        val url = mobileRequestUrl(mobileApiBase(path), path, CLIENT_ID)
        val payload = body?.toRequestBody(json)
            ?: if (verb == "POST" || verb == "PUT" || verb == "PATCH") ByteArray(0).toRequestBody(null) else null
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "OAuth $token")
            .header("Accept", ACCEPT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("User-Agent", USER_AGENT)
            .header("App-Version", APP_VERSION_CODE)
            .header("App-Locale", APP_LOCALE)
            .header("App-Environment", APP_ENVIRONMENT)
            .header("App-Requested-Features", REQUESTED_FEATURES)
            .header("UDID", resolveUdid())
            .method(verb, payload)
            .build()
        http.newCall(request).execute().use(read)
    }

    suspend fun request(
        method: String,
        path: String,
        body: String? = null,
        clientId: String? = null,
        accessToken: String? = null,
        refreshToken: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        val token = accessToken ?: oauthToken()
            ?: throw IllegalStateException("нет oauth_token в сессии")
        val http = dataDomeClient()
        val apiToken = ensureMobileToken(token, refreshToken, http)

        require(path.startsWith('/') && !path.startsWith("//"))
        val base = mobileApiBase(path) + path
        val url = clientId?.let {
            val sep = if (base.contains('?')) '&' else '?'
            "$base${sep}client_id=$it"
        } ?: base

        val verb = method.uppercase(Locale.US)
        val payload = body?.toRequestBody(json)
            ?: if (verb == "POST" || verb == "PUT" || verb == "PATCH") {
                ByteArray(0).toRequestBody(null)
            } else {
                null
            }

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "OAuth $apiToken")
            .header("Accept", ACCEPT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("User-Agent", USER_AGENT)
            .header("App-Version", APP_VERSION_CODE)
            .header("App-Locale", APP_LOCALE)
            .header("App-Environment", APP_ENVIRONMENT)
            .header("App-Requested-Features", REQUESTED_FEATURES)
            .header("UDID", resolveUdid())
            .method(verb, payload)
            .build()

        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "mutation result: $verb -> ${response.code}")
            }
            Result(response.code, text)
        }
    }

    /**
     * The web OAuth token is not valid on api-mobile. Exchanges it at api-auth
     * for a mobile-audience token before using api-mobile.
     */
    private suspend fun ensureMobileToken(webToken: String, refreshToken: String?, http: OkHttpClient): String {
        officialToken?.let { return it }
        mobileToken?.let { if (mobileTokenSource == webToken) return it }

        if (refreshToken != null) {
            val refreshed = postTokenForm(
                http,
                FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .add("client_id", CLIENT_ID)
                    .add("client_secret", LINK_CLIENT_SECRET)
                    .build(),
                "refresh",
            )
            if (refreshed != null) {
                mobileToken = refreshed
                mobileTokenSource = webToken
                return refreshed
            }
        }

        val form = FormBody.Builder()
            .add("grant_type", "token_exchange")
            .add("token", webToken)
            .add("client_id", LEGACY_CLIENT_ID)
            .add("client_secret", LEGACY_CLIENT_SECRET)
            .add("issue_for_client_id", CLIENT_ID)
            .build()
        val access = postTokenForm(http, form, "exchange")
        if (access != null) {
            mobileToken = access
            mobileTokenSource = webToken
            return access
        }
        return webToken
    }

    private suspend fun postTokenForm(
        http: OkHttpClient,
        form: FormBody,
        label: String,
    ): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$AUTH_BASE/oauth/token")
            .header("Accept", ACCEPT)
            .header("User-Agent", USER_AGENT)
            .post(form)
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "token $label: ${response.code}")
            }
            if (response.isSuccessful) {
                runCatching { JSONObject(text).sessionValue("access_token") }.getOrNull()
            } else {
                null
            }
        }
    }

    private fun oauthToken(): String? {
        val manager = CookieManager.getInstance()
        val raw = manager.getCookie("https://m.soundcloud.com/")
            ?: manager.getCookie("https://soundcloud.com/")
            ?: return null
        return raw.split(';').map { it.trim() }.firstOrNull {
            it.startsWith("oauth_token=")
        }?.substringAfter('=')?.let(Uri::decode)
    }

    private object SoundCloudCookieJar : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val manager = CookieManager.getInstance()
            val raw = runCatching { manager.getCookie(url.toString()) }.getOrNull() ?: return emptyList()
            return raw.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val manager = CookieManager.getInstance()
            cookies.forEach { manager.setCookie(url.toString(), it.toString()) }
            manager.flush()
        }
    }
}

/** Keep server-supplied encoding intact. Only an actual query key can identify a client. */
internal fun mobileRequestUrl(base: String, path: String, clientId: String): HttpUrl {
    require(path.startsWith('/') && !path.startsWith("//"))
    return (base + path).toHttpUrl().newBuilder()
        .setQueryParameter("client_id", clientId)
        .build()
}

private fun HttpUrl.isSoundCloudMedia(excludedUrl: String?): Boolean =
    isHttps && port == 443 && username.isEmpty() && password.isEmpty() &&
        toString().substringBefore('?') != excludedUrl?.substringBefore('?') &&
        (host.endsWith(".sndcdn.com") || host == "playback.media-streaming.soundcloud.cloud")

/** A single transcoding returns url. A collection can instead name the AAC HLS variants. */
internal fun JSONObject.mediaTarget(
    preview: Boolean,
    excludedUrl: String? = null,
    quality: StreamQuality = StreamQuality.BEST,
): HttpUrl? {
    val fields = when {
        preview -> listOf("url")
        quality == StreamQuality.DATA_SAVER -> listOf("hls_aac_96_url", "hls_aac_160_url", "url")
        else -> listOf("hls_aac_160_url", "hls_aac_96_url", "url")
    }
    return fields.firstNotNullOfOrNull { field ->
        optString(field).toHttpUrlOrNull()?.takeIf { it.isSoundCloudMedia(excludedUrl) }
    }
}
