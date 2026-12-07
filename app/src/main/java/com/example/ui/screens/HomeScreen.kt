package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.res.painterResource
import com.example.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Publish
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.model.UserRole
import com.example.data.auth.GoogleAuthManager
import androidx.credentials.CredentialManager
import com.example.data.repository.StoreRepository
import com.example.ui.components.AppCardItem
import com.example.ui.components.AppIconImage
import com.example.ui.components.DiscoverReelsSection
import com.example.ui.components.TopHeaderDownloadsIndicator
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBlueDark
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskCyanLight
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskNavy
import com.example.ui.theme.MoonAskRose

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repository: StoreRepository,
    installerManager: PackageInstallerManager,
    onAppClick: (String) -> Unit,
    onSearchClick: () -> Unit,
    onAiAssistantClick: () -> Unit,
    onProfileClick: () -> Unit,
    onInstallApp: (StoreApp) -> Unit,
    onNavigateToLogin: (() -> Unit)? = null,
    onOpenDownloadsClick: () -> Unit = {},
    onReelClick: (String) -> Unit = {},
    onViewAllReelsClick: () -> Unit = {}
) {
    val apps by repository.apps.collectAsState()
    val categories by repository.categories.collectAsState()
    val currentUser by repository.currentUser.collectAsState()
    val installStates by installerManager.installState.collectAsState()
    val downloadTasks by ApkDownloadRegistry.tasks.collectAsState()
    val installations by repository.installations.collectAsState()
    val reels by repository.reels.collectAsState()
    val isReelsLoading by repository.isReelsLoading.collectAsState()
    val reelsSyncError by repository.reelsSyncError.collectAsState()

    val context = LocalContext.current
    var selectedCategoryId by remember { mutableStateOf("all") }
    var homeSearchQuery by remember { mutableStateOf("") }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showDebugPanel by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val syncError by repository.syncError.collectAsState()
    val isSyncing by repository.isSyncing.collectAsState()
    val showOnlyRealApps by repository.showOnlyRealApps.collectAsState()
    val remoteConfig by repository.remoteConfig.collectAsState()

    val publishedApps = remember(apps) {
        apps.filter {
            ((it.publicationStatus == PublicationStatus.PUBLISHED && it.isVisible) ||
                it.publicationStatus == PublicationStatus.APPROVED) &&
                !it.isAdminSpecial
        }.sortedWith(compareByDescending<StoreApp> { if (it.publishedAt > 0L) it.publishedAt else it.submittedAt })
    }

    // Real published apps always show; Store Catalogue Mode only hides demo catalog extras
    val storeDisplayApps = remember(publishedApps, showOnlyRealApps) {
        if (showOnlyRealApps) {
            publishedApps.filter { !it.isDemoCatalog }
        } else {
            publishedApps
        }
    }

    var isSlowConnection by remember { mutableStateOf(false) }
    var didAutoRetryConnection by remember { mutableStateOf(false) }

    LaunchedEffect(isSyncing, isRefreshing, storeDisplayApps.isEmpty()) {
        if (storeDisplayApps.isEmpty() && (isSyncing || isRefreshing)) {
            isSlowConnection = false
            delay(3500L)
            if (storeDisplayApps.isEmpty()) {
                isSlowConnection = true
            }
        } else {
            isSlowConnection = false
        }
    }

    LaunchedEffect(syncError, storeDisplayApps.isEmpty()) {
        if (syncError != null && storeDisplayApps.isEmpty() && !didAutoRetryConnection) {
            didAutoRetryConnection = true
            delay(1500L)
            isSlowConnection = false
            isRefreshing = true
            repository.refreshStoreDataAndWait()
            isRefreshing = false
        }
    }

    val featuredApps = storeDisplayApps.filter { it.isFeatured }
    val appsWithUpdates = storeDisplayApps.filter { app ->
        val installedVer = installerManager.getInstalledVersionCode(app.packageName)
        installerManager.isAppInstalled(app.packageName) && app.versionCode > installedVer && installedVer > 0
    }
    val filteredApps = when (selectedCategoryId) {
        "all" -> storeDisplayApps
        "updates" -> appsWithUpdates
        else -> storeDisplayApps.filter { it.categoryId.equals(selectedCategoryId, ignoreCase = true) }
    }

    val discoverReels = remember(reels, selectedCategoryId, storeDisplayApps) {
        val publishedReels = reels.filter {
            it.status.uppercase() in setOf("PUBLISHED", "APPROVED", "")
        }
        if (selectedCategoryId == "all" || selectedCategoryId == "updates") {
            publishedReels
        } else {
            val categoryAppIds = storeDisplayApps
                .filter { it.categoryId.equals(selectedCategoryId, ignoreCase = true) }
                .map { it.id }
                .toSet()
            val matched = publishedReels.filter { it.linkedAppId in categoryAppIds }
            matched.ifEmpty { publishedReels }
        }
    }

    val homeSearchResults = remember(homeSearchQuery, storeDisplayApps) {
        if (homeSearchQuery.isBlank()) {
            emptyList()
        } else {
            val q = homeSearchQuery.trim().lowercase()
            storeDisplayApps.filter { app ->
                app.name.lowercase().contains(q) ||
                app.shortDescription.lowercase().contains(q) ||
                app.fullDescription.lowercase().contains(q) ||
                app.developerName.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q) ||
                app.categoryId.lowercase().contains(q)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                scope.launch {
                    isRefreshing = true
                    repository.refreshStoreData()
                    delay(800)
                    isRefreshing = false
                }
            },
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("home_screen"),
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
        // Top MoonAsk Header
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onLongPress = {
                                            showDebugPanel = true
                                        }
                                    )
                                }
                                .testTag("home_moonask_logo"),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.moonask_logo),
                                contentDescription = "MoonAsk Store Logo",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "MoonAsk Store",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.5.sp
                                ),
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Official Android Distribution",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TopHeaderDownloadsIndicator(
                            tasks = downloadTasks.values.toList(),
                            installStates = installStates,
                            recentlyInstalledCount = installations.count { it.status != "UNINSTALLED" },
                            onClick = onOpenDownloadsClick
                        )

                        IconButton(
                            onClick = {
                                scope.launch {
                                    isRefreshing = true
                                    repository.refreshStoreData()
                                    delay(600)
                                    isRefreshing = false
                                }
                            },
                            modifier = Modifier.testTag("home_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Sync Store",
                                tint = if (isRefreshing || isSyncing) MoonAskCyanAccent else MaterialTheme.colorScheme.onBackground
                            )
                        }

                        IconButton(
                            onClick = onAiAssistantClick,
                            modifier = Modifier.testTag("home_ai_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Gemini AI",
                                tint = MoonAskCyanAccent
                            )
                        }

                        IconButton(
                            onClick = onProfileClick,
                            modifier = Modifier.testTag("home_profile_avatar")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = (currentUser?.displayName?.take(1) ?: "U").uppercase(),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Live Dynamic Search Bar + Google "G" Circle Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(24.dp))
                            .testTag("home_search_bar"),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        tonalElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "Search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            BasicTextField(
                                value = homeSearchQuery,
                                onValueChange = { homeSearchQuery = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("home_search_input"),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                decorationBox = { innerTextField ->
                                    if (homeSearchQuery.isEmpty()) {
                                        Text(
                                            text = "Search apps, categories, developers...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    innerTextField()
                                }
                            )

                            if (homeSearchQuery.isNotBlank()) {
                                IconButton(
                                    onClick = { homeSearchQuery = "" },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MoonAskCyanAccent.copy(alpha = 0.15f),
                                modifier = Modifier.clickable { onAiAssistantClick() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MoonAskCyanAccent,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "AI Search",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MoonAskCyanAccent
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    // Circular Google ("G") Button right next to search bar
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { showAccountDialog = true }
                            .testTag("home_google_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "G",
                                fontWeight = FontWeight.Black,
                                fontSize = 18.sp,
                                color = MoonAskBluePrimary
                            )
                        }
                    }
                }
            }
        }

        if (remoteConfig.maintenanceMode || (remoteConfig.homeBannerEnabled && remoteConfig.homeBannerText.isNotBlank())) {
            item(key = "home_remote_config_banner") {
                val isMaint = remoteConfig.maintenanceMode
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("home_remote_banner"),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isMaint) MoonAskRose.copy(alpha = 0.16f) else MoonAskCyanAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, if (isMaint) MoonAskRose.copy(alpha = 0.5f) else MoonAskCyanAccent.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isMaint) Icons.Default.Warning else Icons.Default.Notifications,
                            contentDescription = null,
                            tint = if (isMaint) MoonAskRose else MoonAskCyanAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isMaint) {
                                remoteConfig.homeBannerText.ifBlank { "Store maintenance is currently in progress." }
                            } else {
                                remoteConfig.homeBannerText
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (homeSearchQuery.isNotBlank()) {
            // Live Search Results
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Results for \"$homeSearchQuery\" (${homeSearchResults.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MoonAskCyanAccent
                        )
                        Text(
                            text = "Clear ✕",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoonAskRose,
                            modifier = Modifier.clickable { homeSearchQuery = "" }
                        )
                    }
                }
            }

            if (homeSearchResults.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No applications matching \"$homeSearchQuery\"",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "We couldn't find any approved apps in the cloud matching your query. Check the spelling or browse categories.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedButton(onClick = { homeSearchQuery = "" }) {
                                Text("Show All Applications")
                            }
                        }
                    }
                }
            } else {
                items(homeSearchResults, key = { it.id }) { app ->
                    val installState = installStates[app.id] ?: installerManager.getStateForApp(app.id)
                    val isInstalled = installerManager.isAppInstalled(app.packageName)
                    val installedVersion = installerManager.getInstalledVersionCode(app.packageName)
                    val hasUpdate = isInstalled && app.versionCode > installedVersion && installedVersion > 0

                    AppCardItem(
                        app = app,
                        installState = installState,
                        isInstalled = isInstalled,
                        hasUpdate = hasUpdate,
                        onAppClick = { onAppClick(app.id) },
                        onInstallClick = { onInstallApp(app) },
                        onOpenClick = { installerManager.openInstalledApp(app.packageName) },
                        onDownloadApkClick = { onInstallApp(app) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }
        } else {
        // Hero Spotlight Banner
        item {
            val heroApp = featuredApps.firstOrNull() ?: publishedApps.firstOrNull()
            if (heroApp != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clickable { onAppClick(heroApp.id) }
                        .testTag("hero_banner"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MoonAskNavy)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(MoonAskNavy, MoonAskBlueDark, Color(0xFF0F172A))
                                )
                            )
                            .padding(18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIconImage(
                                iconUrl = heroApp.iconUrl,
                                appName = heroApp.name,
                                size = 76.dp,
                                cornerRadius = 18.dp
                            )

                            Spacer(modifier = Modifier.width(16.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MoonAskAmber
                                ) {
                                    Text(
                                        text = "★ EDITOR'S SPOTLIGHT",
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.Black
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = heroApp.name,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = heroApp.shortDescription,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.8f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Horizontal Categories Filter Chips
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Spacer(modifier = Modifier.width(16.dp))
                FilterChip(
                    selected = selectedCategoryId == "all",
                    onClick = { selectedCategoryId = "all" },
                    label = { Text("All Apps") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
                if (appsWithUpdates.isNotEmpty()) {
                    FilterChip(
                        selected = selectedCategoryId == "updates",
                        onClick = { selectedCategoryId = "updates" },
                        label = { Text("Updates (${appsWithUpdates.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MoonAskAmber,
                            selectedLabelColor = Color.Black
                        )
                    )
                }
                categories.forEach { category ->
                    FilterChip(
                        selected = selectedCategoryId == category.id,
                        onClick = { selectedCategoryId = category.id },
                        label = { Text(category.name) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
            }
        }

        if (selectedCategoryId == "updates") {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = MoonAskAmber.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Pending App Updates (${appsWithUpdates.size})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "New releases ready with enhancements & security fixes.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = {
                                appsWithUpdates.firstOrNull()?.let { app ->
                                    onInstallApp(app)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Update All", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Reels Section (Short-form vertical app preview videos pulled from Firestore)
        item(key = "discover_reels_section") {
            DiscoverReelsSection(
                reels = discoverReels,
                isLoading = isReelsLoading,
                syncError = reelsSyncError,
                onReelClick = onReelClick,
                onViewAllClick = onViewAllReelsClick,
                onAppClick = onAppClick,
                onRetryClick = { repository.refreshReelsFromFirestore() }
            )
        }

        // "Your published app" Banner (Matching PDF Page 1)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clickable { onProfileClick() },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MoonAskNavy)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(MoonAskNavy, Color(0xFF1E3A8A), MoonAskBluePrimary)
                            )
                        )
                        .padding(18.dp)
                ) {
                    Text(
                        text = "Your published app",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Your published app",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Manage, update and grow your apps on MoonAsk",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 2.dp, bottom = 12.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.White.copy(alpha = 0.2f),
                        modifier = Modifier.clickable { onProfileClick() }
                    ) {
                        Text(
                            text = "View Apps →",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        if ((isSyncing || isRefreshing) && storeDisplayApps.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp)
                        .testTag("connecting_store_state_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MoonAskBluePrimary.copy(alpha = 0.08f)
                    ),
                    border = BorderStroke(1.dp, MoonAskBluePrimary.copy(alpha = 0.28f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            color = MoonAskBluePrimary,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Connecting...",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (isSlowConnection) {
                                "Connection is taking longer than expected. Still connecting — or tap Retry."
                            } else {
                                "Loading published applications from MoonAsk Store..."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (isSlowConnection) {
                            Spacer(modifier = Modifier.height(16.dp))
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isSlowConnection = false
                                        isRefreshing = true
                                        repository.refreshStoreDataAndWait()
                                        isRefreshing = false
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("retry_slow_connection_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry")
                            }
                        }
                    }
                }
            }
        } else if (syncError != null && storeDisplayApps.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp)
                        .testTag("error_store_state_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MoonAskAmber.copy(alpha = 0.08f)
                    ),
                    border = BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(MoonAskAmber.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = null,
                                tint = MoonAskAmber,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Connection Unavailable",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = syncError?.takeIf { it.isNotBlank() }
                                ?: "Store connection is slow or temporarily unavailable. Tap Retry to reconnect.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    isSlowConnection = false
                                    isRefreshing = true
                                    repository.refreshStoreDataAndWait()
                                    isRefreshing = false
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                            modifier = Modifier.testTag("retry_connection_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = Color.White
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry", color = Color.White)
                        }
                    }
                }
            }
        } else if (storeDisplayApps.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp)
                        .testTag("empty_store_state_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(MoonAskBluePrimary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = null,
                                tint = MoonAskBluePrimary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "MoonAsk Store",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "No applications published yet. Pull down or tap below to check for newly approved apps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isRefreshing = true
                                        repository.refreshStoreData()
                                        delay(800)
                                        isRefreshing = false
                                    }
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Sync Store")
                            }
                            Button(
                                onClick = onProfileClick,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Publish,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = Color.White
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Publish First App", color = Color.White)
                            }
                        }
                    }
                }
            }
        } else {
            // Recommended for you (Matching PDF Page 1 3-item Grid/Row)
            item {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recommended for you",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "See all ›",
                        fontSize = 12.sp,
                        color = MoonAskBluePrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onSearchClick() }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val recommendedList = storeDisplayApps.filter { !it.isAdminSpecial }.take(3)
                    recommendedList.forEach { app ->
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onAppClick(app.id) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AppIconImage(
                                    iconUrl = app.iconUrl,
                                    appName = app.name,
                                    size = 62.dp,
                                    cornerRadius = 14.dp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = app.name,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Star,
                                        contentDescription = null,
                                        tint = MoonAskAmber,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = String.format("%.1f", app.rating),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                val isInstalled = installerManager.isAppInstalled(app.packageName)
                                val installedVersion = installerManager.getInstalledVersionCode(app.packageName)
                                val hasUpdate = isInstalled && app.versionCode > installedVersion && installedVersion > 0
                                val state = installStates[app.id] ?: installerManager.getStateForApp(app.id)
                                if (state is com.example.data.installer.DownloadInstallState.Downloading) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        LinearProgressIndicator(
                                            progress = { state.progress },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp)),
                                            color = MoonAskCyanAccent
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${(state.progress * 100).toInt()}% • ${state.networkType}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoonAskCyanAccent
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            when {
                                                state is com.example.data.installer.DownloadInstallState.ReadyToInstall ||
                                                    state is com.example.data.installer.DownloadInstallState.PromptingInstaller ||
                                                    state is com.example.data.installer.DownloadInstallState.Error ||
                                                    hasUpdate -> onInstallApp(app)
                                                isInstalled -> installerManager.openInstalledAppWithFeedback(context, app.packageName, app.name)
                                                else -> onInstallApp(app)
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(30.dp),
                                        shape = RoundedCornerShape(15.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = when {
                                                state is com.example.data.installer.DownloadInstallState.ReadyToInstall ||
                                                    state is com.example.data.installer.DownloadInstallState.PromptingInstaller -> MoonAskEmerald
                                                state is com.example.data.installer.DownloadInstallState.Error -> MoonAskRose
                                                hasUpdate -> MoonAskCyanAccent
                                                isInstalled -> MoonAskEmerald
                                                else -> MoonAskBluePrimary
                                            },
                                            contentColor = if (hasUpdate && state !is com.example.data.installer.DownloadInstallState.Error) Color.Black else Color.White
                                        ),
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        when (state) {
                                            is com.example.data.installer.DownloadInstallState.CheckingFile -> Text("Checking...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.UsingOriginalApk -> Text("Using APK...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.VerifyingChecksum -> Text("Verifying...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.Preparing -> Text("Preparing...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.ReadyToInstall,
                                            is com.example.data.installer.DownloadInstallState.PromptingInstaller -> Text("Confirm", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            is com.example.data.installer.DownloadInstallState.Installing -> Text("Installing...", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            is com.example.data.installer.DownloadInstallState.Error -> Text("Retry", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            else -> Text(if (hasUpdate) "Update" else if (isInstalled) "Open" else "Install", fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Popular Section (Matching PDF Page 1 3-item Grid/Row)
        item {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Popular",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "See all ›",
                        fontSize = 12.sp,
                        color = MoonAskBluePrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onSearchClick() }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val popularList = storeDisplayApps.filter { !it.isAdminSpecial }.drop(1).take(3)
                    popularList.forEach { app ->
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onAppClick(app.id) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AppIconImage(
                                    iconUrl = app.iconUrl,
                                    appName = app.name,
                                    size = 62.dp,
                                    cornerRadius = 14.dp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = app.name,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Star,
                                        contentDescription = null,
                                        tint = MoonAskAmber,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = String.format("%.1f", app.rating),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                val isInstalled = installerManager.isAppInstalled(app.packageName)
                                val installedVersion = installerManager.getInstalledVersionCode(app.packageName)
                                val hasUpdate = isInstalled && app.versionCode > installedVersion && installedVersion > 0
                                val state = installStates[app.id] ?: installerManager.getStateForApp(app.id)
                                if (state is com.example.data.installer.DownloadInstallState.Downloading) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        LinearProgressIndicator(
                                            progress = { state.progress },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp)),
                                            color = MoonAskCyanAccent
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${(state.progress * 100).toInt()}% • ${state.networkType}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoonAskCyanAccent
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            when {
                                                state is com.example.data.installer.DownloadInstallState.ReadyToInstall ||
                                                    state is com.example.data.installer.DownloadInstallState.PromptingInstaller ||
                                                    state is com.example.data.installer.DownloadInstallState.Error ||
                                                    hasUpdate -> onInstallApp(app)
                                                isInstalled -> installerManager.openInstalledAppWithFeedback(context, app.packageName, app.name)
                                                else -> onInstallApp(app)
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(30.dp),
                                        shape = RoundedCornerShape(15.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = when {
                                                state is com.example.data.installer.DownloadInstallState.ReadyToInstall ||
                                                    state is com.example.data.installer.DownloadInstallState.PromptingInstaller -> MoonAskEmerald
                                                state is com.example.data.installer.DownloadInstallState.Error -> MoonAskRose
                                                hasUpdate -> MoonAskCyanAccent
                                                isInstalled -> MoonAskEmerald
                                                else -> MoonAskBluePrimary
                                            },
                                            contentColor = if (hasUpdate && state !is com.example.data.installer.DownloadInstallState.Error) Color.Black else Color.White
                                        ),
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        when (state) {
                                            is com.example.data.installer.DownloadInstallState.CheckingFile -> Text("Checking...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.UsingOriginalApk -> Text("Using APK...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.VerifyingChecksum -> Text("Verifying...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.Preparing -> Text("Preparing...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.ReadyToInstall,
                                            is com.example.data.installer.DownloadInstallState.PromptingInstaller -> Text("Confirm", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.Installing -> Text("Installing...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            is com.example.data.installer.DownloadInstallState.Error -> Text("Retry", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            else -> Text(if (hasUpdate) "Update" else if (isInstalled) "Open" else "Install", fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Featured Apps Section (Horizontal Cards)
        if (selectedCategoryId == "all" && featuredApps.isNotEmpty()) {
            item {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Text(
                        text = "Featured Releases",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(featuredApps) { app ->
                            Card(
                                modifier = Modifier
                                    .width(150.dp)
                                    .clickable { onAppClick(app.id) },
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .align(Alignment.CenterHorizontally),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(
                                            model = app.iconUrl,
                                            contentDescription = app.name,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = app.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${app.sizeMb} MB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = null,
                                            tint = MoonAskAmber,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = "${app.rating}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Main Apps Feed Section
        item {
            Text(
                text = if (selectedCategoryId == "all") "Popular & Recommended" else "Apps in ${categories.find { it.id == selectedCategoryId }?.name ?: ""}",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 10.dp),
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        items(filteredApps, key = { it.id }) { app ->
            val installState = installStates[app.id] ?: installerManager.getStateForApp(app.id)
            val isInstalled = installerManager.isAppInstalled(app.packageName)
            val installedVersion = installerManager.getInstalledVersionCode(app.packageName)
            val hasUpdate = isInstalled && app.versionCode > installedVersion && installedVersion > 0

            AppCardItem(
                app = app,
                installState = installState,
                isInstalled = isInstalled,
                hasUpdate = hasUpdate,
                onAppClick = { onAppClick(app.id) },
                onInstallClick = { onInstallApp(app) },
                onOpenClick = { installerManager.openInstalledApp(app.packageName) },
                onDownloadApkClick = { onInstallApp(app) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        }
        }
    }
    }

    // Floating Gemini AI Chat FAB within the store
    FloatingActionButton(
        onClick = onAiAssistantClick,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = 16.dp)
            .testTag("floating_gemini_ai_fab"),
        shape = CircleShape,
        containerColor = MoonAskBluePrimary,
        contentColor = Color.White,
        elevation = FloatingActionButtonDefaults.elevation(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = "Ask Gemini AI",
                tint = MoonAskCyanAccent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "AI Search",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }
    }
}

    // Account Switcher / Google Sign-In Dialog
    if (showAccountDialog) {
        val focusManager = LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showAccountDialog = false
            },
            icon = {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    Text("G", fontSize = 26.sp, fontWeight = FontWeight.Black, color = MoonAskBluePrimary)
                }
            },
            title = {
                Text(
                    text = if (currentUser != null && currentUser?.role != UserRole.GUEST) "Account Connected" else "Sign In to MoonAsk Store",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (currentUser != null && currentUser?.role != UserRole.GUEST) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                val uname = currentUser?.username?.ifBlank { currentUser?.displayName } ?: currentUser?.displayName ?: "User"
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(MoonAskBluePrimary),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(uname.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(text = uname, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text(text = currentUser?.email ?: (currentUser?.mobileNumber ?: ""), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Role: ${currentUser?.role?.name ?: "USER"}",
                                        fontSize = 11.sp,
                                        color = MoonAskCyanAccent,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Verified (${currentUser?.authProvider ?: "EMAIL"})",
                                        fontSize = 11.sp,
                                        color = MoonAskEmerald,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    if (currentUser == null || currentUser?.role == UserRole.GUEST) {
                        val legacyGoogleLauncher = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.StartActivityForResult()
                        ) { activityResult ->
                            GoogleAuthManager.completeLegacyGoogleSignInResult(
                                context = context,
                                data = activityResult.data,
                                scope = scope,
                                onGoogleIdTokenReceived = { },
                                onAuthSuccess = { authedUser ->
                                    val res = repository.loginWithGoogleUser(authedUser, fromVerifiedGoogleIdToken = true)
                                    if (res.isSuccess) {
                                        repository.startCloudSync()
                                        Toast.makeText(context, "Signed in as ${authedUser.displayName}", Toast.LENGTH_SHORT).show()
                                        showAccountDialog = false
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.exceptionOrNull()?.localizedMessage ?: "Sign-in denied",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                onAuthError = { err ->
                                    Toast.makeText(context, "Google Sign-In failed: $err", Toast.LENGTH_LONG).show()
                                },
                                onAuthCancelled = { }
                            )
                        }

                        Text(
                            text = "Sign in to upload apps, verify your mobile number, and sync across devices:",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = {
                                val credentialManager = CredentialManager.create(context)
                                GoogleAuthManager.onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onGoogleIdTokenReceived = { },
                                    onAuthSuccess = { authedUser ->
                                        val res = repository.loginWithGoogleUser(authedUser, fromVerifiedGoogleIdToken = true)
                                        if (res.isSuccess) {
                                            repository.startCloudSync()
                                            Toast.makeText(context, "Signed in as ${authedUser.displayName}", Toast.LENGTH_SHORT).show()
                                            showAccountDialog = false
                                        } else {
                                            Toast.makeText(
                                                context,
                                                res.exceptionOrNull()?.localizedMessage ?: "Sign-in denied",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    },
                                    onAuthError = { err ->
                                        Toast.makeText(context, "Google Sign-In failed: $err", Toast.LENGTH_LONG).show()
                                    },
                                    onAuthCancelled = {
                                        // User dismissed bottom sheet
                                    },
                                    onLaunchLegacyFallback = { intent ->
                                        legacyGoogleLauncher.launch(intent)
                                    }
                                )
                            },
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("G", fontWeight = FontWeight.Black, fontSize = 16.sp, color = Color.White)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Continue with Google", fontWeight = FontWeight.Bold)
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        OutlinedButton(
                            onClick = {
                                focusManager.clearFocus()
                                showAccountDialog = false
                                onNavigateToLogin?.invoke()
                            },
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Email / Password / Mobile OTP Sign In", fontSize = 12.sp)
                        }
                    }

                    if (currentUser != null && currentUser?.role != UserRole.GUEST) {
                        TextButton(
                            onClick = {
                                focusManager.clearFocus()
                                val cm = CredentialManager.create(context)
                                repository.logout(cm, scope)
                                showAccountDialog = false
                                Toast.makeText(context, "Logged out securely", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Log Out", color = MoonAskRose, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showAccountDialog = false
                }) {
                    Text("Close")
                }
            }
        )
    }

    // Hidden Debug Diagnostics Panel (Triggered by long-press on MoonAsk logo)
    if (showDebugPanel) {
        val isSignedInUser = currentUser != null && currentUser?.role != UserRole.GUEST
        AlertDialog(
            onDismissRequest = { showDebugPanel = false },
            title = {
                Text(
                    text = "🛠️ MoonAsk Store Diagnostics",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Session: ${if (isSignedInUser) "Authenticated (${currentUser?.authProvider})" else "Guest Catalog Mode"}",
                        fontWeight = FontWeight.Bold,
                        color = if (isSignedInUser) MoonAskEmerald else MoonAskAmber
                    )
                    Text(text = "Total Apps in Memory: ${apps.size}", fontSize = 13.sp)
                    Text(text = "Approved Published Apps: ${storeDisplayApps.size}", fontSize = 13.sp)
                    Text(
                        text = "Last Sync Error: ${syncError ?: "None (Clean)"}",
                        fontSize = 13.sp,
                        color = if (syncError != null) MoonAskRose else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Realtime Status: Active (LIVE)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoonAskCyanAccent
                    )
                    Text(
                        text = "Active Account: ${currentUser?.displayName ?: "Guest"} (${currentUser?.role?.name ?: "GUEST"})",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            isRefreshing = true
                            repository.refreshStoreData()
                            delay(600)
                            isRefreshing = false
                        }
                    }
                ) {
                    Text("Sync / Reload Now")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDebugPanel = false }) {
                    Text("Close")
                }
            }
        )
    }
}
