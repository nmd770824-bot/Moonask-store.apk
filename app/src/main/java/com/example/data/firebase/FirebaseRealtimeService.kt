package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.data.model.StoreApp
import com.example.data.model.StoreSelfUpdate
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class ConnectedAdminPresence(
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val status: String = "ONLINE",
    val lastActiveAt: Long = 0L
)

data class AdminSyncEvent(
    val id: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val action: String = "",
    val targetId: String = "",
    val summary: String = "",
    val timestamp: Long = 0L
)

/**
 * Firebase Realtime Database service for MoonAsk Store:
 * https://moonask-store-sk6492-default-rtdb.firebaseio.com
 *
 * Powers:
 * 1. Live connected dual-Super-Admin presence & instant sync events
 *    between uddinsknijam102@gmail.com and nmd770824@gmail.com.
 * 2. Live store app state & atomic ServerValue download counters.
 * 3. Instant MoonAsk Store self-update notifications.
 */
object FirebaseRealtimeService {
    private const val TAG = "FirebaseRealtimeService"

    private fun buildAppLivePayload(app: StoreApp): Map<String, Any?> = mapOf(
        "id" to app.id,
        "name" to app.name,
        "packageName" to app.packageName,
        "categoryId" to app.categoryId,
        "shortDescription" to app.shortDescription,
        "fullDescription" to app.fullDescription,
        "iconUrl" to app.iconUrl,
        "developerId" to app.developerUid,
        "developerUid" to app.developerUid,
        "developerName" to app.developerName,
        "developerEmail" to app.developerEmail,
        "status" to app.publicationStatus.name,
        "publicationStatus" to app.publicationStatus.name,
        "isVisible" to app.isVisible,
        "isFeatured" to app.isFeatured,
        "isEditorChoice" to app.isEditorChoice,
        "isUserUploaded" to app.isUserUploaded,
        "isAdminSpecial" to app.isAdminSpecial,
        "isDemoCatalog" to app.isDemoCatalog,
        "versionName" to app.versionName,
        "versionCode" to app.versionCode,
        "latestPublishedVersionCode" to app.latestPublishedVersionCode,
        "whatsNew" to app.whatsNew,
        "minSdk" to app.minSdk,
        "targetSdk" to app.targetSdk,
        "apkDownloadUrl" to app.apkDownloadUrl,
        "apkStoragePath" to app.apkStoragePath,
        "storagePath" to app.storagePath,
        "storageBucket" to app.storageBucket,
        "storageProvider" to app.storageProvider,
        "storageType" to app.storageType,
        "driveFileId" to app.driveFileId,
        "driveOwnerEmail" to app.driveOwnerEmail,
        "apkFileName" to app.apkFileName,
        "fileSizeBytes" to app.fileSizeBytes,
        "sizeMb" to app.sizeMb,
        "sha256Checksum" to app.sha256Checksum,
        "signingCertSha256" to app.signingCertSha256,
        "currentReleaseId" to app.currentReleaseId,
        "rating" to app.rating.toDouble(),
        "reviewCount" to app.reviewCount,
        "downloadCount" to app.downloadCount,
        "submittedAt" to app.submittedAt,
        "publishedAt" to app.publishedAt,
        "updatedAt" to ServerValue.TIMESTAMP
    )

    fun publishAppLiveState(app: StoreApp, context: Context? = null) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        runCatching {
            db.getReference("apps").child(app.id).updateChildren(buildAppLivePayload(app))
        }.onFailure {
            Log.w(TAG, "publishAppLiveState failed: ${it.message}")
        }
    }

    suspend fun publishAppLiveStateAwait(app: StoreApp, context: Context? = null): Result<Unit> {
        val db = FirebaseStoreManager.databaseOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Realtime Database is not initialized."))
        return try {
            db.getReference("apps").child(app.id).updateChildren(buildAppLivePayload(app)).awaitResult(10_000L)
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "publishAppLiveStateAwait failed for ${app.id}: ${t.message}")
            Result.failure(t)
        }
    }

    private fun snapshotToStoreApp(child: DataSnapshot): StoreApp? {
        val id = child.child("id").getValue(String::class.java)?.ifBlank { null } ?: child.key.orEmpty()
        val name = child.child("name").getValue(String::class.java).orEmpty()
        val pkg = child.child("packageName").getValue(String::class.java).orEmpty()
        if (id.isBlank() || name.isBlank() || pkg.isBlank()) return null

        val rawStatus = (child.child("publicationStatus").getValue(String::class.java)
            ?: child.child("status").getValue(String::class.java)
            ?: "PENDING_REVIEW").trim().uppercase()
        val status = when (rawStatus) {
            "PUBLISHED", "LIVE" -> com.example.data.model.PublicationStatus.PUBLISHED
            "APPROVED" -> com.example.data.model.PublicationStatus.APPROVED
            "DRAFT" -> com.example.data.model.PublicationStatus.DRAFT
            "REJECTED" -> com.example.data.model.PublicationStatus.REJECTED
            "SUSPENDED" -> com.example.data.model.PublicationStatus.SUSPENDED
            "CHANGES_REQUESTED" -> com.example.data.model.PublicationStatus.CHANGES_REQUESTED
            else -> com.example.data.model.PublicationStatus.PENDING_REVIEW
        }
        val visible = child.child("isVisible").getValue(Boolean::class.java)
            ?: (status == com.example.data.model.PublicationStatus.PUBLISHED || status == com.example.data.model.PublicationStatus.APPROVED)
        val versionCode = (child.child("versionCode").getValue(Long::class.java) ?: 1L).toInt().coerceAtLeast(1)
        val sizeBytes = child.child("fileSizeBytes").getValue(Long::class.java) ?: 0L
        val sizeMb = child.child("sizeMb").getValue(Double::class.java)?.toFloat()
            ?: if (sizeBytes > 0L) sizeBytes / (1024f * 1024f) else 1.0f
        val apkUrl = child.child("apkDownloadUrl").getValue(String::class.java)
            ?: child.child("apkUrl").getValue(String::class.java)
            ?: ""
        val storagePath = child.child("apkStoragePath").getValue(String::class.java)
            ?: child.child("storagePath").getValue(String::class.java)
            ?: ""

        return StoreApp(
            id = id,
            name = name,
            packageName = pkg,
            categoryId = child.child("categoryId").getValue(String::class.java) ?: "tools",
            shortDescription = child.child("shortDescription").getValue(String::class.java).orEmpty(),
            fullDescription = child.child("fullDescription").getValue(String::class.java)
                ?: child.child("shortDescription").getValue(String::class.java).orEmpty(),
            iconUrl = child.child("iconUrl").getValue(String::class.java).orEmpty(),
            screenshots = child.child("screenshots").children.mapNotNull { it.getValue(String::class.java) },
            developerName = child.child("developerName").getValue(String::class.java) ?: "MoonAsk Developer",
            developerUid = child.child("developerUid").getValue(String::class.java)
                ?: child.child("developerId").getValue(String::class.java)
                ?: "",
            developerEmail = child.child("developerEmail").getValue(String::class.java).orEmpty(),
            downloadCount = (child.child("downloadCount").getValue(Long::class.java) ?: 0L).toInt(),
            rating = (child.child("rating").getValue(Double::class.java) ?: 5.0).toFloat(),
            reviewCount = (child.child("reviewCount").getValue(Long::class.java) ?: 0L).toInt(),
            sizeMb = sizeMb,
            versionName = child.child("versionName").getValue(String::class.java) ?: "1.0.0",
            versionCode = versionCode,
            whatsNew = child.child("whatsNew").getValue(String::class.java).orEmpty(),
            apkDownloadUrl = apkUrl,
            sha256Checksum = child.child("sha256Checksum").getValue(String::class.java).orEmpty(),
            isUserUploaded = child.child("isUserUploaded").getValue(Boolean::class.java) ?: true,
            isAdminSpecial = child.child("isAdminSpecial").getValue(Boolean::class.java) ?: false,
            isFeatured = child.child("isFeatured").getValue(Boolean::class.java) ?: false,
            isEditorChoice = child.child("isEditorChoice").getValue(Boolean::class.java) ?: false,
            publicationStatus = status,
            isVisible = visible,
            submittedAt = child.child("submittedAt").getValue(Long::class.java) ?: 0L,
            publishedAt = child.child("publishedAt").getValue(Long::class.java) ?: 0L,
            latestPublishedVersionCode = (child.child("latestPublishedVersionCode").getValue(Long::class.java) ?: versionCode.toLong()).toInt(),
            minSdk = (child.child("minSdk").getValue(Long::class.java) ?: 24L).toInt(),
            targetSdk = (child.child("targetSdk").getValue(Long::class.java) ?: 35L).toInt(),
            storageBucket = child.child("storageBucket").getValue(String::class.java) ?: "direct-https",
            storagePath = storagePath,
            storageBucketKey = storagePath,
            fileSizeBytes = sizeBytes,
            currentReleaseId = child.child("currentReleaseId").getValue(String::class.java).orEmpty(),
            storageProvider = child.child("storageProvider").getValue(String::class.java) ?: "MoonAsk Direct HTTPS",
            apkFileName = child.child("apkFileName").getValue(String::class.java).orEmpty(),
            signingCertSha256 = child.child("signingCertSha256").getValue(String::class.java).orEmpty(),
            storageType = child.child("storageType").getValue(String::class.java) ?: "DIRECT_HTTPS",
            driveFileId = child.child("driveFileId").getValue(String::class.java).orEmpty(),
            driveOwnerEmail = child.child("driveOwnerEmail").getValue(String::class.java).orEmpty(),
            isDemoCatalog = child.child("isDemoCatalog").getValue(Boolean::class.java) ?: false
        )
    }

    fun observePublicApps(context: Context? = null): Flow<List<StoreApp>> = callbackFlow {
        val db = FirebaseStoreManager.databaseOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val ref = db.getReference("apps")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { snapshotToStoreApp(it) }
                    .filter {
                        (it.publicationStatus == com.example.data.model.PublicationStatus.PUBLISHED && it.isVisible) ||
                            it.publicationStatus == com.example.data.model.PublicationStatus.APPROVED
                    }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observePublicApps cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun fetchPublicAppsOnce(context: Context? = null): Result<List<StoreApp>> {
        val db = FirebaseStoreManager.databaseOrNull(context)
            ?: return Result.failure(IllegalStateException("Firebase Realtime Database is not initialized."))
        return try {
            val snap = db.getReference("apps").get().awaitResult(10_000L)
            val list = snap.children.mapNotNull { snapshotToStoreApp(it) }
                .filter {
                    (it.publicationStatus == com.example.data.model.PublicationStatus.PUBLISHED && it.isVisible) ||
                        it.publicationStatus == com.example.data.model.PublicationStatus.APPROVED
                }
            Result.success(list)
        } catch (t: Throwable) {
            Log.w(TAG, "fetchPublicAppsOnce failed: ${t.message}")
            Result.failure(t)
        }
    }

    fun removeAppLiveState(appId: String, context: Context? = null) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        runCatching { db.getReference("apps").child(appId).removeValue() }
    }

    fun incrementLiveDownloadCount(appId: String, context: Context? = null) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        runCatching {
            db.getReference("apps").child(appId).child("downloadCount")
                .setValue(ServerValue.increment(1))
        }
    }

    fun setSuperAdminOnline(
        uid: String,
        email: String,
        displayName: String,
        context: Context? = null
    ) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        if (uid.isBlank() || email.isBlank()) return
        runCatching {
            val ref = db.getReference("admin_sync").child("connected_admins").child(uid)
            val onlineMap = mapOf(
                "uid" to uid,
                "email" to email.trim().lowercase(),
                "displayName" to displayName.ifBlank { email.substringBefore("@") },
                "status" to "ONLINE",
                "lastActiveAt" to ServerValue.TIMESTAMP
            )
            ref.setValue(onlineMap)
            ref.onDisconnect().updateChildren(
                mapOf(
                    "status" to "OFFLINE",
                    "lastActiveAt" to ServerValue.TIMESTAMP
                )
            )
        }.onFailure {
            Log.w(TAG, "setSuperAdminOnline failed: ${it.message}")
        }
    }

    fun setSuperAdminOffline(uid: String, context: Context? = null) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        if (uid.isBlank()) return
        runCatching {
            db.getReference("admin_sync").child("connected_admins").child(uid)
                .updateChildren(
                    mapOf(
                        "status" to "OFFLINE",
                        "lastActiveAt" to ServerValue.TIMESTAMP
                    )
                )
        }
    }

    fun publishAdminSyncEvent(
        actorUid: String,
        actorEmail: String,
        action: String,
        targetId: String,
        summary: String,
        context: Context? = null
    ) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        runCatching {
            val ref = db.getReference("admin_sync").child("events").push()
            val eventId = ref.key ?: "evt_${System.currentTimeMillis()}"
            ref.setValue(
                mapOf(
                    "id" to eventId,
                    "actorUid" to actorUid,
                    "actorEmail" to actorEmail.trim().lowercase(),
                    "action" to action,
                    "targetId" to targetId,
                    "summary" to summary,
                    "timestamp" to ServerValue.TIMESTAMP
                )
            )
        }
    }

    fun observeConnectedAdmins(context: Context? = null): Flow<List<ConnectedAdminPresence>> = callbackFlow {
        val db = FirebaseStoreManager.databaseOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val ref = db.getReference("admin_sync").child("connected_admins")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { child ->
                    val email = child.child("email").getValue(String::class.java).orEmpty()
                    if (email.isBlank()) return@mapNotNull null
                    ConnectedAdminPresence(
                        uid = child.child("uid").getValue(String::class.java) ?: child.key.orEmpty(),
                        email = email,
                        displayName = child.child("displayName").getValue(String::class.java).orEmpty(),
                        status = child.child("status").getValue(String::class.java) ?: "ONLINE",
                        lastActiveAt = child.child("lastActiveAt").getValue(Long::class.java) ?: 0L
                    )
                }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeConnectedAdmins cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    fun observeLatestAdminSyncEvent(context: Context? = null): Flow<AdminSyncEvent?> = callbackFlow {
        val db = FirebaseStoreManager.databaseOrNull(context)
        if (db == null) {
            close()
            return@callbackFlow
        }
        val query = db.getReference("admin_sync").child("events").limitToLast(1)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val child = snapshot.children.lastOrNull() ?: return
                val evt = AdminSyncEvent(
                    id = child.child("id").getValue(String::class.java) ?: child.key.orEmpty(),
                    actorUid = child.child("actorUid").getValue(String::class.java).orEmpty(),
                    actorEmail = child.child("actorEmail").getValue(String::class.java).orEmpty(),
                    action = child.child("action").getValue(String::class.java).orEmpty(),
                    targetId = child.child("targetId").getValue(String::class.java).orEmpty(),
                    summary = child.child("summary").getValue(String::class.java).orEmpty(),
                    timestamp = child.child("timestamp").getValue(Long::class.java) ?: 0L
                )
                trySend(evt)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeLatestAdminSyncEvent cancelled: ${error.message}")
            }
        }
        query.addValueEventListener(listener)
        awaitClose { query.removeEventListener(listener) }
    }

    fun publishStoreSelfUpdateRtdb(update: StoreSelfUpdate, context: Context? = null) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        runCatching {
            db.getReference("storeUpdates").child("latest").setValue(
                mapOf(
                    "versionCode" to update.latestVersionCode,
                    "latestVersionCode" to update.latestVersionCode,
                    "versionName" to update.latestVersionName,
                    "latestVersionName" to update.latestVersionName,
                    "apkUrl" to update.apkDownloadUrl,
                    "apkDownloadUrl" to update.apkDownloadUrl,
                    "sizeBytes" to update.apkFileSize,
                    "sha256" to update.apkSha256,
                    "releaseNotes" to update.releaseNotes,
                    "status" to update.status,
                    "publishedAt" to update.publishedAt,
                    "createdBy" to update.createdBy,
                    "isMandatory" to update.isMandatory
                )
            )
        }
    }

    fun startDevicePresenceHeartbeat(
        deviceId: String,
        uid: String = "",
        appVersionCode: Int = 1,
        context: Context? = null
    ) {
        val db = FirebaseStoreManager.databaseOrNull(context) ?: return
        val safeId = deviceId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_")
        if (safeId.isBlank()) return
        runCatching {
            val presenceRef = db.getReference("presence").child(safeId)
            presenceRef.onDisconnect().removeValue()
            presenceRef.setValue(
                mapOf(
                    "deviceId" to safeId,
                    "uid" to uid,
                    "appVersionCode" to appVersionCode,
                    "platform" to "android",
                    "online" to true,
                    "lastSeenAt" to ServerValue.TIMESTAMP
                )
            )
        }.onFailure {
            Log.w(TAG, "startDevicePresenceHeartbeat failed: ${it.message}")
        }
    }

    fun observeActiveDevicesCount(context: Context? = null): Flow<Int> = callbackFlow {
        val db = FirebaseStoreManager.databaseOrNull(context)
        if (db == null) {
            trySend(0)
            close()
            return@callbackFlow
        }
        val ref = db.getReference("presence")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.childrenCount.toInt().coerceAtLeast(0))
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeActiveDevicesCount cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }
}

