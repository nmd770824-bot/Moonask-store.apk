package com.example.data.local.room

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import com.example.data.model.DownloadRecord
import com.example.data.model.InstallationRecord
import com.example.data.model.StoreApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface ConnectivityMonitor {
    val isOnline: StateFlow<Boolean>
    fun checkOnlineNow(): Boolean
    fun unregister()
}

class AndroidNetworkConnectivityMonitor(private val context: Context) : ConnectivityMonitor {
    private val connectivityManager =
        runCatching { context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }.getOrNull()

    private val _isOnline = MutableStateFlow(readCurrentOnlineState())
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private var callbackRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = true
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } else {
                true
            }
            _isOnline.value = hasInternet && validated
        }

        override fun onLost(network: Network) {
            _isOnline.value = readCurrentOnlineState()
        }

        override fun onUnavailable() {
            _isOnline.value = false
        }
    }

    init {
        registerCallbackSafely()
    }

    private fun registerCallbackSafely() {
        val cm = connectivityManager ?: return
        if (callbackRegistered) return
        try {
            cm.registerDefaultNetworkCallback(networkCallback)
            callbackRegistered = true
        } catch (t: Throwable) {
            Log.d("ConnectivityMonitor", "registerDefaultNetworkCallback skipped: ${t.message}")
        }
    }

    private fun readCurrentOnlineState(): Boolean {
        val cm = connectivityManager ?: return true
        return try {
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } else {
                true
            }
            hasInternet && validated
        } catch (_: Throwable) {
            @Suppress("DEPRECATION")
            runCatching { cm.activeNetworkInfo?.isConnected == true }.getOrDefault(false)
        }
    }

    override fun checkOnlineNow(): Boolean {
        val online = readCurrentOnlineState()
        _isOnline.value = online
        return online
    }

    override fun unregister() {
        val cm = connectivityManager ?: return
        if (callbackRegistered) {
            runCatching { cm.unregisterNetworkCallback(networkCallback) }
            callbackRegistered = false
        }
    }
}

data class OfflineSyncSummary(
    val syncedDownloads: Int = 0,
    val syncedInstallations: Int = 0,
    val failedCount: Int = 0,
    val skippedOffline: Boolean = false
)

/**
 * Offline-first Room repository powering MoonAsk Store's 'My Apps' dashboard.
 * - Serves download history and installed app statuses instantaneously from SQLite via Room Flow.
 * - Persists offline downloads/installations cleanly in SQLite without cloud lock-in.
 */
class OfflineStoreCacheRepository(
    private val context: Context,
    private val dao: StoreOfflineDao = MoonAskRoomDatabase.getInstance(context).storeOfflineDao(),
    private val connectivityMonitor: ConnectivityMonitor = AndroidNetworkConnectivityMonitor(context)
) {
    companion object {
        private const val TAG = "OfflineStoreCacheRepo"
    }

    private val syncMutex = Mutex()

    val isOnline: StateFlow<Boolean> = connectivityMonitor.isOnline

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncedAtMs = MutableStateFlow(0L)
    val lastSyncedAtMs: StateFlow<Long> = _lastSyncedAtMs.asStateFlow()

    private val _lastSyncError = MutableStateFlow<String?>(null)
    val lastSyncError: StateFlow<String?> = _lastSyncError.asStateFlow()

    fun isNetworkOnlineNow(): Boolean = connectivityMonitor.checkOnlineNow()

    fun observeDownloadHistory(userId: String?): Flow<List<DownloadRecord>> {
        val cleanUid = userId?.trim().orEmpty()
        val source = if (cleanUid.isBlank()) {
            dao.observeAllDownloadHistory()
        } else {
            dao.observeDownloadHistoryForUser(cleanUid)
        }
        return source.map { list -> list.map { it.toModel() } }
    }

    fun observeInstalledApps(userId: String?): Flow<List<InstallationRecord>> {
        val cleanUid = userId?.trim().orEmpty()
        val source = if (cleanUid.isBlank()) {
            dao.observeAllInstalledApps()
        } else {
            dao.observeInstalledAppsForUser(cleanUid)
        }
        return source.map { list -> list.map { it.toModel() } }
    }

    fun observePendingSyncCount(): Flow<Int> = dao.observeTotalPendingSyncCount()

    suspend fun loadCachedDownloadsOnce(userId: String?): List<DownloadRecord> = withContext(Dispatchers.IO) {
        val cleanUid = userId?.trim().orEmpty()
        val rows = if (cleanUid.isBlank()) {
            dao.getAllDownloadHistoryOnce()
        } else {
            dao.getDownloadHistoryForUserOnce(cleanUid)
        }
        rows.map { it.toModel() }
    }

    suspend fun loadCachedInstallationsOnce(userId: String?): List<InstallationRecord> = withContext(Dispatchers.IO) {
        val cleanUid = userId?.trim().orEmpty()
        val rows = if (cleanUid.isBlank()) {
            dao.getAllInstalledAppsOnce()
        } else {
            dao.getInstalledAppsForUserOnce(cleanUid)
        }
        rows.map { it.toModel() }
    }

    /**
     * Records a download immediately in Room.
     */
    suspend fun recordDownloadOfflineFirst(
        record: DownloadRecord
    ): DownloadRecord = withContext(Dispatchers.IO) {
        val synced = record.toEntity(syncPendingOverride = false, lastSyncedAt = System.currentTimeMillis())
        dao.upsertDownload(synced)
        _lastSyncedAtMs.value = System.currentTimeMillis()
        record.copy(syncPending = false)
    }

    /**
     * Records an installation or status update immediately in Room.
     */
    suspend fun recordInstallationOfflineFirst(
        record: InstallationRecord
    ): InstallationRecord = withContext(Dispatchers.IO) {
        val synced = record.toEntity(syncPendingOverride = false, lastSyncedAt = System.currentTimeMillis())
        dao.upsertInstalledApp(synced)
        _lastSyncedAtMs.value = System.currentTimeMillis()
        record.copy(syncPending = false)
    }

    suspend fun markUninstalledOfflineFirst(
        userId: String,
        packageName: String
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.markPackageUninstalled(packageName = packageName, updatedAt = now, syncPending = false)
    }

    suspend fun clearDownloadHistoryForUser(userId: String) = withContext(Dispatchers.IO) {
        dao.clearDownloadHistoryForUser(userId.ifBlank { "guest_001" })
    }

    /**
     * Merges remote download history rows into Room without overwriting local un-synced rows.
     */
    suspend fun mergeRemoteDownloads(remote: List<DownloadRecord>) = withContext(Dispatchers.IO) {
        if (remote.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val entities = remote.mapNotNull { rec ->
            if (dao.isDownloadSyncPending(rec.id) > 0) null
            else rec.toEntity(syncPendingOverride = false, lastSyncedAt = now)
        }
        if (entities.isNotEmpty()) {
            dao.upsertDownloads(entities)
            _lastSyncedAtMs.value = now
        }
    }

    /**
     * Merges remote installation records into Room without overwriting local un-synced rows.
     */
    suspend fun mergeRemoteInstallations(remote: List<InstallationRecord>) = withContext(Dispatchers.IO) {
        if (remote.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val entities = remote.mapNotNull { rec ->
            val docId = rec.id.ifBlank { "${rec.userId}_${rec.packageName}" }
            if (dao.isInstallationSyncPending(docId) > 0) null
            else rec.toEntity(syncPendingOverride = false, lastSyncedAt = now)
        }
        if (entities.isNotEmpty()) {
            dao.upsertInstalledApps(entities)
            _lastSyncedAtMs.value = now
        }
    }

    /**
     * Scans Android PackageManager on-device against known MoonAsk catalog apps & cached rows so
     * 'My Apps' reflects true installed / update-available / uninstalled states even completely offline.
     */
    suspend fun reconcileDeviceInstalledPackages(
        userId: String,
        catalogApps: List<StoreApp>
    ): List<InstallationRecord> = withContext(Dispatchers.IO) {
        val cleanUid = userId.ifBlank { "guest_001" }
        val existing = dao.getInstalledAppsForUserOnce(cleanUid).associateBy { it.packageName }
        val catalogByPkg = catalogApps.associateBy { it.packageName }
        val allPackages = (existing.keys + catalogByPkg.keys).filter { it.isNotBlank() }.distinct()
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        val toUpsert = mutableListOf<InstalledAppCacheEntity>()
        val newlyDiscoveredOnline = mutableListOf<InstallationRecord>()

        for (pkg in allPackages) {
            val catalogApp = catalogByPkg[pkg]
            val prev = existing[pkg]
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.getOrNull()

            if (pkgInfo != null) {
                val installedCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode.toInt()
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode
                }
                val installedName = pkgInfo.versionName?.trim().orEmpty().ifBlank { "1.0" }
                val latestCode = catalogApp?.resolvedPublishedVersionCode?.takeIf { it > 0 }
                    ?: catalogApp?.versionCode
                    ?: prev?.latestStoreVersionCode
                    ?: installedCode
                val latestName = catalogApp?.versionName?.ifBlank { prev?.latestStoreVersionName.orEmpty() }
                    ?: prev?.latestStoreVersionName
                    ?: installedName
                val resolvedStatus = when {
                    latestCode > installedCode -> "UPDATE_AVAILABLE"
                    else -> "INSTALLED"
                }
                val changedMeaningfully = prev == null ||
                    prev.status != resolvedStatus ||
                    prev.installedVersionCode != installedCode ||
                    prev.latestStoreVersionCode != latestCode ||
                    (catalogApp != null && prev.appName.isBlank())
                if (changedMeaningfully) {
                    val entity = InstalledAppCacheEntity(
                        id = prev?.id ?: "${cleanUid}_${pkg}",
                        userId = cleanUid,
                        appId = catalogApp?.id ?: prev?.appId.orEmpty(),
                        releaseId = catalogApp?.currentReleaseId ?: prev?.releaseId.orEmpty(),
                        appName = catalogApp?.name ?: prev?.appName?.ifBlank { pkg } ?: pkg,
                        packageName = pkg,
                        installedVersionCode = installedCode,
                        installedVersionName = installedName,
                        latestStoreVersionCode = latestCode,
                        latestStoreVersionName = latestName,
                        iconUrl = catalogApp?.iconUrl ?: prev?.iconUrl.orEmpty(),
                        signingCertSha256 = catalogApp?.signingCertSha256 ?: prev?.signingCertSha256.orEmpty(),
                        deviceId = prev?.deviceId ?: "${Build.MANUFACTURER}_${Build.MODEL}".replace(" ", "_"),
                        status = resolvedStatus,
                        installedAt = prev?.installedAt ?: now,
                        updatedAt = now,
                        syncPending = (prev?.syncPending == true) || prev == null,
                        lastSyncedAt = prev?.lastSyncedAt ?: 0L
                    )
                    toUpsert.add(entity)
                    if (prev == null) {
                        newlyDiscoveredOnline.add(entity.toModel())
                    }
                }
            } else if (prev != null && prev.status != "UNINSTALLED") {
                toUpsert.add(
                    prev.copy(
                        status = "UNINSTALLED",
                        latestStoreVersionCode = catalogApp?.resolvedPublishedVersionCode?.takeIf { it > 0 }
                            ?: prev.latestStoreVersionCode,
                        latestStoreVersionName = catalogApp?.versionName ?: prev.latestStoreVersionName,
                        updatedAt = now,
                        syncPending = true
                    )
                )
            }
        }

        if (toUpsert.isNotEmpty()) {
            dao.upsertInstalledApps(toUpsert)
        }
        if (newlyDiscoveredOnline.isNotEmpty()) {
            _lastSyncedAtMs.value = now
        }

        dao.getInstalledAppsForUserOnce(cleanUid).map { it.toModel() }
    }

    /**
     * Marks any pending offline download & installation records as flushed cleanly in Room.
     */
    suspend fun syncPendingLocalRecords(): OfflineSyncSummary = withContext(Dispatchers.IO) {
        if (!connectivityMonitor.checkOnlineNow()) {
            return@withContext OfflineSyncSummary(skippedOffline = true)
        }

        syncMutex.withLock {
            _isSyncing.value = true
            _lastSyncError.value = null
            var dlSynced = 0
            var installSynced = 0
            val now = System.currentTimeMillis()
            try {
                val pendingDownloads = dao.getPendingSyncDownloads()
                for (entity in pendingDownloads) {
                    dao.markDownloadSynced(entity.id, now)
                    dlSynced++
                }

                val pendingInstalls = dao.getPendingSyncInstallations()
                for (entity in pendingInstalls) {
                    dao.markInstallationSynced(entity.id, now)
                    installSynced++
                }

                if (dlSynced > 0 || installSynced > 0) {
                    _lastSyncedAtMs.value = now
                }
            } catch (e: Exception) {
                Log.w(TAG, "Offline queue sync notice: ${e.message}")
                _lastSyncError.value = e.localizedMessage
            } finally {
                _isSyncing.value = false
            }

            OfflineSyncSummary(
                syncedDownloads = dlSynced,
                syncedInstallations = installSynced,
                failedCount = 0,
                skippedOffline = false
            )
        }
    }

    fun shutdown() {
        connectivityMonitor.unregister()
    }
}
