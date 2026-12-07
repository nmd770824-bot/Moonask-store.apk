package com.example.data.auth

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface BackendAdminVerifyResult {
    data class Verified(
        val uid: String,
        val email: String,
        val role: String
    ) : BackendAdminVerifyResult

    data class Denied(val reason: String) : BackendAdminVerifyResult

    data class Unavailable(val reason: String) : BackendAdminVerifyResult
}

sealed interface BackendAdminLoginResult {
    data class Authenticated(
        val uid: String,
        val email: String,
        val role: String,
        val sessionToken: String
    ) : BackendAdminLoginResult

    data class Denied(
        val reason: String,
        val isRateLimited: Boolean = false
    ) : BackendAdminLoginResult

    data class Unavailable(val reason: String) : BackendAdminLoginResult
}

/**
 * HTTP client for MoonAsk Store's Node.js backend (/api/admin/login, /api/admin/verify-session).
 * Verifies Super Admin credentials or signed admin session tokens against the backend server.
 */
object AdminBackendClient {
    private const val PREFS_NAME = "moonask_admin_backend_prefs"
    private const val KEY_RUNTIME_URL = "runtime_admin_backend_url"
    private const val KEY_SESSION_TOKEN = "runtime_admin_session_token"
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var runtimeBaseUrl: String = ""

    @Volatile
    private var cachedSessionToken: String = ""

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    internal fun normalizeUrl(rawUrl: String): String {
        val raw = rawUrl.trim().trimEnd('/')
        return if (raw.startsWith("https://", ignoreCase = true) || raw.startsWith("http://", ignoreCase = true)) {
            raw
        } else {
            ""
        }
    }

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        runtimeBaseUrl = normalizeUrl(prefs.getString(KEY_RUNTIME_URL, "").orEmpty())
        cachedSessionToken = prefs.getString(KEY_SESSION_TOKEN, "").orEmpty().trim()
    }

    fun setRuntimeBaseUrl(context: Context, rawUrl: String): String {
        val normalized = normalizeUrl(rawUrl)
        runtimeBaseUrl = normalized
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RUNTIME_URL, normalized)
            .apply()
        return normalized
    }

    fun getRuntimeBaseUrl(context: Context): String {
        if (runtimeBaseUrl.isBlank()) {
            init(context)
        }
        return runtimeBaseUrl
    }

    fun saveSessionToken(context: Context, token: String) {
        val clean = token.trim()
        cachedSessionToken = clean
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SESSION_TOKEN, clean)
            .apply()
    }

    fun getSessionToken(context: Context? = null): String {
        if (cachedSessionToken.isBlank() && context != null) {
            init(context)
        }
        return cachedSessionToken
    }

    fun clearSessionToken(context: Context) {
        cachedSessionToken = ""
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SESSION_TOKEN)
            .apply()
    }

    internal fun configuredBaseUrl(): String {
        val runtime = normalizeUrl(runtimeBaseUrl)
        if (runtime.isNotBlank()) return runtime
        return try {
            normalizeUrl(BuildConfig.ADMIN_BACKEND_URL)
        } catch (_: Throwable) {
            ""
        }
    }

    suspend fun loginSuperAdmin(
        email: String,
        password: String,
        baseUrl: String = configuredBaseUrl()
    ): BackendAdminLoginResult = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || password.isBlank()) {
            return@withContext BackendAdminLoginResult.Denied("Email and password are required.")
        }
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank() || (!cleanBase.startsWith("https://", ignoreCase = true) && !cleanBase.startsWith("http://", ignoreCase = true))) {
            return@withContext BackendAdminLoginResult.Unavailable("ADMIN_BACKEND_URL is not configured.")
        }

        return@withContext try {
            val bodyJson = JSONObject().apply {
                put("email", cleanEmail)
                put("password", password)
            }.toString()

            val request = Request.Builder()
                .url("$cleanBase/api/admin/login")
                .addHeader("Accept", "application/json")
                .post(bodyJson.toRequestBody(jsonMedia))
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                when {
                    response.isSuccessful && json?.optBoolean("authorized", false) == true -> {
                        val token = json.optString("sessionToken").ifBlank {
                            json.optString("customToken", "")
                        }
                        BackendAdminLoginResult.Authenticated(
                            uid = json.optString("uid", ""),
                            email = json.optString("email", cleanEmail),
                            role = json.optString("role", "SUPER_ADMIN"),
                            sessionToken = token
                        )
                    }
                    response.code == 401 || response.code == 403 || response.code == 429 -> {
                        val serverErr = json?.optString("error")?.ifBlank { null }
                            ?: "Access Denied (${response.code}): Invalid administrator credentials."
                        BackendAdminLoginResult.Denied(
                            reason = serverErr,
                            isRateLimited = response.code == 429
                        )
                    }
                    else -> {
                        BackendAdminLoginResult.Unavailable(
                            json?.optString("error")?.ifBlank { null }
                                ?: "Admin login backend returned HTTP ${response.code}."
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            BackendAdminLoginResult.Unavailable(
                t.localizedMessage ?: "Admin authentication server unreachable."
            )
        }
    }

    suspend fun verifyAdminSession(
        sessionToken: String,
        baseUrl: String = configuredBaseUrl()
    ): BackendAdminVerifyResult = withContext(Dispatchers.IO) {
        if (sessionToken.isBlank()) {
            return@withContext BackendAdminVerifyResult.Denied("Missing administrator session token.")
        }
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank() || (!cleanBase.startsWith("https://", ignoreCase = true) && !cleanBase.startsWith("http://", ignoreCase = true))) {
            return@withContext BackendAdminVerifyResult.Unavailable("ADMIN_BACKEND_URL is not configured.")
        }

        return@withContext try {
            val request = Request.Builder()
                .url("$cleanBase/api/admin/verify-session")
                .addHeader("Authorization", "Bearer $sessionToken")
                .addHeader("Accept", "application/json")
                .post("{}".toRequestBody(jsonMedia))
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                when {
                    response.isSuccessful && json?.optBoolean("authorized", false) == true -> {
                        BackendAdminVerifyResult.Verified(
                            uid = json.optString("uid", ""),
                            email = json.optString("email", ""),
                            role = json.optString("role", "SUPER_ADMIN")
                        )
                    }
                    response.code == 401 || response.code == 403 -> {
                        val serverErr = json?.optString("error")?.ifBlank { null }
                            ?: "Access Denied (${response.code}): Administrator authorization required."
                        BackendAdminVerifyResult.Denied(serverErr)
                    }
                    else -> {
                        BackendAdminVerifyResult.Unavailable(
                            json?.optString("error")?.ifBlank { null }
                                ?: "Admin backend returned HTTP ${response.code}."
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            BackendAdminVerifyResult.Unavailable(
                t.localizedMessage ?: "Admin verification server unreachable."
            )
        }
    }
}
