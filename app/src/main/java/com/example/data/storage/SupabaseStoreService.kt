package com.example.data.storage

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.data.model.AdminAction
import com.example.data.model.AppRelease
import com.example.data.model.AppReport
import com.example.data.model.AppReview
import com.example.data.model.AppScreenshot
import com.example.data.model.DeveloperProfile
import com.example.data.model.DownloadRecord
import com.example.data.model.InstallationRecord
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.model.StoreSelfUpdate
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Production Supabase Client Service for MoonAsk Store.
 *
 * Security & Free-Tier Compliance:
 * - Uses ONLY SUPABASE_URL + SUPABASE_PUBLISHABLE_KEY + authenticated GoTrue user JWTs.
 * - Never holds or transmits a Supabase service_role key.
 * - Private APK buckets ('apk-staging', 'app-apks') are accessed exclusively via short-lived
 *   signed download URLs for published releases.
 * - Supports TUS v1.0.0 resumable chunked APK upload (unlimited APK size) with retry and standard fallback.
 */
class SupabaseStoreService(
    private val context: Context,
    private val persistence: StoreLocalPersistenceManager
) {
    private val TAG = "SupabaseStoreService"

    companion object {
        const val MAX_APK_SIZE_BYTES = Long.MAX_VALUE // Unlimited
        const val DEFAULT_SIGNED_URL_EXPIRY_SECONDS = 300 // 5 minutes
        const val BUCKET_APP_ICONS = "app-icons"
        const val BUCKET_APP_SCREENSHOTS = "app-screenshots"
        const val BUCKET_APK_STAGING = "apk-staging"
        const val BUCKET_APP_APKS = "app-apks"
        private const val TUS_CHUNK_SIZE_BYTES = 512 * 1024 // 512 KB chunks

        fun extractJwtSub(jwt: String?): String? {
            if (jwt.isNullOrBlank()) return null
            val parts = jwt.split(".")
            if (parts.size < 2) return null
            return try {
                val decoded = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                val obj = JSONObject(String(decoded, Charsets.UTF_8))
                obj.optString("sub").takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                null
            }
        }

        fun extractJwtExpirationSeconds(jwt: String?): Long? {
            if (jwt.isNullOrBlank()) return null
            val parts = jwt.split(".")
            if (parts.size < 2) return null
            return try {
                val decoded = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                val obj = JSONObject(String(decoded, Charsets.UTF_8))
                val exp = obj.optLong("exp", 0L)
                if (exp > 0L) exp else null
            } catch (_: Throwable) {
                null
            }
        }

        fun isJwtNearExpiry(jwt: String?, nowSeconds: Long = System.currentTimeMillis() / 1000L): Boolean {
            val exp = extractJwtExpirationSeconds(jwt) ?: return false
            return exp <= (nowSeconds + 60L)
        }

        /**
         * Builds the Supabase Storage signed URL endpoint & JSON body.
         * Never embeds credentials inside the path or body.
         */
        fun buildSignedUrlRequestSpec(
            baseUrl: String,
            bucket: String,
            objectPath: String,
            expiresInSeconds: Int = DEFAULT_SIGNED_URL_EXPIRY_SECONDS
        ): Pair<String, String> {
            val cleanBase = baseUrl.trim().removeSuffix("/")
            val cleanBucket = bucket.trim().trim('/')
            val cleanPath = objectPath.trim().trimStart('/')
            val endpoint = "$cleanBase/storage/v1/object/sign/$cleanBucket/$cleanPath"
            val body = JSONObject().put("expiresIn", expiresInSeconds.coerceIn(30, 3600)).toString()
            return endpoint to body
        }

        fun resolveSignedUrlFromResponse(baseUrl: String, responseBody: String): String? {
            val cleanBase = baseUrl.trim().removeSuffix("/")
            return try {
                val obj = JSONObject(responseBody)
                val raw = obj.optString("signedURL").ifBlank { obj.optString("signedUrl") }.trim()
                if (raw.isBlank()) return null
                when {
                    raw.startsWith("http://") || raw.startsWith("https://") -> raw
                    raw.startsWith("/storage/v1/") -> "$cleanBase$raw"
                    raw.startsWith("/object/") -> "$cleanBase/storage/v1$raw"
                    raw.startsWith("/") -> "$cleanBase/storage/v1$raw"
                    else -> "$cleanBase/storage/v1/$raw"
                }
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * Extracts `(bucket, objectPath)` if [urlOrPath] refers to a private Supabase storage object
         * that should be downloaded via a short-lived signed URL instead of direct public fetch.
         */
        fun extractPrivateStorageRef(urlOrPath: String): Pair<String, String>? {
            val trimmed = urlOrPath.trim()
            if (trimmed.isBlank()) return null
            // Already a live signed URL with token query parameter
            if (trimmed.contains("/storage/v1/object/sign/") && trimmed.contains("token=")) {
                return null
            }
            if (trimmed.startsWith("supabase://")) {
                val remainder = trimmed.removePrefix("supabase://").trimStart('/')
                val bucket = remainder.substringBefore('/')
                val path = remainder.substringAfter('/', "")
                if ((bucket == BUCKET_APP_APKS || bucket == BUCKET_APK_STAGING) && path.isNotBlank()) {
                    return bucket to path
                }
                return null
            }
            val markers = listOf(
                "/storage/v1/object/public/",
                "/storage/v1/object/authenticated/",
                "/storage/v1/object/sign/",
                "/storage/v1/object/"
            )
            for (marker in markers) {
                val idx = trimmed.indexOf(marker)
                if (idx >= 0) {
                    val after = trimmed.substring(idx + marker.length).substringBefore('?').trimStart('/')
                    val bucket = after.substringBefore('/')
                    val path = after.substringAfter('/', "")
                    if ((bucket == BUCKET_APP_APKS || bucket == BUCKET_APK_STAGING) && path.isNotBlank()) {
                        return bucket to path
                    }
                }
            }
            if (trimmed.startsWith("$BUCKET_APP_APKS/") || trimmed.startsWith("$BUCKET_APK_STAGING/")) {
                val bucket = trimmed.substringBefore('/')
                val path = trimmed.substringAfter('/', "")
                if (path.isNotBlank()) return bucket to path
            }
            return null
        }

        private fun encodeBase64Meta(value: String): String =
            Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private fun readOptionalBuildConfigField(fieldName: String): String {
        return try {
            BuildConfig::class.java.getField(fieldName).get(null)?.toString()?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    fun getSupabaseUrl(): String {
        val persisted = persistence.loadSupabaseConfig()?.first
        if (!persisted.isNullOrBlank()) {
            return persisted.trim().removeSuffix("/").removeSuffix("/rest/v1").removeSuffix("/")
        }
        val envUrl = readOptionalBuildConfigField("SUPABASE_URL")
        return if (envUrl.isNotBlank()) {
            envUrl.removeSuffix("/").removeSuffix("/rest/v1").removeSuffix("/")
        } else ""
    }

    fun getSupabaseKey(): String {
        val persisted = persistence.loadSupabaseConfig()?.second
        if (!persisted.isNullOrBlank()) return persisted.trim()
        return readOptionalBuildConfigField("SUPABASE_PUBLISHABLE_KEY")
    }

    fun isConfigured(): Boolean {
        return getSupabaseUrl().isNotBlank() && getSupabaseKey().isNotBlank()
    }

    fun saveCustomConfig(url: String, key: String) {
        persistence.saveSupabaseConfig(url.trim().removeSuffix("/"), key.trim())
    }

    // =========================================================================
    // AUTH TOKEN & REFRESH SESSION MANAGEMENT (NEVER USES SERVICE_ROLE)
    // =========================================================================

    fun getCurrentAuthUserUid(): String? = extractJwtSub(persistence.loadAuthToken())

    suspend fun getAuthHeaderToken(forceRefresh: Boolean = false): String? = withContext(Dispatchers.IO) {
        val currentToken = persistence.loadAuthToken()
        if (!currentToken.isNullOrBlank() && !forceRefresh && !isJwtNearExpiry(currentToken)) {
            return@withContext currentToken
        }
        val refreshToken = persistence.loadRefreshToken()
        if (!refreshToken.isNullOrBlank() && isConfigured()) {
            val refreshed = refreshSessionToken(refreshToken)
            if (refreshed.isSuccess) {
                return@withContext refreshed.getOrNull()
            }
        }
        return@withContext currentToken?.takeIf { !isJwtNearExpiry(it) }
    }

    private suspend fun getEffectiveBearerToken(): String {
        return getAuthHeaderToken() ?: getSupabaseKey()
    }

    private fun Request.Builder.withSupabaseHeaders(bearerToken: String): Request.Builder {
        return addHeader("apikey", getSupabaseKey())
            .addHeader("Authorization", "Bearer $bearerToken")
            .addHeader("Content-Type", "application/json")
    }

    suspend fun refreshSessionToken(refreshToken: String): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase credentials not configured."))
        try {
            val url = "${getSupabaseUrl()}/auth/v1/token?grant_type=refresh_token"
            val payload = JSONObject().put("refresh_token", refreshToken.trim())
            val body = payload.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Session refresh failed (${response.code})"))
                }
                val json = JSONObject(bodyStr)
                val access = json.optString("access_token")
                val nextRefresh = json.optString("refresh_token")
                if (access.isNotBlank()) persistence.saveAuthToken(access)
                if (nextRefresh.isNotBlank()) persistence.saveRefreshToken(nextRefresh)
                if (access.isBlank()) {
                    Result.failure(Exception("Missing access_token in refresh response"))
                } else {
                    Result.success(access)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun signInWithGoogleIdToken(idToken: String): Result<UserAccount> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        if (idToken.isBlank()) return@withContext Result.failure(IllegalArgumentException("Blank Google ID token"))

        try {
            val url = "${getSupabaseUrl()}/auth/v1/token?grant_type=id_token"
            val payload = JSONObject().apply {
                put("provider", "google")
                put("id_token", idToken.trim())
            }
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Supabase Google auth HTTP ${response.code}: $bodyStr"))
                }
                val json = JSONObject(bodyStr)
                val access = json.optString("access_token")
                val refresh = json.optString("refresh_token")
                if (access.isNotBlank()) persistence.saveAuthToken(access)
                if (refresh.isNotBlank()) persistence.saveRefreshToken(refresh)

                val userObj = json.optJSONObject("user") ?: json
                val uid = userObj.optString("id", UUID.randomUUID().toString())
                val email = userObj.optString("email", "")
                val meta = userObj.optJSONObject("user_metadata")
                val fullName = meta?.optString("full_name", "")?.ifBlank { null }
                    ?: meta?.optString("name", "")?.ifBlank { null }
                    ?: email.substringBefore("@")
                val avatar = meta?.optString("avatar_url", "")?.ifBlank { null }
                    ?: meta?.optString("picture", "") ?: ""

                val isSuperAdmin = email.trim().equals(com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true)
                val user = UserAccount(
                    uid = uid,
                    firstName = fullName.substringBefore(" "),
                    username = fullName.filter { it.isLetterOrDigit() || it == '_' }.ifBlank { email.substringBefore("@") },
                    email = email,
                    displayName = fullName,
                    photoUrl = avatar,
                    role = if (isSuperAdmin) UserRole.SUPER_ADMIN else UserRole.USER,
                    authProvider = "GOOGLE",
                    isEmailVerified = true,
                    hasFreeUpload = true,
                    registeredAt = System.currentTimeMillis()
                )
                try {
                    registerUser(user)
                } catch (_: Exception) {}
                Result.success(user)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // =========================================================================
    // APPS & RELEASES CLOUD SYNCHRONIZATION
    // =========================================================================

    suspend fun fetchApps(): Result<List<StoreApp>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext Result.failure(Exception("Supabase credentials not configured."))
        }

        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/apps?select=*"
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    Log.e(TAG, "Error fetching apps from Supabase: $err")
                    return@withContext Result.failure(Exception("Supabase error: $err"))
                }

                val bodyStr = response.body?.string() ?: "[]"
                val jsonArray = JSONArray(bodyStr)
                val appList = mutableListOf<StoreApp>()

                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    appList.add(parseStoreAppFromJson(obj))
                }

                appList.sortByDescending { it.submittedAt }
                Log.d(TAG, "Successfully fetched ${appList.size} apps from Supabase.")
                Result.success(appList)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception fetching apps: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun publishApp(app: StoreApp): Result<StoreApp> = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext Result.failure(Exception("Supabase credentials not configured."))
        }

        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/apps"
            val json = serializeStoreAppToJson(app)

            var body = json.toString().toRequestBody("application/json".toMediaType())
            var request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
                .post(body)
                .build()

            var response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                val err = response.body?.string() ?: "HTTP ${response.code}"
                if (err.contains("42703") || err.contains("does not exist")) {
                    // Graceful backward compatibility with older schema deployments
                    listOf(
                        "submitted_at", "storage_provider", "storage_bucket_key", "storage_bucket",
                        "special_access_passcode", "developer_email", "privacy_policy_url", "website_url",
                        "support_email", "min_android_version", "target_android_version", "permissions",
                        "current_release_id", "is_editor_choice", "is_suspended"
                    ).forEach { json.remove(it) }
                    body = json.toString().toRequestBody("application/json".toMediaType())
                    request = Request.Builder()
                        .url(url)
                        .withSupabaseHeaders(bearer)
                        .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
                        .post(body)
                        .build()
                    response.close()
                    response = httpClient.newCall(request).execute()
                }
                if (!response.isSuccessful) {
                    val finalErr = response.body?.string() ?: "HTTP ${response.code}"
                    response.close()
                    Log.e(TAG, "Error publishing app to Supabase: $finalErr")
                    return@withContext Result.failure(Exception("Failed to publish app to Supabase: $finalErr"))
                }
            }
            response.close()
            Log.d(TAG, "Successfully synced ${app.name} to Supabase!")
            Result.success(app)
        } catch (e: Exception) {
            Log.e(TAG, "Exception publishing app: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun upsertAppRelease(release: AppRelease): Result<AppRelease> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/app_releases"
            val json = JSONObject().apply {
                put("id", release.id)
                put("app_id", release.appId)
                put("developer_id", release.developerId.ifBlank { "dev_unknown" })
                put("package_name", release.packageName)
                put("version_name", release.versionName)
                put("version_code", release.versionCode.coerceAtLeast(1))
                put("apk_url", release.apkUrl)
                put("storage_bucket", release.storageBucket.ifBlank { BUCKET_APK_STAGING })
                put("storage_path", release.storagePath)
                put("file_size_bytes", release.fileSizeBytes.coerceAtLeast(0L))
                put("size_mb", release.sizeMb.toDouble())
                put("sha256", release.sha256)
                put("min_sdk", release.minSdk)
                put("target_sdk", release.targetSdk)
                put("permissions", JSONArray(release.permissions))
                put("release_notes", release.releaseNotes)
                put("status", release.status.name)
                put("rejection_reason", release.rejectionReason)
                put("is_mandatory", release.isMandatory)
                put("submitted_at", release.submittedAt)
                put("reviewed_by", release.reviewedBy)
            }
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    return@withContext Result.failure(Exception("Failed to upsert app_release: $err"))
                }
                Result.success(release)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchAppReleases(appId: String? = null): Result<List<AppRelease>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val filter = if (!appId.isNullOrBlank()) "&app_id=eq.${URLEncoder.encode(appId, "UTF-8")}" else ""
            val url = "${getSupabaseUrl()}/rest/v1/app_releases?select=*&order=version_code.desc$filter"
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${response.code}"))
                }
                val arr = JSONArray(response.body?.string() ?: "[]")
                val list = mutableListOf<AppRelease>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val permsArr = o.optJSONArray("permissions")
                    val perms = mutableListOf<String>()
                    if (permsArr != null) {
                        for (j in 0 until permsArr.length()) perms.add(permsArr.getString(j))
                    }
                    val status = try {
                        PublicationStatus.valueOf(o.optString("status", "PENDING_REVIEW").uppercase())
                    } catch (_: Exception) {
                        PublicationStatus.PENDING_REVIEW
                    }
                    list.add(
                        AppRelease(
                            id = o.optString("id"),
                            appId = o.optString("app_id"),
                            developerId = o.optString("developer_id", "dev_unknown"),
                            packageName = o.optString("package_name"),
                            versionName = o.optString("version_name", "1.0.0"),
                            versionCode = o.optInt("version_code", 1),
                            apkUrl = o.optString("apk_url", ""),
                            storageBucket = o.optString("storage_bucket", BUCKET_APK_STAGING),
                            storagePath = o.optString("storage_path", ""),
                            fileSizeBytes = o.optLong("file_size_bytes", 0L),
                            sizeMb = o.optDouble("size_mb", 0.0).toFloat(),
                            sha256 = o.optString("sha256", ""),
                            minSdk = o.optInt("min_sdk", 24),
                            targetSdk = o.optInt("target_sdk", 36),
                            permissions = perms.ifEmpty { listOf("INTERNET", "ACCESS_NETWORK_STATE") },
                            releaseNotes = o.optString("release_notes", ""),
                            status = status,
                            rejectionReason = o.optString("rejection_reason", ""),
                            isMandatory = o.optBoolean("is_mandatory", false),
                            reviewedBy = o.optString("reviewed_by", ""),
                            submittedAt = o.optLong("submitted_at", System.currentTimeMillis()),
                            publishedAt = o.optLong("published_at", 0L)
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertScreenshots(appId: String, screenshots: List<AppScreenshot>): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured() || screenshots.isEmpty()) return@withContext Result.success(true)
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/app_screenshots"
            val arr = JSONArray()
            screenshots.forEach { s ->
                arr.put(JSONObject().apply {
                    put("id", s.id)
                    put("app_id", appId)
                    put("storage_bucket", s.storageBucket)
                    put("storage_path", s.storagePath)
                    put("image_url", s.imageUrl)
                    put("sort_order", s.sortOrder)
                })
            }
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(arr.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                Result.success(resp.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateAppStatus(appId: String, status: PublicationStatus, reason: String = ""): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val bearer = getEffectiveBearerToken()
            val statusVal = when (status) {
                PublicationStatus.PUBLISHED, PublicationStatus.APPROVED -> "published"
                PublicationStatus.REJECTED, PublicationStatus.SUSPENDED -> "rejected"
                PublicationStatus.PENDING_REVIEW, PublicationStatus.CHANGES_REQUESTED, PublicationStatus.DRAFT -> "pending"
            }
            val url = "${getSupabaseUrl()}/rest/v1/apps?id=eq.$appId"
            val json = JSONObject().apply {
                put("status", statusVal)
                put("publication_status", status.name)
                put("rejection_reason", reason)
                put("is_suspended", status == PublicationStatus.SUSPENDED)
            }

            val body = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .patch(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    return@withContext Result.failure(Exception(err))
                }
                Result.success(true)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateReleaseStatusViaAdminRpc(
        appId: String,
        releaseId: String?,
        targetStatus: PublicationStatus,
        notes: String = "",
        storageBucket: String? = null,
        storagePath: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val rpcUrl = "${getSupabaseUrl()}/rest/v1/rpc/admin_review_release"
            val payload = JSONObject().apply {
                put("p_app_id", appId)
                put("p_release_id", releaseId ?: JSONObject.NULL)
                put("p_target_status", targetStatus.name)
                put("p_notes", notes)
                if (!storageBucket.isNullOrBlank()) put("p_storage_bucket", storageBucket)
                if (!storagePath.isNullOrBlank()) put("p_storage_path", storagePath)
            }
            val request = Request.Builder()
                .url(rpcUrl)
                .withSupabaseHeaders(bearer)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    return@withContext Result.success(true)
                }
                val errBody = response.body?.string() ?: "HTTP ${response.code}"
                Log.w(TAG, "admin_review_release RPC fallback notice: $errBody")
            }

            // Fallback direct PATCH when RPC or GoTrue admin claim isn't yet initialized on project
            val appPatchRes = updateAppStatus(appId, targetStatus, notes)
            if (!releaseId.isNullOrBlank()) {
                val relUrl = "${getSupabaseUrl()}/rest/v1/app_releases?id=eq.$releaseId"
                val relJson = JSONObject().apply {
                    put("status", targetStatus.name)
                    put("rejection_reason", notes)
                    if (!storageBucket.isNullOrBlank()) put("storage_bucket", storageBucket)
                    if (!storagePath.isNullOrBlank()) put("storage_path", storagePath)
                }
                val relReq = Request.Builder()
                    .url(relUrl)
                    .withSupabaseHeaders(bearer)
                    .patch(relJson.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                httpClient.newCall(relReq).execute().close()
            }
            appPatchRes
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateAppVersion(
        appId: String,
        versionName: String,
        versionCode: Int,
        apkUrl: String,
        whatsNew: String,
        sizeMb: Float,
        sha256: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/apps?id=eq.$appId"
            val json = JSONObject().apply {
                put("version_name", versionName)
                put("version_code", versionCode)
                if (apkUrl.isNotBlank()) put("apk_download_url", apkUrl)
                put("whats_new", whatsNew)
                if (sizeMb > 0f) put("size_mb", sizeMb.toDouble())
                if (sha256.isNotBlank()) put("sha256_checksum", sha256)
            }

            val body = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .patch(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    return@withContext Result.failure(Exception(err))
                }
            }

            val releaseUrl = "${getSupabaseUrl()}/rest/v1/app_releases"
            val releaseJson = JSONObject().apply {
                put("id", "rel_${appId}_v${versionCode}")
                put("app_id", appId)
                put("version_name", versionName)
                put("version_code", versionCode)
                put("apk_url", apkUrl)
                put("size_mb", sizeMb.toDouble())
                put("sha256", sha256)
                put("release_notes", whatsNew)
            }
            val releaseReq = Request.Builder()
                .url(releaseUrl)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(releaseJson.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(releaseReq).execute().close()
            Result.success(true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // =========================================================================
    // DEVELOPER PROFILES REGISTRY
    // =========================================================================

    suspend fun fetchDeveloperProfiles(): Result<List<DeveloperProfile>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/developer_profiles?select=*"
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(Exception("HTTP ${response.code}"))
                val arr = JSONArray(response.body?.string() ?: "[]")
                val list = mutableListOf<DeveloperProfile>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        DeveloperProfile(
                            id = o.optString("id"),
                            userId = o.optString("user_id"),
                            developerName = o.optString("developer_name"),
                            organizationName = o.optString("organization_name", ""),
                            contactEmail = o.optString("contact_email"),
                            contactPhone = o.optString("contact_phone", ""),
                            websiteUrl = o.optString("website_url", ""),
                            privacyPolicyUrl = o.optString("privacy_policy_url", ""),
                            bio = o.optString("bio", ""),
                            isVerified = o.optBoolean("is_verified", false),
                            maxApkSizeBytes = o.optLong("max_apk_size_bytes", Long.MAX_VALUE),
                            maxStorageQuotaBytes = o.optLong("max_storage_quota_bytes", Long.MAX_VALUE),
                            usedStorageBytes = o.optLong("used_storage_bytes", 0L),
                            totalApps = o.optInt("total_apps", 0)
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertDeveloperProfile(profile: DeveloperProfile): Result<DeveloperProfile> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val authUid = extractJwtSub(bearer)
            val url = "${getSupabaseUrl()}/rest/v1/developer_profiles"
            val json = JSONObject().apply {
                put("id", profile.id.ifBlank { profile.userId })
                put("user_id", profile.userId)
                if (!authUid.isNullOrBlank()) put("auth_user_id", authUid)
                put("developer_name", profile.developerName)
                put("organization_name", profile.organizationName)
                put("contact_email", profile.contactEmail)
                put("contact_phone", profile.contactPhone)
                put("website_url", profile.websiteUrl)
                put("privacy_policy_url", profile.privacyPolicyUrl)
                put("bio", profile.bio)
                put("is_verified", profile.isVerified)
                put("max_apk_size_bytes", profile.maxApkSizeBytes)
                put("max_storage_quota_bytes", profile.maxStorageQuotaBytes)
                put("used_storage_bytes", profile.usedStorageBytes)
                put("total_apps", profile.totalApps)
            }
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string() ?: "HTTP ${resp.code}"
                    return@withContext Result.failure(Exception(err))
                }
                Result.success(profile)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // =========================================================================
    // DOWNLOADS, INSTALLATIONS, REVIEWS, FAVORITES, REPORTS & AUDIT LOGS
    // =========================================================================

    suspend fun recordDownload(record: DownloadRecord): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/downloads"
            val json = JSONObject().apply {
                put("app_id", record.appId)
                put("release_id", record.releaseId)
                put("user_id", record.userId)
                put("package_name", record.packageName)
                put("version_code", record.versionCode)
                put("device_model", record.deviceModel)
                put("status", record.status)
            }
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                Result.success(resp.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun upsertInstallation(record: InstallationRecord): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/installations"
            val json = JSONObject().apply {
                put("id", record.id.ifBlank { "${record.userId}_${record.packageName}" })
                put("user_id", record.userId)
                put("app_id", record.appId)
                put("release_id", record.releaseId)
                put("package_name", record.packageName)
                put("installed_version_code", record.installedVersionCode)
                put("installed_version_name", record.installedVersionName)
                put("device_id", record.deviceId)
                put("status", record.status)
            }
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                Result.success(resp.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchInstallations(userId: String? = null): Result<List<InstallationRecord>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val filter = if (!userId.isNullOrBlank()) "&user_id=eq.${URLEncoder.encode(userId, "UTF-8")}" else ""
            val url = "${getSupabaseUrl()}/rest/v1/installations?select=*$filter"
            val request = Request.Builder().url(url).withSupabaseHeaders(bearer).get().build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val list = mutableListOf<InstallationRecord>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        InstallationRecord(
                            id = o.optString("id"),
                            userId = o.optString("user_id"),
                            appId = o.optString("app_id"),
                            releaseId = o.optString("release_id", ""),
                            packageName = o.optString("package_name"),
                            installedVersionCode = o.optInt("installed_version_code", 1),
                            installedVersionName = o.optString("installed_version_name", "1.0.0"),
                            deviceId = o.optString("device_id", "android_default"),
                            status = o.optString("status", "INSTALLED")
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun addReview(review: AppReview): Result<AppReview> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/reviews"
            val json = JSONObject().apply {
                put("id", review.id)
                put("app_id", review.appId)
                put("user_id", review.userId)
                put("user_name", review.authorName)
                put("rating", review.rating.coerceIn(1, 5))
                put("comment", review.comment.ifBlank { "Rated ${review.rating} stars" })
                put("created_at", review.createdAt)
            }
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception(resp.body?.string() ?: "HTTP ${resp.code}"))
                }
                Result.success(review)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchReviews(appId: String? = null): Result<List<AppReview>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val filter = if (!appId.isNullOrBlank()) "&app_id=eq.${URLEncoder.encode(appId, "UTF-8")}" else ""
            val url = "${getSupabaseUrl()}/rest/v1/reviews?select=*&order=created_at.desc$filter"
            val request = Request.Builder().url(url).withSupabaseHeaders(bearer).get().build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val list = mutableListOf<AppReview>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val created = o.optLong("created_at", System.currentTimeMillis())
                    list.add(
                        AppReview(
                            id = o.optString("id"),
                            appId = o.optString("app_id"),
                            userId = o.optString("user_id"),
                            authorName = o.optString("user_name", "User"),
                            rating = o.optInt("rating", 5).coerceIn(1, 5),
                            comment = o.optString("comment", ""),
                            date = "Verified Review",
                            createdAt = created
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setFavorite(userId: String, appId: String, isFav: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            if (isFav) {
                val url = "${getSupabaseUrl()}/rest/v1/favorites"
                val json = JSONObject().put("user_id", userId).put("app_id", appId)
                val req = Request.Builder()
                    .url(url)
                    .withSupabaseHeaders(bearer)
                    .addHeader("Prefer", "resolution=merge-duplicates")
                    .post(json.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp -> Result.success(resp.isSuccessful) }
            } else {
                val url = "${getSupabaseUrl()}/rest/v1/favorites?user_id=eq.${URLEncoder.encode(userId, "UTF-8")}&app_id=eq.${URLEncoder.encode(appId, "UTF-8")}"
                val req = Request.Builder().url(url).withSupabaseHeaders(bearer).delete().build()
                httpClient.newCall(req).execute().use { resp -> Result.success(resp.isSuccessful) }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchFavorites(userId: String): Result<Set<String>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/favorites?user_id=eq.${URLEncoder.encode(userId, "UTF-8")}&select=app_id"
            val req = Request.Builder().url(url).withSupabaseHeaders(bearer).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    arr.getJSONObject(i).optString("app_id").takeIf { it.isNotBlank() }?.let { set.add(it) }
                }
                Result.success(set)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun submitReport(report: AppReport): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/reports"
            val json = JSONObject().apply {
                put("id", report.id)
                put("app_id", report.appId)
                put("app_name", report.appName)
                put("reported_by_user_id", report.reporterUid)
                put("reason", report.reason)
                put("description", report.description)
                put("status", report.status)
            }
            val req = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp -> Result.success(resp.isSuccessful) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchReports(): Result<List<AppReport>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/reports?select=*&order=created_at.desc"
            val req = Request.Builder().url(url).withSupabaseHeaders(bearer).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val list = mutableListOf<AppReport>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        AppReport(
                            id = o.optString("id"),
                            appId = o.optString("app_id"),
                            appName = o.optString("app_name"),
                            reporterUid = o.optString("reported_by_user_id"),
                            reason = o.optString("reason"),
                            description = o.optString("description", ""),
                            status = o.optString("status", "PENDING")
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logAdminAction(action: AdminAction): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/admin_actions"
            val json = JSONObject().apply {
                put("id", action.id.ifBlank { "act_${UUID.randomUUID().toString().take(8)}" })
                put("admin_id", action.adminId)
                put("admin_email", action.adminEmail)
                put("action_type", action.actionType)
                put("target_type", action.targetType)
                put("target_id", action.targetId)
                put("previous_status", action.previousStatus)
                put("new_status", action.newStatus)
                put("notes", action.notes)
            }
            val req = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp -> Result.success(resp.isSuccessful) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchAdminActions(): Result<List<AdminAction>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/admin_actions?select=*&order=created_at.desc&limit=100"
            val req = Request.Builder().url(url).withSupabaseHeaders(bearer).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(Exception("HTTP ${resp.code}"))
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val list = mutableListOf<AdminAction>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        AdminAction(
                            id = o.optString("id"),
                            adminId = o.optString("admin_id"),
                            adminEmail = o.optString("admin_email"),
                            actionType = o.optString("action_type"),
                            targetType = o.optString("target_type"),
                            targetId = o.optString("target_id"),
                            previousStatus = o.optString("previous_status", ""),
                            newStatus = o.optString("new_status", ""),
                            notes = o.optString("notes", "")
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // =========================================================================
    // STORE SELF-UPDATE ENGINE
    // =========================================================================

    suspend fun fetchStoreSelfUpdate(): Result<StoreSelfUpdate?> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/store_self_update?id=eq.moonask_store_global&select=*"
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${response.code}"))
                }
                val bodyStr = response.body?.string() ?: "[]"
                val arr = JSONArray(bodyStr)
                if (arr.length() == 0) return@withContext Result.success(null)

                val obj = arr.getJSONObject(0)
                val statusVal = obj.optString("status", "").trim()
                val latestCode = obj.optInt("latest_version_code", 0)
                val latestName = obj.optString("latest_version_name", "").trim()
                if (!statusVal.equals("published", ignoreCase = true) || latestCode <= 0) {
                    return@withContext Result.success(null)
                }
                val update = StoreSelfUpdate(
                    currentVersionCode = 1,
                    currentVersionName = "1.0",
                    latestVersionCode = latestCode,
                    latestVersionName = latestName,
                    apkDownloadUrl = obj.optString("apk_download_url", ""),
                    apkStoragePath = obj.optString("apk_storage_path", ""),
                    apkSha256 = obj.optString("apk_sha256", ""),
                    releaseNotes = obj.optString("release_notes", ""),
                    status = statusVal,
                    createdAt = obj.optLong("created_at_ms", 0L),
                    publishedAt = obj.optLong("published_at_ms", 0L),
                    createdBy = obj.optString("created_by", ""),
                    isMandatory = obj.optBoolean("is_mandatory", false),
                    autoUpdateEnabled = false,
                    lastCheckedTimestamp = System.currentTimeMillis()
                )
                Result.success(update)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun publishStoreSelfUpdate(update: StoreSelfUpdate): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/store_self_update"
            val json = JSONObject().apply {
                put("id", "moonask_store_global")
                put("latest_version_name", update.latestVersionName)
                put("latest_version_code", update.latestVersionCode)
                put("apk_download_url", update.apkDownloadUrl)
                put("release_notes", update.releaseNotes)
                put("status", update.status.ifBlank { "published" })
                put("is_mandatory", update.isMandatory)
            }

            val body = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                Result.success(response.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // =========================================================================
    // USERS & PROFILES CLOUD REGISTRY
    // =========================================================================

    suspend fun fetchUsers(): Result<List<UserAccount>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        try {
            val bearer = getEffectiveBearerToken()
            val url = "${getSupabaseUrl()}/rest/v1/users?select=*"
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${response.code}"))
                }
                val bodyStr = response.body?.string() ?: "[]"
                val arr = JSONArray(bodyStr)
                val list = mutableListOf<UserAccount>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val email = obj.optString("email", "")
                    val parsedRole = try {
                        UserRole.valueOf(obj.optString("role", "USER"))
                    } catch (_: Exception) {
                        UserRole.USER
                    }
                    val safeRole = when {
                        parsedRole == UserRole.SUPER_ADMIN &&
                            email.trim().equals(com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true) -> UserRole.SUPER_ADMIN
                        parsedRole == UserRole.DEVELOPER -> UserRole.DEVELOPER
                        parsedRole == UserRole.GUEST -> UserRole.GUEST
                        else -> UserRole.USER
                    }
                    val remoteHash = obj.optString("password_hash", "")
                    list.add(
                        UserAccount(
                            uid = obj.optString("uid", UUID.randomUUID().toString()),
                            firstName = obj.optString("first_name", ""),
                            username = obj.optString("username", obj.optString("display_name", obj.optString("first_name", ""))),
                            email = email,
                            mobileNumber = obj.optString("mobile_number", ""),
                            displayName = obj.optString("display_name", "Explorer"),
                            photoUrl = obj.optString("photo_url", ""),
                            role = safeRole,
                            password = "",
                            passwordHash = if (com.example.data.auth.AuthSecurityManager.isHashedPassword(remoteHash)) remoteHash else "",
                            authProvider = obj.optString("auth_provider", "EMAIL"),
                            isPhoneVerified = obj.optBoolean("is_phone_verified", false),
                            isEmailVerified = obj.optBoolean("is_email_verified", false),
                            hasFreeUpload = obj.optBoolean("has_free_upload", false),
                            isBlocked = obj.optBoolean("is_blocked", false),
                            registeredAt = obj.optLong("registered_at", System.currentTimeMillis())
                        )
                    )
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun registerUser(user: UserAccount): Result<UserAccount> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        try {
            val bearer = getEffectiveBearerToken()
            val authUid = extractJwtSub(bearer)
            val url = "${getSupabaseUrl()}/rest/v1/users"
            val effectiveHash = if (user.passwordHash.isNotBlank() && com.example.data.auth.AuthSecurityManager.isHashedPassword(user.passwordHash)) {
                user.passwordHash
            } else {
                ""
            }
            val safeRole = when {
                user.role == UserRole.SUPER_ADMIN &&
                    user.email.trim().equals(com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true) -> UserRole.SUPER_ADMIN
                user.role == UserRole.DEVELOPER -> UserRole.DEVELOPER
                user.role == UserRole.GUEST -> UserRole.GUEST
                else -> UserRole.USER
            }
            val json = JSONObject().apply {
                put("uid", user.uid)
                if (!authUid.isNullOrBlank()) put("auth_user_id", authUid)
                put("first_name", user.firstName)
                put("username", user.username)
                put("email", user.email)
                put("mobile_number", user.mobileNumber)
                put("display_name", user.displayName)
                put("photo_url", user.photoUrl)
                put("role", safeRole.name)
                put("password_hash", effectiveHash)
                put("auth_provider", user.authProvider)
                put("is_email_verified", user.isEmailVerified)
                put("is_phone_verified", user.isPhoneVerified)
                put("has_free_upload", user.hasFreeUpload)
                put("is_blocked", user.isBlocked)
                put("registered_at", user.registeredAt)
            }

            val body = json.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(bearer)
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    return@withContext Result.failure(Exception(err))
                }
                Result.success(user)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // =========================================================================
    // SUPABASE GOTRUE AUTHENTICATION
    // =========================================================================

    suspend fun signUpWithSupabase(
        email: String,
        pass: String,
        username: String,
        firstName: String,
        mobileNumber: String
    ): Result<UserAccount> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase credentials not configured."))

        try {
            val url = "${getSupabaseUrl()}/auth/v1/signup"
            val metaData = JSONObject().apply {
                put("username", username.ifBlank { firstName })
                put("first_name", firstName)
                put("mobile_number", mobileNumber)
            }
            val payload = JSONObject().apply {
                put("email", email.trim())
                put("password", pass.trim())
                put("data", metaData)
            }

            val body = payload.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    val errJson = try { JSONObject(bodyStr) } catch (_: Exception) { null }
                    val desc = errJson?.optString("error_description")
                        ?: errJson?.optString("msg")
                        ?: errJson?.optString("message")
                        ?: bodyStr
                    val friendly = when {
                        desc.contains("already registered", ignoreCase = true) ->
                            "An account with this email already exists. Please Sign In."
                        desc.contains("password", ignoreCase = true) ->
                            "Password should be at least 8 characters long."
                        desc.contains("rate limit", ignoreCase = true) ->
                            "Too many sign up attempts. Please wait a moment."
                        else -> desc
                    }
                    return@withContext Result.failure(Exception(friendly))
                }

                val json = JSONObject(bodyStr)
                val token = json.optString("access_token")
                val refreshToken = json.optString("refresh_token")
                if (token.isNotBlank()) persistence.saveAuthToken(token)
                if (refreshToken.isNotBlank()) persistence.saveRefreshToken(refreshToken)

                val uid = json.optString("id").ifBlank {
                    json.optJSONObject("user")?.optString("id") ?: UUID.randomUUID().toString()
                }

                val isSuperAdmin = email.trim().equals(com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true)
                val role = if (isSuperAdmin) UserRole.SUPER_ADMIN else UserRole.USER

                val user = UserAccount(
                    uid = uid,
                    firstName = firstName,
                    username = username.ifBlank { firstName },
                    mobileNumber = mobileNumber,
                    email = email.trim(),
                    displayName = if (username.isNotBlank()) username else firstName,
                    phoneNumber = mobileNumber,
                    role = role,
                    password = "",
                    passwordHash = com.example.data.auth.AuthSecurityManager.hashPassword(pass.trim()),
                    authProvider = "EMAIL",
                    isEmailVerified = token.isNotBlank(),
                    hasFreeUpload = true,
                    registeredAt = System.currentTimeMillis()
                )

                try {
                    registerUser(user)
                } catch (e: Exception) {
                    Log.w(TAG, "Note: User public table sync: ${e.message}")
                }

                Result.success(user)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun loginWithSupabase(email: String, pass: String): Result<UserAccount> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase credentials not configured."))

        try {
            val url = "${getSupabaseUrl()}/auth/v1/token?grant_type=password"
            val payload = JSONObject().apply {
                put("email", email.trim())
                put("password", pass.trim())
            }

            val body = payload.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    val errJson = try { JSONObject(bodyStr) } catch (_: Exception) { null }
                    val desc = errJson?.optString("error_description")
                        ?: errJson?.optString("msg")
                        ?: errJson?.optString("message")
                        ?: bodyStr
                    val friendly = when {
                        desc.contains("Email not confirmed", ignoreCase = true) || desc.contains("unconfirmed", ignoreCase = true) ->
                            "Email address is not yet verified. Please verify your email before signing in, or check your spam/inbox for the Supabase confirmation link."
                        desc.contains("Invalid login credentials", ignoreCase = true) || desc.contains("invalid_grant", ignoreCase = true) ->
                            "Invalid email or password. Please verify your credentials."
                        else -> desc
                    }
                    return@withContext Result.failure(Exception(friendly))
                }

                val json = JSONObject(bodyStr)
                val accessToken = json.optString("access_token")
                val refreshToken = json.optString("refresh_token")
                if (accessToken.isNotBlank()) persistence.saveAuthToken(accessToken)
                if (refreshToken.isNotBlank()) persistence.saveRefreshToken(refreshToken)

                val userObj = json.optJSONObject("user") ?: json
                val uid = userObj.optString("id", UUID.randomUUID().toString())
                val metaData = userObj.optJSONObject("user_metadata")
                val firstName = metaData?.optString("first_name", "") ?: ""
                val username = metaData?.optString("username", "") ?: ""
                val mobile = metaData?.optString("mobile_number", "") ?: ""

                val isSuperAdmin = email.trim().equals(com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true)
                val role = if (isSuperAdmin) UserRole.SUPER_ADMIN else UserRole.USER

                val user = UserAccount(
                    uid = uid,
                    firstName = firstName.ifBlank { email.substringBefore("@") },
                    username = username.ifBlank { email.substringBefore("@") },
                    mobileNumber = mobile,
                    email = email.trim(),
                    displayName = if (username.isNotBlank()) username else firstName.ifBlank { email.substringBefore("@") },
                    phoneNumber = mobile,
                    role = role,
                    password = "",
                    passwordHash = com.example.data.auth.AuthSecurityManager.hashPassword(pass.trim()),
                    authProvider = "EMAIL",
                    isEmailVerified = true,
                    hasFreeUpload = true,
                    registeredAt = System.currentTimeMillis()
                )

                try {
                    registerUser(user)
                } catch (e: Exception) {
                    Log.w(TAG, "Note: User public table sync on login: ${e.message}")
                }

                Result.success(user)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resetPasswordForEmail(email: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase credentials not configured."))

        try {
            val url = "${getSupabaseUrl()}/auth/v1/recover"
            val payload = JSONObject().put("email", email.trim())
            val body = payload.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errStr = response.body?.string() ?: "HTTP ${response.code}"
                    val errJson = try { JSONObject(errStr) } catch (_: Exception) { null }
                    val desc = errJson?.optString("error_description") ?: errJson?.optString("msg") ?: errStr
                    return@withContext Result.failure(Exception("Failed to send reset link: $desc"))
                }
                Result.success(true)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logoutSupabase(): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.success(true)

        try {
            val token = persistence.loadAuthToken()
            val url = "${getSupabaseUrl()}/auth/v1/logout"
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Authorization", "Bearer ${token ?: getSupabaseKey()}")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                persistence.clearAuthToken()
                Result.success(response.isSuccessful)
            }
        } catch (_: Exception) {
            persistence.clearAuthToken()
            Result.success(true)
        }
    }

    // =========================================================================
    // STORAGE (PUBLIC ICONS/SCREENSHOTS + PRIVATE APK TUS UPLOAD & SIGNED URLS)
    // =========================================================================

    private fun readUriBytes(uri: Uri): ByteArray? {
        return try {
            if (uri.scheme == "file" || uri.path?.startsWith("/") == true) {
                val file = File(uri.path ?: "")
                if (file.exists()) file.readBytes() else context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun uploadIcon(imageUri: Uri, fileName: String): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        try {
            val bytes = readUriBytes(imageUri)
                ?: return@withContext Result.failure(Exception("Unable to read image bytes"))
            if (bytes.size > 5 * 1024 * 1024) {
                return@withContext Result.failure(IllegalArgumentException("Icon exceeds 5 MB limit."))
            }

            val bearer = getEffectiveBearerToken()
            val cleanFileName = "icon_${UUID.randomUUID().toString().take(8)}_${fileName.filter { it.isLetterOrDigit() || it == '.' }}"
            val uploadUrl = "${getSupabaseUrl()}/storage/v1/object/$BUCKET_APP_ICONS/$cleanFileName"

            val body = bytes.toRequestBody("image/png".toMediaType())
            val request = Request.Builder()
                .url(uploadUrl)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Authorization", "Bearer $bearer")
                .addHeader("x-upsert", "true")
                .addHeader("Content-Type", "image/png")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    Log.w(TAG, "Storage upload icon error: $err")
                    return@withContext Result.failure(Exception("Icon upload failed: HTTP ${response.code} ($err)"))
                }
            }

            val publicUrl = "${getSupabaseUrl()}/storage/v1/object/public/$BUCKET_APP_ICONS/$cleanFileName"
            Result.success(publicUrl)
        } catch (e: Exception) {
            Log.e(TAG, "Error uploading icon: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun uploadScreenshot(imageUri: Uri, appId: String, index: Int): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        try {
            val bytes = readUriBytes(imageUri)
                ?: return@withContext Result.failure(Exception("Unable to read screenshot bytes"))
            if (bytes.size > 5 * 1024 * 1024) {
                return@withContext Result.failure(IllegalArgumentException("Screenshot exceeds 5 MB limit."))
            }
            val bearer = getEffectiveBearerToken()
            val cleanAppId = appId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.ifBlank { "app" }
            val objectPath = "$cleanAppId/screen_${index}_${UUID.randomUUID().toString().take(6)}.png"
            val uploadUrl = "${getSupabaseUrl()}/storage/v1/object/$BUCKET_APP_SCREENSHOTS/$objectPath"
            val request = Request.Builder()
                .url(uploadUrl)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Authorization", "Bearer $bearer")
                .addHeader("x-upsert", "true")
                .addHeader("Content-Type", "image/png")
                .post(bytes.toRequestBody("image/png".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string() ?: "HTTP ${response.code}"
                    return@withContext Result.failure(Exception("Screenshot upload failed: $err"))
                }
            }
            Result.success("${getSupabaseUrl()}/storage/v1/object/public/$BUCKET_APP_SCREENSHOTS/$objectPath")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Generates a short-lived signed download URL for an object in a private Supabase Storage bucket
     * ('app-apks' or 'apk-staging').
     */
    suspend fun createSignedDownloadUrl(
        bucket: String = BUCKET_APP_APKS,
        objectPath: String,
        expiresInSeconds: Int = DEFAULT_SIGNED_URL_EXPIRY_SECONDS
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        if (objectPath.isBlank()) return@withContext Result.failure(IllegalArgumentException("Storage object path is blank"))

        try {
            val bearer = getEffectiveBearerToken()
            val (endpoint, bodyJson) = buildSignedUrlRequestSpec(
                baseUrl = getSupabaseUrl(),
                bucket = bucket,
                objectPath = objectPath,
                expiresInSeconds = expiresInSeconds
            )
            val request = Request.Builder()
                .url(endpoint)
                .withSupabaseHeaders(bearer)
                .post(bodyJson.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Signed URL HTTP ${response.code}: $bodyStr"))
                }
                val resolved = resolveSignedUrlFromResponse(getSupabaseUrl(), bodyStr)
                    ?: return@withContext Result.failure(Exception("Missing signedURL in Supabase response"))
                Result.success(resolved)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resumable TUS v1.0.0 APK upload with automatic retries and standard streaming fallback.
     * Supports unlimited APK file size (> 1 KB). Returns `supabase://<bucket>/<objectPath>`.
     */
    suspend fun uploadApkResumable(
        sourceFile: File,
        bucket: String = BUCKET_APK_STAGING,
        objectPath: String,
        mimeType: String = "application/vnd.android.package-archive",
        onProgress: (progress: Float, transferredBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        if (!sourceFile.exists() || sourceFile.length() <= 1024L) {
            return@withContext Result.failure(IllegalArgumentException("APK file does not exist or is too small"))
        }
        val totalBytes = sourceFile.length()

        val bearer = getEffectiveBearerToken()
        val authUid = extractJwtSub(bearer)
        val normalizedPath = if (!authUid.isNullOrBlank() && !objectPath.startsWith("$authUid/")) {
            "$authUid/${objectPath.trimStart('/')}"
        } else {
            objectPath.trimStart('/')
        }

        // Tier 1: Try TUS v1.0.0 resumable protocol
        try {
            val tusBase = "${getSupabaseUrl()}/storage/v1/upload/resumable"
            val metadata = listOf(
                "bucketName ${encodeBase64Meta(bucket)}",
                "objectName ${encodeBase64Meta(normalizedPath)}",
                "contentType ${encodeBase64Meta(mimeType)}"
            ).joinToString(",")

            val createReq = Request.Builder()
                .url(tusBase)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Authorization", "Bearer $bearer")
                .addHeader("Tus-Resumable", "1.0.0")
                .addHeader("Upload-Length", totalBytes.toString())
                .addHeader("Upload-Metadata", metadata)
                .addHeader("x-upsert", "true")
                .post("".toRequestBody(null))
                .build()

            var uploadUrl: String? = null
            httpClient.newCall(createReq).execute().use { createResp ->
                if (createResp.isSuccessful || createResp.code == 201) {
                    val loc = createResp.header("Location")
                    if (!loc.isNullOrBlank()) {
                        uploadUrl = when {
                            loc.startsWith("http://") || loc.startsWith("https://") -> loc
                            loc.startsWith("/") -> "${getSupabaseUrl()}$loc"
                            else -> "$tusBase/$loc"
                        }
                    }
                } else {
                    Log.w(TAG, "TUS upload init HTTP ${createResp.code}, using standard chunked POST fallback")
                }
            }

            if (!uploadUrl.isNullOrBlank()) {
                var offset = 0L
                val buffer = ByteArray(TUS_CHUNK_SIZE_BYTES)
                FileInputStream(sourceFile).use { fis ->
                    while (offset < totalBytes) {
                        val read = fis.read(buffer)
                        if (read <= 0) break
                        val chunkBytes = if (read == buffer.size) buffer else buffer.copyOf(read)
                        var attempt = 0
                        var chunkUploaded = false
                        var lastErr: Exception? = null

                        while (attempt < 3 && !chunkUploaded) {
                            attempt++
                            try {
                                val patchReq = Request.Builder()
                                    .url(uploadUrl!!)
                                    .addHeader("apikey", getSupabaseKey())
                                    .addHeader("Authorization", "Bearer $bearer")
                                    .addHeader("Tus-Resumable", "1.0.0")
                                    .addHeader("Upload-Offset", offset.toString())
                                    .addHeader("Content-Type", "application/offset+octet-stream")
                                    .patch(chunkBytes.toRequestBody("application/offset+octet-stream".toMediaType()))
                                    .build()
                                httpClient.newCall(patchReq).execute().use { patchResp ->
                                    if (patchResp.isSuccessful) {
                                        chunkUploaded = true
                                    } else {
                                        lastErr = Exception("TUS PATCH HTTP ${patchResp.code}")
                                    }
                                }
                            } catch (ex: Exception) {
                                lastErr = ex
                            }
                            if (!chunkUploaded && attempt < 3) {
                                delay(300L * attempt)
                            }
                        }

                        if (!chunkUploaded) {
                            throw lastErr ?: Exception("TUS chunk upload failed at offset $offset")
                        }

                        offset += read
                        val progress = (offset.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        withContext(Dispatchers.Main) {
                            onProgress(progress, offset, totalBytes)
                        }
                    }
                }
                Log.i(TAG, "TUS resumable upload succeeded: supabase://$bucket/$normalizedPath")
                return@withContext Result.success("supabase://$bucket/$normalizedPath")
            }
        } catch (tusEx: Exception) {
            Log.w(TAG, "TUS resumable fallback to standard upload: ${tusEx.message}")
        }

        // Tier 2: Standard streaming POST /storage/v1/object/<bucket>/<path>
        try {
            val uploadEndpoint = "${getSupabaseUrl()}/storage/v1/object/$bucket/$normalizedPath"
            val streamingBody = object : RequestBody() {
                override fun contentType(): MediaType = mimeType.toMediaType()
                override fun contentLength(): Long = totalBytes
                override fun writeTo(sink: BufferedSink) {
                    val buf = ByteArray(64 * 1024)
                    var transferred = 0L
                    FileInputStream(sourceFile).use { fis ->
                        var read: Int
                        while (fis.read(buf).also { read = it } != -1) {
                            sink.write(buf, 0, read)
                            transferred += read
                            val prog = (transferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            onProgress(prog, transferred, totalBytes)
                        }
                    }
                }
            }

            val req = Request.Builder()
                .url(uploadEndpoint)
                .addHeader("apikey", getSupabaseKey())
                .addHeader("Authorization", "Bearer $bearer")
                .addHeader("x-upsert", "true")
                .addHeader("Content-Type", mimeType)
                .post(streamingBody)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string() ?: "HTTP ${resp.code}"
                    return@withContext Result.failure(Exception("Private APK upload failed: HTTP ${resp.code} ($err)"))
                }
            }
            Result.success("supabase://$bucket/$normalizedPath")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Promotes an Admin-approved APK binary from 'apk-staging' to private 'app-apks' bucket.
     */
    suspend fun promoteReleaseToPublishedBucket(
        stagingBucket: String,
        stagingPath: String,
        publishedPath: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))
        val cleanPath = stagingPath.trimStart('/')
        val destPath = publishedPath.ifBlank { cleanPath }.trimStart('/')
        if (stagingBucket == BUCKET_APP_APKS || cleanPath.isBlank()) {
            return@withContext Result.success("supabase://$BUCKET_APP_APKS/$destPath")
        }

        try {
            val bearer = getEffectiveBearerToken()
            val copyUrl = "${getSupabaseUrl()}/storage/v1/object/copy"
            val json = JSONObject().apply {
                put("bucketId", stagingBucket)
                put("sourceKey", cleanPath)
                put("destinationBucket", BUCKET_APP_APKS)
                put("destinationKey", destPath)
            }
            val req = Request.Builder()
                .url(copyUrl)
                .withSupabaseHeaders(bearer)
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    return@withContext Result.success("supabase://$BUCKET_APP_APKS/$destPath")
                }
                val err = resp.body?.string() ?: "HTTP ${resp.code}"
                Log.w(TAG, "Storage copy promote fallback notice: $err")
            }
            Result.success("supabase://$stagingBucket/$cleanPath")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadApk(apkUri: Uri, fileName: String): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(Exception("Supabase not configured"))

        var tempFile: File? = null
        try {
            tempFile = File(context.cacheDir, "supabase_upload_${UUID.randomUUID()}.apk")
            val copied = context.contentResolver.openInputStream(apkUri)?.use { input ->
                java.io.FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
                true
            } ?: false

            if (!copied || tempFile.length() <= 1024L) {
                return@withContext Result.failure(Exception("Unable to read valid APK file bytes"))
            }

            val cleanFileName = "apk_${UUID.randomUUID().toString().take(8)}_${fileName.filter { it.isLetterOrDigit() || it == '.' }}"
            uploadApkResumable(
                sourceFile = tempFile,
                bucket = BUCKET_APK_STAGING,
                objectPath = cleanFileName
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error uploading APK: ${e.message}", e)
            Result.failure(e)
        } finally {
            try { tempFile?.delete() } catch (_: Exception) {}
        }
    }

    // =========================================================================
    // HEALTH CHECK & REAL DATABASE TEST
    // =========================================================================

    data class SupabaseDiagnosticReport(
        val isConfigured: Boolean,
        val isFullyHealthy: Boolean,
        val existingTables: List<String>,
        val missingTables: List<String>,
        val existingBuckets: List<String>,
        val missingBuckets: List<String>,
        val summaryMessage: String
    )

    suspend fun runFullSqlAndStorageDiagnostics(): SupabaseDiagnosticReport = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext SupabaseDiagnosticReport(
                isConfigured = false,
                isFullyHealthy = false,
                existingTables = emptyList(),
                missingTables = emptyList(),
                existingBuckets = emptyList(),
                missingBuckets = emptyList(),
                summaryMessage = "SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY are not configured."
            )
        }

        val bearer = getEffectiveBearerToken()
        val requiredTables = listOf("apps", "app_releases", "users", "developer_profiles", "categories", "store_self_update")
        val existingTables = mutableListOf<String>()
        val missingTables = mutableListOf<String>()
        var lastErrorMsg: String? = null

        for (table in requiredTables) {
            try {
                val url = "${getSupabaseUrl()}/rest/v1/$table?select=*&limit=1"
                val request = Request.Builder()
                    .url(url)
                    .withSupabaseHeaders(bearer)
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    val errBody = if (response.isSuccessful) "" else (response.body?.string() ?: "")
                    when {
                        response.isSuccessful -> existingTables.add(table)
                        response.code == 404 || errBody.contains("PGRST205") || errBody.contains("schema cache") -> {
                            missingTables.add(table)
                        }
                        else -> {
                            lastErrorMsg = "$table HTTP ${response.code}"
                        }
                    }
                }
            } catch (e: Exception) {
                lastErrorMsg = e.localizedMessage ?: "Network error"
            }
        }

        val requiredBuckets = listOf(BUCKET_APP_ICONS, BUCKET_APP_SCREENSHOTS, BUCKET_APK_STAGING, BUCKET_APP_APKS)
        val existingBuckets = mutableListOf<String>()
        val missingBuckets = mutableListOf<String>()

        for (bucket in requiredBuckets) {
            try {
                val listUrl = "${getSupabaseUrl()}/storage/v1/object/list/$bucket"
                val request = Request.Builder()
                    .url(listUrl)
                    .withSupabaseHeaders(bearer)
                    .post("""{"prefix":"","limit":1}""".toRequestBody("application/json".toMediaType()))
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        existingBuckets.add(bucket)
                    } else if (response.code == 404) {
                        missingBuckets.add(bucket)
                    } else {
                        // HTTP 400/401/403 from object/list means bucket exists under RLS
                        existingBuckets.add(bucket)
                    }
                }
            } catch (_: Exception) {
            }
        }

        val healthy = missingTables.isEmpty() && missingBuckets.isEmpty() && existingTables.size == requiredTables.size && lastErrorMsg == null
        val summary = buildString {
            append("SQL tables (${existingTables.size}/${requiredTables.size} live)")
            if (missingTables.isNotEmpty()) {
                append(" — Missing: ${missingTables.joinToString(", ")} (Run supabase_schema.sql in Supabase SQL Editor)")
            }
            if (existingBuckets.isNotEmpty() || missingBuckets.isNotEmpty()) {
                append("\nBuckets (${existingBuckets.size}/${requiredBuckets.size} ready)")
                if (missingBuckets.isNotEmpty()) {
                    append(" — Missing: ${missingBuckets.joinToString(", ")}")
                }
            }
            if (!lastErrorMsg.isNullOrBlank()) {
                append("\nError: $lastErrorMsg")
            }
        }

        SupabaseDiagnosticReport(
            isConfigured = true,
            isFullyHealthy = healthy,
            existingTables = existingTables,
            missingTables = missingTables,
            existingBuckets = existingBuckets,
            missingBuckets = missingBuckets,
            summaryMessage = summary
        )
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext Result.failure(Exception("SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY are not configured yet."))
        }
        val report = runFullSqlAndStorageDiagnostics()
        if (report.isFullyHealthy) {
            Result.success("Supabase SQL & Storage verified! ${report.summaryMessage}")
        } else {
            Result.failure(Exception(report.summaryMessage))
        }
    }

    // =========================================================================
    // JSON SERIALIZATION HELPERS
    // =========================================================================

    private fun serializeStoreAppToJson(app: StoreApp): JSONObject {
        return JSONObject().apply {
            put("id", app.id)
            put("name", app.name)
            put("package_name", app.packageName)
            put("version_name", app.versionName)
            put("version_code", app.versionCode)
            put("short_description", app.shortDescription)
            put("full_description", app.fullDescription)
            put("developer_id", app.developerUid.ifBlank { "dev_unknown" })
            put("developer_name", app.developerName.ifBlank { "Independent Creator" })
            put("developer_email", app.developerEmail)
            put("category", app.categoryId)
            put("category_name", app.categoryId.replaceFirstChar { it.uppercase() })
            put("icon_url", app.iconUrl)
            put("screenshots", JSONArray(app.screenshots))
            put("apk_download_url", app.apkDownloadUrl)
            put("size_mb", app.sizeMb.toDouble())
            put("rating", app.rating.toDouble())
            put("review_count", app.reviewCount)
            put("download_count", app.downloadCount)
            put("is_featured", app.isFeatured)
            put("is_editor_choice", app.isEditorChoice)
            put("is_admin_special", app.isAdminSpecial)
            put("special_access_passcode", app.specialAccessPasscode)
            put("is_user_uploaded", app.isUserUploaded)
            put("is_suspended", app.publicationStatus == PublicationStatus.SUSPENDED)
            val statusVal = when (app.publicationStatus) {
                PublicationStatus.PUBLISHED, PublicationStatus.APPROVED -> "published"
                PublicationStatus.REJECTED, PublicationStatus.SUSPENDED -> "rejected"
                PublicationStatus.PENDING_REVIEW, PublicationStatus.CHANGES_REQUESTED, PublicationStatus.DRAFT -> "pending"
            }
            put("status", statusVal)
            put("publication_status", app.publicationStatus.name)
            put("rejection_reason", app.rejectionReason)
            put("privacy_policy_url", app.privacyPolicyUrl)
            put("website_url", app.websiteUrl)
            put("support_email", app.supportEmail)
            put("min_android_version", app.minAndroidVersion)
            put("target_android_version", app.targetAndroidVersion)
            put("permissions", JSONArray(app.permissions))
            put("current_release_id", app.currentReleaseId)
            put("submitted_at", app.submittedAt)
            put("whats_new", app.whatsNew)
            put("sha256_checksum", app.sha256Checksum)
            put("storage_provider", app.storageProvider)
            put("storage_bucket", app.storageBucket)
            put("storage_bucket_key", app.storageBucketKey.ifBlank { app.storagePath })
        }
    }

    private fun parseStoreAppFromJson(obj: JSONObject): StoreApp {
        val screenshotsArr = obj.optJSONArray("screenshots")
        val screenshotsList = mutableListOf<String>()
        if (screenshotsArr != null) {
            for (i in 0 until screenshotsArr.length()) {
                screenshotsList.add(screenshotsArr.getString(i))
            }
        }
        if (screenshotsList.isEmpty()) {
            screenshotsList.add("https://images.unsplash.com/photo-1551650975-87deedd944c3?w=600")
            screenshotsList.add("https://images.unsplash.com/photo-1526470608268-f674ce90ebd4?w=600")
        }

        val permsArr = obj.optJSONArray("permissions")
        val permsList = mutableListOf<String>()
        if (permsArr != null) {
            for (i in 0 until permsArr.length()) {
                permsList.add(permsArr.getString(i))
            }
        }

        val rawStatus = obj.optString("publication_status", "").ifBlank {
            obj.optString("status", "published")
        }
        val status = when (rawStatus.lowercase()) {
            "published" -> PublicationStatus.PUBLISHED
            "approved" -> PublicationStatus.APPROVED
            "draft" -> PublicationStatus.DRAFT
            "changes_requested" -> PublicationStatus.CHANGES_REQUESTED
            "rejected" -> PublicationStatus.REJECTED
            "suspended" -> PublicationStatus.SUSPENDED
            "pending", "pending_review" -> PublicationStatus.PENDING_REVIEW
            else -> try {
                PublicationStatus.valueOf(rawStatus.uppercase())
            } catch (_: Exception) {
                PublicationStatus.PUBLISHED
            }
        }

        val bucketKey = obj.optString("storage_bucket_key", "")
        val bucket = obj.optString("storage_bucket", BUCKET_APK_STAGING)

        return StoreApp(
            id = obj.optString("id", "app_${UUID.randomUUID().toString().take(8)}"),
            name = obj.optString("name", "Untitled App"),
            packageName = obj.optString("package_name", "com.moonask.app"),
            categoryId = obj.optString("category", "tools"),
            shortDescription = obj.optString("short_description", "MoonAsk Store application"),
            fullDescription = obj.optString("full_description", "Complete Android application distributed via MoonAsk Store."),
            iconUrl = obj.optString("icon_url", "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=200"),
            screenshots = screenshotsList,
            developerName = obj.optString("developer_name", "Independent Creator"),
            developerUid = obj.optString("developer_id", "dev_unknown"),
            developerEmail = obj.optString("developer_email", ""),
            rating = obj.optDouble("rating", 4.5).toFloat(),
            reviewCount = obj.optInt("review_count", 0),
            downloadCount = obj.optInt("download_count", 0),
            sizeMb = obj.optDouble("size_mb", 15.0).toFloat(),
            versionName = obj.optString("version_name", "1.0.0"),
            versionCode = obj.optInt("version_code", 1),
            whatsNew = obj.optString("whats_new", "Latest updates and performance improvements."),
            minAndroidVersion = obj.optString("min_android_version", "Android 8.0 (API 26)"),
            targetAndroidVersion = obj.optString("target_android_version", "Android 14 (API 34)"),
            permissions = permsList.ifEmpty { listOf("INTERNET", "ACCESS_NETWORK_STATE") },
            apkDownloadUrl = obj.optString("apk_download_url", ""),
            sha256Checksum = obj.optString("sha256_checksum", ""),
            isFeatured = obj.optBoolean("is_featured", false),
            isEditorChoice = obj.optBoolean("is_editor_choice", false),
            isUserUploaded = obj.optBoolean("is_user_uploaded", true),
            isAdminSpecial = obj.optBoolean("is_admin_special", false),
            specialAccessPasscode = obj.optString("special_access_passcode", ""),
            publicationStatus = status,
            rejectionReason = obj.optString("rejection_reason", ""),
            privacyPolicyUrl = obj.optString("privacy_policy_url", "https://moonask.store/privacy"),
            websiteUrl = obj.optString("website_url", "https://moonask.store"),
            supportEmail = obj.optString("support_email", "support@moonask.store"),
            submittedAt = obj.optLong("submitted_at", System.currentTimeMillis()),
            storageProvider = obj.optString("storage_provider", "supabase_private"),
            storageBucketKey = bucketKey,
            storageBucket = bucket,
            storagePath = bucketKey,
            currentReleaseId = obj.optString("current_release_id", "")
        )
    }
}
