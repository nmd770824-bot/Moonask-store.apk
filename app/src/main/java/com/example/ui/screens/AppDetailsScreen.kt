package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Wifi
import com.example.data.model.UserRole
import com.example.util.QrCodeGenerator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.ui.components.AppIconImage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.example.data.ai.GeminiStoreAssistant
import com.example.data.installer.ApkPreparationStage
import com.example.data.installer.DiagnosticLevel
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.InstallDiagnosticsLogger
import com.example.data.installer.InstallErrorType
import com.example.data.installer.PackageInstallerManager
import com.example.ui.components.ApkPreparationProgressCard
import com.example.ui.components.TopHeaderDownloadsIndicator
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppDetailsScreen(
    appId: String,
    repository: StoreRepository,
    installerManager: PackageInstallerManager,
    aiAssistant: GeminiStoreAssistant,
    onBackClick: () -> Unit,
    onInstallApp: (StoreApp) -> Unit,
    onOpenDownloadsClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val apps by repository.apps.collectAsState()
    val favorites by repository.favorites.collectAsState()
    val reviewsMap by repository.reviews.collectAsState()
    val installStates by installerManager.installState.collectAsState()
    val registryTasks by ApkDownloadRegistry.tasks.collectAsState()
    val installations by repository.installations.collectAsState()
    val currentUser by repository.currentUser.collectAsState()
    val adminSpecialPasscode by repository.adminSpecialPasscode.collectAsState()

    val app = apps.find { it.id == appId }
    var shimmerTimedOut by remember(appId) { mutableStateOf(false) }
    LaunchedEffect(appId, app) {
        if (app == null) {
            shimmerTimedOut = false
            kotlinx.coroutines.delay(4000)
            shimmerTimedOut = true
        } else {
            shimmerTimedOut = false
        }
    }
    if (app == null) {
        if (!shimmerTimedOut) {
            AppDetailsShimmerSkeleton(onBackClick = onBackClick)
        } else {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("App Unavailable") },
                        navigationIcon = {
                            IconButton(onClick = onBackClick) {
                                Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp)
                        .testTag("app_details_unavailable"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = "Unavailable offline",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "App Details Unavailable",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "This app has not been cached for offline viewing yet or was removed from the store.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onBackClick) {
                            Text("Go Back")
                        }
                        Button(
                            onClick = {
                                shimmerTimedOut = false
                                repository.refreshStoreDataAsync()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            Text("Retry Sync")
                        }
                    }
                }
            }
        }
        return
    }

    val isFavorite = favorites.contains(app.id)
    val appReviews = reviewsMap[app.id] ?: emptyList()
    val installState = installStates[app.id] ?: installerManager.getStateForApp(app.id)
    val installerPlugin = remember(context, installerManager) {
        com.example.data.installer.MoonAskApkInstallerPlugin(context, installerManager)
    }
    val deviceCompatibility = remember(app.id, app.minSdk, app.supportedArchitectures, app.isSplitApkBundle) {
        installerPlugin.checkCompatibility(app)
    }
    val pluginSnapshot = remember(app.id, installState, app.versionCode, app.latestPublishedVersionCode) {
        installerPlugin.getStatusSnapshot(app)
    }
    val isInstalled = installerManager.isAppInstalled(app.packageName)
    val installedVersionCode = installerManager.getInstalledVersionCode(app.packageName)
    val installedVersionName = installerManager.getInstalledVersionName(app.packageName)
    val cloudOrDeviceHasUpdate = repository.hasUpdateAvailable(
        app = app,
        deviceInstalledVersionCode = installedVersionCode.takeIf { it > 0L }?.toInt()
    )

    LaunchedEffect(isInstalled, installState, app.id, installedVersionCode) {
        if (isInstalled || installState is DownloadInstallState.Installed) {
            val recordedCode = installedVersionCode.takeIf { it > 0L }?.toInt() ?: app.versionCode
            repository.recordAppInstallation(app, recordedCode, app.versionName)
        }
    }

    var showReviewDialog by remember { mutableStateOf(false) }
    var reviewRating by remember { mutableIntStateOf(5) }
    var reviewComment by remember { mutableStateOf("") }
    var reviewerNameInput by remember { mutableStateOf("") }

    var showReportDialog by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("Misleading content") }
    var reportDescription by remember { mutableStateOf("") }

    var isAiAuditing by remember { mutableStateOf(false) }
    var aiAuditReport by remember { mutableStateOf<String?>(null) }
    var aiAuditError by remember { mutableStateOf<String?>(null) }

    // Admin Special App Passcode state
    var showPasscodeDialog by remember { mutableStateOf(false) }
    var enteredPasscode by remember { mutableStateOf("") }
    var passcodeError by remember { mutableStateOf<String?>(null) }
    var isPasscodeUnlocked by remember { mutableStateOf(false) }

    // QR Code APK Download Modal state
    var showQrModal by remember { mutableStateOf(false) }
    var qrResolvedUrl by remember(app.id, app.apkDownloadUrl) { mutableStateOf(app.apkDownloadUrl) }
    LaunchedEffect(showQrModal, app.id) {
        if (showQrModal) {
            val signed = repository.resolveSignedApkDownloadUrl(app).getOrNull()
            if (!signed.isNullOrBlank()) {
                qrResolvedUrl = signed
            }
        }
    }

    fun onSafeInstallClick() {
        if (!deviceCompatibility.isCompatible || app.isSplitApkBundle) {
            scope.launch {
                installerPlugin.installOrUpdate(context, app)
            }
            return
        }
        if (app.isAdminSpecial && !isPasscodeUnlocked && !repository.isAppUnlocked(app.id) && !repository.isVerifiedSuperAdminActive()) {
            showPasscodeDialog = true
        } else {
            onInstallApp(app)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(app.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TopHeaderDownloadsIndicator(
                        tasks = registryTasks.values.toList(),
                        installStates = installStates,
                        recentlyInstalledCount = installations.count { it.status != "UNINSTALLED" },
                        onClick = onOpenDownloadsClick
                    )
                    IconButton(onClick = { repository.toggleFavorite(app.id) }) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (isFavorite) MoonAskRose else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { installerManager.shareAppViaGmail(app) }) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = "Share via Gmail",
                            tint = MoonAskBluePrimary
                        )
                    }
                    IconButton(
                        onClick = { showQrModal = true },
                        modifier = Modifier.testTag("app_detail_qr_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = "QR Code for App Detail Page",
                            tint = MoonAskCyanAccent
                        )
                    }
                    IconButton(onClick = { installerManager.shareAppNative(app) }) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Native Share"
                        )
                    }
                    IconButton(onClick = { showReportDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Flag,
                            contentDescription = "Report App",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("app_details_screen"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header: Icon, Name, Developer, Category
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIconImage(
                        iconUrl = app.iconUrl,
                        appName = app.name,
                        size = 80.dp,
                        cornerRadius = 18.dp
                    )

                    Spacer(modifier = Modifier.width(16.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = app.name,
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (app.isAdminSpecial) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MoonAskAmber.copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = "SPECIAL",
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MoonAskAmber
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = app.developerName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Verified Developer",
                                tint = MoonAskCyanAccent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = "${app.categoryId.replaceFirstChar { it.uppercase() }} • Contains Ads (None)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Admin Special App Callout
            if (app.isAdminSpecial) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MoonAskAmber.copy(alpha = 0.12f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MoonAskAmber,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Admin Special Application",
                                    fontWeight = FontWeight.Bold,
                                    color = MoonAskAmber,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = if (repository.isVerifiedSuperAdminActive()) "Super Admin logged in: Direct privileged access enabled." else "Restricted release: Enter Admin Special Passcode to install.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Quick Stats Row
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = String.format("%.1f", app.rating),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = MoonAskAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = if (app.reviewCount > 0) "${app.reviewCount} reviews" else "New app",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Box(modifier = Modifier.height(28.dp).width(1.dp).background(MaterialTheme.colorScheme.outline))

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${app.sizeMb} MB",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "Download Size",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Box(modifier = Modifier.height(28.dp).width(1.dp).background(MaterialTheme.colorScheme.outline))

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val downloadText = when {
                                app.downloadCount >= 1_000_000 -> "${app.downloadCount / 1_000_000}M+"
                                app.downloadCount >= 1_000 -> "${app.downloadCount / 1_000}k+"
                                else -> "${app.downloadCount}+"
                            }
                            Text(
                                text = downloadText,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "Downloads",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Box(modifier = Modifier.height(28.dp).width(1.dp).background(MaterialTheme.colorScheme.outline))

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "v${app.versionName}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "Version",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Download & Install Action Section
            item {
                val trackerStages = setOf(
                    ApkPreparationStage.QUEUED,
                    ApkPreparationStage.RESOLVING_SOURCE,
                    ApkPreparationStage.DOWNLOADING,
                    ApkPreparationStage.PAUSED,
                    ApkPreparationStage.VERIFYING_INTEGRITY,
                    ApkPreparationStage.STAGING_FILE_PROVIDER,
                    ApkPreparationStage.READY_FOR_INSTALL
                )
                val activeTrackerSnapshot = registryTasks[app.id]?.takeIf { it.stage in trackerStages }

                Column(modifier = Modifier.fillMaxWidth()) {
                    when {
                        activeTrackerSnapshot != null -> {
                            ApkPreparationProgressCard(
                                snapshot = activeTrackerSnapshot,
                                onPause = { installerManager.pauseDownload(app.id) },
                                onResume = { installerManager.resumeDownload(app.id) },
                                onCancel = { installerManager.cancelDownload(app.id) },
                                onRetry = { onSafeInstallClick() },
                                onInstallPrepared = { installerManager.installPreparedApk(app.id) }
                            )
                        }
                        installState is DownloadInstallState.Downloading -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (installState.networkType.contains("Wi-Fi", ignoreCase = true)) Icons.Default.Wifi else Icons.Default.SignalCellularAlt,
                                            contentDescription = installState.networkType,
                                            tint = MoonAskCyanAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = buildString {
                                                append("Downloading ${(installState.progress * 100).toInt()}%")
                                                if (installState.speedText.isNotBlank()) append(" • ${installState.speedText}")
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = com.example.data.installer.NetworkDataMonitor.formatDataUsage(
                                            installState.downloadedBytes,
                                            installState.totalBytes,
                                            installState.networkType
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { installState.progress },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                    color = MoonAskCyanAccent
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${installState.networkType} • Verifying stream chunks",
                                        fontSize = 11.sp,
                                        color = MoonAskCyanAccent
                                    )
                                    OutlinedButton(
                                        onClick = { installerManager.cancelDownload(app.id) },
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                        installState is DownloadInstallState.ReadyToInstall -> {
                            Button(
                                onClick = { installerManager.confirmReadyInstall(app.id, app.packageName) },
                                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("details_ready_install_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald)
                            ) {
                                Icon(imageVector = Icons.Default.Security, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Ready to Install • Tap to Confirm", fontWeight = FontWeight.Bold)
                            }
                        }
                        installState is DownloadInstallState.CheckingFile ||
                            installState is DownloadInstallState.UsingOriginalApk ||
                            installState is DownloadInstallState.Preparing ||
                            installState is DownloadInstallState.VerifyingChecksum -> {
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("details_progress_state_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    when (installState) {
                                        is DownloadInstallState.CheckingFile -> installState.message.ifBlank { "Checking file..." }
                                        is DownloadInstallState.UsingOriginalApk -> installState.message.ifBlank { "Using original APK..." }
                                        is DownloadInstallState.VerifyingChecksum -> installState.stageText.ifBlank { "Verifying APK integrity..." }
                                        else -> "Preparing APK..."
                                    }
                                )
                            }
                        }
                        installState is DownloadInstallState.Installing || installState is DownloadInstallState.PromptingInstaller -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        if (installState is DownloadInstallState.PromptingInstaller) {
                                            installerManager.launchPendingConfirmation(
                                                activityContext = context,
                                                appId = app.id,
                                                packageName = app.packageName,
                                                forceRelaunch = true
                                            )
                                        } else {
                                            onSafeInstallClick()
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(50.dp).testTag("details_installing_button"),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary.copy(alpha = 0.9f))
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        if (installState is DownloadInstallState.PromptingInstaller) {
                                            "Confirm Install"
                                        } else {
                                            "Installing..."
                                        },
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { installerManager.resetState(app.id) },
                                    modifier = Modifier.height(50.dp),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Reset")
                                }
                            }
                        }
                        installState is DownloadInstallState.Error -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MoonAskRose.copy(alpha = 0.12f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskRose.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ErrorOutline,
                                            contentDescription = "Install Error",
                                            tint = MoonAskRose,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = installState.message,
                                            color = MoonAskRose,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (installState.errorType == InstallErrorType.INSTALL_PERMISSION_REQUIRED) {
                                        Button(
                                            onClick = { installerManager.openUnknownAppSourcesSettings(app.id) },
                                            modifier = Modifier.weight(1f).height(50.dp).testTag("details_open_settings_button"),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black)
                                        ) {
                                            Text("Open Settings", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    if (installState.canRetry) {
                                        Button(
                                            onClick = {
                                                installerManager.resetState(app.id)
                                                onSafeInstallClick()
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(50.dp)
                                                .testTag("details_retry_button"),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MoonAskRose,
                                                contentColor = Color.White
                                            )
                                        ) {
                                            Icon(imageVector = Icons.Default.Refresh, contentDescription = null)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Retry", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        }
                                    } else if (installState.errorType == InstallErrorType.SIGNATURE_CONFLICT && isInstalled) {
                                        Button(
                                            onClick = { installerManager.uninstallApp(app.packageName) },
                                            modifier = Modifier.weight(1f).height(50.dp),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose, contentColor = Color.White)
                                        ) {
                                            Text("Uninstall Old Version", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                        isInstalled -> {
                            val hasNewerVersion = cloudOrDeviceHasUpdate
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (installedVersionCode > 0) {
                                    Text(
                                        text = buildString {
                                            append("Installed: v${installedVersionName ?: app.versionName} (Code $installedVersionCode)")
                                            if (hasNewerVersion) append(" • Update available: v${app.versionName} (Code ${app.versionCode})")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (hasNewerVersion) MoonAskCyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (hasNewerVersion) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { onSafeInstallClick() },
                                            modifier = Modifier.weight(1f).height(50.dp).testTag("details_update_button"),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                                        ) {
                                            Icon(imageVector = Icons.Default.Download, contentDescription = null)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Update", fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { installerManager.openInstalledAppWithFeedback(context, app.packageName, app.name) },
                                            modifier = Modifier.height(50.dp),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Text("Open")
                                        }
                                        OutlinedButton(
                                            onClick = { installerManager.uninstallApp(app.packageName) },
                                            modifier = Modifier.height(50.dp).testTag("details_uninstall_button"),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Text("Uninstall", color = MoonAskRose)
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { installerManager.openInstalledAppWithFeedback(context, app.packageName, app.name) },
                                            modifier = Modifier.weight(1f).height(50.dp).testTag("details_open_button"),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald)
                                        ) {
                                            Icon(imageVector = Icons.Default.CheckCircle, contentDescription = null)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Open", fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = { installerManager.uninstallApp(app.packageName) },
                                            modifier = Modifier.height(50.dp).testTag("details_uninstall_button"),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Text("Uninstall", color = MoonAskRose)
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onSafeInstallClick() },
                                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("details_install_button"),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (app.isAdminSpecial) MoonAskAmber else if (cloudOrDeviceHasUpdate) MoonAskCyanAccent else MoonAskBluePrimary,
                                        contentColor = if (app.isAdminSpecial || cloudOrDeviceHasUpdate) Color.Black else Color.White
                                    )
                                ) {
                                    Icon(
                                        imageVector = if (app.isAdminSpecial) Icons.Default.Lock else Icons.Default.Download,
                                        contentDescription = null
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = when {
                                            app.isAdminSpecial -> "Unlock & Install (${app.sizeMb} MB)"
                                            cloudOrDeviceHasUpdate -> "${pluginSnapshot.stage.buttonLabel} to v${app.versionName} (${app.sizeMb} MB)"
                                            else -> "${pluginSnapshot.stage.buttonLabel} (${app.sizeMb} MB)"
                                        },
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                }
                                if (!app.isAdminSpecial && !app.isSplitApkBundle) {
                                    OutlinedButton(
                                        onClick = { installerManager.downloadAndPrepareOnly(app) },
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("details_download_prepare_only_button"),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Icon(imageVector = Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Download & Prepare APK Only", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                if (app.apkDownloadUrl.startsWith("https://", ignoreCase = true) ||
                                    app.apkDownloadUrl.startsWith("http://", ignoreCase = true)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val launched = installerPlugin.openBrowserDownloadFallback(app.apkDownloadUrl)
                                            if (!launched) {
                                                Toast.makeText(context, "Unable to open browser download URL.", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().height(42.dp).testTag("details_browser_download_fallback"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(imageVector = Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Download APK in Browser (Fallback)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val compatColor = if (deviceCompatibility.isCompatible) MoonAskEmerald else MoonAskRose
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = compatColor.copy(alpha = 0.1f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, compatColor.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth().testTag("details_compatibility_banner")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = if (deviceCompatibility.isCompatible) {
                                    "✓ Compatible with this device • Min API ${app.minSdk} • ABIs: ${app.supportedArchitectures.ifEmpty { listOf("universal") }.joinToString(", ")}"
                                } else {
                                    "⚠ Compatibility Issue: ${deviceCompatibility.reasons.joinToString(" ")}"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = compatColor
                            )
                        }
                    }
                }
            }

            // Gmail & Native Share Callout Banner
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MoonAskCyanAccent.copy(alpha = 0.1f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = null,
                            tint = MoonAskCyanAccent,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Share via Gmail or Native Share",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Send a secure listing link and direct APK download URL with step-by-step install guide to friends.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { installerManager.shareAppViaGmail(app) }) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share",
                                tint = MoonAskCyanAccent
                            )
                        }
                    }
                }
            }

            // Gemini AI Permissions Safety Inspector
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Security,
                                    contentDescription = null,
                                    tint = MoonAskEmerald
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Package Security & SHA-256",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Button(
                                onClick = {
                                    isAiAuditing = true
                                    aiAuditError = null
                                    aiAuditReport = null
                                    scope.launch {
                                        val result = aiAssistant.analyzeApkPermissions(
                                            appName = app.name,
                                            permissions = app.permissions,
                                            onPartial = { partial -> aiAuditReport = partial }
                                        )
                                        result.fold(
                                            onSuccess = { report -> aiAuditReport = report },
                                            onFailure = { err -> aiAuditError = err.message ?: "Gemini permission audit failed." }
                                        )
                                        isAiAuditing = false
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent.copy(alpha = 0.2f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MoonAskCyanAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isAiAuditing) "Scanning..." else "Gemini Audit",
                                    color = MoonAskCyanAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Real Local / Downloaded APK SHA-256 Verification
                        val integritySnapshot = remember(
                            app.id,
                            app.packageName,
                            app.versionCode,
                            app.sha256Checksum,
                            app.localApkPath,
                            installState
                        ) {
                            installerManager.verifyDownloadedApkIntegrity(app)
                        }
                        val displayedExpectedSha = app.sha256Checksum.takeUnless {
                            it.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ignoreCase = true)
                        }.orEmpty()
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = when {
                                            integritySnapshot.actualSha256.isNotBlank() ->
                                                "SHA-256: ${integritySnapshot.actualSha256.take(18)}...${integritySnapshot.actualSha256.takeLast(6)}"
                                            displayedExpectedSha.isNotBlank() ->
                                                "Expected SHA-256: ${displayedExpectedSha.take(18)}...${displayedExpectedSha.takeLast(6)}"
                                            else -> "SHA-256: No verified APK checksum on record"
                                        },
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val badgeColor = if (integritySnapshot.isVerified) MoonAskEmerald else MoonAskRose
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = badgeColor.copy(alpha = 0.2f),
                                        modifier = Modifier.testTag("details_sha256_status_badge")
                                    ) {
                                        Text(
                                            text = integritySnapshot.statusLabel,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = badgeColor
                                        )
                                    }
                                }
                                Text(
                                    text = integritySnapshot.reason,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // AI Audit Output / Error
                        if (aiAuditError != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                )
                            ) {
                                Text(
                                    text = "Gemini Audit Error: ${aiAuditError!!}",
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        } else if (aiAuditReport != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.3f))
                            ) {
                                Text(
                                    text = aiAuditReport!!,
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Declared Permissions (${app.permissions.size}):",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            app.permissions.forEach { perm ->
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Text(
                                        text = perm,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Installation Diagnostics Card (URI Permissions & FileProvider Status)
            item {
                val clipboardManager = LocalClipboardManager.current
                val diagLogs by InstallDiagnosticsLogger.logs.collectAsState()
                val lastUriReports by InstallDiagnosticsLogger.lastUriReport.collectAsState()
                val lastFpReports by InstallDiagnosticsLogger.lastFileProviderReport.collectAsState()
                var showDiagnostics by remember(app.id) { mutableStateOf(false) }

                LaunchedEffect(installState) {
                    if (installState is DownloadInstallState.Error) {
                        showDiagnostics = true
                    }
                }

                val appLogs = remember(diagLogs, app.id) {
                    diagLogs.filter { it.appId == app.id || it.appId == "global" || it.appId.isBlank() }.takeLast(12).reversed()
                }
                val ur = lastUriReports[app.id]
                val fp = lastFpReports[app.id] ?: lastFpReports["global"]

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("install_diagnostics_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showDiagnostics = !showDiagnostics }
                                .padding(vertical = 6.dp, horizontal = 2.dp)
                                .testTag("toggle_install_diagnostics"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = Icons.Default.BugReport,
                                    contentDescription = "Installation Diagnostics",
                                    tint = if (installState is DownloadInstallState.Error) MoonAskRose else MoonAskCyanAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Installation Diagnostics (URI & FileProvider)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (appLogs.isEmpty()) "Inspect content:// grants & FileProvider authority"
                                        else "${appLogs.size} events captured • Tap to ${if (showDiagnostics) "hide" else "inspect"}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (showDiagnostics) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (showDiagnostics) "Collapse diagnostics" else "Expand diagnostics"
                            )
                        }

                        AnimatedVisibility(visible = showDiagnostics) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            InstallDiagnosticsLogger.inspectSourceUri(context, app.localApkUri, app.id)
                                            val cached = installerManager.superStorageManager.getCachedApkFile(app.packageName)
                                                ?: java.io.File(installerManager.superStorageManager.vaultDir, "${app.packageName}_v${app.versionCode}.apk")
                                            InstallDiagnosticsLogger.inspectFileProviderStatus(context, cached, app.id)
                                            Toast.makeText(context, "Diagnostics refreshed", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f).testTag("run_diagnostics_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Run Check", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            clipboardManager.setText(AnnotatedString(InstallDiagnosticsLogger.getFormattedReport(app.id)))
                                            Toast.makeText(context, "Diagnostic log copied", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f).testTag("copy_diagnostics_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Copy Report", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                // Source URI Status Block
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = "Original Document URI Status",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoonAskBluePrimary
                                        )
                                        val uriDisplay = ur?.uriString?.ifBlank { null }
                                            ?: app.localApkUri.ifBlank { "None recorded (downloads from MoonAsk Cloud Vault)" }
                                        Text(
                                            text = "URI: $uriDisplay",
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (ur != null) {
                                            Text(
                                                text = "Persistable Grant: ${ur.hasPersistedReadPermission} • Runtime Grant: ${ur.hasRuntimeReadPermission} • Stream Readable: ${ur.canOpenInputStream}",
                                                fontSize = 10.sp,
                                                color = if (ur.isAccessible) MoonAskEmerald else MoonAskRose
                                            )
                                            if (ur.displayName.isNotBlank()) {
                                                Text(
                                                    text = "File: ${ur.displayName} (${ur.sizeBytes} bytes, scheme: ${ur.scheme})",
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (ur.failureReason.isNotBlank()) {
                                                Text(
                                                    text = "Reason: ${ur.failureReason}",
                                                    fontSize = 10.sp,
                                                    color = MoonAskRose,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }

                                // FileProvider Status Block
                                if (fp != null) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = "FileProvider & Installer Status",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MoonAskCyanAccent
                                            )
                                            Text(
                                                text = "Authority: ${fp.authority} (Registered: ${fp.providerRegisteredInManifest}) • Install Permission: ${fp.canRequestPackageInstalls}",
                                                fontSize = 10.sp,
                                                color = if (fp.isReadyForNativeInstaller) MoonAskEmerald else MoonAskAmber
                                            )
                                            if (fp.resolvedContentUri.isNotBlank()) {
                                                Text(
                                                    text = "Content URI: ${fp.resolvedContentUri}",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (fp.failureReason.isNotBlank()) {
                                                Text(
                                                    text = "Issue: ${fp.failureReason}",
                                                    fontSize = 10.sp,
                                                    color = MoonAskRose
                                                )
                                            }
                                        }
                                    }
                                }

                                // Step Logs
                                if (appLogs.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "Recent Resolution Log",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            appLogs.forEach { entry ->
                                                val entryColor = when (entry.level) {
                                                    DiagnosticLevel.ERROR -> MoonAskRose
                                                    DiagnosticLevel.WARN -> MoonAskAmber
                                                    DiagnosticLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                                Text(
                                                    text = "[${entry.stage}] ${entry.message}",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = entryColor
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Screenshots Gallery
            if (app.screenshots.isNotEmpty()) {
                item {
                    Text(
                        text = "Screenshots Preview",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(app.screenshots) { screenshotUrl ->
                            Box(
                                modifier = Modifier
                                    .width(180.dp)
                                    .height(280.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                AsyncImage(
                                    model = screenshotUrl,
                                    contentDescription = "Screenshot",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                        }
                    }
                }
            }

            // What's New
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "What's New in v${app.versionName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = app.whatsNew,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Version History Component (User Request: Lists past uploaded APK versions, allowing rollback to previous builds)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = MoonAskCyanAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Version History & Builds",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MoonAskEmerald.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = "Latest: v${app.versionName} (${app.versionCode})",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoonAskEmerald
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (app.versionHistory.isEmpty()) {
                            Text(
                                text = "v${app.versionName} (Build ${app.versionCode}) is the active release. When new updates are published, earlier APK releases are archived here for one-click rollback.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                app.versionHistory.forEach { pastVersion ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = "v${pastVersion.versionName}",
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = "(Build ${pastVersion.versionCode})",
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    if (pastVersion.sizeMb > 0f) {
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = "• ${pastVersion.sizeMb} MB",
                                                            fontSize = 11.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                                if (pastVersion.releaseNotes.isNotBlank()) {
                                                    Text(
                                                        text = pastVersion.releaseNotes,
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    val rollbackApp = app.copy(
                                                        versionName = pastVersion.versionName,
                                                        versionCode = pastVersion.versionCode,
                                                        apkDownloadUrl = pastVersion.apkDownloadUrl.ifBlank { app.apkDownloadUrl },
                                                        sha256Checksum = pastVersion.sha256Checksum.ifBlank { app.sha256Checksum }
                                                    )
                                                    onInstallApp(rollbackApp)
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text("Rollback", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // About this app
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "About this application",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = app.fullDescription,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (app.supportEmail.isNotBlank() || app.privacyPolicyUrl.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Developer Contact & Policy", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                if (app.supportEmail.isNotBlank()) {
                                    Text("Support: ${app.supportEmail}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (app.privacyPolicyUrl.isNotBlank()) {
                                    Text("Privacy Policy: ${app.privacyPolicyUrl}", fontSize = 11.sp, color = MoonAskCyanAccent)
                                }
                            }
                        }
                    }
                }
            }

            // Ratings and Reviews
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Ratings & Reviews",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { showReviewDialog = true }) {
                        Text("Write a Review")
                    }
                }

                if (appReviews.isEmpty()) {
                    Text(
                        text = "No reviews yet. Be the first to share your experience!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        appReviews.forEach { review ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = review.authorName,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = review.date,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        repeat(review.rating) {
                                            Icon(
                                                imageVector = Icons.Default.Star,
                                                contentDescription = null,
                                                tint = MoonAskAmber,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = review.comment,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Write a Review Dialog
    if (showReviewDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showReviewDialog = false
            },
            title = { Text("Write a Review for ${app.name}", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Your Rating:")
                    Row(
                        modifier = Modifier.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        (1..5).forEach { star ->
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = "$star Stars",
                                tint = if (star <= reviewRating) MoonAskAmber else Color.Gray,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clickable { reviewRating = star }
                            )
                        }
                    }

                    if (currentUser == null) {
                        OutlinedTextField(
                            value = reviewerNameInput,
                            onValueChange = { reviewerNameInput = it },
                            label = { Text("Your Name (Optional)") },
                            placeholder = { Text("e.g. Android Explorer") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }

                    OutlinedTextField(
                        value = reviewComment,
                        onValueChange = { reviewComment = it },
                        label = { Text("Your Experience & Feedback") },
                        placeholder = { Text("What did you like or dislike about this app? How can the developer improve?") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (reviewComment.isNotBlank()) {
                            val authorName = if (reviewerNameInput.isNotBlank()) reviewerNameInput else (currentUser?.displayName ?: "Verified User")
                            repository.addReview(app.id, reviewRating, reviewComment, authorName)
                            showReviewDialog = false
                            reviewComment = ""
                            reviewerNameInput = ""
                            Toast.makeText(context, "Review published successfully!", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Please write a comment for your review", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    Text("Submit Review")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showReviewDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Report App Dialog
    if (showReportDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showReportDialog = false
            },
            title = { Text("Report ${app.name}") },
            text = {
                Column {
                    Text("Select reason:")
                    listOf("Suspicious APK / Malware", "Misleading description", "Copyright infringement", "Broken download").forEach { reason ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { reportReason = reason }
                                .padding(vertical = 4.dp)
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = reportReason == reason,
                                onClick = { reportReason = reason }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(reason, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(
                        value = reportDescription,
                        onValueChange = { reportDescription = it },
                        label = { Text("Additional details") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        repository.submitReport(app.id, app.name, reportReason, reportDescription)
                        showReportDialog = false
                        reportDescription = ""
                        Toast.makeText(context, "Report submitted for moderation review", Toast.LENGTH_LONG).show()
                    }
                ) {
                    Text("Submit Report")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showReportDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Admin Special App Passcode Verification Dialog
    if (showPasscodeDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showPasscodeDialog = false
                passcodeError = null
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = MoonAskAmber)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Admin Special App")
                }
            },
            text = {
                Column {
                    Text(
                        text = "This application is restricted by MoonAsk Super Admin. Please enter the special access passcode to install:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = enteredPasscode,
                        onValueChange = { enteredPasscode = it },
                        label = { Text("Passcode (e.g. 7996)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (passcodeError != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = passcodeError!!, color = MoonAskRose, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (repository.verifyAndUnlockSpecialApp(app.id, enteredPasscode)) {
                            isPasscodeUnlocked = true
                            showPasscodeDialog = false
                            passcodeError = null
                            Toast.makeText(context, "Passcode verified! Access granted.", Toast.LENGTH_SHORT).show()
                            onInstallApp(app)
                        } else {
                            passcodeError = "Incorrect passcode. Please contact MoonAsk Support (support@moonask.store)"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black)
                ) {
                    Text("Unlock & Install", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showPasscodeDialog = false
                    passcodeError = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showQrModal) {
        val clipboardManager = LocalClipboardManager.current
        val appDetailUrl = remember(app.id, app.packageName) {
            QrCodeGenerator.buildAppDetailPageUrl(app.id, app.packageName)
        }
        val directApkUrl = qrResolvedUrl.ifBlank { app.apkDownloadUrl }
        var qrTargetIsApk by remember(app.id) { mutableStateOf(false) }
        val activeQrIsApk = qrTargetIsApk && directApkUrl.isNotBlank()
        val targetQrUrl = if (activeQrIsApk) directApkUrl else appDetailUrl
        val qrMatrix = remember(targetQrUrl) {
            if (targetQrUrl.isNotBlank()) runCatching { QrCodeGenerator.encode(targetQrUrl) }.getOrNull() else null
        }
        AlertDialog(
            onDismissRequest = { showQrModal = false },
            modifier = Modifier.testTag("app_detail_qr_modal"),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.QrCode2,
                        contentDescription = null,
                        tint = MoonAskCyanAccent
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (activeQrIsApk) "Scan to Download APK" else "Scan for App Detail Page"
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "${app.name} • v${app.versionName}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (directApkUrl.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = !activeQrIsApk,
                                onClick = { qrTargetIsApk = false },
                                label = { Text("App Detail Page") },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("qr_mode_detail_page")
                            )
                            FilterChip(
                                selected = activeQrIsApk,
                                onClick = { qrTargetIsApk = true },
                                label = { Text("Direct APK") },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("qr_mode_apk_download")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    if (qrMatrix != null) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            tonalElevation = 2.dp
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .padding(14.dp)
                                    .size(210.dp)
                                    .testTag("app_detail_qr_canvas")
                            ) {
                                val quiet = 4
                                val total = qrMatrix.size + quiet * 2
                                val cell = size.width / total.toFloat()
                                drawRect(color = Color.White, size = size)
                                for (r in 0 until qrMatrix.size) {
                                    for (c in 0 until qrMatrix.size) {
                                        if (qrMatrix[r, c]) {
                                            drawRect(
                                                color = Color(0xFF0F172A),
                                                topLeft = Offset((c + quiet) * cell, (r + quiet) * cell),
                                                size = Size(cell + 0.5f, cell + 0.5f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = targetQrUrl,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (activeQrIsApk) {
                                "Scan with another Android device to download the verified APK directly."
                            } else {
                                "Scan with any mobile camera to open ${app.name}'s MoonAsk Store detail page."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Text(
                            text = "Unable to generate QR code for this listing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MoonAskRose
                        )
                    }
                }
            },
            confirmButton = {
                if (targetQrUrl.isNotBlank()) {
                    Button(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(targetQrUrl))
                            Toast.makeText(
                                context,
                                if (activeQrIsApk) "APK download link copied" else "App detail page link copied",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("qr_copy_link_button")
                    ) {
                        Text(if (activeQrIsApk) "Copy APK Link" else "Copy Detail Link")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showQrModal = false },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
fun rememberShimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "ShimmerTransition")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ShimmerTranslation"
    )
    val shimmerColors = listOf(
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f),
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    )
    return Brush.linearGradient(
        colors = shimmerColors,
        start = Offset.Zero,
        end = Offset(x = translateAnim, y = translateAnim)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailsShimmerSkeleton(onBackClick: () -> Unit) {
    val shimmerBrush = rememberShimmerBrush()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Box(
                        modifier = Modifier
                            .width(130.dp)
                            .height(20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(shimmerBrush)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("app_details_shimmer_skeleton"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header: Icon + Details
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(shimmerBrush)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.5f)
                                .height(16.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(shimmerBrush)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.35f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(shimmerBrush)
                        )
                    }
                }
            }

            // Quick Stats Card Skeleton
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        repeat(4) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .width(42.dp)
                                        .height(18.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(shimmerBrush)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .width(36.dp)
                                        .height(12.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(shimmerBrush)
                                )
                            }
                        }
                    }
                }
            }

            // Install Button Skeleton
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(shimmerBrush)
                )
            }

            // Screenshots Row Skeleton
            item {
                Column {
                    Box(
                        modifier = Modifier
                            .width(120.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(3) {
                            Box(
                                modifier = Modifier
                                    .width(150.dp)
                                    .height(240.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(shimmerBrush)
                            )
                        }
                    }
                }
            }

            // What's New Skeleton
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Box(
                            modifier = Modifier
                                .width(130.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(shimmerBrush)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(shimmerBrush)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.8f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(shimmerBrush)
                        )
                    }
                }
            }

            // About App Skeleton
            item {
                Column {
                    Box(
                        modifier = Modifier
                            .width(150.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.9f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(shimmerBrush)
                    )
                }
            }
        }
    }
}
