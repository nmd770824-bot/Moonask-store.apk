package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.auth.OtpChallengeTracker
import com.example.data.model.PublicationStatus
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import com.example.data.storage.StoreLocalPersistenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class AuthSecurityAndAdminTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        // Clear any leftover encrypted session/rate limits between tests
        AuthSecurityManager.clearEncryptedSession(context)
        File(context.filesDir, "moonask_auth_rate_limits.json").delete()
        File(context.filesDir, "moonask_sa_cred.enc").delete()
        File(context.filesDir, "moonask_store_users.json").delete()
    }

    @Test
    fun `pbkdf2 password hashing uses unique salts and verifies accurately`() {
        val raw = "StrongPass@2026"
        val hash1 = AuthSecurityManager.hashPassword(raw)
        val hash2 = AuthSecurityManager.hashPassword(raw)

        assertTrue(AuthSecurityManager.isHashedPassword(hash1))
        assertTrue(AuthSecurityManager.isHashedPassword(hash2))
        assertNotEquals("Salted hashes for same password must differ", hash1, hash2)
        assertFalse(hash1.contains(raw))

        assertTrue(AuthSecurityManager.verifyPassword(raw, hash1))
        assertTrue(AuthSecurityManager.verifyPassword(raw, hash2))
        assertFalse(AuthSecurityManager.verifyPassword("WrongPass@2026", hash1))
        assertFalse(AuthSecurityManager.verifyPassword("", hash1))
    }

    @Test
    fun `email phone normalization and password complexity rules validate strictly`() {
        assertTrue(AuthSecurityManager.isValidEmail("developer@moonask.store"))
        assertFalse(AuthSecurityManager.isValidEmail("bad-email"))
        assertFalse(AuthSecurityManager.isValidEmail("@domain.com"))

        assertEquals("+919876543210", AuthSecurityManager.normalizePhoneToE164("+91", "9876543210"))
        assertEquals("+14155552671", AuthSecurityManager.normalizePhoneToE164("+91", "+14155552671"))
        assertNull(AuthSecurityManager.normalizePhoneToE164("+91", "12345"))

        assertTrue(AuthSecurityManager.phonesMatch("+91 9876543210", "9876543210"))
        assertFalse(AuthSecurityManager.phonesMatch("9876543210", "9876543219"))

        assertNotNull(AuthSecurityManager.validateRegistrationPassword("short"))
        assertNotNull(AuthSecurityManager.validateRegistrationPassword("onlyletters"))
        assertNotNull(AuthSecurityManager.validateRegistrationPassword("12345678"))
        assertNotNull(AuthSecurityManager.validateRegistrationPassword("aaaaaaaa1"))
        assertNull(AuthSecurityManager.validateRegistrationPassword("ValidPass@99"))
    }

    @Test
    fun `brute force rate limiter locks out after 5 failed attempts and resets on clear`() {
        val key = "login:victim@moonask.store"
        val start = 1_700_000_000_000L

        for (attempt in 1..4) {
            val (remaining, lockSec) = AuthSecurityManager.recordFailedAttempt(context, key, nowMs = start + attempt * 1000L)
            assertEquals(5 - attempt, remaining)
            assertEquals(0L, lockSec)
        }

        // 5th failure triggers 5-minute lockout
        val (rem5, lock5) = AuthSecurityManager.recordFailedAttempt(context, key, nowMs = start + 5000L)
        assertEquals(0, rem5)
        assertTrue(lock5 >= 295L)

        val checked = AuthSecurityManager.checkLockoutSeconds(context, key, nowMs = start + 10_000L)
        assertTrue(checked > 0L)

        // After 5+ minutes, lockout expires cleanly
        val expiredCheck = AuthSecurityManager.checkLockoutSeconds(context, key, nowMs = start + 310_000L)
        assertEquals(0L, expiredCheck)

        // Clear removes record immediately
        AuthSecurityManager.recordFailedAttempt(context, key, nowMs = start + 400_000L)
        AuthSecurityManager.clearFailedAttempts(context, key)
        assertEquals(0L, AuthSecurityManager.checkLockoutSeconds(context, key, nowMs = start + 401_000L))
    }

    @Test
    fun `encrypted session persistence enforces expiry and rejects tampered session envelopes`() {
        val user = UserAccount(
            uid = "u_enc_1",
            firstName = "Amina",
            username = "amina_dev",
            email = "amina@moonask.store",
            displayName = "Amina",
            role = UserRole.DEVELOPER,
            authProvider = "EMAIL",
            isEmailVerified = true
        )
        val now = 1_700_000_000_000L
        val meta = AuthSecurityManager.saveEncryptedSession(context, user, superAdminVerified = false, nowMs = now)
        assertNotNull(meta)

        val loaded = AuthSecurityManager.loadEncryptedSession(context, nowMs = now + 60_000L)
        assertNotNull(loaded)
        assertEquals("amina@moonask.store", loaded?.user?.email)
        assertEquals(UserRole.DEVELOPER, loaded?.user?.role)
        assertFalse(loaded?.metadata?.superAdminVerified == true)

        // Tamper with session file -> must fail integrity check & clear session
        val sessionFile = File(context.filesDir, "moonask_secure_session.enc")
        assertTrue(sessionFile.exists())
        sessionFile.writeText(sessionFile.readText().replace("A", "B"))
        assertNull(AuthSecurityManager.loadEncryptedSession(context, nowMs = now + 61_000L))
        assertFalse(sessionFile.exists())

        // Expired session -> must return null
        AuthSecurityManager.saveEncryptedSession(context, user, superAdminVerified = false, nowMs = now)
        val expired = AuthSecurityManager.loadEncryptedSession(
            context,
            nowMs = now + AuthSecurityManager.STANDARD_SESSION_TTL_MS + 10_000L
        )
        assertNull(expired)
    }

    @Test
    fun `otp challenge tracker enforces 60s resend cooldown 5m expiry and 5 wrong attempt lockout`() {
        val tracker = OtpChallengeTracker()
        val t0 = 1_700_000_000_000L
        tracker.startChallenge(phoneE164 = "+919876543210", verificationId = "vid_123", nowMs = t0)

        assertTrue(tracker.remainingResendCooldownSeconds(t0 + 10_000L) in 49L..50L)
        assertEquals(0L, tracker.remainingResendCooldownSeconds(t0 + 61_000L))

        assertTrue(tracker.validateOtpSubmission("12345", t0 + 5_000L).isFailure)
        assertTrue(tracker.validateOtpSubmission("123456", t0 + 5_000L).isSuccess)

        // 5 failed attempts locks challenge
        for (i in 1..5) {
            tracker.recordFailedVerificationAttempt()
        }
        assertTrue(tracker.validateOtpSubmission("123456", t0 + 15_000L).isFailure)

        // New challenge past 5m TTL is expired
        tracker.startChallenge(phoneE164 = "+919876543210", verificationId = "vid_456", nowMs = t0)
        assertTrue(tracker.validateOtpSubmission("123456", t0 + 305_000L).isFailure)
    }

    @Test
    fun `email registration login profile update password change mobile link and delete own account work securely`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        // Unregistered login must fail (no auto-creation bypass!)
        assertTrue(repo.loginWithEmail("unknown@moonask.store", "StrongPass@123").isFailure)

        // Self-registering as Super Admin email must be rejected
        assertTrue(
            repo.registerUser(
                firstName = "Attacker",
                mobileNumber = "9999999999",
                age = 25,
                email = StoreRepository.SUPER_ADMIN_EMAIL,
                password = "StrongPass@123",
                confirmPassword = "StrongPass@123"
            ).isFailure
        )

        // Register regular user
        val regRes = repo.registerUser(
            firstName = "Zaid",
            mobileNumber = "9876543210",
            age = 21,
            email = "zaid@moonask.store",
            password = "StrongPass@123",
            confirmPassword = "StrongPass@123",
            username = "zaid_apps"
        )
        assertTrue(regRes.isSuccess)
        val registered = regRes.getOrThrow()
        assertEquals("", registered.password)
        assertTrue(AuthSecurityManager.isHashedPassword(registered.passwordHash))

        // Duplicate registration must fail
        assertTrue(
            repo.registerUser(
                firstName = "Zaid2",
                mobileNumber = "9876543210",
                age = 22,
                email = "zaid@moonask.store",
                password = "StrongPass@123",
                confirmPassword = "StrongPass@123"
            ).isFailure
        )

        // Update profile
        val profRes = repo.updateAccountProfile("Zaid Khan", "zaid_official", 22)
        assertTrue(profRes.isSuccess)
        assertEquals("zaid_official", repo.currentUser.value?.displayName)

        // Link verified mobile
        val linkRes = repo.linkVerifiedMobileNumber("+919876511111")
        assertTrue(linkRes.isSuccess)
        assertTrue(repo.currentUser.value?.isPhoneVerified == true)
        assertEquals("+919876511111", repo.currentUser.value?.mobileNumber)

        // Change password rejects wrong current password, accepts valid change
        assertTrue(repo.changeAccountPassword("WrongCurr@1", "NewPass@999", "NewPass@999").isFailure)
        assertTrue(repo.changeAccountPassword("StrongPass@123", "NewPass@999", "NewPass@999").isSuccess)

        // Verify new password works on re-login
        repo.logout()
        assertTrue(repo.loginWithEmail("zaid@moonask.store", "StrongPass@123").isFailure)
        assertTrue(repo.loginWithEmail("zaid@moonask.store", "NewPass@999").isSuccess)

        // Delete own account requires valid password and logs user out
        assertTrue(repo.deleteOwnAccount("WrongCurr@1").isFailure)
        assertTrue(repo.deleteOwnAccount("NewPass@999").isSuccess)
        assertNull(repo.currentUser.value)
        assertTrue(repo.loginWithEmail("zaid@moonask.store", "NewPass@999").isFailure)
    }

    @Test
    fun `only verified primary super admin can approve apps manage roles and change settings`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        // Regular user signs up and submits an app
        val dev = repo.registerUser(
            firstName = "Dev",
            mobileNumber = "9123456789",
            age = 23,
            email = "dev@moonask.store",
            password = "DevPass@123",
            confirmPassword = "DevPass@123"
        ).getOrThrow()

        val app = repo.submitApp(
            name = "Secure Notes",
            packageName = "com.moonask.notes",
            categoryId = "productivity",
            shortDesc = "Notes app",
            fullDesc = "Full notes",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 4.2f,
            permissions = emptyList(),
            whatsNew = "Init",
            apkUrl = ""
        )

        // Regular user / Developer / Google non-admin CANNOT access admin console or perform admin actions
        assertFalse(repo.isVerifiedSuperAdminActive())
        assertTrue(repo.approveAndPublishApp(app.id).isFailure)
        assertTrue(repo.setAdminSpecialPasscode("1111").isFailure)
        assertTrue(repo.updateUserRole(dev.uid, UserRole.DEVELOPER).isFailure)
        assertTrue(repo.publishStoreSelfUpdate("2.0", 2, "", "Hack").isFailure)
        assertEquals(PublicationStatus.PENDING_REVIEW, repo.apps.value.find { it.id == app.id }?.publicationStatus)

        // Google sign-in even with uddinsknijam102@gmail.com alone does NOT unlock admin console without password
        repo.loginWithGoogle("SK Nijam", StoreRepository.SUPER_ADMIN_EMAIL)
        assertFalse(repo.isVerifiedSuperAdminActive())
        assertTrue(repo.approveAndPublishApp(app.id).isFailure)

        // Unverified / wrong claims cannot escalate to Super Admin
        assertTrue(
            repo.authorizeVerifiedAdminForTesting(
                uid = "sa_no_claim",
                email = StoreRepository.SUPER_ADMIN_EMAIL,
                claims = mapOf("admin" to false, "role" to "USER", "email_verified" to true)
            ).isFailure
        )
        assertFalse(repo.isVerifiedSuperAdminActive())

        // Verified server custom claims unlock Super Admin Dashboard
        val saRes = repo.authorizeVerifiedAdminForTesting()
        assertTrue(saRes.isSuccess)
        assertTrue(repo.isVerifiedSuperAdminActive())
        assertTrue(repo.canAccessAdminConsole())

        // Verified Super Admin can approve app, toggle USER <-> DEVELOPER role, and verify developer profile
        assertTrue(repo.approveAndPublishApp(app.id).isSuccess)
        assertEquals(PublicationStatus.PUBLISHED, repo.apps.value.find { it.id == app.id }?.publicationStatus)

        assertTrue(repo.updateUserRole(dev.uid, UserRole.DEVELOPER).isSuccess)
        assertEquals(UserRole.DEVELOPER, repo.registeredUsers.value.find { it.uid == dev.uid }?.role)
        assertTrue(repo.verifyDeveloperProfile(dev.uid, true).isSuccess)
        assertTrue(repo.developerProfiles.value.any { it.userId == dev.uid && it.isVerified })

        // Even verified Super Admin cannot delete own account or escalate another user to SUPER_ADMIN
        assertTrue(repo.updateUserRole(dev.uid, UserRole.SUPER_ADMIN).isFailure)
        assertTrue(repo.deleteOwnAccount().isFailure)
    }

    @Test
    fun `mobile otp supports new account registration metadata preserves existing profile and resets cleanly`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        com.example.data.auth.PhoneAuthManager.challengeTracker.startChallenge(
            phoneE164 = "+919876543210",
            verificationId = "vid_reset_test"
        )
        assertNotNull(com.example.data.auth.PhoneAuthManager.challengeTracker.getCurrent())
        com.example.data.auth.PhoneAuthManager.resetSession()
        assertNull(com.example.data.auth.PhoneAuthManager.challengeTracker.getCurrent())

        // 1. Register new user via Mobile OTP with First Name, Username & Age
        val regRes = kotlinx.coroutines.runBlocking {
            repo.completePhoneOtpAuthentication(
                uid = "phone_uid_101",
                phoneE164 = "+919876543210",
                firstName = "Aarav",
                username = "aarav_dev",
                age = 24
            )
        }
        assertTrue(regRes.isSuccess)
        val created = regRes.getOrThrow()
        assertEquals("Aarav", created.firstName)
        assertEquals("aarav_dev", created.username)
        assertEquals(24, created.age)
        assertEquals("+919876543210", created.mobileNumber)
        assertTrue(created.isPhoneVerified)
        assertEquals("PHONE", created.authProvider)
        assertTrue(created.email.endsWith("@moonask.store"))

        // 2. Promote to DEVELOPER and sign out
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        assertTrue(repo.updateUserRole(created.uid, UserRole.DEVELOPER).isSuccess)
        repo.logout()

        // 3. Re-sign in via Mobile OTP Sign-In mode (blank firstName/username) -> preserves existing profile & role
        val reLoginRes = kotlinx.coroutines.runBlocking {
            repo.completePhoneOtpAuthentication(
                uid = "phone_uid_101",
                phoneE164 = "+919876543210"
            )
        }
        assertTrue(reLoginRes.isSuccess)
        val restored = reLoginRes.getOrThrow()
        assertEquals("Aarav", restored.firstName)
        assertEquals("aarav_dev", restored.username)
        assertEquals(UserRole.DEVELOPER, restored.role)

        // 4. Blocked phone user must be rejected on OTP sign-in
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        repo.blockUser(created.uid)
        val blockedAttempt = kotlinx.coroutines.runBlocking {
            repo.completePhoneOtpAuthentication(
                uid = "phone_uid_101",
                phoneE164 = "+919876543210"
            )
        }
        assertTrue(blockedAttempt.isFailure)
    }

    @Test
    fun `server claims admin auth evaluation, 7 kpi metrics, post-login routing, and logout isolation work strictly`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        // 1. Guest and regular/developer accounts must not bypass admin special app flag or admin operations
        val nonAdminSpecialAttempt = repo.submitApp(
            name = "Attempted Special App",
            packageName = "com.moonask.unauthorized.special",
            categoryId = "tools",
            shortDesc = "Unauthorized special flag",
            fullDesc = "Should be stripped for non-admin callers",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 3.1f,
            permissions = emptyList(),
            whatsNew = "Init",
            apkUrl = "",
            isAdminSpecial = true,
            specialAccessPasscode = "9999"
        )
        assertFalse(nonAdminSpecialAttempt.isAdminSpecial)
        assertEquals("", nonAdminSpecialAttempt.specialAccessPasscode)
        assertFalse(repo.canAccessAdminConsole())
        assertTrue(repo.suspendApp(nonAdminSpecialAttempt.id, "Unauthorized").isFailure)
        assertTrue(repo.rejectApp(nonAdminSpecialAttempt.id, "Unauthorized").isFailure)

        // 2. Client-side loginWithEmailOrPhone rejects Super Admin email (must use backend/Google verification)
        val clientBypassAttempt = repo.loginWithEmailOrPhone(StoreRepository.SUPER_ADMIN_EMAIL, "anypass")
        assertTrue(clientBypassAttempt.isFailure)
        assertFalse(repo.isVerifiedSuperAdminActive())

        // 3. Repeated wrong-email attempts against loginWithEmailOrPhone trigger brute-force lockout
        val rogueEmail = "intruder@moonask.store"
        repeat(5) {
            assertTrue(repo.loginWithEmailOrPhone(rogueEmail, "anypass").isFailure)
        }
        val lockedResult = repo.loginWithEmailOrPhone(rogueEmail, "anypass")
        assertTrue(lockedResult.isFailure)
        assertTrue(lockedResult.exceptionOrNull()?.message?.contains("Locked out", ignoreCase = true) == true)

        // 4. Evaluate AdminAuthProvider.evaluateAdminClaimsAndDocument across valid, missing-claim, and revoked states
        val activeRec = com.example.data.auth.AdminRecord(
            id = "sa_uid_1",
            uid = "sa_uid_1",
            email = StoreRepository.SUPER_ADMIN_EMAIL,
            role = "SUPER_ADMIN",
            active = true,
            revoked = false
        )
        val okEval = com.example.data.auth.AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("admin" to true, "role" to "SUPER_ADMIN"),
            emailVerified = true,
            record = activeRec,
            expectedUid = "sa_uid_1",
            expectedEmail = StoreRepository.SUPER_ADMIN_EMAIL
        )
        assertTrue(okEval is com.example.data.auth.AdminAuthState.Authorized)

        val missingClaimEval = com.example.data.auth.AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("role" to "USER"),
            emailVerified = true,
            record = activeRec,
            expectedUid = "sa_uid_1",
            expectedEmail = StoreRepository.SUPER_ADMIN_EMAIL
        )
        assertTrue(missingClaimEval is com.example.data.auth.AdminAuthState.Unauthorized)
        assertTrue((missingClaimEval as com.example.data.auth.AdminAuthState.Unauthorized).isAccessDenied)

        val revokedEval = com.example.data.auth.AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("admin" to true, "role" to "SUPER_ADMIN"),
            emailVerified = true,
            record = activeRec.copy(revoked = true),
            expectedUid = "sa_uid_1",
            expectedEmail = StoreRepository.SUPER_ADMIN_EMAIL
        )
        assertTrue(revokedEval is com.example.data.auth.AdminAuthState.Unauthorized)
        assertTrue((revokedEval as com.example.data.auth.AdminAuthState.Unauthorized).isAccessDenied)

        // 5. Post-login routing differentiates USER, DEVELOPER, and verified SUPER_ADMIN strictly
        val regularUser = repo.registerUser("Riya", "9800011122", 21, "riya@moonask.store", "StrongPass@123", "StrongPass@123").getOrThrow()
        assertEquals(StoreRepository.PostLoginDestination.HOME, repo.resolvePostLoginDestination(regularUser, isAdminVerified = false))

        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        assertEquals(StoreRepository.PostLoginDestination.ADMIN_CONSOLE, repo.resolvePostLoginDestination())
        assertTrue(repo.updateUserRole(regularUser.uid, UserRole.DEVELOPER).isSuccess)
        val devUser = repo.registeredUsers.value.first { it.uid == regularUser.uid }
        assertEquals(StoreRepository.PostLoginDestination.DEVELOPER_PORTAL, repo.resolvePostLoginDestination(devUser, isAdminVerified = false))

        // 6. Verify 7 AdminDashboardMetrics KPIs and Reject/Unpublish transitions
        val secondApp = repo.submitApp(
            name = "Rejected Demo",
            packageName = "com.moonask.rejected",
            categoryId = "tools",
            shortDesc = "Short",
            fullDesc = "Full",
            iconUrl = "",
            versionName = "1.0",
            versionCode = 1,
            sizeMb = 2.0f,
            permissions = emptyList(),
            whatsNew = "Init",
            apkUrl = ""
        )
        assertTrue(repo.approveAndPublishApp(nonAdminSpecialAttempt.id).isSuccess)
        assertTrue(repo.rejectApp(secondApp.id, "Policy mismatch").isSuccess)
        repo.recordAppDownload(nonAdminSpecialAttempt.id)
        repo.recordAppInstallation(repo.apps.value.first { it.id == nonAdminSpecialAttempt.id }, trackAnalytics = true)
        val kpis = repo.computeAdminDashboardMetrics()
        assertEquals(2, kpis.totalUploadedApks)
        assertEquals(1, kpis.publishedApps)
        assertEquals(1, kpis.rejectedApps)
        assertEquals(0, kpis.pendingApprovals)
        assertEquals(1, kpis.totalDevelopers)
        assertTrue(kpis.totalUsers >= 2)
        assertTrue(kpis.totalDownloads >= 1L)

        // 7. Logout clears all admin privileges immediately
        repo.logout()
        assertFalse(repo.isVerifiedSuperAdminActive())
        assertFalse(repo.canAccessAdminConsole())
        assertNull(repo.authorizedAdminUid.value)
        assertTrue(repo.approveAndPublishApp(nonAdminSpecialAttempt.id).isFailure)
    }
}
