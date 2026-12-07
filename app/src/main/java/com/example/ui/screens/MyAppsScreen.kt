package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.NetworkDataMonitor
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.DownloadRecord
import com.example.data.model.InstallationRecord
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.data.security.ApkSignatureVerifier
import com.example.ui.components.AppIconImage
import com.example.ui.components.TopHeaderDownloadsIndicator
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyAppsScreen(
    repository: StoreRepository,
    installerManager: PackageInstallerManager,
    onBackClick: () -> Unit,
    onAppClick: (String) -> Unit,
    onOpenDownloadsClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val apps by repository.apps.collectAsState()
    val installations by repository.installations.collectAsState()
    val downloadHistory by repository.downloadHistory.collectAsState()
    val isOnline by repository.isNetworkOnline.collectAsState()
    val isOfflineSyncing by repository.isOfflineSyncing.collectAsState()
    val pendingSyncCount by repository.pendingOfflineSyncCount.collectAsState()
    val lastSyncAtMs by repository.lastOfflineSyncAtMs.collectAsState()
    val installStates by installerManager.installState.collectAsState()
    val downloadTasks by ApkDownloadRegistry.tasks.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Installed, 1 = Updates, 2 = Downloads

    BackHandler(onBack = onBackClick)

    LaunchedEffect(Unit) {
        repository.reconcileDeviceInstalledAppsAsync()
    }

    val appsById = remember(apps) { apps.associateBy { it.id } }
    val appsByPkg = remember(apps) { apps.associateBy { it.packageName } }

    val installedEntries = remember(installations, apps) {
        installations
            .filter { it.packageName.isNotBlank() }
            .sortedWith(
                compareBy<InstallationRecord> { it.status == "UNINSTALLED" }
                    .thenByDescending { it.updatedAt }
            )
    }

    val updateEntries = remember(installedEntries, appsById, appsByPkg) {
        installedEntries.filter { rec ->
            if (rec.status == "UNINSTALLED") return@filter false
            val catalog = appsById[rec.appId] ?: appsByPkg[rec.packageName]
            val storeCode = catalog?.resolvedPublishedVersionCode?.takeIf { it > 0 }
                ?: rec.latestStoreVersionCode
            storeCode > rec.installedVersionCode || rec.status == "UPDATE_AVAILABLE"
        }
    }

    val activeInstalledCount = remember(installedEntries) {
        installedEntries.count { it.status != "UNINSTALLED" }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.my_apps_title),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isOnline) "Online • Room + Cloud Cache" else "Offline Cache Active",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOnline) MoonAskEmerald else MoonAskAmber
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier.testTag("my_apps_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    TopHeaderDownloadsIndicator(
                        tasks = downloadTasks.values.toList(),
                        installStates = installStates,
                        recentlyInstalledCount = activeInstalledCount,
                        onClick = onOpenDownloadsClick
                    )
                    IconButton(
                        onClick = {
                            repository.reconcileDeviceInstalledAppsAsync()
                            repository.syncMyAppsWhenOnlineAsync { summary ->
                                if (summary.skippedOffline) {
                                    Toast.makeText(
                                        context,
                                        "Offline: Showing cached Room data (${pendingSyncCount} queued)",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Synced ${summary.syncedDownloads + summary.syncedInstallations} record(s)",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        enabled = !isOfflineSyncing,
                        modifier = Modifier.testTag("my_apps_refresh_button")
                    ) {
                        if (isOfflineSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Sync My Apps"
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("my_apps_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ConnectivityAndSyncBanner(
                    isOnline = isOnline,
                    isSyncing = isOfflineSyncing,
                    pendingSyncCount = pendingSyncCount,
                    lastSyncAtMs = lastSyncAtMs,
                    onSyncNow = {
                        repository.syncMyAppsWhenOnlineAsync { summary ->
                            val msg = if (summary.skippedOffline) {
                                "Waiting for internet connection to sync records"
                            } else {
                                "Local sync complete (${summary.syncedDownloads} downloads, ${summary.syncedInstallations} installs)"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        label = {
                            Text(
                                "${stringResource(R.string.my_apps_tab_installed)} ($activeInstalledCount)",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.InstallMobile,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MoonAskBluePrimary.copy(alpha = 0.18f),
                            selectedLabelColor = MoonAskBluePrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("my_apps_tab_installed")
                    )
                    FilterChip(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        label = {
                            Text(
                                "${stringResource(R.string.my_apps_tab_updates)} (${updateEntries.size})",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MoonAskCyanAccent.copy(alpha = 0.18f),
                            selectedLabelColor = MoonAskBluePrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("my_apps_tab_updates")
                    )
                    FilterChip(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        label = {
                            Text(
                                "${stringResource(R.string.my_apps_tab_downloads)} (${downloadHistory.size})",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MoonAskBluePrimary.copy(alpha = 0.18f),
                            selectedLabelColor = MoonAskBluePrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("my_apps_tab_downloads")
                    )
                }
            }

            when (selectedTab) {
                0 -> {
                    if (installedEntries.isEmpty()) {
                        item {
                            EmptyMyAppsStateCard(
                                title = "No Installed MoonAsk Apps Cached Yet",
                                subtitle = "Apps you install or manage in MoonAsk Store are cached locally in Room so this library works immediately offline."
                            )
                        }
                    } else {
                        items(installedEntries, key = { it.id.ifBlank { "${it.userId}_${it.packageName}" } }) { rec ->
                            val catalogApp = appsById[rec.appId] ?: appsByPkg[rec.packageName]
                            val installState = installStates[rec.appId] ?: installStates[catalogApp?.id.orEmpty()]
                            InstalledCacheCard(
                                record = rec,
                                catalogApp = catalogApp,
                                installState = installState,
                                isOnline = isOnline,
                                isActuallyInstalledOnDevice = installerManager.isAppInstalled(rec.packageName) &&
                                    rec.status != "UNINSTALLED",
                                onOpenDetails = {
                                    val targetId = catalogApp?.id ?: rec.appId
                                    if (targetId.isNotBlank()) onAppClick(targetId)
                                },
                                onOpenApp = {
                                    installerManager.openInstalledAppWithFeedback(
                                        uiContext = context,
                                        packageName = rec.packageName,
                                        appName = rec.appName.ifBlank { rec.packageName }
                                    )
                                },
                                onUpdateOrInstall = {
                                    val targetApp = catalogApp ?: buildOfflineFallbackApp(rec)
                                    val cachedFile = installerManager.superStorageManager.getCachedApkFile(targetApp.packageName)
                                    if (!isOnline && (cachedFile == null || !cachedFile.exists())) {
                                        Toast.makeText(
                                            context,
                                            "Offline: Connect to internet to download ${targetApp.name}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        scope.launch {
                                            installerManager.handleAppAction(context, targetApp) {
                                                repository.recordAppDownload(targetApp.id)
                                            }
                                        }
                                    }
                                },
                                onUninstall = {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${rec.packageName}")).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    }.onFailure {
                                        Toast.makeText(context, "Unable to open Android uninstall dialog", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }

                1 -> {
                    if (updateEntries.isEmpty()) {
                        item {
                            EmptyMyAppsStateCard(
                                title = "All Cached Apps Are Up to Date",
                                subtitle = "No newer store releases were found for your locally cached apps."
                            )
                        }
                    } else {
                        items(updateEntries, key = { "upd_${it.id.ifBlank { it.packageName }}" }) { rec ->
                            val catalogApp = appsById[rec.appId] ?: appsByPkg[rec.packageName]
                            val installState = installStates[rec.appId] ?: installStates[catalogApp?.id.orEmpty()]
                            InstalledCacheCard(
                                record = rec,
                                catalogApp = catalogApp,
                                installState = installState,
                                isOnline = isOnline,
                                isActuallyInstalledOnDevice = true,
                                onOpenDetails = {
                                    val targetId = catalogApp?.id ?: rec.appId
                                    if (targetId.isNotBlank()) onAppClick(targetId)
                                },
                                onOpenApp = {
                                    installerManager.openInstalledAppWithFeedback(
                                        uiContext = context,
                                        packageName = rec.packageName,
                                        appName = rec.appName.ifBlank { rec.packageName }
                                    )
                                },
                                onUpdateOrInstall = {
                                    val targetApp = catalogApp ?: buildOfflineFallbackApp(rec)
                                    if (!isOnline) {
                                        Toast.makeText(
                                            context,
                                            "Offline: Update for ${targetApp.name} will be available once reconnected",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        scope.launch {
                                            installerManager.handleAppAction(context, targetApp) {
                                                repository.recordAppDownload(targetApp.id)
                                            }
                                        }
                                    }
                                },
                                onUninstall = {}
                            )
                        }
                    }
                }

                2 -> {
                    if (downloadHistory.isEmpty()) {
                        item {
                            EmptyMyAppsStateCard(
                                title = "No Download History Yet",
                                subtitle = "Every APK download and digital signature check is recorded here in Room for reliable offline access."
                            )
                        }
                    } else {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${downloadHistory.size} cached download record(s)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(
                                    onClick = {
                                        repository.clearMyDownloadHistory()
                                        Toast.makeText(context, "Local download history cleared", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.testTag("my_apps_clear_history_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MoonAskRose
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Clear History", color = MoonAskRose, fontSize = 12.sp)
                                }
                            }
                        }

                        items(downloadHistory, key = { it.id }) { record ->
                            val catalogApp = appsById[record.appId] ?: appsByPkg[record.packageName]
                            DownloadHistoryCard(
                                record = record,
                                catalogApp = catalogApp,
                                isOnline = isOnline,
                                onOpenDetails = {
                                    val targetId = catalogApp?.id ?: record.appId
                                    if (targetId.isNotBlank()) onAppClick(targetId)
                                },
                                onInstallCachedApk = { localFile ->
                                    val targetApp = catalogApp ?: StoreApp(
                                        id = record.appId,
                                        name = record.appName.ifBlank { record.packageName },
                                        packageName = record.packageName,
                                        categoryId = "tools",
                                        shortDescription = "Cached offline APK release",
                                        fullDescription = "Locally cached APK verified with MoonAsk Store certificate checks.",
                                        iconUrl = record.iconUrl,
                                        screenshots = emptyList(),
                                        developerName = "MoonAsk Developer",
                                        developerUid = "",
                                        versionCode = record.versionCode,
                                        versionName = record.versionName,
                                        sha256Checksum = record.sha256,
                                        signingCertSha256 = record.signingCertSha256,
                                        localApkPath = localFile.absolutePath,
                                        publicationStatus = PublicationStatus.PUBLISHED
                                    )
                                    val sigCheck = installerManager.signatureVerifier.verifyApkSignature(
                                        apkFile = localFile,
                                        expectedReleaseCertSha256 = targetApp.signingCertSha256,
                                        expectedPackageName = targetApp.packageName,
                                        requireExpectedHash = false,
                                        releaseSource = if (targetApp.signingCertSha256.isNotBlank()) "room_cached_release" else "apk_self_signed"
                                    )
                                    if (!sigCheck.isAllowedToInstall) {
                                        try { localFile.delete() } catch (_: Exception) {}
                                        Toast.makeText(context, sigCheck.failureMessage, Toast.LENGTH_LONG).show()
                                    } else {
                                        installerManager.updateKnownApps(apps + targetApp)
                                        installerManager.confirmReadyInstall(targetApp.id, targetApp.packageName)
                                    }
                                },
                                onRedownload = {
                                    val targetApp = catalogApp
                                    if (targetApp == null || !isOnline) {
                                        Toast.makeText(
                                            context,
                                            if (!isOnline) "Offline: Internet required to re-download APK" else "App release metadata unavailable",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        scope.launch {
                                            installerManager.handleAppAction(context, targetApp) {
                                                repository.recordAppDownload(targetApp.id)
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectivityAndSyncBanner(
    isOnline: Boolean,
    isSyncing: Boolean,
    pendingSyncCount: Int,
    lastSyncAtMs: Long,
    onSyncNow: () -> Unit
) {
    val containerColor = when {
        !isOnline -> MoonAskAmber.copy(alpha = 0.14f)
        pendingSyncCount > 0 || isSyncing -> MoonAskBluePrimary.copy(alpha = 0.12f)
        else -> MoonAskEmerald.copy(alpha = 0.12f)
    }
    val borderColor = when {
        !isOnline -> MoonAskAmber.copy(alpha = 0.45f)
        pendingSyncCount > 0 || isSyncing -> MoonAskBluePrimary.copy(alpha = 0.4f)
        else -> MoonAskEmerald.copy(alpha = 0.4f)
    }
    val accentColor = when {
        !isOnline -> MoonAskAmber
        pendingSyncCount > 0 || isSyncing -> MoonAskBluePrimary
        else -> MoonAskEmerald
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("my_apps_connectivity_banner"),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = when {
                    !isOnline -> Icons.Default.CloudOff
                    isSyncing || pendingSyncCount > 0 -> Icons.Default.CloudSync
                    else -> Icons.Default.CloudDone
                },
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        !isOnline -> stringResource(R.string.my_apps_offline_banner)
                        isSyncing -> "Syncing queued Room records..."
                        pendingSyncCount > 0 -> "Connection restored • $pendingSyncCount record(s) queued"
                        else -> stringResource(R.string.my_apps_online_synced)
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val subtitle = when {
                    !isOnline && pendingSyncCount > 0 ->
                        "$pendingSyncCount offline event(s) queued — will auto-sync when internet returns."
                    !isOnline ->
                        "Showing cached download history & installed apps instantly from Room."
                    lastSyncAtMs > 0L ->
                        "Last sync: ${formatTimestamp(lastSyncAtMs)}"
                    else ->
                        "Room offline cache ready & monitoring connectivity."
                }
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isOnline && pendingSyncCount > 0 && !isSyncing) {
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onSyncNow,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("my_apps_sync_now_button")
                ) {
                    Text(stringResource(R.string.my_apps_sync_now), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun InstalledCacheCard(
    record: InstallationRecord,
    catalogApp: StoreApp?,
    installState: DownloadInstallState?,
    isOnline: Boolean,
    isActuallyInstalledOnDevice: Boolean,
    onOpenDetails: () -> Unit,
    onOpenApp: () -> Unit,
    onUpdateOrInstall: () -> Unit,
    onUninstall: () -> Unit
) {
    val displayName = catalogApp?.name?.ifBlank { null }
        ?: record.appName.ifBlank { record.packageName }
    val displayIcon = catalogApp?.iconUrl?.ifBlank { null } ?: record.iconUrl
    val latestCode = catalogApp?.resolvedPublishedVersionCode?.takeIf { it > 0 }
        ?: record.latestStoreVersionCode
    val latestName = catalogApp?.versionName?.ifBlank { null }
        ?: record.latestStoreVersionName.ifBlank { record.installedVersionName }
    val hasUpdate = isActuallyInstalledOnDevice && latestCode > record.installedVersionCode
    val certFingerprint = catalogApp?.signingCertSha256?.ifBlank { null } ?: record.signingCertSha256

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetails)
            .testTag("installed_app_card_${record.packageName}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AppIconImage(
                    iconUrl = displayIcon,
                    appName = displayName,
                    size = 48.dp,
                    cornerRadius = 12.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = record.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            text = when {
                                !isActuallyInstalledOnDevice -> "Uninstalled"
                                hasUpdate -> "Update v$latestName"
                                else -> "v${record.installedVersionName} (${record.installedVersionCode})"
                            },
                            color = when {
                                !isActuallyInstalledOnDevice -> MoonAskAmber
                                hasUpdate -> MoonAskCyanAccent
                                else -> MoonAskEmerald
                            }
                        )
                        if (certFingerprint.isNotBlank()) {
                            StatusPill(
                                text = "Signed • ${ApkSignatureVerifier.formatSha256ColonHex(certFingerprint).take(11)}...",
                                color = MoonAskBluePrimary
                            )
                        }
                        if (record.syncPending) {
                            StatusPill(text = "Pending Sync", color = MoonAskAmber)
                        }
                    }
                }
            }

            if (installState is DownloadInstallState.Downloading) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Downloading ${(installState.progress * 100).toInt()}%...",
                    fontSize = 11.sp,
                    color = MoonAskCyanAccent
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isActuallyInstalledOnDevice) {
                    OutlinedButton(
                        onClick = onUninstall,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text("Uninstall", fontSize = 12.sp)
                    }
                    Button(
                        onClick = if (hasUpdate) onUpdateOrInstall else onOpenApp,
                        modifier = Modifier.weight(1f),
                        enabled = !hasUpdate || isOnline,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hasUpdate) MoonAskCyanAccent else MoonAskBluePrimary,
                            contentColor = if (hasUpdate) Color.Black else Color.White
                        ),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text(
                            text = if (hasUpdate) {
                                if (isOnline) "Update" else "Offline"
                            } else "Open",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = onUpdateOrInstall,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text("Reinstall", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadHistoryCard(
    record: DownloadRecord,
    catalogApp: StoreApp?,
    isOnline: Boolean,
    onOpenDetails: () -> Unit,
    onInstallCachedApk: (File) -> Unit,
    onRedownload: () -> Unit
) {
    val displayName = catalogApp?.name?.ifBlank { null }
        ?: record.appName.ifBlank { record.packageName.ifBlank { record.appId } }
    val displayIcon = catalogApp?.iconUrl?.ifBlank { null } ?: record.iconUrl
    val cachedFile = remember(record.localApkPath) {
        record.localApkPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }
    val isRejected = record.status == "SIGNATURE_REJECTED"
    val isFailed = record.status == "FAILED" || isRejected

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetails)
            .testTag("download_history_card_${record.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AppIconImage(
                    iconUrl = displayIcon,
                    appName = displayName,
                    size = 46.dp,
                    cornerRadius = 10.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaLine = buildString {
                        append("v")
                        append(record.versionName.ifBlank { "1.0" })
                        if (record.fileSizeBytes > 0L) {
                            append(" • ")
                            append(NetworkDataMonitor.formatBytesToMb(record.fileSizeBytes))
                        }
                        append(" • ")
                        append(formatTimestamp(record.downloadedAt))
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                when {
                    isRejected -> {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskRose.copy(alpha = 0.14f),
                            modifier = Modifier.testTag("download_rejected_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.GppBad, contentDescription = null, tint = MoonAskRose, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.my_apps_signature_rejected),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MoonAskRose
                                )
                            }
                        }
                    }
                    record.signatureVerified -> {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskEmerald.copy(alpha = 0.14f),
                            modifier = Modifier.testTag("download_verified_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.my_apps_signature_verified),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MoonAskEmerald
                                )
                            }
                        }
                    }
                    else -> {
                        StatusPill(
                            text = record.status.replace("_", " "),
                            color = if (isFailed) MoonAskRose else MoonAskAmber
                        )
                    }
                }

                if (record.syncPending) {
                    StatusPill(text = "Queued for Sync", color = MoonAskAmber)
                }
            }

            if (record.signingCertSha256.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Signer SHA-256: ${ApkSignatureVerifier.formatSha256ColonHex(record.signingCertSha256).take(23)}...",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (cachedFile != null && !isRejected) {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onInstallCachedApk(cachedFile) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("install_cached_apk_${record.appId}"),
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Verify & Install Cached APK", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            } else if (!isRejected && catalogApp != null) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onRedownload,
                    enabled = isOnline,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Text(
                        text = if (isOnline) "Re-download Verified APK" else "Offline • Cached APK Removed",
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyMyAppsStateCard(
    title: String,
    subtitle: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = null,
                    tint = MoonAskBluePrimary,
                    modifier = Modifier.size(36.dp)
                )
            }
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1
        )
    }
}

private fun buildOfflineFallbackApp(record: InstallationRecord): StoreApp = StoreApp(
    id = record.appId.ifBlank { record.packageName },
    name = record.appName.ifBlank { record.packageName },
    packageName = record.packageName,
    categoryId = "tools",
    shortDescription = "Cached installed app",
    fullDescription = "Installed application tracked offline via MoonAsk Store Room cache.",
    iconUrl = record.iconUrl,
    screenshots = emptyList(),
    developerName = "MoonAsk Developer",
    developerUid = "",
    versionCode = record.latestStoreVersionCode.takeIf { it > 0 } ?: record.installedVersionCode,
    versionName = record.latestStoreVersionName.ifBlank { record.installedVersionName },
    signingCertSha256 = record.signingCertSha256,
    currentReleaseId = record.releaseId,
    publicationStatus = PublicationStatus.PUBLISHED
)

private fun formatTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "Recently"
    return runCatching {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(epochMs))
    }.getOrDefault("Recently")
}
