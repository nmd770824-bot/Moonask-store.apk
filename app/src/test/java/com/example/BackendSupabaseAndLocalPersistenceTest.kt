package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.model.PublicationStatus
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.data.storage.SupabaseStoreService
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
class BackendSupabaseAndLocalPersistenceTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
        listOf(
            "moonask_auth_rate_limits.json",
            "moonask_sa_cred.enc",
            "moonask_store_users.json",
            "moonask_store_apps.json",
            "moonask_developer_profiles.json",
            "moonask_installations.json",
            "moonask_favorites.json",
            "moonask_supabase_token.txt",
            "moonask_refresh_token.txt"
        ).forEach { File(context.filesDir, it).delete() }
    }

    private fun buildJwtWithPayload(sub: String, expSeconds: Long): String {
        val header = Base64.encodeToString(
            """{"alg":"HS256","typ":"JWT"}""".toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payload = Base64.encodeToString(
            JSONObject().put("sub", sub).put("exp", expSeconds).toString().toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$header.$payload.fakesig"
    }

    @Test
    fun `developer registration upgrades standard user, tracks storage quota, and blocks guests`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        // Guest/unauthenticated user cannot register a developer profile
        repo.logout()
        val guestRes = repo.registerOrUpdateDeveloperProfile(
            developerName = "Guest Studio",
            contactEmail = "guest@moonask.store"
        )
        assertTrue(guestRes.isFailure)

        // Register regular user
        val regRes = repo.registerUser(
            firstName = "Tariq",
            mobileNumber = "9811122233",
            age = 26,
            email = "tariq@moonask.store",
            password = "StrongPass@101",
            confirmPassword = "StrongPass@101"
        )
        assertTrue(regRes.isSuccess)
        assertEquals(UserRole.USER, repo.currentUser.value?.role)

        // Register developer profile with invalid email -> rejected
        assertTrue(
            repo.registerOrUpdateDeveloperProfile(
                developerName = "Tariq Labs",
                contactEmail = "invalid-email"
            ).isFailure
        )

        // Valid developer registration upgrades USER -> DEVELOPER & persists
        val devRes = repo.registerOrUpdateDeveloperProfile(
            developerName = "Tariq Labs",
            organizationName = "MoonAsk Indie Studio",
            contactEmail = "support@tariqlabs.dev",
            contactPhone = "+919811122233",
            websiteUrl = "https://tariqlabs.dev",
            privacyPolicyUrl = "https://tariqlabs.dev/privacy",
            bio = "Utilities & productivity tools"
        )
        assertTrue(devRes.isSuccess)
        assertEquals(UserRole.DEVELOPER, repo.currentUser.value?.role)
        val savedProfile = repo.getDeveloperProfile()
        assertNotNull(savedProfile)
        assertEquals("Tariq Labs", savedProfile?.developerName)
        assertEquals("https://tariqlabs.dev/privacy", savedProfile?.privacyPolicyUrl)

        // Submit an app with fileSizeBytes and verify storage usage updates accurately
        repo.submitApp(
            name = "Tariq Notes",
            packageName = "dev.tariqlabs.notes",
            categoryId = "productivity",
            shortDesc = "Fast offline notes",
            fullDesc = "Markdown notes for Android",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 12.5f,
            permissions = listOf("INTERNET"),
            whatsNew = "First release",
            apkUrl = "supabase://apk-staging/dev/notes_v1.apk",
            saveAsDraft = true,
            storageBucket = SupabaseStoreService.BUCKET_APK_STAGING,
            storagePath = "dev/notes_v1.apk",
            fileSizeBytes = 13_107_200L
        )
        assertEquals(13_107_200L, repo.getDeveloperStorageUsageBytes())

        // Persistence round-trip preserves developer profile
        val persistedProfiles = persistence.loadDeveloperProfiles()
        assertTrue(persistedProfiles?.any { it.developerName == "Tariq Labs" } == true)
    }

    @Test
    fun `app publishing workflow draft to pending to approved to published to suspended enforces super admin and audit log`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        val devRes = repo.registerUser(
            firstName = "Hana",
            mobileNumber = "9822233344",
            age = 24,
            email = "hana@moonask.store",
            password = "StrongPass@202",
            confirmPassword = "StrongPass@202"
        )
        assertTrue(devRes.isSuccess)

        // 1. Save as DRAFT -> NOT visible as PUBLISHED
        val draftApp = repo.submitApp(
            name = "Hana Scanner",
            packageName = "com.hana.scanner",
            categoryId = "tools",
            shortDesc = "QR and doc scanner",
            fullDesc = "Fast local document scanner",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 8.0f,
            permissions = listOf("CAMERA"),
            whatsNew = "Draft build",
            apkUrl = "supabase://apk-staging/hana/scanner_v1.apk",
            privacyPolicyUrl = "https://hana.dev/privacy",
            supportEmail = "help@hana.dev",
            saveAsDraft = true,
            storageBucket = SupabaseStoreService.BUCKET_APK_STAGING,
            storagePath = "hana/scanner_v1.apk",
            fileSizeBytes = 8_388_608L
        )
        assertEquals(PublicationStatus.DRAFT, draftApp.publicationStatus)
        assertEquals("https://hana.dev/privacy", draftApp.privacyPolicyUrl)
        assertEquals("help@hana.dev", draftApp.supportEmail)
        assertTrue(repo.appReleases.value.any { it.appId == draftApp.id && it.status == PublicationStatus.DRAFT })

        // 2. Developer cannot self-approve or suspend
        assertTrue(repo.approveReleaseOnly(draftApp.id).isFailure)
        assertTrue(repo.approveAndPublishApp(draftApp.id).isFailure)
        assertTrue(repo.suspendApp(draftApp.id, "Attempted self suspend").isFailure)

        // 3. Developer submits draft -> PENDING_REVIEW
        assertTrue(repo.submitDraftForReview(draftApp.id).isSuccess)
        assertEquals(
            PublicationStatus.PENDING_REVIEW,
            repo.apps.value.find { it.id == draftApp.id }?.publicationStatus
        )

        // 4. Verified Super Admin requests changes -> developer resubmits -> Admin approves -> publishes -> suspends
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)

        assertTrue(repo.requestChanges(draftApp.id, "Add privacy policy screenshot").isSuccess)
        assertEquals(
            PublicationStatus.CHANGES_REQUESTED,
            repo.apps.value.find { it.id == draftApp.id }?.publicationStatus
        )

        // Developer resubmits after changes
        assertTrue(repo.loginWithEmail("hana@moonask.store", "StrongPass@202").isSuccess)
        assertTrue(repo.submitDraftForReview(draftApp.id).isSuccess)
        assertEquals(
            PublicationStatus.PENDING_REVIEW,
            repo.apps.value.find { it.id == draftApp.id }?.publicationStatus
        )

        // Admin approves (immediately PUBLISHED & visible in store) then publishes bucket promotion
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        assertTrue(repo.approveReleaseOnly(draftApp.id, "Staging verified").isSuccess)
        assertEquals(
            PublicationStatus.PUBLISHED,
            repo.apps.value.find { it.id == draftApp.id }?.publicationStatus
        )

        assertTrue(repo.approveAndPublishApp(draftApp.id).isSuccess)
        val publishedApp = repo.apps.value.find { it.id == draftApp.id }!!
        assertEquals(PublicationStatus.PUBLISHED, publishedApp.publicationStatus)
        assertEquals(SupabaseStoreService.BUCKET_APP_APKS, publishedApp.storageBucket)
        assertEquals("supabase://app-apks/scanner_v1.apk", publishedApp.apkDownloadUrl)

        // Admin suspends published app
        assertTrue(repo.suspendApp(draftApp.id, "Policy audit hold").isSuccess)
        val suspendedApp = repo.apps.value.find { it.id == draftApp.id }!!
        assertEquals(PublicationStatus.SUSPENDED, suspendedApp.publicationStatus)
        assertEquals("Policy audit hold", suspendedApp.rejectionReason)

        // Audit log contains REQUEST_CHANGES, APPROVE, PUBLISH, SUSPEND
        val auditTypes = repo.adminActions.value.map { it.actionType }
        assertTrue(auditTypes.contains("REQUEST_CHANGES"))
        assertTrue(auditTypes.contains("APPROVE"))
        assertTrue(auditTypes.contains("PUBLISH"))
        assertTrue(auditTypes.contains("SUSPEND"))

        // Report submission & admin resolution workflow
        repo.submitReport(draftApp.id, draftApp.name, "Broken Link", "Test report")
        val reportId = repo.reports.value.first { it.appId == draftApp.id }.id
        assertTrue(repo.resolveReport(reportId, "RESOLVED").isSuccess)
        assertEquals("RESOLVED", repo.reports.value.first { it.id == reportId }.status)
    }

    @Test
    fun `supabase private storage signed url spec, jwt helpers, and gated apk download resolution work safely`() = runBlocking {
        // Signed URL request spec & resolution
        val (endpoint, bodyJson) = SupabaseStoreService.buildSignedUrlRequestSpec(
            baseUrl = "https://demo.supabase.co/",
            bucket = "app-apks",
            objectPath = "/release/myapp_v2.apk",
            expiresInSeconds = 300
        )
        assertEquals("https://demo.supabase.co/storage/v1/object/sign/app-apks/release/myapp_v2.apk", endpoint)
        assertEquals(300, JSONObject(bodyJson).getInt("expiresIn"))

        val resolvedRelative = SupabaseStoreService.resolveSignedUrlFromResponse(
            baseUrl = "https://demo.supabase.co",
            responseBody = """{"signedURL":"/object/sign/app-apks/release/myapp_v2.apk?token=abc123"}"""
        )
        assertEquals(
            "https://demo.supabase.co/storage/v1/object/sign/app-apks/release/myapp_v2.apk?token=abc123",
            resolvedRelative
        )

        // Private ref extraction covers supabase://, authenticated/public URLs, and skips already-signed URLs
        assertEquals(
            "app-apks" to "dev1/app.apk",
            SupabaseStoreService.extractPrivateStorageRef("supabase://app-apks/dev1/app.apk")
        )
        assertEquals(
            "apk-staging" to "dev1/staging.apk",
            SupabaseStoreService.extractPrivateStorageRef("https://demo.supabase.co/storage/v1/object/authenticated/apk-staging/dev1/staging.apk")
        )
        assertNull(
            SupabaseStoreService.extractPrivateStorageRef("https://demo.supabase.co/storage/v1/object/sign/app-apks/dev1/app.apk?token=xyz")
        )

        // JWT claim extraction and expiry checks
        val now = 1_750_000_000L
        val validJwt = buildJwtWithPayload("user-uuid-42", expSeconds = now + 3600L)
        val expiringJwt = buildJwtWithPayload("user-uuid-42", expSeconds = now + 20L)
        assertEquals("user-uuid-42", SupabaseStoreService.extractJwtSub(validJwt))
        assertFalse(SupabaseStoreService.isJwtNearExpiry(validJwt, nowSeconds = now))
        assertTrue(SupabaseStoreService.isJwtNearExpiry(expiringJwt, nowSeconds = now))

        // Unpublished app signed URL resolution must block unauthorized users
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)
        repo.registerUser(
            firstName = "DevOne",
            mobileNumber = "9833344455",
            age = 27,
            email = "devone@moonask.store",
            password = "StrongPass@303",
            confirmPassword = "StrongPass@303"
        )
        val privateApp = repo.submitApp(
            name = "Private Beta",
            packageName = "com.moonask.privatebeta",
            categoryId = "tools",
            shortDesc = "Private app",
            fullDesc = "Internal testing",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 5.0f,
            permissions = emptyList(),
            whatsNew = "Draft",
            apkUrl = "https://cdn.example.com/privatebeta.apk",
            saveAsDraft = true
        )
        repo.logout()
        val blockedResult = repo.resolveSignedApkDownloadUrl(privateApp)
        assertTrue(blockedResult.isFailure)
    }

    @Test
    fun `reviews, favorites persistence, download metrics, and installation update detection work accurately`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        val app = repo.submitApp(
            name = "Pulse Fit",
            packageName = "com.pulse.fit",
            categoryId = "health",
            shortDesc = "Workout tracker",
            fullDesc = "Offline & cloud workout tracker",
            iconUrl = "",
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 9.0f,
            permissions = emptyList(),
            whatsNew = "v1.0",
            apkUrl = ""
        )
        repo.approveAndPublishApp(app.id)

        val initialStarted = repo.apps.value.first { it.id == app.id }.installStarted
        val initialDownloads = repo.apps.value.first { it.id == app.id }.downloadCount
        repo.recordAppDownload(app.id)
        assertEquals(initialStarted + 1L, repo.apps.value.first { it.id == app.id }.installStarted)
        repo.recordAppInstallation(repo.apps.value.first { it.id == app.id }, trackAnalytics = true)
        assertEquals(initialDownloads + 1, repo.apps.value.first { it.id == app.id }.downloadCount)

        // Add review & verify count and rating aggregation
        repo.addReview(app.id, rating = 5, comment = "Great performance!", reviewerName = "Nadia")
        val appReviews = repo.reviews.value[app.id].orEmpty()
        assertEquals(1, appReviews.size)
        assertEquals("Great performance!", appReviews.first().comment)
        assertEquals(1, repo.apps.value.first { it.id == app.id }.reviewCount)

        // Favorites toggle + persistence
        assertFalse(repo.favorites.value.contains(app.id))
        repo.toggleFavorite(app.id)
        assertTrue(repo.favorites.value.contains(app.id))
        assertTrue(persistence.loadFavorites()?.contains(app.id) == true)

        // Record installation at v1, bump store app to v2, verify update detection
        repo.recordAppInstallation(app, installedVersionCode = 1, installedVersionName = "1.0.0")
        assertFalse(repo.hasUpdateAvailable(repo.apps.value.first { it.id == app.id }))

        repo.updateAppVersion(
            appId = app.id,
            newVersionName = "2.0.0",
            newVersionCode = 2,
            whatsNew = "Major update",
            apkUrl = "",
            sizeMb = 10.2f
        )
        val updatedApp = repo.apps.value.first { it.id == app.id }
        assertTrue(repo.hasUpdateAvailable(updatedApp))
        assertEquals(1, persistence.loadInstallations()?.count { it.packageName == "com.pulse.fit" })
    }

    @Test
    fun `source code security invariant check confirms zero hardcoded secrets or anonymous auth in client`() {
        val mainJavaDir = File(context.packageManager?.let { "src/main/java" } ?: "src/main/java")
            .let { if (it.exists()) it else File("app/src/main/java") }
        assertTrue("Expected app/src/main/java directory to exist", mainJavaDir.exists())

        val ktFiles = mainJavaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(ktFiles.isNotEmpty())
        val forbiddenClientLiterals = listOf(
            "sb_secret_",
            "signInAnonymously(",
            "7996098760@3",
            "Sknizamuddin@3",
            "SUPER_ADMIN_PASSWORD",
            "PRIVATE KEY",
            "\"private_key\"",
            "GEMINI_API_KEY"
        )
        ktFiles.forEach { file ->
            val content = file.readText()
            forbiddenClientLiterals.forEach { secret ->
                assertFalse("Prohibited literal '$secret' in ${file.name}", content.contains(secret))
            }
        }

        val publicDir = File("public").let { if (it.exists()) it else File("../public") }
        if (publicDir.exists()) {
            val webFiles = publicDir.walkTopDown()
                .filter { it.isFile && it.extension in setOf("html", "js", "mjs") }
                .toList()
            webFiles.forEach { file ->
                val content = file.readText()
                forbiddenClientLiterals.forEach { secret ->
                    assertFalse("Prohibited literal '$secret' in web file ${file.name}", content.contains(secret))
                }
            }
        }
    }
}
