package com.example.data.installer

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.data.model.StoreApp
import com.example.data.storage.ApkValidationError
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class InstallPermissionStatus(
    val canRequestPackageInstalls: Boolean,
    val hasNotificationsPermission: Boolean,
    val isFileProviderConfigured: Boolean,
    val missingPermissions: List<String>
) {
    val canInstallNow: Boolean
        get() = canRequestPackageInstalls && isFileProviderConfigured
}

sealed interface ApkInstallerServiceState {
    data object Idle : ApkInstallerServiceState
    data object CheckingPermissions : ApkInstallerServiceState
    data class PermissionRequired(
        val status: InstallPermissionStatus,
        val settingsIntent: Intent,
        val message: String
    ) : ApkInstallerServiceState
    data class Downloading(
        val appName: String,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : ApkInstallerServiceState
    data class Verifying(val appName: String) : ApkInstallerServiceState
    data class Installing(
        val appName: String,
        val packageName: String,
        val sessionId: Int,
        val apkUri: Uri
    ) : ApkInstallerServiceState
    data class AwaitingUserConfirmation(
        val appName: String,
        val packageName: String,
        val confirmIntent: Intent,
        val apkUri: Uri
    ) : ApkInstallerServiceState
    data class Installed(
        val packageName: String,
        val apkUri: Uri,
        val installedVersionCode: Long = 0L,
        val installedVersionName: String = ""
    ) : ApkInstallerServiceState
    data class Failed(
        val message: String,
        val errorCode: String,
        val canRetry: Boolean = true
    ) : ApkInstallerServiceState
}

data class PostInstallVerificationResult(
    val verified: Boolean,
    val packageName: String,
    val installedVersionCode: Long = 0L,
    val installedVersionName: String = "",
    val signingCertSha256: String = "",
    val reason: String = ""
)

sealed interface ApkInstallSessionOutcome {
    data class SessionCommitted(
        val sessionId: Int,
        val apkUri: Uri,
        val packageName: String
    ) : ApkInstallSessionOutcome

    data class FileProviderIntentLaunched(
        val apkUri: Uri,
        val packageName: String
    ) : ApkInstallSessionOutcome

    data class PermissionRequired(
        val status: InstallPermissionStatus,
        val settingsIntent: Intent,
        val message: String
    ) : ApkInstallSessionOutcome

    data class Failed(
        val message: String,
        val errorCode: String
    ) : ApkInstallSessionOutcome
}

/**
 * FileProvider & PackageInstaller-backed APK installer service for MoonAsk Store.
 *
 * Responsibilities:
 * - Runtime permission checks (`REQUEST_INSTALL_PACKAGES` via `PackageManager.canRequestPackageInstalls()`,
 *   `POST_NOTIFICATIONS` status, and `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` Intent creation).
 * - Secure APK download directly into `<filesDir>/moonask_apk_vault/` with storage-space and SHA-256 verification.
 * - `FileProvider` `content://` URI staging (`${context.packageName}.provider`) with scoped read grants.
 * - Android `PackageInstaller.Session` streaming & commit (with clean `FileProvider` `ACTION_VIEW` fallback).
 */
class ApkInstallerService(private val context: Context) {

    companion object {
        private const val TAG = "ApkInstallerService"
        private const val VAULT_DIR_NAME = "moonask_apk_vault"
        private const val CACHE_DIR_NAME = "moonask_apk_cache"
        private const val MIME_APK = "application/vnd.android.package-archive"
        private const val EMPTY_FILE_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    }

    private val storageManager by lazy { SuperApkStorageManager(context) }

    private val _state = MutableStateFlow<ApkInstallerServiceState>(ApkInstallerServiceState.Idle)
    val state: StateFlow<ApkInstallerServiceState> = _state.asStateFlow()

    val fileProviderAuthority: String
        get() = "${context.packageName}.provider"

    fun getApkVaultDirectory(): File {
        return File(context.filesDir, VAULT_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * Dedicated directory inside `context.cacheDir` mapped by `res/xml/file_paths.xml` (`<cache-path name="cache" path="." />`)
     * for downloading APKs prior to launching the Android system package installer via `FileProvider`.
     */
    fun getApkCacheDirectory(): File {
        return File(context.cacheDir, CACHE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * Checks all runtime prerequisites required to download and install APKs securely on the device.
     */
    fun checkRuntimePermissions(): InstallPermissionStatus {
        val canInstall = canRequestPackageInstalls()
        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val providerOk = isFileProviderConfigured()

        val missing = buildList {
            if (!canInstall) add(Manifest.permission.REQUEST_INSTALL_PACKAGES)
            if (!hasNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (!providerOk) add("FileProvider($fileProviderAuthority)")
        }

        return InstallPermissionStatus(
            canRequestPackageInstalls = canInstall,
            hasNotificationsPermission = hasNotifications,
            isFileProviderConfigured = providerOk,
            missingPermissions = missing
        )
    }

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

    fun createUnknownSourcesSettingsIntent(): Intent {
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

    fun isFileProviderConfigured(): Boolean {
        return try {
            val probeFile = File(getApkVaultDirectory(), ".probe.apk")
            if (!probeFile.exists()) {
                probeFile.createNewFile()
            }
            val uri = FileProvider.getUriForFile(context, fileProviderAuthority, probeFile)
            uri.scheme == "content" && uri.authority == fileProviderAuthority
        } catch (e: Exception) {
            Log.w(TAG, "FileProvider authority verification failed: ${e.message}")
            false
        }
    }

    /**
     * Stages the APK file inside `<filesDir>/moonask_apk_vault/` (covered by `res/xml/file_paths.xml`)
     * so `FileProvider.getUriForFile` always succeeds cleanly across Android versions.
     */
    fun stageApkForFileProvider(sourceFile: File, targetFileName: String? = null): File {
        val vaultDir = getApkVaultDirectory()
        val canonicalRoot = try { vaultDir.canonicalPath } catch (_: Exception) { vaultDir.absolutePath }
        val sourceCanonical = try { sourceFile.canonicalPath } catch (_: Exception) { sourceFile.absolutePath }

        if (sourceCanonical.startsWith(canonicalRoot) && sourceFile.exists() && sourceFile.canRead()) {
            return sourceFile
        }

        val safeName = (targetFileName ?: sourceFile.name)
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
        val destFile = File(vaultDir, safeName)
        sourceFile.inputStream().use { ins ->
            FileOutputStream(destFile).use { outs ->
                ins.copyTo(outs)
            }
        }
        return destFile
    }

    /**
     * Stages an APK inside `<cacheDir>/moonask_apk_cache/` so `FileProvider.getUriForFile`
     * generates a scoped `content://` URI backed by the app cache directory.
     */
    fun stageApkInCache(sourceFile: File, targetFileName: String? = null): File {
        val cacheDir = getApkCacheDirectory()
        val canonicalRoot = try { cacheDir.canonicalPath } catch (_: Exception) { cacheDir.absolutePath }
        val sourceCanonical = try { sourceFile.canonicalPath } catch (_: Exception) { sourceFile.absolutePath }

        if (sourceCanonical.startsWith(canonicalRoot) && sourceFile.exists() && sourceFile.canRead()) {
            return sourceFile
        }

        val safeName = (targetFileName ?: sourceFile.name)
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
        val destFile = File(cacheDir, safeName)
        sourceFile.inputStream().use { ins ->
            FileOutputStream(destFile).use { outs ->
                ins.copyTo(outs)
            }
        }
        return destFile
    }

    /**
     * Resolves a secure `content://` URI for an APK staged inside `context.cacheDir` using `FileProvider`.
     */
    fun getCacheFileProviderUri(apkFile: File): Uri {
        val cached = stageApkInCache(apkFile)
        return FileProvider.getUriForFile(context, fileProviderAuthority, cached)
    }

    /**
     * Resolves a secure `content://` URI for an APK file using Android `FileProvider`.
     */
    fun getFileProviderUri(apkFile: File): Uri {
        val staged = stageApkForFileProvider(apkFile)
        return FileProvider.getUriForFile(context, fileProviderAuthority, staged)
    }

    /**
     * Downloads an APK from [app] into the `FileProvider` vault, validates archive & SHA-256 integrity,
     * checks runtime install permissions, and commits installation via Android `PackageInstaller`.
     */
    suspend fun downloadAndInstallApp(app: StoreApp): ApkInstallSessionOutcome = withContext(Dispatchers.IO) {
        _state.value = ApkInstallerServiceState.CheckingPermissions
        val permStatus = checkRuntimePermissions()
        if (!permStatus.canRequestPackageInstalls) {
            val settingsIntent = createUnknownSourcesSettingsIntent()
            val msg = "Install permission required: allow MoonAsk Store under 'Install unknown apps'."
            _state.value = ApkInstallerServiceState.PermissionRequired(permStatus, settingsIntent, msg)
            return@withContext ApkInstallSessionOutcome.PermissionRequired(permStatus, settingsIntent, msg)
        }

        val downloadUrl = app.apkDownloadUrl.trim()
        val storageHint = app.apkStoragePath.trim()
        val cached = storageManager.getCachedApkFile(app.packageName)

        val normalizedExpectedSha = expectedShaOrBlank(app.sha256Checksum)
        val apkFile = try {
            if (cached != null && cached.exists() && cached.length() > 1024L &&
                storageManager.validateApkArchive(
                    file = cached,
                    expectedPackageName = app.packageName,
                    expectedSha256 = normalizedExpectedSha,
                    enforceDeviceMinSdk = false
                ).isValid
            ) {
                cached
            } else {
                downloadApkToVault(
                    appId = app.id,
                    appName = app.name,
                    packageName = app.packageName,
                    downloadUrl = downloadUrl,
                    storagePathHint = storageHint,
                    expectedSha256 = app.sha256Checksum,
                    expectedSizeBytes = app.fileSizeBytes
                )
            }
        } catch (ce: CancellationException) {
            _state.value = ApkInstallerServiceState.Idle
            throw ce
        } catch (e: Exception) {
            val message = e.localizedMessage ?: "Failed to download APK for ${app.name}."
            _state.value = ApkInstallerServiceState.Failed(message, "DOWNLOAD_FAILED")
            return@withContext ApkInstallSessionOutcome.Failed(message, "DOWNLOAD_FAILED")
        }

        installApkFile(
            apkFile = apkFile,
            appId = app.id,
            appName = app.name,
            expectedPackageName = app.packageName,
            expectedSha256 = app.sha256Checksum
        )
    }

    /**
     * Downloads APK bytes into `<filesDir>/moonask_apk_vault/` with live progress and checksum checks.
     */
    suspend fun downloadApkToVault(
        appId: String,
        appName: String,
        packageName: String,
        downloadUrl: String,
        storagePathHint: String = "",
        expectedSha256: String = "",
        expectedSizeBytes: Long = 0L
    ): File = withContext(Dispatchers.IO) {
        val vaultDir = getApkVaultDirectory()
        val statFs = StatFs(vaultDir.absolutePath)
        val requiredBytes = maxOf(expectedSizeBytes, 2L * 1024L * 1024L)
        if (statFs.availableBytes < requiredBytes) {
            throw IllegalStateException("Insufficient storage space to download $appName.")
        }

        if (downloadUrl.startsWith("http://", ignoreCase = true) ||
            downloadUrl.startsWith("https://", ignoreCase = true) ||
            downloadUrl.startsWith("content://", ignoreCase = true) ||
            storagePathHint.isNotBlank()
        ) {
            val downloaded = storageManager.downloadOrRetrieveApk(
                urlOrPath = downloadUrl.ifBlank { storagePathHint },
                expectedSha256 = expectedSha256,
                packageName = packageName,
                versionCode = 1,
                appId = appId,
                expectedSizeBytes = expectedSizeBytes,
                storagePathHint = storagePathHint,
                onProgress = { progress: Float, downloadedBytes: Long, totalBytes: Long ->
                    _state.value = ApkInstallerServiceState.Downloading(
                        appName = appName,
                        progress = progress,
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes
                    )
                }
            )
            return@withContext stageApkForFileProvider(downloaded, "${packageName.ifBlank { appId }}.apk")
        }

        throw IllegalStateException("No valid APK download URL or cloud storage path provided for $appName.")
    }

    /**
     * Installs a local APK file securely using Android's `PackageInstaller` Session API
     * (with `FileProvider` `ACTION_VIEW` fallback and explicit permission enforcement).
     */
    fun installApkFile(
        apkFile: File,
        appId: String,
        appName: String,
        expectedPackageName: String,
        expectedSha256: String = ""
    ): ApkInstallSessionOutcome {
        val permStatus = checkRuntimePermissions()
        if (!permStatus.canRequestPackageInstalls) {
            val settingsIntent = createUnknownSourcesSettingsIntent()
            val msg = "Allow 'Install unknown apps' for MoonAsk Store before installing $appName."
            _state.value = ApkInstallerServiceState.PermissionRequired(permStatus, settingsIntent, msg)
            return ApkInstallSessionOutcome.PermissionRequired(permStatus, settingsIntent, msg)
        }

        if (!apkFile.exists() || !apkFile.canRead() || apkFile.length() <= 1024L) {
            val msg = "APK file for $appName is missing or unreadable."
            _state.value = ApkInstallerServiceState.Failed(msg, "INVALID_APK")
            return ApkInstallSessionOutcome.Failed(msg, "INVALID_APK")
        }

        _state.value = ApkInstallerServiceState.Verifying(appName)
        val stagedFile = try {
            stageApkForFileProvider(apkFile, "${expectedPackageName.ifBlank { appId }}.apk")
        } catch (e: Exception) {
            val msg = "Unable to stage APK in FileProvider storage: ${e.localizedMessage}"
            _state.value = ApkInstallerServiceState.Failed(msg, "STAGING_ERROR")
            return ApkInstallSessionOutcome.Failed(msg, "STAGING_ERROR")
        }

        val normalizedExpectedSha = expectedShaOrBlank(expectedSha256)
        val validation = storageManager.validateApkArchive(
            file = stagedFile,
            expectedPackageName = expectedPackageName,
            expectedSha256 = normalizedExpectedSha
        )
        if (!validation.isValid) {
            val code = when (validation.errorCategory) {
                ApkValidationError.SHA256_MISMATCH -> "SHA256_MISMATCH"
                ApkValidationError.SIGNATURE_CONFLICT,
                ApkValidationError.UNSIGNED_APK,
                ApkValidationError.INVALID_SIGNATURE -> "SIGNATURE_CONFLICT"
                ApkValidationError.INCOMPATIBLE_SDK -> "INCOMPATIBLE_SDK"
                else -> "INVALID_APK"
            }
            _state.value = ApkInstallerServiceState.Failed(validation.reason, code)
            return ApkInstallSessionOutcome.Failed(validation.reason, code)
        }

        val targetPackage = validation.packageName.ifBlank { expectedPackageName }
        if (targetPackage.isNotBlank()) {
            val (signerCompatOk, signerCompatReason) = storageManager.verifyApkMatchesInstalledPackageSigner(
                stagedFile,
                targetPackage
            )
            if (!signerCompatOk) {
                _state.value = ApkInstallerServiceState.Failed(signerCompatReason, "SIGNATURE_CONFLICT", canRetry = false)
                return ApkInstallSessionOutcome.Failed(signerCompatReason, "SIGNATURE_CONFLICT")
            }
        }

        val apkUri = try {
            getFileProviderUri(stagedFile)
        } catch (e: Exception) {
            val msg = "FileProvider URI generation failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
            _state.value = ApkInstallerServiceState.Failed(msg, "FILEPROVIDER_ERROR")
            return ApkInstallSessionOutcome.Failed(msg, "FILEPROVIDER_ERROR")
        }

        // Commit installation via Android PackageInstaller Session API
        var session: PackageInstaller.Session? = null
        try {
            val packageInstaller = context.packageManager.packageInstaller
            try {
                packageInstaller.mySessions
                    .filter { it.appPackageName == targetPackage }
                    .forEach { existing ->
                        try {
                            packageInstaller.abandonSession(existing.sessionId)
                        } catch (_: Exception) {}
                    }
            } catch (_: Exception) {}

            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                if (targetPackage.isNotBlank()) setAppPackageName(targetPackage)
                setSize(stagedFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching { setRequestUpdateOwnership(true) }
                }
            }

            val sessionId = packageInstaller.createSession(params)
            session = packageInstaller.openSession(sessionId)

            session.openWrite("moonask_$sessionId", 0, stagedFile.length()).use { sessionStream ->
                FileInputStream(stagedFile).use { input ->
                    val buffer = ByteArray(128 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        sessionStream.write(buffer, 0, read)
                    }
                }
                session.fsync(sessionStream)
            }

            val receiverIntent = Intent(context, PackageInstallStatusReceiver::class.java).apply {
                action = PackageInstallStatusReceiver.ACTION_INSTALL_STATUS
                putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, appId)
                putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, targetPackage)
                putExtra(PackageInstallStatusReceiver.EXTRA_APK_URI, apkUri.toString())
            }

            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val callbackIntent = PendingIntent.getBroadcast(context, sessionId, receiverIntent, flags)

            _state.value = ApkInstallerServiceState.Installing(
                appName = appName,
                packageName = targetPackage,
                sessionId = sessionId,
                apkUri = apkUri
            )
            session.commit(callbackIntent.intentSender)
            Log.i(TAG, "Committed PackageInstaller session $sessionId for $targetPackage ($apkUri)")
            return ApkInstallSessionOutcome.SessionCommitted(sessionId, apkUri, targetPackage)
        } catch (sessionError: Exception) {
            Log.w(TAG, "PackageInstaller session failed, falling back to FileProvider ACTION_VIEW: ${sessionError.message}")
            try { session?.abandon() } catch (_: Exception) {}
        } finally {
            try { session?.close() } catch (_: Exception) {}
        }

        // FileProvider ACTION_VIEW fallback
        return launchFileProviderInstaller(stagedFile, apkUri, appName, targetPackage)
    }

    /**
     * Launches Android's system package installer dialog directly using a scoped `FileProvider` URI.
     */
    fun launchFileProviderInstaller(
        apkFile: File,
        resolvedUri: Uri? = null,
        appName: String = apkFile.nameWithoutExtension,
        packageName: String = ""
    ): ApkInstallSessionOutcome {
        val permStatus = checkRuntimePermissions()
        if (!permStatus.canRequestPackageInstalls) {
            val settingsIntent = createUnknownSourcesSettingsIntent()
            val msg = "Allow 'Install unknown apps' in Android Settings to install $appName."
            _state.value = ApkInstallerServiceState.PermissionRequired(permStatus, settingsIntent, msg)
            return ApkInstallSessionOutcome.PermissionRequired(permStatus, settingsIntent, msg)
        }

        val apkUri = resolvedUri ?: try {
            getFileProviderUri(apkFile)
        } catch (e: Exception) {
            val msg = "FileProvider failed for ${apkFile.name}: ${e.localizedMessage}"
            _state.value = ApkInstallerServiceState.Failed(msg, "FILEPROVIDER_ERROR")
            return ApkInstallSessionOutcome.Failed(msg, "FILEPROVIDER_ERROR")
        }

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, MIME_APK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            val targets = context.packageManager.queryIntentActivities(viewIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in targets) {
                context.grantUriPermission(info.activityInfo.packageName, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            _state.value = ApkInstallerServiceState.AwaitingUserConfirmation(
                appName = appName,
                packageName = packageName,
                confirmIntent = viewIntent,
                apkUri = apkUri
            )
            context.startActivity(viewIntent)
            ApkInstallSessionOutcome.FileProviderIntentLaunched(apkUri, packageName)
        } catch (e: Exception) {
            val msg = "Could not open Android Package Installer: ${e.localizedMessage ?: e.javaClass.simpleName}"
            _state.value = ApkInstallerServiceState.Failed(msg, "INSTALLER_LAUNCH_FAILED")
            ApkInstallSessionOutcome.Failed(msg, "INSTALLER_LAUNCH_FAILED")
        }
    }

    /**
     * Downloads an APK for [app] directly into the app's cache directory (`<cacheDir>/moonask_apk_cache/`)
     * and validates archive structure + SHA-256 checksum.
     */
    suspend fun downloadApkToCache(app: StoreApp): File = withContext(Dispatchers.IO) {
        val cacheDir = getApkCacheDirectory()
        val statFs = StatFs(cacheDir.absolutePath)
        val requiredBytes = maxOf(app.fileSizeBytes, 2L * 1024L * 1024L)
        if (statFs.availableBytes < requiredBytes) {
            throw IllegalStateException("Insufficient cache space to download ${app.name}.")
        }
        val safeName = "${app.packageName.ifBlank { app.id }}_v${app.versionCode}.apk"
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destCacheFile = File(cacheDir, safeName)

        val url = app.apkDownloadUrl.trim()
        val storageHint = app.apkStoragePath.trim()
        val expectedSha = expectedShaOrBlank(app.sha256Checksum)

        val sourceFile = when {
            url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true) -> {
                downloadDirectHttpsApkToFile(url, destCacheFile) { prog, dl, total ->
                    _state.value = ApkInstallerServiceState.Downloading(
                        appName = app.name,
                        progress = prog,
                        downloadedBytes = dl,
                        totalBytes = total
                    )
                }
            }
            storageHint.isNotBlank() || url.startsWith("content://", ignoreCase = true) -> {
                val retrieved = storageManager.downloadOrRetrieveApk(
                    urlOrPath = url.ifBlank { storageHint },
                    expectedSha256 = expectedSha,
                    packageName = app.packageName,
                    versionCode = app.versionCode,
                    appId = app.id,
                    expectedSizeBytes = app.fileSizeBytes,
                    storagePathHint = storageHint,
                    onProgress = { prog, dl, total ->
                        _state.value = ApkInstallerServiceState.Downloading(
                            appName = app.name,
                            progress = prog,
                            downloadedBytes = dl,
                            totalBytes = total
                        )
                    }
                )
                stageApkInCache(retrieved, safeName)
            }
            else -> throw IllegalStateException("No valid APK download URL or storage path provided for ${app.name}.")
        }

        _state.value = ApkInstallerServiceState.Verifying(app.name)
        val validation = storageManager.validateApkArchive(
            file = sourceFile,
            expectedPackageName = app.packageName,
            expectedSha256 = expectedSha,
            enforceDeviceMinSdk = false
        )
        if (!validation.isValid) {
            try { sourceFile.delete() } catch (_: Exception) {}
            throw IllegalStateException(validation.reason.ifBlank { "Downloaded APK verification failed." })
        }
        sourceFile
    }

    /**
     * Stages the APK in `context.cacheDir`, generates a `FileProvider` `content://` URI, and
     * triggers the Android system package installer Intent safely (`ACTION_INSTALL_PACKAGE` / `ACTION_VIEW`).
     */
    fun triggerSystemPackageInstaller(
        apkFile: File,
        appName: String = apkFile.nameWithoutExtension,
        packageName: String = ""
    ): ApkInstallSessionOutcome {
        val permStatus = checkRuntimePermissions()
        if (!permStatus.canRequestPackageInstalls) {
            val settingsIntent = createUnknownSourcesSettingsIntent()
            val msg = "Allow 'Install unknown apps' in Android Settings to install $appName."
            _state.value = ApkInstallerServiceState.PermissionRequired(permStatus, settingsIntent, msg)
            return ApkInstallSessionOutcome.PermissionRequired(permStatus, settingsIntent, msg)
        }

        if (!apkFile.exists() || !apkFile.canRead() || apkFile.length() <= 1024L) {
            val msg = "Cached APK file for $appName is missing or unreadable."
            _state.value = ApkInstallerServiceState.Failed(msg, "INVALID_APK")
            return ApkInstallSessionOutcome.Failed(msg, "INVALID_APK")
        }

        val cacheApkUri = try {
            getCacheFileProviderUri(apkFile)
        } catch (e: Exception) {
            val msg = "FileProvider cache URI generation failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
            _state.value = ApkInstallerServiceState.Failed(msg, "FILEPROVIDER_ERROR")
            return ApkInstallSessionOutcome.Failed(msg, "FILEPROVIDER_ERROR")
        }

        @Suppress("DEPRECATION")
        val primaryInstallerIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(cacheApkUri, MIME_APK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }

        val fallbackViewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(cacheApkUri, MIME_APK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val resolvedIntent = if (
            context.packageManager.queryIntentActivities(primaryInstallerIntent, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()
        ) {
            primaryInstallerIntent
        } else {
            fallbackViewIntent
        }

        return try {
            val targets = context.packageManager.queryIntentActivities(resolvedIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in targets) {
                context.grantUriPermission(info.activityInfo.packageName, cacheApkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            _state.value = ApkInstallerServiceState.AwaitingUserConfirmation(
                appName = appName,
                packageName = packageName,
                confirmIntent = resolvedIntent,
                apkUri = cacheApkUri
            )
            context.startActivity(resolvedIntent)
            ApkInstallSessionOutcome.FileProviderIntentLaunched(cacheApkUri, packageName)
        } catch (e: Exception) {
            val msg = "Could not launch system package installer: ${e.localizedMessage ?: e.javaClass.simpleName}"
            _state.value = ApkInstallerServiceState.Failed(msg, "INSTALLER_LAUNCH_FAILED")
            ApkInstallSessionOutcome.Failed(msg, "INSTALLER_LAUNCH_FAILED")
        }
    }

    /**
     * End-to-end cache-backed download + FileProvider URI + system package installer workflow.
     */
    suspend fun downloadToCacheAndInstall(app: StoreApp): ApkInstallSessionOutcome = withContext(Dispatchers.IO) {
        _state.value = ApkInstallerServiceState.CheckingPermissions
        val permStatus = checkRuntimePermissions()
        if (!permStatus.canRequestPackageInstalls) {
            val settingsIntent = createUnknownSourcesSettingsIntent()
            val msg = "Install permission required: allow MoonAsk Store under 'Install unknown apps'."
            _state.value = ApkInstallerServiceState.PermissionRequired(permStatus, settingsIntent, msg)
            return@withContext ApkInstallSessionOutcome.PermissionRequired(permStatus, settingsIntent, msg)
        }

        val cachedFile = try {
            downloadApkToCache(app)
        } catch (ce: CancellationException) {
            _state.value = ApkInstallerServiceState.Idle
            throw ce
        } catch (e: Exception) {
            val message = e.localizedMessage ?: "Failed to download APK to cache for ${app.name}."
            _state.value = ApkInstallerServiceState.Failed(message, "DOWNLOAD_FAILED")
            return@withContext ApkInstallSessionOutcome.Failed(message, "DOWNLOAD_FAILED")
        }

        triggerSystemPackageInstaller(
            apkFile = cachedFile,
            appName = app.name,
            packageName = app.packageName
        )
    }

    /**
     * Direct lightweight HTTPS download helper into `<filesDir>/moonask_apk_vault/` when bypassing
     * storage hints is explicitly needed.
     */
    suspend fun downloadDirectHttpsApk(
        url: String,
        targetFileName: String,
        onProgress: (Float, Long, Long) -> Unit = { _, _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val destFile = File(getApkVaultDirectory(), targetFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_"))
        downloadDirectHttpsApkToFile(url, destFile, onProgress)
    }

    private fun downloadDirectHttpsApkToFile(
        url: String,
        destFile: File,
        onProgress: (Float, Long, Long) -> Unit = { _, _, _ -> }
    ): File {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code while downloading APK")
            }
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            var downloaded = 0L
            conn.inputStream.use { ins ->
                FileOutputStream(destFile).use { outs ->
                    val buf = ByteArray(64 * 1024)
                    var n: Int
                    while (ins.read(buf).also { n = it } != -1) {
                        outs.write(buf, 0, n)
                        downloaded += n
                        val prog = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        onProgress(prog, downloaded, total)
                    }
                }
            }
            destFile
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Handles the Activity result returned from Android's system PackageInstaller (`ACTION_INSTALL_PACKAGE`
     * with `EXTRA_RETURN_RESULT = true`) and verifies real installation status via `PackageManager`.
     */
    fun handleInstallerActivityResult(
        appId: String,
        packageName: String,
        resultCode: Int,
        expectedVersionCode: Int = 0,
        expectedSigningCertSha256: String = ""
    ): PostInstallVerificationResult {
        val verification = verifyPostInstallStatus(
            appId = appId,
            packageName = packageName,
            expectedVersionCode = expectedVersionCode,
            expectedSigningCertSha256 = expectedSigningCertSha256
        )
        if (verification.verified) {
            return verification
        }
        val mappedErrorCode = when (resultCode) {
            android.app.Activity.RESULT_CANCELED -> "INSTALL_CANCELLED"
            android.app.Activity.RESULT_FIRST_USER -> "INSTALL_REJECTED_BY_SYSTEM"
            else -> "POST_INSTALL_VERIFY_FAILED"
        }
        val msg = when (resultCode) {
            android.app.Activity.RESULT_CANCELED -> "Installation was cancelled by user or system."
            android.app.Activity.RESULT_FIRST_USER -> verification.reason.ifBlank { "Android package installer rejected the APK." }
            else -> verification.reason.ifBlank { "Package installation could not be verified." }
        }
        _state.value = ApkInstallerServiceState.Failed(
            message = msg,
            errorCode = mappedErrorCode,
            canRetry = resultCode != android.app.Activity.RESULT_FIRST_USER
        )
        return verification.copy(reason = msg)
    }

    /**
     * Queries `PackageManager` after the system installation flow finishes to confirm the package is
     * genuinely installed, meets [expectedVersionCode], and matches [expectedSigningCertSha256] when known.
     */
    fun verifyPostInstallStatus(
        appId: String,
        packageName: String,
        expectedVersionCode: Int = 0,
        expectedSigningCertSha256: String = "",
        cleanupCacheOnSuccess: Boolean = true
    ): PostInstallVerificationResult {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) {
            val msg = "Package name missing for post-install verification."
            _state.value = ApkInstallerServiceState.Failed(msg, "MISSING_PACKAGE_NAME", canRetry = false)
            return PostInstallVerificationResult(verified = false, packageName = cleanPkg, reason = msg)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

        val pkgInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(cleanPkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(cleanPkg, flags)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            val msg = "Post-install verification failed: $cleanPkg is not installed on device."
            _state.value = ApkInstallerServiceState.Failed(msg, "NOT_INSTALLED", canRetry = true)
            return PostInstallVerificationResult(verified = false, packageName = cleanPkg, reason = msg)
        } catch (e: Exception) {
            val msg = "Unable to inspect installed status for $cleanPkg: ${e.localizedMessage ?: e.javaClass.simpleName}"
            _state.value = ApkInstallerServiceState.Failed(msg, "VERIFY_ERROR", canRetry = true)
            return PostInstallVerificationResult(verified = false, packageName = cleanPkg, reason = msg)
        }

        val installedCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pkgInfo)
        val installedName = pkgInfo.versionName.orEmpty()
        val certSha = extractInstalledCertSha256(pkgInfo)

        if (expectedVersionCode > 0 && installedCode < expectedVersionCode.toLong()) {
            val msg = "Installed version v$installedCode is older than expected v$expectedVersionCode for $cleanPkg."
            _state.value = ApkInstallerServiceState.Failed(msg, "VERSION_MISMATCH", canRetry = true)
            return PostInstallVerificationResult(
                verified = false,
                packageName = cleanPkg,
                installedVersionCode = installedCode,
                installedVersionName = installedName,
                signingCertSha256 = certSha,
                reason = msg
            )
        }

        val normalizedExpectedCert = expectedSigningCertSha256.trim().replace(":", "").lowercase()
        if (normalizedExpectedCert.isNotBlank() && certSha.isNotBlank() && !certSha.equals(normalizedExpectedCert, ignoreCase = true)) {
            val msg = "Installed signing certificate for $cleanPkg does not match trusted release certificate."
            _state.value = ApkInstallerServiceState.Failed(msg, "CERT_MISMATCH", canRetry = false)
            return PostInstallVerificationResult(
                verified = false,
                packageName = cleanPkg,
                installedVersionCode = installedCode,
                installedVersionName = installedName,
                signingCertSha256 = certSha,
                reason = msg
            )
        }

        val previousUri = when (val cur = _state.value) {
            is ApkInstallerServiceState.Installing -> cur.apkUri
            is ApkInstallerServiceState.AwaitingUserConfirmation -> cur.apkUri
            is ApkInstallerServiceState.Installed -> cur.apkUri
            else -> Uri.EMPTY
        }
        _state.value = ApkInstallerServiceState.Installed(
            packageName = cleanPkg,
            apkUri = previousUri,
            installedVersionCode = installedCode,
            installedVersionName = installedName
        )

        if (cleanupCacheOnSuccess) {
            cleanupCachedApksForPackage(cleanPkg, appId)
        }

        return PostInstallVerificationResult(
            verified = true,
            packageName = cleanPkg,
            installedVersionCode = installedCode,
            installedVersionName = installedName,
            signingCertSha256 = certSha,
            reason = "Verified $cleanPkg v$installedName ($installedCode) via PackageManager."
        )
    }

    private fun extractInstalledCertSha256(pkgInfo: android.content.pm.PackageInfo): String {
        return try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.signingInfo?.apkContentsSigners ?: pkgInfo.signingInfo?.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures
            }
            val firstCert = signatures?.firstOrNull()?.toByteArray() ?: return ""
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(firstCert)
            digest.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    private fun cleanupCachedApksForPackage(packageName: String, appId: String) {
        runCatching {
            val cacheDir = getApkCacheDirectory()
            val sanitizedPkg = packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val sanitizedApp = appId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.startsWith(sanitizedPkg) || (sanitizedApp.isNotBlank() && file.name.startsWith(sanitizedApp)))) {
                    file.delete()
                }
            }
        }
    }

    private fun expectedShaOrBlank(sha256: String): String {
        val trimmed = sha256.trim()
        return if (trimmed.equals(EMPTY_FILE_SHA256, ignoreCase = true)) "" else trimmed
    }
}
