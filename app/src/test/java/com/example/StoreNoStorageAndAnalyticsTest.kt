package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.firebase.FirebaseAuthRepository
import com.example.data.model.StoreSelfUpdate
import com.example.data.repository.StoreRepository
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.runBlocking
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
class StoreNoStorageAndAnalyticsTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
        File(context.filesDir, "moonask_store_self_update.json").delete()
        context.getSharedPreferences("moonask_store_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    @Test
    fun `dismissStoreUpdatePrompt persists versionCode across repository instances`() {
        val repo1 = StoreRepository(context = context, supabase = null)
        assertEquals(0, repo1.lastDismissedStoreUpdateVersion.value)

        repo1.dismissStoreUpdatePrompt(14)
        assertEquals(14, repo1.lastDismissedStoreUpdateVersion.value)

        // Lower dismissal version does not downgrade
        repo1.dismissStoreUpdatePrompt(12)
        assertEquals(14, repo1.lastDismissedStoreUpdateVersion.value)

        // New instance restores dismissed versionCode
        val repo2 = StoreRepository(context = context, supabase = null)
        assertEquals(14, repo2.lastDismissedStoreUpdateVersion.value)
    }

    @Test
    fun `checkStoreUpdateActive never shows update banner when no verified release exists`() = runBlocking {
        val repo = StoreRepository(context = context, supabase = null)
        val result = repo.checkStoreUpdateActive(userInitiated = false)
        assertFalse(result.isUpdateAvailable)
        assertEquals("", result.apkDownloadUrl)
    }

    @Test
    fun `SuperApkStorageManager blocks Firebase Storage gs and download URLs cleanly`() = runBlocking {
        val mgr = SuperApkStorageManager(context)

        val gsProbe = mgr.checkApkUrlReachable("gs://moonask-store-sk6492.appspot.com/apps/demo.apk")
        assertFalse(gsProbe.isReachable)
        assertTrue(gsProbe.message.contains("Firebase Storage", ignoreCase = true))

        val fbStorageProbe = mgr.checkApkUrlReachable(
            "https://firebasestorage.googleapis.com/v0/b/moonask-store-sk6492.appspot.com/o/demo.apk?alt=media"
        )
        assertFalse(fbStorageProbe.isReachable)
        assertTrue(fbStorageProbe.message.contains("Firebase Storage", ignoreCase = true))

        val directVerifyRes = mgr.verifyStorageObjectExists(
            storagePath = "",
            downloadUrl = "https://firebasestorage.googleapis.com/v0/b/test/o/a.apk"
        )
        assertTrue(directVerifyRes.isFailure)
    }

    @Test
    fun `getDeveloperAnalytics returns zero installs and zero earnings without synthetic data`() {
        val repo = StoreRepository(context = context, supabase = null)
        for (range in listOf(7, 30, 90)) {
            val series = repo.getDeveloperAnalytics(range)
            assertEquals(range, series.size)
            assertTrue("Expected zero installs for range $range", series.all { it.installs == 0 })
            assertTrue("Expected zero earnings for range $range", series.all { it.earningsUsd == 0.0 })
        }
    }

    @Test
    fun `FirebaseAuthRepository mapAuthException surfaces explicit auth error codes`() {
        val unauthDomain = FirebaseAuthRepository.mapAuthException(
            RuntimeException("An error occurred (auth/unauthorized-domain).")
        )
        assertTrue(unauthDomain.contains("auth/unauthorized-domain"))

        val genericErr = FirebaseAuthRepository.mapAuthException(
            IllegalStateException("auth/operation-not-allowed: provider disabled")
        )
        assertTrue(genericErr.contains("auth/operation-not-allowed"))
    }
}
