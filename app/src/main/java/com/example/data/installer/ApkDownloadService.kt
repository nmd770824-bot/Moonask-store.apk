package com.example.data.installer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.example.data.model.StoreApp
import com.example.data.security.ApkSignatureVerificationResult
import com.example.data.security.ApkSignatureVerifier
import com.example.data.storage.InsufficientStorageException
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class ApkPreparationStage(
    val label: String,
    val stepIndex: Int,
    val isActive: Boolean,
    val isTerminal: Boolean
) {
    QUEUED("Queued", 1, isActive = true, isTerminal = false),
    RESOLVING_SOURCE("Resolving APK Source", 1, isActive = true, isTerminal = false),
    DOWNLOADING("Downloading APK", 2, isActive = true, isTerminal = false),
    PAUSED("Paused", 2, isActive = false, isTerminal = false),
    VERIFYING_INTEGRITY("Verifying APK & SHA-256", 3, isActive = true, isTerminal = false),
    STAGING_FILE_PROVIDER("Staging for Installer", 4, isActive = true, isTerminal = false),
    READY_FOR_INSTALL("Ready to Install", 5, isActive = false, isTerminal = false),
    INSTALLING("Installing", 6, isActive = true, isTerminal = false),
    COMPLETED("Installed", 6, isActive = false, isTerminal = true),
    CANCELLED("Cancelled", 0, isActive = false, isTerminal = true),
    FAILED("Failed", 0, isActive = false, isTerminal = true)
}

data class ApkDownloadTaskSnapshot(
    val appId: String,
    val appName: String,
    val packageName: String,
    val versionName: String = "1.0",
    val versionCode: Int = 1,
    val iconUrl: String = "",
    val storagePath: String = "",
    val downloadUrl: String = "",
    val stage: ApkPreparationStage = ApkPreparationStage.QUEUED,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val networkType: String = "Checking...",
    val statusDetail: String = "Waiting in queue...",
    val sha256Verified: Boolean = false,
    val expectedSha256: String = "",
    val calculatedSha256: String = "",
    val releaseId: String = "",
    val expectedSigningCertSha256: String = "",
    val actualSigningCertSha256: String = "",
    val signatureVerified: Boolean = false,
    val preparedApkPath: String = "",
    val preparedContentUri: String = "",
    val errorMessage: String? = null,
    val canRetry: Boolean = false,
    val autoInstall: Boolean = true,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val progressPercent: Int
        get() = (progress * 100f).toInt().coerceIn(0, 100)

    fun formattedTransferBytes(): String {
        val dlMb = downloadedBytes / (1024f * 1024f)
        val totalMb = totalBytes / (1024f * 1024f)
        return if (totalBytes > 0L) {
            String.format(Locale.US, "%.1f MB / %.1f MB", dlMb, totalMb)
        } else if (downloadedBytes > 0L) {
            String.format(Locale.US, "%.1f MB", dlMb)
        } else {
            "Calculating size..."
        }
    }

    fun formattedSpeed(): String {
        return NetworkDataMonitor.formatSpeed(speedBytesPerSec)
    }

    fun formattedEta(): String {
        if (etaSeconds <= 0L) return ""
        return when {
            etaSeconds < 60L -> "~${etaSeconds}s left"
            etaSeconds < 3600L -> "~${etaSeconds / 60L}m ${etaSeconds % 60L}s left"
            else -> "~${etaSeconds / 3600L}h ${(etaSeconds % 3600L) / 60L}m left"
        }
    }
}

/**
 * Thread-safe global registry for all MoonAsk Cloud Vault / HTTP APK download & preparation tasks.
 * Keeps UI overlays, AppDetailsScreen, DownloadManagerModalSheet, and notifications synchronized.
 */
object ApkDownloadRegistry {
    private val _tasks = MutableStateFlow<Map<String, ApkDownloadTaskSnapshot>>(emptyMap())
    val tasks: StateFlow<Map<String, ApkDownloadTaskSnapshot>> = _tasks.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun getSnapshot(appId: String): ApkDownloadTaskSnapshot? = _tasks.value[appId]

    fun upsert(snapshot: ApkDownloadTaskSnapshot) {
        _tasks.value = _tasks.value + (snapshot.appId to snapshot.copy(updatedAtMs = System.currentTimeMillis()))
    }

    fun update(appId: String, transform: (ApkDownloadTaskSnapshot) -> ApkDownloadTaskSnapshot) {
        val current = _tasks.value[appId] ?: return
        _tasks.value = _tasks.value + (appId to transform(current).copy(updatedAtMs = System.currentTimeMillis()))
    }

    fun remove(appId: String) {
        activeJobs.remove(appId)
        _tasks.value = _tasks.value - appId
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filterValues { !it.stage.isTerminal }
    }

    @VisibleForTesting
    internal fun resetForTest() {
        activeJobs.values.forEach { runCatching { it.cancel() } }
        activeJobs.clear()
        _tasks.value = emptyMap()
    }

    internal fun bindJob(appId: String, job: Job) {
        activeJobs[appId] = job
    }

    internal fun unbindJob(appId: String) {
        activeJobs.remove(appId)
    }

    fun pause(appId: String): Boolean {
        val current = _tasks.value[appId] ?: return false
        if (current.stage == ApkPreparationStage.DOWNLOADING) {
            upsert(
                current.copy(
                    stage = ApkPreparationStage.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = "Download paused at ${current.progressPercent}%"
                )
            )
            return true
        }
        return false
    }

    fun resume(appId: String): Boolean {
        val current = _tasks.value[appId] ?: return false
        if (current.stage == ApkPreparationStage.PAUSED) {
            upsert(
                current.copy(
                    stage = ApkPreparationStage.DOWNLOADING,
                    statusDetail = "Resuming download...",
                    errorMessage = null
                )
            )
            return true
        }
        return false
    }

    fun cancel(appId: String) {
        try {
            activeJobs.remove(appId)?.cancel()
        } catch (_: Exception) {
        }
        SuperApkStorageManager.cancelActiveDownload(appId)
        val current = _tasks.value[appId]
        if (current != null) {
            upsert(
                current.copy(
                    stage = ApkPreparationStage.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = "Download cancelled",
                    canRetry = true
                )
            )
        }
        PackageInstallerManager.instance?.updateState(appId, DownloadInstallState.Idle)
    }

    fun estimateEtaSeconds(downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long): Long {
        if (totalBytes <= 0L || speedBytesPerSec <= 0L || downloadedBytes >= totalBytes) return -1L
        val remaining = (totalBytes - downloadedBytes).coerceAtLeast(0L)
        return (remaining / speedBytesPerSec).coerceAtLeast(1L)
    }
}

/**
 * Android Foreground Download & Preparation Service powered by MoonAsk Cloud Vault & HTTP Range Streams.
 */
class ApkDownloadService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): ApkDownloadService = this@ApkDownloadService
    }

    private val binder = LocalBinder()
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + serviceJob)
    private val storageManager by lazy { SuperApkStorageManager(applicationContext) }
    private val silentInstaller by lazy { SilentPackageInstaller(applicationContext) }

    companion object {
        private const val TAG = "MoonAskDownloadSvc"
        const val CHANNEL_ID = "moonask_apk_download_channel"
        const val NOTIFICATION_ID = 2042

        const val ACTION_START_DOWNLOAD = "com.moonask.store.action.APK_START_DOWNLOAD"
        const val ACTION_PAUSE_DOWNLOAD = "com.moonask.store.action.APK_PAUSE_DOWNLOAD"
        const val ACTION_RESUME_DOWNLOAD = "com.moonask.store.action.APK_RESUME_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "com.moonask.store.action.APK_CANCEL_DOWNLOAD"
        const val ACTION_RETRY_DOWNLOAD = "com.moonask.store.action.APK_RETRY_DOWNLOAD"

        const val EXTRA_APP_ID = "extra_app_id"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_VERSION_NAME = "extra_version_name"
        const val EXTRA_VERSION_CODE = "extra_version_code"
        const val EXTRA_ICON_URL = "extra_icon_url"
        const val EXTRA_DOWNLOAD_URL = "extra_download_url"
        const val EXTRA_STORAGE_PATH = "extra_storage_path"
        const val EXTRA_LOCAL_PATH = "extra_local_path"
        const val EXTRA_LOCAL_URI = "extra_local_uri"
        const val EXTRA_EXPECTED_SHA256 = "extra_expected_sha256"
        const val EXTRA_EXPECTED_SIZE_BYTES = "extra_expected_size_bytes"
        const val EXTRA_AUTO_INSTALL = "extra_auto_install"
        const val EXTRA_RELEASE_ID = "extra_release_id"
        const val EXTRA_EXPECTED_SIGNING_CERT_SHA256 = "extra_expected_signing_cert_sha256"

        fun startDownload(
            context: Context,
            app: StoreApp,
            autoInstall: Boolean = true
        ) {
            val targetVersionCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode
            startDownload(
                context = context,
                appId = app.id,
                appName = app.name,
                packageName = app.packageName,
                versionName = app.versionName,
                versionCode = targetVersionCode,
                iconUrl = app.iconUrl,
                downloadUrl = app.apkDownloadUrl,
                storagePath = app.apkStoragePath,
                localPath = app.localApkPath,
                localUri = app.localApkUri,
                expectedSha256 = app.sha256Checksum,
                expectedSizeBytes = app.fileSizeBytes,
                autoInstall = autoInstall,
                releaseId = app.currentReleaseId,
                expectedSigningCertSha256 = app.signingCertSha256
            )
        }

        fun startDownload(
            context: Context,
            appId: String,
            appName: String,
            packageName: String,
            versionName: String = "1.0",
            versionCode: Int = 1,
            iconUrl: String = "",
            downloadUrl: String = "",
            storagePath: String = "",
            localPath: String = "",
            localUri: String = "",
            expectedSha256: String = "",
            expectedSizeBytes: Long = 0L,
            autoInstall: Boolean = true,
            releaseId: String = "",
            expectedSigningCertSha256: String = ""
        ) {
            ApkDownloadRegistry.upsert(
                ApkDownloadTaskSnapshot(
                    appId = appId,
                    appName = appName,
                    packageName = packageName,
                    versionName = versionName,
                    versionCode = versionCode,
                    iconUrl = iconUrl,
                    storagePath = storagePath,
                    downloadUrl = downloadUrl,
                    stage = ApkPreparationStage.QUEUED,
                    totalBytes = expectedSizeBytes,
                    networkType = NetworkDataMonitor.getActiveNetworkType(context),
                    statusDetail = "Queued for APK download...",
                    expectedSha256 = expectedSha256,
                    releaseId = releaseId,
                    expectedSigningCertSha256 = expectedSigningCertSha256,
                    autoInstall = autoInstall
                )
            )

            val intent = Intent(context, ApkDownloadService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_APP_ID, appId)
                putExtra(EXTRA_APP_NAME, appName)
                putExtra(EXTRA_PACKAGE_NAME, packageName)
                putExtra(EXTRA_VERSION_NAME, versionName)
                putExtra(EXTRA_VERSION_CODE, versionCode)
                putExtra(EXTRA_ICON_URL, iconUrl)
                putExtra(EXTRA_DOWNLOAD_URL, downloadUrl)
                putExtra(EXTRA_STORAGE_PATH, storagePath)
                putExtra(EXTRA_LOCAL_PATH, localPath)
                putExtra(EXTRA_LOCAL_URI, localUri)
                putExtra(EXTRA_EXPECTED_SHA256, expectedSha256)
                putExtra(EXTRA_EXPECTED_SIZE_BYTES, expectedSizeBytes)
                putExtra(EXTRA_AUTO_INSTALL, autoInstall)
                putExtra(EXTRA_RELEASE_ID, releaseId)
                putExtra(EXTRA_EXPECTED_SIGNING_CERT_SHA256, expectedSigningCertSha256)
            }
            dispatchServiceIntent(context, intent, appId)
        }

        fun pauseDownload(context: Context, appId: String) {
            ApkDownloadRegistry.pause(appId)
            val intent = Intent(context, ApkDownloadService::class.java).apply {
                action = ACTION_PAUSE_DOWNLOAD
                putExtra(EXTRA_APP_ID, appId)
            }
            runCatching { context.startService(intent) }
        }

        fun resumeDownload(context: Context, appId: String) {
            if (!ApkDownloadRegistry.resume(appId)) {
                val snap = ApkDownloadRegistry.getSnapshot(appId) ?: return
                startDownload(
                    context = context,
                    appId = snap.appId,
                    appName = snap.appName,
                    packageName = snap.packageName,
                    versionName = snap.versionName,
                    versionCode = snap.versionCode,
                    iconUrl = snap.iconUrl,
                    downloadUrl = snap.downloadUrl,
                    storagePath = snap.storagePath,
                    expectedSha256 = snap.expectedSha256.ifBlank { snap.calculatedSha256 },
                    expectedSizeBytes = snap.totalBytes,
                    autoInstall = snap.autoInstall,
                    releaseId = snap.releaseId,
                    expectedSigningCertSha256 = snap.expectedSigningCertSha256
                )
            }
        }

        fun cancelDownload(context: Context, appId: String) {
            ApkDownloadRegistry.cancel(appId)
            val intent = Intent(context, ApkDownloadService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
                putExtra(EXTRA_APP_ID, appId)
            }
            runCatching { context.startService(intent) }
        }

        private fun dispatchServiceIntent(context: Context, intent: Intent, appId: String) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        context.startForegroundService(intent)
                    } catch (fgEx: Exception) {
                        Log.w(TAG, "startForegroundService failed (${fgEx.message}), attempting startService fallback")
                        context.startService(intent)
                    }
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to start ApkDownloadService: ${e.message}", e)
                ApkDownloadRegistry.update(appId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        errorMessage = "Could not start download service: ${e.localizedMessage ?: "Background launch restricted"}",
                        statusDetail = "Service launch failed",
                        canRetry = true
                    )
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = e.localizedMessage ?: "Failed to start download service",
                        errorType = InstallErrorType.DOWNLOAD_FAILED
                    )
                )
            }
        }

        @VisibleForTesting
        internal fun resolveSourceCandidates(
            storagePath: String,
            downloadUrl: String
        ): List<String> {
            return listOf(downloadUrl.trim(), storagePath.trim())
                .filter { it.isNotBlank() }
                .distinct()
        }

        @VisibleForTesting
        internal fun prepareApkFileForInstall(
            context: Context,
            storageManager: SuperApkStorageManager,
            rawApkFile: File,
            packageName: String,
            expectedVersionCode: Int,
            expectedSha256: String,
            expectedSigningCertSha256: String = ""
        ): Result<PreparedApkArtifact> {
            val normalizedExpectedSha = if (
                expectedSha256.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true)
            ) "" else expectedSha256

            val validation = storageManager.validateApkArchive(
                file = rawApkFile,
                expectedPackageName = packageName,
                expectedSha256 = normalizedExpectedSha,
                enforceDeviceMinSdk = false
            )
            if (!validation.isValid) {
                return Result.failure(SecurityException(validation.reason))
            }

            if (normalizedExpectedSha.isNotBlank() &&
                expectedVersionCode > 0 &&
                validation.versionCode > 0 &&
                validation.versionCode != expectedVersionCode
            ) {
                return Result.failure(
                    IllegalStateException("Version mismatch: downloaded v${validation.versionCode}, expected v$expectedVersionCode.")
                )
            }

            val signatureVerifier = ApkSignatureVerifier(context, storageManager)
            val sigResult = signatureVerifier.verifyApkSignature(
                apkFile = rawApkFile,
                expectedReleaseCertSha256 = expectedSigningCertSha256,
                expectedPackageName = packageName,
                requireExpectedHash = false,
                releaseSource = "release_metadata"
            )
            if (!sigResult.isAllowedToInstall) {
                return Result.failure(SecurityException(sigResult.failureMessage))
            }

            val stagedFile = storageManager.ensureFileInFileProviderRoot(rawApkFile)

            val sha256 = validation.sha256.ifBlank { storageManager.computeSha256(stagedFile) }
            val verifiedCert = when (sigResult) {
                is ApkSignatureVerificationResult.Verified -> sigResult.matchedCertSha256
                is ApkSignatureVerificationResult.VerifiedSelfSignedOnly -> sigResult.certSha256
                else -> validation.signingCertSha256
            }
            val authority = "${context.packageName}.provider"
            val contentUri = try {
                FileProvider.getUriForFile(context, authority, stagedFile)
            } catch (e: Exception) {
                return Result.failure(
                    IllegalStateException("FileProvider failed to resolve content:// URI: ${e.localizedMessage ?: e.javaClass.simpleName}", e)
                )
            }

            return Result.success(
                PreparedApkArtifact(
                    apkFile = stagedFile,
                    contentUri = contentUri,
                    packageName = validation.packageName.ifBlank { packageName },
                    versionName = validation.versionName,
                    versionCode = validation.versionCode.takeIf { it > 0 } ?: expectedVersionCode,
                    sha256 = sha256,
                    signingCertSha256 = verifiedCert,
                    fileSizeBytes = stagedFile.length()
                )
            )
        }
    }

    data class PreparedApkArtifact(
        val apkFile: File,
        val contentUri: Uri,
        val packageName: String,
        val versionName: String,
        val versionCode: Int,
        val sha256: String,
        val signingCertSha256: String,
        val fileSizeBytes: Long
    )

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_DOWNLOAD -> {
                val appId = intent.getStringExtra(EXTRA_APP_ID).orEmpty()
                if (appId.isNotBlank()) {
                    ApkDownloadRegistry.pause(appId)
                    ApkDownloadRegistry.getSnapshot(appId)?.let { snap ->
                        updateNotification(snap.appName, snap.statusDetail, snap.progressPercent, appId)
                    }
                }
            }
            ACTION_RESUME_DOWNLOAD -> {
                val appId = intent.getStringExtra(EXTRA_APP_ID).orEmpty()
                if (appId.isNotBlank()) {
                    resumeDownload(applicationContext, appId)
                }
            }
            ACTION_CANCEL_DOWNLOAD -> {
                val appId = intent.getStringExtra(EXTRA_APP_ID).orEmpty()
                if (appId.isNotBlank()) {
                    ApkDownloadRegistry.cancel(appId)
                }
                stopForegroundIfIdle(startId)
            }
            ACTION_START_DOWNLOAD, ACTION_RETRY_DOWNLOAD -> {
                val appId = intent.getStringExtra(EXTRA_APP_ID) ?: return START_NOT_STICKY
                val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "Application"
                val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: "com.moonask.app"
                val versionName = intent.getStringExtra(EXTRA_VERSION_NAME) ?: "1.0"
                val versionCode = intent.getIntExtra(EXTRA_VERSION_CODE, 1)
                val iconUrl = intent.getStringExtra(EXTRA_ICON_URL).orEmpty()
                val downloadUrl = intent.getStringExtra(EXTRA_DOWNLOAD_URL).orEmpty()
                val storagePath = intent.getStringExtra(EXTRA_STORAGE_PATH).orEmpty()
                val localPath = intent.getStringExtra(EXTRA_LOCAL_PATH).orEmpty()
                val localUri = intent.getStringExtra(EXTRA_LOCAL_URI).orEmpty()
                val expectedSha256 = intent.getStringExtra(EXTRA_EXPECTED_SHA256).orEmpty()
                val expectedSizeBytes = intent.getLongExtra(EXTRA_EXPECTED_SIZE_BYTES, 0L)
                val autoInstall = intent.getBooleanExtra(EXTRA_AUTO_INSTALL, true)
                val releaseId = intent.getStringExtra(EXTRA_RELEASE_ID).orEmpty()
                val expectedSigningCertSha256 = intent.getStringExtra(EXTRA_EXPECTED_SIGNING_CERT_SHA256).orEmpty()

                promoteForegroundNotification(appName, "Preparing APK download...", 0, appId)

                val job = scope.launch {
                    try {
                        executeDownloadAndPrepare(
                            appId = appId,
                            appName = appName,
                            packageName = packageName,
                            versionName = versionName,
                            versionCode = versionCode,
                            iconUrl = iconUrl,
                            downloadUrl = downloadUrl,
                            storagePath = storagePath,
                            localPath = localPath,
                            localUri = localUri,
                            expectedSha256 = expectedSha256,
                            expectedSizeBytes = expectedSizeBytes,
                            autoInstall = autoInstall,
                            releaseId = releaseId,
                            expectedSigningCertSha256 = expectedSigningCertSha256
                        )
                    } finally {
                        ApkDownloadRegistry.unbindJob(appId)
                        stopForegroundIfIdle(startId)
                    }
                }
                ApkDownloadRegistry.bindJob(appId, job)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun executeDownloadAndPrepare(
        appId: String,
        appName: String,
        packageName: String,
        versionName: String,
        versionCode: Int,
        iconUrl: String,
        downloadUrl: String,
        storagePath: String,
        localPath: String,
        localUri: String,
        expectedSha256: String,
        expectedSizeBytes: Long,
        autoInstall: Boolean,
        releaseId: String = "",
        expectedSigningCertSha256: String = ""
    ) {
        val manager = PackageInstallerManager.instance
        val networkType = NetworkDataMonitor.getActiveNetworkType(applicationContext)
        val bucket = SuperApkStorageManager.getConfiguredStorageBucket()

        ApkDownloadRegistry.upsert(
            ApkDownloadTaskSnapshot(
                appId = appId,
                appName = appName,
                packageName = packageName,
                versionName = versionName,
                versionCode = versionCode,
                iconUrl = iconUrl,
                storagePath = storagePath,
                downloadUrl = downloadUrl,
                stage = ApkPreparationStage.RESOLVING_SOURCE,
                totalBytes = expectedSizeBytes,
                networkType = networkType,
                statusDetail = "Resolving APK source...",
                expectedSha256 = expectedSha256,
                releaseId = releaseId,
                expectedSigningCertSha256 = expectedSigningCertSha256,
                autoInstall = autoInstall
            )
        )
        manager?.updateState(appId, DownloadInstallState.CheckingFile("Resolving APK source..."))

        try {
            val firestoreMetadata = if (com.example.data.firebase.FirebaseStoreManager.isAvailable(applicationContext)) {
                com.example.data.firebase.FirebaseStoreService
                    .fetchAppMetadataForDownload(appId, applicationContext)
                    .getOrNull()
            } else {
                null
            }
            val resolvedSha256 = firestoreMetadata?.sha256Checksum?.takeIf {
                it.isNotBlank() && !it.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true)
            } ?: expectedSha256
            val resolvedDownloadUrl = downloadUrl.ifBlank { firestoreMetadata?.apkDownloadUrl.orEmpty() }
            val resolvedStoragePath = storagePath.ifBlank { firestoreMetadata?.apkStoragePath.orEmpty() }
            val resolvedCertSha256 = expectedSigningCertSha256.ifBlank { firestoreMetadata?.signingCertSha256.orEmpty() }
            val resolvedVersionCode = firestoreMetadata?.resolvedPublishedVersionCode?.takeIf { it > 0 } ?: versionCode

            val effectiveSource = localPath.ifBlank { resolvedDownloadUrl.ifBlank { resolvedStoragePath } }
            val hasVerifiedCached = storageManager.getCachedApkFile(packageName)?.let { cached ->
                cached.exists() && storageManager.validateApkArchive(cached, expectedPackageName = packageName, expectedSha256 = resolvedSha256).isValid
            } == true
            val hasLocalFile = localPath.isNotBlank() && File(localPath).let { it.exists() && it.length() > 1024L }
            val isBundledAssetSource = effectiveSource.startsWith("asset://companion_apks/", ignoreCase = true) ||
                effectiveSource.startsWith("content://", ignoreCase = true) ||
                localUri.startsWith("content://", ignoreCase = true)

            if (!hasVerifiedCached && !hasLocalFile && !isBundledAssetSource) {
                val reachability = storageManager.checkApkUrlReachable(
                    urlOrPath = effectiveSource,
                    storagePathHint = resolvedStoragePath,
                    expectedSizeBytes = expectedSizeBytes,
                    appId = appId
                )
                if (!reachability.isReachable) {
                    val failMsg = reachability.message.ifBlank {
                        "APK download source unreachable (status=${reachability.status}, HTTP ${reachability.httpCode})."
                    }
                    Log.e(TAG, "HEAD/Range check failed for $appId ($packageName): $failMsg")
                    ApkDownloadRegistry.update(appId) {
                        it.copy(
                            stage = ApkPreparationStage.FAILED,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            statusDetail = when (reachability.status) {
                                com.example.data.storage.ApkReachabilityStatus.MISSING -> "APK file missing in storage"
                                com.example.data.storage.ApkReachabilityStatus.PERMISSION_DENIED -> "Storage permission denied"
                                com.example.data.storage.ApkReachabilityStatus.NETWORK -> "Network unreachable"
                                else -> "Source unavailable"
                            },
                            errorMessage = failMsg,
                            canRetry = true
                        )
                    }
                    manager?.updateState(
                        appId,
                        DownloadInstallState.Error(failMsg, InstallErrorType.DOWNLOAD_FAILED, canRetry = true)
                    )
                    updateNotification(appName, "Download source unavailable", 0, appId)
                    return
                }
            }

            val rawApkFile = storageManager.downloadOrRetrieveApk(
                urlOrPath = effectiveSource,
                expectedSha256 = resolvedSha256,
                packageName = packageName,
                versionCode = resolvedVersionCode,
                appId = appId,
                expectedSizeBytes = expectedSizeBytes,
                storagePathHint = resolvedStoragePath,
                localUri = localUri,
                onProgressWithSpeed = { prog, downloaded, total, speed ->
                    val eta = ApkDownloadRegistry.estimateEtaSeconds(downloaded, total, speed)
                    val usageText = NetworkDataMonitor.formatDataUsage(downloaded, total, networkType)
                    val speedText = NetworkDataMonitor.formatSpeed(speed)
                    ApkDownloadRegistry.update(appId) {
                        it.copy(
                            stage = ApkPreparationStage.DOWNLOADING,
                            progress = prog,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            speedBytesPerSec = speed,
                            etaSeconds = eta,
                            statusDetail = if (speedText.isNotBlank()) "Downloading • $speedText" else "Downloading APK..."
                        )
                    }
                    manager?.updateState(
                        appId,
                        DownloadInstallState.Downloading(
                            progress = prog,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            networkType = networkType,
                            dataUsageText = usageText,
                            speedBytesPerSec = speed,
                            speedText = speedText
                        )
                    )
                    updateNotification(appName, "Downloading ${(prog * 100).toInt()}% • $usageText", (prog * 100).toInt(), appId)
                }
            )

            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.VERIFYING_INTEGRITY,
                    progress = 1f,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = "Verifying APK integrity, SHA-256 & digital signature..."
                )
            }
            manager?.updateState(
                appId,
                DownloadInstallState.VerifyingChecksum(
                    calculatedSha = "",
                    stageText = "Verifying APK integrity & release signing certificate..."
                )
            )
            updateNotification(appName, "Verifying APK & signature...", 100, appId)

            val cacheDir = File(applicationContext.cacheDir, "moonask_apk_cache").apply {
                if (!exists()) mkdirs()
            }
            val cachedCopy = File(
                cacheDir,
                "${packageName.ifBlank { appId }}_v${resolvedVersionCode}.apk".replace(Regex("[^a-zA-Z0-9._-]"), "_")
            )
            runCatching {
                if (rawApkFile.exists() && rawApkFile.canonicalPath != cachedCopy.canonicalPath) {
                    rawApkFile.copyTo(cachedCopy, overwrite = true)
                }
            }

            val preparedResult = prepareApkFileForInstall(
                context = applicationContext,
                storageManager = storageManager,
                rawApkFile = rawApkFile,
                packageName = packageName,
                expectedVersionCode = resolvedVersionCode,
                expectedSha256 = resolvedSha256,
                expectedSigningCertSha256 = resolvedCertSha256
            )

            if (preparedResult.isFailure) {
                runCatching { rawApkFile.delete() }
                runCatching { storageManager.getCachedApkFile(packageName)?.delete() }
                val err = preparedResult.exceptionOrNull() ?: SecurityException("APK verification failed.")
                val rawErrMsg = err.localizedMessage ?: "Downloaded APK failed verification."
                val installErrType = when {
                    rawErrMsg.contains("SHA-256", ignoreCase = true) ||
                        rawErrMsg.contains("checksum", ignoreCase = true) ||
                        rawErrMsg.contains("Corrupted", ignoreCase = true) -> InstallErrorType.SHA256_MISMATCH
                    rawErrMsg.contains("signature", ignoreCase = true) ||
                        rawErrMsg.contains("signing", ignoreCase = true) ||
                        rawErrMsg.contains("certificate", ignoreCase = true) -> InstallErrorType.SIGNATURE_CONFLICT
                    rawErrMsg.contains("API", ignoreCase = true) -> InstallErrorType.INCOMPATIBLE_SDK
                    else -> InstallErrorType.INVALID_APK
                }
                val errMsg = if (installErrType == InstallErrorType.SHA256_MISMATCH &&
                    !rawErrMsg.contains("Corrupted download", ignoreCase = true)
                ) {
                    "Corrupted download: $rawErrMsg"
                } else {
                    rawErrMsg
                }
                ApkDownloadRegistry.update(appId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Verification failed",
                        errorMessage = errMsg,
                        canRetry = installErrType != InstallErrorType.SIGNATURE_CONFLICT
                    )
                }
                manager?.updateState(
                    appId,
                    DownloadInstallState.Error(errMsg, installErrType, canRetry = installErrType != InstallErrorType.SIGNATURE_CONFLICT)
                )
                manager?.notifyDownloadFailed(
                    appId = appId,
                    packageName = packageName,
                    releaseId = releaseId,
                    versionCode = versionCode,
                    versionName = versionName,
                    status = if (installErrType == InstallErrorType.SIGNATURE_CONFLICT) "SIGNATURE_REJECTED" else "FAILED",
                    reason = errMsg
                )
                updateNotification(appName, "Verification failed", 0, appId)
                return
            }

            val prepared = preparedResult.getOrThrow()

            val signatureVerifier = ApkSignatureVerifier(applicationContext, storageManager)
            val sigVerification = signatureVerifier.verifyCompletedDownloadBeforeInstall(
                apkFile = prepared.apkFile,
                appId = appId,
                packageName = prepared.packageName,
                releaseId = releaseId,
                versionCode = prepared.versionCode,
                cachedExpectedCertSha256 = expectedSigningCertSha256,
                requireExpectedHash = false,
                deleteOnFailure = true
            )
            if (!sigVerification.isAllowedToInstall) {
                runCatching { rawApkFile.delete() }
                val sigMsg = sigVerification.failureMessage.ifBlank {
                    "APK digital signature does not match trusted release certificate."
                }
                ApkDownloadRegistry.update(appId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        signatureVerified = false,
                        statusDetail = "Signature verification failed",
                        errorMessage = sigMsg,
                        canRetry = false
                    )
                }
                manager?.updateState(
                    appId,
                    DownloadInstallState.Error(sigMsg, InstallErrorType.SIGNATURE_CONFLICT, canRetry = false)
                )
                manager?.notifyDownloadFailed(
                    appId = appId,
                    packageName = prepared.packageName,
                    releaseId = releaseId,
                    versionCode = prepared.versionCode,
                    versionName = prepared.versionName,
                    status = "SIGNATURE_REJECTED",
                    reason = sigMsg
                )
                updateNotification(appName, "Signature verification failed", 0, appId)
                return
            }

            val finalCertSha = when (sigVerification) {
                is ApkSignatureVerificationResult.Verified -> sigVerification.matchedCertSha256
                is ApkSignatureVerificationResult.VerifiedSelfSignedOnly -> sigVerification.certSha256
                else -> prepared.signingCertSha256
            }
            val verifiedAgainstRelease = sigVerification is ApkSignatureVerificationResult.Verified

            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.STAGING_FILE_PROVIDER,
                    sha256Verified = true,
                    calculatedSha256 = prepared.sha256,
                    actualSigningCertSha256 = finalCertSha,
                    signatureVerified = true,
                    statusDetail = "Staging APK with FileProvider..."
                )
            }

            val readyState = DownloadInstallState.ReadyToInstall(
                apkFile = prepared.apkFile,
                apkUri = prepared.contentUri,
                packageName = prepared.packageName,
                versionName = prepared.versionName,
                versionCode = prepared.versionCode,
                sha256 = prepared.sha256,
                signingCertSha256 = finalCertSha
            )
            manager?.updateState(appId, readyState)
            manager?.notifyDownloadPrepared(
                appId = appId,
                packageName = prepared.packageName,
                releaseId = releaseId,
                versionCode = prepared.versionCode,
                versionName = prepared.versionName,
                sha256 = prepared.sha256,
                signingCertSha256 = finalCertSha,
                signatureVerified = verifiedAgainstRelease || finalCertSha.isNotBlank(),
                localApkPath = prepared.apkFile.absolutePath,
                fileSizeBytes = prepared.fileSizeBytes
            )

            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.READY_FOR_INSTALL,
                    progress = 1f,
                    downloadedBytes = prepared.fileSizeBytes,
                    totalBytes = prepared.fileSizeBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    sha256Verified = true,
                    calculatedSha256 = prepared.sha256,
                    actualSigningCertSha256 = finalCertSha,
                    signatureVerified = true,
                    preparedApkPath = prepared.apkFile.absolutePath,
                    preparedContentUri = prepared.contentUri.toString(),
                    statusDetail = "APK & digital signature verified — ready for Android installer",
                    errorMessage = null
                )
            }
            updateNotification(appName, "Verified & ready to install", 100, appId)

            if (autoInstall) {
                dispatchPreparedToInstaller(appId, appName, prepared.copy(signingCertSha256 = finalCertSha))
            }
        } catch (ce: CancellationException) {
            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = "Download cancelled",
                    canRetry = true
                )
            }
            manager?.updateState(appId, DownloadInstallState.Idle)
        } catch (ise: InsufficientStorageException) {
            val msg = ise.localizedMessage ?: "Insufficient storage space on device."
            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = "Low device storage",
                    errorMessage = msg,
                    canRetry = true
                )
            }
            manager?.updateState(appId, DownloadInstallState.Error(msg, InstallErrorType.INSUFFICIENT_STORAGE))
            updateNotification(appName, "Insufficient storage space", 0, appId)
        } catch (e: Exception) {
            val msg = SuperApkStorageManager.diagnoseStorageException(e, bucket, storagePath.ifBlank { downloadUrl })
            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = "Download failed",
                    errorMessage = msg,
                    canRetry = true
                )
            }
            manager?.updateState(
                appId,
                DownloadInstallState.Error(msg, InstallErrorType.DOWNLOAD_FAILED, canRetry = true)
            )
            updateNotification(appName, "Download failed", 0, appId)
        }
    }

    private suspend fun dispatchPreparedToInstaller(
        appId: String,
        appName: String,
        prepared: PreparedApkArtifact
    ) {
        val manager = PackageInstallerManager.instance
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !applicationContext.packageManager.canRequestPackageInstalls()) {
            manager?.markPendingPermissionInstall(appId, prepared.apkFile)
            withContext(Dispatchers.Main) {
                manager?.showPermissionDialog?.value = true
            }
            val msg = "Permission required: Enable 'Allow from this source' in Settings to install $appName."
            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.READY_FOR_INSTALL,
                    statusDetail = "Prepared — allow 'Install unknown apps' to finish",
                    errorMessage = msg,
                    canRetry = true
                )
            }
            manager?.updateState(
                appId,
                DownloadInstallState.Error(msg, InstallErrorType.INSTALL_PERMISSION_REQUIRED, canRetry = true)
            )
            return
        }

        ApkDownloadRegistry.update(appId) {
            it.copy(
                stage = ApkPreparationStage.INSTALLING,
                statusDetail = "Launching Android Package Installer..."
            )
        }
        manager?.updateState(appId, DownloadInstallState.Installing(0.5f, silentMode = true))

        val sessionStarted = silentInstaller.installApkSilently(
            appId = appId,
            packageName = prepared.packageName,
            apkFile = prepared.apkFile
        )

        if (!sessionStarted) {
            if (manager == null) {
                ApkInstallerService(applicationContext).launchFileProviderInstaller(
                    apkFile = prepared.apkFile,
                    resolvedUri = prepared.contentUri,
                    appName = appName,
                    packageName = prepared.packageName
                )
            } else {
                withContext(Dispatchers.Main) {
                    manager.updateState(
                        appId,
                        DownloadInstallState.PromptingInstaller(
                            confirmIntent = null,
                            apkUri = prepared.contentUri,
                            apkFile = prepared.apkFile,
                            packageName = prepared.packageName,
                            confirmLaunched = false
                        )
                    )
                }
            }
            updateNotification(appName, "Ready to install • Tap to confirm", 100, appId)
        }
    }

    private fun promoteForegroundNotification(appName: String, message: String, progress: Int, appId: String) {
        val notification = buildNotification(appName, message, progress, appId)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                androidx.core.app.ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "startForeground notice: ${e.message}")
        }
    }

    private fun stopForegroundIfIdle(startId: Int) {
        val hasTransferInFlight = ApkDownloadRegistry.tasks.value.values.any {
            it.stage == ApkPreparationStage.QUEUED ||
                it.stage == ApkPreparationStage.RESOLVING_SOURCE ||
                it.stage == ApkPreparationStage.DOWNLOADING ||
                it.stage == ApkPreparationStage.VERIFYING_INTEGRITY ||
                it.stage == ApkPreparationStage.STAGING_FILE_PROVIDER
        }
        if (!hasTransferInFlight) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
            stopSelf(startId)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "APK Download Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Tracks APK downloads and installer preparation progress"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(appName: String, message: String, progress: Int, appId: String): Notification {
        val cancelIntent = Intent(this, ApkDownloadService::class.java).apply {
            action = ACTION_CANCEL_DOWNLOAD
            putExtra(EXTRA_APP_ID, appId)
        }
        val cancelFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val cancelPendingIntent = PendingIntent.getService(this, appId.hashCode(), cancelIntent, cancelFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MoonAsk Store • $appName")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(appName: String, message: String, progress: Int, appId: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(appName, message, progress, appId))
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
