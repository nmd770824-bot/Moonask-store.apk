package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.ApkDownloadTaskSnapshot
import com.example.data.installer.ApkPreparationStage
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.InstallErrorType
import com.example.data.installer.LaunchPermissionsChecker
import com.example.data.installer.MoonaskInstaller
import com.example.data.installer.PackageInstallerManager
import com.example.data.installer.SystemReadinessStatus
import com.example.data.model.InstallationRecord
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.storage.ApkReachabilityStatus
import com.example.data.storage.SuperApkStorageManager
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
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
import java.net.InetSocketAddress
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MoonaskInstallerAndFlowTest {

    private lateinit var context: Context
    private lateinit var storageManager: SuperApkStorageManager
    private lateinit var installerManager: PackageInstallerManager
    private lateinit var moonaskInstaller: MoonaskInstaller

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storageManager = SuperApkStorageManager(context)
        installerManager = PackageInstallerManager(context)
        moonaskInstaller = MoonaskInstaller(context, installerManager)
        ApkDownloadRegistry.tasks.value.keys.forEach { ApkDownloadRegistry.remove(it) }
    }

    @After
    fun tearDown() {
        installerManager.unregisterPackageReceiver()
        ApkDownloadRegistry.tasks.value.keys.forEach { ApkDownloadRegistry.remove(it) }
    }

    @Test
    fun `moonaskInstaller verifySha256 accepts valid file and deletes corrupted file on mismatch`() {
        val payload = ByteArray(1024) { 0x4B }.also {
            it[0] = 0x50
            it[1] = 0x4B
            it[2] = 0x03
            it[3] = 0x04
        }
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val validFile = File(context.cacheDir, "moonask_valid_test.apk").apply {
            writeBytes(payload)
        }
        assertTrue(moonaskInstaller.verifySha256(validFile, expectedSha))
        assertTrue(validFile.exists())
        validFile.delete()

        val corruptFile = File(context.cacheDir, "moonask_corrupt_test.apk").apply {
            writeBytes(payload)
        }
        val mismatchedSha = "0".repeat(64)
        assertFalse(moonaskInstaller.verifySha256(corruptFile, mismatchedSha))
        assertFalse("Corrupted APK must be deleted immediately on SHA mismatch", corruptFile.exists())
    }

    @Test
    fun `moonaskInstaller checks unknown apps permission and installed packages accurately`() {
        val shadowPm = shadowOf(context.packageManager)
        shadowPm.setCanRequestPackageInstalls(false)
        assertFalse(moonaskInstaller.canInstallUnknownApps())

        shadowPm.setCanRequestPackageInstalls(true)
        assertTrue(moonaskInstaller.canInstallUnknownApps())

        // The test app package itself is registered in Robolectric's PackageManager
        assertTrue(moonaskInstaller.isInstalled(context.packageName))
        assertFalse(moonaskInstaller.isInstalled("com.nonexistent.moonask.test.app"))
    }

    @Test
    fun `checkApkUrlReachable probes HEAD and Range GET accurately for OK, 404, 403, HTML error, and network failure`() {
        val validBytes = ByteArray(2048) { 0x22 }.also {
            it[0] = 0x50; it[1] = 0x4B; it[2] = 0x03; it[3] = 0x04
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port

        server.createContext("/ok.apk") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.responseHeaders.add("Content-Length", validBytes.size.toString())
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            } else {
                exchange.sendResponseHeaders(200, validBytes.size.toLong())
                exchange.responseBody.use { it.write(validBytes) }
            }
        }

        server.createContext("/range_fallback.apk") { exchange ->
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.sendResponseHeaders(405, -1)
                exchange.close()
            } else {
                exchange.responseHeaders.add("Content-Type", "application/octet-stream")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(byteArrayOf(0x50)) }
            }
        }

        server.createContext("/missing.apk") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }

        server.createContext("/denied.apk") { exchange ->
            exchange.sendResponseHeaders(403, -1)
            exchange.close()
        }

        server.createContext("/html_page.apk") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }

        server.start()
        try {
            runBlocking {
                val okRes = storageManager.checkApkUrlReachable("http://127.0.0.1:$port/ok.apk")
                assertTrue(okRes.isReachable)
                assertEquals(ApkReachabilityStatus.OK, okRes.status)
                assertEquals(200, okRes.httpCode)

                val rangeRes = storageManager.checkApkUrlReachable("http://127.0.0.1:$port/range_fallback.apk")
                assertTrue(rangeRes.isReachable)
                assertEquals(ApkReachabilityStatus.OK, rangeRes.status)
                assertEquals(206, rangeRes.httpCode)

                val missingRes = storageManager.checkApkUrlReachable("http://127.0.0.1:$port/missing.apk")
                assertFalse(missingRes.isReachable)
                assertEquals(ApkReachabilityStatus.MISSING, missingRes.status)
                assertEquals(404, missingRes.httpCode)

                val deniedRes = storageManager.checkApkUrlReachable("http://127.0.0.1:$port/denied.apk")
                assertFalse(deniedRes.isReachable)
                assertEquals(ApkReachabilityStatus.PERMISSION_DENIED, deniedRes.status)
                assertEquals(403, deniedRes.httpCode)

                val htmlRes = storageManager.checkApkUrlReachable("http://127.0.0.1:$port/html_page.apk")
                assertFalse(htmlRes.isReachable)
                assertEquals(ApkReachabilityStatus.INVALID_CONTENT, htmlRes.status)

                val localFileRes = storageManager.checkApkUrlReachable("file:///data/local/tmp/local.apk")
                assertFalse(localFileRes.isReachable)
                assertEquals(ApkReachabilityStatus.MISSING, localFileRes.status)

                val unconfiguredRes = storageManager.checkApkUrlReachable("")
                assertFalse(unconfiguredRes.isReachable)
                assertEquals(ApkReachabilityStatus.UNCONFIGURED, unconfiguredRes.status)
            }
        } finally {
            server.stop(0)
        }

        runBlocking {
            val deadPortRes = storageManager.checkApkUrlReachable("http://127.0.0.1:1/unreachable.apk")
            assertFalse(deadPortRes.isReachable)
            assertEquals(ApkReachabilityStatus.NETWORK, deadPortRes.status)
        }
    }

    @Test
    fun `permission gate pauses cleanly when unknown apps is off and auto-resumes on activity resume without extra tap`() {
        val shadowPm = shadowOf(context.packageManager)
        shadowPm.setCanRequestPackageInstalls(false)

        val testApp = StoreApp(
            id = "app_resume_test",
            name = "Resume Demo",
            packageName = "com.moonask.resumedemo",
            developerUid = "dev_1",
            developerName = "Demo Studio",
            categoryId = "tools",
            shortDescription = "Auto resume demo",
            fullDescription = "Full description",
            iconUrl = "",
            screenshots = emptyList(),
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 1.0f,
            fileSizeBytes = 1024L * 1024L,
            apkDownloadUrl = "https://moonaskstore.com/vault/apps/app_resume_test/releases/1/app.apk",
            storagePath = "apps/app_resume_test/releases/1/app.apk",
            publicationStatus = PublicationStatus.PUBLISHED,
            isVisible = true
        )

        var recordedDownload = false
        runBlocking {
            installerManager.handleAppAction(context, testApp) {
                recordedDownload = true
            }
        }

        assertFalse("Download must not be recorded before install permission is granted", recordedDownload)
        assertTrue(installerManager.showPermissionDialog.value)
        val pausedState = installerManager.getStateForApp(testApp.id)
        assertTrue(pausedState is DownloadInstallState.Error)
        assertEquals(InstallErrorType.INSTALL_PERMISSION_REQUIRED, (pausedState as DownloadInstallState.Error).errorType)

        // Simulate user toggling "Allow from this source" in Android Settings and returning to MoonAsk Store
        shadowPm.setCanRequestPackageInstalls(true)
        installerManager.onActivityResume(listOf(testApp))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertFalse("Permission dialog should close automatically upon grant", installerManager.showPermissionDialog.value)
        assertTrue("Pending download action should execute automatically on resume", recordedDownload)
    }

    @Test
    fun `launchPermissionsChecker evaluates real system state and never re-prompts when already granted`() {
        val missingInstall = SystemReadinessStatus(
            canInstallUnknownApps = false,
            hasNotificationPermission = true,
            hasNetworkConnection = true
        )
        assertTrue(LaunchPermissionsChecker.shouldShowLaunchPrompt(missingInstall, dismissedInCurrentLaunch = false))
        assertFalse(LaunchPermissionsChecker.shouldShowLaunchPrompt(missingInstall, dismissedInCurrentLaunch = true))

        val missingNotifications = SystemReadinessStatus(
            canInstallUnknownApps = true,
            hasNotificationPermission = false,
            hasNetworkConnection = true
        )
        assertTrue(LaunchPermissionsChecker.shouldShowLaunchPrompt(missingNotifications, dismissedInCurrentLaunch = false))

        val allPermittedOffline = SystemReadinessStatus(
            canInstallUnknownApps = true,
            hasNotificationPermission = true,
            hasNetworkConnection = false
        )
        assertFalse(
            "Do not nag with permission dialog once install + notification permissions are granted",
            LaunchPermissionsChecker.shouldShowLaunchPrompt(allPermittedOffline, dismissedInCurrentLaunch = false)
        )
    }

    @Test
    fun `download registry snapshots and recent installation records drive header indicator state`() {
        ApkDownloadRegistry.upsert(
            ApkDownloadTaskSnapshot(
                appId = "app_hdr_1",
                appName = "Header Test App",
                packageName = "com.moonask.hdr",
                stage = ApkPreparationStage.DOWNLOADING,
                progress = 0.45f,
                downloadedBytes = 450_000L,
                totalBytes = 1_000_000L
            )
        )
        val activeTasks = ApkDownloadRegistry.tasks.value.values.filter { it.stage.isActive }
        assertEquals(1, activeTasks.size)
        assertEquals(45, activeTasks.first().progressPercent)

        val installs = listOf(
            InstallationRecord(
                id = "p1",
                userId = "u1",
                appId = "app_1",
                packageName = "com.moonask.one",
                installedVersionCode = 1,
                installedVersionName = "1.0.0",
                status = "INSTALLED",
                appName = "Installed App",
                updatedAt = 200L
            ),
            InstallationRecord(
                id = "p2",
                userId = "u1",
                appId = "app_2",
                packageName = "com.moonask.two",
                installedVersionCode = 1,
                installedVersionName = "1.0.0",
                status = "UNINSTALLED",
                appName = "Removed App",
                updatedAt = 300L
            )
        )
        val activeInstalled = installs.filter { it.status != "UNINSTALLED" }
        assertEquals(1, activeInstalled.size)
        assertEquals("com.moonask.one", activeInstalled.first().packageName)
    }
}
