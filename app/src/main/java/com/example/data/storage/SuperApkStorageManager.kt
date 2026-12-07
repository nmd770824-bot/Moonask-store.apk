package com.example.data.storage

import android.content.Context
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

enum class ApkValidationError {
    NONE,
    FILE_NOT_READABLE,
    NOT_AN_APK_ARCHIVE,
    CORRUPTED_ZIP,
    MISSING_MANIFEST,
    MISSING_PACKAGE_NAME,
    SPLIT_APK_NOT_SUPPORTED,
    UNSIGNED_APK,
    INVALID_SIGNATURE,
    INCOMPATIBLE_SDK,
    INCOMPATIBLE_ABI,
    PACKAGE_MISMATCH,
    VERSION_MISMATCH,
    SIGNATURE_CONFLICT,
    SHA256_MISMATCH
}

data class ApkValidationResult(
    val isValid: Boolean,
    val reason: String = "",
    val errorCategory: ApkValidationError = if (isValid) ApkValidationError.NONE else ApkValidationError.CORRUPTED_ZIP,
    val appLabel: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Int = 0,
    val minSdkVersion: Int = 0,
    val targetSdkVersion: Int = 0,
    val signingSchemes: List<String> = emptyList(),
    val signingCertSha256: String = "",
    val signingCertSubject: String = "",
    val fileSizeBytes: Long = 0L,
    val supportedArchitectures: List<String> = emptyList(),
    val isSplitApkBundle: Boolean = false,
    val splitApkWarning: String = "",
    val sha256: String = "",
    val sourcePath: String = ""
)

enum class ApkUploadStatus {
    IDLE,
    PREPARING,
    VALIDATING,
    UPLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class ApkUploadSessionState(
    val status: ApkUploadStatus = ApkUploadStatus.IDLE,
    val fileName: String = "",
    val fileSizeBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val storagePath: String = "",
    val downloadUrl: String = "",
    val errorMessage: String? = null
)

class ResumableUploadController {
    private val _state = MutableStateFlow(ApkUploadSessionState())
    val state: StateFlow<ApkUploadSessionState> = _state.asStateFlow()

    @Volatile
    private var activeCancelAction: (() -> Unit)? = null

    @Volatile
    private var isPausedFlag: Boolean = false

    @Volatile
    private var isCancelledFlag: Boolean = false

    internal fun attachCancelAction(cancelAction: (() -> Unit)?) {
        activeCancelAction = cancelAction
    }

    internal fun updateState(transform: (ApkUploadSessionState) -> ApkUploadSessionState) {
        _state.value = transform(_state.value)
    }

    fun isPaused(): Boolean = isPausedFlag
    fun isCancelled(): Boolean = isCancelledFlag

    fun reset() {
        activeCancelAction = null
        isPausedFlag = false
        isCancelledFlag = false
        _state.value = ApkUploadSessionState()
    }

    fun pause(): Boolean {
        isPausedFlag = true
        _state.value = _state.value.copy(
            status = ApkUploadStatus.PAUSED,
            speedBytesPerSec = 0L
        )
        return true
    }

    fun resume(): Boolean {
        isPausedFlag = false
        _state.value = _state.value.copy(
            status = ApkUploadStatus.UPLOADING,
            errorMessage = null
        )
        return true
    }

    fun cancel(): Boolean {
        isCancelledFlag = true
        isPausedFlag = false
        runCatching { activeCancelAction?.invoke() }
        _state.value = _state.value.copy(
            status = ApkUploadStatus.CANCELLED,
            speedBytesPerSec = 0L,
            errorMessage = "Upload cancelled. Your selected APK and form details are preserved."
        )
        return true
    }
}

class InsufficientStorageException(
    val requiredBytes: Long,
    val availableBytes: Long,
    message: String
) : java.io.IOException(message)

data class SuperBaseUploadResult(
    val bucketKey: String,
    val publicUrl: String,
    val cdnMirrorUrl: String,
    val sha256Checksum: String,
    val sizeBytes: Long,
    val sizeMb: Float,
    val storageProvider: String = "MoonAsk Cloud Vault",
    val localCachedPath: String,
    val storageBucket: String = "moonask-vault",
    val storagePath: String = "",
    val isUploadedToCloud: Boolean = false,
    val uploadError: String = "",
    val storageType: String = "MOONASK_VAULT",
    val isChunked: Boolean = false,
    val numChunks: Int = 0,
    val chunksCol: String = "",
    val driveFileId: String = "",
    val driveOwnerEmail: String = "",
    val requiresDriveAuth: Boolean = false,
    val driveConsentIntentSender: android.content.IntentSender? = null
)

data class StoreSelfUpdateUploadResult(
    val status: com.example.data.model.SelfUpdateStatus,
    val packageName: String = "com.moonask.store",
    val versionName: String = "",
    val versionCode: Int = 0,
    val apkFileName: String = "MoonAsk_Store.apk",
    val apkFileSize: Long = 0L,
    val apkStoragePath: String = "",
    val apkDownloadUrl: String = "",
    val apkSha256: String = "",
    val signingCertificateSha256: String = "",
    val localVerifiedPath: String = "",
    val isVerifiedInCloud: Boolean = false,
    val errorMessage: String = ""
)

data class SuperBaseVaultStats(
    val totalApksStored: Int,
    val totalSizeMb: Float,
    val vaultDirectory: String,
    val isOnline: Boolean = true,
    val providerName: String = "MoonAsk Cloud Vault & Local Cache"
)

data class ApkVerificationSnapshot(
    val isVerified: Boolean,
    val statusLabel: String,
    val actualSha256: String = "",
    val expectedSha256: String = "",
    val vaultFilePath: String = "",
    val reason: String = ""
)

enum class ApkReachabilityStatus {
    OK,
    MISSING,
    PERMISSION_DENIED,
    INVALID_CONTENT,
    NETWORK,
    UNCONFIGURED
}

data class ApkReachabilityResult(
    val isReachable: Boolean,
    val status: ApkReachabilityStatus,
    val resolvedUrl: String = "",
    val httpCode: Int = 0,
    val contentLength: Long = -1L,
    val message: String = ""
)

/**
 * MoonAsk Cloud Storage & Verified APK Distribution Engine.
 * Handles:
 * - Resumable Supabase / Local Vault APK, icon, and screenshot uploads with Pause / Resume / Cancel / Retry.
 * - Pre-upload & pre-install validation (ZIP/APK format, manifest metadata, v1/v2/v3/v4 signing, SHA-256).
 * - Pre-download disk space checks, resumable HTTP Range downloads, speed tracking, and active cancellation.
 */
class SuperApkStorageManager(private val context: Context) {

    private val TAG = "SuperApkStorage"

    companion object {
        const val DEFAULT_VAULT_BUCKET = "moonask-vault"
        const val MAX_APK_UPLOAD_BYTES = Long.MAX_VALUE
        private val activeDownloadCancels = ConcurrentHashMap<String, () -> Unit>()

        fun sanitizeStorageSegment(raw: String, fallback: String): String {
            return raw.trim()
                .replace(Regex("\\s+"), "_")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .trim('_')
                .ifBlank { fallback }
        }

        fun buildCanonicalApkPath(appId: String, releaseId: String, fileName: String): String {
            val safeApp = sanitizeStorageSegment(appId, "app_upload")
            val safeRel = sanitizeStorageSegment(releaseId, "rel_v1")
            val baseName = sanitizeStorageSegment(fileName, "application.apk")
            val ensuredApkName = if (baseName.endsWith(".apk", ignoreCase = true)) baseName else "$baseName.apk"
            return "apks/$safeApp/$safeRel/$ensuredApkName"
        }

        fun buildReleaseApkPath(appId: String, versionCode: Int, fileName: String = "app.apk"): String {
            val safeApp = sanitizeStorageSegment(appId, "app_upload")
            val safeVer = versionCode.coerceAtLeast(1)
            val baseName = sanitizeStorageSegment(fileName, "app.apk")
            val ensuredApkName = if (baseName.endsWith(".apk", ignoreCase = true)) baseName else "$baseName.apk"
            return "apps/$safeApp/releases/$safeVer/$ensuredApkName"
        }

        fun buildPendingApkPath(developerUid: String, appId: String, releaseId: String): String {
            val safeUid = sanitizeStorageSegment(developerUid, "dev_unknown")
            val safeApp = sanitizeStorageSegment(appId, "app_pending")
            val safeRel = sanitizeStorageSegment(releaseId, "rel_v1")
            return "apk-pending/$safeUid/$safeApp/$safeRel.apk"
        }

        fun buildPublishedApkPath(appId: String, releaseId: String): String {
            val safeApp = sanitizeStorageSegment(appId, "app_published")
            val safeRel = sanitizeStorageSegment(releaseId, "rel_v1")
            return "apk-published/$safeApp/$safeRel.apk"
        }

        fun buildAppIconPath(appId: String): String {
            val safeApp = sanitizeStorageSegment(appId, "app_icon")
            return "app-icons/$safeApp/icon.png"
        }

        fun buildCanonicalAppIconPath(appId: String): String {
            val safeApp = sanitizeStorageSegment(appId, "app_icon")
            return "apps/$safeApp/icons/icon.png"
        }

        fun buildAppScreenshotPath(appId: String, imageId: String): String {
            val safeApp = sanitizeStorageSegment(appId, "app_shot")
            val safeImg = sanitizeStorageSegment(imageId, "shot_1")
            return "app-screenshots/$safeApp/$safeImg.jpg"
        }

        fun buildCanonicalAppScreenshotPath(appId: String, imageId: String): String {
            val safeApp = sanitizeStorageSegment(appId, "app_shot")
            val safeImg = sanitizeStorageSegment(imageId, "shot_1")
            return "apps/$safeApp/screenshots/$safeImg.jpg"
        }

        fun buildStoreSelfUpdatePath(versionCode: Int, fileName: String = "MoonAsk_Store.apk"): String {
            val safeFile = if (fileName.isBlank() || fileName.equals("MoonAsk Store.apk", ignoreCase = true)) {
                "MoonAsk_Store.apk"
            } else {
                fileName.trim().replace(Regex("\\s+"), "_").replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .ifBlank { "MoonAsk_Store.apk" }
            }
            return "store-self-updates/$versionCode/$safeFile"
        }

        fun getConfiguredStorageBucket(): String = DEFAULT_VAULT_BUCKET

        fun getCandidateStorageBuckets(): List<String> = listOf(DEFAULT_VAULT_BUCKET)

        fun diagnoseStorageException(error: Throwable, bucket: String, objectPath: String): String {
            return error.localizedMessage ?: "Storage operation failed for '$bucket/$objectPath'."
        }

        fun cancelActiveDownload(appId: String) {
            activeDownloadCancels.remove(appId)?.invoke()
        }
    }

    // Dedicated local secure vault on device
    val vaultDir: File by lazy {
        File(context.filesDir, "superbase_apk_vault").apply {
            if (!exists()) mkdirs()
        }
    }

    @androidx.annotation.VisibleForTesting
    internal var availableBytesOverrideForTest: (() -> Long)? = null

    fun getAvailableStorageBytes(): Long {
        availableBytesOverrideForTest?.let { return it() }
        return try {
            val stat = StatFs(vaultDir.absolutePath)
            val fromBytes = stat.availableBytes
            val fromBlocks = stat.availableBlocksLong * stat.blockSizeLong
            when {
                fromBytes > 0L -> fromBytes
                fromBlocks > 0L -> fromBlocks
                else -> vaultDir.usableSpace
            }
        } catch (_: Throwable) {
            vaultDir.usableSpace
        }
    }

    @Throws(InsufficientStorageException::class)
    fun checkAvailableSpaceForDownload(requiredBytes: Long) {
        if (requiredBytes <= 0L) return
        val available = getAvailableStorageBytes()
        if (available <= 0L) return
        val buffer = (requiredBytes / 5L).coerceAtLeast(15L * 1024L * 1024L)
        if (available < requiredBytes + buffer) {
            val needMb = String.format(java.util.Locale.US, "%.1f MB", (requiredBytes + buffer) / (1024f * 1024f))
            val availMb = String.format(java.util.Locale.US, "%.1f MB", available / (1024f * 1024f))
            throw InsufficientStorageException(
                requiredBytes = requiredBytes + buffer,
                availableBytes = available,
                message = "Insufficient storage space. Need ~$needMb free, only $availMb available."
            )
        }
    }

    /**
     * Ensures the given APK file resides under a root configured in res/xml/file_paths.xml (vaultDir)
     * so FileProvider.getUriForFile() never fails due to an unmapped path.
     */
    fun ensureFileInFileProviderRoot(apkFile: File): File {
        return try {
            val vaultCanonical = vaultDir.canonicalPath
            val fileCanonical = apkFile.canonicalPath
            val cacheCanonical = context.cacheDir.canonicalPath
            val filesCanonical = context.filesDir.canonicalPath
            if (fileCanonical.startsWith(vaultCanonical) ||
                fileCanonical.startsWith(cacheCanonical) ||
                fileCanonical.startsWith(filesCanonical)
            ) {
                apkFile
            } else {
                val safeName = apkFile.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "install_package.apk" }
                val dest = File(vaultDir, "fp_$safeName")
                apkFile.copyTo(dest, overwrite = true)
                dest
            }
        } catch (_: Exception) {
            apkFile
        }
    }

    /**
     * Resolves an Android SAF/Document content:// URI into MoonAsk Store's private APK vault
     * using ContentResolver (never treating content:// as a filesystem File path), logs full URI
     * permission diagnostics via InstallDiagnosticsLogger, and verifies package, version, and SHA-256.
     */
    fun resolveContentUriToVault(
        uriString: String,
        packageName: String,
        versionCode: Int,
        expectedSha256: String,
        appId: String = ""
    ): File? {
        if (uriString.isBlank() || !uriString.startsWith("content://", ignoreCase = true)) {
            return null
        }
        val diagAppId = appId.ifBlank { packageName }
        val report = com.example.data.installer.InstallDiagnosticsLogger.inspectSourceUri(
            context = context,
            uriString = uriString,
            appId = diagAppId
        )
        if (!report.isAccessible) {
            return null
        }

        val uri = android.net.Uri.parse(uriString)
        val tmpCopy = File(vaultDir, "uri_${packageName}_v${versionCode}.tmp.apk")
        val targetFile = File(vaultDir, "${packageName}_v${versionCode}.apk")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpCopy).use { output ->
                    input.copyTo(output)
                }
            } ?: run {
                com.example.data.installer.InstallDiagnosticsLogger.logStep(
                    diagAppId,
                    "URI_COPY",
                    "ContentResolver.openInputStream returned null when copying original APK.",
                    com.example.data.installer.DiagnosticLevel.WARN
                )
                return null
            }

            if (!tmpCopy.exists() || tmpCopy.length() <= 1024L) {
                try { tmpCopy.delete() } catch (_: Exception) {}
                com.example.data.installer.InstallDiagnosticsLogger.logStep(
                    diagAppId,
                    "URI_COPY",
                    "Original URI copy was empty or truncated (${tmpCopy.length()} bytes).",
                    com.example.data.installer.DiagnosticLevel.WARN
                )
                return null
            }

            val normalizedExpectedSha = if (
                expectedSha256.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true)
            ) "" else expectedSha256

            val validation = validateApkArchive(
                file = tmpCopy,
                expectedPackageName = packageName,
                expectedSha256 = normalizedExpectedSha
            )
            if (!validation.isValid) {
                try { tmpCopy.delete() } catch (_: Exception) {}
                com.example.data.installer.InstallDiagnosticsLogger.logStep(
                    diagAppId,
                    "URI_VERIFY",
                    "Original URI APK failed verification (${validation.reason}); falling back to vault storage.",
                    com.example.data.installer.DiagnosticLevel.WARN
                )
                return null
            }
            if (versionCode > 0 && validation.versionCode > 0 && validation.versionCode != versionCode) {
                try { tmpCopy.delete() } catch (_: Exception) {}
                com.example.data.installer.InstallDiagnosticsLogger.logStep(
                    diagAppId,
                    "URI_VERIFY",
                    "Original URI versionCode (${validation.versionCode}) differs from release ($versionCode); falling back to vault storage.",
                    com.example.data.installer.DiagnosticLevel.WARN
                )
                return null
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tmpCopy.renameTo(targetFile)) {
                tmpCopy.copyTo(targetFile, overwrite = true)
                tmpCopy.delete()
            }
            com.example.data.installer.InstallDiagnosticsLogger.logStep(
                diagAppId,
                "URI_VERIFY",
                "Verified original selected content:// APK (${targetFile.length()} bytes, v${validation.versionCode}).",
                com.example.data.installer.DiagnosticLevel.INFO
            )
            targetFile
        } catch (e: Exception) {
            try { tmpCopy.delete() } catch (_: Exception) {}
            com.example.data.installer.InstallDiagnosticsLogger.logStep(
                diagAppId,
                "URI_COPY",
                "Failed reading original content:// URI (${e.javaClass.simpleName}: ${e.message}); falling back to cloud/vault storage.",
                com.example.data.installer.DiagnosticLevel.WARN
            )
            null
        }
    }

    /**
     * Explicit APK uploader for Developer Portal submissions and version updates.
     * Calculates SHA-256 and APK metadata prior to staging in the verified vault / Supabase bucket
     * under `apps/{appId}/releases/{versionCode}/app.apk`.
     */
    suspend fun uploadApkToVault(
        sourceFile: File,
        appId: String,
        versionCode: Int,
        packageName: String,
        developerUid: String = "",
        releaseId: String = "",
        uploadController: ResumableUploadController? = null,
        precomputedSha256: String = "",
        onProgress: (progress: Float, transferredBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): SuperBaseUploadResult {
        val canonicalPath = buildReleaseApkPath(
            appId = appId.ifBlank { "app_${packageName.replace('.', '_')}" },
            versionCode = versionCode.coerceAtLeast(1),
            fileName = "app.apk"
        )
        return uploadApkToSuperBase(
            sourceFile = sourceFile,
            packageName = packageName,
            versionCode = versionCode.coerceAtLeast(1),
            developerUid = developerUid,
            appId = appId,
            releaseId = releaseId,
            targetStoragePath = canonicalPath,
            uploadController = uploadController,
            precomputedSha256 = precomputedSha256,
            onProgress = onProgress
        )
    }

    /**
     * Upload or stage an APK file using Supabase Storage (when configured) and the verified local FileProvider vault,
     * with Pause / Resume / Cancel / Retry support.
     */
    suspend fun uploadApkToSuperBase(
        sourceFile: File,
        packageName: String,
        versionCode: Int,
        developerUid: String = "",
        appId: String = "",
        releaseId: String = "",
        targetStoragePath: String = "",
        uploadController: ResumableUploadController? = null,
        precomputedSha256: String = "",
        onProgress: (progress: Float, transferredBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): SuperBaseUploadResult = withContext(Dispatchers.IO) {
        val totalBytes = sourceFile.length().coerceAtLeast(1L)
        val displayName = sourceFile.name.ifBlank { "${packageName}_v$versionCode.apk" }
        val normalizedPreSha = precomputedSha256.trim().lowercase()
        val shouldHash = normalizedPreSha.length != 64
        val digest = if (shouldHash) MessageDigest.getInstance("SHA-256") else null

        uploadController?.updateState {
            ApkUploadSessionState(
                status = ApkUploadStatus.PREPARING,
                fileName = displayName,
                fileSizeBytes = totalBytes,
                uploadedBytes = 0L,
                progress = 0f,
                speedBytesPerSec = 0L
            )
        }

        val buffer = ByteArray(256 * 1024)
        var transferred = 0L
        val tempDest = File(vaultDir, "upload_staging_${System.currentTimeMillis()}.apk")
        try {
            FileInputStream(sourceFile).use { inputStream ->
                FileOutputStream(tempDest).use { outputStream ->
                    var bytesRead: Int
                    while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                        if (uploadController?.isCancelled() == true) {
                            throw kotlinx.coroutines.CancellationException("Upload cancelled by developer")
                        }
                        digest?.update(buffer, 0, bytesRead)
                        outputStream.write(buffer, 0, bytesRead)
                        transferred += bytesRead
                        val prepProgress = ((transferred.toFloat() / totalBytes) * 0.2f).coerceIn(0f, 0.2f)
                        uploadController?.updateState {
                            it.copy(
                                status = ApkUploadStatus.PREPARING,
                                uploadedBytes = transferred,
                                progress = prepProgress
                            )
                        }
                    }
                    outputStream.flush()
                }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            try { tempDest.delete() } catch (_: Exception) {}
            uploadController?.updateState {
                it.copy(status = ApkUploadStatus.CANCELLED, speedBytesPerSec = 0L)
            }
            throw ce
        } catch (t: Throwable) {
            try { tempDest.delete() } catch (_: Exception) {}
            throw t
        }

        val hashHex = if (shouldHash) {
            digest!!.digest().joinToString("") { "%02x".format(it) }
        } else {
            normalizedPreSha
        }
        val finalFileName = "${packageName}_v${versionCode}_${hashHex.take(12)}.apk"
        val permanentVaultFile = File(vaultDir, finalFileName)

        if (tempDest.exists()) {
            if (permanentVaultFile.exists()) {
                permanentVaultFile.delete()
            }
            if (!tempDest.renameTo(permanentVaultFile)) {
                tempDest.copyTo(permanentVaultFile, overwrite = true)
                tempDest.delete()
            }
        }

        try {
            val simpleName = "${packageName}_v${versionCode}.apk"
            val simpleVaultFile = File(vaultDir, simpleName)
            permanentVaultFile.copyTo(simpleVaultFile, overwrite = true)
        } catch (_: Exception) {}

        val sizeMb = String.format(java.util.Locale.US, "%.2f", totalBytes.toFloat() / (1024f * 1024f)).toFloatOrNull() ?: 1.0f
        val effectiveAppId = appId.ifBlank { "app_${packageName.replace('.', '_')}" }
        val canonicalUploadPath = targetStoragePath.trim().trimStart('/').ifBlank {
            buildReleaseApkPath(effectiveAppId, versionCode, "app.apk")
        }

        var resolvedUrl = ""
        var resolvedBucket = DEFAULT_VAULT_BUCKET
        var resolvedProvider = "MoonAsk Cloud Storage"
        var resolvedStorageType = "LOCAL_VAULT_UNUPLOADED"
        var isUploadedToCloud = false
        var lastError = ""
        var attemptedCloud = false
        var driveFileId = ""
        var driveOwnerEmail = ""
        var requiresDriveAuth = false
        var driveConsentIntentSender: android.content.IntentSender? = null

        val supabaseService = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
        if (supabaseService.isConfigured()) {
            attemptedCloud = true
            uploadController?.updateState {
                it.copy(
                    status = ApkUploadStatus.UPLOADING,
                    storagePath = canonicalUploadPath
                )
            }
            val supabaseResult = supabaseService.uploadApkResumable(
                sourceFile = permanentVaultFile,
                bucket = SupabaseStoreService.BUCKET_APP_APKS,
                objectPath = canonicalUploadPath,
                mimeType = "application/vnd.android.package-archive",
                onProgress = { progress, uploaded, total ->
                    uploadController?.updateState {
                        it.copy(
                            status = if (uploadController.isPaused()) ApkUploadStatus.PAUSED else ApkUploadStatus.UPLOADING,
                            uploadedBytes = uploaded,
                            fileSizeBytes = total,
                            progress = progress.coerceIn(0f, 1f),
                            storagePath = canonicalUploadPath
                        )
                    }
                    CoroutineScope(Dispatchers.Main).launch {
                        onProgress(progress, uploaded, total)
                    }
                }
            )
            if (supabaseResult.isSuccess) {
                val sbUrl = supabaseResult.getOrNull().orEmpty()
                if (sbUrl.startsWith("https://", ignoreCase = true) ||
                    sbUrl.startsWith("http://", ignoreCase = true) ||
                    sbUrl.startsWith("supabase://", ignoreCase = true)
                ) {
                    resolvedUrl = sbUrl
                    resolvedBucket = SupabaseStoreService.BUCKET_APP_APKS
                    resolvedProvider = "Supabase Storage"
                    resolvedStorageType = "SUPABASE_STORAGE"
                    isUploadedToCloud = true
                } else {
                    lastError = "Supabase Storage returned an invalid URL."
                }
            } else {
                val sbErr = supabaseResult.exceptionOrNull()?.localizedMessage.orEmpty()
                if (sbErr.isNotBlank()) lastError = sbErr
                Log.w(TAG, "Supabase APK upload failed: $lastError")
            }
        }

        // Primary User Account Storage: Upload APK into the uploader's own Google Drive
        // (`drive.file` scope) with Anyone-with-link Reader permission so all Store users can install it.
        if (!isUploadedToCloud) {
            attemptedCloud = true
            uploadController?.updateState {
                it.copy(
                    status = ApkUploadStatus.UPLOADING,
                    storagePath = canonicalUploadPath
                )
            }
            val driveRes = GoogleDriveStorageService.uploadApkToUserDrive(
                context = context,
                sourceFile = permanentVaultFile,
                uploadFileName = "${effectiveAppId}_${packageName}_v$versionCode.apk",
                packageName = packageName,
                versionCode = versionCode,
                uploadController = uploadController
            ) { uploaded, total, statusMsg ->
                val progress = if (total > 0L) (uploaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                uploadController?.updateState {
                    it.copy(
                        status = if (uploadController.isPaused()) ApkUploadStatus.PAUSED else ApkUploadStatus.UPLOADING,
                        uploadedBytes = uploaded,
                        fileSizeBytes = total,
                        progress = progress,
                        storagePath = canonicalUploadPath
                    )
                }
                CoroutineScope(Dispatchers.Main).launch {
                    onProgress(progress, uploaded, total)
                }
            }
            if (driveRes.success && driveRes.directDownloadUrl.isNotBlank()) {
                resolvedUrl = driveRes.directDownloadUrl
                resolvedBucket = "google-drive"
                driveFileId = driveRes.fileId
                driveOwnerEmail = driveRes.ownerEmail
                resolvedProvider = if (driveOwnerEmail.isNotBlank()) {
                    "Google Drive ($driveOwnerEmail)"
                } else {
                    "Google Drive"
                }
                resolvedStorageType = "GOOGLE_DRIVE"
                isUploadedToCloud = true
                lastError = ""
            } else {
                requiresDriveAuth = driveRes.needsConsent
                driveConsentIntentSender = driveRes.consentIntentSender
                if (!driveRes.errorMessage.isNullOrBlank()) {
                    lastError = driveRes.errorMessage
                }
            }
        }

        val finalError = if (!isUploadedToCloud) {
            if (!attemptedCloud) {
                "APK verified locally. Connect your Google Drive or paste a direct HTTPS APK URL below and tap Verify URL."
            } else {
                lastError.ifBlank { "Google Drive upload needs permission or retry. Connect Google Drive or paste a direct HTTPS APK URL below." }
            }
        } else ""

        uploadController?.updateState {
            it.copy(
                status = if (isUploadedToCloud) ApkUploadStatus.COMPLETED else ApkUploadStatus.FAILED,
                uploadedBytes = if (isUploadedToCloud) totalBytes else it.uploadedBytes,
                fileSizeBytes = totalBytes,
                progress = if (isUploadedToCloud) 1f else it.progress,
                speedBytesPerSec = 0L,
                storagePath = canonicalUploadPath,
                downloadUrl = resolvedUrl,
                errorMessage = finalError.ifBlank { null }
            )
        }
        if (isUploadedToCloud) {
            CoroutineScope(Dispatchers.Main).launch {
                onProgress(1f, totalBytes, totalBytes)
            }
        }

        Log.i(
            TAG,
            "APK stage result: path=$canonicalUploadPath (SHA-256: $hashHex, Provider: $resolvedProvider, CloudUploaded=$isUploadedToCloud, Size: ${sizeMb}MB)"
        )

        SuperBaseUploadResult(
            bucketKey = canonicalUploadPath,
            publicUrl = resolvedUrl,
            cdnMirrorUrl = resolvedUrl,
            sha256Checksum = hashHex,
            sizeBytes = totalBytes,
            sizeMb = sizeMb,
            storageProvider = resolvedProvider,
            localCachedPath = permanentVaultFile.absolutePath,
            storageBucket = resolvedBucket,
            storagePath = canonicalUploadPath,
            isUploadedToCloud = isUploadedToCloud,
            uploadError = finalError,
            storageType = resolvedStorageType,
            isChunked = false,
            numChunks = 0,
            chunksCol = "",
            driveFileId = driveFileId,
            driveOwnerEmail = driveOwnerEmail,
            requiresDriveAuth = requiresDriveAuth,
            driveConsentIntentSender = driveConsentIntentSender
        )
    }

    /**
     * Stores scaled PNG bytes for an app icon locally and uploads to Supabase Storage or connected Google Drive.
     */
    suspend fun uploadAppIcon(
        iconBytes: ByteArray,
        appId: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        return@withContext try {
            val path = buildCanonicalAppIconPath(appId)
            val iconDir = File(context.filesDir, "app_media/$appId").apply { if (!exists()) mkdirs() }
            val localFile = File(iconDir, "icon.png").apply { writeBytes(iconBytes) }
            val uri = android.net.Uri.fromFile(localFile)
            val supabase = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
            if (supabase.isConfigured()) {
                val remote = supabase.uploadIcon(uri, "${appId}_icon.png")
                if (remote.isSuccess) {
                    return@withContext Result.success(remote.getOrThrow() to path)
                }
            }
            if (GoogleDriveStorageService.isConnected()) {
                val driveIcon = GoogleDriveStorageService.uploadPublicAssetBytes(
                    context = context,
                    fileName = "${appId}_icon.png",
                    mimeType = "image/png",
                    bytes = iconBytes
                )
                if (driveIcon.success && driveIcon.webViewUrl.isNotBlank()) {
                    return@withContext Result.success(driveIcon.webViewUrl to path)
                }
            }
            Result.success(localFile.absolutePath to path)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Stores an app screenshot locally and uploads to Supabase Storage or connected Google Drive.
     */
    suspend fun uploadAppScreenshot(
        imageFile: File,
        appId: String,
        imageId: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        return@withContext try {
            val path = buildCanonicalAppScreenshotPath(appId, imageId)
            val shotDir = File(context.filesDir, "app_media/$appId/screenshots").apply { if (!exists()) mkdirs() }
            val localFile = File(shotDir, "$imageId.jpg")
            if (imageFile.absolutePath != localFile.absolutePath) {
                imageFile.copyTo(localFile, overwrite = true)
            }
            val uri = android.net.Uri.fromFile(localFile)
            val supabase = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
            if (supabase.isConfigured()) {
                val remote = supabase.uploadScreenshot(uri, appId, imageId.hashCode().and(0x7FFF))
                if (remote.isSuccess) {
                    return@withContext Result.success(remote.getOrThrow() to path)
                }
            }
            if (GoogleDriveStorageService.isConnected()) {
                val driveShot = GoogleDriveStorageService.uploadPublicAssetBytes(
                    context = context,
                    fileName = "${appId}_${imageId}.jpg",
                    mimeType = "image/jpeg",
                    bytes = localFile.readBytes()
                )
                if (driveShot.success && driveShot.webViewUrl.isNotBlank()) {
                    return@withContext Result.success(driveShot.webViewUrl to path)
                }
            }
            Result.success(localFile.absolutePath to path)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Verifies whether an APK artifact exists locally or is reachable over direct HTTPS / Supabase Storage.
     */
    suspend fun verifyStorageObjectExists(
        storagePath: String,
        downloadUrl: String = ""
    ): Result<Long> = withContext(Dispatchers.IO) {
        val trimmedUrl = downloadUrl.trim()
        val isRemoteUrl = trimmedUrl.startsWith("https://", ignoreCase = true) ||
            trimmedUrl.startsWith("http://", ignoreCase = true) ||
            trimmedUrl.startsWith("supabase://", ignoreCase = true)
        if (!isRemoteUrl) {
            val candidates = listOfNotNull(
                trimmedUrl.takeIf { it.isNotBlank() }?.let { File(it) },
                storagePath.takeIf { it.isNotBlank() && !it.startsWith("http") }?.let { File(it) },
                storagePath.takeIf { it.isNotBlank() }?.let { File(vaultDir, it.substringAfterLast('/')) }
            )
            val found = candidates.firstOrNull { it.exists() && it.length() > 1024L }
            if (found != null) {
                return@withContext Result.success(found.length())
            }
        }
        val probe = checkApkUrlReachable(
            urlOrPath = trimmedUrl,
            storagePathHint = storagePath,
            expectedSizeBytes = 0L,
            appId = "verify_apk_url"
        )
        if (probe.isReachable) {
            return@withContext Result.success(probe.contentLength.coerceAtLeast(1024L))
        }
        Result.failure(IllegalStateException(probe.message.ifBlank { "APK download URL is missing or unreachable." }))
    }

    suspend fun verifyDirectApkDownloadUrl(
        url: String,
        expectedSizeBytes: Long = 0L,
        appId: String = "direct_url_verify"
    ): Result<ApkReachabilityResult> {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) &&
            !trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("supabase://", ignoreCase = true)
        ) {
            return Result.failure(
                IllegalArgumentException("Enter a valid HTTPS APK download URL (e.g., Supabase Storage public URL or GitHub Release asset).")
            )
        }
        val probe = checkApkUrlReachable(
            urlOrPath = trimmed,
            storagePathHint = "",
            expectedSizeBytes = expectedSizeBytes,
            appId = appId
        )
        return if (probe.isReachable) {
            Result.success(probe)
        } else {
            Result.failure(IllegalStateException(probe.message.ifBlank { "APK URL failed reachability check." }))
        }
    }

    /**
     * Deletes local vault APK/media artifacts belonging to [appId].
     */
    suspend fun deleteAppStorageArtifacts(
        appId: String,
        storagePaths: List<String> = emptyList()
    ): Int = withContext(Dispatchers.IO) {
        var deletedCount = 0
        storagePaths.forEach { path ->
            val file = File(path)
            if (file.exists() && file.delete()) deletedCount++
        }
        val mediaDir = File(context.filesDir, "app_media/$appId")
        if (mediaDir.exists() && mediaDir.deleteRecursively()) {
            deletedCount++
        }
        deletedCount
    }

    /**
     * Super Admin Self-Update Upload Pipeline:
     * 1. Validates APK archive, packageName (`com.moonask.store`), and matching signing certificate.
     * 2. Enforces strictly increasing `versionCode > minRequiredVersionCode`.
     * 3. Computes SHA-256 and copies into FileProvider-backed internal storage.
     * 4. Uploads to Supabase Storage (when configured) or completes verified local vault staging.
     */
    suspend fun uploadVerifiedStoreSelfUpdateApk(
        sourceFile: File,
        minRequiredVersionCode: Int,
        expectedPackageName: String = "com.moonask.store",
        superAdminEmail: String = com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL,
        onStatusChanged: (com.example.data.model.SelfUpdateStatus) -> Unit = {},
        onProgress: (progress: Float, transferredBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): StoreSelfUpdateUploadResult = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || !sourceFile.canRead() || sourceFile.length() <= 1024L) {
            onStatusChanged(com.example.data.model.SelfUpdateStatus.FAILED)
            return@withContext StoreSelfUpdateUploadResult(
                status = com.example.data.model.SelfUpdateStatus.FAILED,
                errorMessage = "Selected APK file cannot be read or is empty."
            )
        }

        val validation = validateApkArchive(
            file = sourceFile,
            expectedPackageName = expectedPackageName,
            enforceDeviceMinSdk = false
        )
        if (!validation.isValid) {
            onStatusChanged(com.example.data.model.SelfUpdateStatus.FAILED)
            return@withContext StoreSelfUpdateUploadResult(
                status = com.example.data.model.SelfUpdateStatus.FAILED,
                packageName = validation.packageName.ifBlank { expectedPackageName },
                versionName = validation.versionName,
                versionCode = validation.versionCode,
                apkFileSize = sourceFile.length(),
                signingCertificateSha256 = validation.signingCertSha256,
                errorMessage = validation.reason
            )
        }

        if (validation.versionCode <= minRequiredVersionCode) {
            val nextRequired = minRequiredVersionCode + 1
            onStatusChanged(com.example.data.model.SelfUpdateStatus.FAILED)
            return@withContext StoreSelfUpdateUploadResult(
                status = com.example.data.model.SelfUpdateStatus.FAILED,
                packageName = validation.packageName,
                versionName = validation.versionName,
                versionCode = validation.versionCode,
                apkFileSize = sourceFile.length(),
                signingCertificateSha256 = validation.signingCertSha256,
                errorMessage = "Version code must be strictly greater than $minRequiredVersionCode (selected APK has versionCode=${validation.versionCode}, need >= $nextRequired)."
            )
        }

        val (certMatches, certReason) = verifyApkMatchesInstalledPackageSigner(sourceFile, expectedPackageName)
        if (!certMatches) {
            onStatusChanged(com.example.data.model.SelfUpdateStatus.FAILED)
            return@withContext StoreSelfUpdateUploadResult(
                status = com.example.data.model.SelfUpdateStatus.FAILED,
                packageName = validation.packageName,
                versionName = validation.versionName,
                versionCode = validation.versionCode,
                apkFileSize = sourceFile.length(),
                signingCertificateSha256 = validation.signingCertSha256,
                errorMessage = certReason.ifBlank { "Signing certificate does not match installed MoonAsk Store ($expectedPackageName)." }
            )
        }

        val sha256 = computeSha256(sourceFile)
        val totalBytes = sourceFile.length()
        val canonicalFileName = "MoonAsk_Store.apk"
        val canonicalPath = buildStoreSelfUpdatePath(validation.versionCode, canonicalFileName)

        val selfUpdateDir = File(context.filesDir, "store_self_updates").apply { if (!exists()) mkdirs() }
        val localStagedFile = File(selfUpdateDir, "MoonAsk_Store_v${validation.versionCode}.apk")
        sourceFile.copyTo(localStagedFile, overwrite = true)

        onStatusChanged(com.example.data.model.SelfUpdateStatus.UPLOADING)
        return@withContext try {
            var resolvedDownloadUrl = ""
            var uploadedToCloud = false
            val supabase = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
            if (supabase.isConfigured()) {
                val upRes = supabase.uploadApkResumable(
                    sourceFile = localStagedFile,
                    bucket = SupabaseStoreService.BUCKET_APP_APKS,
                    objectPath = canonicalPath,
                    mimeType = "application/vnd.android.package-archive",
                    onProgress = { prog, transferred, total ->
                        CoroutineScope(Dispatchers.Main).launch {
                            onProgress(prog, transferred, total)
                        }
                    }
                )
                if (upRes.isSuccess) {
                    val candidateUrl = upRes.getOrNull().orEmpty()
                    if (candidateUrl.startsWith("https://", ignoreCase = true) ||
                        candidateUrl.startsWith("http://", ignoreCase = true) ||
                        candidateUrl.startsWith("supabase://", ignoreCase = true)
                    ) {
                        resolvedDownloadUrl = candidateUrl
                        uploadedToCloud = true
                    }
                }
            }
            if (!uploadedToCloud && GoogleDriveStorageService.isConnected()) {
                val driveSelf = GoogleDriveStorageService.uploadApkToUserDrive(
                    context = context,
                    sourceFile = localStagedFile,
                    uploadFileName = "MoonAsk_Store_v${validation.versionCode}.apk",
                    packageName = validation.packageName,
                    versionCode = validation.versionCode
                ) { uploaded, total, _ ->
                    val prog = if (total > 0L) (uploaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    CoroutineScope(Dispatchers.Main).launch {
                        onProgress(prog, uploaded, total)
                    }
                }
                if (driveSelf.success && driveSelf.directDownloadUrl.isNotBlank()) {
                    resolvedDownloadUrl = driveSelf.directDownloadUrl
                    uploadedToCloud = true
                }
            }
            if (!uploadedToCloud) {
                CoroutineScope(Dispatchers.Main).launch {
                    onProgress(1f, totalBytes, totalBytes)
                }
            }

            onStatusChanged(com.example.data.model.SelfUpdateStatus.UPLOADED)
            if (uploadedToCloud) {
                onStatusChanged(com.example.data.model.SelfUpdateStatus.VERIFIED)
            }
            StoreSelfUpdateUploadResult(
                status = if (uploadedToCloud) com.example.data.model.SelfUpdateStatus.VERIFIED else com.example.data.model.SelfUpdateStatus.UPLOADED,
                packageName = validation.packageName,
                versionName = validation.versionName,
                versionCode = validation.versionCode,
                apkFileName = canonicalFileName,
                apkFileSize = totalBytes,
                apkStoragePath = canonicalPath,
                apkDownloadUrl = resolvedDownloadUrl,
                apkSha256 = sha256,
                signingCertificateSha256 = validation.signingCertSha256,
                localVerifiedPath = localStagedFile.absolutePath,
                isVerifiedInCloud = uploadedToCloud,
                errorMessage = if (uploadedToCloud) "" else "APK metadata & SHA-256 verified locally. Paste a direct HTTPS APK URL (Supabase public URL or GitHub Release asset) below and tap 'Verify URL'."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Self-update upload error: ${e.message}", e)
            onStatusChanged(com.example.data.model.SelfUpdateStatus.FAILED)
            StoreSelfUpdateUploadResult(
                status = com.example.data.model.SelfUpdateStatus.FAILED,
                packageName = validation.packageName,
                versionName = validation.versionName,
                versionCode = validation.versionCode,
                apkFileName = canonicalFileName,
                apkFileSize = totalBytes,
                apkStoragePath = canonicalPath,
                apkSha256 = sha256,
                signingCertificateSha256 = validation.signingCertSha256,
                localVerifiedPath = localStagedFile.absolutePath,
                isVerifiedInCloud = false,
                errorMessage = e.localizedMessage ?: "Self-update upload failed."
            )
        }
    }

    /**
     * Multi-Device Self-Update Downloader & Verifier:
     * Downloads exact `apkStoragePath` (falling back to exact `apkDownloadUrl` only if storagePath is absent)
     * into `<filesDir>/store_self_updates/MoonAsk_Store_v{versionCode}.apk` (FileProvider-compatible),
     * verifies exact byte size, SHA-256 checksum, `com.moonask.store` package name, strictly higher versionCode,
     * and matching signing certificate. Never invents Storage paths.
     */
    suspend fun downloadStoreSelfUpdateApk(
        apkStoragePath: String,
        apkDownloadUrl: String,
        expectedVersionCode: Int,
        installedVersionCode: Int,
        expectedSha256: String,
        expectedSizeBytes: Long = 0L,
        expectedSigningCertSha256: String = "",
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        if (expectedVersionCode <= installedVersionCode) {
            throw IllegalStateException("Installed version ($installedVersionCode) is already up to date with release $expectedVersionCode.")
        }
        val rawExpectedSha = expectedSha256.trim()
        val cleanExpectedSha = if (rawExpectedSha.equals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                ignoreCase = true
            )
        ) "" else rawExpectedSha

        val selfUpdateDir = File(context.filesDir, "store_self_updates").apply { if (!exists()) mkdirs() }
        val targetFile = File(selfUpdateDir, "MoonAsk_Store_v${expectedVersionCode}.apk")
        val tmpFile = File(selfUpdateDir, "MoonAsk_Store_v${expectedVersionCode}.download.tmp")

        fun verifyCandidate(file: File): Boolean {
            if (!file.exists() || file.length() <= 1024L) return false
            if (expectedSizeBytes > 0L && file.length() != expectedSizeBytes) return false
            val v = validateApkArchive(
                file = file,
                expectedPackageName = "com.moonask.store",
                expectedSha256 = cleanExpectedSha,
                enforceDeviceMinSdk = true
            )
            if (!v.isValid) return false
            if (v.versionCode != expectedVersionCode || v.versionCode <= installedVersionCode) return false
            if (expectedSigningCertSha256.isNotBlank() &&
                v.signingCertSha256.isNotBlank() &&
                !v.signingCertSha256.equals(expectedSigningCertSha256, ignoreCase = true)
            ) {
                return false
            }
            val (signerOk, _) = verifyApkMatchesInstalledPackageSigner(file, "com.moonask.store")
            return signerOk
        }

        if (verifyCandidate(targetFile)) {
            CoroutineScope(Dispatchers.Main).launch {
                onProgress(1f, targetFile.length(), targetFile.length())
            }
            return@withContext targetFile
        } else if (targetFile.exists()) {
            try { targetFile.delete() } catch (_: Exception) {}
        }

        checkAvailableSpaceForDownload(expectedSizeBytes.coerceAtLeast(32L * 1024L * 1024L))

        val cleanPath = apkStoragePath.trim().trimStart('/')
        var downloadedOk = false
        var lastError: Throwable? = null

        val localCandidate = listOfNotNull(
            apkDownloadUrl.takeIf { it.isNotBlank() && !it.startsWith("http") && !it.startsWith("supabase://") }?.let { File(it) },
            cleanPath.takeIf { it.isNotBlank() && !it.startsWith("http") }?.let { File(it) }
        ).firstOrNull { it.exists() && it.length() > 1024L }
        if (localCandidate != null) {
            localCandidate.copyTo(tmpFile, overwrite = true)
            downloadedOk = true
        }

        if (!downloadedOk && apkDownloadUrl.startsWith("supabase://")) {
            val privateRef = SupabaseStoreService.extractPrivateStorageRef(apkDownloadUrl)
            if (privateRef != null) {
                val supabase = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
                if (supabase.isConfigured()) {
                    val signedUrl = supabase.createSignedDownloadUrl(
                        bucket = privateRef.first,
                        objectPath = privateRef.second
                    ).getOrNull()
                    if (!signedUrl.isNullOrBlank()) {
                        val streamed = streamVerifiedHttpApk(
                            urlString = signedUrl,
                            tmpFile = tmpFile,
                            cachedFile = targetFile,
                            packageName = "com.moonask.store",
                            normalizedExpectedSha = cleanExpectedSha,
                            cancelKey = "moonask_store_self_update",
                            onProgress = { p, d, t, _ ->
                                CoroutineScope(Dispatchers.Main).launch { onProgress(p, d, t) }
                            }
                        )
                        if (streamed != null && verifyCandidate(streamed)) {
                            return@withContext streamed
                        }
                    }
                }
            }
        }

        val effectiveDownloadUrl = apkDownloadUrl
        if (!downloadedOk && (effectiveDownloadUrl.startsWith("https://") || effectiveDownloadUrl.startsWith("http://"))) {
            try {
                val streamed = streamVerifiedHttpApk(
                    urlString = effectiveDownloadUrl,
                    tmpFile = tmpFile,
                    cachedFile = targetFile,
                    packageName = "com.moonask.store",
                    normalizedExpectedSha = cleanExpectedSha,
                    cancelKey = "moonask_store_self_update",
                    onProgress = { p, d, t, _ ->
                        CoroutineScope(Dispatchers.Main).launch {
                            onProgress(p, d, t)
                        }
                    }
                )
                if (streamed != null && verifyCandidate(streamed)) {
                    return@withContext streamed
                }
            } catch (e: Exception) {
                lastError = e
            }
        }

        if (!downloadedOk || !tmpFile.exists()) {
            throw java.io.IOException(
                lastError?.localizedMessage ?: "Could not download MoonAsk Store update from '$cleanPath'."
            )
        }

        if (expectedSizeBytes > 0L && tmpFile.length() != expectedSizeBytes) {
            val actualLen = tmpFile.length()
            try { tmpFile.delete() } catch (_: Exception) {}
            throw SecurityException("Downloaded APK size mismatch: expected $expectedSizeBytes bytes, received $actualLen bytes.")
        }

        val validation = validateApkArchive(
            file = tmpFile,
            expectedPackageName = "com.moonask.store",
            expectedSha256 = cleanExpectedSha,
            enforceDeviceMinSdk = true
        )
        if (!validation.isValid) {
            try { tmpFile.delete() } catch (_: Exception) {}
            throw SecurityException(validation.reason)
        }
        if (validation.versionCode != expectedVersionCode) {
            try { tmpFile.delete() } catch (_: Exception) {}
            throw SecurityException("Downloaded APK versionCode (${validation.versionCode}) does not match release ($expectedVersionCode).")
        }
        if (expectedSigningCertSha256.isNotBlank() &&
            validation.signingCertSha256.isNotBlank() &&
            !validation.signingCertSha256.equals(expectedSigningCertSha256, ignoreCase = true)
        ) {
            try { tmpFile.delete() } catch (_: Exception) {}
            throw SecurityException("Downloaded APK signing certificate does not match published release metadata.")
        }
        val (signerOk, signerReason) = verifyApkMatchesInstalledPackageSigner(tmpFile, "com.moonask.store")
        if (!signerOk) {
            try { tmpFile.delete() } catch (_: Exception) {}
            throw SecurityException(signerReason.ifBlank { "Update APK signature does not match installed MoonAsk Store." })
        }

        if (targetFile.exists()) targetFile.delete()
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }
        targetFile
    }

    fun resolveStoreSelfUpdateFileProviderUri(apkFile: File): android.net.Uri {
        val safeFile = ensureFileInFileProviderRoot(apkFile)
        return androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            safeFile
        )
    }

    /**
     * Download or retrieve an APK from the SuperBase storage engine.
     * Writes network downloads to a .tmp file and runs validateApkArchive() before promoting to cache.
     * Uses multi-tiered resolution:
     * 1. Verified local vault cache & content:// URI
     * 2. Explicit local file path
     * 3. Supabase private signed download URL
     * 4. Verified HTTP/HTTPS resumable Range stream (rejecting HTML/error responses & incomplete lengths)
     * 5. Pre-bundled companion APKs in assets/companion_apks/
     */
    suspend fun downloadOrRetrieveApk(
        urlOrPath: String,
        expectedSha256: String,
        packageName: String,
        versionCode: Int,
        appId: String = "",
        expectedSizeBytes: Long = 0L,
        storagePathHint: String = "",
        localUri: String = "",
        onProgressWithSpeed: ((progress: Float, downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit)? = null,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val targetName = "${packageName}_v${versionCode}.apk"
        val cachedFile = File(vaultDir, targetName)
        val diagAppId = appId.ifBlank { packageName }
        val normalizedExpectedSha = if (
            expectedSha256.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true)
        ) "" else expectedSha256

        fun emitProgress(prog: Float, downloaded: Long, total: Long, speed: Long) {
            CoroutineScope(Dispatchers.Main).launch {
                onProgress(prog, downloaded, total)
                onProgressWithSpeed?.invoke(prog, downloaded, total, speed)
            }
        }

        // 1. Check original content:// URI on same device FIRST if provided (so user doesn't re-download their own selected APK)
        val contentUriCandidate = when {
            localUri.startsWith("content://", ignoreCase = true) -> localUri
            urlOrPath.startsWith("content://", ignoreCase = true) -> urlOrPath
            else -> ""
        }
        if (contentUriCandidate.isNotBlank()) {
            val fromUri = resolveContentUriToVault(
                uriString = contentUriCandidate,
                packageName = packageName,
                versionCode = versionCode,
                expectedSha256 = normalizedExpectedSha,
                appId = diagAppId
            )
            if (fromUri != null && fromUri.exists()) {
                emitProgress(1f, fromUri.length(), fromUri.length(), 0L)
                return@withContext fromUri
            }
        }

        // 1b. Check if valid exact cached APK already exists in vault
        if (cachedFile.exists()) {
            val cachedValidation = validateApkArchive(
                file = cachedFile,
                expectedPackageName = packageName,
                expectedSha256 = normalizedExpectedSha
            )
            if (cachedValidation.isValid && (versionCode <= 0 || cachedValidation.versionCode <= 0 || cachedValidation.versionCode == versionCode)) {
                com.example.data.installer.InstallDiagnosticsLogger.logStep(
                    diagAppId,
                    "LOCAL_VAULT",
                    "Using verified cached APK in vault: ${cachedFile.absolutePath}"
                )
                emitProgress(1f, cachedFile.length(), cachedFile.length(), 0L)
                return@withContext cachedFile
            } else {
                Log.w(TAG, "Purging invalid/stale cached APK (${cachedValidation.reason}): ${cachedFile.absolutePath}")
                try { cachedFile.delete() } catch (_: Exception) {}
            }
        }

        // 1c. Check if any file matching this package & versionCode was uploaded or cached on this device
        val existingVaultMatch = vaultDir.listFiles { _, name ->
            name.startsWith("${packageName}_v${versionCode}_") && name.endsWith(".apk")
        }?.filter {
            val v = validateApkArchive(it, expectedPackageName = packageName, expectedSha256 = normalizedExpectedSha)
            v.isValid && (versionCode <= 0 || v.versionCode <= 0 || v.versionCode == versionCode)
        }?.maxByOrNull { it.lastModified() }

        if (existingVaultMatch != null && existingVaultMatch.exists()) {
            com.example.data.installer.InstallDiagnosticsLogger.logStep(
                diagAppId,
                "LOCAL_VAULT",
                "Reusing verified local vault match: ${existingVaultMatch.absolutePath}"
            )
            try {
                existingVaultMatch.copyTo(cachedFile, overwrite = true)
            } catch (_: Exception) {}
            if (cachedFile.exists() && validateApkArchive(cachedFile, expectedPackageName = packageName, expectedSha256 = normalizedExpectedSha).isValid) {
                emitProgress(1f, cachedFile.length(), cachedFile.length(), 0L)
                return@withContext cachedFile
            }
        }

        // 2. Check if a local filesystem path was provided (explicitly excluding URI schemes)
        if (urlOrPath.isNotBlank() &&
            !urlOrPath.startsWith("http://") &&
            !urlOrPath.startsWith("https://") &&
            !urlOrPath.startsWith("gs://") &&
            !urlOrPath.startsWith("supabase://") &&
            !urlOrPath.startsWith("content://")
        ) {
            val cleanPath = if (urlOrPath.startsWith("file://")) android.net.Uri.parse(urlOrPath).path.orEmpty() else urlOrPath
            val localSource = if (cleanPath.isNotBlank()) File(cleanPath) else null
            if (localSource != null && localSource.exists()) {
                val localVal = validateApkArchive(localSource, expectedPackageName = packageName, expectedSha256 = normalizedExpectedSha)
                if (localVal.isValid && (versionCode <= 0 || localVal.versionCode <= 0 || localVal.versionCode == versionCode)) {
                    localSource.copyTo(cachedFile, overwrite = true)
                    com.example.data.installer.InstallDiagnosticsLogger.logStep(
                        diagAppId,
                        "LOCAL_FILE",
                        "Copied verified local file into FileProvider vault: ${cachedFile.absolutePath}"
                    )
                    emitProgress(1f, cachedFile.length(), cachedFile.length(), 0L)
                    return@withContext cachedFile
                }
            }
        }

        // Check available device storage BEFORE streaming over network
        checkAvailableSpaceForDownload(expectedSizeBytes)

        // Deterministic .tmp filename so HTTP Range resume can continue partial downloads
        val tmpFile = File(vaultDir, "${targetName}.download.tmp")
        val cancelKey = appId.ifBlank { packageName }

        // 2b. Resolve short-lived Supabase Signed Download URL when urlOrPath points to private Supabase Storage
        var resolvedDownloadUrl = urlOrPath
        val privateRef = SupabaseStoreService.extractPrivateStorageRef(urlOrPath)
        if (privateRef != null) {
            try {
                val supabaseService = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
                if (supabaseService.isConfigured()) {
                    val signedRes = supabaseService.createSignedDownloadUrl(
                        bucket = privateRef.first,
                        objectPath = privateRef.second,
                        expiresInSeconds = SupabaseStoreService.DEFAULT_SIGNED_URL_EXPIRY_SECONDS
                    )
                    if (signedRes.isSuccess) {
                        resolvedDownloadUrl = signedRes.getOrThrow()
                        val signedFile = streamVerifiedHttpApk(
                            urlString = resolvedDownloadUrl,
                            tmpFile = tmpFile,
                            cachedFile = cachedFile,
                            packageName = packageName,
                            normalizedExpectedSha = normalizedExpectedSha,
                            cancelKey = cancelKey,
                            onProgress = ::emitProgress
                        )
                        if (signedFile != null) return@withContext signedFile
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: InsufficientStorageException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Supabase signed download URL resolution notice: ${e.message}")
            }
        }

        // 3. Attempt HTTP/HTTPS resumable Range download when direct URL is provided
        if (resolvedDownloadUrl.startsWith("http://") || resolvedDownloadUrl.startsWith("https://")) {
            val streamed = streamVerifiedHttpApk(
                urlString = resolvedDownloadUrl,
                tmpFile = tmpFile,
                cachedFile = cachedFile,
                packageName = packageName,
                normalizedExpectedSha = normalizedExpectedSha,
                cancelKey = cancelKey,
                onProgress = ::emitProgress
            )
            if (streamed != null) return@withContext streamed
        }

        // 4. Resolve pre-bundled standalone signed companion APK from assets for built-in catalog items
        val hasExplicitCloudSource = urlOrPath.startsWith("https://") ||
            urlOrPath.startsWith("http://") ||
            urlOrPath.startsWith("supabase://")
        val allowBundledCompanionAsset = !hasExplicitCloudSource && (
            urlOrPath.startsWith("asset://companion_apks/", ignoreCase = true) ||
                (packageName.startsWith("com.moonask.") && packageName != "com.moonask.store" &&
                    (appId.isBlank() || appId.startsWith("app_")))
            )
        if (allowBundledCompanionAsset) {
            try {
                val assetFileName = "companion_apks/${packageName}.apk"
                val assetList = context.assets.list("companion_apks") ?: emptyArray()
                if (assetList.contains("${packageName}.apk")) {
                    Log.i(TAG, "Extracting bundled companion APK for $packageName from assets...")
                    val assetInput = context.assets.open(assetFileName)
                    val output = FileOutputStream(tmpFile)
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var totalWritten = 0L
                    val totalLength = assetInput.available().coerceAtLeast(1).toLong()

                    try {
                        while (assetInput.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            totalWritten += read
                            val progress = (totalWritten.toFloat() / totalLength.toFloat()).coerceIn(0f, 1f)
                            emitProgress(progress, totalWritten, totalLength, 0L)
                        }
                        output.flush()
                    } finally {
                        output.close()
                        assetInput.close()
                    }

                    val validation = validateApkArchive(tmpFile, expectedPackageName = packageName, expectedSha256 = normalizedExpectedSha)
                    val versionMatches = versionCode <= 0 || validation.versionCode <= 0 || validation.versionCode == versionCode
                    if (validation.isValid && versionMatches) {
                        if (cachedFile.exists()) cachedFile.delete()
                        if (!tmpFile.renameTo(cachedFile)) {
                            tmpFile.copyTo(cachedFile, overwrite = true)
                            tmpFile.delete()
                        }
                        return@withContext cachedFile
                    } else {
                        Log.w(TAG, "Companion APK rejected (valid=${validation.isValid}, pkg=${validation.packageName}, ver=${validation.versionCode}, expectedVer=$versionCode)")
                        try { tmpFile.delete() } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to extract companion APK from assets: ${e.message}")
                try { tmpFile.delete() } catch (_: Exception) {}
            }
        }

        // 7. Strict failure — never return unverified or partial files
        val finalValidation = if (cachedFile.exists()) {
            validateApkArchive(cachedFile, expectedPackageName = packageName, expectedSha256 = normalizedExpectedSha)
        } else {
            ApkValidationResult(isValid = false, reason = "APK download source unavailable or unreachable. Please check your connection or retry.")
        }

        if (!finalValidation.isValid) {
            if (cachedFile.exists()) {
                try { cachedFile.delete() } catch (_: Exception) {}
            }
            throw java.io.IOException("APK download failed for $packageName: ${finalValidation.reason}")
        }

        return@withContext cachedFile
    }

    suspend fun checkApkUrlReachable(
        urlOrPath: String,
        storagePathHint: String = "",
        expectedSizeBytes: Long = 0L,
        appId: String = ""
    ): ApkReachabilityResult = withContext(Dispatchers.IO) {
        val diagId = appId.ifBlank { "apk_probe" }
        val trimmed = urlOrPath.trim()
        val trimmedHint = storagePathHint.trim()

        // Local bundled asset or content URI does not require remote HTTP HEAD
        if (trimmed.startsWith("asset://companion_apks/", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true)
        ) {
            return@withContext ApkReachabilityResult(
                isReachable = true,
                status = ApkReachabilityStatus.OK,
                resolvedUrl = trimmed,
                httpCode = 200,
                contentLength = expectedSizeBytes,
                message = "Local verified source available"
            )
        }

        // Reject raw device-local file paths when distributed to other devices unless local file exists
        if (trimmed.isNotBlank() &&
            !trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true) &&
            !trimmed.startsWith("supabase://", ignoreCase = true) &&
            !trimmed.startsWith("gs://", ignoreCase = true)
        ) {
            val localFile = File(if (trimmed.startsWith("file://")) android.net.Uri.parse(trimmed).path.orEmpty() else trimmed)
            if (localFile.exists() && localFile.length() > 1024L) {
                return@withContext ApkReachabilityResult(
                    isReachable = true,
                    status = ApkReachabilityStatus.OK,
                    resolvedUrl = localFile.absolutePath,
                    httpCode = 200,
                    contentLength = localFile.length(),
                    message = "Verified local APK cached on this device"
                )
            }
            if (trimmedHint.isBlank()) {
                val msg = "APK download URL is missing or points to another device's private storage. Ask the developer to re-upload to cloud storage."
                com.example.data.installer.InstallDiagnosticsLogger.logStep(
                    diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
                )
                return@withContext ApkReachabilityResult(
                    isReachable = false,
                    status = ApkReachabilityStatus.MISSING,
                    resolvedUrl = trimmed,
                    message = msg
                )
            }
        }

        var candidateUrl = trimmed
        val privateRef = SupabaseStoreService.extractPrivateStorageRef(trimmed)
        if (privateRef != null) {
            val supabaseService = SupabaseStoreService(context, StoreLocalPersistenceManager(context))
            if (supabaseService.isConfigured()) {
                val signedRes = supabaseService.createSignedDownloadUrl(
                    bucket = privateRef.first,
                    objectPath = privateRef.second,
                    expiresInSeconds = SupabaseStoreService.DEFAULT_SIGNED_URL_EXPIRY_SECONDS
                )
                if (signedRes.isSuccess) {
                    candidateUrl = signedRes.getOrThrow()
                } else {
                    val err = signedRes.exceptionOrNull()?.localizedMessage ?: "Failed to generate signed APK download URL."
                    com.example.data.installer.InstallDiagnosticsLogger.logStep(
                        diagId, "HEAD_CHECK", err, com.example.data.installer.DiagnosticLevel.ERROR
                    )
                    return@withContext ApkReachabilityResult(
                        isReachable = false,
                        status = ApkReachabilityStatus.PERMISSION_DENIED,
                        resolvedUrl = trimmed,
                        message = err
                    )
                }
            }
        }

        // Reject Firebase Storage schemes/hosts and unsupported URL schemes
        if (candidateUrl.startsWith("gs://", ignoreCase = true) ||
            candidateUrl.contains("firebasestorage.googleapis.com", ignoreCase = true)
        ) {
            val msg = "Firebase Storage URLs are disabled. Provide a direct HTTPS APK URL (Supabase Storage or GitHub Release)."
            com.example.data.installer.InstallDiagnosticsLogger.logStep(
                diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
            )
            return@withContext ApkReachabilityResult(
                isReachable = false,
                status = ApkReachabilityStatus.UNCONFIGURED,
                resolvedUrl = candidateUrl,
                message = msg
            )
        }
        if (!candidateUrl.startsWith("http://", ignoreCase = true) && !candidateUrl.startsWith("https://", ignoreCase = true)) {
            val msg = "No valid cloud APK download link available for this release."
            com.example.data.installer.InstallDiagnosticsLogger.logStep(
                diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
            )
            return@withContext ApkReachabilityResult(
                isReachable = false,
                status = ApkReachabilityStatus.UNCONFIGURED,
                resolvedUrl = candidateUrl,
                message = msg
            )
        }

        fun executeProbe(method: String, withRange: Boolean): Pair<Int, Pair<String, Long>> {
            if (GoogleDriveStorageService.isGoogleDriveUrl(candidateUrl)) {
                var probeConn: HttpURLConnection? = null
                return try {
                    val res = GoogleDriveStorageService.openResilientApkConnection(
                        rawUrl = candidateUrl,
                        rangeHeader = if (withRange) "bytes=0-0" else null
                    )
                    probeConn = res.connection
                    val contentRangeTotal = probeConn.getHeaderField("Content-Range")
                        ?.substringAfterLast('/')
                        ?.trim()
                        ?.toLongOrNull()
                        ?: -1L
                    val cLen = if (contentRangeTotal > 0L) contentRangeTotal else res.contentLength
                    res.httpCode to (res.contentType.lowercase() to cLen)
                } finally {
                    try { probeConn?.disconnect() } catch (_: Exception) {}
                }
            }
            var probeConn: HttpURLConnection? = null
            return try {
                probeConn = (URL(candidateUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000
                    readTimeout = 15000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "MoonAskStore-Downloader/2.0")
                    if (withRange) {
                        setRequestProperty("Range", "bytes=0-0")
                    }
                }
                val code = probeConn.responseCode
                val cType = (probeConn.contentType ?: "").lowercase()
                val contentRangeTotal = probeConn.getHeaderField("Content-Range")
                    ?.substringAfterLast('/')
                    ?.trim()
                    ?.toLongOrNull()
                    ?: -1L
                val cLen = if (contentRangeTotal > 0L) contentRangeTotal else probeConn.contentLengthLong
                code to (cType to cLen)
            } finally {
                try { probeConn?.disconnect() } catch (_: Exception) {}
            }
        }

        return@withContext try {
            var probe = if (GoogleDriveStorageService.isGoogleDriveUrl(candidateUrl)) {
                executeProbe("GET", withRange = true)
            } else {
                executeProbe("HEAD", withRange = false)
            }
            if (probe.first == 405 || probe.first == 501 || probe.first <= 0) {
                probe = executeProbe("GET", withRange = true)
            }
            val code = probe.first
            val contentType = probe.second.first
            val contentLen = probe.second.second
            when {
                code in 200..299 -> {
                    if (contentType.contains("text/html") || contentType.contains("application/json")) {
                        val msg = "Download source returned an invalid response ($contentType) instead of an APK binary."
                        com.example.data.installer.InstallDiagnosticsLogger.logStep(
                            diagId, "HEAD_CHECK", "$msg (HTTP $code)", com.example.data.installer.DiagnosticLevel.ERROR
                        )
                        ApkReachabilityResult(
                            isReachable = false,
                            status = ApkReachabilityStatus.INVALID_CONTENT,
                            resolvedUrl = candidateUrl,
                            httpCode = code,
                            contentLength = contentLen,
                            message = msg
                        )
                    } else if (contentLen == 0L) {
                        val msg = "APK download URL returned an empty file (0 bytes)."
                        com.example.data.installer.InstallDiagnosticsLogger.logStep(
                            diagId, "HEAD_CHECK", "$msg (HTTP $code)", com.example.data.installer.DiagnosticLevel.ERROR
                        )
                        ApkReachabilityResult(
                            isReachable = false,
                            status = ApkReachabilityStatus.INVALID_CONTENT,
                            resolvedUrl = candidateUrl,
                            httpCode = code,
                            contentLength = 0L,
                            message = msg
                        )
                    } else {
                        com.example.data.installer.InstallDiagnosticsLogger.logStep(
                            diagId, "HEAD_CHECK", "Verified reachable APK URL (HTTP $code, bytes=$contentLen)"
                        )
                        ApkReachabilityResult(
                            isReachable = true,
                            status = ApkReachabilityStatus.OK,
                            resolvedUrl = candidateUrl,
                            httpCode = code,
                            contentLength = contentLen,
                            message = "APK download source verified"
                        )
                    }
                }
                code == 401 || code == 403 -> {
                    val msg = "Permission denied accessing APK file (HTTP $code). Storage rules may block access."
                    com.example.data.installer.InstallDiagnosticsLogger.logStep(
                        diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
                    )
                    ApkReachabilityResult(
                        isReachable = false,
                        status = ApkReachabilityStatus.PERMISSION_DENIED,
                        resolvedUrl = candidateUrl,
                        httpCode = code,
                        message = msg
                    )
                }
                code == 404 || code == 410 -> {
                    val msg = "APK file is missing on cloud storage (HTTP $code)."
                    com.example.data.installer.InstallDiagnosticsLogger.logStep(
                        diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
                    )
                    ApkReachabilityResult(
                        isReachable = false,
                        status = ApkReachabilityStatus.MISSING,
                        resolvedUrl = candidateUrl,
                        httpCode = code,
                        message = msg
                    )
                }
                else -> {
                    val msg = "APK download server returned HTTP $code."
                    com.example.data.installer.InstallDiagnosticsLogger.logStep(
                        diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
                    )
                    ApkReachabilityResult(
                        isReachable = false,
                        status = ApkReachabilityStatus.NETWORK,
                        resolvedUrl = candidateUrl,
                        httpCode = code,
                        message = msg
                    )
                }
            }
        } catch (e: Exception) {
            val msg = "Network unreachable while verifying APK link: ${e.localizedMessage ?: e.javaClass.simpleName}"
            com.example.data.installer.InstallDiagnosticsLogger.logStep(
                diagId, "HEAD_CHECK", msg, com.example.data.installer.DiagnosticLevel.ERROR
            )
            ApkReachabilityResult(
                isReachable = false,
                status = ApkReachabilityStatus.NETWORK,
                resolvedUrl = candidateUrl,
                message = msg
            )
        }
    }

    private suspend fun streamVerifiedHttpApk(
        urlString: String,
        tmpFile: File,
        cachedFile: File,
        packageName: String,
        normalizedExpectedSha: String,
        cancelKey: String,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ): File? {
        val maxAttempts = 3
        val retryDelaysMs = longArrayOf(1000L, 2000L, 4000L)
        var lastException: Exception? = null

        for (attempt in 0 until maxAttempts) {
            if (com.example.data.installer.ApkDownloadRegistry.getSnapshot(cancelKey)?.stage ==
                com.example.data.installer.ApkPreparationStage.CANCELLED
            ) {
                throw kotlinx.coroutines.CancellationException("Download cancelled")
            }

            // Wait cleanly if user paused download
            while (com.example.data.installer.ApkDownloadRegistry.getSnapshot(cancelKey)?.stage ==
                com.example.data.installer.ApkPreparationStage.PAUSED
            ) {
                kotlinx.coroutines.delay(250L)
            }

            var conn: HttpURLConnection? = null
            val cancelledByCaller = java.util.concurrent.atomic.AtomicBoolean(false)
            try {
                val existingPartialBytes = if (tmpFile.exists() && tmpFile.length() > 0L) tmpFile.length() else 0L
                val isDriveUrl = GoogleDriveStorageService.isGoogleDriveUrl(urlString)
                val rangeHdr = if (existingPartialBytes > 0L) "bytes=$existingPartialBytes-" else null
                val (responseCode, contentType) = if (isDriveUrl) {
                    val driveProbe = GoogleDriveStorageService.openResilientApkConnection(
                        rawUrl = urlString,
                        rangeHeader = rangeHdr
                    )
                    conn = driveProbe.connection
                    activeDownloadCancels[cancelKey] = {
                        cancelledByCaller.set(true)
                        try { conn?.disconnect() } catch (_: Exception) {}
                    }
                    driveProbe.httpCode to driveProbe.contentType.lowercase()
                } else {
                    val url = URL(urlString)
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 25000
                        readTimeout = 45000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "MoonAskStore-Downloader/2.0")
                        if (rangeHdr != null) {
                            setRequestProperty("Range", rangeHdr)
                        }
                    }

                    activeDownloadCancels[cancelKey] = {
                        cancelledByCaller.set(true)
                        try { conn?.disconnect() } catch (_: Exception) {}
                    }
                    conn!!.responseCode to (conn!!.contentType ?: "").lowercase()
                }
                if (responseCode in 200..299 &&
                    !contentType.contains("text/html") &&
                    !contentType.contains("text/plain") &&
                    !contentType.contains("application/json")
                ) {
                    val isPartialResume = responseCode == HttpURLConnection.HTTP_PARTIAL && existingPartialBytes > 0L
                    val remainingLength = conn.contentLengthLong
                    val totalExpectedLength = when {
                        isPartialResume && remainingLength > 0L -> existingPartialBytes + remainingLength
                        remainingLength > 0L -> remainingLength
                        else -> -1L
                    }
                    if (totalExpectedLength > 0L) {
                        checkAvailableSpaceForDownload(totalExpectedLength - (if (isPartialResume) existingPartialBytes else 0L))
                    }

                    var totalDownloaded = if (isPartialResume) existingPartialBytes else 0L
                    var lastTimeMs = SystemClock.elapsedRealtime()
                    var lastBytes = totalDownloaded
                    var speedBytesPerSec = 0L

                    conn.inputStream.use { input ->
                        FileOutputStream(tmpFile, isPartialResume).use { output ->
                            val buffer = ByteArray(128 * 1024)
                            var read = 0
                            while (!cancelledByCaller.get() && input.read(buffer).also { read = it } != -1) {
                                while (com.example.data.installer.ApkDownloadRegistry.getSnapshot(cancelKey)?.stage ==
                                    com.example.data.installer.ApkPreparationStage.PAUSED
                                ) {
                                    output.flush()
                                    kotlinx.coroutines.delay(250L)
                                    lastTimeMs = SystemClock.elapsedRealtime()
                                    lastBytes = totalDownloaded
                                }
                                if (cancelledByCaller.get()) break
                                output.write(buffer, 0, read)
                                totalDownloaded += read
                                val now = SystemClock.elapsedRealtime()
                                val elapsedMs = now - lastTimeMs
                                if (elapsedMs >= 250L) {
                                    val delta = (totalDownloaded - lastBytes).coerceAtLeast(0L)
                                    speedBytesPerSec = (delta * 1000L) / elapsedMs
                                    lastTimeMs = now
                                    lastBytes = totalDownloaded
                                }
                                val progress = if (totalExpectedLength > 0L) {
                                    (totalDownloaded.toFloat() / totalExpectedLength.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                onProgress(progress, totalDownloaded, totalExpectedLength.coerceAtLeast(0L), speedBytesPerSec)
                            }
                            output.flush()
                        }
                    }

                    if (cancelledByCaller.get()) {
                        throw kotlinx.coroutines.CancellationException("Download cancelled")
                    }

                    val sizeMatches = totalExpectedLength <= 0L || totalDownloaded == totalExpectedLength
                    if (sizeMatches) {
                        val validation = validateApkArchive(tmpFile, expectedPackageName = packageName, expectedSha256 = normalizedExpectedSha)
                        if (validation.isValid) {
                            if (cachedFile.exists()) cachedFile.delete()
                            if (!tmpFile.renameTo(cachedFile)) {
                                tmpFile.copyTo(cachedFile, overwrite = true)
                                tmpFile.delete()
                            }
                            onProgress(1f, cachedFile.length(), cachedFile.length(), 0L)
                            return cachedFile
                        } else {
                            Log.w(TAG, "HTTP downloaded file failed APK validation: ${validation.reason}")
                            try { tmpFile.delete() } catch (_: Exception) {}
                            if (validation.errorCategory == ApkValidationError.SHA256_MISMATCH) {
                                try { cachedFile.delete() } catch (_: Exception) {}
                                throw SecurityException("Corrupted download: ${validation.reason}")
                            }
                            return null
                        }
                    } else {
                        Log.w(TAG, "HTTP APK download incomplete (attempt ${attempt + 1}/$maxAttempts): $totalDownloaded != $totalExpectedLength")
                        lastException = java.io.IOException("Download interrupted ($totalDownloaded / $totalExpectedLength bytes)")
                    }
                } else {
                    if (responseCode == 416) {
                        try { tmpFile.delete() } catch (_: Exception) {}
                    }
                    Log.w(TAG, "Rejected HTTP APK download ($urlString): status=$responseCode, contentType=$contentType")
                    if (responseCode == 401 || responseCode == 403 || responseCode == 404 || responseCode == 410) {
                        throw java.io.IOException("HTTP $responseCode while downloading APK")
                    }
                    lastException = java.io.IOException("HTTP $responseCode while downloading APK")
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (ise: InsufficientStorageException) {
                throw ise
            } catch (se: SecurityException) {
                throw se
            } catch (e: Exception) {
                if (cancelledByCaller.get()) {
                    throw kotlinx.coroutines.CancellationException("Download cancelled")
                }
                lastException = e
                Log.w(TAG, "SuperBase network stream exception (attempt ${attempt + 1}/$maxAttempts): ${e.message}")
            } finally {
                activeDownloadCancels.remove(cancelKey)
                try { conn?.disconnect() } catch (_: Exception) {}
            }

            if (attempt + 1 < maxAttempts) {
                kotlinx.coroutines.delay(retryDelaysMs[attempt])
            }
        }
        if (lastException != null) {
            throw lastException
        }
        return null
    }

    private data class ParsedSigningBlockInfo(
        val schemes: List<String>,
        val certSha256: String,
        val certSubject: String,
        val hasMalformedBlock: Boolean = false
    )

    /**
     * Deep validation of an APK file before upload or launching Android PackageInstaller:
     * 1. Exists, readable, and non-empty (> 1024 bytes)
     * 2. ZIP local file header magic bytes (PK\x03\x04)
     * 3. Valid ZipFile archive containing non-empty AndroidManifest.xml
     * 4. Android PackageManager archive metadata extraction (label, packageName, versionName/Code, minSdk, targetSdk)
     * 5. Real multi-scheme signature inspection (v1 JAR META-INF, v2/v3/v3.1 APK Signing Block, plus PackageManager GET_SIGNING_CERTIFICATES / GET_SIGNATURES)
     * 6. minSdkVersion compatibility check against device SDK (when installing locally)
     * 7. Optional expectedPackageName and expectedSha256 match
     */
    fun validateApkArchive(
        file: File,
        expectedPackageName: String = "",
        expectedSha256: String = "",
        enforceDeviceMinSdk: Boolean = true
    ): ApkValidationResult {
        if (!file.exists()) {
            return ApkValidationResult(
                isValid = false,
                reason = "Selected file cannot be read: APK file does not exist.",
                errorCategory = ApkValidationError.FILE_NOT_READABLE
            )
        }
        if (!file.canRead()) {
            return ApkValidationResult(
                isValid = false,
                reason = "Selected file cannot be read: missing read permission.",
                errorCategory = ApkValidationError.FILE_NOT_READABLE
            )
        }
        val length = file.length()
        if (length <= 1024L) {
            return ApkValidationResult(
                isValid = false,
                reason = "APK file is corrupted or incomplete ($length bytes).",
                errorCategory = ApkValidationError.CORRUPTED_ZIP,
                fileSizeBytes = length
            )
        }

        // Verify ZIP header magic bytes: 0x50 0x4B 0x03 0x04 ("PK..")
        try {
            val header = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(header) != 4) {
                    return ApkValidationResult(
                        isValid = false,
                        reason = "Selected file cannot be read.",
                        errorCategory = ApkValidationError.FILE_NOT_READABLE,
                        fileSizeBytes = length
                    )
                }
            }
            val isZip = header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
            if (!isZip) {
                return ApkValidationResult(
                    isValid = false,
                    reason = "Unsupported APK format: selected file is not a valid APK archive (invalid header; server or provider may have returned an HTML or non-APK file).",
                    errorCategory = ApkValidationError.NOT_AN_APK_ARCHIVE,
                    fileSizeBytes = length
                )
            }
        } catch (e: Exception) {
            return ApkValidationResult(
                isValid = false,
                reason = "Selected file cannot be read: ${e.message}",
                errorCategory = ApkValidationError.FILE_NOT_READABLE,
                fileSizeBytes = length
            )
        }

        val fileNameLower = file.name.lowercase(java.util.Locale.US)
        if (fileNameLower.endsWith(".apks") || fileNameLower.endsWith(".xapk") || fileNameLower.endsWith(".aab") || fileNameLower.endsWith(".zip")) {
            val splitMsg = "Split APK / App Bundle detected (${file.name}). Please export or build a single universal signed .apk before uploading or installing."
            return ApkValidationResult(
                isValid = false,
                reason = splitMsg,
                errorCategory = ApkValidationError.SPLIT_APK_NOT_SUPPORTED,
                fileSizeBytes = length,
                isSplitApkBundle = true,
                splitApkWarning = splitMsg,
                sourcePath = file.absolutePath
            )
        }

        // Verify valid ZipFile structure, AndroidManifest.xml, CPU ABIs, split APK markers, and v1 JAR signature entries
        var hasV1Manifest = false
        var hasV1SignatureFile = false
        var hasV1CertBlock = false
        var hasV4Hints = false
        var v1CertSha256 = ""
        var v1CertSubject = ""
        val detectedAbis = linkedSetOf<String>()
        var detectedBundleMarker: String? = null
        try {
            java.util.zip.ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    val upper = name.uppercase(java.util.Locale.US)
                    val lower = name.lowercase(java.util.Locale.US)
                    if (lower == "base.apk" ||
                        lower.startsWith("split_config.") ||
                        (lower.startsWith("config.") && lower.endsWith(".apk")) ||
                        upper.startsWith("META-INF/BUNDLETOOL") ||
                        lower == "base/manifest/androidmanifest.xml" ||
                        lower == "bundleconfig.pb"
                    ) {
                        detectedBundleMarker = name
                    }
                    if (lower.startsWith("lib/") && !entry.isDirectory) {
                        val abiSegment = name.removePrefix("lib/").substringBefore('/').trim()
                        if (abiSegment.isNotBlank() && !abiSegment.contains('.')) {
                            detectedAbis.add(abiSegment)
                        }
                    }
                    if (upper == "META-INF/MANIFEST.MF") hasV1Manifest = true
                    if (upper.startsWith("META-INF/") && upper.endsWith(".SF") && upper.indexOf('/', startIndex = 9) < 0) {
                        hasV1SignatureFile = true
                    }
                    if (upper.startsWith("META-INF/") &&
                        (upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC"))
                    ) {
                        hasV1CertBlock = true
                        if (v1CertSha256.isBlank()) {
                            try {
                                zip.getInputStream(entry).use { certStream ->
                                    val cf = java.security.cert.CertificateFactory.getInstance("X.509")
                                    val certs = cf.generateCertificates(certStream)
                                    val x509 = certs.firstOrNull() as? java.security.cert.X509Certificate
                                    if (x509 != null) {
                                        v1CertSha256 = sha256Hex(x509.encoded)
                                        v1CertSubject = x509.subjectX500Principal?.name.orEmpty()
                                    }
                                }
                            } catch (_: Throwable) {}
                        }
                    }
                    if (upper.endsWith(".IDSIG")) {
                        hasV4Hints = true
                    }
                }
                if (detectedBundleMarker != null) {
                    val splitMsg = "Split APK / App Bundle archive detected (entry '$detectedBundleMarker'). Standalone single signed APK is required."
                    return ApkValidationResult(
                        isValid = false,
                        reason = splitMsg,
                        errorCategory = ApkValidationError.SPLIT_APK_NOT_SUPPORTED,
                        fileSizeBytes = length,
                        supportedArchitectures = if (detectedAbis.isEmpty()) listOf("universal") else detectedAbis.toList(),
                        isSplitApkBundle = true,
                        splitApkWarning = splitMsg,
                        sourcePath = file.absolutePath
                    )
                }
                val manifestEntry = zip.getEntry("AndroidManifest.xml")
                    ?: return ApkValidationResult(
                        isValid = false,
                        reason = "Unsupported APK format: archive is missing AndroidManifest.xml.",
                        errorCategory = ApkValidationError.MISSING_MANIFEST,
                        fileSizeBytes = length,
                        sourcePath = file.absolutePath
                    )
                if (manifestEntry.size == 0L) {
                    return ApkValidationResult(
                        isValid = false,
                        reason = "APK file is corrupted: AndroidManifest.xml is empty.",
                        errorCategory = ApkValidationError.CORRUPTED_ZIP,
                        fileSizeBytes = length,
                        sourcePath = file.absolutePath
                    )
                }
            }
        } catch (e: Exception) {
            return ApkValidationResult(
                isValid = false,
                reason = "APK file is corrupted or truncated: ${e.message}",
                errorCategory = ApkValidationError.CORRUPTED_ZIP,
                fileSizeBytes = length,
                sourcePath = file.absolutePath
            )
        }

        val resolvedArchs = if (detectedAbis.isEmpty()) listOf("universal") else detectedAbis.toList()

        // Inspect v2 / v3 / v3.1 APK Signing Block and v1/v4 schemes before calling PackageManager flags
        val detectedSchemes = linkedSetOf<String>()
        var certSha256 = ""
        var certSubject = ""

        val blockInfo = inspectApkSigningBlock(file)
        detectedSchemes.addAll(blockInfo.schemes)
        if (blockInfo.certSha256.isNotBlank()) certSha256 = blockInfo.certSha256
        if (blockInfo.certSubject.isNotBlank()) certSubject = blockInfo.certSubject

        if (hasV1Manifest && hasV1SignatureFile && hasV1CertBlock) {
            detectedSchemes.add("v1")
            if (certSha256.isBlank() && v1CertSha256.isNotBlank()) {
                certSha256 = v1CertSha256
                certSubject = v1CertSubject
            }
        }
        if (hasV4Hints) {
            detectedSchemes.add("v4")
        }

        // Also query Android PackageManager for certificates (using both modern and legacy flags as safe Throwable-guarded fallback)
        val pmSigResult = extractPmSigningCertificate(file)
        if (pmSigResult != null) {
            if (certSha256.isBlank()) certSha256 = pmSigResult.first
            if (certSubject.isBlank()) certSubject = pmSigResult.second
            if (detectedSchemes.isEmpty()) detectedSchemes.add("Verified")
        }

        if (blockInfo.hasMalformedBlock && detectedSchemes.isEmpty()) {
            return ApkValidationResult(
                isValid = false,
                reason = "APK signature is invalid or malformed. Please re-sign your APK with your release keystore before uploading.",
                errorCategory = ApkValidationError.INVALID_SIGNATURE,
                fileSizeBytes = length,
                supportedArchitectures = resolvedArchs,
                sourcePath = file.absolutePath
            )
        }
        if (detectedSchemes.isEmpty() && pmSigResult == null) {
            return ApkValidationResult(
                isValid = false,
                reason = "APK is genuinely unsigned (no v1, v2, or v3 signature found). Please sign your APK with your release key in Android Studio or apksigner before submitting.",
                errorCategory = ApkValidationError.UNSIGNED_APK,
                fileSizeBytes = length,
                supportedArchitectures = resolvedArchs,
                sourcePath = file.absolutePath
            )
        }

        // Parse package archive metadata via Android PackageManager without triggering signature verifier linkage errors
        val pm = context.packageManager
        val pkgInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.PackageInfoFlags.of(
                        android.content.pm.PackageManager.GET_META_DATA.toLong()
                    )
                ) ?: pm.getPackageArchiveInfo(file.absolutePath, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.GET_META_DATA
                ) ?: @Suppress("DEPRECATION") pm.getPackageArchiveInfo(file.absolutePath, 0)
            }
        } catch (_: Throwable) {
            try {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            } catch (_: Throwable) {
                null
            }
        } ?: return ApkValidationResult(
            isValid = false,
            reason = "Package name cannot be extracted: Android PackageManager could not parse this APK.",
            errorCategory = ApkValidationError.MISSING_PACKAGE_NAME,
            signingSchemes = detectedSchemes.toList(),
            signingCertSha256 = certSha256,
            signingCertSubject = certSubject,
            fileSizeBytes = length,
            supportedArchitectures = resolvedArchs,
            sourcePath = file.absolutePath
        )

        val parsedPkg = pkgInfo.packageName?.takeIf { it.isNotBlank() }
            ?: return ApkValidationResult(
                isValid = false,
                reason = "Package name cannot be extracted from AndroidManifest.xml.",
                errorCategory = ApkValidationError.MISSING_PACKAGE_NAME,
                signingSchemes = detectedSchemes.toList(),
                signingCertSha256 = certSha256,
                signingCertSubject = certSubject,
                fileSizeBytes = length,
                supportedArchitectures = resolvedArchs,
                sourcePath = file.absolutePath
            )

        if (expectedPackageName.isNotBlank() && !parsedPkg.equals(expectedPackageName, ignoreCase = false)) {
            return ApkValidationResult(
                isValid = false,
                reason = "Package mismatch: expected $expectedPackageName but APK contains $parsedPkg.",
                errorCategory = ApkValidationError.PACKAGE_MISMATCH,
                packageName = parsedPkg,
                signingSchemes = detectedSchemes.toList(),
                signingCertSha256 = certSha256,
                signingCertSubject = certSubject,
                fileSizeBytes = length,
                supportedArchitectures = resolvedArchs,
                sourcePath = file.absolutePath
            )
        }

        // Configure sourceDir so loadLabel() resolves resources on real Android devices
        val appLabel = try {
            pkgInfo.applicationInfo?.let { ai ->
                ai.sourceDir = file.absolutePath
                ai.publicSourceDir = file.absolutePath
                ai.loadLabel(pm)?.toString()?.trim().orEmpty()
            }.orEmpty()
        } catch (_: Throwable) {
            ""
        }

        val parsedVersionName = pkgInfo.versionName?.trim().orEmpty()
        val parsedVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode
        }

        val appMinSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            pkgInfo.applicationInfo?.minSdkVersion ?: 0
        } else 0
        val appTargetSdk = pkgInfo.applicationInfo?.targetSdkVersion ?: 0

        if (enforceDeviceMinSdk && appMinSdk > Build.VERSION.SDK_INT) {
            return ApkValidationResult(
                isValid = false,
                reason = "This app requires Android API $appMinSdk or higher (device is API ${Build.VERSION.SDK_INT}).",
                errorCategory = ApkValidationError.INCOMPATIBLE_SDK,
                appLabel = appLabel,
                packageName = parsedPkg,
                versionName = parsedVersionName,
                versionCode = parsedVersionCode,
                minSdkVersion = appMinSdk,
                targetSdkVersion = appTargetSdk,
                signingSchemes = detectedSchemes.toList(),
                signingCertSha256 = certSha256,
                signingCertSubject = certSubject,
                fileSizeBytes = length,
                supportedArchitectures = resolvedArchs,
                sourcePath = file.absolutePath
            )
        }

        val computedFileSha256 = computeSha256(file)
        // Verify SHA-256 checksum if provided and non-empty
        if (expectedSha256.isNotBlank() &&
            !expectedSha256.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true)
        ) {
            if (!computedFileSha256.equals(expectedSha256, ignoreCase = true)) {
                return ApkValidationResult(
                    isValid = false,
                    reason = "APK SHA-256 checksum mismatch (downloaded file does not match publisher build).",
                    errorCategory = ApkValidationError.SHA256_MISMATCH,
                    appLabel = appLabel,
                    packageName = parsedPkg,
                    versionName = parsedVersionName,
                    versionCode = parsedVersionCode,
                    minSdkVersion = appMinSdk,
                    targetSdkVersion = appTargetSdk,
                    signingSchemes = detectedSchemes.toList(),
                    signingCertSha256 = certSha256,
                    signingCertSubject = certSubject,
                    fileSizeBytes = length,
                    supportedArchitectures = resolvedArchs,
                    sha256 = computedFileSha256,
                    sourcePath = file.absolutePath
                )
            }
        }

        return ApkValidationResult(
            isValid = true,
            reason = "Verified Android package (${detectedSchemes.joinToString(", ").ifBlank { "Signed" }} • ${resolvedArchs.joinToString(", ")})",
            errorCategory = ApkValidationError.NONE,
            appLabel = appLabel,
            packageName = parsedPkg,
            versionName = parsedVersionName,
            versionCode = parsedVersionCode,
            minSdkVersion = appMinSdk,
            targetSdkVersion = appTargetSdk,
            signingSchemes = detectedSchemes.toList(),
            signingCertSha256 = certSha256,
            signingCertSubject = certSubject,
            fileSizeBytes = length,
            supportedArchitectures = resolvedArchs,
            sha256 = computedFileSha256,
            sourcePath = file.absolutePath
        )
    }

    /**
     * Checks universal Android compatibility (minSdk, CPU ABIs vs Build.SUPPORTED_ABIS, split APK status).
     */
    fun checkDeviceCompatibility(
        appMinSdk: Int,
        supportedArchitectures: List<String>,
        isSplitApkBundle: Boolean = false
    ): com.example.data.model.DeviceCompatibilityResult {
        val reasons = mutableListOf<String>()
        val deviceApi = Build.VERSION.SDK_INT
        val deviceAbis = Build.SUPPORTED_ABIS?.toList().orEmpty()

        if (isSplitApkBundle) {
            reasons.add("App uses Split APK / App Bundle format which cannot be installed as a standalone single APK.")
        }
        if (appMinSdk > 0 && appMinSdk > deviceApi) {
            reasons.add("Requires Android API $appMinSdk or newer (this device is API $deviceApi).")
        }
        val normalizedArchs = supportedArchitectures.map { it.trim() }.filter { it.isNotBlank() }
        if (normalizedArchs.isNotEmpty() &&
            normalizedArchs.none { it.equals("universal", ignoreCase = true) } &&
            deviceAbis.isNotEmpty()
        ) {
            val intersects = normalizedArchs.any { apkAbi -> deviceAbis.any { it.equals(apkAbi, ignoreCase = true) } }
            if (!intersects) {
                reasons.add(
                    "CPU architecture mismatch: APK supports ${normalizedArchs.joinToString(", ")}, device supports ${deviceAbis.joinToString(", ")}."
                )
            }
        }
        return com.example.data.model.DeviceCompatibilityResult(
            isCompatible = reasons.isEmpty(),
            reasons = reasons,
            deviceApiLevel = deviceApi,
            deviceAbis = deviceAbis
        )
    }

    /**
     * Checks whether [apkFile] is signed with the exact same signing certificate as the
     * currently installed MoonAsk Store application (required for safe self-updates).
     */
    fun verifySameSigningCertificate(apkFile: File): Boolean {
        return verifyApkMatchesInstalledPackageSigner(apkFile, context.packageName).first
    }

    /**
     * Checks whether [apkFile] matches the signing certificate of an already-installed
     * [targetPackageName] on this device (returns true when [targetPackageName] is not installed yet).
     */
    fun verifyApkMatchesInstalledPackageSigner(apkFile: File, targetPackageName: String): Pair<Boolean, String> {
        return try {
            val installedCerts = getPackageSigningCertSha256Set(targetPackageName)
            if (installedCerts.isEmpty()) {
                // Target app is either not installed yet or running in headless unit-test without certs
                return true to ""
            }
            val candidateValidation = validateApkArchive(apkFile, expectedPackageName = targetPackageName, enforceDeviceMinSdk = false)
            if (!candidateValidation.isValid) {
                return false to candidateValidation.reason
            }
            val candidateCert = candidateValidation.signingCertSha256.ifBlank {
                extractPmSigningCertificate(apkFile)?.first.orEmpty()
            }
            if (candidateCert.isBlank()) {
                return false to "Could not extract APK signing certificate to verify update authenticity."
            }
            val matches = installedCerts.any { it.equals(candidateCert, ignoreCase = true) }
            if (matches) {
                true to ""
            } else {
                false to "Signing certificate conflict: update APK signature does not match the currently installed '$targetPackageName'. Uninstall the existing version first."
            }
        } catch (e: Exception) {
            Log.w(TAG, "Signing certificate comparison failed: ${e.message}")
            false to (e.localizedMessage ?: "Signing certificate verification failed.")
        }
    }

    private fun getPackageSigningCertSha256Set(packageName: String): Set<String> {
        val result = mutableSetOf<String>()
        try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(
                    packageName,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signers = info.signingInfo?.apkContentsSigners
                    ?: info.signingInfo?.signingCertificateHistory
                signers?.forEach { sig ->
                    result.add(sha256Hex(sig.toByteArray()))
                }
            }
            if (result.isEmpty()) {
                @Suppress("DEPRECATION")
                val legacyInfo = pm.getPackageInfo(
                    packageName,
                    android.content.pm.PackageManager.GET_SIGNATURES
                )
                @Suppress("DEPRECATION")
                legacyInfo.signatures?.forEach { sig ->
                    result.add(sha256Hex(sig.toByteArray()))
                }
            }
        } catch (_: Throwable) {}
        return result
    }

    private fun extractPmSigningCertificate(file: File): Pair<String, String>? {
        val pm = context.packageManager
        val signatures = mutableListOf<ByteArray>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signedInfo = pm.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signers = signedInfo?.signingInfo?.apkContentsSigners
                    ?: signedInfo?.signingInfo?.signingCertificateHistory
                signers?.forEach { signatures.add(it.toByteArray()) }
            }
        } catch (_: Throwable) {}

        // Fallback to GET_SIGNATURES on devices/ROMs where GET_SIGNING_CERTIFICATES returns null or throws
        if (signatures.isEmpty()) {
            try {
                @Suppress("DEPRECATION")
                val legacyInfo = pm.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.GET_SIGNATURES
                )
                @Suppress("DEPRECATION")
                legacyInfo?.signatures?.forEach { signatures.add(it.toByteArray()) }
            } catch (_: Throwable) {}
        }

        val firstBytes = signatures.firstOrNull() ?: return null
        val sha = sha256Hex(firstBytes)
        val subject = try {
            val certFactory = java.security.cert.CertificateFactory.getInstance("X.509")
            val x509 = certFactory.generateCertificate(firstBytes.inputStream()) as? java.security.cert.X509Certificate
            x509?.subjectX500Principal?.name.orEmpty()
        } catch (_: Exception) {
            ""
        }
        return sha to subject
    }

    /**
     * Parses the ZIP End of Central Directory (EoCD) and APK Signing Block ("APK Sig Block 42")
     * to detect v2 (0x7109871a), v3 (0xf05368c0), and v3.1 (0x1b93ad61) signatures and extract
     * the X.509 certificate fingerprint directly from the binary block.
     */
    private fun inspectApkSigningBlock(file: File): ParsedSigningBlockInfo {
        val schemes = linkedSetOf<String>()
        var certSha = ""
        var certSubject = ""
        try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val fileSize = raf.length()
                if (fileSize < 22L) return ParsedSigningBlockInfo(emptyList(), "", "")

                val searchLen = minOf(fileSize, 65_557L).toInt()
                val tailOffset = fileSize - searchLen
                val tailBuf = ByteArray(searchLen)
                raf.seek(tailOffset)
                raf.readFully(tailBuf)

                var eocdIndex = -1
                for (i in searchLen - 22 downTo 0) {
                    if (tailBuf[i] == 0x50.toByte() &&
                        tailBuf[i + 1] == 0x4B.toByte() &&
                        tailBuf[i + 2] == 0x05.toByte() &&
                        tailBuf[i + 3] == 0x06.toByte()
                    ) {
                        val commentLen = (tailBuf[i + 20].toInt() and 0xFF) or
                            ((tailBuf[i + 21].toInt() and 0xFF) shl 8)
                        if (i + 22 + commentLen == searchLen) {
                            eocdIndex = i
                            break
                        }
                    }
                }
                if (eocdIndex < 0) return ParsedSigningBlockInfo(emptyList(), "", "")

                val eocdBuf = java.nio.ByteBuffer.wrap(tailBuf, eocdIndex, 22)
                    .slice()
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                val centralDirOffset = eocdBuf.getInt(16).toLong() and 0xFFFFFFFFL
                if (centralDirOffset < 32L || centralDirOffset > fileSize) {
                    return ParsedSigningBlockInfo(emptyList(), "", "")
                }

                // Check 24-byte footer immediately before Central Directory
                val footer = ByteArray(24)
                raf.seek(centralDirOffset - 24L)
                raf.readFully(footer)
                val magic = String(footer, 8, 16, Charsets.US_ASCII)
                if (magic != "APK Sig Block 42") {
                    return ParsedSigningBlockInfo(emptyList(), "", "")
                }

                val footerSize = java.nio.ByteBuffer.wrap(footer, 0, 8)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(0)
                if (footerSize < 24L || footerSize > centralDirOffset) {
                    return ParsedSigningBlockInfo(emptyList(), "", "", hasMalformedBlock = true)
                }

                val blockStart = centralDirOffset - 8L - footerSize
                if (blockStart < 0L) {
                    return ParsedSigningBlockInfo(emptyList(), "", "", hasMalformedBlock = true)
                }

                val headerSizeBuf = ByteArray(8)
                raf.seek(blockStart)
                raf.readFully(headerSizeBuf)
                val headerSize = java.nio.ByteBuffer.wrap(headerSizeBuf)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(0)
                if (headerSize != footerSize) {
                    return ParsedSigningBlockInfo(emptyList(), "", "", hasMalformedBlock = true)
                }

                val pairsLen = (footerSize - 24L).toInt().coerceAtMost(2 * 1024 * 1024)
                val pairsBytes = ByteArray(pairsLen)
                raf.seek(blockStart + 8L)
                raf.readFully(pairsBytes)
                val pairsBuf = java.nio.ByteBuffer.wrap(pairsBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)

                while (pairsBuf.remaining() >= 12) {
                    val pairLen = pairsBuf.getLong()
                    if (pairLen < 4L || pairLen > pairsBuf.remaining()) break
                    val id = pairsBuf.getInt()
                    val valLen = (pairLen - 4L).toInt()
                    val valPos = pairsBuf.position()
                    when (id) {
                        0x7109871a -> {
                            schemes.add("v2")
                            if (certSha.isBlank()) {
                                extractFirstCertFromV2V3Value(pairsBytes, valPos, valLen)?.let {
                                    certSha = it.first
                                    certSubject = it.second
                                }
                            }
                        }
                        0xF05368C0L.toInt() -> {
                            schemes.add("v3")
                            if (certSha.isBlank()) {
                                extractFirstCertFromV2V3Value(pairsBytes, valPos, valLen)?.let {
                                    certSha = it.first
                                    certSubject = it.second
                                }
                            }
                        }
                        0x1b93ad61 -> {
                            schemes.add("v3.1")
                        }
                    }
                    pairsBuf.position(valPos + valLen)
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "APK Signing Block inspect notice: ${e.message}")
        }
        return ParsedSigningBlockInfo(schemes.toList(), certSha, certSubject)
    }

    private fun extractFirstCertFromV2V3Value(data: ByteArray, offset: Int, length: Int): Pair<String, String>? {
        return try {
            val buf = java.nio.ByteBuffer.wrap(data, offset, length).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            if (buf.remaining() < 16) return null
            buf.getInt() // signers length
            buf.getInt() // first signer length
            val signedDataLen = buf.getInt()
            if (signedDataLen <= 0 || signedDataLen > buf.remaining()) return null
            // signedData: [digests (len-prefixed)] [certificates (len-prefixed)] ...
            val digestsLen = buf.getInt()
            if (digestsLen < 0 || digestsLen > buf.remaining()) return null
            buf.position(buf.position() + digestsLen)
            if (buf.remaining() < 8) return null
            val certsLen = buf.getInt()
            if (certsLen <= 4 || certsLen > buf.remaining()) return null
            val firstCertLen = buf.getInt()
            if (firstCertLen <= 0 || firstCertLen > buf.remaining()) return null
            val certBytes = ByteArray(firstCertLen)
            buf.get(certBytes)
            val sha = sha256Hex(certBytes)
            val subject = try {
                val cf = java.security.cert.CertificateFactory.getInstance("X.509")
                val x509 = cf.generateCertificate(certBytes.inputStream()) as? java.security.cert.X509Certificate
                x509?.subjectX500Principal?.name.orEmpty()
            } catch (_: Exception) {
                ""
            }
            sha to subject
        } catch (_: Exception) {
            null
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Verify whether a file is a genuine, uncorrupted Android APK archive.
     */
    fun isValidApk(file: File): Boolean = validateApkArchive(file).isValid

    /**
     * Compute SHA-256 for a given file.
     */
    fun computeSha256(file: File): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            FileInputStream(file).use { fis ->
                var read: Int
                while (fis.read(buffer).also { read = it } != -1) {
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Real cryptographic verification check against the actual APK file stored on this device.
     * Never trusts metadata alone — returns verified ONLY when:
     * 1. Expected SHA-256 is non-blank and NOT the empty-file hash,
     * 2. An actual APK file exists on device in vault / explicitFilePath,
     * 3. Recomputing SHA-256 over the real bytes on disk equals expectedSha256 AND the archive validates.
     */
    fun verifyLocalApkIntegrity(
        packageName: String,
        versionCode: Int,
        expectedSha256: String,
        explicitFilePath: String = ""
    ): ApkVerificationSnapshot {
        val emptyFileSha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        val cleanExpected = expectedSha256.trim()
        if (cleanExpected.isBlank() || cleanExpected.equals(emptyFileSha, ignoreCase = true)) {
            return ApkVerificationSnapshot(
                isVerified = false,
                statusLabel = "NOT VERIFIED",
                expectedSha256 = cleanExpected,
                reason = "Trusted release SHA-256 digest is missing or placeholder."
            )
        }

        val candidates = buildList {
            explicitFilePath.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            if (packageName.isNotBlank() && versionCode > 0) {
                add(File(vaultDir, "${packageName}_v${versionCode}.apk"))
                add(File(vaultDir, "${packageName}_v${versionCode}_${cleanExpected.take(12)}.apk"))
            }
            getCachedApkFile(packageName)?.let { add(it) }
        }.distinctBy { it.absolutePath }

        val realFile = candidates.firstOrNull { it.exists() && it.length() > 1024L }
            ?: return ApkVerificationSnapshot(
                isVerified = false,
                statusLabel = "NOT VERIFIED",
                expectedSha256 = cleanExpected,
                reason = "APK has not been downloaded to this device yet."
            )

        val actualSha = computeSha256(realFile)
        if (!actualSha.equals(cleanExpected, ignoreCase = true)) {
            return ApkVerificationSnapshot(
                isVerified = false,
                statusLabel = "NOT VERIFIED",
                actualSha256 = actualSha,
                expectedSha256 = cleanExpected,
                vaultFilePath = realFile.absolutePath,
                reason = "Computed file SHA-256 does not match trusted release checksum."
            )
        }

        val validation = validateApkArchive(
            file = realFile,
            expectedPackageName = packageName,
            expectedSha256 = cleanExpected,
            enforceDeviceMinSdk = false
        )
        return if (validation.isValid) {
            ApkVerificationSnapshot(
                isVerified = true,
                statusLabel = "VERIFIED",
                actualSha256 = actualSha,
                expectedSha256 = cleanExpected,
                vaultFilePath = realFile.absolutePath,
                reason = "Real file SHA-256 and package signature verified on device."
            )
        } else {
            ApkVerificationSnapshot(
                isVerified = false,
                statusLabel = "NOT VERIFIED",
                actualSha256 = actualSha,
                expectedSha256 = cleanExpected,
                vaultFilePath = realFile.absolutePath,
                reason = validation.reason
            )
        }
    }

    /**
     * Get statistics on the local SuperBase storage vault.
     */
    fun getVaultStats(): SuperBaseVaultStats {
        val files = vaultDir.listFiles { _, name -> name.endsWith(".apk") } ?: emptyArray()
        val totalBytes = files.sumOf { it.length() }
        val sizeMb = String.format("%.2f", totalBytes.toFloat() / (1024f * 1024f)).toFloatOrNull() ?: 0f

        return SuperBaseVaultStats(
            totalApksStored = files.size,
            totalSizeMb = sizeMb,
            vaultDirectory = vaultDir.absolutePath,
            isOnline = true,
            providerName = "MoonAsk SuperBase Cloud Storage"
        )
    }

    /**
     * Locate any cached APK matching the package name in the vault.
     */
    fun getCachedApkFile(packageName: String): File? {
        val files = vaultDir.listFiles { _, name -> name.startsWith(packageName) && name.endsWith(".apk") }
        return files?.maxByOrNull { it.lastModified() }
    }

    /**
     * Clear cached APKs if user requests freeing up disk storage.
     */
    fun clearCache(): Long {
        var freedBytes = 0L
        vaultDir.listFiles()?.forEach { file ->
            freedBytes += file.length()
            file.delete()
        }
        return freedBytes
    }
}
