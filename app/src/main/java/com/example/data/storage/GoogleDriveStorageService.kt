package com.example.data.storage

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.util.Log
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.Scope
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

sealed class DriveAuthOutcome {
    data class Authorized(
        val accessToken: String,
        val ownerEmail: String
    ) : DriveAuthOutcome()

    data class NeedsConsent(
        val intentSender: IntentSender,
        val hintMessage: String = "Approve Google Drive permission so MoonAsk Store can host your APK in your Google account storage."
    ) : DriveAuthOutcome()

    data class Failed(val message: String) : DriveAuthOutcome()
}

data class DriveConnectionStatus(
    val isConnected: Boolean = false,
    val ownerEmail: String = "",
    val lastUpdatedMs: Long = 0L
)

data class DriveUploadResult(
    val success: Boolean,
    val fileId: String = "",
    val directDownloadUrl: String = "",
    val webViewUrl: String = "",
    val ownerEmail: String = "",
    val fileSizeBytes: Long = 0L,
    val errorMessage: String? = null,
    val needsConsent: Boolean = false,
    val consentIntentSender: IntentSender? = null
)

data class DriveConnectionProbe(
    val connection: HttpURLConnection,
    val effectiveUrl: String,
    val httpCode: Int,
    val contentType: String,
    val contentLength: Long
)

/**
 * Manages APK & store asset uploads into the signed-in user's own Google Drive
 * using OAuth scope `https://www.googleapis.com/auth/drive.file`, plus public
 * read permissions and cross-device virus-scan interstitial resolution when
 * downloading APKs from Google Drive links.
 */
object GoogleDriveStorageService {

    private const val TAG = "GoogleDriveStorage"
    const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val APK_FOLDER_NAME = "MoonAsk Store APKs"
    const val ASSETS_FOLDER_NAME = "MoonAsk Store Assets"
    private const val CHUNK_SIZE_BYTES = 2 * 1024 * 1024 // 2 MiB (multiple of 256 KiB required by Drive)

    private val driveHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    private val _connectionStatus = MutableStateFlow(DriveConnectionStatus())
    val connectionStatus: StateFlow<DriveConnectionStatus> = _connectionStatus.asStateFlow()

    @Volatile
    private var cachedAccessToken: String? = null

    @Volatile
    private var cachedTokenObtainedAtMs: Long = 0L

    @Volatile
    private var cachedOwnerEmail: String = ""

    @Volatile
    private var cachedFolderIds: MutableMap<String, String> = mutableMapOf()

    fun isConnected(): Boolean =
        !cachedAccessToken.isNullOrBlank() &&
            (System.currentTimeMillis() - cachedTokenObtainedAtMs) < 45 * 60 * 1000L

    fun currentOwnerEmail(context: Context? = null): String {
        if (cachedOwnerEmail.isNotBlank()) return cachedOwnerEmail
        val firebaseEmail = runCatching { FirebaseAuth.getInstance().currentUser?.email.orEmpty().trim() }.getOrDefault("")
        if (firebaseEmail.isNotBlank()) return firebaseEmail
        if (context != null) {
            val gAccountEmail = runCatching { GoogleSignIn.getLastSignedInAccount(context)?.email.orEmpty().trim() }.getOrDefault("")
            if (gAccountEmail.isNotBlank()) return gAccountEmail
        }
        return ""
    }

    fun clearCachedToken(context: Context? = null) {
        val oldToken = cachedAccessToken
        cachedAccessToken = null
        cachedTokenObtainedAtMs = 0L
        _connectionStatus.value = DriveConnectionStatus(
            isConnected = false,
            ownerEmail = cachedOwnerEmail,
            lastUpdatedMs = System.currentTimeMillis()
        )
        if (!oldToken.isNullOrBlank() && context != null) {
            runCatching { GoogleAuthUtil.clearToken(context.applicationContext, oldToken) }
        }
    }

    private suspend fun <T> awaitGmsTask(task: com.google.android.gms.tasks.Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }.addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }
        }

    /**
     * Checks/requests `https://www.googleapis.com/auth/drive.file` authorization
     * via Jetpack / Play Services `AuthorizationClient`. Returns [DriveAuthOutcome.NeedsConsent]
     * with an [IntentSender] when Google requires explicit interactive user consent.
     */
    suspend fun authorizeDrive(
        context: Context,
        preferredEmail: String = ""
    ): DriveAuthOutcome = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val existingToken = cachedAccessToken
        if (!existingToken.isNullOrBlank() &&
            (System.currentTimeMillis() - cachedTokenObtainedAtMs) < 40 * 60 * 1000L
        ) {
            val email = cachedOwnerEmail.ifBlank { fetchDriveOwnerEmail(existingToken, appContext) }
            if (email.isNotBlank()) cachedOwnerEmail = email
            _connectionStatus.value = DriveConnectionStatus(true, email, System.currentTimeMillis())
            return@withContext DriveAuthOutcome.Authorized(existingToken, email)
        }

        val resolvedEmail = preferredEmail.trim().ifBlank { currentOwnerEmail(appContext) }

        // 1. Primary path: Google Identity Services AuthorizationClient
        val authResult = runCatching {
            val builder = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            if (resolvedEmail.contains("@gmail.com", ignoreCase = true) ||
                resolvedEmail.contains("@googlemail.com", ignoreCase = true)
            ) {
                builder.setAccount(Account(resolvedEmail, "com.google"))
            }
            val client = Identity.getAuthorizationClient(appContext)
            awaitGmsTask(client.authorize(builder.build()))
        }

        val resultObj = authResult.getOrNull()
        if (resultObj != null) {
            val token = resultObj.accessToken
            if (!resultObj.hasResolution() && !token.isNullOrBlank()) {
                val ownerEmail = fetchDriveOwnerEmail(token, appContext).ifBlank { resolvedEmail }
                storeAuthorizedToken(token, ownerEmail)
                return@withContext DriveAuthOutcome.Authorized(token, ownerEmail)
            }
            val pendingIntent = resultObj.pendingIntent
            if (resultObj.hasResolution() && pendingIntent != null) {
                return@withContext DriveAuthOutcome.NeedsConsent(pendingIntent.intentSender)
            }
        }

        // 2. Fallback: silent GoogleAuthUtil token if a Google account is already signed in
        if (resolvedEmail.isNotBlank()) {
            try {
                val token = GoogleAuthUtil.getToken(
                    appContext,
                    Account(resolvedEmail, "com.google"),
                    "oauth2:$DRIVE_FILE_SCOPE"
                )
                if (token.isNotBlank()) {
                    val ownerEmail = fetchDriveOwnerEmail(token, appContext).ifBlank { resolvedEmail }
                    storeAuthorizedToken(token, ownerEmail)
                    return@withContext DriveAuthOutcome.Authorized(token, ownerEmail)
                }
            } catch (recoverable: UserRecoverableAuthException) {
                val recoveryIntent = recoverable.intent
                if (recoveryIntent != null) {
                    val sender = android.app.PendingIntent.getActivity(
                        appContext,
                        4102,
                        recoveryIntent,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                    ).intentSender
                    return@withContext DriveAuthOutcome.NeedsConsent(sender)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "GoogleAuthUtil fallback failed: ${t.message}")
            }
        }

        val errMsg = authResult.exceptionOrNull()?.message
            ?: "Google Drive authorization is unavailable on this device. Ensure Google Play Services is active or paste a direct HTTPS APK URL."
        DriveAuthOutcome.Failed(errMsg)
    }

    /**
     * Completes authorization after `ActivityResultContracts.StartIntentSenderForResult`
     * returns `Activity.RESULT_OK` from the Google Drive consent UI.
     */
    suspend fun handleAuthorizationIntentResult(
        context: Context,
        resultCode: Int,
        data: Intent?
    ): DriveAuthOutcome = withContext(Dispatchers.IO) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return@withContext DriveAuthOutcome.Failed("Google Drive permission was cancelled.")
        }
        val appContext = context.applicationContext
        val parsed: AuthorizationResult? = runCatching {
            Identity.getAuthorizationClient(appContext).getAuthorizationResultFromIntent(data)
        }.getOrNull()

        val token = parsed?.accessToken
        if (!token.isNullOrBlank()) {
            val ownerEmail = fetchDriveOwnerEmail(token, appContext).ifBlank { currentOwnerEmail(appContext) }
            storeAuthorizedToken(token, ownerEmail)
            return@withContext DriveAuthOutcome.Authorized(token, ownerEmail)
        }
        DriveAuthOutcome.Failed("Google Drive did not return an access token. Please try again.")
    }

    private fun storeAuthorizedToken(token: String, ownerEmail: String) {
        cachedAccessToken = token
        cachedTokenObtainedAtMs = System.currentTimeMillis()
        if (ownerEmail.isNotBlank()) {
            cachedOwnerEmail = ownerEmail
        }
        _connectionStatus.value = DriveConnectionStatus(
            isConnected = true,
            ownerEmail = cachedOwnerEmail,
            lastUpdatedMs = cachedTokenObtainedAtMs
        )
    }

    private fun fetchDriveOwnerEmail(accessToken: String, context: Context): String {
        runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName)")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()
            driveHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val userObj = JSONObject(body).optJSONObject("user")
                    val email = userObj?.optString("emailAddress").orEmpty().trim()
                    if (email.isNotBlank()) return email
                }
            }
        }
        return currentOwnerEmail(context)
    }

    /**
     * Finds or creates a folder in the user's Google Drive (`MoonAsk Store APKs` / `MoonAsk Store Assets`).
     */
    private fun ensureFolder(accessToken: String, folderName: String): String {
        cachedFolderIds[folderName]?.takeIf { it.isNotBlank() }?.let { return it }

        val escapedName = folderName.replace("'", "\\'")
        val query = URLEncoder.encode(
            "name='$escapedName' and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)&pageSize=5")
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        driveHttpClient.newCall(searchReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val json = JSONObject(resp.body?.string().orEmpty())
                val files = json.optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val existingId = files.getJSONObject(0).optString("id")
                    if (existingId.isNotBlank()) {
                        cachedFolderIds[folderName] = existingId
                        return existingId
                    }
                }
            } else if (resp.code == 401) {
                throw SecurityException("DRIVE_UNAUTHORIZED")
            }
        }

        val payload = JSONObject()
            .put("name", folderName)
            .put("mimeType", "application/vnd.google-apps.folder")
            .toString()
        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        driveHttpClient.newCall(createReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (resp.code == 401) throw SecurityException("DRIVE_UNAUTHORIZED")
            if (!resp.isSuccessful) {
                throw IllegalStateException("Failed to create Google Drive folder '$folderName' (HTTP ${resp.code}): $bodyStr")
            }
            val id = JSONObject(bodyStr).optString("id")
            if (id.isNotBlank()) {
                cachedFolderIds[folderName] = id
            }
            return id
        }
    }

    /**
     * Grants `anyone` (`role = "reader"`) permission on a Drive file so all MoonAsk Store users
     * on other Android devices can download and install the APK without needing the uploader's credentials.
     */
    private fun makeFilePubliclyReadable(accessToken: String, fileId: String): Boolean {
        val bodyJson = JSONObject()
            .put("role", "reader")
            .put("type", "anyone")
            .toString()
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId/permissions")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return runCatching {
            driveHttpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful || resp.code == 200 || resp.code == 201
            }
        }.getOrDefault(false)
    }

    /**
     * Uploads an APK file from local staging storage into the signed-in user's Google Drive
     * using Drive REST v3 resumable chunked upload, sets public-read sharing for Store users,
     * and returns the canonical direct download URL.
     */
    suspend fun uploadApkToUserDrive(
        context: Context,
        sourceFile: File,
        uploadFileName: String,
        packageName: String,
        versionCode: Int,
        uploadController: ResumableUploadController? = null,
        onProgress: (uploadedBytes: Long, totalBytes: Long, statusText: String) -> Unit
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            return@withContext DriveUploadResult(
                success = false,
                errorMessage = "Local APK file is missing or empty."
            )
        }

        val totalBytes = sourceFile.length()
        val auth = authorizeDrive(context)
        val (accessToken, ownerEmail) = when (auth) {
            is DriveAuthOutcome.Authorized -> auth.accessToken to auth.ownerEmail
            is DriveAuthOutcome.NeedsConsent -> {
                return@withContext DriveUploadResult(
                    success = false,
                    needsConsent = true,
                    consentIntentSender = auth.intentSender,
                    errorMessage = auth.hintMessage
                )
            }
            is DriveAuthOutcome.Failed -> {
                return@withContext DriveUploadResult(
                    success = false,
                    errorMessage = auth.message
                )
            }
        }

        try {
            onProgress(0L, totalBytes, "Preparing Google Drive folder ($ownerEmail)...")
            val folderId = ensureFolder(accessToken, APK_FOLDER_NAME)

            val metadata = JSONObject().apply {
                put("name", uploadFileName)
                put("mimeType", "application/vnd.android.package-archive")
                put("description", "MoonAsk Store APK | $packageName | vCode $versionCode")
                if (folderId.isNotBlank()) {
                    put("parents", JSONArray().put(folderId))
                }
            }.toString()

            val initReq = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,name,size,webContentLink")
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("X-Upload-Content-Type", "application/vnd.android.package-archive")
                .addHeader("X-Upload-Content-Length", totalBytes.toString())
                .post(metadata.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val sessionUri = driveHttpClient.newCall(initReq).execute().use { resp ->
                if (resp.code == 401) {
                    clearCachedToken(context)
                    throw SecurityException("Google Drive authorization expired. Please reconnect Drive and retry.")
                }
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw IllegalStateException("Google Drive upload init failed (HTTP ${resp.code}): $err")
                }
                resp.header("Location")
                    ?: throw IllegalStateException("Google Drive did not return a resumable upload session URI.")
            }

            var uploadedBytes = 0L
            var createdFileId = ""
            val chunkBuffer = ByteArray(CHUNK_SIZE_BYTES)
            val startTimeMs = System.currentTimeMillis()

            sourceFile.inputStream().buffered().use { input ->
                while (uploadedBytes < totalBytes) {
                    while (uploadController?.isPaused() == true) {
                        if (uploadController.isCancelled()) {
                            return@withContext DriveUploadResult(success = false, errorMessage = "Upload cancelled by developer.")
                        }
                        onProgress(uploadedBytes, totalBytes, "Upload paused (${(uploadedBytes * 100 / totalBytes)}%)")
                        kotlinx.coroutines.delay(250)
                    }
                    if (uploadController?.isCancelled() == true) {
                        return@withContext DriveUploadResult(success = false, errorMessage = "Upload cancelled by developer.")
                    }

                    var filled = 0
                    while (filled < CHUNK_SIZE_BYTES && (uploadedBytes + filled) < totalBytes) {
                        val read = input.read(chunkBuffer, filled, CHUNK_SIZE_BYTES - filled)
                        if (read <= 0) break
                        filled += read
                    }
                    if (filled <= 0) break

                    val rangeStart = uploadedBytes
                    val rangeEnd = uploadedBytes + filled - 1L
                    val chunkBody = object : okhttp3.RequestBody() {
                        override fun contentType() = "application/vnd.android.package-archive".toMediaType()
                        override fun contentLength(): Long = filled.toLong()
                        override fun writeTo(sink: BufferedSink) {
                            sink.write(chunkBuffer, 0, filled)
                        }
                    }

                    val chunkReq = Request.Builder()
                        .url(sessionUri)
                        .addHeader("Content-Range", "bytes $rangeStart-$rangeEnd/$totalBytes")
                        .put(chunkBody)
                        .build()

                    driveHttpClient.newCall(chunkReq).execute().use { resp ->
                        if (resp.code == 308) {
                            uploadedBytes = rangeEnd + 1L
                            val elapsedSec = ((System.currentTimeMillis() - startTimeMs).coerceAtLeast(1L)) / 1000.0
                            val mbPerSec = (uploadedBytes / (1024.0 * 1024.0)) / elapsedSec.coerceAtLeast(0.1)
                            onProgress(
                                uploadedBytes,
                                totalBytes,
                                "Uploading to Google Drive (${(uploadedBytes * 100 / totalBytes)}% • ${String.format(java.util.Locale.US, "%.1f", mbPerSec)} MB/s)..."
                            )
                        } else if (resp.isSuccessful) {
                            uploadedBytes = rangeEnd + 1L
                            val bodyStr = resp.body?.string().orEmpty()
                            createdFileId = runCatching { JSONObject(bodyStr).optString("id") }.getOrDefault("")
                        } else {
                            val errBody = resp.body?.string().orEmpty()
                            throw IllegalStateException("Google Drive chunk failed (HTTP ${resp.code}): $errBody")
                        }
                    }
                }
            }

            if (createdFileId.isBlank()) {
                return@withContext DriveUploadResult(
                    success = false,
                    errorMessage = "Google Drive upload completed without a valid file ID."
                )
            }

            onProgress(totalBytes, totalBytes, "Sharing APK link for MoonAsk Store users...")
            val shared = makeFilePubliclyReadable(accessToken, createdFileId)
            if (!shared) {
                Log.w(TAG, "Public reader permission call did not succeed for $createdFileId")
            }

            val directUrl = buildDirectDownloadUrl(createdFileId)
            val webViewUrl = "https://drive.google.com/file/d/$createdFileId/view?usp=sharing"
            onProgress(totalBytes, totalBytes, "APK hosted in Google Drive ($ownerEmail)!")

            DriveUploadResult(
                success = true,
                fileId = createdFileId,
                directDownloadUrl = directUrl,
                webViewUrl = webViewUrl,
                ownerEmail = ownerEmail,
                fileSizeBytes = totalBytes
            )
        } catch (t: Throwable) {
            Log.e(TAG, "uploadApkToUserDrive failed: ${t.message}", t)
            DriveUploadResult(
                success = false,
                errorMessage = t.message ?: "Google Drive APK upload failed."
            )
        }
    }

    /**
     * Uploads smaller public store assets (app icons & screenshots) into the user's
     * Google Drive so other users see images across all devices.
     */
    suspend fun uploadPublicAssetBytes(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) {
            return@withContext DriveUploadResult(success = false, errorMessage = "Empty asset bytes.")
        }
        val auth = authorizeDrive(context)
        val (accessToken, ownerEmail) = when (auth) {
            is DriveAuthOutcome.Authorized -> auth.accessToken to auth.ownerEmail
            is DriveAuthOutcome.NeedsConsent -> {
                return@withContext DriveUploadResult(
                    success = false,
                    needsConsent = true,
                    consentIntentSender = auth.intentSender,
                    errorMessage = auth.hintMessage
                )
            }
            is DriveAuthOutcome.Failed -> {
                return@withContext DriveUploadResult(success = false, errorMessage = auth.message)
            }
        }

        try {
            val folderId = ensureFolder(accessToken, ASSETS_FOLDER_NAME)
            val metadata = JSONObject().apply {
                put("name", fileName)
                put("mimeType", mimeType)
                if (folderId.isNotBlank()) put("parents", JSONArray().put(folderId))
            }.toString()

            val boundary = "moonask_drive_${System.currentTimeMillis()}"
            val multipartPrefix = (
                "--$boundary\r\n" +
                    "Content-Type: application/json; charset=UTF-8\r\n\r\n" +
                    metadata + "\r\n" +
                    "--$boundary\r\n" +
                    "Content-Type: $mimeType\r\n\r\n"
                ).toByteArray(Charsets.UTF_8)
            val multipartSuffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

            val requestBody = object : okhttp3.RequestBody() {
                override fun contentType() = "multipart/related; boundary=$boundary".toMediaType()
                override fun contentLength() = (multipartPrefix.size + bytes.size + multipartSuffix.size).toLong()
                override fun writeTo(sink: BufferedSink) {
                    sink.write(multipartPrefix)
                    sink.write(bytes)
                    sink.write(multipartSuffix)
                }
            }

            val req = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name")
                .addHeader("Authorization", "Bearer $accessToken")
                .post(requestBody)
                .build()

            val fileId = driveHttpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) clearCachedToken(context)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Drive asset upload failed (HTTP ${resp.code}): $body")
                }
                JSONObject(body).optString("id")
            }
            if (fileId.isBlank()) {
                return@withContext DriveUploadResult(success = false, errorMessage = "Missing Drive file ID.")
            }
            makeFilePubliclyReadable(accessToken, fileId)
            DriveUploadResult(
                success = true,
                fileId = fileId,
                directDownloadUrl = buildDirectDownloadUrl(fileId),
                webViewUrl = "https://drive.google.com/uc?export=view&id=$fileId",
                ownerEmail = ownerEmail,
                fileSizeBytes = bytes.size.toLong()
            )
        } catch (t: Throwable) {
            Log.w(TAG, "uploadPublicAssetBytes failed: ${t.message}")
            DriveUploadResult(success = false, errorMessage = t.message)
        }
    }

    // =========================================================================
    // GOOGLE DRIVE URL NORMALIZATION & INTERSTITIAL DOWNLOAD RESOLUTION
    // =========================================================================

    fun isGoogleDriveUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        return lower.contains("drive.google.com") || lower.contains("drive.usercontent.google.com")
    }

    fun extractGoogleDriveFileId(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || !isGoogleDriveUrl(trimmed)) return null

        val patterns = listOf(
            Regex("""/file/d/([A-Za-z0-9_-]{10,})"""),
            Regex("""[?&]id=([A-Za-z0-9_-]{10,})"""),
            Regex("""/d/([A-Za-z0-9_-]{10,})""")
        )
        for (regex in patterns) {
            val match = regex.find(trimmed)
            val id = match?.groupValues?.getOrNull(1)?.trim()
            if (!id.isNullOrBlank()) return id
        }
        return null
    }

    fun buildDirectDownloadUrl(fileId: String): String =
        "https://drive.usercontent.google.com/download?id=${URLEncoder.encode(fileId, "UTF-8")}&export=download&confirm=t"

    fun normalizeDriveDownloadUrl(rawUrl: String): String {
        val fileId = extractGoogleDriveFileId(rawUrl) ?: return rawUrl.trim()
        return buildDirectDownloadUrl(fileId)
    }

    /**
     * Parses Google Drive's large-file virus-scan confirmation HTML page (`<form id="download-form" ...>`)
     * into a ready-to-fetch confirmation URL containing `id`, `export`, `confirm`, `uuid`, etc.
     */
    fun extractDriveVirusScanFormUrl(html: String, fallbackFileId: String? = null): String? {
        if (html.isBlank()) return null
        val actionMatch = Regex(
            """<form[^>]*id=["']download-form["'][^>]*action=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html) ?: Regex(
            """action=["'](https://drive\.usercontent\.google\.com/download[^"']*)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)

        val actionUrl = actionMatch?.groupValues?.getOrNull(1)
            ?.replace("&amp;", "&")
            ?.trim()
            ?: fallbackFileId?.let { "https://drive.usercontent.google.com/download" }
            ?: return null

        val hiddenInputs = linkedMapOf<String, String>()
        val inputTagRegex = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
        val nameRegex = Regex("""name=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val valueRegex = Regex("""value=["']([^"']*)["']""", RegexOption.IGNORE_CASE)

        for (tag in inputTagRegex.findAll(html)) {
            val tagStr = tag.value
            val name = nameRegex.find(tagStr)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val value = valueRegex.find(tagStr)?.groupValues?.getOrNull(1)?.replace("&amp;", "&").orEmpty()
            if (name.isNotBlank()) {
                hiddenInputs[name] = value
            }
        }
        if (hiddenInputs.isEmpty() && !fallbackFileId.isNullOrBlank()) {
            hiddenInputs["id"] = fallbackFileId
            hiddenInputs["export"] = "download"
            hiddenInputs["confirm"] = "t"
        }
        if (hiddenInputs.isEmpty()) return null

        val query = hiddenInputs.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val separator = if (actionUrl.contains("?")) "&" else "?"
        return "$actionUrl$separator$query"
    }

    /**
     * Opens an [HttpURLConnection] with cookie retention, manual redirect handling, and
     * automatic Google Drive large-file virus-scan HTML interstitial confirmation.
     */
    fun openResilientApkConnection(
        rawUrl: String,
        rangeHeader: String? = null,
        maxRedirects: Int = 8
    ): DriveConnectionProbe {
        var currentUrl = normalizeDriveDownloadUrl(rawUrl)
        val fileId = extractGoogleDriveFileId(rawUrl)
        val cookies = linkedMapOf<String, String>()
        var attempts = 0

        while (attempts <= maxRedirects) {
            attempts++
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "MoonAskStore/1.0 (Android; PackageInstaller)")
                if (!rangeHeader.isNullOrBlank()) {
                    setRequestProperty("Range", rangeHeader)
                }
                if (cookies.isNotEmpty()) {
                    setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                }
            }

            val code = conn.responseCode
            // Collect Set-Cookie headers across redirects
            conn.headerFields?.forEach { (key, values) ->
                if (key.equals("Set-Cookie", ignoreCase = true)) {
                    values?.forEach { rawCookie ->
                        val pair = rawCookie.substringBefore(';').trim()
                        val eqIdx = pair.indexOf('=')
                        if (eqIdx > 0) {
                            cookies[pair.substring(0, eqIdx).trim()] = pair.substring(eqIdx + 1).trim()
                        }
                    }
                }
            }

            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location").orEmpty().trim()
                conn.disconnect()
                if (location.isBlank()) {
                    return DriveConnectionProbe(conn, currentUrl, code, "", -1L)
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                continue
            }

            val contentType = conn.contentType.orEmpty()
            val isHtml = contentType.contains("text/html", ignoreCase = true)
            if (isHtml && (isGoogleDriveUrl(currentUrl) || fileId != null)) {
                val html = runCatching {
                    readSmallBody(conn.inputStream, 128 * 1024)
                }.getOrDefault("")
                conn.disconnect()

                val confirmedUrl = extractDriveVirusScanFormUrl(html, fileId)
                if (!confirmedUrl.isNullOrBlank() && confirmedUrl != currentUrl) {
                    currentUrl = confirmedUrl
                    continue
                }
                throw IllegalStateException("Google Drive returned HTML instead of an APK. Ensure the file is shared with 'Anyone with the link'.")
            }

            val length = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: conn.contentLengthLong
            return DriveConnectionProbe(
                connection = conn,
                effectiveUrl = currentUrl,
                httpCode = code,
                contentType = contentType,
                contentLength = length
            )
        }
        throw IllegalStateException("Too many redirects while resolving APK download URL.")
    }

    private fun readSmallBody(stream: InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        return stream.use { input ->
            val buf = ByteArray(4096)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            out.toString(Charsets.UTF_8.name())
        }
    }
}
