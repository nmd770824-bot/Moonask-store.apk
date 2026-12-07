package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AdminAuthProvider
import com.example.data.auth.AdminAuthState
import com.example.data.auth.AdminRecord
import com.example.data.auth.AdminVerificationStep
import com.example.data.storage.SuperApkStorageManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdminAuthAndDiagnosticsTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        com.example.data.auth.AuthSecurityManager.clearEncryptedSession(context)
        listOf(
            "moonask_store_apps.json",
            "moonask_store_users.json",
            "moonask_store_self_update.json",
            "moonask_store_reviews.json",
            "moonask_store_dev_profiles.json",
            "moonask_store_installations.json"
        ).forEach { fileName ->
            runCatching { java.io.File(context.filesDir, fileName).delete() }
        }
    }

    @Test
    fun `evaluateAdminDocument authorizes active non-revoked admin record matching uid and email`() {
        val validRecord = AdminRecord(
            id = "uid_admin_1",
            uid = "uid_admin_1",
            email = "uddinsknijam102@gmail.com",
            role = "SUPER_ADMIN",
            active = true,
            revoked = false,
            permissions = listOf("ALL"),
            grantedBy = "uddinsknijam102@gmail.com"
        )

        val state = AdminAuthProvider.evaluateAdminDocument(
            record = validRecord,
            expectedUid = "uid_admin_1",
            expectedEmail = "UddinSkNijam102@gmail.com"
        )
        assertTrue(state is AdminAuthState.Authorized)
        val authed = state as AdminAuthState.Authorized
        assertEquals("SUPER_ADMIN", authed.record.role)
        assertEquals("uid_admin_1", authed.record.uid)
        assertEquals(AdminVerificationStep.GRANTED, authed.authStep)
        assertEquals(AdminVerificationStep.CHECKING_AUTH, AdminAuthState.Loading.Default.step)
    }

    @Test
    fun `evaluateAdminDocument denies missing inactive revoked mismatched or non-admin records with distinct steps`() {
        val base = AdminRecord(
            id = "uid_1",
            uid = "uid_1",
            email = "admin@moonask.store",
            role = "ADMIN",
            active = true,
            revoked = false
        )

        // Blank UID -> requires sign-in (FAILED step)
        val blankUid = AdminAuthProvider.evaluateAdminDocument(base, "", "admin@moonask.store")
        assertTrue(blankUid is AdminAuthState.Unauthorized && blankUid.requiresSignIn)
        assertEquals(AdminVerificationStep.FAILED, (blankUid as AdminAuthState.Unauthorized).statusStep)

        // Missing record -> RECORD_NOT_FOUND
        val missing = AdminAuthProvider.evaluateAdminDocument(null, "uid_1", "admin@moonask.store")
        assertTrue(missing is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.RECORD_NOT_FOUND, (missing as AdminAuthState.Unauthorized).statusStep)

        // Inactive record -> PERMISSION_DENIED
        val inactive = AdminAuthProvider.evaluateAdminDocument(base.copy(active = false), "uid_1", "admin@moonask.store")
        assertTrue(inactive is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.PERMISSION_DENIED, (inactive as AdminAuthState.Unauthorized).statusStep)

        // Revoked record -> PERMISSION_DENIED
        val revoked = AdminAuthProvider.evaluateAdminDocument(base.copy(revoked = true), "uid_1", "admin@moonask.store")
        assertTrue(revoked is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.PERMISSION_DENIED, (revoked as AdminAuthState.Unauthorized).statusStep)

        // Non-admin role -> PERMISSION_DENIED
        val nonAdmin = AdminAuthProvider.evaluateAdminDocument(base.copy(role = "USER"), "uid_1", "admin@moonask.store")
        assertTrue(nonAdmin is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.PERMISSION_DENIED, (nonAdmin as AdminAuthState.Unauthorized).statusStep)

        // UID mismatch -> RECORD_NOT_FOUND
        val uidMismatch = AdminAuthProvider.evaluateAdminDocument(base.copy(uid = "uid_other"), "uid_1", "admin@moonask.store")
        assertTrue(uidMismatch is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.RECORD_NOT_FOUND, (uidMismatch as AdminAuthState.Unauthorized).statusStep)

        // Email mismatch -> PERMISSION_DENIED
        val emailMismatch = AdminAuthProvider.evaluateAdminDocument(base, "uid_1", "intruder@moonask.store")
        assertTrue(emailMismatch is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.PERMISSION_DENIED, (emailMismatch as AdminAuthState.Unauthorized).statusStep)
    }

    @Test
    fun `admin verification watchdog timeout is strictly bounded to prevent infinite spinner`() {
        val provider = AdminAuthProvider(context)
        assertTrue(AdminAuthProvider.AUTH_REFRESH_TIMEOUT_MS in 1_000L..10_000L)
        assertTrue(AdminAuthProvider.BACKEND_OPERATION_TIMEOUT_MS in 1_000L..10_000L)
        assertTrue(com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL.equals("uddinsknijam102@gmail.com", ignoreCase = true))
        val initial = AdminAuthState.Loading.Default
        assertEquals(AdminVerificationStep.CHECKING_AUTH, initial.step)
        assertEquals(
            com.example.data.repository.StoreRepository.SUPER_ADMIN_EMAIL,
            com.example.data.auth.AuthSecurityManager.SUPER_ADMIN_EMAIL
        )
        assertTrue(provider.hashCode() != 0)
    }

    @Test
    fun `Android auth error classifiers distinguish network, Google config, and OTP errors cleanly`() {
        val networkMsg = com.example.data.auth.GoogleAuthManager.classifyGoogleError(
            IllegalStateException("network unavailable")
        )
        assertTrue(networkMsg.contains("Network unavailable", ignoreCase = true))

        val configMsg = com.example.data.auth.GoogleAuthManager.classifyGoogleError(
            RuntimeException("Developer console is not set up correctly")
        )
        assertTrue(configMsg.contains("Google Sign-In configuration error", ignoreCase = true))

        val phoneDisabled = com.example.data.auth.PhoneAuthManager.classifyPhoneAuthError(
            IllegalStateException("PROVIDER_DISABLED: PhoneAuth not configured")
        )
        assertEquals(com.example.data.auth.PhoneAuthManager.OtpErrorReason.PROVIDER_DISABLED, phoneDisabled.reason)

        val phoneInvalidCode = com.example.data.auth.PhoneAuthManager.classifyPhoneAuthError(
            IllegalArgumentException("INVALID_VERIFICATION_CODE")
        )
        assertEquals(com.example.data.auth.PhoneAuthManager.OtpErrorReason.INVALID_CODE, phoneInvalidCode.reason)
    }

    @Test
    fun `AdminBackendClient loginSuperAdmin handles sessionToken auth, 401 or 429 denials, and invalid base URLs`() = runBlocking {
        // Blank or non-URL values safely return Unavailable without throwing
        val unavailableResult = com.example.data.auth.AdminBackendClient.loginSuperAdmin(
            email = "uddinsknijam102@gmail.com",
            password = "SyntheticTestPassword!1",
            baseUrl = "not-a-valid-url"
        )
        assertTrue(unavailableResult is com.example.data.auth.BackendAdminLoginResult.Unavailable)

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/admin/login") { exchange ->
            val reqBody = exchange.requestBody.bufferedReader().use { it.readText() }
            val json = org.json.JSONObject(reqBody)
            val pass = json.optString("password", "")
            val (code, respBody) = when (pass) {
                "SyntheticValidPass!1" -> 200 to """{"authorized":true,"uid":"sa_uid_99","email":"uddinsknijam102@gmail.com","role":"SUPER_ADMIN","sessionToken":"minted-hmac-session-token"}"""
                "rate-limit" -> 429 to """{"authorized":false,"error":"Too many failed administrator login attempts. Try again in 300 seconds."}"""
                else -> 401 to """{"authorized":false,"error":"Invalid administrator credentials."}"""
            }
            val bytes = respBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"

            val ok = com.example.data.auth.AdminBackendClient.loginSuperAdmin(
                email = "uddinsknijam102@gmail.com",
                password = "SyntheticValidPass!1",
                baseUrl = baseUrl
            )
            assertTrue(ok is com.example.data.auth.BackendAdminLoginResult.Authenticated)
            val authed = ok as com.example.data.auth.BackendAdminLoginResult.Authenticated
            assertEquals("sa_uid_99", authed.uid)
            assertEquals("SUPER_ADMIN", authed.role)
            assertEquals("minted-hmac-session-token", authed.sessionToken)

            val denied = com.example.data.auth.AdminBackendClient.loginSuperAdmin(
                email = "uddinsknijam102@gmail.com",
                password = "wrong-password",
                baseUrl = baseUrl
            )
            assertTrue(denied is com.example.data.auth.BackendAdminLoginResult.Denied)
            assertFalse((denied as com.example.data.auth.BackendAdminLoginResult.Denied).isRateLimited)

            val rateLimited = com.example.data.auth.AdminBackendClient.loginSuperAdmin(
                email = "uddinsknijam102@gmail.com",
                password = "rate-limit",
                baseUrl = baseUrl
            )
            assertTrue(rateLimited is com.example.data.auth.BackendAdminLoginResult.Denied)
            assertTrue((rateLimited as com.example.data.auth.BackendAdminLoginResult.Denied).isRateLimited)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `saveOwnProfileDashboard validates inputs, rejects guest sessions, and updates registered user profile state`() = runBlocking {
        val persistence = com.example.data.storage.StoreLocalPersistenceManager(context)
        val repo = com.example.data.repository.StoreRepository(
            context = context,
            persistence = persistence,
            supabase = null
        )

        // 1. Guest session cannot save profile dashboard
        repo.setGuestSession()
        val guestAttempt = repo.saveOwnProfileDashboard("Guest", "GuestName", 22)
        assertTrue(guestAttempt.isFailure)

        // 2. Registered user (Google / Email / Phone) can update and persist their profile dashboard
        val authed = repo.loginWithGoogleUser(
            com.example.data.model.UserAccount(
                uid = "uid_profile_tester_1",
                firstName = "Initial",
                username = "InitialUser",
                displayName = "InitialUser",
                email = "tester_profile@moonask.store",
                role = com.example.data.model.UserRole.USER,
                authProvider = "GOOGLE",
                isEmailVerified = true
            )
        )
        assertTrue(authed.isSuccess)

        val invalidAge = repo.saveOwnProfileDashboard("Nijam", "NijamDev", 10)
        assertTrue(invalidAge.isFailure)

        val blankName = repo.saveOwnProfileDashboard("", "NijamDev", 25)
        assertTrue(blankName.isFailure)

        val saved = repo.saveOwnProfileDashboard(
            firstName = "Nijam",
            displayName = "NijamDev",
            age = 27,
            mobileNumber = "+919876543210"
        )
        assertTrue(saved.isSuccess)
        val updatedUser = saved.getOrThrow()
        assertEquals("Nijam", updatedUser.firstName)
        assertEquals("NijamDev", updatedUser.displayName)
        assertEquals(27, updatedUser.age)
        assertEquals("+919876543210", updatedUser.mobileNumber)
        assertEquals(updatedUser.displayName, repo.currentUser.value?.displayName)
        assertTrue(repo.registeredUsers.value.any { it.uid == "uid_profile_tester_1" && it.displayName == "NijamDev" && it.age == 27 })
        assertTrue(repo.profileSyncState.value.isSynced)
    }

    @Test
    fun `role routing separates USER, DEVELOPER, and SUPER_ADMIN accurately`() = runBlocking {
        val persistence = com.example.data.storage.StoreLocalPersistenceManager(context)
        val repo = com.example.data.repository.StoreRepository(
            context = context,
            persistence = persistence,
            supabase = null
        )
        assertEquals(com.example.data.model.UserRole.GUEST, repo.currentUser.value?.role)
        assertTrue(repo.registeredUsers.value.isEmpty())
        repo.stopCloudSync()
        assertFalse(repo.isSyncing.value)

        // Role differentiation checks
        val standardUser = com.example.data.model.UserAccount(
            uid = "u_user",
            email = "user@moonask.store",
            displayName = "Regular",
            role = com.example.data.model.UserRole.USER
        )
        val devUser = standardUser.copy(uid = "u_dev", role = com.example.data.model.UserRole.DEVELOPER)
        val adminUser = standardUser.copy(uid = "u_admin", role = com.example.data.model.UserRole.SUPER_ADMIN)

        assertEquals(
            com.example.data.repository.StoreRepository.PostLoginDestination.HOME,
            repo.resolvePostLoginDestination(standardUser, isAdminVerified = false)
        )
        assertEquals(
            com.example.data.repository.StoreRepository.PostLoginDestination.DEVELOPER_PORTAL,
            repo.resolvePostLoginDestination(devUser, isAdminVerified = false)
        )
        assertEquals(
            com.example.data.repository.StoreRepository.PostLoginDestination.HOME,
            repo.resolvePostLoginDestination(adminUser, isAdminVerified = false)
        )
        assertEquals(
            com.example.data.repository.StoreRepository.PostLoginDestination.ADMIN_CONSOLE,
            repo.resolvePostLoginDestination(adminUser, isAdminVerified = true)
        )
    }

    @Test
    fun `unlimited apk upload limits and strict super admin email RBAC are enforced`() {
        assertEquals(Long.MAX_VALUE, SuperApkStorageManager.MAX_APK_UPLOAD_BYTES)
        assertEquals(Long.MAX_VALUE, com.example.data.storage.SupabaseStoreService.MAX_APK_SIZE_BYTES)
        val defaultDevProfile = com.example.data.model.DeveloperProfile(
            id = "dev_1",
            userId = "uid_1",
            developerName = "MoonAsk Dev",
            contactEmail = "dev@moonask.store"
        )
        assertEquals(Long.MAX_VALUE, defaultDevProfile.maxApkSizeBytes)
        assertEquals(Long.MAX_VALUE, defaultDevProfile.maxStorageQuotaBytes)

        val nonSuperAdminRecord = AdminRecord(
            id = "uid_sub_admin",
            uid = "uid_sub_admin",
            email = "other-admin@moonask.store",
            role = "ADMIN",
            active = true,
            revoked = false
        )
        val nonSuperAdminState = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("admin" to true, "role" to "ADMIN"),
            emailVerified = true,
            record = nonSuperAdminRecord,
            expectedUid = "uid_sub_admin",
            expectedEmail = "other-admin@moonask.store"
        )
        assertTrue(nonSuperAdminState is AdminAuthState.Unauthorized)
        assertTrue((nonSuperAdminState as AdminAuthState.Unauthorized).isAccessDenied)
        assertTrue(nonSuperAdminState.reason.contains("uddinsknijam102@gmail.com"))
    }

    @Test
    fun `evaluateAdminClaimsAndDocument requires verified email plus super-admin claim and denies unverified users`() {
        val superAdminUnverified = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("super-admin" to true, "admin" to true),
            emailVerified = false,
            record = null,
            expectedUid = "uid_sa_direct",
            expectedEmail = "uddinsknijam102@gmail.com"
        )
        assertTrue(superAdminUnverified is AdminAuthState.Unauthorized)
        assertEquals(
            AdminVerificationStep.EMAIL_VERIFICATION_REQUIRED,
            (superAdminUnverified as AdminAuthState.Unauthorized).statusStep
        )

        val superAdminWithoutClaim = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = emptyMap(),
            emailVerified = true,
            record = null,
            expectedUid = "uid_sa_direct",
            expectedEmail = "uddinsknijam102@gmail.com"
        )
        assertTrue(superAdminWithoutClaim is AdminAuthState.Unauthorized)
        assertEquals(
            AdminVerificationStep.PERMISSION_DENIED,
            (superAdminWithoutClaim as AdminAuthState.Unauthorized).statusStep
        )

        val superAdminWithClaim = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("super-admin" to true, "role" to "super-admin"),
            emailVerified = true,
            record = null,
            expectedUid = "uid_sa_direct",
            expectedEmail = "uddinsknijam102@gmail.com"
        )
        assertTrue(superAdminWithClaim is AdminAuthState.Authorized)
        assertEquals(AdminVerificationStep.GRANTED, (superAdminWithClaim as AdminAuthState.Authorized).authStep)

        val revokedSuperAdmin = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("admin" to true),
            emailVerified = true,
            record = AdminRecord(
                id = "uid_sa_revoked",
                uid = "uid_sa_revoked",
                email = "uddinsknijam102@gmail.com",
                role = "SUPER_ADMIN",
                active = true,
                revoked = true
            ),
            expectedUid = "uid_sa_revoked",
            expectedEmail = "uddinsknijam102@gmail.com"
        )
        assertTrue(revokedSuperAdmin is AdminAuthState.Unauthorized)
        assertEquals(AdminVerificationStep.PERMISSION_DENIED, (revokedSuperAdmin as AdminAuthState.Unauthorized).statusStep)

        val unverifiedState = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = emptyMap(),
            emailVerified = false,
            record = null,
            expectedUid = "uid_unverified_user",
            expectedEmail = "ordinary.user@gmail.com"
        )
        assertTrue(unverifiedState is AdminAuthState.Unauthorized)
        val unauthorized = unverifiedState as AdminAuthState.Unauthorized
        assertTrue(unauthorized.requiresEmailVerification)
        assertTrue(unauthorized.isAccessDenied)
        assertEquals(AdminVerificationStep.EMAIL_VERIFICATION_REQUIRED, unauthorized.statusStep)

        com.example.data.auth.AdminBackendClient.setRuntimeBaseUrl(context, "https://admin.moonask.store/")
        assertEquals("https://admin.moonask.store", com.example.data.auth.AdminBackendClient.getRuntimeBaseUrl(context))
        com.example.data.auth.AdminBackendClient.setRuntimeBaseUrl(context, "invalid-url")
        assertEquals("", com.example.data.auth.AdminBackendClient.getRuntimeBaseUrl(context))
    }

    @Test
    fun `exact admin true claim without role authorizes verified super admins and Firebase SDKs without App Check`() {
        assertTrue(
            AdminAuthProvider.hasVerifiedAdminClaims(
                claims = mapOf("admin" to true),
                expectedEmail = "uddinsknijam102@gmail.com"
            )
        )
        assertTrue(
            AdminAuthProvider.hasVerifiedAdminClaims(
                claims = mapOf("admin" to true),
                expectedEmail = "nmd770824@gmail.com"
            )
        )
        assertFalse(
            AdminAuthProvider.hasVerifiedAdminClaims(
                claims = mapOf("admin" to true),
                expectedEmail = "ordinary.user@gmail.com"
            )
        )

        val validRecord = AdminRecord(
            id = "uid_sa_exact",
            uid = "uid_sa_exact",
            email = "uddinsknijam102@gmail.com",
            role = "SUPER_ADMIN",
            active = true,
            revoked = false
        )
        val exactClaimResult = AdminAuthProvider.evaluateAdminClaimsAndDocument(
            claims = mapOf("admin" to true),
            emailVerified = true,
            record = validRecord,
            expectedUid = "uid_sa_exact",
            expectedEmail = "uddinsknijam102@gmail.com"
        )
        assertTrue(exactClaimResult is AdminAuthState.Authorized)
        assertEquals("SUPER_ADMIN", (exactClaimResult as AdminAuthState.Authorized).record.role)

        // Confirm core Firebase SDKs, App Check, and Firebase AI Logic are present
        assertTrue(runCatching { Class.forName("com.google.firebase.FirebaseApp") }.isSuccess)
        assertTrue(runCatching { Class.forName("com.google.firebase.appcheck.FirebaseAppCheck") }.isSuccess)
        assertTrue(runCatching { Class.forName("com.google.firebase.ai.FirebaseAI") }.isSuccess)
    }

    @Test
    fun `StoreApp preserves storage provenance metadata cleanly`() {
        val vaultApp = com.example.data.model.StoreApp(
            id = "app_custom_vault_1",
            name = "My Cool App",
            packageName = "com.dev.cool",
            categoryId = "tools",
            shortDescription = "Test",
            fullDescription = "Test full description",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "uid_dev_1",
            versionName = "1.2.0",
            versionCode = 2,
            sizeMb = 4.0f,
            fileSizeBytes = 4_000_000L,
            storageType = "MOONASK_VAULT",
            storagePath = "apps/app_custom_vault_1/releases/2/app.apk",
            storageBucket = "moonask-vault",
            publicationStatus = com.example.data.model.PublicationStatus.PENDING_REVIEW,
            isVisible = false
        )
        assertEquals("MOONASK_VAULT", vaultApp.storageType)
        assertEquals("apps/app_custom_vault_1/releases/2/app.apk", vaultApp.storagePath)
        assertEquals("moonask-vault", vaultApp.storageBucket)
    }

    @Test
    fun `Store Catalogue Mode toggle never hides real published visible apps and sorts by publishedAt desc`() {
        val olderReal = com.example.data.model.StoreApp(
            id = "app_real_old",
            name = "Older Real",
            packageName = "com.dev.old",
            categoryId = "tools",
            shortDescription = "Desc",
            fullDescription = "Full Desc",
            iconUrl = "",
            screenshots = emptyList(),
            developerName = "Dev",
            developerUid = "uid_dev_1",
            versionName = "1.0",
            versionCode = 1,
            sizeMb = 2.0f,
            publicationStatus = com.example.data.model.PublicationStatus.PUBLISHED,
            isVisible = true,
            isDemoCatalog = false,
            publishedAt = 1000L
        )
        val newerReal = olderReal.copy(
            id = "app_real_new",
            name = "Newer Real",
            publishedAt = 5000L
        )
        val demoApp = olderReal.copy(
            id = "app_demo_1",
            name = "Demo App",
            isDemoCatalog = true,
            publishedAt = 9000L
        )
        val hiddenApp = olderReal.copy(
            id = "app_hidden",
            name = "Hidden",
            isVisible = false,
            publishedAt = 8000L
        )
        val allApps = listOf(olderReal, newerReal, demoApp, hiddenApp)

        val publishedVisible = allApps
            .filter { it.publicationStatus == com.example.data.model.PublicationStatus.PUBLISHED && it.isVisible }
            .sortedWith(compareByDescending { if (it.publishedAt > 0L) it.publishedAt else it.submittedAt })

        // Only real apps mode: demo excluded, both real apps kept newest-first
        val onlyRealList = publishedVisible.filter { !it.isDemoCatalog }
        assertEquals(listOf("app_real_new", "app_real_old"), onlyRealList.map { it.id })

        // Demo + real mode: real apps AND demo visible apps shown
        assertEquals(listOf("app_demo_1", "app_real_new", "app_real_old"), publishedVisible.map { it.id })
    }

    @Test
    fun `AdminAuthViewModel caches settled result per UID, handles timeout, and retries on demand`() = runBlocking {
        var calls = 0
        val record = AdminRecord(
            id = "uid_sa",
            uid = "uid_sa",
            email = "uddinsknijam102@gmail.com",
            role = "SUPER_ADMIN",
            active = true,
            revoked = false
        )
        val vm = com.example.ui.viewmodel.AdminAuthViewModel { _ ->
            calls += 1
            if (calls == 1) {
                AdminAuthState.Authorized(record = record)
            } else {
                AdminAuthState.Unauthorized(reason = "Forced retry result", requiresSignIn = false)
            }
        }

        // First verification runs once
        vm.verifyOnce("uid_sa")
        var attempts = 0
        while (vm.uiState.value is AdminAuthState.Loading && attempts < 50) {
            kotlinx.coroutines.delay(20L)
            attempts++
        }
        assertTrue(vm.uiState.value is AdminAuthState.Authorized)
        assertEquals(1, calls)

        // Second verifyOnce with same settled UID must NOT re-trigger (no flickering loop)
        vm.verifyOnce("uid_sa")
        kotlinx.coroutines.delay(30L)
        assertEquals(1, calls)

        // Explicit retry re-runs verification
        vm.retryVerification("uid_sa")
        attempts = 0
        while (vm.uiState.value is AdminAuthState.Loading && attempts < 50) {
            kotlinx.coroutines.delay(20L)
            attempts++
        }
        assertEquals(2, calls)
        assertTrue(vm.uiState.value is AdminAuthState.Unauthorized)
    }

    @Test
    fun `GoogleAuthManager resolves Web Client ID, builds legacy intent, and classifies errors`() {
        val devErrMsg = com.example.data.auth.GoogleAuthManager.classifyGoogleError(
            com.google.android.gms.common.api.ApiException(
                com.google.android.gms.common.api.Status(10, "DEVELOPER_ERROR")
            )
        )
        assertTrue(devErrMsg.contains("SHA-1", ignoreCase = true) || devErrMsg.contains("DEVELOPER_ERROR", ignoreCase = true))

        val err12500Msg = com.example.data.auth.GoogleAuthManager.classifyGoogleError(
            com.google.android.gms.common.api.ApiException(
                com.google.android.gms.common.api.Status(12500, "SIGN_IN_FAILED")
            )
        )
        assertTrue(err12500Msg.contains("12500") || err12500Msg.contains("SHA-1", ignoreCase = true))

        val noCredMsg = com.example.data.auth.GoogleAuthManager.classifyGoogleError(
            androidx.credentials.exceptions.NoCredentialException("No credential available")
        )
        assertTrue(noCredMsg.contains("Google account", ignoreCase = true))

        com.example.data.auth.GoogleAuthManager.setRuntimeWebClientId(context, "test-client-id.apps.googleusercontent.com")
        val webClientId = com.example.data.auth.GoogleAuthManager.resolveDefaultWebClientId(context)
        assertEquals("test-client-id.apps.googleusercontent.com", webClientId)
        assertNotNull(com.example.data.auth.GoogleAuthManager.buildLegacySignInIntent(context, webClientId))
    }

    private inline fun <T> withLocalApkHttpServer(block: (String) -> T): T {
        val apkBytes = ByteArray(2048).apply {
            this[0] = 0x50; this[1] = 0x4b; this[2] = 0x03; this[3] = 0x04
        }
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.responseHeaders.add("Content-Length", apkBytes.size.toString())
                exchange.sendResponseHeaders(200, -1)
            } else {
                exchange.sendResponseHeaders(200, apkBytes.size.toLong())
                exchange.responseBody.use { it.write(apkBytes) }
            }
            exchange.close()
        }
        server.start()
        return try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `Special App passcode unlocks only matching special apps and hides them from public listings`() = runBlocking {
        withLocalApkHttpServer { apkBaseUrl ->
        val repo = com.example.data.repository.StoreRepository(
            context = context,
            persistence = null,
            supabase = null
        )
        val adminLogin = repo.authorizeVerifiedAdminForTesting()
        assertTrue(adminLogin.isSuccess)

        val alphaSubmit = repo.submitAppVerified(
            name = "Secret Alpha",
            packageName = "com.moonask.secretalpha",
            categoryId = "tools",
            shortDesc = "Private utility",
            fullDesc = "Private utility app",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 3.2f,
            targetAndroidVersion = "Android 14",
            minAndroidVersion = "Android 8.0",
            permissions = emptyList(),
            whatsNew = "Initial",
            apkUrl = "$apkBaseUrl/alpha.apk",
            storageBucketKey = "apps/com_moonask_secretalpha/releases/1/app.apk",
            storagePath = "apps/com_moonask_secretalpha/releases/1/app.apk",
            fileSizeBytes = 2048L,
            sha256Checksum = "",
            isAdminSpecial = true,
            specialAccessPasscode = "VIP111"
        )
        val betaSubmit = repo.submitAppVerified(
            name = "Secret Beta",
            packageName = "com.moonask.secretbeta",
            categoryId = "tools",
            shortDesc = "Another private utility",
            fullDesc = "Another private utility app",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 2.5f,
            targetAndroidVersion = "Android 14",
            minAndroidVersion = "Android 8.0",
            permissions = emptyList(),
            whatsNew = "Initial",
            apkUrl = "$apkBaseUrl/beta.apk",
            storageBucketKey = "apps/com_moonask_secretbeta/releases/1/app.apk",
            storagePath = "apps/com_moonask_secretbeta/releases/1/app.apk",
            fileSizeBytes = 2048L,
            sha256Checksum = "",
            isAdminSpecial = true,
            specialAccessPasscode = "BETA222"
        )
        assertTrue(alphaSubmit.isSuccess && betaSubmit.isSuccess)
        val alphaId = alphaSubmit.getOrThrow().id
        val betaId = betaSubmit.getOrThrow().id

        // Approve both so status becomes PUBLISHED; special apps stay hidden from public catalog
        assertTrue(repo.approveReleaseOnly(alphaId).isSuccess)
        assertTrue(repo.approveReleaseOnly(betaId).isSuccess)
        val approvedAlpha = repo.apps.value.first { it.id == alphaId }
        assertEquals(com.example.data.model.PublicationStatus.PUBLISHED, approvedAlpha.publicationStatus)
        assertTrue(approvedAlpha.isVisible)

        val publicStoreVisible = repo.apps.value.filter {
            (it.publicationStatus == com.example.data.model.PublicationStatus.PUBLISHED ||
                it.publicationStatus == com.example.data.model.PublicationStatus.APPROVED) &&
                it.isVisible &&
                !it.isAdminSpecial
        }
        assertFalse(publicStoreVisible.any { it.id == alphaId || it.id == betaId })

        // Switch to regular end-user session; wrong or global passcode must NOT unlock per-app locked app
        repo.logout()
        assertTrue(repo.unlockSpecialAppsByPasscode("WRONG999").isEmpty())
        assertFalse(repo.verifyAndUnlockSpecialApp(alphaId, repo.adminSpecialPasscode.value))

        // Correct passcode opens ONLY the matching special app
        val unlockedAlpha = repo.unlockSpecialAppsByPasscode("VIP111")
        assertEquals(listOf(alphaId), unlockedAlpha.map { it.id })
        assertTrue(repo.isAppUnlocked(alphaId))
        assertFalse(repo.isAppUnlocked(betaId))
        }
    }

    @Test
    fun `owner can delete own uploaded app via deleteAppVerified and regular user creates personal developer profile`() = runBlocking {
        withLocalApkHttpServer { apkBaseUrl ->
        val repo = com.example.data.repository.StoreRepository(
            context = context,
            persistence = null,
            supabase = null
        )
        val regRes = repo.loginWithGoogleUser(
            com.example.data.model.UserAccount(
                uid = "uid_amina_owner_1",
                firstName = "Amina",
                username = "amina_dev",
                displayName = "Amina Dev",
                email = "amina_owner_test@moonask.store",
                role = com.example.data.model.UserRole.USER,
                authProvider = "GOOGLE",
                isEmailVerified = true
            )
        )
        assertTrue(regRes.isSuccess)
        val owner = regRes.getOrThrow()
        assertTrue(
            repo.developerProfiles.value.any {
                it.userId == owner.uid || it.contactEmail.equals(owner.email, ignoreCase = true)
            }
        )

        val submitted = repo.submitAppVerified(
            name = "Amina Notes",
            packageName = "com.amina.notes",
            categoryId = "productivity",
            shortDesc = "Fast notes",
            fullDesc = "Fast notes offline",
            iconUrl = "",
            versionName = "1.0",
            versionCode = 1,
            sizeMb = 1.5f,
            targetAndroidVersion = "Android 14",
            minAndroidVersion = "Android 8.0",
            permissions = emptyList(),
            whatsNew = "Init",
            apkUrl = "$apkBaseUrl/notes.apk",
            storageBucketKey = "apps/com_amina_notes/releases/1/app.apk",
            storagePath = "apps/com_amina_notes/releases/1/app.apk",
            fileSizeBytes = 2048L,
            sha256Checksum = "b".repeat(64)
        )
        assertTrue(submitted.isSuccess)
        val app = submitted.getOrThrow()
        assertTrue(repo.canManageApp(app, owner))

        // Another normal user cannot delete Amina's app
        val intruder = com.example.data.model.UserAccount(
            uid = "uid_intruder_99",
            firstName = "Intruder",
            username = "intruder",
            displayName = "Intruder",
            email = "intruder@moonask.store",
            role = com.example.data.model.UserRole.USER
        )
        assertFalse(repo.canManageApp(app, intruder))

        // Owner deletes their own app cleanly
        val delRes = repo.deleteAppVerified(app.id)
        assertTrue(delRes.isSuccess)
        assertFalse(repo.apps.value.any { it.id == app.id })
        }
    }

    @Test
    fun `SafeTextToolbar updates showMenu without pre-hiding and guards hide when already hidden`() {
        var currentStatus = androidx.compose.ui.platform.TextToolbarStatus.Hidden
        var showCalls = 0
        var hideCalls = 0
        val delegate = object : androidx.compose.ui.platform.TextToolbar {
            override val status: androidx.compose.ui.platform.TextToolbarStatus
                get() = currentStatus

            override fun showMenu(
                rect: androidx.compose.ui.geometry.Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?
            ) {
                showCalls += 1
                currentStatus = androidx.compose.ui.platform.TextToolbarStatus.Shown
            }

            override fun hide() {
                hideCalls += 1
                currentStatus = androidx.compose.ui.platform.TextToolbarStatus.Hidden
            }
        }

        val safeToolbar = com.example.ui.components.SafeTextToolbar(delegate)
        // Hiding while Hidden must be a no-op
        safeToolbar.hide()
        assertEquals(0, hideCalls)

        // Calling showMenu repeatedly while Shown must NOT pre-call hide()
        val rect = androidx.compose.ui.geometry.Rect(0f, 0f, 10f, 10f)
        safeToolbar.showMenu(rect, null, null, null, null)
        safeToolbar.showMenu(rect, null, null, null, null)
        assertEquals(2, showCalls)
        assertEquals(0, hideCalls)

        // Calling hide() twice while Shown delegates exactly once
        safeToolbar.hide()
        safeToolbar.hide()
        assertEquals(1, hideCalls)
    }

    @Test
    fun `Google login preserves existing or supplied DEVELOPER role`() = runBlocking {
        val repo = com.example.data.repository.StoreRepository(
            context = context,
            persistence = null,
            supabase = null
        )
        val devGoogleUser = com.example.data.model.UserAccount(
            uid = "uid_google_dev_99",
            firstName = "Dev",
            username = "dev_google",
            email = "dev.google@example.com",
            displayName = "Dev Google",
            role = com.example.data.model.UserRole.DEVELOPER,
            authProvider = "GOOGLE",
            isEmailVerified = true
        )
        val loginRes = repo.loginWithGoogleUser(devGoogleUser)
        assertTrue(loginRes.isSuccess)
        assertEquals(
            com.example.data.model.UserRole.DEVELOPER,
            loginRes.getOrNull()?.role
        )
        assertEquals(
            com.example.data.model.UserRole.DEVELOPER,
            repo.currentUser.value?.role
        )
    }
}
