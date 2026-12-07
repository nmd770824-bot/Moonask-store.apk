package com.example.data.installer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.data.model.SelfUpdateTransferState
import com.example.data.model.StoreSelfUpdate
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SupabaseStoreService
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

/**
 * Shared coordinator between [SelfUpdateForegroundService], [PackageInstallStatusReceiver],
 * [MainActivity], and Compose UI screens for MoonAsk Store multi-device self-updates.
 */
object SelfUpdateServiceCoordinator {
    const val SELF_UPDATE_APP_ID = "moonask_store_self_update"

    private val _state = MutableStateFlow<SelfUpdateTransferState>(SelfUpdateTransferState.Idle)
    val state: StateFlow<SelfUpdateTransferState> = _state.asStateFlow()

    val showPermissionDialog = MutableStateFlow(false)
    val lastConfirmIntent = MutableStateFlow<Intent?>(null)
    val lastApkUri = MutableStateFlow<Uri?>(null)
    val lastApkFile = MutableStateFlow<File?>(null)

    @Volatile
    internal var activeTargetVersionCode: Int = 0

    @Volatile
    internal var activeTargetVersionName: String = ""

    fun updateState(newState: SelfUpdateTransferState) {
        _state.value = newState
    }

    fun reset() {
        lastConfirmIntent.value = null
        activeTargetVersionCode = 0
        activeTargetVersionName = ""
        _state.value = SelfUpdateTransferState.Idle
    }

    fun readInstalledStoreVersion(context: Context): Pair<Int, String> {
        return try {
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode
            }
            val name = pkgInfo.versionName?.trim().orEmpty().ifBlank { "1.0" }
            code.coerceAtLeast(1) to name
        } catch (_: Throwable) {
            1 to "1.0"
        }
    }

    fun onPackageInstallCallback(
        context: Context,
        status: Int,
        message: String,
        confirmIntent: Intent?
    ) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                val (code, name) = readInstalledStoreVersion(context)
                lastConfirmIntent.value = null
                _state.value = SelfUpdateTransferState.UpToDate(name, code)
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                lastConfirmIntent.value = confirmIntent
                _state.value = SelfUpdateTransferState.PendingUserAction(
                    targetVersionName = activeTargetVersionName,
                    targetVersionCode = activeTargetVersionCode
                )
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                _state.value = SelfUpdateTransferState.Error(
                    message = "Signing certificate conflict: installed MoonAsk Store signature differs from update APK.",
                    targetVersionCode = activeTargetVersionCode
                )
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = SelfUpdateTransferState.Error(
                    message = "Store update installation was cancelled. Tap Update Now to resume.",
                    targetVersionCode = activeTargetVersionCode
                )
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                _state.value = SelfUpdateTransferState.Error(
                    message = "Insufficient storage space on device to install MoonAsk Store update.",
                    targetVersionCode = activeTargetVersionCode
                )
            }
            else -> {
                val apkFile = lastApkFile.value
                val apkUri = lastApkUri.value
                if (apkFile != null && apkFile.exists() && apkUri != null) {
                    _state.value = SelfUpdateTransferState.PendingUserAction(
                        targetVersionName = activeTargetVersionName,
                        targetVersionCode = activeTargetVersionCode
                    )
                } else {
                    _state.value = SelfUpdateTransferState.Error(
                        message = message.ifBlank { "MoonAsk Store installer returned status $status." },
                        targetVersionCode = activeTargetVersionCode
                    )
                }
            }
        }
    }

    fun launchPendingConfirmation(activityContext: Context): Boolean {
        val installerMgr = PackageInstallerManager.instance ?: PackageInstallerManager(activityContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !installerMgr.canRequestPackageInstalls()) {
            showPermissionDialog.value = true
            return false
        }

        val confirm = lastConfirmIntent.value
        if (confirm != null) {
            return try {
                if (activityContext !is android.app.Activity) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activityContext.startActivity(confirm)
                lastConfirmIntent.value = null
                true
            } catch (_: Exception) {
                launchFileProviderInstaller(activityContext)
            }
        }
        return launchFileProviderInstaller(activityContext)
    }

    private fun launchFileProviderInstaller(context: Context): Boolean {
        val file = lastApkFile.value
        val uri = lastApkUri.value ?: file?.let {
            try {
                SuperApkStorageManager(context).resolveStoreSelfUpdateFileProviderUri(it)
            } catch (_: Exception) {
                null
            }
        }
        if (uri == null) return false

        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            val resolved = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in resolved) {
                context.grantUriPermission(
                    info.activityInfo.packageName,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e("SelfUpdateCoordinator", "Failed to launch FileProvider installer: ${e.message}", e)
            _state.value = SelfUpdateTransferState.Error(
                message = "Could not open Android Package Installer: ${e.localizedMessage ?: "Unsupported action"}",
                targetVersionCode = activeTargetVersionCode
            )
            false
        }
    }

    fun onActivityResume(context: Context, currentSelfUpdate: StoreSelfUpdate? = null) {
        val (installedCode, installedName) = readInstalledStoreVersion(context)
        val cur = _state.value
        if (currentSelfUpdate != null && currentSelfUpdate.latestVersionCode > 0 &&
            installedCode >= currentSelfUpdate.latestVersionCode &&
            cur !is SelfUpdateTransferState.Idle
        ) {
            lastConfirmIntent.value = null
            _state.value = SelfUpdateTransferState.UpToDate(installedName, installedCode)
            return
        }
        if ((cur is SelfUpdateTransferState.PendingUserAction || cur is SelfUpdateTransferState.Installing) &&
            activeTargetVersionCode > 0 && installedCode < activeTargetVersionCode
        ) {
            // Keep ReadyToInstall if user hasn't finished confirming or let them retry cleanly
            val readyFile = lastApkFile.value
            val readyUri = lastApkUri.value
            if (readyFile != null && readyFile.exists() && readyUri != null && lastConfirmIntent.value == null) {
                _state.value = SelfUpdateTransferState.ReadyToInstall(
                    targetVersionName = activeTargetVersionName,
                    targetVersionCode = activeTargetVersionCode,
                    apkFilePath = readyFile.absolutePath,
                    contentUriString = readyUri.toString()
                )
            }
        }
    }
}

/**
 * Dedicated Android ForegroundService for MoonAsk Store Multi-Device Self-Updates.
 * Responsibilities:
 * 1. Reads latest MoonAsk Store self-update config from Supabase or local persistence.
 * 2. Downloads exact `apkStoragePath` into FileProvider-backed internal storage.
 * 3. Verifies exact file size, SHA-256 checksum, `com.moonask.store` package name,
 *    strictly higher `versionCode`, and matching signing certificate.
 * 4. Generates `FileProvider` `content://` URI (`com.moonask.store.provider`) with read grants
 *    and launches Android's official PackageInstaller session / confirmation UI.
 * 5. Preserves all local user & store data in place across app updates.
 */
class SelfUpdateForegroundService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private var activeJob: Job? = null

    private val storageManager by lazy { SuperApkStorageManager(applicationContext) }
    private val persistence by lazy { StoreLocalPersistenceManager(applicationContext) }
    private val supabaseService by lazy { SupabaseStoreService(applicationContext, persistence) }
    private val silentInstaller by lazy { SilentPackageInstaller(applicationContext) }

    companion object {
        const val CHANNEL_ID = "moonask_self_update_channel"
        const val NOTIFICATION_ID = 2048

        const val ACTION_START_SELF_UPDATE = "com.moonask.store.action.START_SELF_UPDATE"
        const val ACTION_CANCEL_SELF_UPDATE = "com.moonask.store.action.CANCEL_SELF_UPDATE"

        private const val EXTRA_VERSION_NAME = "extra_version_name"
        private const val EXTRA_VERSION_CODE = "extra_version_code"
        private const val EXTRA_STORAGE_PATH = "extra_storage_path"
        private const val EXTRA_DOWNLOAD_URL = "extra_download_url"
        private const val EXTRA_SHA256 = "extra_sha256"
        private const val EXTRA_FILE_SIZE = "extra_file_size"
        private const val EXTRA_SIGNING_CERT = "extra_signing_cert"
        private const val EXTRA_STATUS = "extra_status"

        private const val TAG = "SelfUpdateFgService"

        fun startUpdate(context: Context, selfUpdate: StoreSelfUpdate? = null) {
            val intent = Intent(context, SelfUpdateForegroundService::class.java).apply {
                action = ACTION_START_SELF_UPDATE
                if (selfUpdate != null) {
                    putExtra(EXTRA_VERSION_NAME, selfUpdate.latestVersionName)
                    putExtra(EXTRA_VERSION_CODE, selfUpdate.latestVersionCode)
                    putExtra(EXTRA_STORAGE_PATH, selfUpdate.apkStoragePath)
                    putExtra(EXTRA_DOWNLOAD_URL, selfUpdate.apkDownloadUrl)
                    putExtra(EXTRA_SHA256, selfUpdate.apkSha256)
                    putExtra(EXTRA_FILE_SIZE, selfUpdate.apkFileSize)
                    putExtra(EXTRA_SIGNING_CERT, selfUpdate.signingCertificateSha256)
                    putExtra(EXTRA_STATUS, selfUpdate.status)
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to start SelfUpdateForegroundService: ${e.message}", e)
                SelfUpdateServiceCoordinator.updateState(
                    SelfUpdateTransferState.Error(
                        message = "Could not start store update service: ${e.localizedMessage ?: "Foreground restriction"}"
                    )
                )
            }
        }

        fun cancelUpdate(context: Context) {
            SuperApkStorageManager.cancelActiveDownload(SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID)
            val intent = Intent(context, SelfUpdateForegroundService::class.java).apply {
                action = ACTION_CANCEL_SELF_UPDATE
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_SELF_UPDATE -> {
                SuperApkStorageManager.cancelActiveDownload(SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID)
                activeJob?.cancel()
                SelfUpdateServiceCoordinator.reset()
                try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
                stopSelf(startId)
            }
            ACTION_START_SELF_UPDATE, null -> {
                val notification = buildNotification(
                    title = "MoonAsk Store Update",
                    content = "Checking latest store release...",
                    progressPercent = 0,
                    indeterminate = true
                )
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceCompat.startForeground(
                            this,
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "startForeground notice: ${e.message}")
                }

                activeJob?.cancel()
                activeJob = scope.launch {
                    try {
                        executeSelfUpdate(intent)
                    } finally {
                        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun executeSelfUpdate(intent: Intent?) {
        SelfUpdateServiceCoordinator.updateState(SelfUpdateTransferState.Checking)
        val (installedCode, installedName) = SelfUpdateServiceCoordinator.readInstalledStoreVersion(applicationContext)

        // Read latest store self-update config from Supabase (if configured) or local persistence/intent extras
        val cloudConfig = if (supabaseService.isConfigured()) {
            supabaseService.fetchStoreSelfUpdate().getOrNull()
        } else {
            null
        } ?: persistence.loadSelfUpdate()
        val effectiveConfig = cloudConfig ?: run {
            val extraStatus = intent?.getStringExtra(EXTRA_STATUS).orEmpty()
            val extraCode = intent?.getIntExtra(EXTRA_VERSION_CODE, 0) ?: 0
            val extraName = intent?.getStringExtra(EXTRA_VERSION_NAME).orEmpty()
            val extraPath = intent?.getStringExtra(EXTRA_STORAGE_PATH).orEmpty()
            val extraUrl = intent?.getStringExtra(EXTRA_DOWNLOAD_URL).orEmpty()
            val extraSha = intent?.getStringExtra(EXTRA_SHA256).orEmpty()
            val extraSize = intent?.getLongExtra(EXTRA_FILE_SIZE, 0L) ?: 0L
            val extraCert = intent?.getStringExtra(EXTRA_SIGNING_CERT).orEmpty()
            if (extraStatus.equals("Published", ignoreCase = true) && extraCode > 0) {
                StoreSelfUpdate(
                    currentVersionCode = installedCode,
                    currentVersionName = installedName,
                    latestVersionCode = extraCode,
                    latestVersionName = extraName,
                    apkStoragePath = extraPath,
                    apkDownloadUrl = extraUrl,
                    apkSha256 = extraSha,
                    apkFileSize = extraSize,
                    signingCertificateSha256 = extraCert,
                    status = extraStatus
                )
            } else {
                null
            }
        }

        if (effectiveConfig == null ||
            !effectiveConfig.status.equals("Published", ignoreCase = true) ||
            !effectiveConfig.hasVerifiedApkSource
        ) {
            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.UpToDate(installedName, installedCode)
            )
            return
        }

        if (effectiveConfig.latestVersionCode <= installedCode) {
            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.UpToDate(installedName, installedCode)
            )
            return
        }

        SelfUpdateServiceCoordinator.activeTargetVersionCode = effectiveConfig.latestVersionCode
        SelfUpdateServiceCoordinator.activeTargetVersionName = effectiveConfig.latestVersionName

        try {
            val apkFile = storageManager.downloadStoreSelfUpdateApk(
                apkStoragePath = effectiveConfig.apkStoragePath,
                apkDownloadUrl = effectiveConfig.apkDownloadUrl,
                expectedVersionCode = effectiveConfig.latestVersionCode,
                installedVersionCode = installedCode,
                expectedSha256 = effectiveConfig.apkSha256,
                expectedSizeBytes = effectiveConfig.apkFileSize,
                expectedSigningCertSha256 = effectiveConfig.signingCertificateSha256,
                onProgress = { progress, downloaded, total ->
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    SelfUpdateServiceCoordinator.updateState(
                        SelfUpdateTransferState.Downloading(
                            targetVersionName = effectiveConfig.latestVersionName,
                            targetVersionCode = effectiveConfig.latestVersionCode,
                            progress = progress,
                            downloadedBytes = downloaded,
                            totalBytes = total
                        )
                    )
                    updateProgressNotification(
                        title = "Downloading MoonAsk Store v${effectiveConfig.latestVersionName}",
                        content = "$pct% completed",
                        progressPercent = pct,
                        indeterminate = total <= 0L
                    )
                }
            )

            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.Verifying(
                    targetVersionName = effectiveConfig.latestVersionName,
                    targetVersionCode = effectiveConfig.latestVersionCode
                )
            )
            updateProgressNotification(
                title = "Verifying MoonAsk Store v${effectiveConfig.latestVersionName}",
                content = "Checking SHA-256 signature & package integrity...",
                progressPercent = 100,
                indeterminate = true
            )

            val contentUri = storageManager.resolveStoreSelfUpdateFileProviderUri(apkFile)
            SelfUpdateServiceCoordinator.lastApkFile.value = apkFile
            SelfUpdateServiceCoordinator.lastApkUri.value = contentUri

            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.ReadyToInstall(
                    targetVersionName = effectiveConfig.latestVersionName,
                    targetVersionCode = effectiveConfig.latestVersionCode,
                    apkFilePath = apkFile.absolutePath,
                    contentUriString = contentUri.toString()
                )
            )

            val canInstallPackages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                packageManager.canRequestPackageInstalls()
            } else {
                true
            }
            if (!canInstallPackages) {
                SelfUpdateServiceCoordinator.showPermissionDialog.value = true
                return
            }

            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.Installing(
                    targetVersionName = effectiveConfig.latestVersionName,
                    targetVersionCode = effectiveConfig.latestVersionCode
                )
            )

            val sessionCommitted = withContext(Dispatchers.IO) {
                silentInstaller.installApkSilently(
                    appId = SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID,
                    packageName = applicationContext.packageName,
                    apkFile = apkFile
                )
            }
            if (!sessionCommitted) {
                SelfUpdateServiceCoordinator.updateState(
                    SelfUpdateTransferState.PendingUserAction(
                        targetVersionName = effectiveConfig.latestVersionName,
                        targetVersionCode = effectiveConfig.latestVersionCode
                    )
                )
            }
        } catch (ce: CancellationException) {
            SelfUpdateServiceCoordinator.reset()
        } catch (se: SecurityException) {
            Log.e(TAG, "Self-update verification failed: ${se.message}", se)
            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.Error(
                    message = se.localizedMessage ?: "Store update security verification failed.",
                    targetVersionCode = effectiveConfig.latestVersionCode
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Self-update failed: ${e.message}", e)
            SelfUpdateServiceCoordinator.updateState(
                SelfUpdateTransferState.Error(
                    message = e.localizedMessage ?: "Failed to download MoonAsk Store update.",
                    targetVersionCode = effectiveConfig.latestVersionCode
                )
            )
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "MoonAsk Store Self-Update",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Downloads and verifies MoonAsk Store app updates"
                    setSound(null, null)
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(
        title: String,
        content: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("EXTRA_STORE_SELF_UPDATE", true)
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getActivity(this, 2048, openIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setProgress(100, progressPercent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateProgressNotification(
        title: String,
        content: String,
        progressPercent: Int,
        indeterminate: Boolean
    ) {
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            mgr.notify(NOTIFICATION_ID, buildNotification(title, content, progressPercent, indeterminate))
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        job.cancel()
        super.onDestroy()
    }
}
