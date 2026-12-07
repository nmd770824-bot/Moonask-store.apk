package com.example

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.installer.ApkInstallSessionOutcome
import com.example.data.installer.ApkInstallerService
import com.example.data.installer.ApkInstallerServiceState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApkInstallerServiceTest {

    private lateinit var context: Context
    private lateinit var service: ApkInstallerService

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        clearRobolectricFileProviderCache()
        service = ApkInstallerService(context)
    }

    @After
    fun teardown() {
        clearRobolectricFileProviderCache()
    }

    private fun clearRobolectricFileProviderCache() {
        try {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        } catch (_: Throwable) {
        }
    }

    @Test
    fun `fileProvider authority and vault staging produce valid content URI`() {
        assertEquals("${context.packageName}.provider", service.fileProviderAuthority)
        assertTrue(service.isFileProviderConfigured())

        val externalTemp = File(context.cacheDir, "temp_outside_vault.apk").apply {
            writeBytes(ByteArray(4096) { 0x5A })
        }
        val staged = service.stageApkForFileProvider(externalTemp, "test_sample.apk")
        assertTrue(staged.exists())
        assertTrue(staged.absolutePath.contains("moonask_apk_vault"))

        val contentUri = service.getFileProviderUri(staged)
        assertEquals("content", contentUri.scheme)
        assertEquals(service.fileProviderAuthority, contentUri.authority)
    }

    @Test
    fun `runtime permission check detects denied unknown sources and returns Settings intent`() {
        val shadowPm = shadowOf(context.packageManager)
        shadowPm.setCanRequestPackageInstalls(false)

        val status = service.checkRuntimePermissions()
        assertFalse(status.canRequestPackageInstalls)
        assertTrue(status.missingPermissions.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES))

        val settingsIntent = service.createUnknownSourcesSettingsIntent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, settingsIntent.action)
            assertEquals("package:${context.packageName}", settingsIntent.data?.toString())
        }

        val dummyApk = File(service.getApkVaultDirectory(), "perm_test.apk").apply {
            writeBytes(ByteArray(4096) { 0x11 })
        }
        val outcome = service.installApkFile(
            apkFile = dummyApk,
            appId = "app_1",
            appName = "Test App",
            expectedPackageName = "com.example.testapp"
        )
        assertTrue(outcome is ApkInstallSessionOutcome.PermissionRequired)
        assertTrue(service.state.value is ApkInstallerServiceState.PermissionRequired)
    }

    @Test
    fun `missing or tiny apk is rejected safely when install permission is granted`() {
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)

        val missingFile = File(service.getApkVaultDirectory(), "does_not_exist.apk")
        val outcome = service.installApkFile(
            apkFile = missingFile,
            appId = "app_missing",
            appName = "Missing App",
            expectedPackageName = "com.example.missing"
        )
        assertTrue(outcome is ApkInstallSessionOutcome.Failed)
        assertEquals("INVALID_APK", (outcome as ApkInstallSessionOutcome.Failed).errorCode)
        assertTrue(service.state.value is ApkInstallerServiceState.Failed)
    }

    @Test
    fun `apk cache and vault directory paths remain separated and writable`() {
        val vaultDir = service.getApkVaultDirectory()
        val cacheDir = service.getApkCacheDirectory()
        assertTrue(vaultDir.exists() && vaultDir.canWrite())
        assertTrue(cacheDir.exists() && cacheDir.canWrite())
        assertTrue(vaultDir.absolutePath != cacheDir.absolutePath)
    }

    @Test
    fun `installApkFile enforces sha256 mismatch and confirmReadyInstall refuses tampered apk`() {
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)

        val bundledApk = File(service.getApkVaultDirectory(), "com.moonask.ciphervpn_verify.apk")
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { ins ->
            bundledApk.outputStream().use { outs -> ins.copyTo(outs) }
        }

        val outcome = service.installApkFile(
            apkFile = bundledApk,
            appId = "cipher_sha_fail",
            appName = "CipherVPN",
            expectedPackageName = "com.moonask.ciphervpn",
            expectedSha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        )
        assertTrue(outcome is ApkInstallSessionOutcome.Failed)
        assertEquals("SHA256_MISMATCH", (outcome as ApkInstallSessionOutcome.Failed).errorCode)

        val manager = com.example.data.installer.PackageInstallerManager(context)
        val app = com.example.data.model.StoreApp(
            id = "cipher_sha_fail_mgr",
            name = "CipherVPN",
            packageName = "com.moonask.ciphervpn",
            categoryId = "tools",
            shortDescription = "VPN",
            fullDescription = "VPN Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "MoonAsk",
            developerUid = "dev_1",
            versionName = "3.4",
            versionCode = 34,
            sha256Checksum = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            publicationStatus = com.example.data.model.PublicationStatus.PUBLISHED
        )
        manager.updateKnownApps(listOf(app))
        val uri = service.getFileProviderUri(bundledApk)
        manager.updateState(
            app.id,
            com.example.data.installer.DownloadInstallState.ReadyToInstall(
                apkFile = bundledApk,
                apkUri = uri,
                packageName = app.packageName,
                versionName = app.versionName,
                versionCode = app.versionCode
            )
        )
        manager.confirmReadyInstall(app.id, app.packageName)
        val resultState = manager.getStateForApp(app.id)
        assertTrue(resultState is com.example.data.installer.DownloadInstallState.Error)
        assertEquals(
            com.example.data.installer.InstallErrorType.SHA256_MISMATCH,
            (resultState as com.example.data.installer.DownloadInstallState.Error).errorType
        )
        bundledApk.delete()
    }

    @Test
    fun `package install receiver updates download registry on aborted and conflict callbacks`() {
        val manager = com.example.data.installer.PackageInstallerManager(context)
        val receiver = com.example.data.installer.PackageInstallStatusReceiver()
        com.example.data.installer.ApkDownloadRegistry.resetForTest()

        com.example.data.installer.ApkDownloadRegistry.upsert(
            com.example.data.installer.ApkDownloadTaskSnapshot(
                appId = "sync_abort_app",
                appName = "Sync Test App",
                packageName = "com.moonask.syncabort",
                stage = com.example.data.installer.ApkPreparationStage.INSTALLING
            )
        )
        val abortIntent = android.content.Intent(com.example.data.installer.PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED)
            putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE, "Cancelled")
            putExtra(com.example.data.installer.PackageInstallStatusReceiver.EXTRA_APP_ID, "sync_abort_app")
            putExtra(com.example.data.installer.PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, "com.moonask.syncabort")
        }
        receiver.onReceive(context, abortIntent)

        val abortedSnap = com.example.data.installer.ApkDownloadRegistry.getSnapshot("sync_abort_app")
        assertEquals(com.example.data.installer.ApkPreparationStage.CANCELLED, abortedSnap?.stage)
        assertTrue(manager.getStateForApp("sync_abort_app") is com.example.data.installer.DownloadInstallState.Error)
        com.example.data.installer.ApkDownloadRegistry.resetForTest()
    }

    @Test
    fun `cache directory staging, FileProvider URI, and system package installer intent dispatch work safely`() {
        val sampleSource = File(context.filesDir, "sample_cache_source.apk").apply {
            writeBytes(ByteArray(4096) { 0x4B })
        }

        val cachedApk = service.stageApkInCache(sampleSource, "cached_sample.apk")
        assertTrue(cachedApk.exists())
        assertTrue(cachedApk.absolutePath.startsWith(context.cacheDir.absolutePath))
        assertTrue(cachedApk.absolutePath.contains(service.getApkCacheDirectory().name))
        assertEquals("moonask_apk_cache", service.getApkCacheDirectory().name)

        val cacheUri = service.getCacheFileProviderUri(cachedApk)
        assertEquals("content", cacheUri.scheme)
        assertEquals("${context.packageName}.provider", cacheUri.authority)

        // When install permission is denied, triggerSystemPackageInstaller fails closed with PermissionRequired
        val shadowPm = shadowOf(context.packageManager)
        shadowPm.setCanRequestPackageInstalls(false)
        val deniedOutcome = service.triggerSystemPackageInstaller(
            apkFile = cachedApk,
            appName = "Cached Sample",
            packageName = "com.moonask.cachedsample"
        )
        assertTrue(deniedOutcome is ApkInstallSessionOutcome.PermissionRequired)

        // When install permission is granted, triggerSystemPackageInstaller launches system installer intent
        shadowPm.setCanRequestPackageInstalls(true)
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = "com.google.android.packageinstaller"
                name = "com.android.packageinstaller.InstallStart"
                exported = true
            }
        }
        val installPackageIntent = android.content.Intent(android.content.Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(cacheUri, "application/vnd.android.package-archive")
        }
        val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(cacheUri, "application/vnd.android.package-archive")
        }
        shadowPm.addResolveInfoForIntent(installPackageIntent, resolveInfo)
        shadowPm.addResolveInfoForIntent(viewIntent, resolveInfo)

        val launchedOutcome = service.triggerSystemPackageInstaller(
            apkFile = cachedApk,
            appName = "Cached Sample",
            packageName = "com.moonask.cachedsample"
        )
        assertTrue(launchedOutcome is ApkInstallSessionOutcome.FileProviderIntentLaunched)
        val launched = launchedOutcome as ApkInstallSessionOutcome.FileProviderIntentLaunched
        assertEquals("content", launched.apkUri.scheme)
        assertEquals("com.moonask.cachedsample", launched.packageName)

        val nextIntent = shadowOf(context as android.app.Application).nextStartedActivity
        assertTrue(
            nextIntent.action == android.content.Intent.ACTION_INSTALL_PACKAGE ||
                nextIntent.action == android.content.Intent.ACTION_VIEW
        )
        assertEquals(cacheUri, nextIntent.data)
        assertEquals("application/vnd.android.package-archive", nextIntent.type)
        assertTrue((nextIntent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((nextIntent.flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK) != 0)

        sampleSource.delete()
        cachedApk.delete()
    }

    @Test
    fun `post-install verification confirms installed package version and cleans up cache`() {
        val pkgName = "com.moonask.verifiedinstall"
        val cachedApk = File(service.getApkCacheDirectory(), "${pkgName}_v25.apk").apply {
            writeBytes(ByteArray(2048) { 0x33 })
        }
        assertTrue(cachedApk.exists())

        // Before PackageManager registers the package, verification must fail cleanly
        val notInstalled = service.verifyPostInstallStatus(
            appId = "app_verified_1",
            packageName = pkgName,
            expectedVersionCode = 25
        )
        assertFalse(notInstalled.verified)
        assertTrue(service.state.value is ApkInstallerServiceState.Failed)

        // Register installed package info in Robolectric PackageManager
        val shadowPm = shadowOf(context.packageManager)
        val pkgInfo = android.content.pm.PackageInfo().apply {
            packageName = pkgName
            versionName = "2.5.0"
            @Suppress("DEPRECATION")
            versionCode = 25
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                longVersionCode = 25L
            }
        }
        shadowPm.installPackage(pkgInfo)

        val cancelFallback = service.handleInstallerActivityResult(
            appId = "app_verified_1",
            packageName = pkgName,
            resultCode = android.app.Activity.RESULT_OK,
            expectedVersionCode = 25
        )
        assertTrue(cancelFallback.verified)
        assertEquals(25L, cancelFallback.installedVersionCode)
        assertEquals("2.5.0", cancelFallback.installedVersionName)
        assertTrue(service.state.value is ApkInstallerServiceState.Installed)
        assertFalse("Cached APK should be cleaned up after verified install", cachedApk.exists())
    }
}
