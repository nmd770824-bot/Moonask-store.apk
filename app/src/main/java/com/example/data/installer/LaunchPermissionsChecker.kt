package com.example.data.installer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat

data class SystemReadinessStatus(
    val canInstallUnknownApps: Boolean,
    val hasNotificationPermission: Boolean,
    val hasNetworkConnection: Boolean
) {
    val missingPermissionsOnly: Boolean
        get() = !canInstallUnknownApps || !hasNotificationPermission

    val allGranted: Boolean
        get() = canInstallUnknownApps && hasNotificationPermission && hasNetworkConnection
}

/**
 * Evaluates REAL Android system permission & network state without relying on cached booleans.
 * Used at store open and resume so revoked permissions are detected and granted ones never re-prompt.
 */
object LaunchPermissionsChecker {

    fun evaluate(context: Context): SystemReadinessStatus {
        val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }

        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            true
        }

        val hasNetwork = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching true
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)

        return SystemReadinessStatus(
            canInstallUnknownApps = canInstall,
            hasNotificationPermission = hasNotifications,
            hasNetworkConnection = hasNetwork
        )
    }

    fun shouldShowLaunchPrompt(
        status: SystemReadinessStatus,
        dismissedInCurrentLaunch: Boolean
    ): Boolean {
        if (dismissedInCurrentLaunch) return false
        return status.missingPermissionsOnly
    }
}
