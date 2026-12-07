package com.example.data.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Result of attempting to launch the Android system package installer for an APK file.
 */
sealed interface ApkInstallLaunchResult {
    data class Launched(val apkUri: Uri) : ApkInstallLaunchResult
    data class PermissionRequired(val settingsIntent: Intent) : ApkInstallLaunchResult
    data class InvalidApk(val reason: String) : ApkInstallLaunchResult
    data class Failed(val message: String) : ApkInstallLaunchResult
}

/**
 * Utility class encapsulating the native Android APK installation flow using:
 * - [Intent.ACTION_VIEW] with MIME type `application/vnd.android.package-archive`
 * - [FileProvider] (`${context.packageName}.provider`) for secure `content://` URI sharing
 * - [PackageManager.canRequestPackageInstalls] runtime permission handling for unknown app sources
 */
class ApkInstallerManager(private val context: Context) {

    private val authority: String
        get() = "${context.packageName}.provider"

    /**
     * Checks whether MoonAsk Store is currently permitted by Android to request package installs.
     * On Android 8.0+ (API 26+), delegates to [PackageManager.canRequestPackageInstalls].
     */
    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                context.packageManager.canRequestPackageInstalls()
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }
    }

    /**
     * Builds the system settings [Intent] to allow "Install unknown apps" for this package.
     */
    fun createInstallPermissionIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    /**
     * Opens Android's Unknown App Sources settings screen for MoonAsk Store.
     */
    fun openInstallPermissionSettings(): Boolean {
        return try {
            context.startActivity(createInstallPermissionIntent())
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Resolves a secure [FileProvider] `content://` URI for the given APK file.
     */
    fun getUriForApk(apkFile: File): Uri {
        return FileProvider.getUriForFile(context, authority, apkFile)
    }

    /**
     * Launches Android's official system package installer via [Intent.ACTION_VIEW] and [FileProvider].
     * Enforces [canRequestPackageInstalls] on Android 8.0+ before starting the installer activity.
     */
    fun installApk(
        apkFile: File,
        requireInstallPermission: Boolean = true
    ): ApkInstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 1024L) {
            return ApkInstallLaunchResult.InvalidApk("APK file is missing or incomplete on device.")
        }

        if (requireInstallPermission && !canRequestPackageInstalls()) {
            val settingsIntent = createInstallPermissionIntent()
            return ApkInstallLaunchResult.PermissionRequired(settingsIntent)
        }

        val apkUri = try {
            getUriForApk(apkFile)
        } catch (e: Exception) {
            return ApkInstallLaunchResult.Failed(
                "Unable to create FileProvider URI for APK: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        }

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            val resolvedActivities = context.packageManager.queryIntentActivities(
                installIntent,
                PackageManager.MATCH_DEFAULT_ONLY
            )
            for (resolveInfo in resolvedActivities) {
                val targetPkg = resolveInfo.activityInfo.packageName
                context.grantUriPermission(targetPkg, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            ApkInstallLaunchResult.Launched(apkUri)
        } catch (primaryError: Exception) {
            try {
                @Suppress("DEPRECATION")
                val fallbackIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                }
                context.startActivity(fallbackIntent)
                ApkInstallLaunchResult.Launched(apkUri)
            } catch (fallbackError: Exception) {
                ApkInstallLaunchResult.Failed(
                    fallbackError.localizedMessage ?: primaryError.localizedMessage ?: "Failed to open Android Package Installer."
                )
            }
        }
    }

    fun isPackageInstalled(packageName: String): Boolean {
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

    fun getInstalledVersionName(packageName: String): String {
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
            pkgInfo.versionName ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    fun launchInstalledApp(packageName: String): Boolean {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                context.startActivity(launchIntent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun uninstallPackage(packageName: String): Boolean {
        return try {
            val uninstallIntent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(uninstallIntent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
