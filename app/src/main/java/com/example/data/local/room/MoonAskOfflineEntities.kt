package com.example.data.local.room

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.DownloadRecord
import com.example.data.model.InstallationRecord

@Entity(
    tableName = "download_history",
    indices = [
        Index(value = ["userId"]),
        Index(value = ["appId"]),
        Index(value = ["packageName"]),
        Index(value = ["downloadedAt"])
    ]
)
data class DownloadHistoryEntity(
    @PrimaryKey
    val id: String,
    val userId: String,
    val appId: String,
    val releaseId: String = "",
    val appName: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Int = 1,
    val iconUrl: String = "",
    val fileSizeBytes: Long = 0L,
    val sha256: String = "",
    val signingCertSha256: String = "",
    val signatureVerified: Boolean = false,
    val localApkPath: String = "",
    val deviceModel: String = "",
    val status: String = "COMPLETED",
    val downloadedAt: Long = System.currentTimeMillis(),
    val syncPending: Boolean = false,
    val lastSyncedAt: Long = 0L
)

@Entity(
    tableName = "installed_app_cache",
    indices = [
        Index(value = ["userId"]),
        Index(value = ["appId"]),
        Index(value = ["packageName"]),
        Index(value = ["updatedAt"])
    ]
)
data class InstalledAppCacheEntity(
    @PrimaryKey
    val id: String,
    val userId: String,
    val appId: String,
    val releaseId: String = "",
    val appName: String = "",
    val packageName: String,
    val installedVersionCode: Int = 1,
    val installedVersionName: String = "1.0.0",
    val latestStoreVersionCode: Int = 0,
    val latestStoreVersionName: String = "",
    val iconUrl: String = "",
    val signingCertSha256: String = "",
    val deviceId: String = "android_default",
    val status: String = "INSTALLED",
    val installedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncPending: Boolean = false,
    val lastSyncedAt: Long = 0L
)

fun DownloadHistoryEntity.toModel(): DownloadRecord = DownloadRecord(
    id = id,
    appId = appId,
    releaseId = releaseId,
    userId = userId,
    packageName = packageName,
    versionCode = versionCode,
    deviceModel = deviceModel,
    status = status,
    downloadedAt = downloadedAt,
    appName = appName,
    versionName = versionName,
    iconUrl = iconUrl,
    fileSizeBytes = fileSizeBytes,
    sha256 = sha256,
    signingCertSha256 = signingCertSha256,
    signatureVerified = signatureVerified,
    localApkPath = localApkPath,
    syncPending = syncPending
)

fun DownloadRecord.toEntity(
    syncPendingOverride: Boolean = this.syncPending,
    lastSyncedAt: Long = if (syncPendingOverride) 0L else System.currentTimeMillis()
): DownloadHistoryEntity = DownloadHistoryEntity(
    id = id.ifBlank { "dl_${appId}_${downloadedAt}" },
    userId = userId.ifBlank { "guest_001" },
    appId = appId,
    releaseId = releaseId,
    appName = appName,
    packageName = packageName,
    versionName = versionName,
    versionCode = versionCode,
    iconUrl = iconUrl,
    fileSizeBytes = fileSizeBytes,
    sha256 = sha256,
    signingCertSha256 = signingCertSha256,
    signatureVerified = signatureVerified,
    localApkPath = localApkPath,
    deviceModel = deviceModel,
    status = status,
    downloadedAt = downloadedAt,
    syncPending = syncPendingOverride,
    lastSyncedAt = lastSyncedAt
)

fun InstalledAppCacheEntity.toModel(): InstallationRecord = InstallationRecord(
    id = id,
    userId = userId,
    appId = appId,
    releaseId = releaseId,
    packageName = packageName,
    installedVersionCode = installedVersionCode,
    installedVersionName = installedVersionName,
    deviceId = deviceId,
    status = status,
    installedAt = installedAt,
    updatedAt = updatedAt,
    appName = appName,
    iconUrl = iconUrl,
    signingCertSha256 = signingCertSha256,
    latestStoreVersionCode = latestStoreVersionCode,
    latestStoreVersionName = latestStoreVersionName,
    syncPending = syncPending
)

fun InstallationRecord.toEntity(
    syncPendingOverride: Boolean = this.syncPending,
    lastSyncedAt: Long = if (syncPendingOverride) 0L else System.currentTimeMillis()
): InstalledAppCacheEntity {
    val cleanUser = userId.ifBlank { "guest_001" }
    return InstalledAppCacheEntity(
        id = id.ifBlank { "${cleanUser}_${packageName}" },
        userId = cleanUser,
        appId = appId,
        releaseId = releaseId,
        appName = appName,
        packageName = packageName,
        installedVersionCode = installedVersionCode,
        installedVersionName = installedVersionName,
        latestStoreVersionCode = latestStoreVersionCode,
        latestStoreVersionName = latestStoreVersionName,
        iconUrl = iconUrl,
        signingCertSha256 = signingCertSha256,
        deviceId = deviceId,
        status = status,
        installedAt = installedAt,
        updatedAt = updatedAt,
        syncPending = syncPendingOverride,
        lastSyncedAt = lastSyncedAt
    )
}
