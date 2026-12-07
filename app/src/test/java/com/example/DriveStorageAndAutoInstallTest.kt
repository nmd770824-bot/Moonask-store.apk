package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.firebase.FirebaseStoreService
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.data.storage.GoogleDriveStorageService
import com.example.data.storage.StoreLocalPersistenceManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveStorageAndAutoInstallTest {

    private lateinit var context: Context
    private lateinit var installerManager: PackageInstallerManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
        File(context.filesDir, "moonask_store_apps.json").delete()
        File(context.filesDir, "moonask_store_users.json").delete()
        File(context.filesDir, "moonask_sa_cred.enc").delete()
        installerManager = PackageInstallerManager(context)
    }

    @After
    fun teardown() {
        installerManager.unregisterPackageReceiver()
    }

    @Test
    fun `google drive url normalization and virus scan confirmation parsing work accurately`() {
        val shareUrl = "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/view?usp=sharing"
        val openUrl = "https://drive.google.com/open?id=1AbCdEfGhIjKlMnOpQrStUvWxYz"
        val expectedNormalized =
            "https://drive.usercontent.google.com/download?id=1AbCdEfGhIjKlMnOpQrStUvWxYz&export=download&confirm=t"

        assertEquals("1AbCdEfGhIjKlMnOpQrStUvWxYz", GoogleDriveStorageService.extractGoogleDriveFileId(shareUrl))
        assertEquals("1AbCdEfGhIjKlMnOpQrStUvWxYz", GoogleDriveStorageService.extractGoogleDriveFileId(openUrl))
        assertEquals(expectedNormalized, GoogleDriveStorageService.normalizeDriveDownloadUrl(shareUrl))
        assertEquals(expectedNormalized, GoogleDriveStorageService.normalizeDriveDownloadUrl(openUrl))

        val largeFileWarningHtml = """
            <html><body>
            <form id="download-form" action="https://drive.usercontent.google.com/download" method="get">
                <input type="hidden" name="id" value="1AbCdEfGhIjKlMnOpQrStUvWxYz">
                <input type="hidden" name="export" value="download">
                <input type="hidden" name="confirm" value="t">
                <input type="hidden" name="uuid" value="token-9988">
            </form>
            </body></html>
        """.trimIndent()

        val confirmedUrl = GoogleDriveStorageService.extractDriveVirusScanFormUrl(
            html = largeFileWarningHtml,
            fallbackFileId = "1AbCdEfGhIjKlMnOpQrStUvWxYz"
        )
        assertNotNull(confirmedUrl)
        assertTrue(confirmedUrl!!.startsWith("https://drive.usercontent.google.com/download?"))
        assertTrue(confirmedUrl.contains("id=1AbCdEfGhIjKlMnOpQrStUvWxYz"))
        assertTrue(confirmedUrl.contains("confirm=t"))
        assertTrue(confirmedUrl.contains("uuid=token-9988"))
    }

    @Test
    fun `google drive direct publish makes uploaded app visible to other users with drive metadata`() = runBlocking {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        val uploader = repo.registerUser(
            firstName = "DriveUploader",
            mobileNumber = "9123450001",
            age = 25,
            email = "uploader@gmail.com",
            password = "DrivePass@1234",
            confirmPassword = "DrivePass@1234"
        ).getOrThrow()

        val validSha = "f".repeat(64)
        val driveShareUrl = "https://drive.google.com/file/d/9ZxCvBnMasDfGhJkLqWeRtYuIoP/view?usp=sharing"
        val normalizedDirect = repo.submitApp(
            name = "Drive Normalized App",
            packageName = "com.moonask.drivenorm",
            categoryId = "tools",
            shortDesc = "Normalized Google Drive URL",
            fullDesc = "Verifies Drive link normalization during publish",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 1.5f,
            permissions = listOf("INTERNET"),
            whatsNew = "Drive normalization",
            apkUrl = driveShareUrl,
            sha256Checksum = validSha,
            storageProvider = "Google Drive",
            storageType = "GOOGLE_DRIVE",
            driveFileId = "9ZxCvBnMasDfGhJkLqWeRtYuIoP",
            driveOwnerEmail = "uploader@gmail.com",
            fileSizeBytes = 1_572_864L,
            publishImmediately = true
        )
        assertEquals(PublicationStatus.PUBLISHED, normalizedDirect.publicationStatus)
        assertTrue(normalizedDirect.isVisible)
        assertEquals(
            "https://drive.usercontent.google.com/download?id=9ZxCvBnMasDfGhJkLqWeRtYuIoP&export=download&confirm=t",
            normalizedDirect.apkDownloadUrl
        )

        val payload = ByteArray(2048) { 0x50 }.also {
            it[0] = 0x50 // 'P'
            it[1] = 0x4B // 'K'
            it[2] = 0x03
            it[3] = 0x04
        }
        val httpServer = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/drive-util.apk") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
            val isHead = exchange.requestMethod.equals("HEAD", ignoreCase = true)
            exchange.sendResponseHeaders(200, if (isHead) -1 else payload.size.toLong())
            if (!isHead) {
                exchange.responseBody.use { it.write(payload) }
            }
            exchange.close()
        }
        httpServer.start()

        val published = try {
            val localReachableUrl = "http://127.0.0.1:${httpServer.address.port}/drive-util.apk"
            val submitResult = repo.submitAppVerified(
                name = "Drive Utility Pro",
                packageName = "com.moonask.driveutil",
                categoryId = "tools",
                shortDesc = "Hosted in uploader Google Drive",
                fullDesc = "Published across MoonAsk Store users using creator Google Drive storage",
                iconUrl = "",
                versionName = "1.0.0",
                versionCode = 10,
                sizeMb = 4.2f,
                permissions = listOf("INTERNET"),
                whatsNew = "First Google Drive release",
                apkUrl = localReachableUrl,
                sha256Checksum = validSha,
                storageProvider = "Google Drive",
                storageType = "GOOGLE_DRIVE",
                driveFileId = "9ZxCvBnMasDfGhJkLqWeRtYuIoP",
                driveOwnerEmail = "uploader@gmail.com",
                fileSizeBytes = payload.size.toLong(),
                publishImmediately = true
            )
            assertTrue("Direct Google Drive publish must succeed: ${submitResult.exceptionOrNull()?.message}", submitResult.isSuccess)
            submitResult.getOrThrow()
        } finally {
            httpServer.stop(0)
        }

        assertEquals(PublicationStatus.PUBLISHED, published.publicationStatus)
        assertTrue(published.isVisible)
        assertEquals("GOOGLE_DRIVE", published.storageType)
        assertEquals("9ZxCvBnMasDfGhJkLqWeRtYuIoP", published.driveFileId)
        assertEquals("uploader@gmail.com", published.driveOwnerEmail)

        // Another signed-in user sees the app immediately in the store catalog
        repo.logout()
        val secondUser = repo.registerUser(
            firstName = "StoreReader",
            mobileNumber = "9123450002",
            age = 23,
            email = "reader@gmail.com",
            password = "ReaderPass@1234",
            confirmPassword = "ReaderPass@1234"
        ).getOrThrow()
        assertFalse(uploader.uid == secondUser.uid)

        val visibleApps = repo.apps.value.filter {
            it.publicationStatus == PublicationStatus.PUBLISHED && it.isVisible
        }
        val foundBySecondUser = visibleApps.find { it.id == published.id }
        assertNotNull("Another user must see published Drive app in MoonAsk Store", foundBySecondUser)
        assertEquals("9ZxCvBnMasDfGhJkLqWeRtYuIoP", foundBySecondUser?.driveFileId)

        // Re-mapping Firestore schema preserves Drive fields
        val parsed = FirebaseStoreService.parseAppDocumentMap(
            docId = normalizedDirect.id,
            data = mapOf(
                "name" to normalizedDirect.name,
                "packageName" to normalizedDirect.packageName,
                "status" to "published",
                "isVisible" to true,
                "apkUrl" to normalizedDirect.apkDownloadUrl,
                "sha256" to validSha,
                "versionCode" to 1L,
                "versionName" to "1.0.0",
                "driveFileId" to "9ZxCvBnMasDfGhJkLqWeRtYuIoP",
                "driveOwnerEmail" to "uploader@gmail.com",
                "storageProvider" to "Google Drive",
                "storageType" to "GOOGLE_DRIVE"
            )
        )
        assertEquals("9ZxCvBnMasDfGhJkLqWeRtYuIoP", parsed?.driveFileId)
        assertEquals("uploader@gmail.com", parsed?.driveOwnerEmail)
        assertEquals("GOOGLE_DRIVE", parsed?.storageType)
    }

    @Test
    fun `attached foreground activity auto launches system package installer confirmation and verifies install`() {
        val controller = Robolectric.buildActivity(Activity::class.java).create().resume()
        val activity = controller.get()
        installerManager.attachForegroundActivity(activity)

        val app = StoreApp(
            id = "drive_app_install_1",
            name = "Drive Installer Demo",
            packageName = "com.moonask.driveinstall",
            developerUid = "dev_drive_1",
            developerName = "Drive Dev",
            categoryId = "tools",
            shortDescription = "Demo",
            fullDescription = "Demo",
            iconUrl = "",
            screenshots = emptyList(),
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 2.0f,
            apkDownloadUrl = "https://drive.usercontent.google.com/download?id=1AbCdEfGhIjKlMnOp&export=download&confirm=t",
            driveFileId = "1AbCdEfGhIjKlMnOp",
            driveOwnerEmail = "dev@gmail.com",
            publicationStatus = PublicationStatus.PUBLISHED,
            isVisible = true
        )
        installerManager.updateKnownApps(listOf(app))

        val confirmIntent = Intent("android.content.pm.action.CONFIRM_INSTALL")
        installerManager.onPackageInstallPendingUserAction(
            appId = app.id,
            confirmIntent = confirmIntent,
            packageName = app.packageName
        )

        val launchedIntent = shadowOf(activity).nextStartedActivity
        assertNotNull("Attached foreground Activity must launch system PackageInstaller confirmation directly", launchedIntent)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", launchedIntent.action)

        val promptingState = installerManager.getStateForApp(app.id) as? DownloadInstallState.PromptingInstaller
        assertNotNull(promptingState)
        assertTrue(promptingState!!.confirmLaunched)

        // Simulate OS completing package installation and reporting package installed
        val pkgInfo = PackageInfo().apply {
            packageName = app.packageName
            versionName = "1.0.0"
            @Suppress("DEPRECATION")
            versionCode = 1
        }
        shadowOf(context.packageManager).installPackage(pkgInfo)
        installerManager.onPackageInstallSuccess(app.id, app.packageName)

        assertEquals(DownloadInstallState.Installed, installerManager.getStateForApp(app.id))
        assertTrue(installerManager.isAppInstalled(app.packageName))

        installerManager.detachForegroundActivity(activity)
        controller.pause().destroy()
    }

    @Test
    fun `firestore and rtdb rules support verified direct publish and presence lastSeenAt`() {
        val rootDir = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "firestore.rules").exists() }
        assertNotNull("Workspace root must contain firestore.rules", rootDir)

        val fsRules = File(rootDir, "firestore.rules").readText()
        assertTrue(fsRules.contains("function isVerifiedDirectPublishApp(data)"))
        assertTrue(fsRules.contains("function isVerifiedDirectPublishRelease(appId, data)"))
        assertTrue(fsRules.contains("data.sha256.size() == 64"))

        val rtdbRules = File(rootDir, "database.rules.json").readText()
        assertTrue(rtdbRules.contains("'lastSeenAt'"))
    }
}
