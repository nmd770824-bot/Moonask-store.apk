package com.example.data.installer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.data.model.DeviceCompatibilityResult
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.storage.SuperApkStorageManager
import java.io.File

enum class PluginInstallStage(val buttonLabel: String) {
    INSTALL("Install"),
    UPDATE("Update"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    INSTALLING("Installing"),
    OPEN("Open"),
    FAILED("Retry")
}

data class PluginInstallStatusSnapshot(
    val appId: String,
    val packageName: String,
    val stage: PluginInstallStage,
    val progress: Float = 0f,
    val installedVersionCode: Long = -1L,
    val targetVersionCode: Int = 0,
    val statusMessage: String = "",
    val canRetry: Boolean = false
)

/**
 * Native Android APK Installer Plugin for MoonAsk Store.
 * Coordinates universal APK compatibility validation, unknown-sources permission handling,
 * resumable private-cache/vault downloading, SHA-256 verification, FileProvider URI exposure,
 * Android PackageInstaller Session / ACTION_VIEW prompting (with standard user confirmation),
 * installed versionCode comparison, and app launching.
 */
class MoonAskApkInstallerPlugin(
    private val context: Context,
    private val installerManager: PackageInstallerManager
) {
    private val storageManager: SuperApkStorageManager
        get() = installerManager.superStorageManager

    fun checkCompatibility(app: StoreApp): DeviceCompatibilityResult {
        return storageManager.checkDeviceCompatibility(
            appMinSdk = app.minSdk,
            supportedArchitectures = app.supportedArchitectures,
            isSplitApkBundle = app.isSplitApkBundle
        )
    }

    fun canRequestPackageInstalls(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || installerManager.canRequestPackageInstalls()
    }

    fun openUnknownAppSourcesSettings(pendingAppId: String? = null) {
        installerManager.openUnknownAppSourcesSettings(pendingAppId)
    }

    fun isPackageInstalled(packageName: String): Boolean {
        return packageName.isNotBlank() && installerManager.isAppInstalled(packageName)
    }

    fun getInstalledVersionCode(packageName: String): Long {
        if (packageName.isBlank()) return -1L
        return installerManager.getInstalledVersionCode(packageName)
    }

    fun resolveStage(
        app: StoreApp,
        rawState: DownloadInstallState = installerManager.getStateForApp(app.id)
    ): PluginInstallStage {
        val installedCode = getInstalledVersionCode(app.packageName)
        val isInstalled = installedCode >= 0L
        val targetVersionCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode

        return when (rawState) {
            is DownloadInstallState.Preparing,
            is DownloadInstallState.CheckingFile,
            is DownloadInstallState.UsingOriginalApk,
            is DownloadInstallState.Downloading -> PluginInstallStage.DOWNLOADING
            is DownloadInstallState.VerifyingChecksum,
            is DownloadInstallState.ReadyToInstall -> PluginInstallStage.VERIFYING
            is DownloadInstallState.Installing,
            is DownloadInstallState.PromptingInstaller -> PluginInstallStage.INSTALLING
            is DownloadInstallState.Installed -> {
                if ((app.publicationStatus == PublicationStatus.PUBLISHED || app.publicationStatus == PublicationStatus.APPROVED) &&
                    isInstalled && targetVersionCode > installedCode
                ) {
                    PluginInstallStage.UPDATE
                } else if (isInstalled) {
                    PluginInstallStage.OPEN
                } else {
                    PluginInstallStage.INSTALL
                }
            }
            is DownloadInstallState.Error -> PluginInstallStage.FAILED
            is DownloadInstallState.Idle -> {
                if (isInstalled) {
                    if ((app.publicationStatus == PublicationStatus.PUBLISHED || app.publicationStatus == PublicationStatus.APPROVED) &&
                        targetVersionCode > installedCode
                    ) {
                        PluginInstallStage.UPDATE
                    } else {
                        PluginInstallStage.OPEN
                    }
                } else {
                    PluginInstallStage.INSTALL
                }
            }
        }
    }

    fun getStatusSnapshot(app: StoreApp): PluginInstallStatusSnapshot {
        val rawState = installerManager.getStateForApp(app.id)
        val stage = resolveStage(app, rawState)
        val installedCode = getInstalledVersionCode(app.packageName)
        val targetVersionCode = app.resolvedPublishedVersionCode.takeIf { it > 0 } ?: app.versionCode
        val progress = when (rawState) {
            is DownloadInstallState.Downloading -> rawState.progress
            is DownloadInstallState.Installing -> rawState.progress
            is DownloadInstallState.Installed -> 1f
            else -> 0f
        }
        val msg = when (rawState) {
            is DownloadInstallState.Downloading -> "Downloading ${(rawState.progress * 100).toInt()}%"
            is DownloadInstallState.VerifyingChecksum -> rawState.stageText
            is DownloadInstallState.ReadyToInstall -> "Verified — awaiting install prompt"
            is DownloadInstallState.Installing -> "Preparing system installer..."
            is DownloadInstallState.PromptingInstaller -> "Tap Install on Android system dialog"
            is DownloadInstallState.Error -> rawState.message
            is DownloadInstallState.Installed -> if (stage == PluginInstallStage.UPDATE) {
                "Update v${app.versionName} available"
            } else {
                "Installed"
            }
            else -> if (stage == PluginInstallStage.UPDATE) "Update v${app.versionName} available" else ""
        }
        return PluginInstallStatusSnapshot(
            appId = app.id,
            packageName = app.packageName,
            stage = stage,
            progress = progress,
            installedVersionCode = installedCode,
            targetVersionCode = targetVersionCode,
            statusMessage = msg,
            canRetry = rawState is DownloadInstallState.Error && rawState.canRetry
        )
    }

    suspend fun installOrUpdate(
        activityContext: Context,
        app: StoreApp,
        onRecordDownload: () -> Unit = {}
    ): Result<PluginInstallStage> {
        if (app.isSplitApkBundle) {
            val reason = app.splitApkWarning.ifBlank {
                "Split APK / App Bundle cannot be installed directly without a standalone universal signed APK."
            }
            installerManager.updateState(
                app.id,
                DownloadInstallState.Error(reason, InstallErrorType.INVALID_APK, canRetry = false)
            )
            return Result.failure(IllegalStateException(reason))
        }
        val compat = checkCompatibility(app)
        if (!compat.isCompatible) {
            val reason = compat.reasons.joinToString(" ")
            val errorType = if (reason.contains("API", ignoreCase = true)) {
                InstallErrorType.INCOMPATIBLE_SDK
            } else {
                InstallErrorType.INVALID_APK
            }
            installerManager.updateState(
                app.id,
                DownloadInstallState.Error(reason, errorType, canRetry = false)
            )
            return Result.failure(IllegalStateException(reason))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
            installerManager.markPendingPermissionInstall(app.id, storageManager.getCachedApkFile(app.packageName))
            installerManager.showPermissionDialog.value = true
            installerManager.updateState(
                app.id,
                DownloadInstallState.Error(
                    message = "Permission required: Enable 'Allow from this source' in Android Settings to install ${app.name}.",
                    errorType = InstallErrorType.INSTALL_PERMISSION_REQUIRED,
                    canRetry = true
                )
            )
            return Result.success(PluginInstallStage.FAILED)
        }

        val currentStage = resolveStage(app)
        if (currentStage == PluginInstallStage.OPEN) {
            val opened = launchApp(app.packageName)
            return if (opened) Result.success(PluginInstallStage.OPEN)
            else Result.failure(IllegalStateException("App is installed but does not expose a launchable activity."))
        }

        installerManager.handleAppAction(
            activityContext = activityContext,
            app = app,
            onRecordDownload = onRecordDownload
        )
        return Result.success(resolveStage(app))
    }

    fun cancel(appId: String) {
        installerManager.cancelDownload(appId)
    }

    fun launchApp(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun createFileProviderUri(apkFile: File): Uri {
        val safeFile = storageManager.ensureFileInFileProviderRoot(apkFile)
        return androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            safeFile
        )
    }

    fun openBrowserDownloadFallback(downloadUrl: String): Boolean {
        if (!downloadUrl.startsWith("http://", ignoreCase = true) &&
            !downloadUrl.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return try {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browserIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private val nativeInstaller: MoonaskInstaller by lazy {
        MoonaskInstaller(context, installerManager)
    }

    fun canInstallUnknownApps(): Boolean = nativeInstaller.canInstallUnknownApps()

    fun openUnknownAppsSettings(pendingAppId: String? = null) {
        nativeInstaller.openUnknownAppsSettings(pendingAppId)
    }

    fun verifySha256(file: File, expectedSha256: String): Boolean {
        return nativeInstaller.verifySha256(file, expectedSha256)
    }

    fun isInstalled(packageName: String): Boolean = nativeInstaller.isInstalled(packageName)

    fun openApp(packageName: String): Boolean = nativeInstaller.openApp(packageName)

    fun uninstall(packageName: String): Boolean = nativeInstaller.uninstall(packageName)
}
