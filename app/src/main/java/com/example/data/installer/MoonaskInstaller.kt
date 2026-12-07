package com.example.data.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.data.storage.ApkReachabilityResult
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * MoonaskInstaller — Native Android APK distribution & installation plugin.
 *
 * Implements the Play Store-grade lifecycle natively on Android:
 * - [canInstallUnknownApps]
 * - [openUnknownAppsSettings]
 * - [checkDownloadReachable] (HEAD / Range probe before download)
 * - [downloadApk] (app-specific cache/files dir download with progress, pause/cancel/resume, and backoff retries)
 * - [verifySha256] (compares SHA-256 against expected DB checksum and deletes corrupted files on mismatch)
 * - [installApk] (FileProvider content:// URI + PackageInstaller Session API with ACTION_VIEW fallback & result callbacks)
 * - [isInstalled], [openApp], [uninstall]
 */
class MoonaskInstaller(
    private val context: Context,
    private val installerManager: PackageInstallerManager? = PackageInstallerManager.instance
) {
    private val storageManager: SuperApkStorageManager by lazy {
        installerManager?.superStorageManager ?: SuperApkStorageManager(context.applicationContext)
    }

    private val apkInstallerManager: ApkInstallerManager by lazy {
        installerManager?.apkInstallerManager ?: ApkInstallerManager(context.applicationContext)
    }

    private val installerService: ApkInstallerService by lazy {
        installerManager?.installerService ?: ApkInstallerService(context.applicationContext)
    }

    fun canInstallUnknownApps(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun openUnknownAppsSettings(pendingAppId: String? = null) {
        if (!pendingAppId.isNullOrBlank()) {
            installerManager?.markPendingPermissionInstall(pendingAppId)
        }
        installerManager?.markPermissionPrompted()
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }.apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            apkInstallerManager.openInstallPermissionSettings()
        }
    }

    suspend fun checkDownloadReachable(
        url: String,
        storagePathHint: String = "",
        expectedSizeBytes: Long = 0L,
        appId: String = ""
    ): ApkReachabilityResult {
        return storageManager.checkApkUrlReachable(
            urlOrPath = url,
            storagePathHint = storagePathHint,
            expectedSizeBytes = expectedSizeBytes,
            appId = appId
        )
    }

    suspend fun downloadApk(
        url: String,
        fileName: String,
        expectedSha256: String = "",
        packageName: String = "",
        versionCode: Int = 1,
        appId: String = "",
        expectedSizeBytes: Long = 0L,
        storagePathHint: String = "",
        localUri: String = "",
        onProgress: (percent: Int, downloadedMb: Float, speedBytesPerSec: Long) -> Unit = { _, _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val trimmedUrl = url.trim()
            if (trimmedUrl.startsWith("http://", true) ||
                trimmedUrl.startsWith("https://", true) ||
                trimmedUrl.startsWith("supabase://", true) ||
                trimmedUrl.startsWith("gs://", true)
            ) {
                val probe = storageManager.checkApkUrlReachable(
                    urlOrPath = trimmedUrl,
                    storagePathHint = storagePathHint,
                    expectedSizeBytes = expectedSizeBytes,
                    appId = appId
                )
                if (!probe.isReachable) {
                    return@withContext Result.failure(IllegalStateException(probe.message))
                }
            }

            val resolvedPkg = packageName.ifBlank {
                SuperApkStorageManager.sanitizeStorageSegment(
                    fileName.removeSuffix(".apk"),
                    "moonask.download"
                )
            }
            val downloaded = storageManager.downloadOrRetrieveApk(
                urlOrPath = trimmedUrl,
                expectedSha256 = expectedSha256,
                packageName = resolvedPkg,
                versionCode = versionCode.coerceAtLeast(1),
                appId = appId,
                expectedSizeBytes = expectedSizeBytes,
                storagePathHint = storagePathHint,
                localUri = localUri,
                onProgressWithSpeed = { progress, dlBytes, _, speed ->
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    val mb = dlBytes / (1024f * 1024f)
                    onProgress(pct, mb, speed)
                }
            )

            val sanitizedFileName = SuperApkStorageManager.sanitizeStorageSegment(fileName, "${resolvedPkg}.apk")
                .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
            val vaultRoot = File(storageManager.getVaultStats().vaultDirectory).apply {
                if (!exists()) mkdirs()
            }
            val namedTarget = File(vaultRoot, sanitizedFileName)
            val finalFile = if (downloaded.absolutePath != namedTarget.absolutePath) {
                downloaded.copyTo(namedTarget, overwrite = true)
                namedTarget
            } else {
                downloaded
            }

            if (!verifySha256(finalFile, expectedSha256)) {
                return@withContext Result.failure(SecurityException("Corrupted download: SHA-256 checksum mismatch."))
            }
            Result.success(finalFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Verifies [file] against [expectedSha256].
     * If a non-empty checksum mismatches, [file] is deleted immediately to guard against corrupted APKs.
     */
    fun verifySha256(file: File, expectedSha256: String): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        val actualSha = storageManager.computeSha256(file)
        if (actualSha.length != 64) {
            runCatching { file.delete() }
            return false
        }
        val cleanExpected = expectedSha256.trim()
        val isEmptyHash = cleanExpected.isBlank() ||
            cleanExpected.equals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                ignoreCase = true
            )
        if (isEmptyHash) return true
        val matches = actualSha.equals(cleanExpected, ignoreCase = true)
        if (!matches) {
            runCatching { file.delete() }
        }
        return matches
    }

    fun installApk(
        file: File,
        appId: String = "",
        appName: String = "",
        expectedPackageName: String = "",
        expectedSha256: String = ""
    ): ApkInstallSessionOutcome {
        if (!file.exists()) {
            return ApkInstallSessionOutcome.Failed("APK file not found on device.", errorCode = "FILE_MISSING")
        }
        if (!canInstallUnknownApps()) {
            val settingsIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
            } else {
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                )
            }
            return ApkInstallSessionOutcome.PermissionRequired(
                status = InstallPermissionStatus(
                    canRequestPackageInstalls = false,
                    hasNotificationsPermission = true,
                    isFileProviderConfigured = true,
                    missingPermissions = listOf("REQUEST_INSTALL_PACKAGES")
                ),
                settingsIntent = settingsIntent,
                message = "Allow Moonask Store to install apps in Android Settings."
            )
        }
        if (!verifySha256(file, expectedSha256)) {
            return ApkInstallSessionOutcome.Failed("Corrupted download", errorCode = "SHA256_MISMATCH")
        }
        return installerService.installApkFile(
            apkFile = file,
            appId = appId.ifBlank { expectedPackageName },
            appName = appName.ifBlank { expectedPackageName.ifBlank { file.nameWithoutExtension } },
            expectedPackageName = expectedPackageName,
            expectedSha256 = expectedSha256
        )
    }

    fun isInstalled(packageName: String): Boolean {
        if (packageName.isBlank()) return false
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

    fun openApp(packageName: String): Boolean {
        return apkInstallerManager.launchInstalledApp(packageName)
    }

    fun uninstall(packageName: String): Boolean {
        return apkInstallerManager.uninstallPackage(packageName)
    }
}
