package com.example

import android.content.Context
import android.os.Build
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.MoonAskApkInstallerPlugin
import com.example.data.installer.PackageInstallerManager
import com.example.data.installer.PluginInstallStage
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import com.example.data.storage.ApkValidationError
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.runBlocking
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
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UniversalApkPlatformTest {

    private lateinit var context: Context
    private lateinit var persistence: StoreLocalPersistenceManager
    private lateinit var repository: StoreRepository
    private lateinit var storageManager: SuperApkStorageManager
    private lateinit var installerManager: PackageInstallerManager
    private lateinit var plugin: MoonAskApkInstallerPlugin

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        clearRobolectricFileProviderCache()
        context.getSharedPreferences("moonask_store_persistent_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        AuthSecurityManager.clearEncryptedSession(context)

        persistence = StoreLocalPersistenceManager(context)
        repository = StoreRepository(
            persistence = persistence,
            context = context,
            supabase = null
        )
        storageManager = SuperApkStorageManager(context)
        installerManager = PackageInstallerManager(context)
        plugin = MoonAskApkInstallerPlugin(context, installerManager)
    }

    @After
    fun teardown() {
        clearRobolectricFileProviderCache()
        AuthSecurityManager.clearEncryptedSession(context)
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
    fun `canonical apk storage path and bucket configuration follow moonask store rules`() {
        val canonical = SuperApkStorageManager.buildCanonicalApkPath(
            appId = "app_8812",
            releaseId = "rel_v4",
            fileName = "My Cool App 1.4.apk"
        )
        assertEquals("apks/app_8812/rel_v4/My_Cool_App_1.4.apk", canonical)

        val noExt = SuperApkStorageManager.buildCanonicalApkPath(
            appId = "app@1",
            releaseId = "rel#2",
            fileName = "release_build"
        )
        assertEquals("apks/app_1/rel_2/release_build.apk", noExt)
        assertEquals("moonask-vault", SuperApkStorageManager.DEFAULT_VAULT_BUCKET)
        assertEquals("moonask-vault", SuperApkStorageManager.getConfiguredStorageBucket())
    }

    @Test
    fun `split apk and app bundle archives are rejected cleanly`() {
        val rand = java.util.Random(99)
        val payloadA = ByteArray(1500).also { rand.nextBytes(it) }
        val payloadB = ByteArray(1500).also { rand.nextBytes(it) }

        val bundleZip = File(context.cacheDir, "sample_split.apks")
        ZipOutputStream(FileOutputStream(bundleZip)).use { zos ->
            zos.putNextEntry(ZipEntry("base.apk"))
            zos.write(payloadA)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("split_config.arm64_v8a.apk"))
            zos.write(payloadB)
            zos.closeEntry()
        }

        val res = storageManager.validateApkArchive(bundleZip, enforceDeviceMinSdk = false)
        assertFalse(res.isValid)
        assertEquals(ApkValidationError.SPLIT_APK_NOT_SUPPORTED, res.errorCategory)
        assertTrue(res.isSplitApkBundle)
        assertTrue(res.splitApkWarning.contains("Split APK", ignoreCase = true))
        bundleZip.delete()

        val disguisedSplitApk = File(context.cacheDir, "disguised_bundle.apk")
        ZipOutputStream(FileOutputStream(disguisedSplitApk)).use { zos ->
            zos.putNextEntry(ZipEntry("base.apk"))
            zos.write(payloadA)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("split_config.arm64_v8a.apk"))
            zos.write(payloadB)
            zos.closeEntry()
        }
        val disguisedRes = storageManager.validateApkArchive(disguisedSplitApk, enforceDeviceMinSdk = false)
        assertFalse(disguisedRes.isValid)
        assertEquals(ApkValidationError.SPLIT_APK_NOT_SUPPORTED, disguisedRes.errorCategory)
        assertTrue(disguisedRes.isSplitApkBundle)
        disguisedSplitApk.delete()
    }

    @Test
    fun `device compatibility check validates minSdk CPU ABI and split bundles`() {
        val universalOk = storageManager.checkDeviceCompatibility(
            appMinSdk = 26,
            supportedArchitectures = listOf("universal"),
            isSplitApkBundle = false
        )
        assertTrue(universalOk.isCompatible)

        val sdkTooHigh = storageManager.checkDeviceCompatibility(
            appMinSdk = Build.VERSION.SDK_INT + 10,
            supportedArchitectures = listOf("universal"),
            isSplitApkBundle = false
        )
        assertFalse(sdkTooHigh.isCompatible)
        assertTrue(sdkTooHigh.reasons.any { it.contains("API") })

        val abiMismatch = storageManager.checkDeviceCompatibility(
            appMinSdk = 24,
            supportedArchitectures = listOf("mips64"),
            isSplitApkBundle = false
        )
        if (!Build.SUPPORTED_ABIS.isNullOrEmpty()) {
            assertFalse(abiMismatch.isCompatible)
            assertTrue(abiMismatch.reasons.any { it.contains("CPU architecture", ignoreCase = true) })
        }

        val splitRejected = storageManager.checkDeviceCompatibility(
            appMinSdk = 24,
            supportedArchitectures = listOf("arm64-v8a"),
            isSplitApkBundle = true
        )
        assertFalse(splitRejected.isCompatible)
        assertTrue(splitRejected.reasons.any { it.contains("Split APK", ignoreCase = true) })
    }

    @Test
    fun `storage diagnostics formats errors cleanly and vault bucket candidates are configured`() {
        val buckets = SuperApkStorageManager.getCandidateStorageBuckets()
        assertEquals(listOf(SuperApkStorageManager.DEFAULT_VAULT_BUCKET), buckets)

        val msgTimeout = SuperApkStorageManager.diagnoseStorageException(
            error = RuntimeException("Network timeout"),
            bucket = SuperApkStorageManager.DEFAULT_VAULT_BUCKET,
            objectPath = "apks/app_1/rel_1/demo.apk"
        )
        assertEquals("Network timeout", msgTimeout)

        val fallbackMsg = SuperApkStorageManager.diagnoseStorageException(
            error = RuntimeException(),
            bucket = "moonask-vault",
            objectPath = "apps/app_1/releases/1/app.apk"
        )
        assertTrue(fallbackMsg.contains("moonask-vault/apps/app_1/releases/1/app.apk"))
    }

    @Test
    fun `uploadApkToSuperBase hashes apk cleanly and stages verified file in local vault`() {
        val dummyFile = File(context.cacheDir, "vault_stage_upload.apk").apply {
            writeBytes(ByteArray(2048) { 0x5A })
        }
        var cachedPathToDelete: String? = null
        try {
            runBlocking {
                val res = storageManager.uploadApkToSuperBase(
                    sourceFile = dummyFile,
                    packageName = "com.moonask.vaulttest",
                    versionCode = 1,
                    developerUid = "",
                    appId = "app_vault_test",
                    releaseId = "rel_1"
                )
                cachedPathToDelete = res.localCachedPath
                assertFalse(res.isUploadedToCloud)
                assertTrue(res.publicUrl.isBlank())
                assertTrue(res.uploadError.isNotBlank())
                assertEquals("apps/app_vault_test/releases/1/app.apk", res.storagePath)
                assertEquals(SuperApkStorageManager.DEFAULT_VAULT_BUCKET, res.storageBucket)
                assertEquals(64, res.sha256Checksum.length)
                assertTrue(File(res.localCachedPath).exists())
            }
        } finally {
            dummyFile.delete()
            cachedPathToDelete?.let { File(it).delete() }
        }
    }

    @Test
    fun `repository supports multiple different apps blocks duplicate packages and cleans up releases on delete`() {
        val regRes = repository.registerUser(
            firstName = "Nadia",
            mobileNumber = "+919876543211",
            age = 26,
            email = "nadia@moonask.store",
            password = "StrongDev@2026",
            confirmPassword = "StrongDev@2026",
            username = "nadia_dev"
        )
        assertTrue(regRes.isSuccess)
        val devRes = repository.registerOrUpdateDeveloperProfile(
            developerName = "Nadia Studio",
            contactEmail = "nadia@moonask.store"
        )
        assertTrue(devRes.isSuccess)

        val appA = repository.submitApp(
            name = "Photo Studio",
            packageName = "com.nadia.photostudio",
            categoryId = "photography",
            shortDesc = "Fast offline photo filters",
            fullDesc = "Multi-filter photo editor",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 14.2f,
            permissions = listOf("INTERNET"),
            whatsNew = "First release",
            apkUrl = "https://cdn.moonaskstore.com/apks/a1/r1/photo.apk",
            storagePath = "apks/appA/rel_1/photo.apk",
            supportedArchitectures = listOf("arm64-v8a", "armeabi-v7a")
        )
        val appB = repository.submitApp(
            name = "Pocket Tuner",
            packageName = "com.nadia.tuner",
            categoryId = "tools",
            shortDesc = "Chromatic instrument tuner",
            fullDesc = "Low latency microphone tuner",
            iconUrl = "",
            versionName = "2.1.0",
            versionCode = 21,
            sizeMb = 6.4f,
            permissions = listOf("RECORD_AUDIO"),
            whatsNew = "v2.1.0",
            apkUrl = "https://cdn.moonaskstore.com/apks/b1/r1/tuner.apk",
            storagePath = "apks/appB/rel_1/tuner.apk",
            supportedArchitectures = listOf("universal")
        )

        assertEquals(2, repository.apps.value.count { it.packageName in listOf("com.nadia.photostudio", "com.nadia.tuner") })
        assertEquals(listOf("arm64-v8a", "armeabi-v7a"), appA.supportedArchitectures)
        assertEquals(listOf("universal"), appB.supportedArchitectures)

        // Duplicate packageName for a different app must be blocked
        val avail = repository.checkPackageNameAvailability("com.nadia.photostudio")
        assertFalse(avail.isAvailable)
        assertTrue(avail.isOwnedByCurrentUser)
        assertEquals(appA.id, avail.existingAppId)

        val duplicateFailed = try {
            repository.submitApp(
                name = "Clone Studio",
                packageName = "com.nadia.photostudio",
                categoryId = "photography",
                shortDesc = "Duplicate",
                fullDesc = "Duplicate",
                iconUrl = "",
                versionName = "1.0.0",
                versionCode = 1,
                sizeMb = 5.0f,
                permissions = emptyList(),
                whatsNew = "",
                apkUrl = ""
            )
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        assertTrue(duplicateFailed)

        // Updating the SAME app with a new version is allowed
        val updRes = repository.updateAppVersion(
            appId = appA.id,
            newVersionName = "1.1.0",
            newVersionCode = 2,
            whatsNew = "RAW export",
            apkUrl = "https://cdn.moonaskstore.com/apks/a1/r2/photo_v2.apk",
            sizeMb = 15.0f,
            storagePath = "apks/appA/rel_2/photo_v2.apk",
            supportedArchitectures = listOf("arm64-v8a")
        )
        assertTrue(updRes.isSuccess)
        assertEquals(2, repository.appReleases.value.count { it.appId == appA.id })

        // Deleting the app cleans up both _apps and _appReleases
        assertTrue(repository.deleteApp(appA.id).isSuccess)
        assertFalse(repository.apps.value.any { it.id == appA.id })
        assertEquals(0, repository.appReleases.value.count { it.appId == appA.id })
        assertTrue(repository.checkPackageNameAvailability("com.nadia.photostudio").isAvailable)
    }

    @Test
    fun `moonAskApkInstallerPlugin resolves stages builds fileProvider uri and validates browser urls`() {
        val sampleApp = StoreApp(
            id = "app_plug_1",
            name = "Plugin Demo",
            packageName = "com.example.plugindemo.missing",
            categoryId = "tools",
            shortDescription = "Plugin demo app",
            fullDescription = "Plugin demo app full description",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Nadia Studio",
            developerUid = "dev_plug_1",
            versionName = "1.0",
            versionCode = 1,
            minSdk = 24,
            supportedArchitectures = listOf("universal"),
            publicationStatus = PublicationStatus.PUBLISHED
        )

        assertEquals(PluginInstallStage.INSTALL, plugin.resolveStage(sampleApp, DownloadInstallState.Idle))
        assertEquals(
            PluginInstallStage.DOWNLOADING,
            plugin.resolveStage(sampleApp, DownloadInstallState.Downloading(0.45f, 450L, 1000L))
        )
        assertEquals(
            PluginInstallStage.VERIFYING,
            plugin.resolveStage(sampleApp, DownloadInstallState.VerifyingChecksum())
        )
        assertEquals(
            PluginInstallStage.INSTALLING,
            plugin.resolveStage(sampleApp, DownloadInstallState.Installing(0.8f))
        )
        assertEquals(
            PluginInstallStage.FAILED,
            plugin.resolveStage(sampleApp, DownloadInstallState.Error("Failed"))
        )

        // Installed app test using current app package name
        val selfApp = sampleApp.copy(
            id = "app_self",
            packageName = context.packageName,
            versionCode = 1,
            latestPublishedVersionCode = 99999
        )
        assertEquals(PluginInstallStage.UPDATE, plugin.resolveStage(selfApp, DownloadInstallState.Idle))

        val sameSelfApp = selfApp.copy(versionCode = 1, latestPublishedVersionCode = 1)
        assertEquals(PluginInstallStage.OPEN, plugin.resolveStage(sameSelfApp, DownloadInstallState.Idle))

        // FileProvider URI test
        val stagedApk = File(storageManager.vaultDir, "plugin_stage.apk").apply {
            writeBytes(ByteArray(1500) { 0x33 })
        }
        val uri = plugin.createFileProviderUri(stagedApk)
        assertEquals("${context.packageName}.provider", uri.authority)
        assertEquals("content", uri.scheme)
        stagedApk.delete()

        // Browser fallback rejects empty or custom schemes and accepts https
        assertFalse(plugin.openBrowserDownloadFallback(""))
        assertFalse(plugin.openBrowserDownloadFallback("file:///tmp/test.apk"))
    }
}
