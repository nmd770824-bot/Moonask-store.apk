package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiFixAgentAndRulesTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
        File(context.filesDir, "moonask_store_users.json").delete()
        File(context.filesDir, "moonask_store_apps.json").delete()
    }

    @Test
    fun `normal user and developer cannot access AI Fix Agent operations or simulate 404`() = runBlocking {
        val repo = StoreRepository(context)
        val regRes = repo.registerUser(
            firstName = "Alex",
            mobileNumber = "9876543210",
            age = 24,
            email = "alex.normal@moonask.store",
            password = "StrongUser@2026",
            confirmPassword = "StrongUser@2026"
        )
        assertTrue(regRes.isSuccess)
        assertFalse(repo.isSuperAdminSessionVerified.value)

        // All AI Fix Agent methods reject non-admin callers
        assertTrue(repo.saveAiAgentConfig("Gemini", "gemini-2.5-flash", "AIzaFakeKey123456", false).isFailure)
        assertTrue(repo.testAiAgentKey().isFailure)
        assertTrue(repo.analyzeErrorLogsWithAi(false).isFailure)
        assertTrue(repo.executeWhitelistedAgentTool("verifyStorageObject", emptyMap()).isFailure)
        assertTrue(repo.undoAgentAction("audit_1").isFailure)
        assertTrue(repo.runAiAgentPrompt("Show banner").isFailure)
        assertNull(repo.simulateTest404Error())
    }

    @Test
    fun `verified Super Admin can log and group error_logs including simulated 404`() {
        val repo = StoreRepository(context)
        val adminRes = repo.loginWithGoogleUser(
            authedUser = UserAccount(
                uid = "sa_nijam_001",
                firstName = "Nijam",
                username = "sknijam",
                email = "uddinsknijam102@gmail.com",
                displayName = "Sk Nijam Uddin",
                role = UserRole.SUPER_ADMIN,
                authProvider = "GOOGLE",
                isEmailVerified = true
            ),
            fromVerifiedGoogleIdToken = true
        )
        assertTrue(adminRes.isSuccess)
        assertTrue(repo.isSuperAdminSessionVerified.value)

        val simulated = repo.simulateTest404Error()
        assertNotNull(simulated)
        assertEquals(404, simulated!!.httpStatus)
        assertEquals("update", simulated.type)

        repo.recordErrorLog(
            type = "download",
            message = "HTTP 404 downloading app.apk",
            httpStatus = 404,
            storagePath = "https://cdn.moonask.store/missing.apk",
            versionCode = 12
        )

        val openLogs = repo.errorLogs.value.filter { !it.resolved }
        assertTrue(openLogs.any { it.type == "update" && it.httpStatus == 404 })
        assertTrue(openLogs.any { it.type == "download" && it.httpStatus == 404 })
    }

    @Test
    fun `Google Sign-In and Phone OTP create USER role by default without escalation`() {
        val repo = StoreRepository(context)
        val googleRes = repo.loginWithGoogleUser(
            authedUser = UserAccount(
                uid = "google_user_123",
                email = "regular.google@gmail.com",
                displayName = "Regular Google",
                role = UserRole.ADMIN, // attempt escalation
                authProvider = "GOOGLE",
                isEmailVerified = true
            ),
            fromVerifiedGoogleIdToken = true
        )
        assertTrue(googleRes.isSuccess)
        assertEquals(UserRole.USER, googleRes.getOrThrow().role)
        assertFalse(repo.isSuperAdminSessionVerified.value)

        val phoneRes = repo.loginWithVerifiedPhone(
            uid = "phone_user_456",
            phoneE164 = "+919988776655",
            firstName = "Phone",
            username = "phone_user",
            age = 22
        )
        assertTrue(phoneRes.isSuccess)
        assertEquals(UserRole.USER, phoneRes.getOrThrow().role)
        assertTrue(phoneRes.getOrThrow().isPhoneVerified)
    }

    @Test
    fun `firestore and storage security rules enforce role immutability, admin_secrets lockout, and verified APK reads`() {
        val rootDir = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "firestore.rules").exists() }
        assertNotNull("Workspace root with firestore.rules must be resolvable", rootDir)

        val fsRules = File(rootDir, "firestore.rules").readText()
        assertTrue(fsRules.contains("match /admin/{document=**}"))
        assertTrue(fsRules.contains("uddinsknijam102@gmail.com"))
        assertTrue(fsRules.contains("match /users/{userId}"))
        assertTrue(fsRules.contains("affectedKeys().hasAny(["))
        assertTrue(fsRules.contains("'role'"))
        assertTrue(fsRules.contains("match /apps/{appId}"))
        assertTrue(fsRules.contains("match /releases/{releaseId}"))
        assertTrue(fsRules.contains("match /auditLogs/{logId}"))
        assertTrue(fsRules.contains("match /error_logs/{logId}"))
        assertTrue(fsRules.contains("match /agent_audit_log/{logId}"))
        assertTrue(fsRules.contains("match /admin_secrets/{docId}"))
        assertTrue(fsRules.contains("allow read, write: if false;"))

        val storageRules = File(rootDir, "storage.rules").readText()
        assertTrue(storageRules.contains("function isVerifiedSignedIn()"))
        assertTrue(storageRules.contains("match /admin/{allPaths=**}"))
        assertTrue(storageRules.contains("allow read: if isVerifiedSignedIn();"))
        assertFalse(storageRules.contains("allow read: if isSignedIn() || true;"))
    }
}
