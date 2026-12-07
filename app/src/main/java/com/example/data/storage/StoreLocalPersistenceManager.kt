package com.example.data.storage

import android.content.Context
import android.util.Log
import com.example.data.auth.AuthSecurityManager
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.model.StoreSelfUpdate
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Local JSON Persistence Engine for MoonAsk Store.
 * Guarantees that:
 * 1. User uploaded & published apps persist across app exits, phone restarts, and app reloads.
 * 2. User accounts (First Name, Mobile Number, Age, Email, 8-digit Password) are permanently saved.
 * 3. Store self-update metadata & auto-update preferences persist.
 * 4. Active user session persists across app restarts (or resets to Auth Gate on logout).
 */
class StoreLocalPersistenceManager(private val context: Context) {

    private val TAG = "StorePersistence"

    private val appsFile: File by lazy { File(context.filesDir, "moonask_store_apps.json") }
    private val usersFile: File by lazy { File(context.filesDir, "moonask_registered_users.json") }
    private val updateFile: File by lazy { File(context.filesDir, "moonask_store_self_update.json") }
    private val sessionFile: File by lazy { File(context.filesDir, "moonask_auth_session.json") }
    private val passcodeFile: File by lazy { File(context.filesDir, "moonask_admin_passcode.txt") }
    private val authTokenFile: File by lazy { File(context.filesDir, "moonask_auth_token.txt") }

    @Synchronized
    private fun writeTextSafely(file: File, content: String) {
        val tmp = File(file.parentFile ?: context.filesDir, "${file.name}.${java.util.UUID.randomUUID().toString().take(8)}.tmp")
        try {
            tmp.writeText(content)
            if (tmp.exists() && tmp.length() > 0) {
                if (file.exists()) {
                    file.delete()
                }
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Safe write failed for ${file.name}: ${t.message}")
            try { if (tmp.exists()) tmp.delete() } catch (_: Throwable) {}
        }
    }

    // =========================================================================
    // APPS PERSISTENCE
    // =========================================================================

    fun saveApps(apps: List<StoreApp>) {
        try {
            val jsonArray = JSONArray()
            apps.forEach { app ->
                val obj = JSONObject().apply {
                    put("id", app.id)
                    put("name", app.name)
                    put("packageName", app.packageName)
                    put("categoryId", app.categoryId)
                    put("shortDescription", app.shortDescription)
                    put("fullDescription", app.fullDescription)
                    put("iconUrl", app.iconUrl)
                    put("screenshots", JSONArray(app.screenshots))
                    put("developerName", app.developerName)
                    put("developerUid", app.developerUid)
                    put("rating", app.rating.toDouble())
                    put("reviewCount", app.reviewCount)
                    put("downloadCount", app.downloadCount)
                    put("sizeMb", app.sizeMb.toDouble())
                    put("versionName", app.versionName)
                    put("versionCode", app.versionCode)
                    put("whatsNew", app.whatsNew)
                    put("minAndroidVersion", app.minAndroidVersion)
                    put("targetAndroidVersion", app.targetAndroidVersion)
                    put("permissions", JSONArray(app.permissions))
                    put("apkDownloadUrl", app.apkDownloadUrl)
                    put("sha256Checksum", app.sha256Checksum)
                    put("isFeatured", app.isFeatured)
                    put("isEditorChoice", app.isEditorChoice)
                    put("publicationStatus", app.publicationStatus.name)
                    put("rejectionReason", app.rejectionReason)
                    put("privacyPolicyUrl", app.privacyPolicyUrl)
                    put("websiteUrl", app.websiteUrl)
                    put("supportEmail", app.supportEmail)
                    put("submittedAt", app.submittedAt)
                    put("isUserUploaded", app.isUserUploaded)
                    put("localApkPath", app.localApkPath)
                    put("localApkUri", app.localApkUri)
                    put("isAdminSpecial", app.isAdminSpecial)
                    put("specialAccessPasscode", app.specialAccessPasscode)
                    put("storageBucketKey", app.storageBucketKey)
                    put("storageBucket", app.storageBucket)
                    put("storagePath", app.storagePath)
                    put("fileSizeBytes", app.fileSizeBytes)
                    put("currentReleaseId", app.currentReleaseId)
                    put("storageProvider", app.storageProvider)
                    put("storageType", app.storageType)
                    put("driveFileId", app.driveFileId)
                    put("driveOwnerEmail", app.driveOwnerEmail)
                    put("developerEmail", app.developerEmail)
                    put("apkFileName", app.apkFileName)
                    put("signingCertSha256", app.signingCertSha256)
                    put("isVisible", app.isVisible)
                    put("publishedAt", app.publishedAt)
                    put("latestPublishedVersionCode", app.latestPublishedVersionCode)
                    put("minSdk", app.minSdk)
                    put("targetSdk", app.targetSdk)
                    put("malwareScanStatus", app.malwareScanStatus)
                    put("malwareScanReport", app.malwareScanReport)
                    put("apkMetadataVerified", app.apkMetadataVerified)
                }
                jsonArray.put(obj)
            }
            writeTextSafely(appsFile, jsonArray.toString())
            Log.d(TAG, "Successfully persisted ${apps.size} apps to ${appsFile.absolutePath}")
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving apps to persistence: ${t.message}", t)
        }
    }

    fun loadApps(): List<StoreApp>? {
        if (!appsFile.exists()) return null
        return try {
            val text = appsFile.readText()
            if (text.isBlank()) return null
            val array = JSONArray(text)
            val list = mutableListOf<StoreApp>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val screenshots = mutableListOf<String>()
                val scArr = obj.optJSONArray("screenshots")
                if (scArr != null) {
                    for (j in 0 until scArr.length()) {
                        screenshots.add(scArr.getString(j))
                    }
                }
                val permissions = mutableListOf<String>()
                val pArr = obj.optJSONArray("permissions")
                if (pArr != null) {
                    for (k in 0 until pArr.length()) {
                        permissions.add(pArr.getString(k))
                    }
                }

                val statusStr = obj.optString("publicationStatus", PublicationStatus.PUBLISHED.name)
                val status = try {
                    PublicationStatus.valueOf(statusStr)
                } catch (e: Exception) {
                    PublicationStatus.PUBLISHED
                }

                list.add(
                    StoreApp(
                        id = obj.optString("id"),
                        name = obj.optString("name"),
                        packageName = obj.optString("packageName"),
                        categoryId = obj.optString("categoryId", "tools"),
                        shortDescription = obj.optString("shortDescription"),
                        fullDescription = obj.optString("fullDescription"),
                        iconUrl = obj.optString("iconUrl"),
                        screenshots = screenshots,
                        developerName = obj.optString("developerName"),
                        developerUid = obj.optString("developerUid"),
                        rating = obj.optDouble("rating", 4.5).toFloat(),
                        reviewCount = obj.optInt("reviewCount", 120),
                        downloadCount = obj.optInt("downloadCount", 100),
                        sizeMb = obj.optDouble("sizeMb", 12.0).toFloat(),
                        versionName = obj.optString("versionName", "1.0.0"),
                        versionCode = obj.optInt("versionCode", 1),
                        whatsNew = obj.optString("whatsNew"),
                        minAndroidVersion = obj.optString("minAndroidVersion", "Android 8.0 (API 26)"),
                        targetAndroidVersion = obj.optString("targetAndroidVersion", "Android 14 (API 34)"),
                        permissions = permissions,
                        apkDownloadUrl = obj.optString("apkDownloadUrl"),
                        sha256Checksum = obj.optString("sha256Checksum"),
                        isFeatured = obj.optBoolean("isFeatured", false),
                        isEditorChoice = obj.optBoolean("isEditorChoice", false),
                        publicationStatus = status,
                        rejectionReason = obj.optString("rejectionReason"),
                        privacyPolicyUrl = obj.optString("privacyPolicyUrl"),
                        websiteUrl = obj.optString("websiteUrl"),
                        supportEmail = obj.optString("supportEmail"),
                        submittedAt = obj.optLong("submittedAt", System.currentTimeMillis()),
                        isUserUploaded = obj.optBoolean("isUserUploaded", false),
                        localApkPath = obj.optString("localApkPath"),
                        localApkUri = obj.optString("localApkUri"),
                        isAdminSpecial = obj.optBoolean("isAdminSpecial", false),
                        specialAccessPasscode = obj.optString("specialAccessPasscode"),
                        storageBucketKey = obj.optString("storageBucketKey"),
                        storageBucket = obj.optString("storageBucket", "apk-staging"),
                        storagePath = obj.optString("storagePath", ""),
                        fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                        currentReleaseId = obj.optString("currentReleaseId", ""),
                        storageProvider = obj.optString("storageProvider", "MoonAsk SuperBase Cloud Vault"),
                        storageType = obj.optString("storageType", ""),
                        driveFileId = obj.optString("driveFileId", ""),
                        driveOwnerEmail = obj.optString("driveOwnerEmail", ""),
                        developerEmail = obj.optString("developerEmail", ""),
                        apkFileName = obj.optString("apkFileName", ""),
                        signingCertSha256 = obj.optString("signingCertSha256", ""),
                        isVisible = obj.optBoolean("isVisible", status == PublicationStatus.PUBLISHED || status == PublicationStatus.APPROVED),
                        publishedAt = obj.optLong("publishedAt", 0L),
                        latestPublishedVersionCode = obj.optInt("latestPublishedVersionCode", 0),
                        minSdk = obj.optInt("minSdk", 24),
                        targetSdk = obj.optInt("targetSdk", 34),
                        malwareScanStatus = obj.optString("malwareScanStatus", "CLEAN"),
                        malwareScanReport = obj.optString("malwareScanReport", ""),
                        apkMetadataVerified = obj.optBoolean("apkMetadataVerified", true)
                    )
                )
            }
            Log.d(TAG, "Loaded ${list.size} apps from persistence")
            list
        } catch (t: Throwable) {
            Log.e(TAG, "Error loading apps from persistence: ${t.message}", t)
            try { appsFile.delete() } catch (_: Throwable) {}
            null
        }
    }

    // =========================================================================
    // USERS PERSISTENCE
    // =========================================================================

    fun saveUsers(users: List<UserAccount>) {
        try {
            val array = JSONArray()
            users.forEach { user ->
                // Guarantee plaintext passwords are never written to disk
                val effectiveHash = when {
                    user.passwordHash.isNotBlank() && AuthSecurityManager.isHashedPassword(user.passwordHash) -> user.passwordHash
                    user.password.isNotBlank() && AuthSecurityManager.isHashedPassword(user.password) -> user.password
                    user.password.isNotBlank() -> AuthSecurityManager.hashPassword(user.password)
                    else -> ""
                }
                val safeRole = when {
                    user.role == UserRole.SUPER_ADMIN &&
                        user.email.trim().equals(AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true) -> UserRole.SUPER_ADMIN
                    user.role == UserRole.DEVELOPER -> UserRole.DEVELOPER
                    user.role == UserRole.GUEST -> UserRole.GUEST
                    else -> UserRole.USER
                }
                val obj = JSONObject().apply {
                    put("uid", user.uid)
                    put("firstName", user.firstName)
                    put("username", user.username)
                    put("mobileNumber", user.mobileNumber)
                    put("age", user.age)
                    put("email", user.email)
                    put("displayName", user.displayName)
                    put("role", safeRole.name)
                    put("phoneNumber", user.phoneNumber)
                    put("photoUrl", user.photoUrl)
                    put("passwordHash", effectiveHash)
                    put("authProvider", user.authProvider.ifBlank { "EMAIL" })
                    put("isPhoneVerified", user.isPhoneVerified)
                    put("isEmailVerified", user.isEmailVerified)
                    put("isBlocked", user.isBlocked)
                    put("hasFreeUpload", user.hasFreeUpload)
                    put("registeredAt", user.registeredAt)
                    put("reputationPoints", user.reputationPoints)
                    put("isTrustedReviewer", user.isTrustedReviewer)
                }
                array.put(obj)
            }
            writeTextSafely(usersFile, array.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving users: ${t.message}", t)
        }
    }

    fun loadUsers(): List<UserAccount>? {
        if (!usersFile.exists()) return null
        return try {
            val text = usersFile.readText()
            if (text.isBlank()) return null
            val array = JSONArray(text)
            val list = mutableListOf<UserAccount>()
            var migratedLegacyPlaintext = false
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val email = obj.optString("email")
                val roleStr = obj.optString("role", UserRole.USER.name)
                val parsedRole = try {
                    UserRole.valueOf(roleStr)
                } catch (e: Exception) {
                    UserRole.USER
                }
                val safeRole = when {
                    parsedRole == UserRole.SUPER_ADMIN &&
                        email.trim().equals(AuthSecurityManager.SUPER_ADMIN_EMAIL, ignoreCase = true) -> UserRole.SUPER_ADMIN
                    parsedRole == UserRole.DEVELOPER -> UserRole.DEVELOPER
                    parsedRole == UserRole.GUEST -> UserRole.GUEST
                    else -> UserRole.USER
                }

                val existingHash = obj.optString("passwordHash", "")
                val legacyPlain = obj.optString("password", "")
                val resolvedHash = when {
                    existingHash.isNotBlank() && AuthSecurityManager.isHashedPassword(existingHash) -> existingHash
                    legacyPlain.isNotBlank() && AuthSecurityManager.isHashedPassword(legacyPlain) -> {
                        migratedLegacyPlaintext = true
                        legacyPlain
                    }
                    legacyPlain.isNotBlank() && legacyPlain != "(Google OAuth)" && legacyPlain != "OTP_VERIFIED" -> {
                        migratedLegacyPlaintext = true
                        AuthSecurityManager.hashPassword(legacyPlain)
                    }
                    else -> ""
                }

                list.add(
                    UserAccount(
                        uid = obj.optString("uid"),
                        firstName = obj.optString("firstName"),
                        username = obj.optString("username", obj.optString("displayName", obj.optString("firstName"))),
                        mobileNumber = obj.optString("mobileNumber"),
                        age = obj.optInt("age", 18),
                        email = email,
                        displayName = obj.optString("displayName"),
                        role = safeRole,
                        phoneNumber = obj.optString("phoneNumber"),
                        photoUrl = obj.optString("photoUrl"),
                        password = "",
                        passwordHash = resolvedHash,
                        authProvider = obj.optString("authProvider", if (legacyPlain == "(Google OAuth)") "GOOGLE" else if (legacyPlain == "OTP_VERIFIED") "PHONE" else "EMAIL"),
                        isPhoneVerified = obj.optBoolean("isPhoneVerified", legacyPlain == "OTP_VERIFIED"),
                        isEmailVerified = obj.optBoolean("isEmailVerified", legacyPlain == "(Google OAuth)"),
                        isBlocked = obj.optBoolean("isBlocked", false),
                        hasFreeUpload = obj.optBoolean("hasFreeUpload", true),
                        registeredAt = obj.optLong("registeredAt", System.currentTimeMillis()),
                        reputationPoints = obj.optInt("reputationPoints", 0),
                        isTrustedReviewer = obj.optBoolean("isTrustedReviewer", false)
                    )
                )
            }
            if (migratedLegacyPlaintext) {
                saveUsers(list)
            }
            list
        } catch (t: Throwable) {
            Log.e(TAG, "Error loading users: ${t.message}", t)
            try { usersFile.delete() } catch (_: Throwable) {}
            null
        }
    }

    // =========================================================================
    // STORE SELF UPDATE PERSISTENCE
    // =========================================================================

    fun saveSelfUpdate(update: StoreSelfUpdate) {
        try {
            val obj = JSONObject().apply {
                put("currentVersionCode", update.currentVersionCode)
                put("currentVersionName", update.currentVersionName)
                put("latestVersionCode", update.latestVersionCode)
                put("latestVersionName", update.latestVersionName)
                put("apkDownloadUrl", update.apkDownloadUrl)
                put("apkStoragePath", update.apkStoragePath)
                put("apkSha256", update.apkSha256)
                put("releaseNotes", update.releaseNotes)
                put("status", update.status)
                put("createdAt", update.createdAt)
                put("publishedAt", update.publishedAt)
                put("createdBy", update.createdBy)
                put("autoUpdateEnabled", update.autoUpdateEnabled)
                put("lastCheckedTimestamp", update.lastCheckedTimestamp)
                put("isMandatory", update.isMandatory)
                put("minSupportedVersionCode", update.minSupportedVersionCode)
                put("isBroken", update.isBroken)
                put("brokenReason", update.brokenReason)
                put("packageName", update.packageName)
                put("apkFileName", update.apkFileName)
                put("apkFileSize", update.apkFileSize)
                put("signingCertificateSha256", update.signingCertificateSha256)
            }
            writeTextSafely(updateFile, obj.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving self update: ${t.message}", t)
        }
    }

    fun loadSelfUpdate(): StoreSelfUpdate? {
        if (!updateFile.exists()) return null
        return try {
            val text = updateFile.readText()
            if (text.isBlank()) return null
            val obj = JSONObject(text)
            StoreSelfUpdate(
                currentVersionCode = obj.optInt("currentVersionCode", 1),
                currentVersionName = obj.optString("currentVersionName", "1.0"),
                latestVersionCode = obj.optInt("latestVersionCode", 0),
                latestVersionName = obj.optString("latestVersionName", ""),
                apkDownloadUrl = obj.optString("apkDownloadUrl", ""),
                apkStoragePath = obj.optString("apkStoragePath", ""),
                apkSha256 = obj.optString("apkSha256", ""),
                releaseNotes = obj.optString("releaseNotes", ""),
                status = obj.optString("status", ""),
                createdAt = obj.optLong("createdAt", 0L),
                publishedAt = obj.optLong("publishedAt", 0L),
                createdBy = obj.optString("createdBy", ""),
                autoUpdateEnabled = obj.optBoolean("autoUpdateEnabled", false),
                lastCheckedTimestamp = obj.optLong("lastCheckedTimestamp", System.currentTimeMillis()),
                isMandatory = obj.optBoolean("isMandatory", false),
                minSupportedVersionCode = obj.optInt("minSupportedVersionCode", 1),
                isBroken = obj.optBoolean("isBroken", false),
                brokenReason = obj.optString("brokenReason", ""),
                packageName = obj.optString("packageName", "com.moonask.store").ifBlank { "com.moonask.store" },
                apkFileName = obj.optString("apkFileName", "MoonAsk_Store.apk").ifBlank { "MoonAsk_Store.apk" },
                apkFileSize = obj.optLong("apkFileSize", 0L),
                signingCertificateSha256 = obj.optString("signingCertificateSha256", "")
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Error loading self update: ${t.message}", t)
            try { updateFile.delete() } catch (_: Throwable) {}
            null
        }
    }

    private val installKeyFile: File by lazy { File(context.filesDir, "moonask_anon_device_key.txt") }

    @Synchronized
    fun getOrCreateAnonymousInstallId(): String {
        try {
            if (installKeyFile.exists()) {
                val existing = installKeyFile.readText().trim()
                if (existing.matches(Regex("^[A-Za-z0-9_-]{8,64}$"))) {
                    return existing
                }
            }
            val generated = "dev_" + java.util.UUID.randomUUID().toString().replace("-", "").take(20)
            writeTextSafely(installKeyFile, generated)
            return generated
        } catch (_: Throwable) {
            return "dev_fallback"
        }
    }

    // =========================================================================
    // ACTIVE SESSION PERSISTENCE (KEYSTORE AES-256-GCM ENCRYPTED)
    // =========================================================================

    fun saveSession(user: UserAccount?, superAdminVerified: Boolean = false): AuthSecurityManager.SessionMetadata? {
        // Delete legacy unencrypted session file if present
        try { if (sessionFile.exists()) sessionFile.delete() } catch (_: Throwable) {}
        if (user == null || user.role == UserRole.GUEST) {
            AuthSecurityManager.clearEncryptedSession(context)
            clearAuthToken()
            return null
        }
        return AuthSecurityManager.saveEncryptedSession(
            context = context,
            user = user,
            superAdminVerified = superAdminVerified && user.isAnyAdmin
        )
    }

    fun loadSessionWithMetadata(): AuthSecurityManager.DecryptedSession? {
        // Clean up any legacy plaintext session file on upgrade
        try { if (sessionFile.exists()) sessionFile.delete() } catch (_: Throwable) {}
        return AuthSecurityManager.loadEncryptedSession(context)
    }

    fun loadSession(): UserAccount? {
        return loadSessionWithMetadata()?.user
    }

    fun clearSession() {
        AuthSecurityManager.clearEncryptedSession(context)
        if (sessionFile.exists()) {
            sessionFile.delete()
        }
        clearAuthToken()
    }

    private val refreshTokenFile: File by lazy { File(context.filesDir, "moonask_refresh_token.txt") }

    fun saveAuthToken(token: String) {
        try {
            writeTextSafely(authTokenFile, token.trim())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving auth token: ${e.message}", e)
        }
    }

    fun loadAuthToken(): String? {
        if (!authTokenFile.exists()) return null
        return try {
            val t = authTokenFile.readText().trim()
            if (t.isNotBlank()) t else null
        } catch (e: Exception) {
            null
        }
    }

    fun saveRefreshToken(token: String) {
        try {
            if (token.isNotBlank()) {
                writeTextSafely(refreshTokenFile, token.trim())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error saving refresh token: ${e.message}", e)
        }
    }

    fun loadRefreshToken(): String? {
        if (!refreshTokenFile.exists()) return null
        return try {
            val t = refreshTokenFile.readText().trim()
            if (t.isNotBlank()) t else null
        } catch (e: Exception) {
            null
        }
    }

    fun clearAuthToken() {
        if (authTokenFile.exists()) {
            authTokenFile.delete()
        }
        if (refreshTokenFile.exists()) {
            refreshTokenFile.delete()
        }
    }

    private val developerProfilesFile: File by lazy { File(context.filesDir, "moonask_developer_profiles.json") }
    private val installationsFile: File by lazy { File(context.filesDir, "moonask_installations.json") }
    private val reviewsFile: File by lazy { File(context.filesDir, "moonask_reviews.json") }
    private val favoritesFile: File by lazy { File(context.filesDir, "moonask_favorites.json") }

    fun saveDeveloperProfiles(profiles: List<com.example.data.model.DeveloperProfile>) {
        try {
            val array = JSONArray()
            profiles.forEach { p ->
                array.put(JSONObject().apply {
                    put("id", p.id)
                    put("userId", p.userId)
                    put("developerName", p.developerName)
                    put("organizationName", p.organizationName)
                    put("contactEmail", p.contactEmail)
                    put("contactPhone", p.contactPhone)
                    put("websiteUrl", p.websiteUrl)
                    put("privacyPolicyUrl", p.privacyPolicyUrl)
                    put("bio", p.bio)
                    put("isVerified", p.isVerified)
                    put("maxApkSizeBytes", p.maxApkSizeBytes)
                    put("maxStorageQuotaBytes", p.maxStorageQuotaBytes)
                    put("usedStorageBytes", p.usedStorageBytes)
                    put("totalApps", p.totalApps)
                    put("createdAt", p.createdAt)
                    put("updatedAt", p.updatedAt)
                })
            }
            writeTextSafely(developerProfilesFile, array.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving developer profiles: ${t.message}", t)
        }
    }

    fun loadDeveloperProfiles(): List<com.example.data.model.DeveloperProfile>? {
        if (!developerProfilesFile.exists()) return null
        return try {
            val text = developerProfilesFile.readText()
            if (text.isBlank()) return null
            val array = JSONArray(text)
            val list = mutableListOf<com.example.data.model.DeveloperProfile>()
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list.add(
                    com.example.data.model.DeveloperProfile(
                        id = o.optString("id"),
                        userId = o.optString("userId"),
                        developerName = o.optString("developerName"),
                        organizationName = o.optString("organizationName"),
                        contactEmail = o.optString("contactEmail"),
                        contactPhone = o.optString("contactPhone"),
                        websiteUrl = o.optString("websiteUrl"),
                        privacyPolicyUrl = o.optString("privacyPolicyUrl"),
                        bio = o.optString("bio"),
                        isVerified = o.optBoolean("isVerified", false),
                        maxApkSizeBytes = o.optLong("maxApkSizeBytes", Long.MAX_VALUE),
                        maxStorageQuotaBytes = o.optLong("maxStorageQuotaBytes", Long.MAX_VALUE),
                        usedStorageBytes = o.optLong("usedStorageBytes", 0L),
                        totalApps = o.optInt("totalApps", 0),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (t: Throwable) {
            Log.e(TAG, "Error loading developer profiles: ${t.message}", t)
            null
        }
    }

    fun saveInstallations(records: List<com.example.data.model.InstallationRecord>) {
        try {
            val array = JSONArray()
            records.forEach { r ->
                array.put(JSONObject().apply {
                    put("id", r.id)
                    put("userId", r.userId)
                    put("appId", r.appId)
                    put("releaseId", r.releaseId)
                    put("packageName", r.packageName)
                    put("installedVersionCode", r.installedVersionCode)
                    put("installedVersionName", r.installedVersionName)
                    put("deviceId", r.deviceId)
                    put("status", r.status)
                    put("installedAt", r.installedAt)
                    put("updatedAt", r.updatedAt)
                })
            }
            writeTextSafely(installationsFile, array.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving installations: ${t.message}", t)
        }
    }

    fun loadInstallations(): List<com.example.data.model.InstallationRecord>? {
        if (!installationsFile.exists()) return null
        return try {
            val text = installationsFile.readText()
            if (text.isBlank()) return null
            val array = JSONArray(text)
            val list = mutableListOf<com.example.data.model.InstallationRecord>()
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list.add(
                    com.example.data.model.InstallationRecord(
                        id = o.optString("id"),
                        userId = o.optString("userId"),
                        appId = o.optString("appId"),
                        releaseId = o.optString("releaseId"),
                        packageName = o.optString("packageName"),
                        installedVersionCode = o.optInt("installedVersionCode", 1),
                        installedVersionName = o.optString("installedVersionName", "1.0.0"),
                        deviceId = o.optString("deviceId", "android_default"),
                        status = o.optString("status", "INSTALLED"),
                        installedAt = o.optLong("installedAt", System.currentTimeMillis()),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (t: Throwable) {
            null
        }
    }

    fun saveFavorites(favorites: Set<String>) {
        try {
            writeTextSafely(favoritesFile, JSONArray(favorites.toList()).toString())
        } catch (_: Throwable) {}
    }

    fun loadFavorites(): Set<String>? {
        if (!favoritesFile.exists()) return null
        return try {
            val arr = JSONArray(favoritesFile.readText())
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                set.add(arr.getString(i))
            }
            set
        } catch (_: Throwable) {
            null
        }
    }

    // =========================================================================
    // ADMIN PASSCODE PERSISTENCE
    // =========================================================================

    fun savePasscode(passcode: String) {
        try {
            passcodeFile.writeText(passcode.trim())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving passcode: ${e.message}", e)
        }
    }

    fun loadPasscode(): String? {
        if (!passcodeFile.exists()) return null
        return try {
            val p = passcodeFile.readText().trim()
            if (p.isNotBlank()) p else null
        } catch (e: Exception) {
            null
        }
    }

    // =========================================================================
    // LEGACY CLEANUP FOR SUPER ADMIN CREDENTIALS (NOW HASHED IN AuthSecurityManager)
    // =========================================================================

    private val legacySuperAdminPassFile: File by lazy { File(context.filesDir, "moonask_superadmin_password.txt") }

    fun purgeLegacySuperAdminPlaintextFile() {
        try {
            if (legacySuperAdminPassFile.exists()) {
                val legacyPass = legacySuperAdminPassFile.readText().trim()
                if (legacyPass.isNotBlank()) {
                    AuthSecurityManager.updateSuperAdminPasswordHash(context, legacyPass)
                }
                legacySuperAdminPassFile.delete()
            }
        } catch (_: Exception) {
        }
    }

    // =========================================================================
    // CHANNELS & REELS PERSISTENCE
    // =========================================================================

    private val channelsFile: File by lazy { File(context.filesDir, "moonask_channels.json") }
    private val reelsFile: File by lazy { File(context.filesDir, "moonask_reels.json") }

    fun saveChannels(channels: List<com.example.data.model.UserChannel>) {
        try {
            val array = JSONArray()
            channels.forEach { ch ->
                val obj = JSONObject().apply {
                    put("id", ch.id)
                    put("ownerUid", ch.ownerUid)
                    put("channelName", ch.channelName)
                    put("handle", ch.handle)
                    put("description", ch.description)
                    put("age", ch.age)
                    put("email", ch.email)
                    put("mobileNumber", ch.mobileNumber)
                    put("avatarUrl", ch.avatarUrl)
                    put("bannerUrl", ch.bannerUrl)
                    put("subscribersCount", ch.subscribersCount)
                    put("videosCount", ch.videosCount)
                    put("createdAt", ch.createdAt)
                }
                array.put(obj)
            }
            writeTextSafely(channelsFile, array.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving channels: ${t.message}", t)
        }
    }

    fun loadChannels(): List<com.example.data.model.UserChannel>? {
        if (!channelsFile.exists()) return null
        return try {
            val text = channelsFile.readText()
            if (text.isBlank()) return null
            val array = JSONArray(text)
            val list = mutableListOf<com.example.data.model.UserChannel>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    com.example.data.model.UserChannel(
                        id = obj.optString("id"),
                        ownerUid = obj.optString("ownerUid"),
                        channelName = obj.optString("channelName"),
                        handle = obj.optString("handle"),
                        description = obj.optString("description"),
                        age = obj.optInt("age", 18),
                        email = obj.optString("email"),
                        mobileNumber = obj.optString("mobileNumber"),
                        avatarUrl = obj.optString("avatarUrl"),
                        bannerUrl = obj.optString("bannerUrl"),
                        subscribersCount = obj.optInt("subscribersCount", 0),
                        videosCount = obj.optInt("videosCount", 0),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (t: Throwable) {
            Log.e(TAG, "Error loading channels: ${t.message}", t)
            try { channelsFile.delete() } catch (_: Throwable) {}
            null
        }
    }

    fun saveReels(reels: List<com.example.data.model.AppReel>) {
        try {
            val array = JSONArray()
            reels.forEach { r ->
                val obj = JSONObject().apply {
                    put("id", r.id)
                    put("creatorUid", r.creatorUid)
                    put("creatorName", r.creatorName)
                    put("creatorAvatar", r.creatorAvatar)
                    put("title", r.title)
                    put("description", r.description)
                    put("videoUrl", r.videoUrl)
                    put("thumbnailUrl", r.thumbnailUrl)
                    put("linkedAppId", r.linkedAppId)
                    put("linkedAppName", r.linkedAppName)
                    put("likesCount", r.likesCount)
                    put("isLiked", r.isLiked)
                    put("channelId", r.channelId)
                    put("channelName", r.channelName)
                    put("viewsCount", r.viewsCount)
                    put("uploadedAt", r.uploadedAt)
                    put("durationSec", r.durationSec)
                    put("aspectRatio", r.aspectRatio)
                    put("status", r.status)
                    put("isFeatured", r.isFeatured)
                    put("likedByUids", JSONArray(r.likedByUids))
                }
                array.put(obj)
            }
            writeTextSafely(reelsFile, array.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Error saving reels: ${t.message}", t)
        }
    }

    fun loadReels(): List<com.example.data.model.AppReel>? {
        if (!reelsFile.exists()) return null
        return try {
            val text = reelsFile.readText()
            if (text.isBlank()) return null
            val array = JSONArray(text)
            val list = mutableListOf<com.example.data.model.AppReel>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val likedJson = obj.optJSONArray("likedByUids")
                val likedList = buildList {
                    if (likedJson != null) {
                        for (j in 0 until likedJson.length()) {
                            val uid = likedJson.optString(j)
                            if (uid.isNotBlank()) add(uid)
                        }
                    }
                }
                list.add(
                    com.example.data.model.AppReel(
                        id = obj.optString("id"),
                        creatorUid = obj.optString("creatorUid"),
                        creatorName = obj.optString("creatorName"),
                        creatorAvatar = obj.optString("creatorAvatar"),
                        title = obj.optString("title"),
                        description = obj.optString("description"),
                        videoUrl = obj.optString("videoUrl"),
                        thumbnailUrl = obj.optString("thumbnailUrl"),
                        linkedAppId = obj.optString("linkedAppId"),
                        linkedAppName = obj.optString("linkedAppName"),
                        likesCount = obj.optInt("likesCount", 0),
                        isLiked = obj.optBoolean("isLiked", false),
                        channelId = obj.optString("channelId"),
                        channelName = obj.optString("channelName"),
                        viewsCount = obj.optInt("viewsCount", 0),
                        uploadedAt = obj.optLong("uploadedAt", System.currentTimeMillis()),
                        likedByUids = likedList,
                        durationSec = obj.optInt("durationSec", 30),
                        aspectRatio = obj.optString("aspectRatio", "9:16"),
                        status = obj.optString("status", "PUBLISHED"),
                        isFeatured = obj.optBoolean("isFeatured", false)
                    )
                )
            }
            list
        } catch (t: Throwable) {
            Log.e(TAG, "Error loading reels: ${t.message}", t)
            try { reelsFile.delete() } catch (_: Throwable) {}
            null
        }
    }
    // SUPABASE CONFIG PERSISTENCE
    // =========================================================================

    private val supabaseConfigFile: File by lazy { File(context.filesDir, "moonask_supabase_config.json") }

    fun saveSupabaseConfig(url: String, key: String) {
        try {
            val json = JSONObject().apply {
                put("url", url.trim())
                put("key", key.trim())
            }
            supabaseConfigFile.writeText(json.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving supabase config: ${e.message}", e)
        }
    }

    fun loadSupabaseConfig(): Pair<String, String>? {
        if (!supabaseConfigFile.exists()) return null
        return try {
            val json = JSONObject(supabaseConfigFile.readText())
            val u = json.optString("url", "").trim()
            val k = json.optString("key", "").trim()
            if (u.isNotBlank() && k.isNotBlank()) Pair(u, k) else null
        } catch (e: Exception) {
            null
        }
    }

    // Play Store Network & Security Preferences
    private val prefsFile: File by lazy { File(context.filesDir, "moonask_playstore_prefs.json") }

    fun saveDownloadPreference(pref: String) {
        updatePrefs { put("download_pref", pref) }
    }

    fun loadDownloadPreference(): String {
        return readPrefs().optString("download_pref", "Over any network")
    }

    fun saveAutoUpdatePreference(pref: String) {
        updatePrefs { put("auto_update_pref", pref) }
    }

    fun loadAutoUpdatePreference(): String {
        return readPrefs().optString("auto_update_pref", "Over Wi-Fi only")
    }

    fun saveSecurityScan(count: Int, timestamp: Long) {
        updatePrefs {
            put("scanned_apps_count", count)
            put("last_scan_timestamp", timestamp)
        }
    }

    fun loadLastScanTime(): Long {
        return readPrefs().optLong("last_scan_timestamp", System.currentTimeMillis() - 7200000L)
    }

    fun loadScannedAppsCount(): Int {
        return readPrefs().optInt("scanned_apps_count", 24)
    }

    fun saveLastNotifiedStoreUpdateVersion(versionCode: Int) {
        updatePrefs { put("last_notified_store_update_ver", versionCode) }
    }

    fun loadLastNotifiedStoreUpdateVersion(): Int {
        return readPrefs().optInt("last_notified_store_update_ver", 0)
    }

    fun saveLastDismissedStoreUpdateVersion(versionCode: Int) {
        updatePrefs { put("last_dismissed_store_update_ver", versionCode) }
    }

    fun loadLastDismissedStoreUpdateVersion(): Int {
        return readPrefs().optInt("last_dismissed_store_update_ver", 0)
    }

    fun saveLastSeenInstalledStoreVersionCode(versionCode: Int) {
        updatePrefs { put("last_seen_installed_store_ver", versionCode) }
    }

    fun loadLastSeenInstalledStoreVersionCode(): Int {
        return readPrefs().optInt("last_seen_installed_store_ver", 0)
    }

    fun savePendingSelfUpdateCleanupPath(path: String) {
        updatePrefs { put("pending_self_update_cleanup_path", path) }
    }

    fun loadPendingSelfUpdateCleanupPath(): String {
        return readPrefs().optString("pending_self_update_cleanup_path", "")
    }

    fun saveUpvotedReviewIds(ids: Set<String>) {
        updatePrefs { put("upvoted_review_ids", JSONArray(ids.toList())) }
    }

    fun loadUpvotedReviewIds(): Set<String> {
        val arr = readPrefs().optJSONArray("upvoted_review_ids") ?: return emptySet()
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            arr.optString(i)?.takeIf { it.isNotBlank() }?.let { set.add(it) }
        }
        return set
    }

    private fun readPrefs(): JSONObject {
        return try {
            if (prefsFile.exists()) JSONObject(prefsFile.readText()) else JSONObject()
        } catch (e: Exception) {
            JSONObject()
        }
    }

    private fun updatePrefs(action: JSONObject.() -> Unit) {
        try {
            val json = readPrefs()
            json.action()
            prefsFile.writeText(json.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving playstore prefs: ${e.message}")
        }
    }


    companion object {
        fun getFileNameFromUri(context: Context, uri: android.net.Uri): String? {
            var fileName: String? = null
            if (uri.scheme == "content") {
                val cursor = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                cursor?.use {
                    if (it.moveToFirst()) {
                        val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (index != -1) {
                            fileName = it.getString(index)
                        }
                    }
                }
            }
            if (fileName == null) {
                fileName = uri.path?.substringAfterLast('/')
            }
            return fileName
        }

        fun getFileSizeFromUri(context: Context, uri: android.net.Uri): Long {
            var size: Long = -1L
            if (uri.scheme == "content") {
                val cursor = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                cursor?.use {
                    if (it.moveToFirst()) {
                        val index = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (index != -1) {
                            size = it.getLong(index)
                        }
                    }
                }
            }
            return size
        }

        fun calculateSha256(context: Context, uri: android.net.Uri): String {
            return try {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (stream.read(buffer).also { read = it } != -1) {
                        digest.update(buffer, 0, read)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
            }
        }
    }
}
