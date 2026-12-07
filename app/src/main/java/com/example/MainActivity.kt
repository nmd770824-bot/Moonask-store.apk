package com.example

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalTextToolbar
import com.example.data.ai.GeminiStoreAssistant
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.AppThemeMode
import com.example.data.repository.StoreRepository
import com.example.ui.components.SafeTextToolbar
import com.example.ui.navigation.MoonAskApp
import com.example.ui.theme.MoonAskTheme
import com.example.util.StoreNotificationManager

class MainActivity : ComponentActivity() {

    private val repository by lazy { StoreRepository(applicationContext) }
    private val installerManager by lazy { PackageInstallerManager(applicationContext) }
    private val aiAssistant by lazy { GeminiStoreAssistant() }

    private val pendingDeepLinkAppId = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val pendingDeepLinkScreen = kotlinx.coroutines.flow.MutableStateFlow<com.example.ui.navigation.Screen?>(null)

    private fun extractTargetRoute(intent: Intent?): com.example.ui.navigation.Screen? {
        if (intent == null) return null
        val extraRoute = runCatching { intent.getStringExtra("EXTRA_ROUTE") }.getOrNull()?.trim()?.lowercase()
        when (extraRoute) {
            "admin", "/admin" -> return com.example.ui.navigation.Screen.ADMIN_CONSOLE
            "developer", "/developer" -> return com.example.ui.navigation.Screen.DEVELOPER_PORTAL
        }
        val data = intent.data ?: return null
        if (data.scheme == "moonaskstore") {
            when (data.host?.lowercase()) {
                "admin" -> return com.example.ui.navigation.Screen.ADMIN_CONSOLE
                "developer" -> return com.example.ui.navigation.Screen.DEVELOPER_PORTAL
            }
        }
        val viewParam = data.getQueryParameter("view")?.trim()?.lowercase()
        when (viewParam) {
            "admin" -> return com.example.ui.navigation.Screen.ADMIN_CONSOLE
            "developer" -> return com.example.ui.navigation.Screen.DEVELOPER_PORTAL
        }
        val firstSeg = data.pathSegments?.firstOrNull()?.trim()?.lowercase()
        return when (firstSeg) {
            "admin" -> com.example.ui.navigation.Screen.ADMIN_CONSOLE
            "developer" -> com.example.ui.navigation.Screen.DEVELOPER_PORTAL
            else -> null
        }
    }

    private fun extractTargetAppId(intent: Intent?): String? {
        if (intent == null) return null
        val extraId = runCatching { intent.getStringExtra("EXTRA_APP_ID") }.getOrNull()?.trim()
        if (!extraId.isNullOrBlank()) return extraId
        val data = intent.data ?: return null
        val queryApp = data.getQueryParameter("app")?.trim()
        if (!queryApp.isNullOrBlank()) return queryApp
        val segments = data.pathSegments.orEmpty()
        val appIdx = segments.indexOf("app")
        if (appIdx >= 0 && appIdx + 1 < segments.size) {
            return segments[appIdx + 1].trim().takeIf { it.isNotBlank() }
        }
        return if (data.scheme == "moonaskstore" && data.host == "app") {
            segments.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        } else null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase calls
        com.example.data.firebase.configureAppCheck(this, intent)

        // Initialize Store System Notification Channels for Play Store-like pop-ups
        StoreNotificationManager.createNotificationChannels(applicationContext)

        // Launch permissions (Unknown Apps, Notifications, Network) are checked dynamically against
        // real system status in MoonAskNavigation via LaunchPermissionsChecker.evaluate(context).

        // Global UncaughtExceptionHandler is configured in StoreApplication.setupCrashResilience()
        // so corrupt cache recovery and safe uncaught exception logging remain active.

        try {
            enableEdgeToEdge()
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "enableEdgeToEdge skipped or unsupported: ${e.message}")
        }

        // Self-update checks happen once on app open (via MoonAskNavigation) and on manual Profile check.

        pendingDeepLinkAppId.value = extractTargetAppId(intent)
        pendingDeepLinkScreen.value = extractTargetRoute(intent)

        // Bridge APK download signature verification & PackageManager install/uninstall callbacks into Room + store persistence
        installerManager.onDownloadPreparedListener = { appId, packageName, releaseId, versionCode, versionName, sha256, signingCertSha256, signatureVerified, localApkPath, fileSizeBytes ->
            repository.recordDownloadVerificationOutcome(
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = versionCode,
                versionName = versionName,
                status = if (signatureVerified) "COMPLETED" else "UNVERIFIED",
                sha256 = sha256,
                signingCertSha256 = signingCertSha256,
                signatureVerified = signatureVerified,
                localApkPath = localApkPath,
                fileSizeBytes = fileSizeBytes
            )
        }
        installerManager.onDownloadFailedListener = { appId, packageName, releaseId, versionCode, versionName, status, errorMsg ->
            repository.recordDownloadVerificationOutcome(
                appId = appId,
                packageName = packageName,
                releaseId = releaseId,
                versionCode = versionCode,
                versionName = versionName,
                status = status,
                signatureVerified = status == "INSTALL_SUCCESS" || status == "COMPLETED"
            )
            if (status != "INSTALL_SUCCESS" && status != "COMPLETED") {
                val errType = if (status.contains("INSTALL", ignoreCase = true)) "install" else "download"
                val httpStatus = Regex("HTTP\\s+(\\d{3})", RegexOption.IGNORE_CASE)
                    .find(errorMsg)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
                    ?: if (errorMsg.contains("404")) 404 else 0
                repository.recordErrorLog(
                    type = errType,
                    message = errorMsg.ifBlank { "Package $packageName failed ($status)" },
                    httpStatus = httpStatus,
                    storagePath = packageName,
                    versionCode = versionCode
                )
            }
        }
        installerManager.onInstallationStatusChangedListener = { appId, packageName, isInstalled, versionCode, versionName, signingCertSha256 ->
            repository.recordPackageStatusChange(
                appId = appId,
                packageName = packageName,
                isInstalled = isInstalled,
                installedVersionCode = versionCode,
                installedVersionName = versionName,
                signingCertSha256 = signingCertSha256
            )
        }

        setContent {
            val themeMode by repository.themeMode.collectAsState()
            val deepLinkAppId by pendingDeepLinkAppId.collectAsState()
            val deepLinkScreen by pendingDeepLinkScreen.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }

            MoonAskTheme(darkTheme = isDark) {
                val baseTextToolbar = LocalTextToolbar.current
                val safeTextToolbar = remember(baseTextToolbar) { SafeTextToolbar(baseTextToolbar) }
                CompositionLocalProvider(LocalTextToolbar provides safeTextToolbar) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MoonAskApp(
                            repository = repository,
                            installerManager = installerManager,
                            aiAssistant = aiAssistant,
                            initialAppId = deepLinkAppId,
                            initialScreen = deepLinkScreen
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractTargetAppId(intent)?.let { pendingDeepLinkAppId.value = it }
        extractTargetRoute(intent)?.let { pendingDeepLinkScreen.value = it }
    }

    override fun onResume() {
        super.onResume()
        try {
            installerManager.attachForegroundActivity(this)
            installerManager.registerPackageReceiver()
            installerManager.onActivityResume(repository.apps.value)
            com.example.data.installer.SelfUpdateServiceCoordinator.onActivityResume(
                applicationContext,
                repository.storeSelfUpdate.value
            )
            repository.refreshStoreDataAsync()
            repository.reportCurrentDeviceVersionIfSignedIn()
            repository.reconcileDeviceInstalledAppsAsync()
            repository.syncMyAppsWhenOnlineAsync()
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Error in onResume: ${e.message}")
        }
    }

    override fun onPause() {
        super.onPause()
        runCatching { installerManager.detachForegroundActivity(this) }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            installerManager.detachForegroundActivity(this)
            installerManager.unregisterPackageReceiver()
            repository.offlineCache?.shutdown()
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Error in onDestroy: ${e.message}")
        }
    }
}
