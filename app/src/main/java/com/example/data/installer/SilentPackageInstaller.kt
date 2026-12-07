package com.example.data.installer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileInputStream

/**
 * Component that handles the silent/background installation of APK files
 * using the Android PackageInstaller Session API.
 */
class SilentPackageInstaller(private val context: Context) {

    private val TAG = "SilentPackageInstaller"

    /**
     * Install an APK file using the official Android PackageInstaller Session API.
     * On Android 12+ (API 31+), requests USER_ACTION_NOT_REQUIRED for silent/non-intrusive installation.
     *
     * @return true if session was created and committed, false if an error occurred.
     */
    fun installApkSilently(
        appId: String,
        packageName: String,
        apkFile: File
    ): Boolean {
        val validation = com.example.data.storage.SuperApkStorageManager(context).validateApkArchive(
            file = apkFile,
            expectedPackageName = packageName
        )
        if (!validation.isValid) {
            Log.e(TAG, "Cannot install APK (${validation.reason}): ${apkFile.absolutePath}")
            return false
        }

        val actualPackage = validation.packageName.ifBlank { packageName }

        var session: PackageInstaller.Session? = null
        var sessionId = -1

        return try {
            val packageInstaller = context.packageManager.packageInstaller
            try {
                packageInstaller.mySessions
                    .filter { it.appPackageName == actualPackage }
                    .forEach { existing ->
                        try {
                            packageInstaller.abandonSession(existing.sessionId)
                        } catch (_: Exception) {}
                    }
            } catch (_: Exception) {}

            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                if (actualPackage.isNotBlank()) {
                    setAppPackageName(actualPackage)
                }
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching { setRequestUpdateOwnership(true) }
                }
            }

            sessionId = packageInstaller.createSession(params)
            session = packageInstaller.openSession(sessionId)

            val sessionStream = session.openWrite("package_$sessionId", 0, apkFile.length())
            val fileStream = FileInputStream(apkFile)
            val buffer = ByteArray(128 * 1024)
            var bytesRead: Int

            try {
                while (fileStream.read(buffer).also { bytesRead = it } != -1) {
                    sessionStream.write(buffer, 0, bytesRead)
                }
                session.fsync(sessionStream)
            } finally {
                fileStream.close()
                sessionStream.close()
            }

            // Create PendingIntent targeting PackageInstallStatusReceiver
            val receiverIntent = Intent(context, PackageInstallStatusReceiver::class.java).apply {
                action = PackageInstallStatusReceiver.ACTION_INSTALL_STATUS
                putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, appId)
                putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, actualPackage)
            }

            val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }

            val statusReceiverPendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                receiverIntent,
                pendingIntentFlags
            )

            // Commit the installation session to Android OS PackageInstaller
            session.commit(statusReceiverPendingIntent.intentSender)
            Log.i(TAG, "PackageInstaller session $sessionId committed successfully for $actualPackage.")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to commit PackageInstaller session for $packageName: ${e.message}", e)
            try {
                session?.abandon()
            } catch (_: Exception) {}
            false
        } finally {
            try {
                session?.close()
            } catch (_: Exception) {}
        }
    }
}
