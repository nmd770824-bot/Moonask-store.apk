package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AdminAuthProvider
import com.example.data.auth.AdminAuthState
import com.example.data.auth.AdminRecord
import com.example.data.auth.AuthSecurityManager
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RbacAndUserControlTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `evaluateStrictAdminRouteAccess restricts admin route exclusively to provisioned primary email with SUPER_ADMIN custom claims`() {
        val primaryEmail = "uddinsknijam102@gmail.com"
        val validRecord = AdminRecord(
            id = "primary_uid",
            uid = "primary_uid",
            email = primaryEmail,
            role = "SUPER_ADMIN",
            active = true,
            revoked = false
        )
        val validClaims = mapOf(
            "admin" to true,
            "role" to "SUPER_ADMIN"
        )

        // Valid provisioned primary admin passes
        val ok = AdminAuthProvider.evaluateStrictAdminRouteAccess(
            claims = validClaims,
            emailVerified = true,
            record = validRecord,
            expectedUid = "primary_uid",
            expectedEmail = primaryEmail
        )
        assertTrue(ok is AdminAuthState.Authorized)

        // Non-primary email fails even with admin claims
        val nonPrimary = AdminAuthProvider.evaluateStrictAdminRouteAccess(
            claims = validClaims,
            emailVerified = true,
            record = validRecord.copy(email = "nmd770824@gmail.com"),
            expectedUid = "primary_uid",
            expectedEmail = "nmd770824@gmail.com"
        )
        assertTrue(nonPrimary is AdminAuthState.Unauthorized)
        assertTrue((nonPrimary as AdminAuthState.Unauthorized).isAccessDenied)

        // Missing custom claims fails even for primary email
        val missingClaims = AdminAuthProvider.evaluateStrictAdminRouteAccess(
            claims = mapOf("role" to "USER"),
            emailVerified = true,
            record = validRecord,
            expectedUid = "primary_uid",
            expectedEmail = primaryEmail
        )
        assertTrue(missingClaims is AdminAuthState.Unauthorized)

        // Unprovisioned (null/inactive/revoked record) fails
        val unprovisioned = AdminAuthProvider.evaluateStrictAdminRouteAccess(
            claims = validClaims,
            emailVerified = true,
            record = null,
            expectedUid = "primary_uid",
            expectedEmail = primaryEmail
        )
        assertTrue(unprovisioned is AdminAuthState.Unauthorized)
    }

    @Test
    fun `verified Super Admin can force out and delete user accounts while protecting primary Super Admin`() = runBlocking {
        val repo = StoreRepository(context)
        val regRes = repo.registerUser(
            firstName = "Member",
            mobileNumber = "9876543210",
            age = 24,
            email = "member@moonask.store",
            password = "StrongUser@99",
            confirmPassword = "StrongUser@99",
            username = "Member 99"
        )
        assertTrue(regRes.isSuccess)
        val targetUser = regRes.getOrThrow()
        repo.logout()

        // Unverified caller cannot force out or delete
        assertTrue(repo.forceOutUserConfirmed(targetUser.uid).isFailure)
        assertTrue(repo.deleteUserAccount(targetUser.uid).isFailure)

        // Authorize Super Admin
        val authRes = repo.authorizeVerifiedAdminForTesting(
            uid = "sa_primary_1",
            email = AuthSecurityManager.SUPER_ADMIN_EMAIL
        )
        assertTrue(authRes.isSuccess)
        val saUser = authRes.getOrThrow()

        // Primary Super Admin cannot be forced out or deleted
        assertTrue(repo.forceOutUserConfirmed(saUser.uid).isFailure)
        assertTrue(repo.deleteUserAccount(saUser.uid).isFailure)

        // Regular user force-out succeeds & records audit action
        val forceRes = repo.forceOutUserConfirmed(targetUser.uid, "Security check")
        assertTrue(forceRes.isSuccess)
        assertTrue(repo.adminActions.value.any { it.actionType == "FORCE_LOGOUT_USER" && it.targetId == targetUser.uid })

        // Regular user deletion removes account & records audit action
        val delRes = repo.deleteUserAccount(targetUser.uid)
        assertTrue(delRes.isSuccess)
        assertFalse(repo.registeredUsers.value.any { it.uid == targetUser.uid })
        assertTrue(repo.adminActions.value.any { it.actionType == "DELETE_USER" && it.targetId == targetUser.uid })
    }

    @Test
    fun `super-admin custom claim is verified for primary email across Android evaluator, firestore rules, and Cloud Functions`() {
        val primaryEmail = "uddinsknijam102@gmail.com"
        val validRecord = AdminRecord(
            id = "primary_uid",
            uid = "primary_uid",
            email = primaryEmail,
            role = "SUPER_ADMIN",
            active = true,
            revoked = false
        )
        val superAdminClaimOnly = mapOf("super-admin" to true)
        assertTrue(AdminAuthProvider.hasVerifiedAdminClaims(superAdminClaimOnly, primaryEmail))
        val strictOk = AdminAuthProvider.evaluateStrictAdminRouteAccess(
            claims = superAdminClaimOnly,
            emailVerified = true,
            record = validRecord,
            expectedUid = "primary_uid",
            expectedEmail = primaryEmail
        )
        assertTrue(strictOk is AdminAuthState.Authorized)

        val otherEmailDenied = AdminAuthProvider.evaluateStrictAdminRouteAccess(
            claims = superAdminClaimOnly,
            emailVerified = true,
            record = validRecord.copy(email = "ordinary@gmail.com"),
            expectedUid = "primary_uid",
            expectedEmail = "ordinary@gmail.com"
        )
        assertTrue(otherEmailDenied is AdminAuthState.Unauthorized)

        val rootDir = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { java.io.File(it, "firestore.rules").exists() }!!
        val fsRules = java.io.File(rootDir, "firestore.rules").readText()
        assertTrue(fsRules.contains("request.auth.token['super-admin'] == true"))
        assertTrue(fsRules.contains("match /admin/{document=**}"))
        assertTrue(fsRules.contains("uddinsknijam102@gmail.com"))

        val fnSource = java.io.File(rootDir, "functions/index.js").readText()
        assertTrue(fnSource.contains("exports.assignSuperAdminClaimOnLogin"))
        assertTrue(fnSource.contains("\"super-admin\": true"))
        assertTrue(fnSource.contains("uddinsknijam102@gmail.com"))
    }

    @Test
    fun `unified auth methods persist Email, Google, and Phone OTP accounts with chosen authProvider`() = runBlocking {
        val persistence = com.example.data.storage.StoreLocalPersistenceManager(context)
        val repo = StoreRepository(
            context = context,
            persistence = persistence,
            supabase = null
        )

        val emailUser = repo.registerUser(
            firstName = "Amina",
            mobileNumber = "9876543211",
            age = 23,
            email = "amina.email@moonask.store",
            password = "StrongUser@2026",
            confirmPassword = "StrongUser@2026",
            username = "amina_email"
        )
        assertTrue(emailUser.isSuccess)
        assertEquals("EMAIL", emailUser.getOrThrow().authProvider)

        val googleRes = repo.finalizeGoogleSignInWithClaimsSync(
            authedUser = UserAccount(
                uid = "uid_google_unified",
                firstName = "Rahul",
                username = "rahul_google",
                email = "rahul.google@gmail.com",
                displayName = "Rahul Google",
                role = UserRole.USER,
                authProvider = "GOOGLE",
                isEmailVerified = true
            ),
            fromVerifiedGoogleIdToken = true
        )
        assertTrue(googleRes.isSuccess)
        assertEquals("GOOGLE", googleRes.getOrThrow().authProvider)
        assertEquals(UserRole.USER, googleRes.getOrThrow().role)

        val phoneRes = repo.completePhoneOtpAuthentication(
            uid = "uid_phone_unified",
            phoneE164 = "+919123456789",
            firstName = "Zoya",
            username = "zoya_phone",
            age = 25
        )
        assertTrue(phoneRes.isSuccess)
        assertEquals("PHONE", phoneRes.getOrThrow().authProvider)
        assertTrue(phoneRes.getOrThrow().isPhoneVerified)
    }
}
