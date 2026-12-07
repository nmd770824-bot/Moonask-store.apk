package com.example.data.firebase

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.example.data.auth.AdminAuthProvider
import com.example.data.auth.AdminRecord
import com.example.data.auth.AuthSecurityManager
import com.example.data.model.AdminAction
import com.example.data.model.AgentAuditEntry
import com.example.data.model.AiAgentConfigSummary
import com.example.data.model.AppRelease
import com.example.data.model.AppReel
import com.example.data.model.AppReport
import com.example.data.model.AppReview
import com.example.data.model.AppVersionEntry
import com.example.data.model.DeveloperProfile
import com.example.data.model.DownloadRecord
import com.example.data.model.ErrorLogEntry
import com.example.data.model.InstallationRecord
import com.example.data.model.PendingCodeFixPrompt
import com.example.data.model.PublicationStatus
import com.example.data.model.ReelComment
import com.example.data.model.RemoteStoreConfig
import com.example.data.model.SelfUpdateStatus
import com.example.data.model.StoreApp
import com.example.data.model.StoreReleaseHistoryEntry
import com.example.data.model.StoreSelfUpdate
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Cloud Firestore data layer for MoonAsk Store on project moonask-store-sk6492.
 * Supports real-time snapshot listeners and CRUD across:
 * users/{uid}, admins/{uid}, developers/{developerId}, apps/{appId},
 * apps/{appId}/releases/{releaseId}, app_releases/{releaseId},
 * installations/{installationId}, downloads/{downloadId},
 * reviews/{reviewId}, reports/{reportId}, admin_actions/{actionId},
 * store_config/android_production, and store_releases/{releaseId}.
 */
object FirebaseStoreService {
    private const val TAG = "FirebaseStoreService"

    // =========================================================================
    // USERS & ADMINS
    // =========================================================================

    suspend fun upsertUserDocument(
        user: UserAccount,
        context: Context? = null,
        isNewLogin: Boolean = true
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (user.uid.isBlank() || user.role == UserRole.GUEST) return Result.success(Unit)
        return try {
            val now = System.currentTimeMillis()
            val normalizedEmail = user.email.trim().lowercase()
            val isSuperAdminAccount = AuthSecurityManager.isSuperAdminEmail(normalizedEmail)
            val docRef = db.collection("users").document(user.uid)
            val existingSnap = runCatching { docRef.get().awaitResult() }.getOrNull()
            val existsInCloud = existingSnap?.exists() == true

            val data = hashMapOf<String, Any?>(
                "uid" to user.uid,
                "name" to user.displayName.ifBlank { user.firstName },
                "displayName" to user.displayName,
                "firstName" to user.firstName,
                "username" to user.username,
                "email" to normalizedEmail,
                "photoURL" to user.photoUrl,
                "photoUrl" to user.photoUrl,
                "phoneNumber" to user.phoneNumber,
                "mobileNumber" to user.mobileNumber.ifBlank { user.phoneNumber },
                "age" to user.age,
                "authProvider" to user.authProvider,
                "isEmailVerified" to user.isEmailVerified,
                "isPhoneVerified" to user.isPhoneVerified,
                "accountStatus" to if (user.isBlocked) "BLOCKED" else "ACTIVE",
                "updatedAt" to now
            )

            // Write role and initial privilege/reputation fields ONLY on first sign-in create (or for Super Admins)
            if (!existsInCloud || isSuperAdminAccount) {
                val resolvedRole = when {
                    isSuperAdminAccount && user.role == UserRole.SUPER_ADMIN -> UserRole.SUPER_ADMIN.name
                    !existsInCloud -> UserRole.USER.name
                    else -> user.role.name
                }
                data["role"] = resolvedRole
                data["isBlocked"] = user.isBlocked
                data["hasFreeUpload"] = user.hasFreeUpload
                data["reputationPoints"] = user.reputationPoints
                data["isTrustedReviewer"] = user.isTrustedReviewer
                if (!existsInCloud) {
                    data["createdAt"] = user.registeredAt
                }
            }
            if (isNewLogin) {
                data["lastLogin"] = now
            }
            docRef.set(data.filterValues { it != null }, SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "upsertUserDocument failed for ${user.uid}: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun fetchUserDocument(uid: String, context: Context? = null): UserAccount? {
        val db = FirebaseStoreManager.firestoreOrNull(context) ?: return null
        return runCatching {
            val doc = db.collection("users").document(uid).get().awaitResult()
            if (doc.exists()) docToUserAccount(doc) else null
        }.getOrNull()
    }

    fun observeAllUsers(context: Context? = null): Flow<List<UserAccount>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg: ListenerRegistration = db.collection("users")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w(TAG, "users snapshot error: ${err.message}")
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { docToUserAccount(it) }.orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    suspend fun syncAdminDocument(
        user: UserAccount,
        permissions: List<String> = AdminAuthProvider.SUPER_ADMIN_PERMISSIONS,
        grantedBy: String = user.email,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (user.uid.isBlank()) return Result.failure(IllegalArgumentException("Admin UID required."))
        return try {
            val now = System.currentTimeMillis()
            val payload = mapOf(
                "id" to user.uid,
                "uid" to user.uid,
                "email" to user.email.trim().lowercase(),
                "displayName" to user.displayName,
                "role" to user.role.name,
                "active" to !user.isBlocked,
                "revoked" to false,
                "permissions" to permissions,
                "grantedBy" to grantedBy.trim().lowercase(),
                "createdAt" to user.registeredAt,
                "updatedAt" to now
            )
            db.collection("admins").document(user.uid)
                .set(payload, SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "syncAdminDocument failed: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun revokeAdminDocument(uid: String, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            db.collection("admins").document(uid)
                .set(
                    mapOf(
                        "active" to false,
                        "revoked" to true,
                        "updatedAt" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                ).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    data class UserSessionControlSnapshot(
        val exists: Boolean,
        val isBlocked: Boolean = false,
        val forceLogoutAtMs: Long = 0L,
        val reason: String = ""
    )

    fun observeUserSessionControl(
        uid: String,
        context: Context? = null
    ): Flow<UserSessionControlSnapshot> = callbackFlow {
        val cleanUid = uid.trim()
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null || cleanUid.isBlank()) {
            close()
            return@callbackFlow
        }
        var seenExisting = false
        val reg: ListenerRegistration = db.collection("users").document(cleanUid)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w(TAG, "observeUserSessionControl error for $cleanUid: ${err.message}")
                    return@addSnapshotListener
                }
                if (snap == null || !snap.exists()) {
                    if (seenExisting) {
                        trySend(UserSessionControlSnapshot(exists = false, isBlocked = true, forceLogoutAtMs = System.currentTimeMillis(), reason = "Account deleted by administrator"))
                    }
                    return@addSnapshotListener
                }
                seenExisting = true
                val blocked = snap.getBoolean("isBlocked") == true ||
                    snap.getString("accountStatus").equals("BLOCKED", ignoreCase = true)
                val forceAt = snap.getLong("forceLogoutAt") ?: snap.getLong("sessionRevokedAt") ?: 0L
                val reason = snap.getString("forceLogoutReason").orEmpty()
                trySend(
                    UserSessionControlSnapshot(
                        exists = true,
                        isBlocked = blocked,
                        forceLogoutAtMs = forceAt,
                        reason = reason
                    )
                )
            }
        awaitClose { reg.remove() }
    }

    suspend fun markUserForceLoggedOut(
        uid: String,
        forcedByEmail: String,
        reason: String = "Session terminated by Super Admin",
        context: Context? = null
    ): Result<Long> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return Result.failure(IllegalArgumentException("Target UID is required."))
        return try {
            val now = System.currentTimeMillis()
            db.collection("users").document(cleanUid)
                .set(
                    mapOf(
                        "forceLogoutAt" to now,
                        "sessionRevokedAt" to now,
                        "forcedLogoutBy" to forcedByEmail.trim().lowercase(),
                        "forceLogoutReason" to reason,
                        "updatedAt" to now
                    ),
                    SetOptions.merge()
                )
                .awaitResult()
            Result.success(now)
        } catch (t: Throwable) {
            Log.w(TAG, "markUserForceLoggedOut failed for $cleanUid: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun deleteUserDocument(
        uid: String,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return Result.failure(IllegalArgumentException("Target UID is required."))
        return try {
            db.collection("users").document(cleanUid).delete().awaitResult()
            runCatching { db.collection("developers").document(cleanUid).delete().awaitResult() }
            runCatching { db.collection("admins").document(cleanUid).delete().awaitResult() }
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "deleteUserDocument failed for $cleanUid: ${t.message}")
            Result.failure(t)
        }
    }

    fun observeAllAdmins(context: Context? = null): Flow<List<AdminRecord>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("admins").addSnapshotListener { snap, err ->
            if (err != null) {
                Log.w(TAG, "admins snapshot error: ${err.message}")
                return@addSnapshotListener
            }
            val list = snap?.documents?.mapNotNull { docToAdminRecord(it) }.orEmpty()
            trySend(list)
        }
        awaitClose { reg.remove() }
    }

    // =========================================================================
    // DEVELOPERS
    // =========================================================================

    suspend fun upsertDeveloperDocument(
        dev: DeveloperProfile,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val payload = mapOf(
                "id" to dev.id,
                "userId" to dev.userId,
                "name" to dev.developerName,
                "developerName" to dev.developerName,
                "organizationName" to dev.organizationName,
                "email" to dev.contactEmail,
                "contactEmail" to dev.contactEmail,
                "contactPhone" to dev.contactPhone,
                "websiteUrl" to dev.websiteUrl,
                "privacyPolicyUrl" to dev.privacyPolicyUrl,
                "bio" to dev.bio,
                "developerStatus" to if (dev.isVerified) "VERIFIED" else "ACTIVE",
                "isVerified" to dev.isVerified,
                "usedStorageBytes" to dev.usedStorageBytes,
                "totalApps" to dev.totalApps,
                "createdAt" to dev.createdAt,
                "updatedAt" to System.currentTimeMillis()
            )
            db.collection("developers").document(dev.id)
                .set(payload, SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun observeDevelopers(context: Context? = null): Flow<List<DeveloperProfile>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("developers").addSnapshotListener { snap, err ->
            if (err != null) {
                Log.w(TAG, "developers snapshot error: ${err.message}")
                return@addSnapshotListener
            }
            val list = snap?.documents?.mapNotNull { docToDeveloper(it) }.orEmpty()
            trySend(list)
        }
        awaitClose { reg.remove() }
    }

    // =========================================================================
    // APPS & RELEASES
    // =========================================================================

    suspend fun upsertAppAndRelease(
        app: StoreApp,
        release: AppRelease? = null,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val now = System.currentTimeMillis()
            val appDoc = hashMapOf<String, Any?>(
                "id" to app.id,
                "appName" to app.name,
                "name" to app.name,
                "packageName" to app.packageName,
                "developerId" to app.developerUid,
                "developerUid" to app.developerUid,
                "developerName" to app.developerName,
                "developerEmail" to app.developerEmail,
                "description" to app.fullDescription,
                "shortDescription" to app.shortDescription,
                "fullDescription" to app.fullDescription,
                "category" to app.categoryId,
                "categoryId" to app.categoryId,
                "iconURL" to app.iconUrl,
                "iconUrl" to app.iconUrl,
                "screenshots" to app.screenshots,
                "status" to app.publicationStatus.name.lowercase(),
                "publicationStatus" to app.publicationStatus.name,
                "isVisible" to app.isVisible,
                "isFeatured" to app.isFeatured,
                "isEditorChoice" to app.isEditorChoice,
                "isUserUploaded" to app.isUserUploaded,
                "isAdminSpecial" to app.isAdminSpecial,
                "specialAccessPasscode" to app.specialAccessPasscode,
                "isDemoCatalog" to app.isDemoCatalog,
                "versionName" to app.versionName,
                "versionCode" to app.versionCode,
                "latestPublishedVersionCode" to app.latestPublishedVersionCode,
                "whatsNew" to app.whatsNew,
                "minSdk" to app.minSdk,
                "targetSdk" to app.targetSdk,
                "minAndroidVersion" to app.minAndroidVersion,
                "targetAndroidVersion" to app.targetAndroidVersion,
                "permissions" to app.permissions,
                "supportedArchitectures" to app.supportedArchitectures,
                "apkUrl" to app.apkDownloadUrl,
                "apkDownloadURL" to app.apkDownloadUrl,
                "apkDownloadUrl" to app.apkDownloadUrl,
                "apkStoragePath" to app.apkStoragePath,
                "storagePath" to app.storagePath,
                "storageBucket" to app.storageBucket,
                "storageProvider" to app.storageProvider,
                "storageType" to app.storageType,
                "driveFileId" to app.driveFileId,
                "driveOwnerEmail" to app.driveOwnerEmail,
                "apkFileName" to app.apkFileName,
                "fileSize" to app.fileSizeBytes,
                "fileSizeBytes" to app.fileSizeBytes,
                "sizeMb" to app.sizeMb,
                "sha256" to app.sha256Checksum,
                "sha256Checksum" to app.sha256Checksum,
                "signingCertSha256" to app.signingCertSha256,
                "signingSchemes" to app.signingSchemes,
                "currentReleaseId" to app.currentReleaseId,
                "rejectionReason" to app.rejectionReason,
                "privacyPolicyUrl" to app.privacyPolicyUrl,
                "websiteUrl" to app.websiteUrl,
                "supportEmail" to app.supportEmail,
                "rating" to app.rating,
                "reviewCount" to app.reviewCount,
                "downloadCount" to app.downloadCount,
                "malwareScanStatus" to app.malwareScanStatus,
                "malwareScanReport" to app.malwareScanReport,
                "apkMetadataVerified" to app.apkMetadataVerified,
                "createdAt" to app.submittedAt,
                "submittedAt" to app.submittedAt,
                "publishedAt" to app.publishedAt,
                "updatedAt" to now
            )
            db.collection("apps").document(app.id)
                .set(appDoc.filterValues { it != null }, SetOptions.merge())
                .awaitResult()

            if (release != null) {
                val relDoc = mapOf(
                    "id" to release.id,
                    "appId" to release.appId,
                    "appName" to release.appName.ifBlank { app.name },
                    "developerId" to release.developerId,
                    "packageName" to release.packageName,
                    "versionName" to release.versionName,
                    "versionCode" to release.versionCode,
                    "apkStoragePath" to release.resolvedStoragePath,
                    "storagePath" to release.resolvedStoragePath,
                    "storageBucket" to release.storageBucket,
                    "storageProvider" to app.storageProvider,
                    "storageType" to release.storageType,
                    "driveFileId" to release.driveFileId.ifBlank { app.driveFileId },
                    "driveOwnerEmail" to release.driveOwnerEmail.ifBlank { app.driveOwnerEmail },
                    "apkDownloadURL" to release.apkUrl,
                    "apkUrl" to release.apkUrl,
                    "fileSize" to release.resolvedFileSizeBytes,
                    "fileSizeBytes" to release.resolvedFileSizeBytes,
                    "sizeMb" to release.sizeMb,
                    "sha256" to release.resolvedSha256,
                    "signingCertSha256" to release.resolvedSigningCertSha256,
                    "signingSchemes" to release.signingSchemes,
                    "minSdk" to release.minSdk,
                    "targetSdk" to release.targetSdk,
                    "minAndroidVersion" to app.minAndroidVersion,
                    "architecture" to release.supportedArchitectures.joinToString(", "),
                    "supportedArchitectures" to release.supportedArchitectures,
                    "permissions" to release.permissions,
                    "releaseNotes" to release.releaseNotes,
                    "status" to release.status.name,
                    "rejectionReason" to release.rejectionReason,
                    "reviewedBy" to release.reviewedBy,
                    "apkFileName" to release.apkFileName,
                    "malwareScanStatus" to release.malwareScanStatus,
                    "malwareScanReport" to release.malwareScanReport,
                    "apkMetadataVerified" to release.apkMetadataVerified,
                    "createdAt" to release.submittedAt,
                    "submittedAt" to release.submittedAt,
                    "publishedAt" to release.publishedAt,
                    "updatedAt" to now
                )
                db.collection("apps").document(app.id)
                    .collection("releases").document(release.id)
                    .set(relDoc, SetOptions.merge())
                    .awaitResult()
                db.collection("app_releases").document(release.id)
                    .set(relDoc, SetOptions.merge())
                    .awaitResult()
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "upsertAppAndRelease failed for ${app.id}: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun deleteAppDocument(appId: String, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            db.collection("apps").document(appId).delete().awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun observeApps(
        context: Context? = null,
        currentUid: String = "",
        isAdmin: Boolean = false
    ): Flow<List<StoreApp>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val cleanUid = currentUid.trim()
        val registrations = mutableListOf<ListenerRegistration>()
        val buckets = linkedMapOf<String, List<StoreApp>>()

        fun emitMerged() {
            val merged = linkedMapOf<String, StoreApp>()
            buckets.values.flatten().forEach { app ->
                val existing = merged[app.id]
                if (existing == null || app.submittedAt >= existing.submittedAt) {
                    merged[app.id] = app
                }
            }
            trySend(merged.values.toList())
        }

        if (isAdmin) {
            registrations += db.collection("apps").addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w(TAG, "admin apps snapshot error: ${err.message}")
                    return@addSnapshotListener
                }
                buckets["admin"] = snap?.documents?.mapNotNull { docToStoreApp(it) }.orEmpty()
                emitMerged()
            }
        } else {
            registrations += db.collection("apps")
                .whereIn("publicationStatus", listOf("PUBLISHED", "APPROVED"))
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        Log.w(TAG, "public status apps snapshot error: ${err.message}")
                        return@addSnapshotListener
                    }
                    buckets["public_status"] = snap?.documents?.mapNotNull { docToStoreApp(it) }.orEmpty()
                    emitMerged()
                }
            registrations += db.collection("apps")
                .whereEqualTo("isVisible", true)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        Log.w(TAG, "public visible apps snapshot error: ${err.message}")
                        return@addSnapshotListener
                    }
                    buckets["public_visible"] = snap?.documents?.mapNotNull { docToStoreApp(it) }.orEmpty()
                    emitMerged()
                }
            if (cleanUid.isNotBlank()) {
                registrations += db.collection("apps")
                    .whereEqualTo("developerId", cleanUid)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            Log.w(TAG, "owner(developerId) apps snapshot error: ${err.message}")
                            return@addSnapshotListener
                        }
                        buckets["owner_id"] = snap?.documents?.mapNotNull { docToStoreApp(it) }.orEmpty()
                        emitMerged()
                    }
                registrations += db.collection("apps")
                    .whereEqualTo("developerUid", cleanUid)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            Log.w(TAG, "owner(developerUid) apps snapshot error: ${err.message}")
                            return@addSnapshotListener
                        }
                        buckets["owner_uid"] = snap?.documents?.mapNotNull { docToStoreApp(it) }.orEmpty()
                        emitMerged()
                    }
            }
        }
        awaitClose { registrations.forEach { runCatching { it.remove() } } }
    }

    suspend fun fetchAllAppsOnce(
        context: Context? = null,
        currentUid: String = "",
        isAdmin: Boolean = false
    ): Result<List<StoreApp>> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            if (isAdmin) {
                val snap = db.collection("apps").get().awaitResult()
                Result.success(snap.documents.mapNotNull { docToStoreApp(it) })
            } else {
                val cleanUid = currentUid.trim()
                val queries = mutableListOf<Query>(
                    db.collection("apps").whereIn("publicationStatus", listOf("PUBLISHED", "APPROVED")),
                    db.collection("apps").whereEqualTo("isVisible", true)
                )
                if (cleanUid.isNotBlank()) {
                    queries += db.collection("apps").whereEqualTo("developerId", cleanUid)
                    queries += db.collection("apps").whereEqualTo("developerUid", cleanUid)
                }
                val merged = linkedMapOf<String, StoreApp>()
                var anySuccess = false
                var lastErr: Throwable? = null
                for (q in queries) {
                    try {
                        val snap = q.get().awaitResult()
                        anySuccess = true
                        snap.documents.mapNotNull { docToStoreApp(it) }.forEach { app ->
                            merged[app.id] = app
                        }
                    } catch (t: Throwable) {
                        lastErr = t
                        Log.w(TAG, "scoped apps fetch warning: ${t.message}")
                    }
                }
                if (anySuccess) {
                    Result.success(merged.values.toList())
                } else {
                    Result.failure(lastErr ?: IllegalStateException("Failed to fetch Store apps."))
                }
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun fetchAppMetadataForDownload(
        appId: String,
        context: Context? = null
    ): Result<StoreApp?> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (appId.isBlank()) return Result.success(null)
        return try {
            val doc = db.collection("apps").document(appId).get().awaitResult(8_000L)
            if (!doc.exists()) return Result.success(null)
            Result.success(docToStoreApp(doc))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun observeAppReleases(
        context: Context? = null,
        isSignedIn: Boolean = false,
        isAdmin: Boolean = false
    ): Flow<List<AppRelease>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val query: Query = if (isAdmin || isSignedIn) {
            db.collection("app_releases")
        } else {
            db.collection("app_releases")
                .whereIn("status", listOf("PUBLISHED", "APPROVED", "published", "approved"))
        }
        val reg = query.addSnapshotListener { snap, err ->
            if (err != null) {
                Log.w(TAG, "app_releases snapshot error: ${err.message}")
                return@addSnapshotListener
            }
            val releases = snap?.documents?.mapNotNull { docToAppRelease(it) }.orEmpty()
            trySend(releases)
        }
        awaitClose { reg.remove() }
    }

    // =========================================================================
    // INSTALLATIONS, DOWNLOADS, REVIEWS, REPORTS, AUDIT LOGS, SELF-UPDATE
    // =========================================================================

    suspend fun upsertInstallation(
        record: InstallationRecord,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            val payload = mapOf(
                "id" to record.id,
                "userId" to record.userId,
                "appId" to record.appId,
                "releaseId" to record.releaseId,
                "packageName" to record.packageName,
                "deviceName" to deviceName,
                "deviceId" to record.deviceId,
                "appVersion" to record.installedVersionName,
                "installedVersionCode" to record.installedVersionCode,
                "status" to record.status,
                "lastSeen" to System.currentTimeMillis(),
                "updatedAt" to record.updatedAt
            )
            db.collection("installations").document(record.id)
                .set(payload, SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun recordDownload(
        record: DownloadRecord,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val payload = mapOf(
                "id" to record.id,
                "appId" to record.appId,
                "releaseId" to record.releaseId,
                "userId" to record.userId,
                "packageName" to record.packageName,
                "versionCode" to record.versionCode,
                "versionName" to record.versionName,
                "deviceModel" to record.deviceModel,
                "status" to record.status,
                "sha256" to record.sha256,
                "fileSizeBytes" to record.fileSizeBytes,
                "downloadedAt" to record.downloadedAt
            )
            db.collection("downloads").document(record.id).set(payload, SetOptions.merge()).awaitResult()
            runCatching {
                db.collection("apps").document(record.appId)
                    .update("installStarted", FieldValue.increment(1L)).awaitResult()
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun incrementAppInstallStarted(
        appId: String,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            db.collection("apps").document(appId)
                .set(mapOf("installStarted" to FieldValue.increment(1L)), SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun recordCompletedAppInstall(
        appId: String,
        userId: String,
        dateKey: String,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val now = System.currentTimeMillis()
            val appRef = db.collection("apps").document(appId)
            val dayRef = appRef.collection("installsByDay").document(dateKey)
            appRef.set(
                mapOf(
                    "installCompleted" to FieldValue.increment(1L),
                    "downloadCount" to FieldValue.increment(1L),
                    "updatedAt" to now
                ),
                SetOptions.merge()
            ).awaitResult()
            dayRef.set(
                mapOf(
                    "date" to dateKey,
                    "count" to FieldValue.increment(1L),
                    "updatedAt" to now
                ),
                SetOptions.merge()
            ).awaitResult()
            if (userId.isNotBlank() && !userId.startsWith("guest", ignoreCase = true)) {
                val uniqueRef = appRef.collection("uniqueInstalls").document(userId)
                runCatching {
                    db.runTransaction { tx ->
                        val snap = tx.get(uniqueRef)
                        if (!snap.exists()) {
                            tx.set(uniqueRef, mapOf("uid" to userId, "installedAt" to now))
                            tx.set(appRef, mapOf("uniqueInstallsCount" to FieldValue.increment(1L)), SetOptions.merge())
                        }
                    }.awaitResult()
                }
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun fetchDeveloperInstallsByDay(
        appIds: List<String>,
        sinceDateKey: String,
        context: Context? = null
    ): Map<String, Int> {
        val db = FirebaseStoreManager.firestoreOrNull(context) ?: return emptyMap()
        if (appIds.isEmpty()) return emptyMap()
        val totals = mutableMapOf<String, Int>()
        for (appId in appIds.distinct()) {
            runCatching {
                val snap = db.collection("apps").document(appId)
                    .collection("installsByDay")
                    .whereGreaterThanOrEqualTo("date", sinceDateKey)
                    .get()
                    .awaitResult()
                snap.documents.forEach { doc ->
                    val dateStr = (doc.getString("date") ?: doc.id).trim()
                    val count = (doc.getLong("count") ?: 0L).toInt().coerceAtLeast(0)
                    if (dateStr.isNotBlank()) {
                        totals[dateStr] = (totals[dateStr] ?: 0) + count
                    }
                }
            }
        }
        return totals
    }

    suspend fun upsertReview(review: AppReview, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val payload = mapOf(
                "id" to review.id,
                "appId" to review.appId,
                "userId" to review.userId,
                "authorName" to review.authorName,
                "rating" to review.rating,
                "comment" to review.comment,
                "date" to review.date,
                "createdAt" to review.createdAt,
                "authorReputationPoints" to review.authorReputationPoints,
                "isAuthorTrustedReviewer" to review.isAuthorTrustedReviewer,
                "helpfulCount" to review.helpfulCount,
                "upvoterUids" to review.upvoterUids
            )
            db.collection("reviews").document(review.id).set(payload, SetOptions.merge()).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun upvoteReview(
        reviewId: String,
        voterUid: String,
        authorUid: String,
        pointsAwarded: Int = 10,
        trustedThreshold: Int = 50,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val revRef = db.collection("reviews").document(reviewId)
            db.runTransaction { tx ->
                val snap = tx.get(revRef)
                val upvoters = (snap.get("upvoterUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty().toMutableList()
                if (!upvoters.contains(voterUid)) {
                    upvoters.add(voterUid)
                    val newCount = (snap.getLong("helpfulCount") ?: 0L) + 1L
                    tx.set(revRef, mapOf("upvoterUids" to upvoters, "helpfulCount" to newCount), SetOptions.merge())
                }
            }.awaitResult()
            if (authorUid.isNotBlank() && authorUid != voterUid && !authorUid.startsWith("guest")) {
                val userRef = db.collection("users").document(authorUid)
                runCatching {
                    db.runTransaction { tx ->
                        val uSnap = tx.get(userRef)
                        if (uSnap.exists()) {
                            val newPoints = (uSnap.getLong("reputationPoints") ?: 0L).toInt() + pointsAwarded
                            tx.set(
                                userRef,
                                mapOf(
                                    "reputationPoints" to newPoints,
                                    "isTrustedReviewer" to (newPoints >= trustedThreshold),
                                    "updatedAt" to System.currentTimeMillis()
                                ),
                                SetOptions.merge()
                            )
                        }
                    }.awaitResult()
                }
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun observeReviews(context: Context? = null): Flow<List<AppReview>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("reviews").addSnapshotListener { snap, err ->
            if (err != null) return@addSnapshotListener
            val list = snap?.documents?.mapNotNull { doc ->
                val appId = doc.getString("appId").orEmpty()
                if (appId.isBlank()) return@mapNotNull null
                val upvoters = (doc.get("upvoterUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                AppReview(
                    id = doc.getString("id") ?: doc.id,
                    appId = appId,
                    userId = doc.getString("userId").orEmpty(),
                    authorName = doc.getString("authorName").orEmpty(),
                    rating = (doc.getLong("rating") ?: 5L).toInt(),
                    comment = doc.getString("comment").orEmpty(),
                    date = doc.getString("date").orEmpty(),
                    createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
                    authorReputationPoints = (doc.getLong("authorReputationPoints") ?: 0L).toInt(),
                    isAuthorTrustedReviewer = doc.getBoolean("isAuthorTrustedReviewer") ?: false,
                    helpfulCount = (doc.getLong("helpfulCount") ?: upvoters.size.toLong()).toInt(),
                    upvoterUids = upvoters
                )
            }.orEmpty()
            trySend(list)
        }
        awaitClose { reg.remove() }
    }

    suspend fun upsertReport(report: AppReport, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val payload = mapOf(
                "id" to report.id,
                "appId" to report.appId,
                "appName" to report.appName,
                "userId" to report.reporterUid,
                "reporterUid" to report.reporterUid,
                "reason" to report.reason,
                "description" to report.description,
                "status" to report.status,
                "createdAt" to report.date
            )
            db.collection("reports").document(report.id).set(payload, SetOptions.merge()).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun observeReports(context: Context? = null): Flow<List<AppReport>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("reports").addSnapshotListener { snap, err ->
            if (err != null) return@addSnapshotListener
            val list = snap?.documents?.mapNotNull { doc ->
                val appId = doc.getString("appId").orEmpty()
                if (appId.isBlank()) return@mapNotNull null
                AppReport(
                    id = doc.getString("id") ?: doc.id,
                    appId = appId,
                    appName = doc.getString("appName").orEmpty(),
                    reporterUid = doc.getString("reporterUid") ?: doc.getString("userId").orEmpty(),
                    reason = doc.getString("reason").orEmpty(),
                    description = doc.getString("description").orEmpty(),
                    status = doc.getString("status") ?: "PENDING",
                    date = doc.getLong("createdAt") ?: System.currentTimeMillis()
                )
            }.orEmpty()
            trySend(list)
        }
        awaitClose { reg.remove() }
    }

    suspend fun logAdminAction(action: AdminAction, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val payload = mapOf(
                "id" to action.id,
                "adminId" to action.adminId,
                "adminEmail" to action.adminEmail,
                "actionType" to action.actionType,
                "targetType" to action.targetType,
                "targetId" to action.targetId,
                "previousStatus" to action.previousStatus,
                "newStatus" to action.newStatus,
                "notes" to action.notes,
                "createdAt" to action.createdAt
            )
            db.collection("admin_actions").document(action.id)
                .set(payload, SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun upsertStoreSelfUpdate(
        update: StoreSelfUpdate,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val now = System.currentTimeMillis()
            val payload = mapOf(
                "versionName" to update.latestVersionName,
                "latestVersionName" to update.latestVersionName,
                "versionCode" to update.latestVersionCode,
                "latestVersionCode" to update.latestVersionCode,
                "apkUrl" to update.apkDownloadUrl,
                "apkDownloadUrl" to update.apkDownloadUrl,
                "sizeBytes" to update.apkFileSize,
                "apkFileSize" to update.apkFileSize,
                "sha256" to update.apkSha256,
                "apkSha256" to update.apkSha256,
                "releaseNotes" to update.releaseNotes,
                "changelog" to update.releaseNotes,
                "publishedAt" to (update.publishedAt.takeIf { it > 0L } ?: now),
                "status" to update.status.ifBlank { "published" }.lowercase(),
                "createdAt" to update.createdAt,
                "createdBy" to update.createdBy,
                "isMandatory" to update.isMandatory,
                "forceUpdate" to update.isMandatory,
                "minSupportedVersionCode" to update.minSupportedVersionCode,
                "isBroken" to update.isBroken,
                "brokenReason" to update.brokenReason,
                "packageName" to update.packageName,
                "apkFileName" to update.apkFileName,
                "signingCertificateSha256" to update.signingCertificateSha256,
                "updatedAt" to now
            )
            val storeUpdateRef = db.collection("storeUpdates").document("latest")
            val releaseRef = if (update.latestVersionCode > 0) {
                db.collection("store_releases").document(update.latestVersionCode.toString())
            } else null

            db.runTransaction { tx ->
                if (releaseRef != null) {
                    tx.set(releaseRef, payload, SetOptions.merge())
                }
                tx.set(storeUpdateRef, payload, SetOptions.merge())
            }.awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun saveStoreSelfUpdateDraft(
        entry: StoreReleaseHistoryEntry,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val docId = if (entry.versionCode > 0) entry.versionCode.toString() else entry.releaseId.ifBlank { "draft_${System.currentTimeMillis()}" }
            val payload = mapOf(
                "releaseId" to entry.releaseId,
                "packageName" to entry.packageName,
                "versionCode" to entry.versionCode,
                "latestVersionCode" to entry.versionCode,
                "versionName" to entry.versionName,
                "latestVersionName" to entry.versionName,
                "apkStoragePath" to entry.apkStoragePath,
                "apkFileName" to entry.apkFileName,
                "apkFileSize" to entry.apkFileSize,
                "apkDownloadUrl" to entry.apkDownloadUrl,
                "apkSha256" to entry.apkSha256,
                "signingCertificateSha256" to entry.signingCertificateSha256,
                "releaseNotes" to entry.releaseNotes,
                "changelog" to entry.releaseNotes,
                "status" to entry.status.name.lowercase(),
                "isMandatory" to entry.isMandatory,
                "forceUpdate" to entry.isMandatory,
                "minSupportedVersionCode" to entry.minSupportedVersionCode,
                "isBroken" to entry.isBroken,
                "brokenReason" to entry.brokenReason,
                "createdAt" to entry.createdAt,
                "publishedAt" to entry.publishedAt,
                "createdBy" to entry.createdBy,
                "errorMessage" to entry.errorMessage,
                "updatedAt" to System.currentTimeMillis()
            )
            db.collection("store_releases").document(docId).set(payload, SetOptions.merge()).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun parseStoreUpdateDoc(doc: DocumentSnapshot?): StoreSelfUpdate? {
        if (doc == null || !doc.exists()) return null
        val versionCode = (doc.getLong("versionCode") ?: doc.getLong("latestVersionCode") ?: 0L).toInt()
        val versionName = doc.getString("versionName") ?: doc.getString("latestVersionName").orEmpty()
        val apkUrl = (doc.getString("apkUrl") ?: doc.getString("apkDownloadUrl")).orEmpty()
        val sizeBytes = doc.getLong("sizeBytes") ?: doc.getLong("apkFileSize") ?: 0L
        val sha256 = (doc.getString("sha256") ?: doc.getString("apkSha256")).orEmpty()
        if (versionCode <= 0 || apkUrl.isBlank()) return null
        return StoreSelfUpdate(
            latestVersionCode = versionCode,
            latestVersionName = versionName,
            apkDownloadUrl = apkUrl,
            apkStoragePath = doc.getString("apkStoragePath").orEmpty(),
            apkSha256 = sha256,
            releaseNotes = doc.getString("releaseNotes") ?: doc.getString("changelog").orEmpty(),
            status = doc.getString("status").orEmpty().ifBlank { "published" },
            createdAt = doc.getLong("createdAt") ?: 0L,
            publishedAt = doc.getLong("publishedAt") ?: 0L,
            createdBy = doc.getString("createdBy").orEmpty(),
            autoUpdateEnabled = doc.getBoolean("autoUpdateEnabled") ?: false,
            isMandatory = doc.getBoolean("isMandatory") ?: (doc.getBoolean("forceUpdate") ?: false),
            minSupportedVersionCode = (doc.getLong("minSupportedVersionCode") ?: 1L).toInt().coerceAtLeast(1),
            isBroken = doc.getBoolean("isBroken") ?: false,
            brokenReason = doc.getString("brokenReason").orEmpty(),
            packageName = doc.getString("packageName") ?: FirebaseStoreManager.PACKAGE_NAME,
            apkFileName = doc.getString("apkFileName") ?: "moonask-store.apk",
            apkFileSize = sizeBytes,
            signingCertificateSha256 = doc.getString("signingCertificateSha256").orEmpty()
        )
    }

    suspend fun fetchLatestStoreUpdate(context: Context? = null): StoreSelfUpdate? {
        val db = FirebaseStoreManager.firestoreOrNull(context) ?: return null
        return runCatching {
            val doc = db.collection("storeUpdates").document("latest").get().awaitResult()
            parseStoreUpdateDoc(doc)
        }.getOrNull()
    }

    fun observeStoreSelfUpdate(context: Context? = null): Flow<StoreSelfUpdate?> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val latestReg = db.collection("storeUpdates").document("latest")
            .addSnapshotListener { doc, err ->
                if (err != null) return@addSnapshotListener
                trySend(parseStoreUpdateDoc(doc))
            }
        awaitClose {
            latestReg.remove()
        }
    }

    fun observeStoreReleases(context: Context? = null): Flow<List<StoreReleaseHistoryEntry>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("store_releases")
            .orderBy("versionCode", Query.Direction.DESCENDING)
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val list = snap?.documents?.mapNotNull { doc ->
                    val verCode = (doc.getLong("versionCode") ?: doc.getLong("latestVersionCode") ?: 0L).toInt()
                    if (verCode <= 0) return@mapNotNull null
                    StoreReleaseHistoryEntry(
                        releaseId = doc.getString("releaseId") ?: "rel_v$verCode",
                        packageName = doc.getString("packageName") ?: FirebaseStoreManager.PACKAGE_NAME,
                        versionName = doc.getString("versionName") ?: doc.getString("latestVersionName").orEmpty(),
                        versionCode = verCode,
                        apkStoragePath = doc.getString("apkStoragePath").orEmpty(),
                        apkFileName = doc.getString("apkFileName") ?: "moonask-store.apk",
                        apkFileSize = doc.getLong("apkFileSize") ?: 0L,
                        apkDownloadUrl = doc.getString("apkDownloadUrl").orEmpty(),
                        apkSha256 = doc.getString("apkSha256").orEmpty(),
                        signingCertificateSha256 = doc.getString("signingCertificateSha256").orEmpty(),
                        releaseNotes = doc.getString("releaseNotes") ?: doc.getString("changelog").orEmpty(),
                        status = SelfUpdateStatus.fromRaw(doc.getString("status")),
                        isMandatory = doc.getBoolean("isMandatory") ?: (doc.getBoolean("forceUpdate") ?: false),
                        minSupportedVersionCode = (doc.getLong("minSupportedVersionCode") ?: 1L).toInt().coerceAtLeast(1),
                        isBroken = doc.getBoolean("isBroken") ?: false,
                        brokenReason = doc.getString("brokenReason").orEmpty(),
                        publishedAt = doc.getLong("publishedAt") ?: 0L,
                        createdAt = doc.getLong("createdAt") ?: 0L,
                        createdBy = doc.getString("createdBy").orEmpty(),
                        errorMessage = doc.getString("errorMessage").orEmpty()
                    )
                }.orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    suspend fun upsertErrorLog(entry: ErrorLogEntry, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val docId = entry.id.ifBlank { "err_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}" }
            val payload = mapOf(
                "id" to docId,
                "type" to entry.type,
                "httpStatus" to entry.httpStatus,
                "storagePath" to entry.storagePath,
                "versionCode" to entry.versionCode,
                "deviceInfo" to entry.deviceInfo,
                "appVersion" to entry.appVersion,
                "userId" to entry.userId,
                "message" to entry.message,
                "time" to entry.time,
                "resolved" to entry.resolved
            )
            db.collection("error_logs").document(docId).set(payload, SetOptions.merge()).awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun observeErrorLogs(context: Context? = null): Flow<List<ErrorLogEntry>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("error_logs")
            .orderBy("time", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val list = snap?.documents?.map { doc ->
                    ErrorLogEntry(
                        id = doc.getString("id") ?: doc.id,
                        type = doc.getString("type") ?: "download",
                        httpStatus = (doc.getLong("httpStatus") ?: 0L).toInt(),
                        storagePath = doc.getString("storagePath").orEmpty(),
                        versionCode = (doc.getLong("versionCode") ?: 0L).toInt(),
                        deviceInfo = doc.getString("deviceInfo").orEmpty(),
                        appVersion = doc.getString("appVersion").orEmpty(),
                        userId = doc.getString("userId").orEmpty(),
                        message = doc.getString("message").orEmpty(),
                        time = doc.getLong("time") ?: 0L,
                        resolved = doc.getBoolean("resolved") ?: false
                    )
                }.orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    fun observeRemoteConfig(context: Context? = null): Flow<RemoteStoreConfig> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("remote_config").document("store")
            .addSnapshotListener { doc, err ->
                if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
                trySend(
                    RemoteStoreConfig(
                        homeBannerText = doc.getString("homeBannerText").orEmpty(),
                        homeBannerEnabled = doc.getBoolean("homeBannerEnabled") ?: false,
                        maintenanceMode = doc.getBoolean("maintenanceMode") ?: false,
                        featuredAppId = doc.getString("featuredAppId").orEmpty(),
                        accentColorHex = doc.getString("accentColorHex") ?: "#00E5FF",
                        updatedAt = doc.getLong("updatedAt") ?: 0L
                    )
                )
            }
        awaitClose { reg.remove() }
    }

    fun observeAiAgentMeta(context: Context? = null): Flow<AiAgentConfigSummary> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("app_config").document("ai_agent_meta")
            .addSnapshotListener { doc, err ->
                if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
                trySend(
                    AiAgentConfigSummary(
                        provider = doc.getString("provider") ?: "Gemini",
                        model = doc.getString("model") ?: "gemini-2.5-flash",
                        maskedApiKey = doc.getString("maskedApiKey").orEmpty(),
                        hasApiKey = doc.getBoolean("hasApiKey") ?: false,
                        autoModeEnabled = doc.getBoolean("autoModeEnabled") ?: false,
                        requestsToday = (doc.getLong("requestsToday") ?: 0L).toInt(),
                        dailyRequestLimit = (doc.getLong("dailyRequestLimit") ?: 100L).toInt(),
                        tokensUsedToday = (doc.getLong("tokensUsedToday") ?: 0L).toInt(),
                        estimatedCostUsd = doc.getDouble("estimatedCostUsd") ?: 0.0,
                        updatedAt = doc.getLong("updatedAt") ?: 0L,
                        updatedBy = doc.getString("updatedBy").orEmpty()
                    )
                )
            }
        awaitClose { reg.remove() }
    }

    fun observeAgentAuditLogs(context: Context? = null): Flow<List<AgentAuditEntry>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("agent_audit_log")
            .orderBy("time", Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val list = snap?.documents?.map { doc ->
                    AgentAuditEntry(
                        id = doc.id,
                        who = doc.getString("who").orEmpty(),
                        what = doc.getString("what").orEmpty(),
                        toolName = doc.getString("toolName").orEmpty(),
                        beforeState = doc.getString("beforeState").orEmpty(),
                        afterState = doc.getString("afterState").orEmpty(),
                        time = doc.getLong("time") ?: 0L,
                        reversible = doc.getBoolean("reversible") ?: false,
                        undone = doc.getBoolean("undone") ?: false
                    )
                }.orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    @Suppress("UNCHECKED_CAST")
    fun observePendingCodeFixes(context: Context? = null): Flow<List<PendingCodeFixPrompt>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("pending_code_fixes")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(30)
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val list = snap?.documents?.map { doc ->
                    PendingCodeFixPrompt(
                        id = doc.id,
                        adminRequest = doc.getString("adminRequest").orEmpty(),
                        problem = doc.getString("problem").orEmpty(),
                        expectedBehavior = doc.getString("expectedBehavior").orEmpty(),
                        affectedFiles = (doc.get("affectedFiles") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty(),
                        testSteps = (doc.get("testSteps") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty(),
                        copyablePrompt = doc.getString("copyablePrompt").orEmpty(),
                        status = doc.getString("status") ?: "NEEDS_CODE_UPDATE",
                        createdAt = doc.getLong("createdAt") ?: 0L
                    )
                }.orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    // =========================================================================
    // MAPPERS
    // =========================================================================

    private fun docToUserAccount(doc: DocumentSnapshot): UserAccount? {
        val uid = doc.getString("uid")?.ifBlank { doc.id } ?: doc.id
        val email = doc.getString("email").orEmpty().trim().lowercase()
        val phone = doc.getString("phoneNumber").orEmpty().ifBlank { doc.getString("mobileNumber").orEmpty() }
        if (uid.isBlank() || (email.isBlank() && phone.isBlank())) return null
        val role = runCatching {
            UserRole.valueOf(doc.getString("role")?.uppercase() ?: "USER")
        }.getOrDefault(UserRole.USER)
        val displayName = doc.getString("displayName")
            ?: doc.getString("name")
            ?: email.substringBefore("@").ifBlank { "MoonAsk User" }
        return UserAccount(
            uid = uid,
            firstName = doc.getString("firstName").orEmpty().ifBlank { displayName.substringBefore(" ") },
            username = doc.getString("username").orEmpty(),
            mobileNumber = doc.getString("mobileNumber").orEmpty().ifBlank { phone },
            age = (doc.getLong("age") ?: 18L).toInt(),
            email = email,
            displayName = displayName,
            role = role,
            phoneNumber = phone,
            photoUrl = doc.getString("photoUrl").orEmpty().ifBlank { doc.getString("photoURL").orEmpty() },
            authProvider = doc.getString("authProvider").orEmpty().ifBlank { "EMAIL" },
            isPhoneVerified = doc.getBoolean("isPhoneVerified") ?: false,
            isEmailVerified = doc.getBoolean("isEmailVerified") ?: false,
            isBlocked = doc.getBoolean("isBlocked") ?: false,
            hasFreeUpload = doc.getBoolean("hasFreeUpload") ?: true,
            registeredAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
            reputationPoints = (doc.getLong("reputationPoints") ?: 0L).toInt(),
            isTrustedReviewer = doc.getBoolean("isTrustedReviewer") ?: false
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun docToAdminRecord(doc: DocumentSnapshot): AdminRecord? {
        val uid = doc.getString("uid")?.ifBlank { doc.id } ?: doc.id
        val email = doc.getString("email").orEmpty().trim().lowercase()
        if (uid.isBlank() && email.isBlank()) return null
        val perms = (doc.get("permissions") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        return AdminRecord(
            id = doc.getString("id") ?: doc.id,
            uid = uid,
            email = email,
            role = doc.getString("role") ?: "ADMIN",
            active = doc.getBoolean("active") ?: true,
            revoked = doc.getBoolean("revoked") ?: false,
            permissions = perms,
            grantedBy = doc.getString("grantedBy").orEmpty(),
            createdAtMs = doc.getLong("createdAt") ?: 0L,
            updatedAtMs = doc.getLong("updatedAt") ?: 0L
        )
    }

    private fun docToDeveloper(doc: DocumentSnapshot): DeveloperProfile? {
        val id = doc.getString("id")?.ifBlank { doc.id } ?: doc.id
        val name = doc.getString("developerName") ?: doc.getString("name").orEmpty()
        if (id.isBlank() || name.isBlank()) return null
        return DeveloperProfile(
            id = id,
            userId = doc.getString("userId").orEmpty(),
            developerName = name,
            organizationName = doc.getString("organizationName").orEmpty(),
            contactEmail = doc.getString("contactEmail") ?: doc.getString("email").orEmpty(),
            contactPhone = doc.getString("contactPhone").orEmpty(),
            websiteUrl = doc.getString("websiteUrl").orEmpty(),
            privacyPolicyUrl = doc.getString("privacyPolicyUrl").orEmpty(),
            bio = doc.getString("bio").orEmpty(),
            isVerified = doc.getBoolean("isVerified") ?: false,
            usedStorageBytes = doc.getLong("usedStorageBytes") ?: 0L,
            totalApps = (doc.getLong("totalApps") ?: 0L).toInt(),
            createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
            updatedAt = doc.getLong("updatedAt") ?: System.currentTimeMillis()
        )
    }

    @VisibleForTesting
    internal fun mapPublicationStatusString(raw: String?): PublicationStatus {
        return when (raw?.trim()?.uppercase().orEmpty()) {
            "PUBLISHED", "LIVE" -> PublicationStatus.PUBLISHED
            "APPROVED" -> PublicationStatus.APPROVED
            "DRAFT" -> PublicationStatus.DRAFT
            "REJECTED" -> PublicationStatus.REJECTED
            "SUSPENDED" -> PublicationStatus.SUSPENDED
            "CHANGES_REQUESTED" -> PublicationStatus.CHANGES_REQUESTED
            "PENDING", "PENDING_REVIEW" -> PublicationStatus.PENDING_REVIEW
            else -> PublicationStatus.PENDING_REVIEW
        }
    }

    @VisibleForTesting
    @Suppress("UNCHECKED_CAST")
    internal fun parseAppDocumentMap(docId: String, data: Map<String, Any?>): StoreApp? {
        fun str(vararg keys: String): String =
            keys.firstNotNullOfOrNull { (data[it] as? String)?.takeIf { s -> s.isNotBlank() } } ?: ""

        fun numLong(vararg keys: String): Long? =
            keys.firstNotNullOfOrNull { (data[it] as? Number)?.toLong() }

        fun numDouble(vararg keys: String): Double? =
            keys.firstNotNullOfOrNull { (data[it] as? Number)?.toDouble() }

        fun bool(vararg keys: String): Boolean? =
            keys.firstNotNullOfOrNull { data[it] as? Boolean }

        val id = str("id").ifBlank { docId }
        val name = str("name", "appName")
        val pkg = str("packageName")
        if (id.isBlank() || name.isBlank() || pkg.isBlank()) return null

        val rawStatus = str("publicationStatus", "status").ifBlank {
            if (bool("isVisible") == true) "PUBLISHED" else "PENDING_REVIEW"
        }
        val status = mapPublicationStatusString(rawStatus)
        val screenshots = (data["screenshots"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val permissions = (data["permissions"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val archs = (data["supportedArchitectures"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val rawApkUrl = str("apkDownloadUrl", "apkDownloadURL", "apkUrl")
        val apkUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(rawApkUrl)
        val storagePath = str("storagePath", "apkStoragePath", "storageBucketKey")
        val vName = str("versionName").ifBlank { "1.0.0" }
        val vCode = (numLong("versionCode") ?: 1L).toInt().coerceAtLeast(1)
        val sizeBytes = numLong("fileSizeBytes", "fileSize", "sizeBytes") ?: 0L
        val sha256 = str("sha256Checksum", "sha256")
        val sizeMb = numDouble("sizeMb")?.toFloat() ?: (sizeBytes / (1024f * 1024f))
        val effectiveVisible = bool("isVisible")
            ?: (status == PublicationStatus.PUBLISHED || status == PublicationStatus.APPROVED)

        return StoreApp(
            id = id,
            name = name,
            packageName = pkg,
            categoryId = str("categoryId", "category").ifBlank { "tools" },
            shortDescription = str("shortDescription").ifBlank { str("description").take(120) },
            fullDescription = str("fullDescription", "description"),
            iconUrl = str("iconUrl", "iconURL"),
            screenshots = screenshots,
            developerName = str("developerName").ifBlank { "MoonAsk Developer" },
            developerUid = str("developerUid", "developerId"),
            developerEmail = str("developerEmail"),
            rating = (numDouble("rating") ?: 4.5).toFloat(),
            reviewCount = (numLong("reviewCount") ?: 0L).toInt(),
            downloadCount = (numLong("downloadCount", "downloadsCount", "downloads") ?: 0L).toInt(),
            sizeMb = sizeMb,
            versionName = vName,
            versionCode = vCode,
            whatsNew = str("whatsNew"),
            minAndroidVersion = str("minAndroidVersion").ifBlank { "Android 7.0 (API 24)" },
            targetAndroidVersion = str("targetAndroidVersion").ifBlank { "Android 15 (API 35)" },
            permissions = permissions,
            apkDownloadUrl = apkUrl,
            sha256Checksum = sha256,
            isFeatured = bool("isFeatured") ?: false,
            isEditorChoice = bool("isEditorChoice") ?: false,
            publicationStatus = status,
            rejectionReason = str("rejectionReason"),
            privacyPolicyUrl = str("privacyPolicyUrl").ifBlank { "https://moonask.store/privacy" },
            websiteUrl = str("websiteUrl").ifBlank { "https://moonask.store" },
            supportEmail = str("supportEmail").ifBlank { "support@moonask.store" },
            submittedAt = numLong("submittedAt", "createdAt") ?: System.currentTimeMillis(),
            isUserUploaded = bool("isUserUploaded") ?: true,
            isAdminSpecial = bool("isAdminSpecial") ?: false,
            specialAccessPasscode = str("specialAccessPasscode"),
            storageBucket = str("storageBucket").ifBlank { "direct-https" },
            storagePath = storagePath,
            storageBucketKey = storagePath,
            fileSizeBytes = sizeBytes,
            currentReleaseId = str("currentReleaseId"),
            storageProvider = str("storageProvider").ifBlank { "MoonAsk Direct HTTPS" },
            versionHistory = listOf(
                AppVersionEntry(
                    versionName = vName,
                    versionCode = vCode,
                    releaseNotes = str("whatsNew"),
                    releaseDate = numLong("updatedAt") ?: System.currentTimeMillis(),
                    sizeMb = sizeMb,
                    apkDownloadUrl = apkUrl,
                    sha256Checksum = sha256,
                    storageBucket = str("storageBucket").ifBlank { "direct-https" },
                    storagePath = storagePath
                )
            ),
            apkFileName = str("apkFileName"),
            signingCertSha256 = str("signingCertSha256"),
            signingSchemes = str("signingSchemes"),
            publishedAt = numLong("publishedAt") ?: 0L,
            latestPublishedVersionCode = (numLong("latestPublishedVersionCode") ?: vCode.toLong()).toInt(),
            minSdk = (numLong("minSdk") ?: 24L).toInt(),
            targetSdk = (numLong("targetSdk") ?: 35L).toInt(),
            supportedArchitectures = archs,
            isVisible = effectiveVisible,
            storageType = str("storageType").ifBlank { "DIRECT_HTTPS" },
            isDemoCatalog = bool("isDemoCatalog") ?: false,
            malwareScanStatus = str("malwareScanStatus").ifBlank { "CLEAN" },
            malwareScanReport = str("malwareScanReport"),
            apkMetadataVerified = bool("apkMetadataVerified") ?: true,
            installStarted = numLong("installStarted") ?: 0L,
            installCompleted = numLong("installCompleted") ?: 0L,
            uniqueInstallsCount = numLong("uniqueInstallsCount") ?: 0L,
            driveFileId = str("driveFileId"),
            driveOwnerEmail = str("driveOwnerEmail")
        )
    }

    private fun docToStoreApp(doc: DocumentSnapshot): StoreApp? {
        val data = doc.data ?: return null
        return parseAppDocumentMap(doc.id, data)
    }

    @Suppress("UNCHECKED_CAST")
    private fun docToAppRelease(doc: DocumentSnapshot): AppRelease? {
        val id = doc.getString("id")?.ifBlank { doc.id } ?: doc.id
        val appId = doc.getString("appId").orEmpty()
        if (id.isBlank() || appId.isBlank()) return null
        val status = runCatching {
            PublicationStatus.valueOf((doc.getString("status") ?: "PENDING_REVIEW").uppercase())
        }.getOrDefault(PublicationStatus.PENDING_REVIEW)
        val perms = (doc.get("permissions") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val archs = (doc.get("supportedArchitectures") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val storagePath = doc.getString("apkStoragePath").orEmpty().ifBlank { doc.getString("storagePath").orEmpty() }
        val rawReleaseApkUrl = doc.getString("apkUrl").orEmpty().ifBlank { doc.getString("apkDownloadURL").orEmpty() }
        val apkUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(rawReleaseApkUrl)
        val sizeBytes = doc.getLong("fileSizeBytes") ?: doc.getLong("fileSize") ?: 0L
        val sha = doc.getString("sha256").orEmpty()
        val sig = doc.getString("signingCertSha256").orEmpty()
        return AppRelease(
            id = id,
            appId = appId,
            developerId = doc.getString("developerId").orEmpty(),
            packageName = doc.getString("packageName").orEmpty(),
            versionName = doc.getString("versionName") ?: "1.0.0",
            versionCode = (doc.getLong("versionCode") ?: 1L).toInt(),
            apkUrl = apkUrl,
            storageBucket = doc.getString("storageBucket") ?: "direct-https",
            storagePath = storagePath,
            apkStoragePath = storagePath,
            fileSizeBytes = sizeBytes,
            apkFileSize = sizeBytes,
            sizeMb = (doc.getDouble("sizeMb")?.toFloat()) ?: (sizeBytes / (1024f * 1024f)),
            sha256 = sha,
            apkSha256 = sha,
            minSdk = (doc.getLong("minSdk") ?: 24L).toInt(),
            targetSdk = (doc.getLong("targetSdk") ?: 35L).toInt(),
            permissions = perms,
            releaseNotes = doc.getString("releaseNotes").orEmpty(),
            status = status,
            rejectionReason = doc.getString("rejectionReason").orEmpty(),
            reviewedBy = doc.getString("reviewedBy").orEmpty(),
            submittedAt = doc.getLong("submittedAt") ?: doc.getLong("createdAt") ?: System.currentTimeMillis(),
            publishedAt = doc.getLong("publishedAt") ?: 0L,
            updatedAt = doc.getLong("updatedAt") ?: System.currentTimeMillis(),
            apkFileName = doc.getString("apkFileName").orEmpty(),
            signingCertSha256 = sig,
            signingCertificateSha256 = sig,
            appName = doc.getString("appName").orEmpty(),
            supportedArchitectures = archs,
            storageType = doc.getString("storageType") ?: "DIRECT_HTTPS",
            malwareScanStatus = doc.getString("malwareScanStatus") ?: "UNSCANNED",
            malwareScanReport = doc.getString("malwareScanReport").orEmpty(),
            apkMetadataVerified = doc.getBoolean("apkMetadataVerified") ?: false,
            driveFileId = doc.getString("driveFileId").orEmpty(),
            driveOwnerEmail = doc.getString("driveOwnerEmail").orEmpty()
        )
    }

    // =========================================================================
    // REELS (SHORT-FORM VERTICAL APP PREVIEW VIDEOS)
    // =========================================================================

    fun observeReels(context: Context? = null): Flow<List<AppReel>> = callbackFlow {
        val db = FirebaseStoreManager.firestoreOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val reg = db.collection("reels")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.w(TAG, "reels snapshot error: ${err.message}")
                    return@addSnapshotListener
                }
                val list = snap?.documents
                    ?.mapNotNull { docToAppReel(it) }
                    ?.sortedWith(
                        compareByDescending<AppReel> { it.isFeatured }
                            .thenByDescending { it.uploadedAt }
                    )
                    .orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    suspend fun fetchReelsOnce(context: Context? = null): Result<List<AppReel>> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            val snap = db.collection("reels").get().awaitResult()
            val list = snap.documents
                .mapNotNull { docToAppReel(it) }
                .sortedWith(
                    compareByDescending<AppReel> { it.isFeatured }
                        .thenByDescending { it.uploadedAt }
                )
            Result.success(list)
        } catch (t: Throwable) {
            Log.w(TAG, "fetchReelsOnce failed: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun upsertReel(reel: AppReel, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (reel.id.isBlank()) return Result.failure(IllegalArgumentException("Reel ID is required."))
        return try {
            val now = System.currentTimeMillis()
            val payload = hashMapOf<String, Any?>(
                "id" to reel.id,
                "creatorUid" to reel.creatorUid,
                "creatorName" to reel.creatorName,
                "creatorAvatar" to reel.creatorAvatar,
                "title" to reel.title,
                "description" to reel.description,
                "videoUrl" to reel.videoUrl,
                "thumbnailUrl" to reel.thumbnailUrl,
                "linkedAppId" to reel.linkedAppId,
                "linkedAppName" to reel.linkedAppName,
                "likesCount" to reel.likesCount,
                "likedByUids" to reel.likedByUids,
                "channelId" to reel.channelId,
                "channelName" to reel.channelName,
                "viewsCount" to reel.viewsCount,
                "durationSec" to reel.durationSec,
                "aspectRatio" to reel.aspectRatio.ifBlank { "9:16" },
                "status" to reel.status.ifBlank { "PUBLISHED" },
                "isFeatured" to reel.isFeatured,
                "uploadedAt" to reel.uploadedAt,
                "updatedAt" to now
            )
            db.collection("reels").document(reel.id)
                .set(payload.filterValues { it != null }, SetOptions.merge())
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "upsertReel failed for ${reel.id}: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun updateReelDetails(
        reelId: String,
        title: String,
        description: String,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            db.collection("reels").document(reelId)
                .set(
                    mapOf(
                        "title" to title,
                        "description" to description,
                        "updatedAt" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                )
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun toggleReelLike(
        reelId: String,
        userId: String,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (reelId.isBlank() || userId.isBlank()) return Result.success(Unit)
        return try {
            val ref = db.collection("reels").document(reelId)
            db.runTransaction { tx ->
                val snap = tx.get(ref)
                if (!snap.exists()) return@runTransaction
                val existing = (snap.get("likedByUids") as? List<*>)
                    ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                    .orEmpty()
                    .toMutableList()
                val currentlyLiked = existing.contains(userId)
                if (currentlyLiked) {
                    existing.removeAll { it == userId }
                } else {
                    existing.add(userId)
                }
                val baseLikes = (snap.getLong("likesCount") ?: existing.size.toLong()).toInt()
                val nextLikes = if (currentlyLiked) (baseLikes - 1).coerceAtLeast(0) else baseLikes + 1
                tx.set(
                    ref,
                    mapOf(
                        "likedByUids" to existing.distinct(),
                        "likesCount" to nextLikes,
                        "updatedAt" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                )
            }.awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "toggleReelLike failed for $reelId: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun incrementReelViews(reelId: String, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (reelId.isBlank()) return Result.success(Unit)
        return try {
            db.collection("reels").document(reelId)
                .set(
                    mapOf(
                        "viewsCount" to FieldValue.increment(1L),
                        "updatedAt" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                )
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deleteReel(reelId: String, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        return try {
            db.collection("reels").document(reelId).delete().awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun fetchReelComments(reelId: String, context: Context? = null): Result<List<ReelComment>> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (reelId.isBlank()) return Result.success(emptyList())
        return try {
            val snap = db.collection("reels").document(reelId)
                .collection("comments")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .get()
                .awaitResult()
            val list = snap.documents.mapNotNull { doc ->
                val text = doc.getString("text").orEmpty().trim()
                if (text.isBlank()) return@mapNotNull null
                val createdMs = when (val raw = doc.get("createdAt")) {
                    is Number -> raw.toLong()
                    is com.google.firebase.Timestamp -> raw.toDate().time
                    else -> System.currentTimeMillis()
                }
                ReelComment(
                    id = doc.id,
                    reelId = reelId,
                    authorUid = doc.getString("authorUid").orEmpty(),
                    authorName = (doc.getString("authorName") ?: "Community Member").trim(),
                    text = text,
                    createdAt = createdMs
                )
            }
            Result.success(list)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun addReelComment(
        reelId: String,
        comment: ReelComment,
        context: Context? = null
    ): Result<Unit> {
        val db = FirebaseStoreManager.firestoreOrNull(context)
            ?: return Result.failure(IllegalStateException("Firestore is not initialized."))
        if (reelId.isBlank() || comment.text.isBlank()) {
            return Result.failure(IllegalArgumentException("Comment cannot be empty."))
        }
        return try {
            val payload = hashMapOf(
                "id" to comment.id,
                "reelId" to reelId,
                "authorUid" to comment.authorUid,
                "authorName" to comment.authorName,
                "text" to comment.text.trim().take(500),
                "createdAt" to comment.createdAt
            )
            db.collection("reels").document(reelId)
                .collection("comments").document(comment.id)
                .set(payload)
                .awaitResult()
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun docToAppReel(doc: DocumentSnapshot): AppReel? {
        if (!doc.exists()) return null
        val id = doc.getString("id")?.ifBlank { doc.id } ?: doc.id
        val videoUrl = (doc.getString("videoUrl")
            ?: doc.getString("video_url")
            ?: doc.getString("previewVideoUrl")).orEmpty().trim()
        val title = doc.getString("title").orEmpty().trim()
        if (id.isBlank() || (videoUrl.isBlank() && title.isBlank())) return null
        val likedByUids = (doc.get("likedByUids") as? List<*>)
            ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
            .orEmpty()
        val uploadedAtMs = when (val rawTs = doc.get("uploadedAt") ?: doc.get("createdAt")) {
            is Number -> rawTs.toLong()
            is com.google.firebase.Timestamp -> rawTs.toDate().time
            else -> System.currentTimeMillis()
        }
        val creatorName = (doc.getString("creatorName")
            ?: doc.getString("channelName")
            ?: "MoonAsk Creator").trim()
        return AppReel(
            id = id,
            creatorUid = doc.getString("creatorUid").orEmpty(),
            creatorName = creatorName,
            creatorAvatar = (doc.getString("creatorAvatar") ?: doc.getString("avatarUrl")).orEmpty(),
            title = title.ifBlank { "App Preview" },
            description = doc.getString("description").orEmpty(),
            videoUrl = videoUrl,
            thumbnailUrl = (doc.getString("thumbnailUrl")
                ?: doc.getString("thumbnail_url")
                ?: doc.getString("posterUrl")).orEmpty(),
            linkedAppId = (doc.getString("linkedAppId") ?: doc.getString("appId")).orEmpty(),
            linkedAppName = (doc.getString("linkedAppName") ?: doc.getString("appName")).orEmpty(),
            likesCount = ((doc.get("likesCount") as? Number)?.toInt() ?: likedByUids.size).coerceAtLeast(0),
            isLiked = false,
            channelId = doc.getString("channelId").orEmpty(),
            channelName = (doc.getString("channelName") ?: creatorName).trim(),
            viewsCount = ((doc.get("viewsCount") as? Number)?.toInt() ?: 0).coerceAtLeast(0),
            uploadedAt = uploadedAtMs,
            likedByUids = likedByUids,
            durationSec = ((doc.get("durationSec") ?: doc.get("duration")) as? Number)?.toInt()?.coerceAtLeast(1) ?: 30,
            aspectRatio = (doc.getString("aspectRatio") ?: "9:16").ifBlank { "9:16" },
            status = (doc.getString("status") ?: "PUBLISHED").uppercase(),
            isFeatured = doc.getBoolean("isFeatured") ?: false
        )
    }
}
