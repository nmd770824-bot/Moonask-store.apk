package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.ApkDownloadService
import com.example.data.installer.ApkDownloadTaskSnapshot
import com.example.data.installer.ApkPreparationStage
import com.example.data.storage.SuperApkStorageManager
import com.example.ui.components.ApkPreparationProgressCard
import com.example.ui.components.FloatingDownloadTrackerPill
import com.example.ui.theme.MoonAskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApkDownloadServiceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var storageManager: SuperApkStorageManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        clearRobolectricFileProviderCache()
        ApkDownloadRegistry.resetForTest()
        storageManager = SuperApkStorageManager(context)
    }

    @After
    fun teardown() {
        ApkDownloadRegistry.resetForTest()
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
    fun `resolveSourceCandidates prioritizes distinct non-blank download URL and vault storage path`() {
        val candidates = ApkDownloadService.resolveSourceCandidates(
            storagePath = "apps/app_cipher/releases/1/app.apk",
            downloadUrl = "https://cdn.moonaskstore.com/apps/app_cipher/releases/1/app.apk"
        )
        assertEquals(2, candidates.size)
        assertEquals("https://cdn.moonaskstore.com/apps/app_cipher/releases/1/app.apk", candidates[0])
        assertEquals("apps/app_cipher/releases/1/app.apk", candidates[1])

        val singleCandidate = ApkDownloadService.resolveSourceCandidates(
            storagePath = "apps/app_demo/releases/2/demo.apk",
            downloadUrl = "apps/app_demo/releases/2/demo.apk"
        )
        assertEquals(listOf("apps/app_demo/releases/2/demo.apk"), singleCandidate)
    }

    @Test
    fun `registry tracks stages eta pause cancel and clearFinished cleanly`() {
        val initial = ApkDownloadTaskSnapshot(
            appId = "app_1",
            appName = "CipherVPN",
            packageName = "com.moonask.ciphervpn",
            storagePath = "apks/app_1/rel_1/ciphervpn.apk",
            stage = ApkPreparationStage.DOWNLOADING,
            progress = 0.50f,
            downloadedBytes = 5 * 1024 * 1024L,
            totalBytes = 10 * 1024 * 1024L,
            speedBytesPerSec = 1024 * 1024L,
            etaSeconds = ApkDownloadRegistry.estimateEtaSeconds(
                downloadedBytes = 5 * 1024 * 1024L,
                totalBytes = 10 * 1024 * 1024L,
                speedBytesPerSec = 1024 * 1024L
            )
        )
        ApkDownloadRegistry.upsert(initial)

        val stored = ApkDownloadRegistry.getSnapshot("app_1")
        assertNotNull(stored)
        assertEquals(50, stored?.progressPercent)
        assertEquals(5L, stored?.etaSeconds)
        assertEquals("~5s left", stored?.formattedEta())
        assertTrue(stored?.formattedTransferBytes()?.contains("5.0 MB / 10.0 MB") == true)

        assertTrue(ApkDownloadRegistry.pause("app_1"))
        assertEquals(ApkPreparationStage.PAUSED, ApkDownloadRegistry.getSnapshot("app_1")?.stage)

        // Add a second finished task and verify clearFinished keeps READY_FOR_INSTALL / PAUSED and clears COMPLETED/CANCELLED
        ApkDownloadRegistry.upsert(
            initial.copy(appId = "app_done", stage = ApkPreparationStage.COMPLETED, progress = 1f)
        )
        ApkDownloadRegistry.cancel("app_1")
        assertEquals(ApkPreparationStage.CANCELLED, ApkDownloadRegistry.getSnapshot("app_1")?.stage)

        ApkDownloadRegistry.upsert(
            initial.copy(appId = "app_ready", stage = ApkPreparationStage.READY_FOR_INSTALL, progress = 1f)
        )
        ApkDownloadRegistry.clearFinished()

        assertFalse(ApkDownloadRegistry.tasks.value.containsKey("app_done"))
        assertFalse(ApkDownloadRegistry.tasks.value.containsKey("app_1"))
        assertTrue(ApkDownloadRegistry.tasks.value.containsKey("app_ready"))
    }

    @Test
    fun `prepareApkFileForInstall validates bundled APK stages into FileProvider vault and rejects tampering`() {
        val rawApk = File(context.noBackupFilesDir, "dl_ciphervpn.apk").apply { parentFile?.mkdirs() }
        val corruptApk = File(context.cacheDir, "dl_corrupt.apk")
        var stagedPathToDelete: String? = null
        try {
            context.assets.open("companion_apks/com.moonask.ciphervpn.apk").use { input ->
                FileOutputStream(rawApk).use { output ->
                    input.copyTo(output)
                }
            }
            val expectedSha = storageManager.computeSha256(rawApk)

            val preparedResult = ApkDownloadService.prepareApkFileForInstall(
                context = context,
                storageManager = storageManager,
                rawApkFile = rawApk,
                packageName = "com.moonask.ciphervpn",
                expectedVersionCode = 0,
                expectedSha256 = expectedSha
            )
            assertTrue(
                "Expected prepareApkFileForInstall to succeed, got: ${preparedResult.exceptionOrNull()?.message}",
                preparedResult.isSuccess
            )
            val artifact = preparedResult.getOrThrow()
            stagedPathToDelete = artifact.apkFile.absolutePath
            assertEquals("com.moonask.ciphervpn", artifact.packageName)
            assertEquals(expectedSha, artifact.sha256)
            assertTrue(artifact.apkFile.exists())
            assertTrue(artifact.apkFile.absolutePath.contains("superbase_apk_vault"))
            assertEquals("content", artifact.contentUri.scheme)
            assertEquals("${context.packageName}.provider", artifact.contentUri.authority)

            // Empty-file placeholder SHA-256 must be ignored gracefully
            val emptyShaResult = ApkDownloadService.prepareApkFileForInstall(
                context = context,
                storageManager = storageManager,
                rawApkFile = rawApk,
                packageName = "com.moonask.ciphervpn",
                expectedVersionCode = 0,
                expectedSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
            )
            assertTrue(emptyShaResult.isSuccess)

            // Tampered SHA-256 must fail
            val wrongShaResult = ApkDownloadService.prepareApkFileForInstall(
                context = context,
                storageManager = storageManager,
                rawApkFile = rawApk,
                packageName = "com.moonask.ciphervpn",
                expectedVersionCode = 0,
                expectedSha256 = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
            )
            assertTrue(wrongShaResult.isFailure)
            assertTrue(
                wrongShaResult.exceptionOrNull()?.message?.contains("checksum mismatch", ignoreCase = true) == true
            )

            // Non-APK payload must fail
            corruptApk.writeText("<html>502 Bad Gateway</html>".repeat(60))
            val corruptResult = ApkDownloadService.prepareApkFileForInstall(
                context = context,
                storageManager = storageManager,
                rawApkFile = corruptApk,
                packageName = "com.moonask.ciphervpn",
                expectedVersionCode = 0,
                expectedSha256 = ""
            )
            assertTrue(corruptResult.isFailure)
        } finally {
            rawApk.delete()
            corruptApk.delete()
            stagedPathToDelete?.let { File(it).delete() }
        }
    }

    @Test
    fun `progress card displays live Vault telemetry and handles pause resume cancel install retry`() {
        var paused = false
        var resumed = false
        var cancelled = false
        var installed = false
        var retried = false

        val downloadingSnap = ApkDownloadTaskSnapshot(
            appId = "app_ui_1",
            appName = "CipherVPN",
            packageName = "com.moonask.ciphervpn",
            storagePath = "apks/app_ui_1/rel_1/ciphervpn_v2.apk",
            stage = ApkPreparationStage.DOWNLOADING,
            progress = 0.64f,
            downloadedBytes = 6_400_000L,
            totalBytes = 10_000_000L,
            speedBytesPerSec = 1_200_000L,
            etaSeconds = 3L,
            networkType = "Wi-Fi",
            statusDetail = "Downloading • 1.2 MB/s"
        )

        var currentSnap = downloadingSnap
        val snapState = androidx.compose.runtime.mutableStateOf(currentSnap)

        composeRule.setContent {
            MoonAskTheme(darkTheme = false) {
                ApkPreparationProgressCard(
                    snapshot = snapState.value,
                    onPause = { paused = true },
                    onResume = { resumed = true },
                    onCancel = { cancelled = true },
                    onRetry = { retried = true },
                    onInstallPrepared = { installed = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("apk_preparation_progress_card_app_ui_1").assertIsDisplayed()
        composeRule.onNodeWithTag("apk_tracker_percent_badge").assertTextContains("64%")
        composeRule.onNodeWithText("Vault: ciphervpn_v2.apk").assertIsDisplayed()
        composeRule.onNodeWithTag("apk_tracker_pause_button").performClick()
        assertTrue(paused)
        composeRule.onNodeWithTag("apk_tracker_cancel_button").performClick()
        assertTrue(cancelled)

        // Transition to PAUSED
        currentSnap = downloadingSnap.copy(stage = ApkPreparationStage.PAUSED, statusDetail = "Download paused at 64%")
        snapState.value = currentSnap
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("apk_tracker_resume_button").assertIsDisplayed().performClick()
        assertTrue(resumed)

        // Transition to READY_FOR_INSTALL
        currentSnap = downloadingSnap.copy(
            stage = ApkPreparationStage.READY_FOR_INSTALL,
            progress = 1f,
            sha256Verified = true,
            statusDetail = "APK verified & staged — ready for Android installer"
        )
        snapState.value = currentSnap
        composeRule.waitForIdle()
        composeRule.onNodeWithText("SHA-256 Verified").assertIsDisplayed()
        composeRule.onNodeWithTag("apk_tracker_install_prepared_button").assertIsDisplayed().performClick()
        assertTrue(installed)

        // Transition to FAILED with Retry
        currentSnap = downloadingSnap.copy(
            stage = ApkPreparationStage.FAILED,
            errorMessage = "Network dropped while streaming Cloud Vault APK.",
            canRetry = true
        )
        snapState.value = currentSnap
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("apk_tracker_retry_button").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun `floating download tracker pill opens queue and triggers install prepared callback`() {
        var queueOpened = false
        var installClicked = false

        val tasks = listOf(
            ApkDownloadTaskSnapshot(
                appId = "app_ready_pill",
                appName = "Apex Notes",
                packageName = "com.moonask.apexnotes",
                stage = ApkPreparationStage.READY_FOR_INSTALL,
                progress = 1f,
                sha256Verified = true
            ),
            ApkDownloadTaskSnapshot(
                appId = "app_paused_pill",
                appName = "Skyline Weather",
                packageName = "com.moonask.skylineweather",
                stage = ApkPreparationStage.PAUSED,
                progress = 0.35f
            )
        )

        composeRule.setContent {
            MoonAskTheme(darkTheme = false) {
                FloatingDownloadTrackerPill(
                    tasks = tasks,
                    onOpenQueue = { queueOpened = true },
                    onPauseResume = {},
                    onInstallPrepared = { installClicked = true },
                    onCancel = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_download_tracker_pill").assertIsDisplayed()
        composeRule.onNodeWithText("+1 more").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_tracker_install_button").performClick()
        assertTrue(installClicked)
        composeRule.onNodeWithTag("floating_download_tracker_pill").performClick()
        assertTrue(queueOpened)
    }
}
