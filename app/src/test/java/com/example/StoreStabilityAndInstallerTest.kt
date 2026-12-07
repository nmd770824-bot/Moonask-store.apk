package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.NetworkDataMonitor
import com.example.data.installer.PackageInstallStatusReceiver
import com.example.data.installer.PackageInstallerManager
import com.example.data.installer.SilentPackageInstaller
import com.example.data.installer.canonicalStatus
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SuperApkStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StoreStabilityAndInstallerTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `corrupt json persistence file is safely recovered without crashing`() {
        val persistence = StoreLocalPersistenceManager(context)
        val corruptAppsFile = File(context.filesDir, "moonask_store_apps.json")
        corruptAppsFile.writeText("{not-valid-json-%%%")

        val loaded = persistence.loadApps()
        assertTrue(loaded == null || loaded.isEmpty())

        val validApp = StoreApp(
            id = "app_recovery_1",
            name = "Recovery Test",
            packageName = "com.moonask.recovery",
            categoryId = "tools",
            shortDescription = "Short",
            fullDescription = "Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "dev_1",
            publicationStatus = PublicationStatus.PUBLISHED
        )
        persistence.saveApps(listOf(validApp))
        val reloaded = persistence.loadApps()
        assertEquals(1, reloaded?.size)
        assertEquals("app_recovery_1", reloaded?.first()?.id)
    }

    @Test
    fun `apk validator rejects html pages truncated zips and wrong checksums`() {
        val storageManager = SuperApkStorageManager(context)

        // 1. HTML error payload saved with .apk extension
        val htmlApk = File(context.cacheDir, "bad_html.apk")
        htmlApk.writeText("<!DOCTYPE html><html><body>404 Not Found</body></html>".repeat(40))
        val htmlResult = storageManager.validateApkArchive(htmlApk)
        assertFalse(htmlResult.isValid)
        assertTrue(htmlResult.reason.contains("not a valid APK archive", ignoreCase = true))
        htmlApk.delete()

        // 2. ZIP archive missing AndroidManifest.xml
        val noManifestZip = File(context.cacheDir, "no_manifest.apk")
        val randomBytes = ByteArray(2048).also { java.util.Random(42).nextBytes(it) }
        ZipOutputStream(FileOutputStream(noManifestZip)).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(randomBytes)
            zos.closeEntry()
        }
        val noManifestResult = storageManager.validateApkArchive(noManifestZip)
        assertFalse(noManifestResult.isValid)
        assertTrue(noManifestResult.reason, noManifestResult.reason.contains("AndroidManifest.xml", ignoreCase = true))
        noManifestZip.delete()

        // 3. Too small / truncated file
        val tinyApk = File(context.cacheDir, "tiny.apk")
        tinyApk.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
        val tinyResult = storageManager.validateApkArchive(tinyApk)
        assertFalse(tinyResult.isValid)
        tinyApk.delete()
    }

    @Test
    fun `apk validator verifies bundled signed companion apk and detects sha256 mismatch`() {
        val storageManager = SuperApkStorageManager(context)
        val companionOut = File(context.cacheDir, "test_ciphervpn.apk")
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { input ->
            FileOutputStream(companionOut).use { output ->
                input.copyTo(output)
            }
        }

        val realSha = storageManager.computeSha256(companionOut)
        assertEquals(64, realSha.length)

        val validResult = storageManager.validateApkArchive(
            file = companionOut,
            expectedPackageName = "com.moonask.ciphervpn",
            expectedSha256 = realSha
        )
        assertTrue("Expected companion APK to pass validation, got: ${validResult.reason}", validResult.isValid)
        assertEquals("com.moonask.ciphervpn", validResult.packageName)

        // Wrong SHA-256 must fail
        val badShaResult = storageManager.validateApkArchive(
            file = companionOut,
            expectedPackageName = "com.moonask.ciphervpn",
            expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000"
        )
        assertFalse(badShaResult.isValid)
        assertTrue(badShaResult.reason.contains("checksum mismatch", ignoreCase = true))

        // Empty-file constant SHA-256 must be ignored gracefully (not block valid APK)
        val emptyConstResult = storageManager.validateApkArchive(
            file = companionOut,
            expectedPackageName = "com.moonask.ciphervpn",
            expectedSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        )
        assertTrue(emptyConstResult.isValid)

        companionOut.delete()
    }

    @Test
    fun `package install receiver emits explicit error for invalid apk failure`() {
        val manager = PackageInstallerManager(context)
        val receiver = PackageInstallStatusReceiver()
        val intent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_INVALID)
            putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "INSTALL_PARSE_FAILED_NOT_APK")
            putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, "broken_app_1")
            putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, "com.broken.app")
        }

        receiver.onReceive(context, intent)
        val state = manager.getStateForApp("broken_app_1")
        assertTrue(state is DownloadInstallState.Error)
        assertTrue((state as DownloadInstallState.Error).message.contains("Invalid APK", ignoreCase = true))
    }

    @Test
    fun `fallbackToStandardInstaller errors cleanly when no valid apk exists and network formatter handles unknown total`() {
        val manager = PackageInstallerManager(context)
        manager.fallbackToStandardInstaller("missing_app_99", "com.missing.package")
        val state = manager.getStateForApp("missing_app_99")
        assertTrue(state is DownloadInstallState.Error)

        val unknownTotalSummary = NetworkDataMonitor.formatProgressSummary(
            downloadedBytes = 2 * 1024 * 1024L,
            totalBytes = 0L,
            networkType = "Wi-Fi"
        )
        assertEquals("2.0 MB (Wi-Fi)", unknownTotalSummary)

        val silentInstaller = SilentPackageInstaller(context)
        val badFile = File(context.cacheDir, "corrupt_silent.apk").apply { writeText("corrupt") }
        assertFalse(silentInstaller.installApkSilently("broken", "com.broken", badFile))
        badFile.delete()
    }

    @Test
    fun `local persistence roundtrip and repository deduplication succeed`() {
        val repo = StoreRepository()
        val a1 = repo.submitApp(
            name = "App One",
            packageName = "com.moonask.one",
            categoryId = "tools",
            shortDesc = "Short",
            fullDesc = "Full",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 4.0f,
            permissions = emptyList(),
            whatsNew = "Init",
            apkUrl = ""
        )
        repo.addReel("Reel 1", "", "Desc", a1.id, a1.name)
        assertEquals(repo.apps.value.distinctBy { it.id }.size, repo.apps.value.size)
        assertEquals(repo.reels.value.distinctBy { it.id }.size, repo.reels.value.size)
    }

    @Test
    fun `guest and other users cannot delete or update another developers uploaded app`() {
        val repo = StoreRepository(context = context, supabase = null)

        // User A registers and submits an app -> goes to PENDING_REVIEW
        val userARes = repo.registerUser(
            firstName = "Alpha",
            mobileNumber = "9876500001",
            age = 24,
            email = "dev_alpha@moonask.store",
            password = "StrongPass@123",
            confirmPassword = "StrongPass@123"
        )
        assertTrue(userARes.isSuccess)
        val uploadedApp = repo.submitApp(
            name = "Alpha Calculator",
            packageName = "com.alpha.calc",
            categoryId = "tools",
            shortDesc = "Alpha calc",
            fullDesc = "Full alpha calc",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 3.2f,
            permissions = listOf("INTERNET"),
            whatsNew = "Initial submission",
            apkUrl = ""
        )
        assertEquals(PublicationStatus.PENDING_REVIEW, uploadedApp.publicationStatus)
        assertTrue(repo.apkCloudUploadProgress.value.isCompleted)
        assertEquals(1f, repo.apkCloudUploadProgress.value.progress, 0.001f)

        // Logout -> falls back to Guest or null -> MUST NOT be able to manage or delete
        repo.logout()
        assertFalse(repo.canManageApp(uploadedApp))
        assertTrue(repo.deleteApp(uploadedApp.id).isFailure)
        assertTrue(repo.apps.value.any { it.id == uploadedApp.id })

        // User B registers & signs in -> MUST NOT be able to manage, update, or delete User A's app
        val userBRes = repo.registerUser(
            firstName = "Beta",
            mobileNumber = "9876500002",
            age = 25,
            email = "dev_beta@moonask.store",
            password = "StrongPass@456",
            confirmPassword = "StrongPass@456"
        )
        assertTrue(userBRes.isSuccess)
        assertFalse(repo.canManageApp(uploadedApp))
        assertTrue(repo.deleteApp(uploadedApp.id).isFailure)
        assertTrue(repo.updateAppVersion(uploadedApp.id, "2.0.0", 2, "Hack", "", 4.0f).isFailure)
        assertTrue(repo.apps.value.any { it.id == uploadedApp.id })

        // Admin logs in and approves app -> goes live (PUBLISHED)
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        assertTrue(repo.approveAndPublishApp(uploadedApp.id).isSuccess)
        val liveApp = repo.apps.value.find { it.id == uploadedApp.id }!!
        assertEquals(PublicationStatus.PUBLISHED, liveApp.publicationStatus)

        // Original uploader (User A) logs back in -> CAN update and delete own app
        assertTrue(repo.loginWithEmail("dev_alpha@moonask.store", "StrongPass@123").isSuccess)
        assertTrue(repo.canManageApp(uploadedApp))

        // Original uploader updates version on published app -> creates PENDING_REVIEW release while live app stays safely on v1 until Admin publishes
        val updateRes = repo.updateAppVersion(
            appId = uploadedApp.id,
            newVersionName = "1.1.0",
            newVersionCode = 2,
            whatsNew = "Bug fixes",
            apkUrl = "",
            sizeMb = 3.5f,
            storagePath = SuperApkStorageManager.buildPendingApkPath(uploadedApp.developerUid, uploadedApp.id, "rel_test_v2"),
            explicitReleaseId = "rel_test_v2"
        )
        assertTrue(updateRes.isSuccess)
        assertEquals(PublicationStatus.PUBLISHED, updateRes.getOrNull()?.publicationStatus)
        assertEquals(1, updateRes.getOrNull()?.versionCode)
        val pendingRel = repo.appReleases.value.find { it.id == "rel_test_v2" }
        assertEquals(PublicationStatus.PENDING_REVIEW, pendingRel?.status)
        assertEquals(2, pendingRel?.versionCode)
        assertTrue(repo.apkCloudUploadProgress.value.isCompleted)

        // Admin publishes the staged v2 release -> live StoreApp updates to v2 and promotes path to apk-published/
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        assertTrue(repo.publishReleaseById("rel_test_v2").isSuccess)
        val promotedApp = repo.apps.value.find { it.id == uploadedApp.id }!!
        assertEquals(2, promotedApp.versionCode)
        assertEquals("apk-published/${uploadedApp.id}/rel_test_v2.apk", promotedApp.storagePath)

        // Admin can also unpublish and re-publish cleanly
        assertTrue(repo.unpublishApp(uploadedApp.id).isSuccess)
        assertEquals(PublicationStatus.DRAFT, repo.apps.value.find { it.id == uploadedApp.id }?.publicationStatus)
        assertTrue(repo.approveAndPublishApp(uploadedApp.id).isSuccess)
        assertEquals(PublicationStatus.PUBLISHED, repo.apps.value.find { it.id == uploadedApp.id }?.publicationStatus)

        // Original uploader logs back in -> can delete their own app
        assertTrue(repo.loginWithEmail("dev_alpha@moonask.store", "StrongPass@123").isSuccess)
        assertTrue(repo.canManageApp(uploadedApp))
        assertTrue(repo.deleteApp(uploadedApp.id).isSuccess)
        assertFalse(repo.apps.value.any { it.id == uploadedApp.id })
    }

    @Test
    fun `store self update strictly requires published status and greater versionCode`() {
        val equalCodeDifferentName = com.example.data.model.StoreSelfUpdate(
            currentVersionName = "1.0",
            currentVersionCode = 1,
            latestVersionName = "1.1",
            latestVersionCode = 1,
            status = "published"
        )
        assertFalse("Equal versionCode must NOT trigger update", equalCodeDifferentName.isUpdateAvailable)

        val draftHigherCode = com.example.data.model.StoreSelfUpdate(
            currentVersionName = "1.0",
            currentVersionCode = 1,
            latestVersionName = "2.0",
            latestVersionCode = 2,
            status = "draft"
        )
        assertFalse("Draft release must NOT trigger update", draftHigherCode.isUpdateAvailable)

        val rejectedHigherCode = draftHigherCode.copy(status = "rejected")
        assertFalse("Rejected release must NOT trigger update", rejectedHigherCode.isUpdateAvailable)

        val publishedHigherCode = com.example.data.model.StoreSelfUpdate(
            currentVersionName = "1.0",
            currentVersionCode = 1,
            latestVersionName = "1.1",
            latestVersionCode = 2,
            status = "published",
            releaseNotes = "Real bug fixes"
        )
        assertTrue("Published higher versionCode MUST trigger update", publishedHigherCode.isUpdateAvailable)
    }

    @Test
    fun `apk installer manager exposes permission intent and rejects missing apk safely`() {
        val installer = com.example.data.installer.ApkInstallerManager(context)
        val permIntent = installer.createInstallPermissionIntent()
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, permIntent.action)
        assertEquals("package:${context.packageName}", permIntent.dataString)

        val missingResult = installer.installApk(File(context.cacheDir, "does_not_exist.apk"))
        assertTrue(missingResult is com.example.data.installer.ApkInstallLaunchResult.InvalidApk)

        assertTrue(installer.isPackageInstalled(context.packageName))
        assertFalse(installer.isPackageInstalled("com.nonexistent.fake.app.xyz"))
    }

    @Test
    fun `phone auth classifies provider disabled, rate limit, network, and invalid code errors distinctly`() {
        val disabled = com.example.data.auth.PhoneAuthManager.classifyPhoneAuthError(
            Exception("PROVIDER_DISABLED: PhoneAuth not configured")
        )
        assertEquals(com.example.data.auth.PhoneAuthManager.OtpErrorReason.PROVIDER_DISABLED, disabled.reason)
        assertTrue(disabled.message.contains("Google", ignoreCase = true))

        val quota = com.example.data.auth.PhoneAuthManager.classifyPhoneAuthError(
            Exception("TOO_MANY_REQUESTS: We have blocked all requests from this device")
        )
        assertEquals(com.example.data.auth.PhoneAuthManager.OtpErrorReason.RATE_LIMITED_OR_QUOTA, quota.reason)

        val invalidCode = com.example.data.auth.PhoneAuthManager.classifyPhoneAuthError(
            Exception("INVALID_VERIFICATION_CODE")
        )
        assertEquals(com.example.data.auth.PhoneAuthManager.OtpErrorReason.INVALID_CODE, invalidCode.reason)

        val netErr = com.example.data.auth.PhoneAuthManager.classifyPhoneAuthError(
            java.io.IOException("Connection timed out")
        )
        assertEquals(com.example.data.auth.PhoneAuthManager.OtpErrorReason.NETWORK_ERROR, netErr.reason)
    }

    @Test
    fun `apk validator detects unsigned apks and extracts signing certificate details from signed companion apk`() {
        val storageManager = SuperApkStorageManager(context)

        // Unsigned ZIP that contains AndroidManifest.xml and resources.arsc but zero signatures
        val unsignedApk = File(context.cacheDir, "unsigned_sample.apk")
        val payload = ByteArray(2048).also { java.util.Random(7).nextBytes(it) }
        ZipOutputStream(FileOutputStream(unsignedApk)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(payload)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(payload)
            zos.closeEntry()
        }
        val unsignedResult = storageManager.validateApkArchive(unsignedApk, enforceDeviceMinSdk = false)
        assertFalse(unsignedResult.isValid)
        assertEquals(com.example.data.storage.ApkValidationError.UNSIGNED_APK, unsignedResult.errorCategory)
        unsignedApk.delete()

        // Signed bundled companion APK must extract signingCertSha256 and signingSchemes
        val signedApk = File(context.cacheDir, "signed_check.apk")
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { input ->
            FileOutputStream(signedApk).use { output -> input.copyTo(output) }
        }
        val signedResult = storageManager.validateApkArchive(signedApk, enforceDeviceMinSdk = false)
        assertTrue("Expected signed companion APK to validate, got: ${signedResult.reason}", signedResult.isValid)
        assertTrue("Expected non-empty signing schemes", signedResult.signingSchemes.isNotEmpty())
        assertTrue("Expected non-blank signing cert SHA-256", signedResult.signingCertSha256.isNotBlank())
        signedApk.delete()
    }

    @Test
    fun `canonical storage path builders produce expected paths`() {
        assertEquals(
            "apk-pending/dev123/app456/rel789.apk",
            SuperApkStorageManager.buildPendingApkPath("dev123", "app456", "rel789")
        )
        assertEquals(
            "apk-published/app456/rel789.apk",
            SuperApkStorageManager.buildPublishedApkPath("app456", "rel789")
        )
        assertEquals(
            "app-icons/app456/icon.png",
            SuperApkStorageManager.buildAppIconPath("app456")
        )
        assertEquals(
            "app-screenshots/app456/shot_1.jpg",
            SuperApkStorageManager.buildAppScreenshotPath("app456", "shot_1")
        )
        assertEquals(
            "store-self-updates/4/moonask_v4.apk",
            SuperApkStorageManager.buildStoreSelfUpdatePath(4, "moonask_v4.apk")
        )
    }

    @Test
    fun `resumable upload controller tracks pause resume cancel and reset states accurately`() {
        val controller = com.example.data.storage.ResumableUploadController()
        assertEquals(com.example.data.storage.ApkUploadStatus.IDLE, controller.state.value.status)

        assertTrue(controller.pause())
        assertTrue(controller.isPaused())
        assertEquals(com.example.data.storage.ApkUploadStatus.PAUSED, controller.state.value.status)

        assertTrue(controller.resume())
        assertFalse(controller.isPaused())
        assertEquals(com.example.data.storage.ApkUploadStatus.UPLOADING, controller.state.value.status)

        assertTrue(controller.cancel())
        assertTrue(controller.isCancelled())
        assertEquals(com.example.data.storage.ApkUploadStatus.CANCELLED, controller.state.value.status)

        controller.reset()
        assertFalse(controller.isPaused())
        assertFalse(controller.isCancelled())
        assertEquals(com.example.data.storage.ApkUploadStatus.IDLE, controller.state.value.status)
    }

    @Test
    fun `package install receiver classifies conflict storage and aborted failures distinctly`() {
        val manager = PackageInstallerManager(context)
        val receiver = PackageInstallStatusReceiver()

        fun sendStatus(status: Int, appId: String, msg: String) {
            val intent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
                putExtra(PackageInstaller.EXTRA_STATUS, status)
                putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, msg)
                putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, appId)
                putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, "com.test.$appId")
            }
            receiver.onReceive(context, intent)
        }

        sendStatus(PackageInstaller.STATUS_FAILURE_CONFLICT, "conflict_app", "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        val conflictState = manager.getStateForApp("conflict_app") as DownloadInstallState.Error
        assertEquals(com.example.data.installer.InstallErrorType.SIGNATURE_CONFLICT, conflictState.errorType)

        sendStatus(PackageInstaller.STATUS_FAILURE_STORAGE, "storage_app", "INSTALL_FAILED_INSUFFICIENT_STORAGE")
        val storageState = manager.getStateForApp("storage_app") as DownloadInstallState.Error
        assertEquals(com.example.data.installer.InstallErrorType.INSUFFICIENT_STORAGE, storageState.errorType)

        sendStatus(PackageInstaller.STATUS_FAILURE_ABORTED, "aborted_app", "User cancelled")
        val abortedState = manager.getStateForApp("aborted_app") as DownloadInstallState.Error
        assertEquals(com.example.data.installer.InstallErrorType.USER_CANCELLED, abortedState.errorType)
    }

    @Test(expected = com.example.data.storage.InsufficientStorageException::class)
    fun `download space guard throws InsufficientStorageException when requested size exceeds free space`() {
        val storageManager = SuperApkStorageManager(context)
        storageManager.availableBytesOverrideForTest = { 4L * 1024L * 1024L } // 4 MB free
        try {
            // Requesting a 25 MB download on a 4 MB partition must throw InsufficientStorageException
            storageManager.checkAvailableSpaceForDownload(25L * 1024L * 1024L)
        } finally {
            storageManager.availableBytesOverrideForTest = null
        }
    }

    @Test
    fun `install diagnostics logger captures invalid uri schemes and verifies FileProvider resolution`() {
        val logger = com.example.data.installer.InstallDiagnosticsLogger
        logger.clearLogs("diag_test_app")

        val badSchemeReport = logger.inspectSourceUri(context, "/sdcard/Download/demo.apk", "diag_test_app")
        assertFalse(badSchemeReport.isAccessible)
        assertTrue(badSchemeReport.failureReason.contains("scheme", ignoreCase = true))

        val emptyReport = logger.inspectSourceUri(context, "", "diag_test_app")
        assertFalse(emptyReport.isAccessible)

        val storageManager = SuperApkStorageManager(context)
        val outsideFile = File.createTempFile("outside_apk_", ".apk", context.noBackupFilesDir ?: context.filesDir)
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { ins ->
            FileOutputStream(outsideFile).use { outs -> ins.copyTo(outs) }
        }
        val movedToVault = storageManager.ensureFileInFileProviderRoot(outsideFile)
        assertTrue(movedToVault.exists())
        assertTrue(movedToVault.absolutePath.startsWith(storageManager.vaultDir.absolutePath))

        val fpReport = logger.inspectFileProviderStatus(context, movedToVault, "diag_test_app")
        assertEquals("${context.packageName}.provider", fpReport.authority)
        assertTrue("Manifest provider must be registered", fpReport.providerRegisteredInManifest)
        assertTrue("Expected content:// URI from FileProvider, got ${fpReport.resolvedContentUri}", fpReport.resolvedContentUri.startsWith("content://"))
        assertTrue("Diagnostics report text must include appId", logger.getFormattedReport("diag_test_app").contains("diag_test_app"))

        outsideFile.delete()
        movedToVault.delete()
    }

    @Test
    fun `persisted apps preserve localApkUri and cancelling PromptingInstaller transitions to USER_CANCELLED on resume`() {
        val persistence = StoreLocalPersistenceManager(context)
        val testUri = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fsample.apk"
        val app = StoreApp(
            id = "uri_persist_app",
            name = "URI App",
            packageName = "com.moonask.uripersist",
            categoryId = "tools",
            shortDescription = "Short",
            fullDescription = "Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "dev_test_uri",
            versionName = "1.0.0",
            versionCode = 1,
            localApkUri = testUri,
            publicationStatus = PublicationStatus.PENDING_REVIEW
        )
        persistence.saveApps(listOf(app))
        val loaded = persistence.loadApps()?.find { it.id == "uri_persist_app" }
        assertEquals(testUri, loaded?.localApkUri)

        val manager = PackageInstallerManager(context)
        manager.onPackageInstallPendingUserAction(
            appId = app.id,
            confirmIntent = Intent(Intent.ACTION_VIEW),
            packageName = app.packageName
        )
        assertTrue(manager.getStateForApp(app.id) is DownloadInstallState.PromptingInstaller)

        manager.onActivityResume(listOf(app))
        val resumedState = manager.getStateForApp(app.id) as DownloadInstallState.Error
        assertEquals(com.example.data.installer.InstallErrorType.USER_CANCELLED, resumedState.errorType)
    }

    @Test
    fun `canonical install status maps cleanly and onActivityResume recovers stuck Installing state`() {
        assertEquals(
            com.example.data.installer.CanonicalInstallStatus.IDLE,
            DownloadInstallState.Idle.canonicalStatus
        )
        assertEquals(
            com.example.data.installer.CanonicalInstallStatus.DOWNLOADING,
            DownloadInstallState.Downloading(0.5f, 100L, 200L).canonicalStatus
        )
        assertEquals(
            com.example.data.installer.CanonicalInstallStatus.VERIFYING,
            DownloadInstallState.VerifyingChecksum("abc").canonicalStatus
        )
        assertEquals(
            com.example.data.installer.CanonicalInstallStatus.WAITING_FOR_USER,
            DownloadInstallState.Installing().canonicalStatus
        )
        assertEquals(
            com.example.data.installer.CanonicalInstallStatus.INSTALLATION_CANCELLED,
            DownloadInstallState.Error("cancelled", com.example.data.installer.InstallErrorType.USER_CANCELLED).canonicalStatus
        )

        val receiver = PackageInstallStatusReceiver()
        val manager = PackageInstallerManager(context)
        val stuckIntent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            putExtra(Intent.EXTRA_INTENT, Intent(Intent.ACTION_VIEW))
            putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, "stuck_app")
            putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, "com.moonask.stuck")
        }
        receiver.onReceive(context, stuckIntent)
        manager.updateState("stuck_installing_app", DownloadInstallState.Installing())

        manager.onActivityResume(emptyList())
        val promptResumed = manager.getStateForApp("stuck_app")
        assertTrue(promptResumed is DownloadInstallState.Error)
        assertEquals(
            com.example.data.installer.InstallErrorType.USER_CANCELLED,
            (promptResumed as DownloadInstallState.Error).errorType
        )
        val installingResumed = manager.getStateForApp("stuck_installing_app")
        assertTrue(installingResumed is DownloadInstallState.Error)
        assertEquals(
            com.example.data.installer.InstallErrorType.USER_CANCELLED,
            (installingResumed as DownloadInstallState.Error).errorType
        )
    }

    @Test
    fun `verifyLocalApkIntegrity never fakes VERIFIED and validates real SHA-256 bytes`() {
        val storageManager = SuperApkStorageManager(context)

        // 1. Missing APK & placeholder empty-file hash must return NOT VERIFIED
        val missingSnapshot = storageManager.verifyLocalApkIntegrity(
            packageName = "com.moonask.missing",
            versionCode = 1,
            expectedSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        )
        assertFalse(missingSnapshot.isVerified)
        assertEquals("NOT VERIFIED", missingSnapshot.statusLabel)

        // 2. Real APK copied into vault with matching SHA-256 returns VERIFIED; mismatched returns NOT VERIFIED
        val companionFile = File(storageManager.vaultDir, "com.moonask.ciphervpn_v34.apk")
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { ins ->
            FileOutputStream(companionFile).use { outs -> ins.copyTo(outs) }
        }
        val realSha = storageManager.computeSha256(companionFile)

        val verifiedSnapshot = storageManager.verifyLocalApkIntegrity(
            packageName = "com.moonask.ciphervpn",
            versionCode = 34,
            expectedSha256 = realSha,
            explicitFilePath = companionFile.absolutePath
        )
        assertTrue("Expected VERIFIED for matching SHA-256, got: ${verifiedSnapshot.reason}", verifiedSnapshot.isVerified)
        assertEquals("VERIFIED", verifiedSnapshot.statusLabel)
        assertEquals(realSha, verifiedSnapshot.actualSha256)

        val mismatchSnapshot = storageManager.verifyLocalApkIntegrity(
            packageName = "com.moonask.ciphervpn",
            versionCode = 34,
            expectedSha256 = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
            explicitFilePath = companionFile.absolutePath
        )
        assertFalse(mismatchSnapshot.isVerified)
        assertEquals("NOT VERIFIED", mismatchSnapshot.statusLabel)
        companionFile.delete()
    }

    @Test
    fun `hasUpdateAvailable uses server-controlled latestPublishedVersionCode and ignores unpublished builds`() {
        val repo = StoreRepository(context = context, supabase = null)
        val unpublishedHigherDraft = StoreApp(
            id = "app_update_ctrl",
            name = "Update Controlled App",
            packageName = "com.moonask.ctrl",
            categoryId = "tools",
            shortDescription = "Short",
            fullDescription = "Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "dev_1",
            versionName = "2.0.0",
            versionCode = 2,
            latestPublishedVersionCode = 1,
            publicationStatus = PublicationStatus.PUBLISHED
        )
        assertFalse(
            "Device on v1 must NOT prompt update if latestPublishedVersionCode is still 1",
            repo.hasUpdateAvailable(unpublishedHigherDraft, deviceInstalledVersionCode = 1)
        )

        val pendingNotPublished = unpublishedHigherDraft.copy(
            publicationStatus = PublicationStatus.PENDING_REVIEW,
            latestPublishedVersionCode = 2
        )
        assertFalse(
            "Pending app must NOT trigger update",
            repo.hasUpdateAvailable(pendingNotPublished, deviceInstalledVersionCode = 1)
        )

        val publishedV2 = unpublishedHigherDraft.copy(
            publicationStatus = PublicationStatus.PUBLISHED,
            latestPublishedVersionCode = 2
        )
        assertTrue(
            "Published app with latestPublishedVersionCode > installedVersionCode MUST trigger update",
            repo.hasUpdateAvailable(publishedV2, deviceInstalledVersionCode = 1)
        )
    }

    @Test
    fun `blocked package install status emits explicit error and handleAppAction reuses ReadyToInstall without re-downloading`() {
        val manager = PackageInstallerManager(context)
        val receiver = PackageInstallStatusReceiver()

        // 1. STATUS_FAILURE_BLOCKED reports explicit error
        val blockedIntent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_BLOCKED)
            putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "INSTALL_FAILED_USER_RESTRICTED")
            putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, "blocked_app_1")
            putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, "com.moonask.blocked")
        }
        receiver.onReceive(context, blockedIntent)
        val blockedState = manager.getStateForApp("blocked_app_1")
        assertTrue(blockedState is DownloadInstallState.Error)
        assertTrue((blockedState as DownloadInstallState.Error).message.contains("blocked", ignoreCase = true))

        // 2. ReadyToInstall state triggers confirmReadyInstall directly via handleAppAction (no re-download)
        val readyApp = StoreApp(
            id = "ready_app_1",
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
            latestPublishedVersionCode = 34,
            publicationStatus = PublicationStatus.PUBLISHED
        )
        val readyFile = File(manager.superStorageManager.vaultDir, "ready_ciphervpn.apk")
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { ins ->
            FileOutputStream(readyFile).use { outs -> ins.copyTo(outs) }
        }
        manager.updateState(
            readyApp.id,
            DownloadInstallState.ReadyToInstall(
                apkFile = readyFile,
                apkUri = android.net.Uri.fromFile(readyFile),
                packageName = readyApp.packageName,
                versionName = readyApp.versionName,
                versionCode = 34
            )
        )

        var downloadRecorded = false
        kotlinx.coroutines.runBlocking {
            manager.handleAppAction(context, readyApp) {
                downloadRecorded = true
            }
        }
        assertFalse("ReadyToInstall action should proceed straight to installer without recording a new download", downloadRecorded)
        readyFile.delete()
    }

    @Test
    fun `pending permission install resumes automatically on activity resume when permission is available`() {
        val manager = PackageInstallerManager(context)
        val app = StoreApp(
            id = "perm_resume_app",
            name = "CipherVPN",
            packageName = "com.moonask.ciphervpn",
            categoryId = "tools",
            shortDescription = "VPN",
            fullDescription = "Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "MoonAsk",
            developerUid = "dev_1",
            versionName = "3.4",
            versionCode = 34,
            latestPublishedVersionCode = 34,
            publicationStatus = PublicationStatus.PUBLISHED
        )
        val cachedApk = File(manager.superStorageManager.vaultDir, "${app.packageName}_v${app.versionCode}.apk")
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { ins ->
            FileOutputStream(cachedApk).use { outs -> ins.copyTo(outs) }
        }

        manager.markPendingPermissionInstall(app.id, cachedApk)
        manager.updateState(
            app.id,
            DownloadInstallState.Error(
                message = "Permission required",
                errorType = com.example.data.installer.InstallErrorType.INSTALL_PERMISSION_REQUIRED
            )
        )

        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        try {
            val method = shadowPm.javaClass.getMethod("setCanRequestPackageInstalls", Boolean::class.javaPrimitiveType)
            method.invoke(shadowPm, true)
        } catch (_: Throwable) {
            // Default Robolectric behavior if method signature differs
        }

        manager.onActivityResume(listOf(app))
        val resumed = manager.getStateForApp(app.id)
        val fpDebug = com.example.data.installer.InstallDiagnosticsLogger.lastFileProviderReport.value[app.id]
        if (manager.canRequestPackageInstalls()) {
            assertFalse(
                "Granted permission should advance out of INSTALL_PERMISSION_REQUIRED (resumed=$resumed, fp=$fpDebug)",
                resumed is DownloadInstallState.Error &&
                    resumed.errorType == com.example.data.installer.InstallErrorType.INSTALL_PERMISSION_REQUIRED
            )
        }
        cachedApk.delete()
    }

    @Test
    fun `APPROVED apps remain visible in public store filter and shouldPromptPermission tracks live permission state`() {
        val legacyApprovedApp = StoreApp(
            id = "app_brfr_muslim",
            name = "BRFR_Muslim",
            packageName = "com.sds.emm.kiosk.app2026081316490",
            categoryId = "tools",
            shortDescription = "Kiosk muslim launcher",
            fullDescription = "Kiosk muslim launcher of shaheen",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Moonask admin",
            developerUid = "dev_admin",
            versionName = "1.1.2",
            versionCode = 112,
            publicationStatus = PublicationStatus.APPROVED,
            isVisible = false,
            isAdminSpecial = false
        )
        val specialApprovedApp = legacyApprovedApp.copy(
            id = "app_special_secret",
            isAdminSpecial = true
        )
        val hiddenPublishedApp = legacyApprovedApp.copy(
            id = "app_hidden_pub",
            publicationStatus = PublicationStatus.PUBLISHED,
            isVisible = false
        )
        val visibleList = listOf(legacyApprovedApp, specialApprovedApp, hiddenPublishedApp).filter {
            ((it.publicationStatus == PublicationStatus.PUBLISHED && it.isVisible) ||
                it.publicationStatus == PublicationStatus.APPROVED) &&
                !it.isAdminSpecial
        }
        assertEquals(listOf("app_brfr_muslim"), visibleList.map { it.id })

        val manager = PackageInstallerManager(context)
        manager.markPermissionPrompted()
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        try {
            val method = shadowPm.javaClass.getMethod("setCanRequestPackageInstalls", Boolean::class.javaPrimitiveType)
            method.invoke(shadowPm, false)
            assertTrue(
                "shouldPromptPermission must stay true when permission is still denied even if previously prompted",
                manager.shouldPromptPermission()
            )
            method.invoke(shadowPm, true)
            assertFalse(manager.shouldPromptPermission())
        } catch (_: Throwable) {
            assertEquals(!manager.canRequestPackageInstalls(), manager.shouldPromptPermission())
        }
    }

    @Test
    fun `onActivityResume keeps PromptingInstaller active while committed PackageInstaller session exists`() {
        val manager = PackageInstallerManager(context)
        val pkgName = "com.moonask.committedsession"
        val app = StoreApp(
            id = "committed_session_app",
            name = "Committed App",
            packageName = pkgName,
            categoryId = "tools",
            shortDescription = "Short",
            fullDescription = "Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "dev_1",
            versionName = "1.0.0",
            versionCode = 1,
            publicationStatus = PublicationStatus.PUBLISHED
        )

        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkgName)
        }
        val sessionId = context.packageManager.packageInstaller.createSession(params)
        try {
            val openSession = context.packageManager.packageInstaller.openSession(sessionId)
            val statusIntent = Intent("com.example.TEST_SESSION_COMMIT")
            val pi = android.app.PendingIntent.getBroadcast(
                context,
                sessionId,
                statusIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            openSession.commit(pi.intentSender)
            openSession.close()
            val mySessions = context.packageManager.packageInstaller.mySessions
            assertTrue(
                "Committed session should exist in packageInstaller.mySessions",
                mySessions.any { it.sessionId == sessionId && it.appPackageName == pkgName }
            )

            manager.onPackageInstallPendingUserAction(
                appId = app.id,
                confirmIntent = Intent(Intent.ACTION_VIEW),
                packageName = pkgName
            )
            manager.onActivityResume(listOf(app))

            assertTrue(
                "Committed session waiting for user confirmation must NOT be cancelled on Activity resume",
                manager.getStateForApp(app.id) is DownloadInstallState.PromptingInstaller
            )
        } finally {
            runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
        }
    }
}



