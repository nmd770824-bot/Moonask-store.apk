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
class FirebaseIntegrationConfigTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
    }

    @Test
    fun `both super admin emails are authorized case-insensitively and ordinary emails rejected`() {
        assertTrue(AuthSecurityManager.isSuperAdminEmail("uddinsknijam102@gmail.com"))
        assertTrue(AuthSecurityManager.isSuperAdminEmail("UDDINSKNIJAM102@GMAIL.COM"))
        assertTrue(AuthSecurityManager.isSuperAdminEmail("nmd770824@gmail.com"))
        assertTrue(AuthSecurityManager.isSuperAdminEmail(" NMD770824@GMAIL.COM "))

        assertFalse(AuthSecurityManager.isSuperAdminEmail("developer@moonask.store"))
        assertFalse(AuthSecurityManager.isSuperAdminEmail(""))
        assertFalse(AuthSecurityManager.isSuperAdminEmail(null))
    }

    @Test
    fun `UserAccount isTrueSuperAdmin and AdminAuthProvider recognize both super admin accounts`() {
        val primary = UserAccount(
            uid = "sa_1",
            email = "uddinsknijam102@gmail.com",
            displayName = "SK Nijam",
            role = UserRole.SUPER_ADMIN
        )
        val secondary = UserAccount(
            uid = "sa_2",
            email = "nmd770824@gmail.com",
            displayName = "S K Nizamuddin",
            role = UserRole.SUPER_ADMIN
        )
        val unauthorizedRole = UserAccount(
            uid = "user_99",
            email = "someone@gmail.com",
            displayName = "Fake Admin",
            role = UserRole.SUPER_ADMIN
        )

        assertTrue(primary.isTrueSuperAdmin)
        assertTrue(secondary.isTrueSuperAdmin)
        assertFalse(unauthorizedRole.isTrueSuperAdmin)

        val secondaryRecord = AdminRecord(
            id = "sa_2",
            uid = "sa_2",
            email = "nmd770824@gmail.com",
            role = "SUPER_ADMIN",
            active = true,
            revoked = false
        )
        val evalSecondary = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("admin" to true, "role" to "SUPER_ADMIN", "email_verified" to true),
            emailVerified = true,
            record = secondaryRecord,
            expectedUid = "sa_2",
            expectedEmail = "nmd770824@gmail.com"
        )
        assertTrue(evalSecondary is AdminAuthState.Authorized)
        assertEquals("SUPER_ADMIN", (evalSecondary as AdminAuthState.Authorized).record.role)
    }

    @Test
    fun `StoreRepository authorizes both primary and secondary verified super admins`() {
        val repo = StoreRepository(context = context)

        val firstRes = repo.authorizeVerifiedAdminForTesting(
            uid = "uid_primary_sa",
            email = StoreRepository.SUPER_ADMIN_EMAIL
        )
        assertTrue(firstRes.isSuccess)
        assertEquals(UserRole.SUPER_ADMIN, firstRes.getOrThrow().role)
        assertTrue(repo.isVerifiedSuperAdminActive())

        val secondRes = repo.authorizeVerifiedAdminForTesting(
            uid = "uid_secondary_sa",
            email = StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL
        )
        assertTrue(secondRes.isSuccess)
        assertEquals(UserRole.SUPER_ADMIN, secondRes.getOrThrow().role)
        assertTrue(repo.isVerifiedSuperAdminActive())

        val badRes = repo.authorizeVerifiedAdminForTesting(
            uid = "uid_non_admin",
            email = "random.user@gmail.com"
        )
        assertTrue(badRes.isFailure)
    }

    @Test
    fun `core Firebase SDKs, FirebaseAI, and FirebaseAppCheck are on classpath while FirebaseStorage is excluded`() {
        val requiredFirebaseClasses = listOf(
            "com.google.firebase.FirebaseApp",
            "com.google.firebase.auth.FirebaseAuth",
            "com.google.firebase.firestore.FirebaseFirestore",
            "com.google.firebase.database.FirebaseDatabase",
            "com.google.firebase.ai.FirebaseAI",
            "com.google.firebase.appcheck.FirebaseAppCheck",
            "com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory",
            "com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory"
        )
        requiredFirebaseClasses.forEach { className ->
            assertTrue(
                "Expected Firebase class $className on classpath",
                runCatching { Class.forName(className) }.isSuccess
            )
        }
        assertTrue(
            "FirebaseStorage must remain excluded from classpath",
            runCatching { Class.forName("com.google.firebase.storage.FirebaseStorage") }.isFailure
        )
    }

    @Test
    fun `AdminAuthProvider verifyAuthorization authorizes both super admins and blocks standard users`() {
        val repo = StoreRepository(context = context)
        val provider = AdminAuthProvider(context)

        // Regular user -> denied
        val regRes = repo.registerUser(
            firstName = "Regular",
            mobileNumber = "+919876500001",
            age = 24,
            email = "regular.tester@gmail.com",
            password = "Password123!",
            confirmPassword = "Password123!",
            username = "regularuser"
        )
        assertTrue(regRes.isSuccess)
        assertEquals(UserRole.USER, regRes.getOrThrow().role)
        val deniedState = kotlinx.coroutines.runBlocking { provider.verifyAuthorization(forceServer = false) }
        assertTrue(deniedState is AdminAuthState.Unauthorized)
        assertTrue((deniedState as AdminAuthState.Unauthorized).isAccessDenied)

        // Both Super Admins -> authorized
        for (email in listOf("uddinsknijam102@gmail.com", "nmd770824@gmail.com")) {
            val authRes = repo.authorizeVerifiedAdminForTesting(
                uid = "uid_${email.substringBefore("@")}",
                email = email
            )
            assertTrue(authRes.isSuccess)
            val state = kotlinx.coroutines.runBlocking { provider.verifyAuthorization(forceServer = false) }
            assertTrue("Expected Authorized for $email", state is AdminAuthState.Authorized)
            val authorized = state as AdminAuthState.Authorized
            assertEquals(email, authorized.record.email)
            assertEquals("SUPER_ADMIN", authorized.record.role)
            assertEquals(
                StoreRepository.PostLoginDestination.ADMIN_CONSOLE,
                repo.resolvePostLoginDestination(authRes.getOrThrow(), isAdminVerified = true)
            )
        }
    }
}

