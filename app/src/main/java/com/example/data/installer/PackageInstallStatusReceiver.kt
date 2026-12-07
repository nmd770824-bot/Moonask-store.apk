package com.example.data.installer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log

/**
 * BroadcastReceiver triggered by the Android PackageInstaller session commit.
 * Handles silent install completion or prompts user action when required by Android OS policy.
 */
class PackageInstallStatusReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INSTALL_STATUS = "com.moonask.store.action.PACKAGE_INSTALL_STATUS"
        const val EXTRA_APP_ID = "com.moonask.store.extra.APP_ID"
        const val EXTRA_PACKAGE_NAME = "com.moonask.store.extra.PACKAGE_NAME"
        const val EXTRA_APK_URI = "com.moonask.store.extra.APK_URI"
        private const val TAG = "MoonAskPackageReceiver"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Status: $status"
        val appId = intent.getStringExtra(EXTRA_APP_ID) ?: ""
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: ""

        Log.i(TAG, "PackageInstaller session status: $status ($message) for $packageName (appId: $appId)")
        InstallDiagnosticsLogger.logStep(
            appId = appId.ifBlank { packageName },
            stage = "PACKAGE_INSTALLER_RECEIVER",
            message = "Callback status=$status ($message)",
            level = if (status == PackageInstaller.STATUS_SUCCESS || status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                DiagnosticLevel.INFO
            } else {
                DiagnosticLevel.WARN
            }
        )

        val isSelfUpdate = appId == SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID ||
            packageName == context.packageName

        val resolvedAppId = appId.ifBlank { packageName }

        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "Package $packageName installed successfully via PackageInstaller API!")
                ApkDownloadRegistry.update(resolvedAppId) {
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
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.onPackageInstallSuccess(appId, packageName)
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // The Android OS requires user confirmation (e.g. system install dialog)
                Log.i(TAG, "PackageInstaller requested user confirmation for $packageName.")
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.INSTALLING,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Tap Install on Android system prompt..."
                    )
                }
                val confirmationIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }

                if (confirmationIntent != null) {
                    confirmationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (isSelfUpdate) {
                        SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, confirmationIntent)
                    }
                    PackageInstallerManager.instance?.onPackageInstallPendingUserAction(
                        appId = appId,
                        confirmIntent = confirmationIntent,
                        packageName = packageName
                    )
                } else {
                    if (isSelfUpdate) {
                        SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                    }
                    // Fallback to standard package installer launch if confirmation intent is null
                    PackageInstallerManager.instance?.fallbackToStandardInstaller(appId, packageName)
                }
            }
            PackageInstaller.STATUS_FAILURE_INVALID -> {
                Log.e(TAG, "PackageInstaller rejected APK as invalid: $message")
                val errMsg = "Invalid APK package archive: $message"
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Invalid APK archive",
                        errorMessage = errMsg,
                        canRetry = true
                    )
                }
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = errMsg,
                        errorType = InstallErrorType.INVALID_APK
                    )
                )
                PackageInstallerManager.instance?.notifyInstallOutcome(appId, packageName, "INSTALL_FAILED", errMsg)
            }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                Log.e(TAG, "PackageInstaller reported device incompatibility: $message")
                val errMsg = "App is incompatible with this Android device: $message"
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Incompatible with device",
                        errorMessage = errMsg,
                        canRetry = false
                    )
                }
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = errMsg,
                        errorType = InstallErrorType.INCOMPATIBLE_SDK,
                        canRetry = false
                    )
                )
                PackageInstallerManager.instance?.notifyInstallOutcome(appId, packageName, "INSTALL_FAILED", errMsg)
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                Log.e(TAG, "PackageInstaller reported signature/package conflict: $message")
                val errMsg = "Signing certificate or package conflict with existing installed version. Uninstall the old app first."
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Signature or version conflict",
                        errorMessage = errMsg,
                        canRetry = false
                    )
                }
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = errMsg,
                        errorType = InstallErrorType.SIGNATURE_CONFLICT,
                        canRetry = false
                    )
                )
                PackageInstallerManager.instance?.notifyInstallOutcome(appId, packageName, "INSTALL_FAILED", errMsg)
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                Log.e(TAG, "PackageInstaller reported insufficient storage: $message")
                val errMsg = "Insufficient storage space to install this app."
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Low device storage",
                        errorMessage = errMsg,
                        canRetry = true
                    )
                }
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = errMsg,
                        errorType = InstallErrorType.INSUFFICIENT_STORAGE
                    )
                )
                PackageInstallerManager.instance?.notifyInstallOutcome(appId, packageName, "INSTALL_FAILED", errMsg)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Log.w(TAG, "PackageInstaller installation was cancelled: $message")
                val errMsg = "Installation was cancelled by user."
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.CANCELLED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Installation cancelled",
                        errorMessage = errMsg,
                        canRetry = true
                    )
                }
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = errMsg,
                        errorType = InstallErrorType.USER_CANCELLED,
                        canRetry = true
                    )
                )
                PackageInstallerManager.instance?.notifyInstallOutcome(appId, packageName, "INSTALL_CANCELED", errMsg)
            }
            PackageInstaller.STATUS_FAILURE_BLOCKED -> {
                Log.e(TAG, "PackageInstaller blocked installation: $message")
                val errMsg = "Installation blocked by Android security or device policy: $message"
                ApkDownloadRegistry.update(resolvedAppId) {
                    it.copy(
                        stage = ApkPreparationStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        statusDetail = "Blocked by device policy",
                        errorMessage = errMsg,
                        canRetry = true
                    )
                }
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.updateState(
                    appId,
                    DownloadInstallState.Error(
                        message = errMsg,
                        errorType = InstallErrorType.GENERAL,
                        canRetry = true
                    )
                )
                PackageInstallerManager.instance?.notifyInstallOutcome(appId, packageName, "INSTALL_FAILED", errMsg)
            }
            else -> {
                Log.w(TAG, "PackageInstaller session notice: $status ($message). Checking verified fallback installer.")
                if (isSelfUpdate) {
                    SelfUpdateServiceCoordinator.onPackageInstallCallback(context, status, message, null)
                }
                PackageInstallerManager.instance?.fallbackToStandardInstaller(appId, packageName)
            }
        }
    }
}
