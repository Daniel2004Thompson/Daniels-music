package com.daniel.danielsmusic.data.auth

import android.content.Context
import com.daniel.danielsmusic.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * HTTP client for Neon Managed Better Auth. Better Auth uses cookie sessions, so the
 * native client stores the cookies in [EncryptedAuthStore] and sends them manually.
 */
class NeonAuthRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val store = EncryptedAuthStore(appContext)
    private val sessionMutex = Mutex()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val revokeClient = client.newBuilder()
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private val baseUrl = BuildConfig.NEON_AUTH_URL.trim().trimEnd('/')
    val isConfigured: Boolean get() = baseUrl.toHttpUrlOrNull() != null

    @Volatile
    private var session: StoredAuthSession? = store.load()

    /** Incremented whenever the local session is cleared, so in-flight calls can't restore it. */
    @Volatile
    private var sessionEpoch: Long = 0L

    fun cachedUser(): AuthUser? = session?.user

    fun hasStoredSession(): Boolean {
        val current = session ?: return false
        return current.cookies.isNotEmpty()
    }

    suspend fun signUp(
        name: String,
        email: String,
        password: String,
    ): Result<SignUpOutcome> = runAuthCall {
        val epoch = sessionEpoch
        val body = JSONObject()
            .put("name", name.trim())
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("password", password)
        val response = send(
            method = "POST",
            path = "/sign-up/email",
            body = body,
            withCookies = false,
        )
        val root = parseJsonObject(response.body)
            ?: throw AuthException(null, "Unexpected response from the server.")
        val user = parseUser(root.optJSONObject("user"))
            ?: throw AuthException(null, "Unexpected response from the server.")
        val hasSessionCookie = response.setCookies.isNotEmpty() &&
            applySetCookies(emptyMap(), response.setCookies).isNotEmpty()
        val signedIn = user.emailVerified && hasSessionCookie
        if (signedIn) {
            currentCoroutineContext().ensureActive()
            commitSession(user, response.setCookies, replaceCookies = true, epoch = epoch)
        }
        SignUpOutcome(user = user, signedIn = signedIn)
    }

    suspend fun signInWithPassword(
        email: String,
        password: String,
    ): Result<AuthUser> = runAuthCall {
        val epoch = sessionEpoch
        val body = JSONObject()
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("password", password)
        val response = send(
            method = "POST",
            path = "/sign-in/email",
            body = body,
            withCookies = false,
        )
        val root = parseJsonObject(response.body)
            ?: throw AuthException(null, "Unexpected response from the server.")
        val user = parseUser(root.optJSONObject("user"))
            ?: throw AuthException(null, "Unexpected response from the server.")
        if (!user.emailVerified) {
            throw AuthException(
                code = "EMAIL_NOT_VERIFIED",
                message = "Please verify your email before signing in.",
                httpStatus = response.code,
            )
        }
        if (applySetCookies(emptyMap(), response.setCookies).isEmpty()) {
            throw AuthException(
                code = "FAILED_TO_CREATE_SESSION",
                message = "Couldn't start a session. Please try again.",
                httpStatus = response.code,
            )
        }
        currentCoroutineContext().ensureActive()
        commitSession(user, response.setCookies, replaceCookies = true, epoch = epoch)
        user
    }

    /**
     * Checks an email/password pair without keeping the session it creates.
     *
     * Password sign-in is confirmed with an emailed code, so the temporary session
     * from /sign-in/email is revoked before the code is requested. The app only
     * keeps a session after /sign-in/email-otp succeeds.
     */
    suspend fun verifyPasswordForSignInCode(
        email: String,
        password: String,
    ): Result<AuthUser> = runAuthCall {
        val body = JSONObject()
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("password", password)
        val response = send(
            method = "POST",
            path = "/sign-in/email",
            body = body,
            withCookies = false,
        )
        val root = parseJsonObject(response.body)
            ?: throw AuthException(null, "Unexpected response from the server.")
        val user = parseUser(root.optJSONObject("user"))
            ?: throw AuthException(null, "Unexpected response from the server.")
        if (!user.emailVerified) {
            throw AuthException(
                code = "EMAIL_NOT_VERIFIED",
                message = "Please verify your email before signing in.",
                httpStatus = response.code,
            )
        }
        val temporaryCookies = applySetCookies(emptyMap(), response.setCookies)
        if (temporaryCookies.isEmpty()) {
            throw AuthException(
                code = "FAILED_TO_CREATE_SESSION",
                message = "Couldn't start a session. Please try again.",
                httpStatus = response.code,
            )
        }
        // Best effort: don't leave the password-only session active while waiting
        // for the email code. If revocation fails, the server session still expires.
        try {
            send(
                method = "POST",
                path = "/sign-out",
                body = JSONObject(),
                withCookies = true,
                cookiesOverride = temporaryCookies,
                useRevokeClient = true,
            )
        } catch (_: AuthException) {
            // Ignore revocation failures; the local session is not saved either way.
        }
        user
    }

    suspend fun sendVerificationOtp(
        email: String,
        type: OtpType,
    ): Result<Unit> = runAuthCall {
        val body = JSONObject()
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("type", type.apiValue)
        send(
            method = "POST",
            path = "/email-otp/send-verification-otp",
            body = body,
            withCookies = false,
        )
        Unit
    }

    suspend fun verifyEmailOtp(
        email: String,
        otp: String,
    ): Result<VerifyEmailOutcome> = runAuthCall {
        val epoch = sessionEpoch
        val body = JSONObject()
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("otp", otp.trim())
        val response = send(
            method = "POST",
            path = "/email-otp/verify-email",
            body = body,
            withCookies = false,
        )
        val root = parseJsonObject(response.body)
            ?: throw AuthException(null, "Unexpected response from the server.")
        val user = parseUser(root.optJSONObject("user"))
            ?: throw AuthException(null, "Unexpected response from the server.")
        val appliedCookies = applySetCookies(emptyMap(), response.setCookies)
        val signedIn = appliedCookies.isNotEmpty()
        if (signedIn) {
            currentCoroutineContext().ensureActive()
            if (!saveSessionIfEpoch(
                    StoredAuthSession(user = user, cookies = appliedCookies),
                    epoch,
                )
            ) {
                throw CancellationException("Account session changed")
            }
        }
        VerifyEmailOutcome(user = user, signedIn = signedIn)
    }

    suspend fun requestPasswordResetOtp(email: String): Result<Unit> =
        sendVerificationOtp(email, OtpType.FORGET_PASSWORD)

    suspend fun resetPasswordWithOtp(
        email: String,
        otp: String,
        newPassword: String,
    ): Result<Unit> = runAuthCall {
        val body = JSONObject()
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("otp", otp.trim())
            .put("password", newPassword)
        send(
            method = "POST",
            path = "/email-otp/reset-password",
            body = body,
            withCookies = false,
        )
        Unit
    }

    suspend fun signInWithEmailOtp(
        email: String,
        otp: String,
        name: String? = null,
    ): Result<AuthUser> = runAuthCall {
        val epoch = sessionEpoch
        val body = JSONObject()
            .put("email", email.trim().lowercase(Locale.ROOT))
            .put("otp", otp.trim())
        val trimmedName = name?.trim().orEmpty()
        if (trimmedName.isNotEmpty()) {
            body.put("name", trimmedName)
        }
        val response = send(
            method = "POST",
            path = "/sign-in/email-otp",
            body = body,
            withCookies = false,
        )
        val root = parseJsonObject(response.body)
            ?: throw AuthException(null, "Unexpected response from the server.")
        val user = parseUser(root.optJSONObject("user"))
            ?: throw AuthException(null, "Unexpected response from the server.")
        if (applySetCookies(emptyMap(), response.setCookies).isEmpty()) {
            throw AuthException(
                code = "FAILED_TO_CREATE_SESSION",
                message = "Couldn't start a session. Please try again.",
                httpStatus = response.code,
            )
        }
        currentCoroutineContext().ensureActive()
        commitSession(user, response.setCookies, replaceCookies = true, epoch = epoch)
        user
    }

    suspend fun restoreSession(): Result<AuthUser?> = runAuthCall {
        val epoch = sessionEpoch
        val current = session ?: return@runAuthCall null
        if (current.cookies.isEmpty()) {
            clearLocalSession()
            return@runAuthCall null
        }
        try {
            val response = send(
                method = "GET",
                path = "/get-session",
                body = null,
                withCookies = true,
            )
            val root = parseJsonObject(response.body)
            val userObject = root?.optJSONObject("user")
                ?: root?.optJSONObject("data")?.optJSONObject("user")
            if (userObject == null) {
                clearLocalSession()
                return@runAuthCall null
            }
            val user = parseUser(userObject)
            if (user == null) {
                clearLocalSession()
                return@runAuthCall null
            }
            currentCoroutineContext().ensureActive()
            val mergedCookies = applySetCookies(current.cookies, response.setCookies)
            val updated = StoredAuthSession(user = user, cookies = mergedCookies)
            if (!saveSessionIfEpoch(updated, epoch)) {
                return@runAuthCall null
            }
            user
        } catch (e: AuthException) {
            if (!e.isNetwork && (e.httpStatus == 401 || e.code in EXPIRED_SESSION_CODES)) {
                clearLocalSession()
                null
            } else {
                throw e
            }
        }
    }

    /**
     * Calls GET /get-session and returns the short-lived JWT issued in the
     * set-auth-jwt response header (or the session token field when present).
     */
    suspend fun getJwt(): Result<String> = runAuthCall {
        val epoch = sessionEpoch
        val current = session
        if (current == null || current.cookies.isEmpty()) {
            throw AuthException(
                code = "SESSION_EXPIRED",
                message = "Your session has expired. Please sign in again.",
            )
        }
        val response = send(
            method = "GET",
            path = "/get-session",
            body = null,
            withCookies = true,
        )
        val mergedCookies = applySetCookies(current.cookies, response.setCookies)
        val root = parseJsonObject(response.body)
        val userObject = root?.optJSONObject("user")
            ?: root?.optJSONObject("data")?.optJSONObject("user")
        val sessionObject = root?.optJSONObject("session")
            ?: root?.optJSONObject("data")?.optJSONObject("session")
        if (root == null || (userObject == null && sessionObject == null)) {
            clearLocalSession()
            throw AuthException(
                code = "SESSION_EXPIRED",
                message = "Your session has expired. Please sign in again.",
            )
        }
        val updatedUser = parseUser(userObject) ?: current.user
        val jwt = response.jwtHeader
            ?: sessionObject?.stringValue("token")
            ?: sessionObject?.stringValue("access_token")
            ?: root.stringValue("token")
            ?: throw AuthException(
                code = "JWT_UNAVAILABLE",
                message = "Couldn't get a sync token. Please try again.",
            )
        currentCoroutineContext().ensureActive()
        if (!saveSessionIfEpoch(
                StoredAuthSession(user = updatedUser, cookies = mergedCookies),
                epoch,
            )
        ) {
            throw AuthException(
                code = "SESSION_EXPIRED",
                message = "Your session has expired. Please sign in again.",
            )
        }
        jwt
    }

    suspend fun signOut(): Result<Unit> = runAuthCall {
        val detached = clearLocalSession()
        revokeDetachedSession(detached)
        Unit
    }

    /**
     * Clears the local session synchronously so sign-out works immediately while offline.
     * The returned session can be passed to [revokeDetachedSession] for a best-effort
     * server-side revocation.
     */
    @Synchronized
    fun detachLocalSession(): StoredAuthSession? = clearLocalSession()

    suspend fun revokeDetachedSession(detached: StoredAuthSession?) {
        if (detached == null || detached.cookies.isEmpty() || !isConfigured) return
        try {
            withContext(Dispatchers.IO) {
                send(
                    method = "POST",
                    path = "/sign-out",
                    body = JSONObject(),
                    withCookies = true,
                    cookiesOverride = detached.cookies,
                    useRevokeClient = true,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Revoking the server session is best effort; local sign-out already succeeded.
        }
    }

    @Synchronized
    fun clearLocalSession(): StoredAuthSession? {
        sessionEpoch += 1
        val previous = session
        session = null
        store.clear()
        return previous
    }

    private suspend fun <T> runAuthCall(block: suspend () -> T): Result<T> = try {
        Result.success(
            sessionMutex.withLock {
                withContext(Dispatchers.IO) { block() }
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: AuthException) {
        Result.failure(e)
    } catch (e: Exception) {
        Result.failure(
            AuthException(
                code = null,
                message = "Something went wrong. Please try again.",
                cause = e,
            ),
        )
    }

    private fun commitSession(
        user: AuthUser,
        setCookies: List<String>,
        replaceCookies: Boolean,
        epoch: Long,
    ) {
        val baseCookies = if (replaceCookies) emptyMap() else session?.cookies.orEmpty()
        val updated = StoredAuthSession(
            user = user,
            cookies = applySetCookies(baseCookies, setCookies),
        )
        if (!saveSessionIfEpoch(updated, epoch)) {
            throw CancellationException("Account session changed")
        }
    }

    @Synchronized
    private fun saveSessionIfEpoch(updated: StoredAuthSession, expectedEpoch: Long): Boolean {
        if (sessionEpoch != expectedEpoch) return false
        session = updated
        store.save(updated)
        return true
    }

    private fun send(
        method: String,
        path: String,
        body: JSONObject?,
        withCookies: Boolean,
        cookiesOverride: Map<String, String>? = null,
        useRevokeClient: Boolean = false,
    ): ApiResponse {
        if (!isConfigured) {
            throw AuthException(
                code = "AUTH_NOT_CONFIGURED",
                message = "Account sign-in isn't configured in this build.",
            )
        }
        val requestBody = body?.toString()?.toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .method(method, requestBody)
            .header("Accept", "application/json")
            .header("Origin", AUTH_ORIGIN)
            .header("User-Agent", "DanielsMusic/${BuildConfig.VERSION_NAME}")
        if (requestBody != null) {
            builder.header("Content-Type", "application/json")
        }
        if (withCookies) {
            val cookieHeader = (cookiesOverride ?: session?.cookies)
                .orEmpty()
                .entries
                .joinToString("; ") { (name, value) -> "$name=$value" }
            if (cookieHeader.isNotEmpty()) {
                builder.header("Cookie", cookieHeader)
            }
        }
        val activeClient = if (useRevokeClient) revokeClient else client
        val response = try {
            activeClient.newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw networkException(e)
        }
        response.use { result ->
            val responseBody = try {
                result.body?.string().orEmpty()
            } catch (e: IOException) {
                throw networkException(e)
            }
            val apiResponse = ApiResponse(
                code = result.code,
                body = responseBody,
                setCookies = result.headers.values("Set-Cookie"),
                jwtHeader = result.headers["set-auth-jwt"]
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
            )
            if (!result.isSuccessful) {
                throw errorFromResponse(apiResponse)
            }
            return apiResponse
        }
    }

    private fun errorFromResponse(response: ApiResponse): AuthException {
        val root = parseJsonObject(response.body)
        val errorObject = root?.optJSONObject("error")
        val code = root?.stringValue("code")
            ?: errorObject?.stringValue("code")
        val serverMessage = root?.stringValue("message")
            ?: errorObject?.stringValue("message")
            ?: response.body.trim().takeIf {
                it.isNotEmpty() && it.length <= 240 && !it.startsWith("{") &&
                    !it.startsWith("[") && !it.startsWith("<")
            }
        return AuthException(
            code = code,
            message = friendlyMessage(code, serverMessage, response.code),
            httpStatus = response.code,
        )
    }

    private fun friendlyMessage(
        code: String?,
        serverMessage: String?,
        httpStatus: Int,
    ): String {
        val lowerMessage = serverMessage?.lowercase(Locale.ROOT).orEmpty()
        if ("expired" in lowerMessage &&
            (
                code?.contains("OTP", ignoreCase = true) == true ||
                    "code" in lowerMessage ||
                    "otp" in lowerMessage
                )
        ) {
            return "That code has expired. Tap Resend to get a new code."
        }
        return when (code) {
        "INVALID_EMAIL_OR_PASSWORD" ->
            "Incorrect email or password. Please try again."
        "EMAIL_NOT_VERIFIED" ->
            "Please verify your email before signing in."
        "USER_ALREADY_EXISTS", "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL" ->
            "An account with this email already exists. Sign in instead."
        "PASSWORD_TOO_SHORT" ->
            "Password must be at least 8 characters long."
        "PASSWORD_TOO_LONG" ->
            "That password is too long. Please choose a shorter one."
        "INVALID_EMAIL" ->
            "Please enter a valid email address."
        "INVALID_PASSWORD" ->
            "Please enter your password."
        "INVALID_OTP" ->
            "That code isn't right. Check the 6-digit code and try again."
        "OTP_EXPIRED" ->
            "That code has expired. Tap Resend to get a new code."
        "TOO_MANY_ATTEMPTS" ->
            "Too many attempts. Please wait a moment, then request a new code."
        "EMAIL_ALREADY_VERIFIED" ->
            "This email is already verified. You can sign in."
        "INVALID_TOKEN", "TOKEN_EXPIRED" ->
            "That verification code or link is no longer valid. Request a new code."
        "INVALID_ORIGIN", "MISSING_ORIGIN", "MISSING_OR_NULL_ORIGIN" ->
            "This app isn't allowed to sign in with the current account configuration."
        "EMAIL_PASSWORD_SIGN_UP_DISABLED" ->
            "Account sign-up is disabled for this app."
        "EMAIL_PASSWORD_SIGN_IN_DISABLED" ->
            "Password sign-in isn't available for this app."
        "PASSWORD_RESET_DISABLED" ->
            "Password reset isn't available for this app."
        "FAILED_TO_CREATE_SESSION" ->
            "Couldn't start a session. Please try again."
        else -> {
            when {
                "already exists" in lowerMessage ||
                    "already registered" in lowerMessage ->
                    "An account with this email already exists. Sign in instead."
                "not verified" in lowerMessage ->
                    "Please verify your email before signing in."
                "too many" in lowerMessage ->
                    "Too many attempts. Please wait a moment, then request a new code."
                "expired" in lowerMessage &&
                    ("otp" in lowerMessage || "code" in lowerMessage) ->
                    "That code has expired. Tap Resend to get a new code."
                ("otp" in lowerMessage || "code" in lowerMessage || "verification" in lowerMessage) &&
                    ("invalid" in lowerMessage || "incorrect" in lowerMessage) ->
                    "That code isn't right. Check the 6-digit code and try again."
                "password" in lowerMessage && "incorrect" in lowerMessage ->
                    "Incorrect email or password. Please try again."
                else -> when (httpStatus) {
                    429 -> "Too many attempts. Please wait a moment, then request a new code."
                    401, 403 -> "Couldn't sign in with those details. Please try again."
                    else -> serverMessage?.takeIf { it.isNotBlank() }
                        ?: "Something went wrong. Please try again."
                }
            }
        }
        }
    }

    private fun networkException(cause: IOException): AuthException = AuthException(
        code = "NETWORK_ERROR",
        message = "No internet connection. Check your connection and try again.",
        isNetwork = true,
        cause = cause,
    )

    private fun parseJsonObject(raw: String?): JSONObject? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private fun parseUser(json: JSONObject?): AuthUser? {
        if (json == null) return null
        val id = json.stringValue("id") ?: return null
        val email = json.stringValue("email") ?: return null
        return AuthUser(
            id = id,
            name = json.stringValue("name").orEmpty(),
            email = email,
            emailVerified = json.optBoolean("emailVerified", false),
        )
    }

    private fun JSONObject.stringValue(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun applySetCookies(
        existing: Map<String, String>,
        setCookieHeaders: List<String>,
    ): Map<String, String> {
        val cookies = LinkedHashMap(existing)
        for (header in setCookieHeaders) {
            val parts = header.split(';')
            val nameValue = parts.firstOrNull()?.trim().orEmpty()
            val separator = nameValue.indexOf('=')
            if (separator <= 0) continue
            val name = nameValue.substring(0, separator).trim()
            val value = nameValue.substring(separator + 1).trim()
            if (name.isEmpty()) continue

            var expired = value.isEmpty()
            var maxAgeSeen = false
            for (attribute in parts.drop(1)) {
                val trimmed = attribute.trim()
                val lower = trimmed.lowercase(Locale.ROOT)
                if (lower.startsWith("max-age=")) {
                    val maxAge = trimmed.substringAfter('=').trim().toLongOrNull()
                    if (maxAge != null) {
                        maxAgeSeen = true
                        if (maxAge <= 0L) expired = true
                    }
                } else if (lower.startsWith("expires=")) {
                    val expires = parseCookieDate(trimmed.substringAfter('=').trim())
                    if (expires != null && expires <= System.currentTimeMillis()) {
                        expired = true
                    }
                }
            }
            if (!maxAgeSeen && value.isEmpty()) expired = true
            if (expired) {
                cookies.remove(name)
            } else {
                cookies[name] = value
            }
        }
        return cookies
    }

    private fun parseCookieDate(value: String): Long? {
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
        )
        for (pattern in formats) {
            val parsed = runCatching {
                val formatter = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                    isLenient = true
                }
                formatter.parse(value)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private data class ApiResponse(
        val code: Int,
        val body: String,
        val setCookies: List<String>,
        val jwtHeader: String?,
    )

    companion object {
        private const val AUTH_ORIGIN = "http://localhost:3000"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EXPIRED_SESSION_CODES = setOf(
            "INVALID_TOKEN",
            "TOKEN_EXPIRED",
            "SESSION_EXPIRED",
        )

        @Volatile
        private var instance: NeonAuthRepository? = null

        fun getInstance(context: Context): NeonAuthRepository {
            return instance ?: synchronized(this) {
                instance ?: NeonAuthRepository(context.applicationContext).also { created ->
                    instance = created
                }
            }
        }
    }
}
