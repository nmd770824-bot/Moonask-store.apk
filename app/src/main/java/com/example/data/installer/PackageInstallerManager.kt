package com.example.data.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.data.model.StoreApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class InstallErrorType {
    GENERAL,
    DOWNLOAD_FAILED,
    INSUFFICIENT_STORAGE,
    SHA256_MISMATCH,
    SIGNATURE_CONFLICT,
    INSTALL_PERMISSION_REQUIRED,
    USER_CANCELLED,
    INCOMPATIBLE_SDK,
    INVALID_APK
}

enum class CanonicalInstallStatus {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    WAITING_FOR_USER,
    INSTALLATION_SUCCESS,
    INSTALLATION_CANCELLED,
    INSTALLATION_FAILED
}

sealed interface DownloadInstallState {
    data object Idle : DownloadInstallState
    data object Preparing : DownloadInstallState
    data class CheckingFile(val message: String = "Checking file...") : DownloadInstallState
    data class UsingOriginalApk(val message: String = "Using original APK...") : DownloadInstallState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val networkType: String = "Mobile Data",
        val dataUsageText: String = "",
        val speedBytesPerSec: Long = 0L,
        val speedText: String = ""
    ) : DownloadInstallState
    data class VerifyingChecksum(
        val calculatedSha: String = "",
        val stageText: String = "Verifying APK integrity..."
    ) : DownloadInstallState
    data class Installing(val progress: Float = 0f, val silentMode: Boolean = true) : DownloadInstallState
    data class ReadyToInstall(
        val apkFile: File,
        val apkUri: Uri,
        val packageName: String = "",
        val versionName: String = "",
        val versionCode: Int = 0,
        val sha256: String = "",
        val signingCertSha256: String = ""
    ) : DownloadInstallState
    data class PromptingInstaller(
        val confirmIntent: Intent? = null,
        val apkUri: Uri? = null,
        val apkFile: File? = null,
        val packageName: String = "",
        val confirmLaunched: Boolean = false
    ) : DownloadInstallState
    data object Installed : DownloadInstallState
    data class Error(
        val message: String,
        val errorType: InstallErrorType = InstallErrorType.GENERAL,
        val canRetry: Boolean = true
    ) : DownloadInstallState
}

val DownloadInstallState.canonicalStatus: CanonicalInstallStatus
    get() = when (this) {
        is DownloadInstallState.Idle -> CanonicalInstallStatus.IDLE
        is DownloadInstallState.Preparing,
        is DownloadInstallState.CheckingFile,
        is DownloadInstallState.UsingOriginalApk,
        is DownloadInstallState.Downloading -> CanonicalInstallStatus.DOWNLOADING
        is DownloadInstallState.VerifyingChecksum -> CanonicalInstallStatus.VERIFYING
        is DownloadInstallState.ReadyToInstall -> CanonicalInstallStatus.READY_TO_INSTALL
        is DownloadInstallState.Installing,
        is DownloadInstallState.PromptingInstaller -> CanonicalInstallStatus.WAITING_FOR_USER
        is DownloadInstallState.Installed -> CanonicalInstallStatus.INSTALLATION_SUCCESS
        is DownloadInstallState.Error -> if (errorType == InstallErrorType.USER_CANCELLED) {
            CanonicalInstallStatus.INSTALLATION_CANCELLED
        } else {
            CanonicalInstallStatus.INSTALLATION_FAILED
        }
    }

class PackageInstallerManager(private val context: Context) {

    companion object {
        @Volatile
        var instance: PackageInstallerManager? = null
    }

    val silentInstaller = SilentPackageInstaller(context)
    val superStorageManager = com.example.data.storage.SuperApkStorageManager(context)
    val apkInstallerManager = ApkInstallerManager(context)
    val installerService = ApkInstallerService(context)
    val signatureVerifier = com.example.data.security.ApkSignatureVerifier(context, superStorageManager)

    @Volatile
    private var foregroundActivityRef: java.lang.ref.WeakReference<android.app.Activity>? = null

    fun attachForegroundActivity(activity: android.app.Activity) {
        foregroundActivityRef = java.lang.ref.WeakReference(activity)
    }

    fun detachForegroundActivity(activity: android.app.Activity) {
        if (foregroundActivityRef?.get() === activity) {
            foregroundActivityRef = null
        }
    }

    private fun resolveActiveLaunchContext(preferredContext: Context = context): Context {
        val explicit = (preferredContext as? android.app.Activity)
            ?.takeIf { !it.isFinishing && !it.isDestroyed }
        if (explicit != null) return explicit
        val attached = foregroundActivityRef?.get()
            ?.takeIf { !it.isFinishing && !it.isDestroyed }
        return attached ?: preferredContext
    }

    @Volatile
    var onDownloadPreparedListener: ((
        appId: String,
        packageName: String,
        releaseId: String,
        versionCode: Int,
        versionName: String,
        sha256: String,
        signingCertSha256: String,
        signatureVerified: Boolean,
        localApkPath: String,
        fileSizeBytes: Long
    ) -> Unit)? = null

    @Volatile
    var onDownloadFailedListener: ((
        appId: String,
        packageName: String,
        releaseId: String,
        versionCode: Int,
        versionName: String,
        status: String,
        reason: String
    ) -> Unit)? = null

    @Volatile
    var onInstallationStatusChangedListener: ((
        appId: String,
        packageName: String,
        isInstalled: Boolean,
        versionCode: Int,
        versionName: String,
        signingCertSha256: String
    ) -> Unit)? = null

    fun notifyDownloadPrepared(
        appId: String,
        packageName: String,
        releaseId: String,
        versionCode: Int,
        versionName: String,
        sha256: String,
        signingCertSha256: String,
        signatureVerified: Boolean,
        localApkPath: String,
        fileSizeBytes: Long
    ) {
        runCatching {
            onDownloadPreparedListener?.invoke(
                appId, packageName, releaseId, versionCode, versionName,
                sha256, signingCertSha256, signatureVerified, localApkPath, fileSizeBytes
            )
        }
    }

    fun notifyDownloadFailed(
        appId: String,
        packageName: String,
        releaseId: String,
        versionCode: Int,
        versionName: String,
        status: String,
        reason: String
    ) {
        runCatching {
            onDownloadFailedListener?.invoke(appId, packageName, releaseId, versionCode, versionName, status, reason)
        }
    }

    fun notifyInstallOutcome(
        appId: String,
        packageName: String,
        status: String,
        reason: String
    ) {
        val targetApp = cachedAppList.find {
            (appId.isNotBlank() && it.id == appId) || (packageName.isNotBlank() && it.packageName == packageName)
        }
        val resolvedAppId = appId.ifBlank { targetApp?.id.orEmpty() }
        val resolvedPkg = packageName.ifBlank { targetApp?.packageName.orEmpty() }
        val resolvedReleaseId = targetApp?.currentReleaseId.orEmpty()
        val resolvedCode = targetApp?.resolvedPublishedVersionCode?.takeIf { it > 0 } ?: targetApp?.versionCode ?: 1
        val resolvedName = targetApp?.versionName.orEmpty().ifBlank { "1.0" }
        notifyDownloadFailed(
            appId = resolvedAppId,
            packageName = resolvedPkg,
            releaseId = resolvedReleaseId,
            versionCode = resolvedCode,
            versionName = resolvedName,
            status = status,
            reason = reason
        )
    }

    private val _installState = MutableStateFlow<Map<String, DownloadInstallState>>(emptyMap())
    val installState: StateFlow<Map<String, DownloadInstallState>> = _installState.asStateFlow()

    val showPermissionDialog = MutableStateFlow(false)

    fun getStateForApp(appId: String): DownloadInstallState {
        val explicit = _installState.value[appId]
        if (explicit != null) return explicit
        val pkgName = cachedAppList.find { it.id == appId }?.packageName
        return if (!pkgName.isNullOrBlank() && isAppInstalled(pkgName)) {
            DownloadInstallState.Installed
        } else {
            DownloadInstallState.Idle
        }
    }

    fun isAppInstalled(packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getInstalledVersionCode(packageName: String): Long {
        return try {
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
        } catch (_: Exception) {
            -1L
        }
    }

    fun getInstalledVersionName(packageName: String): String? {
        return try {
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            pkgInfo.versionName
        } catch (_: Exception) {
            null
        }
    }

    // Track pending package installations: packageName -> appId
    private val pendingPackages = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingConfirmLaunchLock = Any()
    private val lastConfirmLaunchElapsedMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pendingSettlementRunnables = java.util.concurrent.ConcurrentHashMap<String, Runnable>()

    private fun cancelSettlementCheck(appId: String) {
        pendingSettlementRunnables.remove(appId)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun schedulePostResumeSettlementCheck(
        appId: String,
        packageName: String,
        targetVersionCode: Int,
        isUpdateFlow: Boolean
    ) {
        if (pendingSettlementRunnables.containsKey(appId)) return
        val runnable = Runnable {
            pendingSettlementRunnables.remove(appId)
            val currentState = _installState.value[appId]
            val stillAwaiting = currentState is DownloadInstallState.PromptingInstaller ||
                currentState is DownloadInstallState.Installing
            if (!stillAwaiting) return@Runnable

            val resolvedPkg = packageName.ifBlank {
                (currentState as? DownloadInstallState.PromptingInstaller)?.packageName.orEmpty()
            }
            if (resolvedPkg.isNotBlank() && isAppInstalled(resolvedPkg)) {
                val installedCode = getInstalledVersionCode(resolvedPkg)
                if (!isUpdateFlow || targetVersionCode <= 0 || installedCode >= targetVersionCode) {
                    onPackageInstallSuccess(appId, resolvedPkg)
                    return@Runnable
                }
            }
            if (resolvedPkg.isNotBlank() && hasActivePackageInstallerSession(resolvedPkg)) {
                return@Runnable
            }
            val cancelMsg = if (isUpdateFlow) {
                "Update installation was cancelled or did not complete."
            } else {
                "Installation was cancelled before completion. Tap Retry to install."
            }
            updateState(
                appId,
                DownloadInstallState.Error(
                    message = cancelMsg,
                    errorType = InstallErrorType.USER_CANCELLED,
                    canRetry = true
                )
            )
            ApkDownloadRegistry.update(appId) {
                it.copy(
                    stage = ApkPreparationStage.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = if (isUpdateFlow) "Update cancelled" else "Installation cancelled",
                    errorMessage = cancelMsg,
                    canRetry = true
                )
            }
            if (resolvedPkg.isNotBlank()) pendingPackages.remove(resolvedPkg)
        }
        pendingSettlementRunnables[appId] = runnable
        mainHandler.postDelayed(runnable, 1800L)
    }

    private val prefs by lazy {
        context.getSharedPreferences("moonask_install_prefs", Context.MODE_PRIVATE)
    }

    private var packageReceiverRegistered = false
    private val packageBroadcastReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(recvContext: Context?, intent: Intent?) {
            val action = intent?.action
            val affectedPkg = intent?.data?.schemeSpecificPart ?: return
            if (action == Intent.ACTION_PACKAGE_ADDED || action == Intent.ACTION_PACKAGE_REPLACED) {
                val appId = pendingPackages[affectedPkg] ?: findAppIdForPackage(affectedPkg)
                val targetApp = cachedAppList.find { it.packageName == affectedPkg }
                val appName = targetApp?.name ?: (if (affectedPkg == context.packageName) "MoonAsk Store" else affectedPkg)
                if (appId != null && isAppInstalled(affectedPkg)) {
                    updateState(appId, DownloadInstallState.Installed)
                    ApkDownloadRegistry.update(appId) {
                        it.copy(
                            stage = ApkPreparationStage.COMPLETED,
                            progress = 1f,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            statusDetail = "Installed on device"
                        )
                    }
                    pendingPackages.remove(affectedPkg)
                    val installedCode = getInstalledVersionCode(affectedPkg).toInt().coerceAtLeast(targetApp?.versionCode ?: 1)
                    val installedName = getInstalledVersionName(affectedPkg).orEmpty().ifBlank { targetApp?.versionName.orEmpty() }
                    runCatching {
                        onInstallationStatusChangedListener?.invoke(
                            appId,
                            affectedPkg,
                            true,
                            installedCode,
                            installedName,
                            targetApp?.signingCertSha256.orEmpty()
                        )
                    }
                }
                com.example.util.StoreNotificationManager.showAppInstalledNotification(
                    context = context,
                    appName = appName,
                    packageName = affectedPkg,
                    iconUrl = targetApp?.iconUrl
                )
            } else if (action == Intent.ACTION_PACKAGE_REMOVED) {
                val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                if (!replacing) {
                    val appId = findAppIdForPackage(affectedPkg)
                    if (appId != null) {
                        updateState(appId, DownloadInstallState.Idle)
                    }
                    pendingPackages.remove(affectedPkg)
                    runCatching {
                        onInstallationStatusChangedListener?.invoke(
                            appId.orEmpty(),
                            affectedPkg,
                            false,
                            0,
                            "",
                            ""
                        )
                    }
                }
            }
        }
    }

    init {
        instance = this
        registerPackageReceiver()
    }

    fun registerPackageReceiver() {
        if (!packageReceiverRegistered) {
            try {
                val filter = android.content.IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addDataScheme("package")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(packageBroadcastReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    context.registerReceiver(packageBroadcastReceiver, filter)
                }
                packageReceiverRegistered = true
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun unregisterPackageReceiver() {
        if (packageReceiverRegistered) {
            try {
                context.unregisterReceiver(packageBroadcastReceiver)
                packageReceiverRegistered = false
            } catch (_: Exception) {}
        }
    }

    private var cachedAppList: List<StoreApp> = emptyList()

    fun updateKnownApps(apps: List<StoreApp>) {
        cachedAppList = apps
    }

    private fun findAppIdForPackage(pkg: String): String? {
        return cachedAppList.find { it.packageName == pkg }?.id
    }

    fun canRequestPackageInstalls(): Boolean = apkInstallerManager.canRequestPackageInstalls()

    /**
     * Check if install permission has been prompted before.
     * Permission should only be prompted once if disabled; if enabled, never prompt.
     */
    fun shouldPromptPermission(): Boolean {
        return !canRequestPackageInstalls()
    }

    fun markPermissionPrompted() {
        prefs.edit().putBoolean("has_prompted_unknown_sources", true).apply()
    }

    @Volatile
    private var pendingPermissionInstallAppId: String? = null
    @Volatile
    private var pendingPermissionApkFile: File? = null
    @Volatile
    private var pendingPermissionInstallApp: StoreApp? = null
    @Volatile
    private var pendingPermissionOnRecordDownload: (() -> Unit)? = null

    fun markPendingPermissionInstall(
        appId: String,
        apkFile: File? = null,
        app: StoreApp? = null,
        onRecordDownload: (() -> Unit)? = null
    ) {
        pendingPermissionInstallAppId = appId
        if (app != null) {
            pendingPermissionInstallApp = app
        }
        if (onRecordDownload != null) {
            pendingPermissionOnRecordDownload = onRecordDownload
        }
        if (apkFile != null && apkFile.exists()) {
            pendingPermissionApkFile = apkFile
        }
    }

    fun clearPendingPermissionInstall() {
        pendingPermissionInstallAppId = null
        pendingPermissionApkFile = null
        pendingPermissionInstallApp = null
        pendingPermissionOnRecordDownload = null
    }

    fun openUnknownAppSourcesSettings(pendingAppId: String? = null) {
        if (!pendingAppId.isNullOrBlank()) {
            pendingPermissionInstallAppId = pendingAppId
        }
        markPermissionPrompted()
        apkInstallerManager.openInstallPermissionSettings()
    }

    fun openInstalledApp(packageName: String): Boolean {
        return apkInstallerManager.launchInstalledApp(packageName)
    }

    fun openInstalledAppWithFeedback(
        uiContext: Context,
        packageName: String,
        appName: String = packageName
    ): Boolean {
        val launched = apkInstallerManager.launchInstalledApp(packageName)
        if (!launched) {
            android.widget.Toast.makeText(
                uiContext,
                "$appName is installed, but does not expose a launchable home screen activity.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
        return launched
    }

    fun uninstallApp(packageName: String): Boolean {
        return apkInstallerManager.uninstallPackage(packageName)
    }

    suspend fun downloadAndInstall(app: StoreApp) {
        val appId = app.id
        pendingPackages[app.packageName] = appId
        // Transition synchronously on caller thread so UI dialogs do not double-trigger from Idle
        updateState(appId, DownloadInstallState.CheckingFile("Checking APK & Google Drive source..."))

        withContext(Dispatchers.IO) {
            InstallDiagnosticsLogger.logStep(
                appId = appId,
                stage = "INSTALL_START",
                message = "Initiating installation for ${app.name} (${app.packageName} v${app.versionCode})",
                details = mapOf(
                    "localApkUri" to app.localApkUri.ifBlank { "none" },
                    "localApkPath" to app.localApkPath.ifBlank { "none" },
                    "apkStoragePath" to app.apkStoragePath.ifBlank { "none" },
                    "apkDownloadUrl" to app.apkDownloadUrl.take(80).ifBlank { "none" }
                )
            )
            updateState(appId, DownloadInstallState.CheckingFile("Checking file..."))

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
                markPendingPermissionInstall(
                    appId = appId,
                    apkFile = superStorageManager.getCachedApkFile(app.packageName),
                    app = app
                )
                InstallDiagnosticsLogger.logStep(
                    appId = appId,
                    stage = "PERMISSION_CHECK",
                    message = "canRequestPackageInstalls() is false — awaiting 'Allow Moonask Store to install apps' before starting download",
                    level = DiagnosticLevel.WARN
                )
                withContext(Dispatchers.Main) {
                    showPermissionDialog.value = true
                }
                updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = "Allow Moonask Store to install apps in system Settings to continue.",
                        errorType = InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                        canRetry = true
                    )
                )
                return@withContext
            }

            ApkDownloadService.startDownload(
                context = context,
                app = app,
                autoInstall = true
            )
        } catch (e: Exception) {
            InstallDiagnosticsLogger.logStep(
                appId = appId,
                stage = "INSTALL_START",
                message = "Installation start failed: ${e.message}",
                level = DiagnosticLevel.ERROR
            )
            updateState(
                appId,
                DownloadInstallState.Error(
                    message = e.localizedMessage ?: "Installation failed",
                    errorType = InstallErrorType.GENERAL
                )
            )
        }
        }
    }

    /**
     * Download, verify SHA-256 + matching signing certificate + package name, and launch
     * Android's official Package Installer for MoonAsk Store self-update (user confirmation required).
     */
    suspend fun downloadAndInstallStoreSelfUpdate(
        selfUpdate: com.example.data.model.StoreSelfUpdate,
        onProgress: (progress: Float, downloaded: Long, total: Long) -> Unit = { _, _, _ -> }
    ): Boolean = withContext(Dispatchers.IO) {
        if (!selfUpdate.isUpdateAvailable) {
            android.util.Log.i("PackageInstallerManager", "No published newer self-update to install.")
            return@withContext false
        }
        try {
            val sourceUrl = selfUpdate.apkDownloadUrl.ifBlank { selfUpdate.apkStoragePath }
            val apkFile = superStorageManager.downloadOrRetrieveApk(
                urlOrPath = sourceUrl,
                expectedSha256 = selfUpdate.apkSha256,
                packageName = context.packageName,
                versionCode = selfUpdate.latestVersionCode,
                onProgress = onProgress
            )

            val validation = superStorageManager.validateApkArchive(
                file = apkFile,
                expectedPackageName = context.packageName,
                expectedSha256 = selfUpdate.apkSha256
            )
            if (!validation.isValid) {
                try { apkFile.delete() } catch (_: Exception) {}
                android.util.Log.e("PackageInstallerManager", "Self-update APK failed validation: ${validation.reason}")
                return@withContext false
            }

            if (!superStorageManager.verifySameSigningCertificate(apkFile)) {
                try { apkFile.delete() } catch (_: Exception) {}
                android.util.Log.e("PackageInstallerManager", "Self-update APK signing certificate does not match installed MoonAsk Store.")
                return@withContext false
            }

            val apkUri = apkInstallerManager.getUriForApk(apkFile)
            withContext(Dispatchers.Main) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
                    showPermissionDialog.value = true
                } else {
                    launchPackageInstaller(apkUri)
                }
            }
            true
        } catch (e: Exception) {
            android.util.Log.e("PackageInstallerManager", "Failed to download and install store self-update: ${e.message}", e)
            false
        }
    }

    fun launchPackageInstaller(apkUri: Uri, launchContext: Context = context) {
        val effectiveContext = resolveActiveLaunchContext(launchContext)
        findAppIdForUriOrPending(apkUri)?.let { appId ->
            lastConfirmLaunchElapsedMs[appId] = SystemClock.elapsedRealtime()
        }
        try {
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (effectiveContext !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            // Explicitly grant URI read permissions to system package installer packages
            val resInfoList = context.packageManager.queryIntentActivities(installIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (resolveInfo in resInfoList) {
                val pkgName = resolveInfo.activityInfo.packageName
                context.grantUriPermission(pkgName, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            effectiveContext.startActivity(installIntent)
        } catch (_: Exception) {
            try {
                @Suppress("DEPRECATION")
                val fallbackIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (effectiveContext !is android.app.Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                }
                effectiveContext.startActivity(fallbackIntent)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun verifyPostInstallStatus(
        appId: String,
        packageName: String,
        expectedVersionCode: Int = 0,
        expectedCertSha256: String = ""
    ): PostInstallVerificationResult {
        val targetApp = cachedAppList.find { it.id == appId || it.packageName == packageName }
        val resolvedExpectedCode = expectedVersionCode.takeIf { it > 0 }
            ?: targetApp?.resolvedPublishedVersionCode?.takeIf { it > 0 }
            ?: targetApp?.versionCode
            ?: 0
        val resolvedExpectedCert = expectedCertSha256.ifBlank { targetApp?.signingCertSha256.orEmpty() }
        val result = installerService.verifyPostInstallStatus(
            appId = appId,
            packageName = packageName,
            expectedVersionCode = resolvedExpectedCode,
            expectedSigningCertSha256 = resolvedExpectedCert
        )
        InstallDiagnosticsLogger.logStep(
            appId = appId.ifBlank { packageName },
            stage = "PACKAGE_MANAGER_VERIFY",
            message = result.reason.ifBlank {
                if (result.verified) "Verified $packageName v${result.installedVersionCode}" else "Verification failed"
            },
            level = if (result.verified) DiagnosticLevel.INFO else DiagnosticLevel.ERROR
        )
        return result
    }

    fun handleSystemInstallerResult(
        appId: String,
        packageName: String,
        resultCode: Int,
        expectedVersionCode: Int = 0
    ): PostInstallVerificationResult {
        val targetApp = cachedAppList.find { it.id == appId || it.packageName == packageName }
        val resolvedExpectedCode = expectedVersionCode.takeIf { it > 0 }
            ?: targetApp?.resolvedPublishedVersionCode?.takeIf { it > 0 }
            ?: targetApp?.versionCode
            ?: 0
        val verification = installerService.handleInstallerActivityResult(
            appId = appId,
            packageName = packageName,
            resultCode = resultCode,
            expectedVersionCode = resolvedExpectedCode,
            expectedSigningCertSha256 = targetApp?.signingCertSha256.orEmpty()
        )
        if (verification.verified) {
            onPackageInstallSuccess(appId.ifBlank { targetApp?.id.orEmpty() }, packageName)
        } else {
            val isCancelled = resultCode == android.app.Activity.RESULT_CANCELED
            val errType = if (isCancelled) InstallErrorType.USER_CANCELLED else InstallErrorType.GENERAL
            updateState(
                appId,
                DownloadInstallState.Error(
                    message = verification.reason.ifBlank { "Installation did not complete." },
                    errorType = errType,
                    canRetry = true
                )
            )
            ApkDownloadRegistry.update(appId.ifBlank { packageName }) {
                it.copy(
                    stage = if (isCancelled) ApkPreparationStage.CANCELLED else ApkPreparationStage.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    statusDetail = if (isCancelled) "Installation cancelled" else "Post-install verification failed",
                    errorMessage = verification.reason,
                    canRetry = true
                )
            }
        }
        return verification
    }

    fun onPackageInstallSuccess(appId: String, packageName: String) {
        pendingPackages.remove(packageName)
        val verification = verifyPostInstallStatus(appId = appId, packageName = packageName)
        if (!verification.verified) {
            val targetApp = cachedAppList.find { it.packageName == packageName || it.id == appId }
            val errType = if (verification.reason.contains("certificate", ignoreCase = true)) {
                InstallErrorType.SIGNATURE_CONFLICT
            } else {
                InstallErrorType.GENERAL
            }
            updateState(
                appId,
                DownloadInstallState.Error(
                    message = verification.reason.ifBlank {
                        "Installation did not complete: Android PackageManager does not show $packageName as installed."
                    },
                    errorType = errType,
                    canRetry = errType != InstallErrorType.SIGNATURE_CONFLICT
                )
            )
            notifyInstallOutcome(
                appId = appId.ifBlank { targetApp?.id.orEmpty() },
                packageName = packageName,
                status = "INSTALL_VERIFY_FAILED",
                reason = verification.reason
            )
            return
        }
        updateState(appId, DownloadInstallState.Installed)
        ApkDownloadRegistry.update(appId.ifBlank { packageName }) {
            it.copy(
                stage = ApkPreparationStage.COMPLETED,
                progress = 1f,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                statusDetail = "Installed & verified on device",
                errorMessage = null,
                canRetry = false
            )
        }
        val targetApp = cachedAppList.find { it.packageName == packageName || it.id == appId }
        val installedCode = verification.installedVersionCode.toInt().coerceAtLeast(targetApp?.versionCode ?: 1)
        val installedName = verification.installedVersionName.ifBlank { targetApp?.versionName.orEmpty() }
        val verifiedCert = verification.signingCertSha256.ifBlank { targetApp?.signingCertSha256.orEmpty() }
        runCatching {
            onInstallationStatusChangedListener?.invoke(
                appId.ifBlank { targetApp?.id.orEmpty() },
                packageName,
                true,
                installedCode,
                installedName,
                verifiedCert
            )
        }
        notifyInstallOutcome(
            appId = appId.ifBlank { targetApp?.id.orEmpty() },
            packageName = packageName,
            status = "INSTALL_SUCCESS",
            reason = "Installed & verified via Android PackageManager ($installedName / v$installedCode)"
        )
        val appName = targetApp?.name ?: (if (packageName == context.packageName) "MoonAsk Store" else packageName)
        com.example.util.StoreNotificationManager.showAppInstalledNotification(
            context = context,
            appName = appName,
            packageName = packageName,
            iconUrl = targetApp?.iconUrl
        )
    }

    /**
     * Evaluates cryptographic SHA-256 verification status strictly against the real downloaded/vault APK file.
     */
    fun verifyDownloadedApkIntegrity(app: StoreApp): com.example.data.storage.ApkVerificationSnapshot {
        val state = _installState.value[app.id]
        if (state is DownloadInstallState.Error &&
            (state.errorType == InstallErrorType.DOWNLOAD_FAILED || state.errorType == InstallErrorType.SHA256_MISMATCH || state.errorType == InstallErrorType.INVALID_APK)
        ) {
            return com.example.data.storage.ApkVerificationSnapshot(
                isVerified = false,
                statusLabel = "NOT VERIFIED",
                expectedSha256 = app.sha256Checksum,
                reason = state.message
            )
        }
        val explicitPath = (state as? DownloadInstallState.ReadyToInstall)?.apkFile?.absolutePath
            ?: (state as? DownloadInstallState.PromptingInstaller)?.apkFile?.absolutePath
            ?: app.localApkPath
        return superStorageManager.verifyLocalApkIntegrity(
            packageName = app.packageName,
            versionCode = app.versionCode,
            expectedSha256 = app.sha256Checksum,
            explicitFilePath = explicitPath
        )
    }

    fun onPackageInstallPendingUserAction(
        appId: String,
        confirmIntent: Intent? = null,
        apkUri: Uri? = null,
        apkFile: File? = null,
        packageName: String = ""
    ) {
        val prevReady = _installState.value[appId] as? DownloadInstallState.ReadyToInstall
        val resolvedUri = apkUri ?: prevReady?.apkUri
        val resolvedFile = apkFile ?: prevReady?.apkFile
        val resolvedPkg = packageName.ifBlank { prevReady?.packageName.orEmpty() }
        val activeLauncher = resolveActiveLaunchContext()
        val launchedFromActivity = if (confirmIntent != null && activeLauncher is android.app.Activity) {
            try {
                lastConfirmLaunchElapsedMs[appId] = SystemClock.elapsedRealtime()
                activeLauncher.startActivity(confirmIntent)
                true
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
        if (!launchedFromActivity && confirmIntent != null) {
            InstallDiagnosticsLogger.logStep(
                appId = appId,
                stage = "INSTALL_CONFIRM",
                message = "PackageInstaller STATUS_PENDING_USER_ACTION captured; handing off confirmation Intent to foreground Activity UI",
                level = DiagnosticLevel.INFO
            )
        }
        updateState(
            appId,
            DownloadInstallState.PromptingInstaller(
                confirmIntent = confirmIntent,
                apkUri = resolvedUri,
                apkFile = resolvedFile,
                packageName = resolvedPkg,
                confirmLaunched = launchedFromActivity
            )
        )
    }

    /**
     * Launches Android's official PackageInstaller confirmation Intent from a foreground Activity Context,
     * preventing Background Activity Launch (BAL) blocks on Android 12–15+.
     */
    fun launchPendingConfirmation(
        activityContext: Context,
        appId: String,
        packageName: String,
        forceRelaunch: Boolean = false
    ): Boolean = synchronized(pendingConfirmLaunchLock) {
        val state = _installState.value[appId] as? DownloadInstallState.PromptingInstaller ?: return false
        val now = SystemClock.elapsedRealtime()
        val lastLaunch = lastConfirmLaunchElapsedMs[appId] ?: 0L
        if (!forceRelaunch && (state.confirmLaunched || now - lastLaunch < 1500L)) {
            return true
        }
        val effectiveContext = resolveActiveLaunchContext(activityContext)
        val confirm = state.confirmIntent
        if (confirm != null) {
            return try {
                lastConfirmLaunchElapsedMs[appId] = now
                if (effectiveContext !is android.app.Activity) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                effectiveContext.startActivity(confirm)
                updateState(appId, state.copy(confirmLaunched = true))
                InstallDiagnosticsLogger.logStep(
                    appId = appId,
                    stage = "INSTALL_CONFIRM",
                    message = "Launched Android PackageInstaller confirmation dialog from foreground Activity",
                    level = DiagnosticLevel.INFO
                )
                true
            } catch (e: Exception) {
                InstallDiagnosticsLogger.logStep(
                    appId = appId,
                    stage = "INSTALL_CONFIRM",
                    message = "Failed to start PackageInstaller confirmation Intent: ${e.message}. Trying FileProvider fallback.",
                    level = DiagnosticLevel.WARN
                )
                val uri = state.apkUri
                if (uri != null) {
                    lastConfirmLaunchElapsedMs[appId] = now
                    updateState(appId, state.copy(confirmLaunched = true))
                    launchPackageInstaller(uri, effectiveContext)
                    true
                } else {
                    fallbackToStandardInstaller(appId, packageName.ifBlank { state.packageName })
                    false
                }
            }
        } else if (state.apkUri != null) {
            lastConfirmLaunchElapsedMs[appId] = now
            updateState(appId, state.copy(confirmLaunched = true))
            launchPackageInstaller(state.apkUri, effectiveContext)
            return true
        } else {
            fallbackToStandardInstaller(appId, packageName.ifBlank { state.packageName })
            return false
        }
    }

    fun fallbackToStandardInstaller(appId: String, packageName: String) {
        val state = _installState.value[appId]
        val rawCandidateFile = when {
            state is DownloadInstallState.ReadyToInstall && state.apkFile.exists() -> state.apkFile
            state is DownloadInstallState.PromptingInstaller && state.apkFile?.exists() == true -> state.apkFile
            else -> superStorageManager.getCachedApkFile(packageName)
        }

        if (rawCandidateFile == null || !rawCandidateFile.exists()) {
            InstallDiagnosticsLogger.logStep(
                appId,
                "FALLBACK_INSTALLER",
                "Verified APK file not found for $packageName",
                DiagnosticLevel.ERROR
            )
            updateState(appId, DownloadInstallState.Error("Verified APK file not found. Please retry installation."))
            return
        }

        val candidateFile = superStorageManager.ensureFileInFileProviderRoot(rawCandidateFile)
        val targetApp = cachedAppList.find { it.id == appId || it.packageName == packageName }
        val expectedCert = targetApp?.signingCertSha256?.ifBlank {
            (state as? DownloadInstallState.ReadyToInstall)?.signingCertSha256.orEmpty()
        } ?: (state as? DownloadInstallState.ReadyToInstall)?.signingCertSha256.orEmpty()
        val sigResult = signatureVerifier.verifyApkSignature(
            apkFile = candidateFile,
            expectedReleaseCertSha256 = expectedCert,
            expectedPackageName = packageName,
            requireExpectedHash = false,
            releaseSource = if (expectedCert.isNotBlank()) "release_metadata" else "apk_self_signed"
        )
        if (!sigResult.isAllowedToInstall) {
            try { candidateFile.delete() } catch (_: Exception) {}
            val isSigErr = sigResult is com.example.data.security.ApkSignatureVerificationResult.SignatureMismatch ||
                sigResult is com.example.data.security.ApkSignatureVerificationResult.MissingApkSignature
            val errType = if (isSigErr) InstallErrorType.SIGNATURE_CONFLICT else InstallErrorType.INVALID_APK
            updateState(appId, DownloadInstallState.Error(sigResult.failureMessage, errType, canRetry = !isSigErr))
            return
        }

        val fpReport = InstallDiagnosticsLogger.inspectFileProviderStatus(context, candidateFile, appId)
        if (!fpReport.isReadyForNativeInstaller) {
            updateState(
                appId,
                DownloadInstallState.Error(
                    fpReport.failureReason.ifBlank { "FileProvider failed to resolve content:// URI for APK." },
                    InstallErrorType.GENERAL
                )
            )
            return
        }

        val apkUri: Uri = Uri.parse(fpReport.resolvedContentUri)
        val effectiveContext = resolveActiveLaunchContext()
        val canLaunchDirectly = effectiveContext is android.app.Activity
        updateState(
            appId,
            DownloadInstallState.PromptingInstaller(
                confirmIntent = null,
                apkUri = apkUri,
                apkFile = candidateFile,
                packageName = packageName,
                confirmLaunched = canLaunchDirectly
            )
        )
        if (canLaunchDirectly) {
            launchPackageInstaller(apkUri, effectiveContext)
        }
    }

    private fun findAppIdForUriOrPending(apkUri: Uri): String? {
        val targetUriStr = apkUri.toString()
        return _installState.value.entries.firstOrNull { (_, state) ->
            (state as? DownloadInstallState.PromptingInstaller)?.apkUri?.toString() == targetUriStr ||
                (state as? DownloadInstallState.ReadyToInstall)?.apkUri?.toString() == targetUriStr
        }?.key
    }

    private fun hasActivePackageInstallerSession(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return try {
            context.packageManager.packageInstaller.mySessions.any { session ->
                session.appPackageName == packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Called when MainActivity resumes. Checks installation status of all apps
     * and clears any endless spinning states if installation was cancelled or completed.
     */
    fun onActivityResume(apps: List<StoreApp> = cachedAppList) {
        updateKnownApps(apps)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || canRequestPackageInstalls()) {
            showPermissionDialog.value = false
        }
        val currentStates = _installState.value
        val updatedStates = currentStates.toMutableMap()

        for (app in apps) {
            val isInstalled = isAppInstalled(app.packageName)
            val currentState = currentStates[app.id]
            val awaitingSystemInstaller = currentState is DownloadInstallState.PromptingInstaller ||
                currentState is DownloadInstallState.Installing
            val activeSession = awaitingSystemInstaller && hasActivePackageInstallerSession(app.packageName)
            val wasInstallerActivelyLaunched = (currentState is DownloadInstallState.PromptingInstaller && currentState.confirmLaunched) ||
                lastConfirmLaunchElapsedMs.containsKey(app.id)

            if (isInstalled) {
                val installedCode = getInstalledVersionCode(app.packageName)
                val targetCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode
                if (awaitingSystemInstaller && targetCode > installedCode) {
                    if (!activeSession) {
                        if (wasInstallerActivelyLaunched) {
                            schedulePostResumeSettlementCheck(
                                appId = app.id,
                                packageName = app.packageName,
                                targetVersionCode = targetCode,
                                isUpdateFlow = true
                            )
                        } else {
                            val cancelMsg = "Update installation was cancelled or did not complete."
                            updatedStates[app.id] = DownloadInstallState.Error(
                                message = cancelMsg,
                                errorType = InstallErrorType.USER_CANCELLED,
                                canRetry = true
                            )
                            ApkDownloadRegistry.update(app.id) {
                                it.copy(
                                    stage = ApkPreparationStage.CANCELLED,
                                    speedBytesPerSec = 0L,
                                    etaSeconds = -1L,
                                    statusDetail = "Update cancelled",
                                    errorMessage = cancelMsg,
                                    canRetry = true
                                )
                            }
                            pendingPackages.remove(app.packageName)
                        }
                    }
                } else {
                    val keepActiveUpdateFlow = targetCode > installedCode && currentState != null &&
                        currentState !is DownloadInstallState.Idle &&
                        currentState !is DownloadInstallState.Installed &&
                        !awaitingSystemInstaller
                    if (!keepActiveUpdateFlow && currentState !is DownloadInstallState.Error) {
                        if (awaitingSystemInstaller) {
                            cancelSettlementCheck(app.id)
                            val verification = verifyPostInstallStatus(
                                appId = app.id,
                                packageName = app.packageName,
                                expectedVersionCode = targetCode,
                                expectedCertSha256 = app.signingCertSha256
                            )
                            if (verification.verified) {
                                updatedStates[app.id] = DownloadInstallState.Installed
                                ApkDownloadRegistry.update(app.id) {
                                    it.copy(
                                        stage = ApkPreparationStage.COMPLETED,
                                        progress = 1f,
                                        speedBytesPerSec = 0L,
                                        etaSeconds = -1L,
                                        statusDetail = "Installed & verified on device",
                                        errorMessage = null,
                                        canRetry = false
                                    )
                                }
                                runCatching {
                                    onInstallationStatusChangedListener?.invoke(
                                        app.id,
                                        app.packageName,
                                        true,
                                        verification.installedVersionCode.toInt().coerceAtLeast(targetCode),
                                        verification.installedVersionName.ifBlank { app.versionName },
                                        verification.signingCertSha256.ifBlank { app.signingCertSha256 }
                                    )
                                }
                            } else {
                                updatedStates[app.id] = DownloadInstallState.Error(
                                    message = verification.reason.ifBlank { "Post-install verification failed." },
                                    errorType = InstallErrorType.SIGNATURE_CONFLICT,
                                    canRetry = false
                                )
                            }
                            pendingPackages.remove(app.packageName)
                        } else {
                            updatedStates[app.id] = DownloadInstallState.Installed
                            ApkDownloadRegistry.update(app.id) {
                                it.copy(
                                    stage = ApkPreparationStage.COMPLETED,
                                    progress = 1f,
                                    speedBytesPerSec = 0L,
                                    etaSeconds = -1L,
                                    statusDetail = "Installed on device",
                                    errorMessage = null,
                                    canRetry = false
                                )
                            }
                            pendingPackages.remove(app.packageName)
                        }
                    }
                }
            } else if (awaitingSystemInstaller) {
                if (!activeSession) {
                    if (wasInstallerActivelyLaunched) {
                        schedulePostResumeSettlementCheck(
                            appId = app.id,
                            packageName = app.packageName,
                            targetVersionCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode,
                            isUpdateFlow = false
                        )
                    } else {
                        val cancelMsg = "Installation was cancelled before completion. Tap Retry to install."
                        updatedStates[app.id] = DownloadInstallState.Error(
                            message = cancelMsg,
                            errorType = InstallErrorType.USER_CANCELLED,
                            canRetry = true
                        )
                        ApkDownloadRegistry.update(app.id) {
                            it.copy(
                                stage = ApkPreparationStage.CANCELLED,
                                speedBytesPerSec = 0L,
                                etaSeconds = -1L,
                                statusDetail = "Installation cancelled",
                                errorMessage = cancelMsg,
                                canRetry = true
                            )
                        }
                        pendingPackages.remove(app.packageName)
                    }
                }
            } else if (currentState is DownloadInstallState.Installed) {
                updatedStates[app.id] = DownloadInstallState.Idle
                pendingPackages.remove(app.packageName)
            }
        }

        val knownIds = apps.map { it.id }.toSet()
        for ((appId, currentState) in currentStates) {
            if (appId in knownIds) continue
            val awaitingSystemInstaller = currentState is DownloadInstallState.PromptingInstaller ||
                currentState is DownloadInstallState.Installing
            val wasInstallerActivelyLaunched = (currentState is DownloadInstallState.PromptingInstaller && currentState.confirmLaunched) ||
                lastConfirmLaunchElapsedMs.containsKey(appId)
            if (awaitingSystemInstaller) {
                val pkgName = (currentState as? DownloadInstallState.PromptingInstaller)?.packageName.orEmpty()
                if (pkgName.isNotBlank() && isAppInstalled(pkgName)) {
                    cancelSettlementCheck(appId)
                    updatedStates[appId] = DownloadInstallState.Installed
                    pendingPackages.remove(pkgName)
                } else if (pkgName.isBlank() || !hasActivePackageInstallerSession(pkgName)) {
                    if (wasInstallerActivelyLaunched) {
                        schedulePostResumeSettlementCheck(
                            appId = appId,
                            packageName = pkgName,
                            targetVersionCode = 0,
                            isUpdateFlow = false
                        )
                    } else {
                        val cancelMsg = "Installation was cancelled before completion. Tap Retry to install."
                        updatedStates[appId] = DownloadInstallState.Error(
                            message = cancelMsg,
                            errorType = InstallErrorType.USER_CANCELLED,
                            canRetry = true
                        )
                        ApkDownloadRegistry.update(appId) {
                            it.copy(
                                stage = ApkPreparationStage.CANCELLED,
                                speedBytesPerSec = 0L,
                                etaSeconds = -1L,
                                statusDetail = "Installation cancelled",
                                errorMessage = cancelMsg,
                                canRetry = true
                            )
                        }
                        if (pkgName.isNotBlank()) pendingPackages.remove(pkgName)
                    }
                }
            }
        }
        _installState.value = updatedStates

        // If user just granted "Install unknown apps" in Android Settings and returned, resume install automatically without another tap
        val resumeAppId = pendingPermissionInstallAppId
        if (resumeAppId != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || canRequestPackageInstalls())) {
            val activeSnap = ApkDownloadRegistry.getSnapshot(resumeAppId)
            if (activeSnap != null && activeSnap.stage.isActive && activeSnap.stage != ApkPreparationStage.INSTALLING) {
                showPermissionDialog.value = false
                return
            }
            val pendingState = updatedStates[resumeAppId]
            val targetApp = pendingPermissionInstallApp ?: apps.find { it.id == resumeAppId }
            val savedRecordCallback = pendingPermissionOnRecordDownload
            val readyApk = pendingPermissionApkFile?.takeIf { it.exists() }
                ?: targetApp?.let { superStorageManager.getCachedApkFile(it.packageName) }
            clearPendingPermissionInstall()
            showPermissionDialog.value = false
            var canUseReadyApk = false
            var readyValidation: com.example.data.storage.ApkValidationResult? = null
            var stagedApk: File? = null
            if (targetApp != null && readyApk != null && readyApk.exists() && readyApk.length() > 1024L) {
                val candidateStaged = superStorageManager.ensureFileInFileProviderRoot(readyApk)
                val validation = superStorageManager.validateApkArchive(
                    file = candidateStaged,
                    expectedPackageName = targetApp.packageName,
                    expectedSha256 = targetApp.sha256Checksum,
                    enforceDeviceMinSdk = false
                )
                val targetCode = targetApp.resolvedPublishedVersionCode.takeIf { it > 0 } ?: targetApp.versionCode
                val isStaleVersion = validation.isValid && targetCode > 0 && validation.versionCode > 0 && validation.versionCode < targetCode
                val hasRemoteFallback = targetApp.apkDownloadUrl.isNotBlank() || targetApp.apkStoragePath.isNotBlank()
                if (validation.isValid && !isStaleVersion) {
                    canUseReadyApk = true
                    readyValidation = validation
                    stagedApk = candidateStaged
                } else {
                    runCatching { candidateStaged.delete() }
                    runCatching { readyApk.delete() }
                    if (!hasRemoteFallback && !validation.isValid) {
                        val errType = if (validation.errorCategory == com.example.data.storage.ApkValidationError.SHA256_MISMATCH) {
                            InstallErrorType.SHA256_MISMATCH
                        } else if (validation.errorCategory == com.example.data.storage.ApkValidationError.SIGNATURE_CONFLICT ||
                            validation.errorCategory == com.example.data.storage.ApkValidationError.UNSIGNED_APK ||
                            validation.errorCategory == com.example.data.storage.ApkValidationError.INVALID_SIGNATURE
                        ) {
                            InstallErrorType.SIGNATURE_CONFLICT
                        } else {
                            InstallErrorType.INVALID_APK
                        }
                        updateState(
                            resumeAppId,
                            DownloadInstallState.Error(
                                validation.reason,
                                errType,
                                canRetry = errType != InstallErrorType.SIGNATURE_CONFLICT
                            )
                        )
                        return
                    }
                }
            }

            if (targetApp != null && canUseReadyApk && stagedApk != null && readyValidation != null) {
                val sigResult = signatureVerifier.verifyApkSignature(
                    apkFile = stagedApk,
                    expectedReleaseCertSha256 = targetApp.signingCertSha256,
                    expectedPackageName = targetApp.packageName,
                    requireExpectedHash = false,
                    releaseSource = if (targetApp.signingCertSha256.isNotBlank()) "release_metadata" else "apk_self_signed"
                )
                if (!sigResult.isAllowedToInstall) {
                    try { stagedApk.delete() } catch (_: Exception) {}
                    updateState(
                        resumeAppId,
                        DownloadInstallState.Error(sigResult.failureMessage, InstallErrorType.SIGNATURE_CONFLICT, canRetry = false)
                    )
                    return
                }
                val fpReport = InstallDiagnosticsLogger.inspectFileProviderStatus(context, stagedApk, resumeAppId)
                val resolvedUri = if (fpReport.resolvedContentUri.isNotBlank()) {
                    Uri.parse(fpReport.resolvedContentUri)
                } else {
                    Uri.fromFile(stagedApk)
                }
                updateState(
                    resumeAppId,
                    DownloadInstallState.ReadyToInstall(
                        apkFile = stagedApk,
                        apkUri = resolvedUri,
                        packageName = readyValidation.packageName.ifBlank { targetApp.packageName },
                        versionName = readyValidation.versionName.ifBlank { targetApp.versionName },
                        versionCode = readyValidation.versionCode.takeIf { it > 0 }
                            ?: targetApp.resolvedPublishedVersionCode.takeIf { it > 0 }
                            ?: targetApp.versionCode,
                        sha256 = readyValidation.sha256.ifBlank { superStorageManager.computeSha256(stagedApk) },
                        signingCertSha256 = readyValidation.signingCertSha256
                    )
                )
                confirmReadyInstall(resumeAppId, targetApp.packageName)
            } else if (targetApp != null) {
                runCatching { savedRecordCallback?.invoke() }
                pendingPackages[targetApp.packageName] = targetApp.id
                updateState(resumeAppId, DownloadInstallState.CheckingFile("Permission granted — starting APK download..."))
                ApkDownloadService.startDownload(
                    context = context,
                    app = targetApp,
                    autoInstall = true
                )
            } else if (pendingState is DownloadInstallState.Error &&
                pendingState.errorType == InstallErrorType.INSTALL_PERMISSION_REQUIRED
            ) {
                updateState(resumeAppId, DownloadInstallState.Idle)
            }
        }
    }

    /**
     * Unified click dispatcher for Install / Update / Confirm / Retry across catalog cards & details screens.
     */
    suspend fun handleAppAction(
        activityContext: Context,
        app: StoreApp,
        onRecordDownload: () -> Unit = {}
    ) {
        when (val state = getStateForApp(app.id)) {
            is DownloadInstallState.ReadyToInstall -> {
                confirmReadyInstall(app.id, app.packageName)
            }
            is DownloadInstallState.PromptingInstaller -> {
                launchPendingConfirmation(activityContext, app.id, app.packageName, forceRelaunch = true)
            }
            is DownloadInstallState.Error -> {
                if (state.errorType == InstallErrorType.INSTALL_PERMISSION_REQUIRED &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !canRequestPackageInstalls()
                ) {
                    openUnknownAppSourcesSettings(app.id)
                } else {
                    val cached = superStorageManager.getCachedApkFile(app.packageName)
                    if (state.errorType == InstallErrorType.INSTALL_PERMISSION_REQUIRED && cached != null && cached.exists()) {
                        val fp = InstallDiagnosticsLogger.inspectFileProviderStatus(context, cached, app.id)
                        if (fp.isReadyForNativeInstaller) {
                            updateState(
                                app.id,
                                DownloadInstallState.ReadyToInstall(
                                    apkFile = cached,
                                    apkUri = Uri.parse(fp.resolvedContentUri),
                                    packageName = app.packageName,
                                    versionName = app.versionName,
                                    versionCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode
                                )
                            )
                            confirmReadyInstall(app.id, app.packageName)
                            return
                        }
                    }
                    resetState(app.id)
                    onRecordDownload()
                    downloadAndInstall(app)
                }
            }
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
                    markPendingPermissionInstall(
                        appId = app.id,
                        apkFile = superStorageManager.getCachedApkFile(app.packageName),
                        app = app,
                        onRecordDownload = onRecordDownload
                    )
                    showPermissionDialog.value = true
                    updateState(
                        app.id,
                        DownloadInstallState.Error(
                            message = "Allow Moonask Store to install apps in system Settings to continue.",
                            errorType = InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                            canRetry = true
                        )
                    )
                } else {
                    onRecordDownload()
                    downloadAndInstall(app)
                }
            }
        }
    }

    fun confirmReadyInstall(appId: String, packageName: String) {
        val state = _installState.value[appId]
        val apkFile = (state as? DownloadInstallState.ReadyToInstall)?.apkFile ?: superStorageManager.getCachedApkFile(packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !installerService.canRequestPackageInstalls()) {
            markPendingPermissionInstall(appId, apkFile)
            showPermissionDialog.value = true
            updateState(
                appId,
                DownloadInstallState.Error(
                    message = "Permission required: Allow MoonAsk Store to install apps in Android Settings.",
                    errorType = InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                    canRetry = true
                )
            )
            return
        }
        if (apkFile == null || !apkFile.exists()) {
            updateState(appId, DownloadInstallState.Error("Verified APK not found. Tap Retry to download.", InstallErrorType.DOWNLOAD_FAILED))
            return
        }
        clearPendingPermissionInstall()
        val targetApp = cachedAppList.find { it.id == appId || it.packageName == packageName }
        val targetName = targetApp?.name ?: packageName
        val expectedSha = targetApp?.sha256Checksum?.ifBlank {
            (state as? DownloadInstallState.ReadyToInstall)?.sha256.orEmpty()
        } ?: (state as? DownloadInstallState.ReadyToInstall)?.sha256.orEmpty()
        val expectedCert = targetApp?.signingCertSha256?.ifBlank {
            (state as? DownloadInstallState.ReadyToInstall)?.signingCertSha256.orEmpty()
        } ?: (state as? DownloadInstallState.ReadyToInstall)?.signingCertSha256.orEmpty()

        val sigResult = signatureVerifier.verifyApkSignature(
            apkFile = apkFile,
            expectedReleaseCertSha256 = expectedCert,
            expectedPackageName = packageName,
            requireExpectedHash = false,
            releaseSource = if (expectedCert.isNotBlank()) "release_metadata" else "apk_self_signed"
        )
        if (!sigResult.isAllowedToInstall) {
            try { apkFile.delete() } catch (_: Exception) {}
            val isSigErr = sigResult is com.example.data.security.ApkSignatureVerificationResult.SignatureMismatch ||
                sigResult is com.example.data.security.ApkSignatureVerificationResult.MissingApkSignature
            val errType = if (isSigErr) InstallErrorType.SIGNATURE_CONFLICT else InstallErrorType.INVALID_APK
            ApkDownloadRegistry.update(appId.ifBlank { packageName }) {
                it.copy(
                    stage = ApkPreparationStage.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    signatureVerified = false,
                    statusDetail = "Signature verification failed",
                    errorMessage = sigResult.failureMessage,
                    canRetry = !isSigErr
                )
            }
            updateState(appId, DownloadInstallState.Error(sigResult.failureMessage, errType, canRetry = !isSigErr))
            return
        }

        updateState(appId, DownloadInstallState.Installing(0.5f, silentMode = true))

        when (val outcome = installerService.installApkFile(
            apkFile = apkFile,
            appId = appId,
            appName = targetName,
            expectedPackageName = packageName,
            expectedSha256 = expectedSha
        )) {
            is ApkInstallSessionOutcome.SessionCommitted,
            is ApkInstallSessionOutcome.FileProviderIntentLaunched -> Unit
            is ApkInstallSessionOutcome.PermissionRequired -> {
                markPendingPermissionInstall(appId, apkFile)
                showPermissionDialog.value = true
                updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = outcome.message,
                        errorType = InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                        canRetry = true
                    )
                )
            }
            is ApkInstallSessionOutcome.Failed -> {
                val mappedError = when (outcome.errorCode) {
                    "SHA256_MISMATCH" -> InstallErrorType.SHA256_MISMATCH
                    "SIGNATURE_CONFLICT" -> InstallErrorType.SIGNATURE_CONFLICT
                    "INCOMPATIBLE_SDK" -> InstallErrorType.INCOMPATIBLE_SDK
                    "INVALID_APK" -> InstallErrorType.INVALID_APK
                    else -> null
                }
                if (mappedError != null) {
                    val allowRetry = mappedError != InstallErrorType.SIGNATURE_CONFLICT &&
                        mappedError != InstallErrorType.INCOMPATIBLE_SDK
                    ApkDownloadRegistry.update(appId.ifBlank { packageName }) {
                        it.copy(
                            stage = ApkPreparationStage.FAILED,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            statusDetail = "Verification failed",
                            errorMessage = outcome.message,
                            canRetry = allowRetry
                        )
                    }
                    updateState(
                        appId,
                        DownloadInstallState.Error(
                            message = outcome.message,
                            errorType = mappedError,
                            canRetry = allowRetry
                        )
                    )
                } else {
                    fallbackToStandardInstaller(appId, packageName)
                }
            }
        }
    }

    fun startBackgroundInstallService(app: StoreApp, autoInstall: Boolean = true) {
        pendingPackages[app.packageName] = app.id
        ApkDownloadService.startDownload(
            context = context,
            app = app,
            autoInstall = autoInstall
        )
    }

    fun downloadAndPrepareOnly(app: StoreApp) {
        startBackgroundInstallService(app, autoInstall = false)
    }

    fun pauseDownload(appId: String) {
        ApkDownloadService.pauseDownload(context, appId)
    }

    fun resumeDownload(appId: String) {
        ApkDownloadService.resumeDownload(context, appId)
    }

    fun installPreparedApk(appId: String) {
        val snap = ApkDownloadRegistry.getSnapshot(appId)
        val state = getStateForApp(appId)
        val apkFile = when {
            state is DownloadInstallState.ReadyToInstall && state.apkFile.exists() -> state.apkFile
            snap != null && snap.preparedApkPath.isNotBlank() && File(snap.preparedApkPath).exists() -> File(snap.preparedApkPath)
            else -> null
        }
        val pkg = when {
            state is DownloadInstallState.ReadyToInstall && state.packageName.isNotBlank() -> state.packageName
            snap != null -> snap.packageName
            else -> ""
        }
        if (apkFile == null || pkg.isBlank()) {
            updateState(appId, DownloadInstallState.Error("Prepared APK not found. Tap Retry to download.", InstallErrorType.DOWNLOAD_FAILED))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
            markPendingPermissionInstall(appId, apkFile)
            showPermissionDialog.value = true
            updateState(
                appId,
                DownloadInstallState.Error(
                    "Install permission disabled: Enable 'Allow from this source' in Settings, then tap Retry.",
                    InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                    canRetry = true
                )
            )
            return
        }
        pendingPackages[pkg] = appId
        ApkDownloadRegistry.update(appId) {
            it.copy(stage = ApkPreparationStage.INSTALLING, statusDetail = "Launching Android Package Installer...")
        }
        confirmReadyInstall(appId, pkg)
    }

    fun cancelDownload(appId: String) {
        com.example.data.storage.SuperApkStorageManager.cancelActiveDownload(appId)
        ApkDownloadService.cancelDownload(context, appId)
        ApkDownloadInstallService.cancelDownload(context, appId)
        updateState(appId, DownloadInstallState.Idle)
    }

    fun resetState(appId: String) {
        updateState(appId, DownloadInstallState.Idle)
    }

    fun updateState(appId: String, state: DownloadInstallState) {
        if (state !is DownloadInstallState.PromptingInstaller && state !is DownloadInstallState.Installing) {
            cancelSettlementCheck(appId)
            lastConfirmLaunchElapsedMs.remove(appId)
        }
        _installState.value = _installState.value + (appId to state)
    }

    fun calculateSha256(file: File): String {
        return superStorageManager.computeSha256(file).ifBlank {
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        }
    }

    // Gmail & Android Native Sharing
    fun shareAppViaGmail(app: StoreApp) {
        val subject = "Download ${app.name} (v${app.versionName}) on MoonAsk Store"
        val listingUrl = "https://moonask.store/app/${app.id}"
        val directApkUrl = app.apkDownloadUrl.ifBlank { "https://moonask.store/download/${app.id}.apk" }

        val body = """
            Hey,
            
            Check out "${app.name}" on MoonAsk Store!
            
            📱 App Details:
            • Version: ${app.versionName} (${app.versionCode})
            • Category: ${app.categoryId.replaceFirstChar { it.uppercase() }}
            • Size: ${app.sizeMb} MB
            • Rating: ★ ${app.rating} (${app.reviewCount} reviews)
            • Description: ${app.shortDescription}
            
            🔗 MoonAsk Store Listing:
            $listingUrl
            
            📥 Direct APK Download Link:
            $directApkUrl
            
            💡 How to Install:
            1. Download the APK file from the link above.
            2. When prompted by Android, allow installation from this source.
            3. Tap Install on the Android system installer dialog.
            
            Distributed via MoonAsk Store — Safe, Fast, Open Android Distribution.
        """.trimIndent()

        // Send via Gmail specifically or fallback to email client
        val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            context.startActivity(emailIntent)
        } catch (_: Exception) {
            // General share sheet
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
            }
            val chooser = Intent.createChooser(shareIntent, "Share ${app.name} via").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    fun shareAppNative(app: StoreApp) {
        val text = "Get ${app.name} on MoonAsk Store: https://moonask.store/app/${app.id}\nDownload APK: https://moonask.store/download/${app.id}.apk"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Check out ${app.name}")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(shareIntent, "Share App").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
