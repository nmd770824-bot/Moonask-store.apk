package com.example.data.local.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StoreOfflineDao {

    @Query("SELECT * FROM download_history WHERE userId = :userId ORDER BY downloadedAt DESC")
    fun observeDownloadHistoryForUser(userId: String): Flow<List<DownloadHistoryEntity>>

    @Query("SELECT * FROM download_history ORDER BY downloadedAt DESC")
    fun observeAllDownloadHistory(): Flow<List<DownloadHistoryEntity>>

    @Query("SELECT * FROM download_history WHERE userId = :userId ORDER BY downloadedAt DESC")
    suspend fun getDownloadHistoryForUserOnce(userId: String): List<DownloadHistoryEntity>

    @Query("SELECT * FROM download_history ORDER BY downloadedAt DESC")
    suspend fun getAllDownloadHistoryOnce(): List<DownloadHistoryEntity>

    @Query("SELECT * FROM download_history WHERE syncPending = 1 ORDER BY downloadedAt ASC")
    suspend fun getPendingSyncDownloads(): List<DownloadHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownload(entity: DownloadHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownloads(entities: List<DownloadHistoryEntity>)

    @Query("UPDATE download_history SET syncPending = 0, lastSyncedAt = :syncedAt WHERE id = :id")
    suspend fun markDownloadSynced(id: String, syncedAt: Long)

    @Query("DELETE FROM download_history WHERE userId = :userId")
    suspend fun clearDownloadHistoryForUser(userId: String)

    @Query("SELECT * FROM installed_app_cache WHERE userId = :userId ORDER BY updatedAt DESC")
    fun observeInstalledAppsForUser(userId: String): Flow<List<InstalledAppCacheEntity>>

    @Query("SELECT * FROM installed_app_cache ORDER BY updatedAt DESC")
    fun observeAllInstalledApps(): Flow<List<InstalledAppCacheEntity>>

    @Query("SELECT * FROM installed_app_cache WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getInstalledAppsForUserOnce(userId: String): List<InstalledAppCacheEntity>

    @Query("SELECT * FROM installed_app_cache ORDER BY updatedAt DESC")
    suspend fun getAllInstalledAppsOnce(): List<InstalledAppCacheEntity>

    @Query("SELECT * FROM installed_app_cache WHERE syncPending = 1 ORDER BY updatedAt ASC")
    suspend fun getPendingSyncInstallations(): List<InstalledAppCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInstalledApp(entity: InstalledAppCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInstalledApps(entities: List<InstalledAppCacheEntity>)

    @Query("UPDATE installed_app_cache SET syncPending = 0, lastSyncedAt = :syncedAt WHERE id = :id")
    suspend fun markInstallationSynced(id: String, syncedAt: Long)

    @Query(
        "UPDATE installed_app_cache " +
            "SET status = 'UNINSTALLED', updatedAt = :updatedAt, syncPending = :syncPending " +
            "WHERE packageName = :packageName"
    )
    suspend fun markPackageUninstalled(packageName: String, updatedAt: Long, syncPending: Boolean)

    @Query(
        "SELECT (SELECT COUNT(*) FROM download_history WHERE syncPending = 1) + " +
            "(SELECT COUNT(*) FROM installed_app_cache WHERE syncPending = 1)"
    )
    fun observeTotalPendingSyncCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM download_history WHERE id = :id AND syncPending = 1")
    suspend fun isDownloadSyncPending(id: String): Int

    @Query("SELECT COUNT(*) FROM installed_app_cache WHERE id = :id AND syncPending = 1")
    suspend fun isInstallationSyncPending(id: String): Int
}
