package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.ApkDownloadService
import com.example.data.installer.PackageInstallerManager
import com.example.data.local.room.ConnectivityMonitor
import com.example.data.local.room.MoonAskRoomDatabase
import com.example.data.local.room.OfflineStoreCacheRepository
import com.example.data.model.DownloadRecord
import com.example.data.model.InstallationRecord
import com.example.data.repository.StoreRepository
import com.example.data.security.ApkSignatureVerificationResult
import com.example.data.security.ApkSignatureVerifier
import com.example.data.storage.SuperApkStorageManager
import com.example.ui.screens.MyAppsScreen
import com.example.ui.theme.MoonAskTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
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
class ApkSignatureSecurityAndRoomCacheTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var storageManager: SuperApkStorageManager
    private lateinit var verifier: ApkSignatureVerifier
    private lateinit var inMemoryDb: MoonAskRoomDatabase

    private class FakeConnectivityMonitor(initialOnline: Boolean) : ConnectivityMonitor {
        private val _online = MutableStateFlow(initialOnline)
        override val isOnline: StateFlow<Boolean> = _online
        override fun checkOnlineNow(): Boolean = _online.value
        override fun unregister() {}
        fun setOnline(online: Boolean) {
            _online.value = online
        }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        clearRobolectricFileProviderCache()
        ApkDownloadRegistry.resetForTest()
        storageManager = SuperApkStorageManager(context)
        verifier = ApkSignatureVerifier(context, storageManager)
        inMemoryDb = Room.inMemoryDatabaseBuilder(context, MoonAskRoomDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        ApkDownloadRegistry.resetForTest()
        clearRobolectricFileProviderCache()
        inMemoryDb.close()
    }

    private fun clearRobolectricFileProviderCache() {
        try {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        } catch (_: Throwable) {
        }
    }

    private fun copyAssetApk(targetFile: File) {
        targetFile.parentFile?.mkdirs()
        context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        }
    }

    @Test
    fun `extracts certificate fingerprint and verifies matching normalized colon and prefixed hashes`() {
        val apkFile = File(context.cacheDir, "sig_test_valid.apk")
        try {
            copyAssetApk(apkFile)
            val extracted = verifier.extractApkSigningInfo(apkFile)
            assertTrue("Expected extracted cert SHA-256", extracted.primaryCertSha256.length == 64)
            assertTrue("Expected at least one extracted cert", extracted.allCertSha256s.isNotEmpty())

            val colonFormatted = ApkSignatureVerifier.formatSha256ColonHex(extracted.primaryCertSha256)
            val prefixed = "sha256:${extracted.primaryCertSha256.uppercase()}"

            val res1 = verifier.verifyApkSignature(
                apkFile = apkFile,
                expectedReleaseCertSha256 = extracted.primaryCertSha256,
                expectedPackageName = "com.moonask.ciphervpn",
                requireExpectedHash = true
            )
            assertTrue("Lowercase 64-hex cert should verify cleanly", res1 is ApkSignatureVerificationResult.Verified)

            val res2 = verifier.verifyApkSignature(
                apkFile = apkFile,
                expectedReleaseCertSha256 = colonFormatted,
                expectedPackageName = "com.moonask.ciphervpn",
                requireExpectedHash = true
            )
            assertTrue("Uppercase colon-formatted cert should verify cleanly", res2 is ApkSignatureVerificationResult.Verified)

            val res3 = verifier.verifyApkSignature(
                apkFile = apkFile,
                expectedReleaseCertSha256 = prefixed,
                expectedPackageName = "com.moonask.ciphervpn",
                requireExpectedHash = true
            )
            assertTrue("Prefixed sha256: cert should verify cleanly", res3 is ApkSignatureVerificationResult.Verified)
        } finally {
            apkFile.delete()
        }
    }

    @Test
    fun `blocks tampered mismatched release certificate and deletes apk before installer launch`() = runBlocking {
        val tamperedApk = File(context.cacheDir, "sig_test_tampered.apk")
        copyAssetApk(tamperedApk)
        assertTrue(tamperedApk.exists())

        val mismatchedReleaseCert = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
        val result = verifier.verifyCompletedDownloadBeforeInstall(
            apkFile = tamperedApk,
            appId = "app_cipher_vpn",
            packageName = "com.moonask.ciphervpn",
            releaseId = "rel_tamper_001",
            versionCode = 1,
            cachedExpectedCertSha256 = mismatchedReleaseCert,
            requireExpectedHash = true,
            deleteOnFailure = true
        )

        assertTrue("Expected SignatureMismatch, got $result", result is ApkSignatureVerificationResult.SignatureMismatch)
        assertFalse("Tampered APK must not be allowed to install", result.isAllowedToInstall)
        assertFalse("Tampered APK must be deleted immediately on failure", tamperedApk.exists())
    }

    @Test
    fun `rejects unsigned synthetic apk and rejects mismatched cert in download preparation pipeline`() {
        val unsignedApk = File(context.cacheDir, "sig_test_unsigned.apk")
        val validApk = File(context.noBackupFilesDir, "sig_test_pipeline.apk")
        try {
            ZipOutputStream(FileOutputStream(unsignedApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(512) { 0x01 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(ByteArray(1024) { 0x02 })
                zos.closeEntry()
            }
            val unsignedRes = verifier.verifyApkSignature(
                apkFile = unsignedApk,
                expectedReleaseCertSha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                requireExpectedHash = true
            )
            assertFalse("Unsigned APK must never pass verification", unsignedRes.isAllowedToInstall)

            copyAssetApk(validApk)
            val fileSha = storageManager.computeSha256(validApk)
            val prepRes = ApkDownloadService.prepareApkFileForInstall(
                context = context,
                storageManager = storageManager,
                rawApkFile = validApk,
                packageName = "com.moonask.ciphervpn",
                expectedVersionCode = 0,
                expectedSha256 = fileSha,
                expectedSigningCertSha256 = "0000000000000000000000000000000000000000000000000000000000000000"
            )
            assertTrue("prepareApkFileForInstall must fail when signing cert mismatches", prepRes.isFailure)
            assertTrue(prepRes.exceptionOrNull() is SecurityException)
        } finally {
            unsignedApk.delete()
            validApk.delete()
        }
    }

    @Test
    fun `room cache persists downloads and installed statuses offline and defers sync until online`() = runBlocking {
        val fakeNet = FakeConnectivityMonitor(initialOnline = false)
        val offlineRepo = OfflineStoreCacheRepository(
            context = context,
            dao = inMemoryDb.storeOfflineDao(),
            connectivityMonitor = fakeNet
        )

        val dl = DownloadRecord(
            id = "dl_user1_app1_v3",
            appId = "app_1",
            releaseId = "rel_3",
            userId = "user_offline_1",
            appName = "Cipher VPN",
            packageName = "com.moonask.ciphervpn",
            versionCode = 3,
            versionName = "3.0.1",
            fileSizeBytes = 12_500_000L,
            signingCertSha256 = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
            signatureVerified = true,
            status = "COMPLETED"
        )
        val inst = InstallationRecord(
            id = "user_offline_1_com.moonask.ciphervpn",
            userId = "user_offline_1",
            appId = "app_1",
            releaseId = "rel_3",
            appName = "Cipher VPN",
            packageName = "com.moonask.ciphervpn",
            installedVersionCode = 2,
            installedVersionName = "2.0.0",
            latestStoreVersionCode = 3,
            latestStoreVersionName = "3.0.1",
            status = "UPDATE_AVAILABLE"
        )

        val savedDl = offlineRepo.recordDownloadOfflineFirst(dl)
        val savedInst = offlineRepo.recordInstallationOfflineFirst(inst)

        assertFalse(savedDl.syncPending)
        assertFalse(savedInst.syncPending)

        val cachedDownloads = offlineRepo.observeDownloadHistory("user_offline_1").first()
        val cachedInstalls = offlineRepo.observeInstalledApps("user_offline_1").first()
        val pendingCount = offlineRepo.observePendingSyncCount().first()

        assertEquals(1, cachedDownloads.size)
        assertEquals("Cipher VPN", cachedDownloads.first().appName)
        assertTrue(cachedDownloads.first().signatureVerified)
        assertEquals(1, cachedInstalls.size)
        assertEquals("UPDATE_AVAILABLE", cachedInstalls.first().status)
        assertEquals(0, pendingCount)

        // While offline, syncPendingLocalRecords skips cleanly
        val offlineSyncSummary = offlineRepo.syncPendingLocalRecords()
        assertTrue(offlineSyncSummary.skippedOffline)

        // Verify connectivity monitor toggles state cleanly for online reconnect listeners
        fakeNet.setOnline(true)
        assertTrue(offlineRepo.isNetworkOnlineNow())

        offlineRepo.clearDownloadHistoryForUser("user_offline_1")
        assertEquals(0, offlineRepo.observeDownloadHistory("user_offline_1").first().size)
    }

    @Test
    fun `my apps screen renders cached installed apps and download history instantly offline`() = runBlocking<Unit> {
        val fakeNet = FakeConnectivityMonitor(initialOnline = false)
        val offlineRepo = OfflineStoreCacheRepository(
            context = context,
            dao = inMemoryDb.storeOfflineDao(),
            connectivityMonitor = fakeNet
        )

        offlineRepo.recordInstallationOfflineFirst(
            InstallationRecord(
                id = "guest_001_com.moonask.ciphervpn",
                userId = "guest_001",
                appId = "app_cipher",
                releaseId = "rel_1",
                appName = "Cipher VPN Offline",
                packageName = "com.moonask.ciphervpn",
                installedVersionCode = 1,
                installedVersionName = "1.0.0",
                latestStoreVersionCode = 1,
                latestStoreVersionName = "1.0.0",
                signingCertSha256 = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
                status = "INSTALLED"
            )
        )
        offlineRepo.recordDownloadOfflineFirst(
            DownloadRecord(
                id = "dl_guest_001_app_cipher_v1",
                appId = "app_cipher",
                releaseId = "rel_1",
                userId = "guest_001",
                appName = "Cipher VPN Offline",
                packageName = "com.moonask.ciphervpn",
                versionCode = 1,
                versionName = "1.0.0",
                fileSizeBytes = 5_242_880L,
                signingCertSha256 = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
                signatureVerified = true,
                status = "COMPLETED"
            )
        )
        offlineRepo.recordDownloadOfflineFirst(
            DownloadRecord(
                id = "dl_guest_001_bad_v2",
                appId = "app_bad",
                releaseId = "rel_bad",
                userId = "guest_001",
                appName = "Tampered Sample",
                packageName = "com.moonask.tampered",
                versionCode = 2,
                versionName = "2.0.0",
                signatureVerified = false,
                status = "SIGNATURE_REJECTED"
            )
        )

        val repo = StoreRepository(
            context = context,
            persistence = null,
            supabase = null,
            offlineCache = offlineRepo
        )
        val installerManager = PackageInstallerManager(context)

        composeRule.setContent {
            MoonAskTheme {
                MyAppsScreen(
                    repository = repo,
                    installerManager = installerManager,
                    onBackClick = {},
                    onAppClick = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            repo.downloadHistory.value.size >= 2
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("my_apps_connectivity_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Offline Mode • Loaded from local Room cache", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("installed_app_card_com.moonask.ciphervpn").assertIsDisplayed()

        composeRule.onNodeWithTag("my_apps_tab_downloads").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("download_history_card_dl_guest_001_bad_v2"))
        composeRule.onNodeWithTag("download_rejected_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Tampered Sample", substring = true).assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("download_history_card_dl_guest_001_app_cipher_v1"))
        composeRule.onNodeWithTag("download_verified_badge", useUnmergedTree = true).assertIsDisplayed()
    }
}
