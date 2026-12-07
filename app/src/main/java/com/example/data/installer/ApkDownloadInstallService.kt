package com.example.data.installer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.example.data.storage.ApkValidationError
import com.example.data.storage.InsufficientStorageException
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Android Service dedicated to downloading and installing APK files using Android's PackageInstaller API.
 * Handles background resumable downloading, SHA-256 + signing certificate verification,
 * PackageInstaller session creation, and fallback to system package installer when needed.
 */
class ApkDownloadInstallService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private val superStorageManager by lazy { SuperApkStorageManager(applicationContext) }
    private val silentInstaller by lazy { SilentPackageInstaller(applicationContext) }
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()

    companion object {
        const val CHANNEL_ID = "moonask_download_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_DOWNLOAD = "com.moonask.store.action.START_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "com.moonask.store.action.CANCEL_DOWNLOAD"
        const val EXTRA_APP_ID = "extra_app_id"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_DOWNLOAD_URL = "extra_download_url"
        const val EXTRA_LOCAL_PATH = "extra_local_path"
        const val EXTRA_LOCAL_URI = "extra_local_uri"
        const val EXTRA_VERSION_CODE = "extra_version_code"
        const val EXTRA_EXPECTED_SHA256 = "extra_expected_sha256"
        const val EXTRA_STORAGE_PATH_HINT = "extra_storage_path_hint"
        const val EXTRA_EXPECTED_SIZE_BYTES = "extra_expected_size_bytes"
        const val EXTRA_RELEASE_ID = "extra_release_id"
        const val EXTRA_EXPECTED_SIGNING_CERT_SHA256 = "extra_expected_signing_cert_sha256"

        private const val TAG = "ApkDownloadService"

        fun startDownload(
            context: Context,
            appId: String,
            appName: String,
            packageName: String,
            downloadUrl: String = "",
            localPath: String = "",
            localUri: String = "",
            versionCode: Int = 1,
            expectedSha256: String = "",
            storagePathHint: String = "",
            expectedSizeBytes: Long = 0L,
            releaseId: String = "",
            expectedSigningCertSha256: String = ""
        ) {
            val intent = Intent(context, ApkDownloadInstallService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_APP_ID, appId)
                putExtra(EXTRA_APP_NAME, appName)
                putExtra(EXTRA_PACKAGE_NAME, packageName)
                putExtra(EXTRA_DOWNLOAD_URL, downloadUrl)
                putExtra(EXTRA_LOCAL_PATH, localPath)
                putExtra(EXTRA_LOCAL_URI, localUri)
                putExtra(EXTRA_VERSION_CODE, versionCode)
                putExtra(EXTRA_EXPECTED_SHA256, expectedSha256)
                putExtra(EXTRA_STORAGE_PATH_HINT, storagePathHint)
                putExtra(EXTRA_EXPECTED_SIZE_BYTES, expectedSizeBytes)
                putExtra(EXTRA_RELEASE_ID, releaseId)
                putExtra(EXTRA_EXPECTED_SIGNING_CERT_SHA256, expectedSigningCertSha256)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start ApkDownloadInstallService: ${e.message}", e)
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = "Could not start download service: ${e.localizedMessage ?: "Permission or battery restriction"}",
                        errorType = InstallErrorType.DOWNLOAD_FAILED
                    )
                )
            }
        }

        fun cancelDownload(context: Context, appId: String) {
            SuperApkStorageManager.cancelActiveDownload(appId)
            val intent = Intent(context, ApkDownloadInstallService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
                putExtra(EXTRA_APP_ID, appId)
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_DOWNLOAD -> {
                val appId = intent.getStringExtra(EXTRA_APP_ID) ?: ""
                if (appId.isNotBlank()) {
                    SuperApkStorageManager.cancelActiveDownload(appId)
                    activeDownloadJobs.remove(appId)?.cancel()
                    PackageInstallerManager.instance?.updateState(appId, DownloadInstallState.Idle)
                }
                if (activeDownloadJobs.isEmpty()) {
                    try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
                    stopSelf(startId)
                }
            }
            ACTION_START_DOWNLOAD -> {
                val appId = intent.getStringExtra(EXTRA_APP_ID) ?: "app"
                val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "Application"
                val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: "com.moonask.app"
                val downloadUrl = intent.getStringExtra(EXTRA_DOWNLOAD_URL) ?: ""
                val localPath = intent.getStringExtra(EXTRA_LOCAL_PATH) ?: ""
                val localUri = intent.getStringExtra(EXTRA_LOCAL_URI) ?: ""
                val versionCode = intent.getIntExtra(EXTRA_VERSION_CODE, 1)
                val expectedSha256 = intent.getStringExtra(EXTRA_EXPECTED_SHA256) ?: ""
                val storagePathHint = intent.getStringExtra(EXTRA_STORAGE_PATH_HINT) ?: ""
                val expectedSizeBytes = intent.getLongExtra(EXTRA_EXPECTED_SIZE_BYTES, 0L)
                val releaseId = intent.getStringExtra(EXTRA_RELEASE_ID) ?: ""
                val expectedSigningCertSha256 = intent.getStringExtra(EXTRA_EXPECTED_SIGNING_CERT_SHA256) ?: ""

                val initialNotification = buildNotification(appName, "Checking APK source...", 0)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        androidx.core.app.ServiceCompat.startForeground(
                            this,
                            NOTIFICATION_ID,
                            initialNotification,
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, initialNotification)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "startForeground notice: ${e.message}")
                }

                activeDownloadJobs.remove(appId)?.cancel()
                val dlJob = scope.launch {
                    try {
                        executeDownloadAndInstall(
                            appId = appId,
                            appName = appName,
                            packageName = packageName,
                            downloadUrl = downloadUrl,
                            localPath = localPath,
                            localUri = localUri,
                            versionCode = versionCode,
                            expectedSha256 = expectedSha256,
                            storagePathHint = storagePathHint,
                            expectedSizeBytes = expectedSizeBytes,
                            releaseId = releaseId,
                            expectedSigningCertSha256 = expectedSigningCertSha256
                        )
                    } finally {
                        activeDownloadJobs.remove(appId)
                        if (activeDownloadJobs.isEmpty()) {
                            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
                            stopSelf(startId)
                        }
                    }
                }
                activeDownloadJobs[appId] = dlJob
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun executeDownloadAndInstall(
        appId: String,
        appName: String,
        packageName: String,
        downloadUrl: String,
        localPath: String,
        localUri: String,
        versionCode: Int,
        expectedSha256: String,
        storagePathHint: String,
        expectedSizeBytes: Long,
        releaseId: String = "",
        expectedSigningCertSha256: String = ""
    ) {
        val manager = PackageInstallerManager.instance
        manager?.updateState(appId, DownloadInstallState.CheckingFile("Checking file..."))

        try {
            val networkType = NetworkDataMonitor.getActiveNetworkType(applicationContext)

            // 1. Inspect same-device original content:// URI first (never pass content:// into File())
            val hasOriginalContentUri = localUri.startsWith("content://", ignoreCase = true)
            if (hasOriginalContentUri) {
                val uriDiag = InstallDiagnosticsLogger.inspectSourceUri(applicationContext, localUri, appId)
                if (uriDiag.isAccessible) {
                    manager?.updateState(appId, DownloadInstallState.UsingOriginalApk("Using original APK..."))
                }
            }

            // Determine effective URL or local path (only treat non-URI filesystem path as File)
            val hasReadableLocalFile = localPath.isNotBlank() &&
                !localPath.startsWith("content://", ignoreCase = true) &&
                !localPath.startsWith("http", ignoreCase = true) &&
                File(localPath).let { it.exists() && it.length() > 1024L }

            val effectiveUrlOrPath = when {
                hasReadableLocalFile -> localPath
                else -> downloadUrl.ifBlank { storagePathHint }
            }

            // 2. Retrieve from verified local URI / local vault, OR download from Cloud Vault / HTTP with live speed & cancel support
            val rawApkFile = superStorageManager.downloadOrRetrieveApk(
                urlOrPath = effectiveUrlOrPath,
                expectedSha256 = expectedSha256,
                packageName = packageName,
                versionCode = versionCode,
                appId = appId,
                storagePathHint = storagePathHint,
                localUri = localUri,
                expectedSizeBytes = expectedSizeBytes,
                onProgressWithSpeed = { progress, downloaded, total, speedBytesPerSec ->
                    val dataUsage = NetworkDataMonitor.formatDataUsage(downloaded, total, networkType)
                    val speedStr = NetworkDataMonitor.formatSpeed(speedBytesPerSec)
                    val progInt = (progress * 100).toInt().coerceIn(0, 100)
                    val notifDetail = if (speedStr.isNotBlank()) "$dataUsage • $speedStr" else dataUsage
                    updateNotification(appName, "Downloading ($progInt%): $notifDetail", progInt)
                    manager?.updateState(
                        appId,
                        DownloadInstallState.Downloading(
                            progress = progress,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            networkType = networkType,
                            dataUsageText = dataUsage,
                            speedBytesPerSec = speedBytesPerSec,
                            speedText = speedStr
                        )
                    )
                }
            )
            val apkFile = superStorageManager.ensureFileInFileProviderRoot(rawApkFile)

            // 3. Explicit Verifying APK phase: format, packageName, versionCode, SHA-256, minSdk, and signer conflict check
            manager?.updateState(
                appId,
                DownloadInstallState.VerifyingChecksum(
                    calculatedSha = "",
                    stageText = "Verifying APK integrity, SHA-256 & signing certificate..."
                )
            )
            updateNotification(appName, "Verifying APK integrity...", 100)

            val validation = superStorageManager.validateApkArchive(
                file = apkFile,
                expectedPackageName = packageName,
                expectedSha256 = expectedSha256
            )
            if (!validation.isValid) {
                try { apkFile.delete() } catch (_: Exception) {}
                val errType = when (validation.errorCategory) {
                    ApkValidationError.SHA256_MISMATCH -> InstallErrorType.SHA256_MISMATCH
                    ApkValidationError.INCOMPATIBLE_SDK -> InstallErrorType.INCOMPATIBLE_SDK
                    ApkValidationError.SIGNATURE_CONFLICT,
                    ApkValidationError.UNSIGNED_APK,
                    ApkValidationError.INVALID_SIGNATURE -> InstallErrorType.SIGNATURE_CONFLICT
                    else -> InstallErrorType.INVALID_APK
                }
                manager?.updateState(appId, DownloadInstallState.Error(validation.reason, errType))
                manager?.notifyDownloadFailed(
                    appId = appId,
                    packageName = packageName,
                    releaseId = releaseId,
                    versionCode = versionCode,
                    versionName = validation.versionName,
                    status = "INSTALL_FAILED",
                    reason = validation.reason
                )
                return
            }

            if (expectedSha256.isNotBlank() &&
                !expectedSha256.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true) &&
                validation.versionCode > 0 && versionCode > 0 && validation.versionCode != versionCode
            ) {
                try { apkFile.delete() } catch (_: Exception) {}
                manager?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = "Version mismatch: Downloaded APK is versionCode ${validation.versionCode}, expected $versionCode.",
                        errorType = InstallErrorType.INVALID_APK
                    )
                )
                return
            }

            // Check digital signing certificate against release metadata + installed package signer
            val sigVerifier = com.example.data.security.ApkSignatureVerifier(applicationContext, superStorageManager)
            val sigResult = sigVerifier.verifyCompletedDownloadBeforeInstall(
                apkFile = apkFile,
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = validation.versionCode.takeIf { it > 0 } ?: versionCode,
                cachedExpectedCertSha256 = expectedSigningCertSha256,
                requireExpectedHash = false,
                deleteOnFailure = true
            )
            if (!sigResult.isAllowedToInstall) {
                try { apkFile.delete() } catch (_: Exception) {}
                val reason = sigResult.failureMessage.ifBlank {
                    "APK digital signature does not match the release fingerprint."
                }
                manager?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = reason,
                        errorType = InstallErrorType.SIGNATURE_CONFLICT,
                        canRetry = false
                    )
                )
                manager?.notifyDownloadFailed(
                    appId = appId,
                    packageName = packageName,
                    releaseId = releaseId,
                    versionCode = validation.versionCode.takeIf { it > 0 } ?: versionCode,
                    versionName = validation.versionName,
                    status = "SIGNATURE_REJECTED",
                    reason = reason
                )
                return
            }

            val verifiedCertSha = when (sigResult) {
                is com.example.data.security.ApkSignatureVerificationResult.Verified -> sigResult.matchedCertSha256
                is com.example.data.security.ApkSignatureVerificationResult.VerifiedSelfSignedOnly -> sigResult.certSha256
                else -> validation.signingCertSha256
            }

            val calculatedSha = manager?.calculateSha256(apkFile) ?: superStorageManager.computeSha256(apkFile)
            manager?.updateState(
                appId,
                DownloadInstallState.VerifyingChecksum(
                    calculatedSha = calculatedSha,
                    stageText = "Verified SHA-256 & release signing certificate"
                )
            )

            // 4. FileProvider Content URI + Diagnostic check + ReadyToInstall
            val fpReport = InstallDiagnosticsLogger.inspectFileProviderStatus(applicationContext, apkFile, appId)
            if (!fpReport.isReadyForNativeInstaller) {
                val fpErr = fpReport.failureReason.ifBlank { "Unable to resolve FileProvider content:// URI for APK." }
                manager?.updateState(appId, DownloadInstallState.Error(fpErr, InstallErrorType.GENERAL))
                return
            }
            val apkUri: Uri = Uri.parse(fpReport.resolvedContentUri)
            manager?.updateState(
                appId,
                DownloadInstallState.ReadyToInstall(
                    apkFile = apkFile,
                    apkUri = apkUri,
                    packageName = validation.packageName.ifBlank { packageName },
                    versionName = validation.versionName,
                    versionCode = validation.versionCode.takeIf { it > 0 } ?: versionCode,
                    sha256 = calculatedSha,
                    signingCertSha256 = verifiedCertSha
                )
            )
            manager?.notifyDownloadPrepared(
                appId = appId,
                packageName = validation.packageName.ifBlank { packageName },
                releaseId = releaseId,
                versionCode = validation.versionCode.takeIf { it > 0 } ?: versionCode,
                versionName = validation.versionName,
                sha256 = calculatedSha,
                signingCertSha256 = verifiedCertSha,
                signatureVerified = sigResult is com.example.data.security.ApkSignatureVerificationResult.Verified || verifiedCertSha.isNotBlank(),
                localApkPath = apkFile.absolutePath,
                fileSizeBytes = apkFile.length()
            )

            // 5. Enforce Android unknown-app install permission cleanly
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !applicationContext.packageManager.canRequestPackageInstalls()) {
                manager?.markPendingPermissionInstall(appId, apkFile)
                withContext(Dispatchers.Main) {
                    manager?.showPermissionDialog?.value = true
                }
                manager?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = "Install permission disabled: Enable 'Allow from this source' for MoonAsk Store in Settings, then return to install.",
                        errorType = InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                        canRetry = true
                    )
                )
                updateNotification(appName, "Action required: Allow app installs in Settings", 100)
                return
            }

            // 6. Launch Android PackageInstaller session (or fallback to Package Installer confirmation UI)
            updateNotification(appName, "Starting Android Package Installer...", 100)
            manager?.updateState(appId, DownloadInstallState.Installing(0.5f, silentMode = true))

            val sessionStarted = silentInstaller.installApkSilently(
                appId = appId,
                packageName = packageName,
                apkFile = apkFile
            )

            if (!sessionStarted) {
                val recheck = superStorageManager.validateApkArchive(apkFile, expectedPackageName = packageName)
                if (recheck.isValid) {
                    Log.w(TAG, "PackageInstaller session fallback: launching standard Package Installer prompt.")
                    withContext(Dispatchers.Main) {
                        manager?.updateState(
                            appId,
                            DownloadInstallState.PromptingInstaller(
                                confirmIntent = null,
                                apkUri = apkUri,
                                apkFile = apkFile,
                                packageName = packageName
                            )
                        )
                        launchSystemPackageInstaller(apkUri)
                    }
                } else {
                    try { apkFile.delete() } catch (_: Exception) {}
                    manager?.updateState(appId, DownloadInstallState.Error(recheck.reason, InstallErrorType.INVALID_APK))
                }
            }

        } catch (ce: CancellationException) {
            Log.i(TAG, "APK download cancelled for $packageName")
            manager?.updateState(appId, DownloadInstallState.Idle)
            manager?.notifyDownloadFailed(
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = versionCode,
                versionName = "",
                status = "INSTALL_CANCELED",
                reason = "Download cancelled by user"
            )
        } catch (ise: InsufficientStorageException) {
            val errMsg = ise.localizedMessage ?: "Insufficient storage space on device."
            Log.e(TAG, "Insufficient storage for $packageName: $errMsg")
            manager?.updateState(appId, DownloadInstallState.Error(errMsg, InstallErrorType.INSUFFICIENT_STORAGE))
            manager?.notifyDownloadFailed(
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = versionCode,
                versionName = "",
                status = "INSTALL_FAILED",
                reason = errMsg
            )
            updateNotification(appName, "Insufficient storage space", 0)
        } catch (se: SecurityException) {
            val errMsg = se.localizedMessage ?: "APK security verification failed."
            Log.e(TAG, "Security check failed for $packageName: $errMsg")
            val errType = if (errMsg.contains("SHA", ignoreCase = true) || errMsg.contains("checksum", ignoreCase = true)) {
                InstallErrorType.SHA256_MISMATCH
            } else {
                InstallErrorType.SIGNATURE_CONFLICT
            }
            manager?.updateState(appId, DownloadInstallState.Error(errMsg, errType))
            manager?.notifyDownloadFailed(
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = versionCode,
                versionName = "",
                status = "INSTALL_FAILED",
                reason = errMsg
            )
            updateNotification(appName, "Security check failed", 0)
        } catch (e: Exception) {
            val errMsg = e.localizedMessage ?: "Download or installation failed"
            Log.e(TAG, "Download and installation error for $packageName: $errMsg", e)
            manager?.updateState(
                appId,
                DownloadInstallState.Error(
                    message = errMsg,
                    errorType = if (errMsg.contains("download", ignoreCase = true) || errMsg.contains("network", ignoreCase = true)) {
                        InstallErrorType.DOWNLOAD_FAILED
                    } else {
                        InstallErrorType.GENERAL
                    }
                )
            )
            manager?.notifyDownloadFailed(
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = versionCode,
                versionName = "",
                status = "INSTALL_FAILED",
                reason = errMsg
            )
            updateNotification(appName, "Installation halted: $errMsg", 0)
        }
    }

    private fun launchSystemPackageInstaller(apkUri: Uri) {
        try {
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val resInfoList = packageManager.queryIntentActivities(installIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (resolveInfo in resInfoList) {
                val pkgName = resolveInfo.activityInfo.packageName
                grantUriPermission(pkgName, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(installIntent)
        } catch (_: Exception) {
            try {
                @Suppress("DEPRECATION")
                val fallbackIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                }
                startActivity(fallbackIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to launch system installer: ${e.message}")
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MoonAsk APK Installer Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows real-time APK download and install status using PackageInstaller API"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(appName: String, message: String, progress: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MoonAsk Store: $appName")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(appName: String, message: String, progress: Int) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(appName, message, progress))
        } catch (se: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted: ${se.message}")
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        job.cancel()
    }
}
