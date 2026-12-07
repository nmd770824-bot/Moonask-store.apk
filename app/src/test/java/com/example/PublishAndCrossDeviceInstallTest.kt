package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthSecurityManager
import com.example.data.firebase.FirebaseStoreService
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.InstallErrorType
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.data.storage.StoreLocalPersistenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PublishAndCrossDeviceInstallTest {

    private lateinit var context: Context
    private lateinit var installerManager: PackageInstallerManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AuthSecurityManager.clearEncryptedSession(context)
        File(context.filesDir, "moonask_store_apps.json").delete()
        File(context.filesDir, "moonask_store_users.json").delete()
        File(context.filesDir, "moonask_sa_cred.enc").delete()
        installerManager = PackageInstallerManager(context)
    }

    @After
    fun teardown() {
        installerManager.unregisterPackageReceiver()
    }

    @Test
    fun `parseAppDocumentMap handles web and android schemas and defaults isVisible for approved or published`() {
        assertEquals(PublicationStatus.PUBLISHED, FirebaseStoreService.mapPublicationStatusString("published"))
        assertEquals(PublicationStatus.PUBLISHED, FirebaseStoreService.mapPublicationStatusString("LIVE"))
        assertEquals(PublicationStatus.APPROVED, FirebaseStoreService.mapPublicationStatusString("approved"))
        assertEquals(PublicationStatus.PENDING_REVIEW, FirebaseStoreService.mapPublicationStatusString("pending"))
        assertEquals(PublicationStatus.DRAFT, FirebaseStoreService.mapPublicationStatusString("draft"))

        val webSchemaApp = FirebaseStoreService.parseAppDocumentMap(
            docId = "web_app_1",
            data = mapOf(
                "name" to "Cross Device Utility",
                "packageName" to "com.moonask.crossutil",
                "status" to "published",
                "apkUrl" to "https://cdn.moonask.store/apks/crossutil-v2.apk",
                "fileSize" to 4_194_304L,
                "sha256" to "abc123def456",
                "versionCode" to 2L,
                "versionName" to "2.0.0",
                "developerId" to "dev_web_99"
            )
        )
        assertNotNull(webSchemaApp)
        assertEquals(PublicationStatus.PUBLISHED, webSchemaApp?.publicationStatus)
        assertTrue("Published app without explicit isVisible must default visible", webSchemaApp?.isVisible == true)
        assertEquals("https://cdn.moonask.store/apks/crossutil-v2.apk", webSchemaApp?.apkDownloadUrl)
        assertEquals(4_194_304L, webSchemaApp?.fileSizeBytes)
        assertEquals("abc123def456", webSchemaApp?.sha256Checksum)
        assertEquals("dev_web_99", webSchemaApp?.developerUid)
        assertEquals(2, webSchemaApp?.versionCode)

        val pendingApp = FirebaseStoreService.parseAppDocumentMap(
            docId = "pending_app_1",
            data = mapOf(
                "appName" to "Pending Review App",
                "packageName" to "com.moonask.pending",
                "publicationStatus" to "PENDING_REVIEW",
                "apkDownloadUrl" to "https://cdn.moonask.store/apks/pending.apk"
            )
        )
        assertNotNull(pendingApp)
        assertEquals(PublicationStatus.PENDING_REVIEW, pendingApp?.publicationStatus)
        assertFalse("Pending app must not be visible before approval", pendingApp?.isVisible == true)
    }

    @Test
    fun `submitted app is hidden from other users until admin approves and becomes visible across sessions`() {
        val persistence = StoreLocalPersistenceManager(context)
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)

        val dev = repo.registerUser(
            firstName = "DevOne",
            mobileNumber = "9123456780",
            age = 24,
            email = "dev1@moonask.store",
            password = "DevPass@1234",
            confirmPassword = "DevPass@1234"
        ).getOrThrow()

        val submitted = repo.submitApp(
            name = "Cross Store App",
            packageName = "com.moonask.crossapp",
            categoryId = "tools",
            shortDesc = "Tool app",
            fullDesc = "Detailed tool description",
            iconUrl = "https://cdn.moonask.store/icon.png",
            versionName = "1.2.0",
            versionCode = 12,
            sizeMb = 5.5f,
            permissions = listOf("INTERNET"),
            whatsNew = "Initial release",
            apkUrl = "https://cdn.moonask.store/crossapp.apk",
            fileSizeBytes = 5_767_168L,
            sha256Checksum = "a".repeat(64)
        )
        assertEquals(PublicationStatus.PENDING_REVIEW, submitted.publicationStatus)
        assertFalse(submitted.isVisible)

        // Another normal user (or guest) cannot see PENDING_REVIEW in public store catalog
        repo.setGuestSession()
        val publicBeforeApproval = repo.apps.value.filter {
            it.publicationStatus == PublicationStatus.PUBLISHED && it.isVisible
        }
        assertFalse(publicBeforeApproval.any { it.id == submitted.id })

        // Super Admin verifies and approves
        assertTrue(repo.authorizeVerifiedAdminForTesting().isSuccess)
        val approveRes = repo.approveReleaseOnly(submitted.id)
        assertTrue(approveRes.isSuccess)

        val publishedRecord = repo.apps.value.find { it.id == submitted.id }
        assertEquals(PublicationStatus.PUBLISHED, publishedRecord?.publicationStatus)
        assertTrue(publishedRecord?.isVisible == true)
        assertEquals(12, publishedRecord?.latestPublishedVersionCode)

        // Normal user / guest now sees it in published catalog
        repo.logout()
        val publicAfterApproval = repo.apps.value.filter {
            it.publicationStatus == PublicationStatus.PUBLISHED && it.isVisible
        }
        assertTrue(publicAfterApproval.any { it.id == submitted.id })
        assertEquals(dev.uid, submitted.developerUid)
    }

    @Test
    fun `onActivityResume waits settlement grace period before cancelling active confirmation or install`() {
        val testPkg = "com.moonask.delayedinstall"
        val app = StoreApp(
            id = "app_settle_1",
            name = "Settle Demo",
            packageName = testPkg,
            developerUid = "dev_1",
            developerName = "Demo",
            categoryId = "tools",
            shortDescription = "Demo",
            fullDescription = "Demo",
            iconUrl = "",
            screenshots = emptyList(),
            versionName = "1.0.0",
            versionCode = 1,
            sizeMb = 1.0f,
            apkDownloadUrl = "https://cdn.moonask.store/demo.apk",
            publicationStatus = PublicationStatus.PUBLISHED,
            isVisible = true
        )
        installerManager.updateKnownApps(listOf(app))

        // 1. PromptingInstaller with confirmLaunched = true should NOT immediately jump to USER_CANCELLED on resume
        installerManager.updateState(
            app.id,
            DownloadInstallState.PromptingInstaller(
                confirmIntent = Intent(Intent.ACTION_VIEW),
                apkUri = Uri.parse("content://com.moonask.store.provider/cache/demo.apk"),
                packageName = testPkg,
                confirmLaunched = true
            )
        )
        installerManager.onActivityResume(listOf(app))

        val immediateState = installerManager.getStateForApp(app.id)
        assertTrue(
            "State must remain PromptingInstaller during settlement grace window (was $immediateState)",
            immediateState is DownloadInstallState.PromptingInstaller
        )

        // Duplicate launchPendingConfirmation call while already launched returns true without restarting error
        assertTrue(installerManager.launchPendingConfirmation(context, app.id, testPkg, forceRelaunch = false))

        // 2. Simulate OS finishing installation right before grace period ends
        val pkgInfo = PackageInfo().apply {
            packageName = testPkg
            versionName = "1.0.0"
            @Suppress("DEPRECATION")
            versionCode = 1
        }
        shadowOf(context.packageManager).installPackage(pkgInfo)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000))
        val settledInstalled = installerManager.getStateForApp(app.id)
        assertEquals(DownloadInstallState.Installed, settledInstalled)

        // 3. When NOT installed and user abandoned installer, grace period settles to USER_CANCELLED cleanly
        val missingPkgApp = app.copy(id = "app_settle_cancel", packageName = "com.moonask.neverinstalled")
        installerManager.updateKnownApps(listOf(app, missingPkgApp))
        installerManager.updateState(
            missingPkgApp.id,
            DownloadInstallState.PromptingInstaller(
                confirmIntent = Intent(Intent.ACTION_VIEW),
                packageName = missingPkgApp.packageName,
                confirmLaunched = true
            )
        )
        installerManager.onActivityResume(listOf(app, missingPkgApp))
        assertTrue(installerManager.getStateForApp(missingPkgApp.id) is DownloadInstallState.PromptingInstaller)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000))
        val cancelledState = installerManager.getStateForApp(missingPkgApp.id)
        assertTrue(cancelledState is DownloadInstallState.Error)
        assertEquals(InstallErrorType.USER_CANCELLED, (cancelledState as DownloadInstallState.Error).errorType)
        assertTrue(cancelledState.canRetry)
    }

    @Test
    fun `firestore and storage rules require Super Admin custom claim for admin routes and release approvals`() {
        val rootDir = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "firestore.rules").exists() }
        assertNotNull("Workspace root must contain firestore.rules", rootDir)

        val fsRules = File(rootDir, "firestore.rules").readText()
        assertTrue(fsRules.contains("function hasSuperAdminClaim()"))
        assertTrue(fsRules.contains("'Super Admin'"))
        assertTrue(fsRules.contains("request.auth.token.superAdmin == true"))
        assertTrue(fsRules.contains("match /admin/{document=**}"))
        assertTrue(fsRules.contains("allow update: if isSuperAdmin() ||"))

        val storageRules = File(rootDir, "storage.rules").readText()
        assertTrue(storageRules.contains("function isAppDeveloper(appId)"))
        assertTrue(storageRules.contains("request.auth.token.role in ['SUPER_ADMIN', 'Super Admin']"))
        assertTrue(storageRules.contains("match /admin/{allPaths=**}"))
        assertTrue(storageRules.contains("match /apk-published/{appId}/{allPaths=**}"))
        assertTrue(storageRules.contains("allow write: if isSuperAdmin()"))
    }
}
