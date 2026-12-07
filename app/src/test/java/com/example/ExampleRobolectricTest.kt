package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.PublicationStatus
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context matches MoonAsk Store`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("MoonAsk Store", appName)
    }

    @Test
    fun `verified admin custom claims grant admin role and reject unverified callers`() {
        val repository = StoreRepository()

        // Frontend email/password bypass against reserved admin email must be rejected
        assertTrue(
            repository.loginWithEmail(StoreRepository.SUPER_ADMIN_EMAIL, "any-password").isFailure
        )
        // Missing email verification or non-admin claims must be rejected
        assertTrue(
            repository.authorizeVerifiedAdminForTesting(
                uid = "sa_unverified",
                email = StoreRepository.SUPER_ADMIN_EMAIL,
                claims = mapOf("admin" to true, "role" to "SUPER_ADMIN", "email_verified" to false)
            ).isFailure
        )
        assertTrue(
            repository.authorizeVerifiedAdminForTesting(
                uid = "regular_1",
                email = "user@moonask.store",
                claims = mapOf("admin" to false, "role" to "USER", "email_verified" to true)
            ).isFailure
        )

        val result = repository.authorizeVerifiedAdminForTesting()
        assertTrue(result.isSuccess)
        val admin = result.getOrNull()
        assertNotNull(admin)
        assertTrue(admin?.isAnyAdmin == true)
        assertEquals(StoreRepository.SUPER_ADMIN_EMAIL, admin?.email)
        assertTrue(repository.canAccessAdminConsole())
    }

    @Test
    fun `developer app submission and admin approval flow`() {
        val repository = StoreRepository()
        val testSha = "a1b2c3d4e5f678901234567890abcdef1234567890abcdef1234567890abcdef"
        val newApp = repository.submitApp(
            name = "Test Calculator",
            packageName = "com.moonask.testcalc",
            categoryId = "tools",
            shortDesc = "Fast simple calculator",
            fullDesc = "Full calculator description",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 5.4f,
            permissions = listOf("INTERNET"),
            whatsNew = "Initial release",
            apkUrl = "",
            sha256Checksum = testSha,
            isUserUploaded = true,
            localApkPath = "/dummy/test.apk"
        )

        assertEquals(PublicationStatus.PENDING_REVIEW, newApp.publicationStatus)
        assertEquals(testSha, newApp.sha256Checksum)
        assertTrue(newApp.isUserUploaded)

        // Verify Super Admin before approving app or configuring admin settings
        val adminLogin = repository.authorizeVerifiedAdminForTesting()
        assertTrue(adminLogin.isSuccess)
        assertTrue(repository.isVerifiedSuperAdminActive())

        // Super Admin approves app -> app goes live in store
        val approveRes = repository.approveAndPublishApp(newApp.id)
        assertTrue(approveRes.isSuccess)
        val published = repository.apps.value.find { it.id == newApp.id }
        assertEquals(PublicationStatus.PUBLISHED, published?.publicationStatus)
        assertTrue(published?.isVisible == true)
        assertFalse(repository.showOnlyRealApps.value)
        repository.setShowOnlyRealApps(true)
        assertTrue(repository.showOnlyRealApps.value)
    }

    @Test
    fun `user management blocking prevents login and unblocking restores access`() {
        val repository = StoreRepository()
        val email = "john.developer@test.com"
        val pass = "Password@999"

        val regResult = repository.registerUser(
            firstName = "John",
            mobileNumber = "9876543211",
            age = 24,
            email = email,
            password = pass,
            confirmPassword = pass
        )
        assertTrue(regResult.isSuccess)
        val user = regResult.getOrNull()!!

        // Verify Super Admin before performing admin user moderation
        assertTrue(repository.authorizeVerifiedAdminForTesting().isSuccess)

        // Admin blocks user
        assertTrue(repository.blockUser(user.uid).isSuccess)
        assertTrue(repository.registeredUsers.value.find { it.uid == user.uid }?.isBlocked == true)

        // Attempt login while blocked -> must fail
        val blockedLogin = repository.loginWithEmail(email, pass)
        assertTrue(blockedLogin.isFailure)
        assertTrue(blockedLogin.exceptionOrNull()?.message?.contains("blocked", ignoreCase = true) == true)

        // Admin unblocks user
        assertTrue(repository.unblockUser(user.uid).isSuccess)
        val unblockedLogin = repository.loginWithEmail(email, pass)
        assertTrue(unblockedLogin.isSuccess)

        // Re-verify Super Admin to toggle Free Upload
        assertTrue(repository.authorizeVerifiedAdminForTesting().isSuccess)
        assertTrue(repository.toggleFreeUpload(user.uid).isSuccess)
        val updatedUser = repository.registeredUsers.value.find { it.uid == user.uid }
        assertNotNull(updatedUser)
    }

    @Test
    fun `admin special app passcode configuration and creation`() {
        val repository = StoreRepository()
        assertEquals("7996", repository.adminSpecialPasscode.value)

        // Verify Super Admin before updating special passcode
        assertTrue(repository.authorizeVerifiedAdminForTesting().isSuccess)

        // Super Admin updates passcode
        assertTrue(repository.setAdminSpecialPasscode("8844").isSuccess)
        assertEquals("8844", repository.adminSpecialPasscode.value)

        // Admin submits special app
        val specialApp = repository.submitApp(
            name = "Internal Diagnostics",
            packageName = "com.moonask.diagnostics",
            categoryId = "tools",
            shortDesc = "Special internal diagnostics app",
            fullDesc = "Only authorized admin staff",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 9.2f,
            permissions = listOf("INTERNET"),
            whatsNew = "Internal release",
            apkUrl = "",
            isAdminSpecial = true,
            specialAccessPasscode = "8844"
        )

        assertTrue(specialApp.isAdminSpecial)
        assertEquals("8844", specialApp.specialAccessPasscode)
    }

    @Test
    fun `store repository starts with zero mock apps and configures Supabase service`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistence = com.example.data.storage.StoreLocalPersistenceManager(context)
        val supabase = com.example.data.storage.SupabaseStoreService(context, persistence)
        val repository = StoreRepository(persistence = persistence, supabase = supabase)

        // Verifies no fake demo apps are bundled
        assertTrue(repository.apps.value.isEmpty())

        // Save custom Supabase config
        supabase.saveCustomConfig("https://custom-project.supabase.co/rest/v1/", "test-anon-key-123")
        assertEquals("https://custom-project.supabase.co", supabase.getSupabaseUrl())
        assertEquals("test-anon-key-123", supabase.getSupabaseKey())
        assertTrue(supabase.isConfigured())
    }

    @Test
    fun `user registration with username, login, and authorization guards`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistence = com.example.data.storage.StoreLocalPersistenceManager(context)
        val repository = StoreRepository(context = context, persistence = persistence)

        // Initial state is guest
        assertEquals(false, repository.canAccessDeveloperPortal())
        assertEquals(false, repository.canAccessAdminConsole())

        // Register user with username
        val regRes = repository.registerUser(
            firstName = "TestUser",
            mobileNumber = "9876543210",
            age = 22,
            email = "tester@moonask.store",
            password = "Password@123",
            confirmPassword = "Password@123",
            username = "moon_tester"
        )
        assertTrue(regRes.isSuccess)
        val user = regRes.getOrNull()
        assertNotNull(user)
        assertEquals("moon_tester", user?.username)
        assertEquals(UserRole.USER, user?.role)

        // Session is persisted
        val loadedSession = persistence.loadSession()
        assertNotNull(loadedSession)
        assertEquals("moon_tester", loadedSession?.username)
        assertEquals("tester@moonask.store", loadedSession?.email)

        // Normal registered user can access developer portal, but not super admin console
        assertTrue(repository.canAccessDeveloperPortal())
        assertEquals(false, repository.canAccessAdminConsole())

        // Google Sign-In with a non-admin Gmail does NOT grant admin console access
        val googleDev = repository.loginWithGoogle("Regular Dev", "regulardev@gmail.com")
        assertEquals(UserRole.USER, googleDev.role)
        assertEquals(false, repository.canAccessAdminConsole())
        assertTrue(repository.canAccessDeveloperPortal())

        // Verified Super Admin custom claims grant Super Admin console access
        val admin = repository.authorizeVerifiedAdminForTesting().getOrThrow()
        assertTrue(admin.isTrueSuperAdmin)
        assertTrue(repository.canAccessAdminConsole())
        assertTrue(repository.canAccessDeveloperPortal())

        // Logout securely clears session
        repository.logout()
        assertEquals(null, repository.currentUser.value)
        assertEquals(null, persistence.loadSession())
    }

    @Test
    fun `network data monitor formats byte usage and detects transport`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val netType = com.example.data.installer.NetworkDataMonitor.getActiveNetworkType(context)
        assertNotNull(netType)

        val mbFormatted = com.example.data.installer.NetworkDataMonitor.formatBytesToMb(15 * 1024 * 1024L)
        assertTrue(mbFormatted.contains("15.0 MB"))

        val usageFormatted = com.example.data.installer.NetworkDataMonitor.formatDataUsage(
            downloadedBytes = 10 * 1024 * 1024L,
            totalBytes = 25 * 1024 * 1024L,
            networkType = "Mobile Data"
        )
        assertTrue(usageFormatted.contains("10.0 MB / 25.0 MB (Mobile Data)"))
    }

    @Test
    fun `silent package installer initializes and status receiver handles states`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val installer = com.example.data.installer.SilentPackageInstaller(context)
        assertNotNull(installer)

        val manager = com.example.data.installer.PackageInstallerManager(context)
        assertEquals(com.example.data.installer.DownloadInstallState.Idle, manager.getStateForApp("non_existent_app"))

        // Uninstalled package must not transition to Installed
        manager.onPackageInstallSuccess("test_unconfirmed", "com.not.installed.app")
        assertTrue(manager.getStateForApp("test_unconfirmed") is com.example.data.installer.DownloadInstallState.Error)

        // Register package in Robolectric PackageManager before confirming install success
        val pkgInfo = android.content.pm.PackageInfo().apply { packageName = "com.test.app1" }
        Shadows.shadowOf(context.packageManager).installPackage(pkgInfo)
        manager.onPackageInstallSuccess("test_app_1", "com.test.app1")
        assertEquals(com.example.data.installer.DownloadInstallState.Installed, manager.getStateForApp("test_app_1"))

        manager.onPackageInstallPendingUserAction("test_app_2")
        assertTrue(manager.getStateForApp("test_app_2") is com.example.data.installer.DownloadInstallState.PromptingInstaller)
    }
}
