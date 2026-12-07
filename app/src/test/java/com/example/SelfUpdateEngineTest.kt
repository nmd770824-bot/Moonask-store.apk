package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.example.data.installer.PackageInstallStatusReceiver
import com.example.data.installer.SelfUpdateServiceCoordinator
import com.example.data.model.PublicationStatus
import com.example.data.model.SelfUpdateStatus
import com.example.data.model.SelfUpdateTransferState
import com.example.data.model.StoreApp
import com.example.data.model.StoreSelfUpdate
import com.example.data.repository.StoreRepository
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.runBlocking
import androidx.core.content.FileProvider
import com.example.data.auth.AuthSecurityManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SelfUpdateEngineTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
        File(context.filesDir, "moonask_sa_cred.enc").delete()
        File(context.filesDir, "moonask_store_users.json").delete()
        clearRobolectricFileProviderCache()
        SelfUpdateServiceCoordinator.reset()
    }

    @After
    fun teardown() {
        clearRobolectricFileProviderCache()
        SelfUpdateServiceCoordinator.reset()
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
    fun `StoreSelfUpdate isUpdateAvailable only returns true for Published status with strictly higher versionCode`() {
        val nonPublishedStatuses = listOf(
            "Draft",
            "Uploading",
            "Uploaded",
            "Verified",
            "Failed",
            "Superseded",
            ""
        )
        for (status in nonPublishedStatuses) {
            val candidate = StoreSelfUpdate(
                currentVersionCode = 1,
                currentVersionName = "1.0",
                latestVersionCode = 2,
                latestVersionName = "1.1",
                apkStoragePath = "store-self-updates/2/MoonAsk_Store.apk",
                status = status
            )
            assertFalse("Status '$status' must not trigger end-user update", candidate.isUpdateAvailable)
        }

        val sameVersion = StoreSelfUpdate(
            currentVersionCode = 2,
            currentVersionName = "1.1",
            latestVersionCode = 2,
            latestVersionName = "1.1",
            apkStoragePath = "store-self-updates/2/MoonAsk_Store.apk",
            status = "Published"
        )
        assertFalse(sameVersion.isUpdateAvailable)

        val missingSource = StoreSelfUpdate(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            latestVersionCode = 2,
            latestVersionName = "1.1",
            apkStoragePath = "",
            apkDownloadUrl = "",
            status = "Published"
        )
        assertFalse(missingSource.hasVerifiedApkSource)

        val validUpdate = StoreSelfUpdate(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            latestVersionCode = 2,
            latestVersionName = "1.1",
            apkStoragePath = "store-self-updates/2/MoonAsk_Store.apk",
            status = "Published"
        )
        assertTrue(validUpdate.isUpdateAvailable && validUpdate.hasVerifiedApkSource)
        assertEquals(SelfUpdateStatus.PUBLISHED, validUpdate.statusEnum)
    }

    @Test
    fun `canonical storage path formats MoonAsk Store APK consistently`() {
        assertEquals(
            "store-self-updates/2/MoonAsk_Store.apk",
            SuperApkStorageManager.buildStoreSelfUpdatePath(2, "MoonAsk Store.apk")
        )
        assertEquals(
            "store-self-updates/3/MoonAsk_Store.apk",
            SuperApkStorageManager.buildStoreSelfUpdatePath(3)
        )
    }

    @Test
    fun `uploadVerifiedStoreSelfUpdateApk fails cleanly on invalid or unreadable APK without marking Verified`() = runBlocking {
        val storageManager = SuperApkStorageManager(context)

        val missingFile = File(context.cacheDir, "does_not_exist.apk")
        val missingRes = storageManager.uploadVerifiedStoreSelfUpdateApk(
            sourceFile = missingFile,
            minRequiredVersionCode = 1
        )
        assertEquals(SelfUpdateStatus.FAILED, missingRes.status)
        assertFalse(missingRes.isVerifiedInCloud)
        assertTrue(missingRes.errorMessage.isNotBlank())

        val htmlFakeApk = File(context.cacheDir, "fake_store.apk").apply {
            writeText("<html><body>Fake APK</body></html>".repeat(80))
        }
        try {
            val fakeRes = storageManager.uploadVerifiedStoreSelfUpdateApk(
                sourceFile = htmlFakeApk,
                minRequiredVersionCode = 1
            )
            assertEquals(SelfUpdateStatus.FAILED, fakeRes.status)
            assertFalse(fakeRes.isVerifiedInCloud)
            assertTrue(fakeRes.errorMessage.isNotBlank())
        } finally {
            htmlFakeApk.delete()
        }
    }

    @Test
    fun `publishStoreSelfUpdate enforces SuperAdmin and monotonic versionCode progression while preserving store data`() {
        val persistence = StoreLocalPersistenceManager(context)
        val existingApp = StoreApp(
            id = "preserved_app_1",
            name = "Preserved App",
            packageName = "com.moonask.preserved",
            categoryId = "tools",
            shortDescription = "Short",
            fullDescription = "Full",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "dev_1",
            publicationStatus = PublicationStatus.PUBLISHED
        )
        persistence.saveApps(listOf(existingApp))

        val repo = StoreRepository(context = context, supabase = null)
        // Non-admin caller must fail
        val nonAdminResult = repo.publishStoreSelfUpdate(
            versionName = "1.1",
            versionCode = 2,
            apkUrl = "https://example.com/v2.apk",
            releaseNotes = "Update"
        )
        assertTrue(nonAdminResult.isFailure)

        // Authenticate Super Admin via verified custom claims
        val authRes = repo.authorizeVerifiedAdminForTesting()
        assertTrue(authRes.isSuccess)
        val minReq = repo.getMinRequiredNextVersionCode()
        assertTrue(minReq >= 1)

        // Same or lower versionCode rejected
        val sameCodeResult = repo.publishStoreSelfUpdate(
            versionName = "1.0",
            versionCode = minReq,
            apkUrl = "https://example.com/v1.apk",
            releaseNotes = "Duplicate code",
            apkStoragePath = "store-self-updates/$minReq/MoonAsk_Store.apk",
            apkSha256 = "a".repeat(64)
        )
        assertTrue(sameCodeResult.isFailure)

        // Strictly increasing versionCode succeeds
        val nextCode = minReq + 1
        val okResult = repo.publishStoreSelfUpdate(
            versionName = "1.1",
            versionCode = nextCode,
            apkUrl = "https://example.com/v$nextCode.apk",
            releaseNotes = "Version 1.1 release notes",
            apkStoragePath = "store-self-updates/$nextCode/MoonAsk_Store.apk",
            apkSha256 = "b".repeat(64),
            apkFileSize = 32_768_000L,
            signingCertificateSha256 = "c".repeat(64)
        )
        assertTrue(okResult.isSuccess)
        assertEquals(nextCode, repo.storeSelfUpdate.value.latestVersionCode)
        assertEquals("store-self-updates/$nextCode/MoonAsk_Store.apk", repo.storeSelfUpdate.value.apkStoragePath)
        assertEquals("Published", repo.storeSelfUpdate.value.status)

        // Subsequent <= nextCode rejected
        val lowerAfterPublish = repo.publishStoreSelfUpdate(
            versionName = "1.1-hotfix",
            versionCode = nextCode,
            apkUrl = "https://example.com/v$nextCode.apk",
            releaseNotes = "Replay",
            apkStoragePath = "store-self-updates/$nextCode/MoonAsk_Store.apk",
            apkSha256 = "b".repeat(64)
        )
        assertTrue(lowerAfterPublish.isFailure)

        // Persisted user/app data untouched
        val reloadedApps = persistence.loadApps()
        assertTrue(reloadedApps?.any { it.id == "preserved_app_1" } == true)
    }

    @Test
    fun `local persistence preserves self-update fields and generates stable anonymous install id`() {
        val persistence = StoreLocalPersistenceManager(context)
        val id1 = persistence.getOrCreateAnonymousInstallId()
        val id2 = persistence.getOrCreateAnonymousInstallId()
        assertTrue(id1.isNotBlank())
        assertEquals(id1, id2)

        val sample = StoreSelfUpdate(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            latestVersionCode = 2,
            latestVersionName = "1.1",
            apkDownloadUrl = "https://cdn.moonaskstore.com/store-self-updates/2/MoonAsk_Store.apk",
            apkStoragePath = "store-self-updates/2/MoonAsk_Store.apk",
            apkSha256 = "d".repeat(64),
            releaseNotes = "Self-update test",
            status = "Published",
            autoUpdateEnabled = true,
            packageName = "com.moonask.store",
            apkFileName = "MoonAsk_Store.apk",
            apkFileSize = 31_210_000L,
            signingCertificateSha256 = "e".repeat(64)
        )
        persistence.saveSelfUpdate(sample)
        val loaded = persistence.loadSelfUpdate()
        assertEquals(2, loaded?.latestVersionCode)
        assertEquals("store-self-updates/2/MoonAsk_Store.apk", loaded?.apkStoragePath)
        assertEquals(31_210_000L, loaded?.apkFileSize)
        assertEquals("e".repeat(64), loaded?.signingCertificateSha256)
        assertTrue(loaded?.autoUpdateEnabled == true)
    }

    @Test
    fun `FileProvider resolves self-update APK under filesDir store_self_updates cleanly`() {
        val storageManager = SuperApkStorageManager(context)
        val selfUpdateDir = File(context.filesDir, "store_self_updates").apply { mkdirs() }
        val testApk = File(selfUpdateDir, "MoonAsk_Store_v2.apk").apply {
            writeBytes(ByteArray(2048) { 0x50 })
        }
        try {
            val contentUri = storageManager.resolveStoreSelfUpdateFileProviderUri(testApk)
            assertEquals("content", contentUri.scheme)
            assertEquals("${context.packageName}.provider", contentUri.authority)
        } finally {
            testApk.delete()
        }
    }

    @Test
    fun `SelfUpdateServiceCoordinator handles PackageInstallStatusReceiver callbacks accurately`() {
        val receiver = PackageInstallStatusReceiver()
        val pendingIntent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID)
            putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, context.packageName)
        }
        receiver.onReceive(context, pendingIntent)
        assertTrue(SelfUpdateServiceCoordinator.state.value is SelfUpdateTransferState.PendingUserAction)

        val conflictIntent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_CONFLICT)
            putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID)
            putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, context.packageName)
        }
        receiver.onReceive(context, conflictIntent)
        val errState = SelfUpdateServiceCoordinator.state.value
        assertTrue(errState is SelfUpdateTransferState.Error)
        assertTrue((errState as SelfUpdateTransferState.Error).message.contains("Signing certificate conflict", ignoreCase = true))

        val successIntent = Intent(PackageInstallStatusReceiver.ACTION_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
            putExtra(PackageInstallStatusReceiver.EXTRA_APP_ID, SelfUpdateServiceCoordinator.SELF_UPDATE_APP_ID)
            putExtra(PackageInstallStatusReceiver.EXTRA_PACKAGE_NAME, context.packageName)
        }
        receiver.onReceive(context, successIntent)
        assertTrue(SelfUpdateServiceCoordinator.state.value is SelfUpdateTransferState.UpToDate)
    }
}
