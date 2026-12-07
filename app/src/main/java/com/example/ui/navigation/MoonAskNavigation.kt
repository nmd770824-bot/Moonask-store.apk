package com.example.ui.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.ai.GeminiStoreAssistant
import com.example.data.installer.ApkPreparationStage
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.ApkDownloadService
import com.example.data.installer.LaunchPermissionsChecker
import com.example.data.installer.PackageInstallerManager
import com.example.data.installer.SelfUpdateForegroundService
import com.example.data.installer.SelfUpdateServiceCoordinator
import com.example.data.model.SelfUpdateTransferState
import com.example.data.model.StoreApp
import com.example.data.model.UserChannel
import com.example.data.repository.StoreRepository
import com.example.ui.components.AppIconImage
import com.example.ui.components.AppInstallFlowDialog
import com.example.ui.components.DownloadManagerModalSheet
import com.example.ui.components.FloatingDownloadTrackerPill
import com.example.ui.components.GeminiAiAssistantDialog
import com.example.ui.screens.AppDetailsScreen
import com.example.ui.screens.CategoriesScreen
import com.example.ui.screens.ChannelScreen
import com.example.ui.screens.DeveloperPortalScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.MyAppsScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.ReelsScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SuperAdminScreen
import com.example.ui.screens.TermsPrivacyScreen
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import kotlinx.coroutines.launch

enum class Screen {
    HOME,
    APPS,
    MY_APPS,
    REELS,
    PROFILE,
    DETAILS,
    SEARCH,
    DEVELOPER_PORTAL,
    ADMIN_CONSOLE,
    TERMS_PRIVACY,
    LOGIN,
    CHANNEL
}

@Composable
fun MoonAskApp(
    repository: StoreRepository,
    installerManager: PackageInstallerManager,
    aiAssistant: GeminiStoreAssistant,
    initialAppId: String? = null,
    initialScreen: Screen? = null
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val currentUser by repository.currentUser.collectAsState()
    val adminAuthViewModel = remember(context) { com.example.ui.viewmodel.AdminAuthViewModel(context) }

    val startScreen = remember(initialAppId, initialScreen) {
        when {
            initialAppId != null -> Screen.DETAILS
            initialScreen != null -> initialScreen
            else -> Screen.HOME
        }
    }
    var currentScreen by remember { mutableStateOf(startScreen) }
    var selectedAppId by remember { mutableStateOf<String?>(initialAppId) }
    var selectedChannelId by remember { mutableStateOf<String?>(null) }
    var selectedReelId by remember { mutableStateOf<String?>(null) }
    var showCenterPlusOptions by remember { mutableStateOf(false) }
    var showAiAssistantDialog by remember { mutableStateOf(false) }

    // Screen stack for back navigation
    var screenStack by remember {
        mutableStateOf(
            if (startScreen != Screen.HOME) listOf(Screen.HOME, startScreen) else listOf(Screen.HOME)
        )
    }

    LaunchedEffect(initialAppId) {
        if (!initialAppId.isNullOrBlank() && selectedAppId != initialAppId) {
            selectedAppId = initialAppId
            currentScreen = Screen.DETAILS
            if (screenStack.lastOrNull() != Screen.DETAILS) {
                screenStack = screenStack + Screen.DETAILS
            }
        }
    }

    LaunchedEffect(initialScreen) {
        if (initialScreen != null && initialAppId.isNullOrBlank()) {
            currentScreen = initialScreen
            screenStack = if (initialScreen != Screen.HOME) listOf(Screen.HOME, initialScreen) else listOf(Screen.HOME)
        }
    }

    val storeSelfUpdate by repository.storeSelfUpdate.collectAsState()
    val lastDismissedStoreUpdateVersion by repository.lastDismissedStoreUpdateVersion.collectAsState()
    val selfUpdateTransfer by SelfUpdateServiceCoordinator.state.collectAsState()
    val showSelfUpdatePermissionDialog by SelfUpdateServiceCoordinator.showPermissionDialog.collectAsState()
    var showStoreUpdateDialog by remember { mutableStateOf(false) }
    var showDownloadManagerSheet by remember { mutableStateOf(false) }
    var autoTriggeredVersionCode by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        repository.checkStoreUpdateActive(userInitiated = false)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var launchReadiness by remember { mutableStateOf(LaunchPermissionsChecker.evaluate(context)) }
    var dismissedLaunchPromptThisSession by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        launchReadiness = LaunchPermissionsChecker.evaluate(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                launchReadiness = LaunchPermissionsChecker.evaluate(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val hasNewerStoreVersion = storeSelfUpdate.isUpdateAvailable && storeSelfUpdate.hasVerifiedApkSource
    val isSelfUpdating = selfUpdateTransfer is SelfUpdateTransferState.Checking ||
            selfUpdateTransfer is SelfUpdateTransferState.Downloading ||
            selfUpdateTransfer is SelfUpdateTransferState.Verifying ||
            selfUpdateTransfer is SelfUpdateTransferState.Installing

    // Auto-installer / Prompt: notify once per published, URL-verified versionCode unless dismissed
    LaunchedEffect(
        storeSelfUpdate.isUpdateAvailable,
        storeSelfUpdate.latestVersionCode,
        storeSelfUpdate.status,
        storeSelfUpdate.autoUpdateEnabled,
        lastDismissedStoreUpdateVersion
    ) {
        if (hasNewerStoreVersion && storeSelfUpdate.latestVersionCode > lastDismissedStoreUpdateVersion) {
            if (storeSelfUpdate.autoUpdateEnabled) {
                if (autoTriggeredVersionCode != storeSelfUpdate.latestVersionCode && !isSelfUpdating) {
                    autoTriggeredVersionCode = storeSelfUpdate.latestVersionCode
                    SelfUpdateForegroundService.startUpdate(context, storeSelfUpdate)
                }
            } else {
                showStoreUpdateDialog = true
            }
        } else {
            showStoreUpdateDialog = false
        }
    }

    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    fun clearFocusSafely() {
        runCatching { focusManager.clearFocus(force = true) }
    }

    // Auth Gate: If logged out, allow /admin deep link to hit AdminAuthProvider's explicit 403/Sign-in guard,
    // otherwise show Login/Sign-up exclusively.
    if (currentUser == null && currentScreen != Screen.ADMIN_CONSOLE) {
        LoginScreen(
            repository = repository,
            onBackClick = {
                clearFocusSafely()
                repository.setGuestSession()
                currentScreen = Screen.HOME
                screenStack = listOf(Screen.HOME)
            },
            onAdminConsoleClick = {
                clearFocusSafely()
                repository.setGuestSession()
                currentScreen = Screen.ADMIN_CONSOLE
                screenStack = listOf(Screen.HOME, Screen.ADMIN_CONSOLE)
            },
            onAdminLoginSuccess = {
                clearFocusSafely()
                currentScreen = Screen.ADMIN_CONSOLE
                screenStack = listOf(Screen.HOME, Screen.ADMIN_CONSOLE)
            },
            onDeveloperLoginSuccess = {
                clearFocusSafely()
                currentScreen = Screen.DEVELOPER_PORTAL
                screenStack = listOf(Screen.HOME, Screen.DEVELOPER_PORTAL)
            },
            onLoginSuccess = {
                clearFocusSafely()
                currentScreen = Screen.HOME
                screenStack = listOf(Screen.HOME)
            }
        )
        return
    }

    fun navigateTo(screen: Screen, appId: String? = null) {
        clearFocusSafely()
        if (appId != null) selectedAppId = appId
        screenStack = screenStack + screen
        currentScreen = screen
    }

    fun navigateBack() {
        clearFocusSafely()
        if (screenStack.size > 1) {
            val newStack = screenStack.dropLast(1)
            screenStack = newStack
            currentScreen = newStack.last()
        } else if (currentScreen != Screen.HOME) {
            currentScreen = Screen.HOME
            screenStack = listOf(Screen.HOME)
        }
    }

    var activeInstallApp by remember { mutableStateOf<StoreApp?>(null) }
    var backPressedOnce by remember { mutableStateOf(false) }
    val navContext = androidx.compose.ui.platform.LocalContext.current

    BackHandler {
        clearFocusSafely()
        if (activeInstallApp != null) {
            activeInstallApp = null
        } else if (screenStack.size > 1) {
            navigateBack()
        } else if (currentScreen != Screen.HOME) {
            currentScreen = Screen.HOME
            screenStack = listOf(Screen.HOME)
        } else {
            if (backPressedOnce) {
                (navContext as? android.app.Activity)?.finish()
            } else {
                backPressedOnce = true
                android.widget.Toast.makeText(navContext, "Press back again to exit MoonAsk Store", android.widget.Toast.LENGTH_SHORT).show()
                scope.launch {
                    kotlinx.coroutines.delay(2000)
                    backPressedOnce = false
                }
            }
        }
    }

    val isTopLevelScreen = currentScreen in listOf(Screen.HOME, Screen.APPS, Screen.REELS, Screen.PROFILE)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.navigationBars,
        bottomBar = {
            if (isTopLevelScreen) {
                Box {
                    NavigationBar(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .testTag("main_bottom_nav"),
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp
                    ) {
                        // 1. Home
                        NavigationBarItem(
                            selected = currentScreen == Screen.HOME,
                            onClick = {
                                currentScreen = Screen.HOME
                                screenStack = listOf(Screen.HOME)
                            },
                            icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                            label = { Text("Home", fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MoonAskBluePrimary,
                                selectedTextColor = MoonAskBluePrimary,
                                indicatorColor = MoonAskBluePrimary.copy(alpha = 0.15f)
                            )
                        )

                        // 2. Apps
                        NavigationBarItem(
                            selected = currentScreen == Screen.APPS,
                            onClick = {
                                currentScreen = Screen.APPS
                                screenStack = listOf(Screen.HOME, Screen.APPS)
                            },
                            icon = { Icon(Icons.Default.Apps, contentDescription = "Apps") },
                            label = { Text("Apps", fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MoonAskBluePrimary,
                                selectedTextColor = MoonAskBluePrimary,
                                indicatorColor = MoonAskBluePrimary.copy(alpha = 0.15f)
                            )
                        )

                        // Center Spacer for Floating (+) Button (Matching PDF Design)
                        NavigationBarItem(
                            selected = false,
                            onClick = { showCenterPlusOptions = true },
                            icon = {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(MoonAskBluePrimary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Publish App",
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            },
                            label = { Text("", fontSize = 0.sp) }
                        )

                        // 4. Reels
                        NavigationBarItem(
                            selected = currentScreen == Screen.REELS,
                            onClick = {
                                selectedReelId = null
                                currentScreen = Screen.REELS
                                screenStack = listOf(Screen.HOME, Screen.REELS)
                            },
                            icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Reels") },
                            label = { Text("Reels", fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MoonAskBluePrimary,
                                selectedTextColor = MoonAskBluePrimary,
                                indicatorColor = MoonAskBluePrimary.copy(alpha = 0.15f)
                            )
                        )

                        // 5. Profile
                        NavigationBarItem(
                            selected = currentScreen == Screen.PROFILE,
                            onClick = {
                                currentScreen = Screen.PROFILE
                                screenStack = listOf(Screen.HOME, Screen.PROFILE)
                            },
                            icon = { Icon(Icons.Default.Person, contentDescription = "Profile") },
                            label = { Text("Profile", fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MoonAskBluePrimary,
                                selectedTextColor = MoonAskBluePrimary,
                                indicatorColor = MoonAskBluePrimary.copy(alpha = 0.15f)
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = {
                    if (initialState == Screen.HOME && targetState == Screen.DETAILS) {
                        (slideInHorizontally { width -> width / 3 } + fadeIn()).togetherWith(
                            slideOutHorizontally { width -> -width / 3 } + fadeOut()
                        )
                    } else if (initialState == Screen.DETAILS && targetState == Screen.HOME) {
                        (slideInHorizontally { width -> -width / 3 } + fadeIn()).togetherWith(
                            slideOutHorizontally { width -> width / 3 } + fadeOut()
                        )
                    } else {
                        fadeIn().togetherWith(fadeOut())
                    }
                },
                label = "ScreenTransitionSpec"
            ) { targetScreen ->
                when (targetScreen) {
                    Screen.HOME -> HomeScreen(
                        repository = repository,
                        installerManager = installerManager,
                        onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) },
                        onSearchClick = { navigateTo(Screen.SEARCH) },
                        onAiAssistantClick = { showAiAssistantDialog = true },
                        onProfileClick = { navigateTo(Screen.PROFILE) },
                        onNavigateToLogin = { navigateTo(Screen.LOGIN) },
                        onInstallApp = { app ->
                            activeInstallApp = app
                            scope.launch {
                                installerManager.handleAppAction(context, app) {
                                    repository.recordAppDownload(app.id)
                                }
                            }
                        },
                        onOpenDownloadsClick = { showDownloadManagerSheet = true },
                        onReelClick = { reelId ->
                            selectedReelId = reelId
                            navigateTo(Screen.REELS)
                        },
                        onViewAllReelsClick = {
                            selectedReelId = null
                            navigateTo(Screen.REELS)
                        }
                    )

                    Screen.APPS -> CategoriesScreen(
                        repository = repository,
                        installerManager = installerManager,
                        onBackClick = { navigateBack() },
                        onCategoryClick = { navigateTo(Screen.SEARCH) },
                        onMyAppsClick = { navigateTo(Screen.MY_APPS) },
                        onOpenDownloadsClick = { showDownloadManagerSheet = true }
                    )

                    Screen.MY_APPS -> MyAppsScreen(
                        repository = repository,
                        installerManager = installerManager,
                        onBackClick = { navigateBack() },
                        onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) },
                        onOpenDownloadsClick = { showDownloadManagerSheet = true }
                    )

                    Screen.REELS -> ReelsScreen(
                        repository = repository,
                        installerManager = installerManager,
                        initialReelId = selectedReelId,
                        onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) },
                        onInstallApp = { app ->
                            activeInstallApp = app
                            scope.launch {
                                installerManager.handleAppAction(context, app) {
                                    repository.recordAppDownload(app.id)
                                }
                            }
                        },
                        onChannelClick = { channelId ->
                            selectedChannelId = channelId
                            navigateTo(Screen.CHANNEL)
                        }
                    )

                    Screen.PROFILE -> ProfileScreen(
                        repository = repository,
                        installerManager = installerManager,
                        onBackClick = { navigateBack() },
                        onSearchClick = { navigateTo(Screen.SEARCH) },
                        onTermsPrivacyClick = { navigateTo(Screen.TERMS_PRIVACY) },
                        onPublishAppClick = { navigateTo(Screen.DEVELOPER_PORTAL) },
                        onAdminConsoleClick = { navigateTo(Screen.ADMIN_CONSOLE) },
                        onDeveloperPortalClick = { navigateTo(Screen.DEVELOPER_PORTAL) },
                        onCategoriesClick = { navigateTo(Screen.APPS) },
                        onLoginClick = { navigateTo(Screen.LOGIN) },
                        onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) },
                        onChannelClick = { channelId ->
                            selectedChannelId = channelId
                            navigateTo(Screen.CHANNEL)
                        },
                        onMyAppsClick = { navigateTo(Screen.MY_APPS) },
                        onOpenDownloadsClick = { showDownloadManagerSheet = true }
                    )

                    Screen.DETAILS -> {
                        selectedAppId?.let { id ->
                            AppDetailsScreen(
                                appId = id,
                                repository = repository,
                                installerManager = installerManager,
                                aiAssistant = aiAssistant,
                                onBackClick = { navigateBack() },
                                onInstallApp = { app ->
                                    activeInstallApp = app
                                    scope.launch {
                                        installerManager.handleAppAction(context, app) {
                                            repository.recordAppDownload(app.id)
                                        }
                                    }
                                },
                                onOpenDownloadsClick = { showDownloadManagerSheet = true }
                            )
                        }
                    }

                    Screen.SEARCH -> SearchScreen(
                        repository = repository,
                        installerManager = installerManager,
                        onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) },
                        onBackClick = { navigateBack() },
                        onAiAssistantClick = { showAiAssistantDialog = true },
                        onInstallApp = { app ->
                            activeInstallApp = app
                            scope.launch {
                                installerManager.handleAppAction(context, app) {
                                    repository.recordAppDownload(app.id)
                                }
                            }
                        },
                        onOpenDownloadsClick = { showDownloadManagerSheet = true }
                    )

                    Screen.DEVELOPER_PORTAL -> DeveloperPortalScreen(
                        repository = repository,
                        onBackClick = { navigateBack() },
                        onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) }
                    )

                    Screen.ADMIN_CONSOLE -> com.example.ui.components.AdminAuthProvider(
                        repository = repository,
                        adminAuthViewModel = adminAuthViewModel,
                        onBackClick = { navigateBack() }
                    ) { authorizedAdmin ->
                        SuperAdminScreen(
                            repository = repository,
                            authorizedAdmin = authorizedAdmin,
                            onBackClick = { navigateBack() }
                        )
                    }

                    Screen.TERMS_PRIVACY -> TermsPrivacyScreen(
                        onBackClick = { navigateBack() },
                        onSearchClick = { navigateTo(Screen.SEARCH) }
                    )

                    Screen.LOGIN -> LoginScreen(
                        repository = repository,
                        onBackClick = { navigateBack() },
                        onAdminConsoleClick = {
                            focusManager.clearFocus()
                            val baseStack = if (screenStack.lastOrNull() == Screen.LOGIN) screenStack.dropLast(1) else screenStack
                            screenStack = (baseStack.ifEmpty { listOf(Screen.HOME) }) + Screen.ADMIN_CONSOLE
                            currentScreen = Screen.ADMIN_CONSOLE
                        },
                        onAdminLoginSuccess = {
                            focusManager.clearFocus()
                            val baseStack = if (screenStack.lastOrNull() == Screen.LOGIN) screenStack.dropLast(1) else screenStack
                            screenStack = (baseStack.ifEmpty { listOf(Screen.HOME) }) + Screen.ADMIN_CONSOLE
                            currentScreen = Screen.ADMIN_CONSOLE
                        },
                        onDeveloperLoginSuccess = {
                            focusManager.clearFocus()
                            val baseStack = if (screenStack.lastOrNull() == Screen.LOGIN) screenStack.dropLast(1) else screenStack
                            screenStack = (baseStack.ifEmpty { listOf(Screen.HOME) }) + Screen.DEVELOPER_PORTAL
                            currentScreen = Screen.DEVELOPER_PORTAL
                        },
                        onLoginSuccess = { navigateBack() }
                    )

                    Screen.CHANNEL -> {
                        ChannelScreen(
                            channelId = selectedChannelId ?: currentUser?.uid ?: "",
                            repository = repository,
                            installerManager = installerManager,
                            onBackClick = { navigateBack() },
                            onAppClick = { appId -> navigateTo(Screen.DETAILS, appId) },
                            onInstallApp = { app ->
                                activeInstallApp = app
                                scope.launch {
                                    installerManager.handleAppAction(context, app) {
                                        repository.recordAppDownload(app.id)
                                    }
                                }
                            },
                            onPlayReelClick = { reelId ->
                                selectedReelId = reelId
                                navigateTo(Screen.REELS)
                            },
                            onOpenDownloadsClick = { showDownloadManagerSheet = true }
                        )
                    }
                }
            }

            // Center (+) Floating Action Dialog (User Request: Upload Reel Video (+) or Publish Application APK)
            if (showCenterPlusOptions) {
                AlertDialog(
                    onDismissRequest = { showCenterPlusOptions = false },
                    icon = {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MoonAskBluePrimary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    },
                    title = {
                        Text("Create & Publish", fontWeight = FontWeight.Bold)
                    },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Choose what you would like to publish on MoonAsk Store:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // Option 1: Upload Reel Video (+)
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showCenterPlusOptions = false
                                        val myChannel = repository.getChannelForUser(currentUser?.uid ?: "")
                                        selectedChannelId = myChannel?.id ?: currentUser?.uid
                                        navigateTo(Screen.CHANNEL)
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(MoonAskCyanAccent.copy(alpha = 0.2f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MoonAskCyanAccent)
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Upload Reel Video (+)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text("Upload video into your channel to release in public Reels feed", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }

                            // Option 2: Publish App APK
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showCenterPlusOptions = false
                                        navigateTo(Screen.DEVELOPER_PORTAL)
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskBluePrimary.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(MoonAskBluePrimary.copy(alpha = 0.2f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Apps, contentDescription = null, tint = MoonAskBluePrimary)
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Publish Application APK", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text("Upload APK package with icon, screenshots, and version info", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { showCenterPlusOptions = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            // Gemini AI Store Assistant Dialog
            if (showAiAssistantDialog) {
                GeminiAiAssistantDialog(
                    repository = repository,
                    assistant = aiAssistant,
                    onDismiss = {
                        focusManager.clearFocus()
                        showAiAssistantDialog = false
                    },
                    onAppClick = { appId ->
                        focusManager.clearFocus()
                        showAiAssistantDialog = false
                        navigateTo(Screen.DETAILS, appId)
                    }
                )
            }

            // Install Unknown Apps Permission Dialog (Triggered when tapping Install; auto-continues on return)
            val showPermissionPrompt by installerManager.showPermissionDialog.collectAsState()
            if (showPermissionPrompt) {
                AlertDialog(
                    onDismissRequest = {
                        focusManager.clearFocus()
                        installerManager.showPermissionDialog.value = false
                    },
                    icon = { Icon(Icons.Default.Security, contentDescription = null, tint = MoonAskBluePrimary) },
                    title = {
                        Text(
                            "Allow Moonask Store to install apps",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Text(
                            "Turn on 'Allow from this source' in Android Settings so MoonAsk Store can download and install apps onto your device. Your download will continue automatically when you return."
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                focusManager.clearFocus()
                                installerManager.showPermissionDialog.value = false
                                installerManager.openUnknownAppSourcesSettings()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            Text("Open Settings")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            focusManager.clearFocus()
                            installerManager.showPermissionDialog.value = false
                        }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            // Non-blocking Store Open Permissions Check (reads real Android system state on launch & resume)
            if (LaunchPermissionsChecker.shouldShowLaunchPrompt(launchReadiness, dismissedLaunchPromptThisSession) && !showPermissionPrompt) {
                AlertDialog(
                    onDismissRequest = { dismissedLaunchPromptThisSession = true },
                    icon = { Icon(Icons.Default.Security, contentDescription = null, tint = MoonAskCyanAccent) },
                    title = {
                        Text(
                            "Enable App Install Permissions",
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("launch_permissions_dialog_title")
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "You can browse the catalog freely right now. Allow these permissions once for one-tap Play Store–style app installs:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!launchReadiness.canInstallUnknownApps) {
                                Text(
                                    text = "• Install Unknown Apps: Required so MoonAsk Store can launch Android's package installer.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (!launchReadiness.hasNotificationPermission) {
                                Text(
                                    text = "• Notifications: Shows live APK download progress and completion alerts.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (!launchReadiness.hasNetworkConnection) {
                                Text(
                                    text = "• Network Offline: Connect to Wi-Fi or mobile data to download APKs.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    },
                    confirmButton = {
                        if (!launchReadiness.canInstallUnknownApps) {
                            Button(
                                onClick = {
                                    installerManager.openUnknownAppSourcesSettings()
                                },
                                modifier = Modifier.testTag("launch_grant_unknown_apps_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                            ) {
                                Text("Allow App Installs")
                            }
                        } else if (!launchReadiness.hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Button(
                                onClick = {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                modifier = Modifier.testTag("launch_grant_notifications_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                            ) {
                                Text("Allow Notifications")
                            }
                        }
                    },
                    dismissButton = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!launchReadiness.canInstallUnknownApps &&
                                !launchReadiness.hasNotificationPermission &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                            ) {
                                TextButton(
                                    onClick = {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    modifier = Modifier.testTag("launch_grant_notifications_button")
                                ) {
                                    Text("Allow Alerts")
                                }
                            }
                            TextButton(
                                onClick = { dismissedLaunchPromptThisSession = true },
                                modifier = Modifier.testTag("launch_permissions_skip_button")
                            ) {
                                Text("Browse Store")
                            }
                        }
                    }
                )
            }

            // Play Store Active Download & Auto-Install Floating Status Bar
            val installStatesMap by installerManager.installState.collectAsState()
            val allAppsList by repository.apps.collectAsState()
            val installations by repository.installations.collectAsState()

            // Launch Android PackageInstaller user confirmation reliably from foreground Activity context
            LaunchedEffect(installStatesMap) {
                installStatesMap.entries.firstOrNull { (_, state) ->
                    state is com.example.data.installer.DownloadInstallState.PromptingInstaller &&
                        !state.confirmLaunched &&
                        (state.confirmIntent != null || state.apkUri != null)
                }?.let { (appId, state) ->
                    val pkg = (state as? com.example.data.installer.DownloadInstallState.PromptingInstaller)?.packageName.orEmpty()
                    installerManager.launchPendingConfirmation(context, appId, pkg, forceRelaunch = false)
                }
            }

            val activeDownloadEntry = installStatesMap.entries.firstOrNull { (_, state) ->
                state is com.example.data.installer.DownloadInstallState.CheckingFile ||
                state is com.example.data.installer.DownloadInstallState.UsingOriginalApk ||
                state is com.example.data.installer.DownloadInstallState.Downloading ||
                state is com.example.data.installer.DownloadInstallState.Installing ||
                state is com.example.data.installer.DownloadInstallState.Preparing ||
                state is com.example.data.installer.DownloadInstallState.VerifyingChecksum ||
                state is com.example.data.installer.DownloadInstallState.ReadyToInstall
            }

            val downloadTasksMap by ApkDownloadRegistry.tasks.collectAsState()
            val orderedDownloadTasks = remember(downloadTasksMap) {
                downloadTasksMap.values.sortedByDescending { it.updatedAtMs }
            }
            val visibleTrackerTasks = remember(orderedDownloadTasks) {
                orderedDownloadTasks.filter {
                    it.stage.isActive ||
                        it.stage == ApkPreparationStage.PAUSED ||
                        it.stage == ApkPreparationStage.READY_FOR_INSTALL
                }
            }

            if (visibleTrackerTasks.isNotEmpty()) {
                FloatingDownloadTrackerPill(
                    tasks = visibleTrackerTasks,
                    onOpenQueue = { showDownloadManagerSheet = true },
                    onPauseResume = { task ->
                        if (task.stage == ApkPreparationStage.PAUSED) {
                            installerManager.resumeDownload(task.appId)
                        } else {
                            installerManager.pauseDownload(task.appId)
                        }
                    },
                    onInstallPrepared = { task ->
                        installerManager.installPreparedApk(task.appId)
                    },
                    onCancel = { task ->
                        installerManager.cancelDownload(task.appId)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = if (isTopLevelScreen) 8.dp else 12.dp)
                )
            } else if (activeDownloadEntry != null) {
                val activeApp = allAppsList.find { it.id == activeDownloadEntry.key }
                val state = activeDownloadEntry.value
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = if (isTopLevelScreen) 8.dp else 12.dp)
                        .fillMaxWidth()
                        .clickable {
                            showDownloadManagerSheet = true
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shadowElevation = 8.dp,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            AppIconImage(
                                iconUrl = activeApp?.iconUrl ?: "",
                                appName = activeApp?.name ?: "App",
                                size = 42.dp,
                                cornerRadius = 10.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeApp?.name ?: "Installing App",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                                val statusText = when (state) {
                                    is com.example.data.installer.DownloadInstallState.CheckingFile -> {
                                        state.message.ifBlank { "Checking file..." }
                                    }
                                    is com.example.data.installer.DownloadInstallState.UsingOriginalApk -> {
                                        state.message.ifBlank { "Using original APK..." }
                                    }
                                    is com.example.data.installer.DownloadInstallState.Downloading -> {
                                        val speedPart = if (state.speedText.isNotBlank()) " • ${state.speedText}" else ""
                                        "Downloading ${(state.progress * 100).toInt()}% (${com.example.data.installer.NetworkDataMonitor.formatBytesToMb(state.downloadedBytes)}$speedPart)"
                                    }
                                    is com.example.data.installer.DownloadInstallState.ReadyToInstall -> {
                                        "Verified • Ready to Install"
                                    }
                                    is com.example.data.installer.DownloadInstallState.Installing -> {
                                        "Installing via Android PackageInstaller..."
                                    }
                                    is com.example.data.installer.DownloadInstallState.VerifyingChecksum -> {
                                        "Verifying APK & signing certificate..."
                                    }
                                    else -> "Preparing APK package..."
                                }
                                Text(
                                    text = statusText,
                                    fontSize = 11.sp,
                                    color = MoonAskCyanAccent,
                                    maxLines = 1
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            TextButton(
                                onClick = {
                                    installerManager.cancelDownload(activeDownloadEntry.key)
                                }
                            ) {
                                Text("Cancel", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        if (state is com.example.data.installer.DownloadInstallState.Downloading) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = MoonAskCyanAccent
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = MoonAskBluePrimary
                            )
                        }
                    }
                }
            }

            activeInstallApp?.let { targetApp ->
                AppInstallFlowDialog(
                    app = targetApp,
                    installerManager = installerManager,
                    onDismiss = { activeInstallApp = null }
                )
            }

            if (showDownloadManagerSheet) {
                DownloadManagerModalSheet(
                    tasks = orderedDownloadTasks,
                    onDismiss = { showDownloadManagerSheet = false },
                    onPause = { appId -> installerManager.pauseDownload(appId) },
                    onResume = { appId -> installerManager.resumeDownload(appId) },
                    onCancel = { appId -> installerManager.cancelDownload(appId) },
                    onRetry = { task ->
                        val targetApp = allAppsList.find { it.id == task.appId }
                        if (targetApp != null) {
                            ApkDownloadService.startDownload(context, targetApp, autoInstall = task.autoInstall)
                        } else {
                            ApkDownloadService.startDownload(
                                context = context,
                                appId = task.appId,
                                appName = task.appName,
                                packageName = task.packageName,
                                versionName = task.versionName,
                                versionCode = task.versionCode,
                                iconUrl = task.iconUrl,
                                downloadUrl = task.downloadUrl,
                                storagePath = task.storagePath,
                                expectedSha256 = task.calculatedSha256,
                                expectedSizeBytes = task.totalBytes,
                                autoInstall = task.autoInstall
                            )
                        }
                    },
                    onInstallPrepared = { appId ->
                        showDownloadManagerSheet = false
                        installerManager.installPreparedApk(appId)
                    },
                    onClearFinished = { ApkDownloadRegistry.clearFinished() },
                    onOpenAppDetails = { appId ->
                        showDownloadManagerSheet = false
                        navigateTo(Screen.DETAILS, appId)
                    },
                    recentlyInstalled = installations,
                    appsByIdOrPkg = allAppsList,
                    onOpenInstalledApp = { pkg ->
                        showDownloadManagerSheet = false
                        installerManager.openInstalledAppWithFeedback(context, pkg)
                    },
                    onUninstallInstalledApp = { pkg ->
                        installerManager.uninstallApp(pkg)
                    }
                )
            }

            // Unknown Apps Permission Prompt for MoonAsk Store Self-Update
            if (showSelfUpdatePermissionDialog) {
                AlertDialog(
                    onDismissRequest = { SelfUpdateServiceCoordinator.showPermissionDialog.value = false },
                    icon = { Icon(Icons.Default.Security, contentDescription = null, tint = MoonAskCyanAccent) },
                    title = { Text("Allow Store Self-Update Permission", fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            text = "MoonAsk Store has downloaded and verified v${storeSelfUpdate.latestVersionName} (Code ${storeSelfUpdate.latestVersionCode}). Enable \"Install unknown apps\" for MoonAsk Store so Android's official Package Installer can upgrade the store safely while preserving your data.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                SelfUpdateServiceCoordinator.showPermissionDialog.value = false
                                installerManager.openUnknownAppSourcesSettings()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                        ) {
                            Text("Open Permission Settings", fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { SelfUpdateServiceCoordinator.showPermissionDialog.value = false }) {
                            Text("Later")
                        }
                    }
                )
            }

            // Store Foreground Service Progress / Confirmation / Error Dialog
            if (isSelfUpdating ||
                selfUpdateTransfer is SelfUpdateTransferState.PendingUserAction ||
                selfUpdateTransfer is SelfUpdateTransferState.ReadyToInstall ||
                selfUpdateTransfer is SelfUpdateTransferState.Error
            ) {
                val transfer = selfUpdateTransfer
                AlertDialog(
                    onDismissRequest = {
                        if (!isSelfUpdating) SelfUpdateServiceCoordinator.reset()
                    },
                    icon = { Icon(Icons.Default.CloudSync, contentDescription = null, tint = MoonAskCyanAccent) },
                    title = {
                        Text(
                            text = when (transfer) {
                                is SelfUpdateTransferState.Downloading -> "Downloading MoonAsk Store Update"
                                is SelfUpdateTransferState.Verifying -> "Verifying Update Integrity"
                                is SelfUpdateTransferState.ReadyToInstall,
                                is SelfUpdateTransferState.PendingUserAction -> "Ready to Install MoonAsk Store"
                                is SelfUpdateTransferState.Installing -> "Launching Android Installer"
                                is SelfUpdateTransferState.Error -> "MoonAsk Store Update Failed"
                                else -> "Updating MoonAsk Store"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            when (transfer) {
                                is SelfUpdateTransferState.Checking -> {
                                    Text("Checking published MoonAsk Store release metadata...", fontSize = 13.sp)
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = MoonAskCyanAccent)
                                }
                                is SelfUpdateTransferState.Downloading -> {
                                    Text(
                                        "Downloading MoonAsk Store v${transfer.targetVersionName} (Code ${transfer.targetVersionCode}): ${(transfer.progress * 100).toInt()}%",
                                        fontSize = 13.sp
                                    )
                                    LinearProgressIndicator(
                                        progress = { transfer.progress },
                                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                        color = MoonAskCyanAccent
                                    )
                                }
                                is SelfUpdateTransferState.Verifying -> {
                                    Text(
                                        "Verifying SHA-256 checksum, package name, versionCode ${transfer.targetVersionCode}, and signing certificate...",
                                        fontSize = 13.sp
                                    )
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = MoonAskCyanAccent)
                                }
                                is SelfUpdateTransferState.Installing -> {
                                    Text(
                                        "Committing verified APK to Android's Package Installer...",
                                        fontSize = 13.sp
                                    )
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = MoonAskCyanAccent)
                                }
                                is SelfUpdateTransferState.ReadyToInstall,
                                is SelfUpdateTransferState.PendingUserAction -> {
                                    Text(
                                        "Verified MoonAsk Store APK is ready. Confirm Android's system prompt to update cleanly while preserving all your apps and data.",
                                        fontSize = 13.sp
                                    )
                                }
                                is SelfUpdateTransferState.Error -> {
                                    Text(
                                        text = transfer.message,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                else -> {}
                            }
                        }
                    },
                    confirmButton = {
                        when (transfer) {
                            is SelfUpdateTransferState.PendingUserAction,
                            is SelfUpdateTransferState.ReadyToInstall -> {
                                Button(
                                    onClick = { SelfUpdateServiceCoordinator.launchPendingConfirmation(context) },
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                                ) {
                                    Text("Confirm Installation", fontWeight = FontWeight.Bold)
                                }
                            }
                            is SelfUpdateTransferState.Error -> {
                                Button(
                                    onClick = { SelfUpdateForegroundService.startUpdate(context, storeSelfUpdate) },
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                                ) {
                                    Text("Retry Update", fontWeight = FontWeight.Bold)
                                }
                            }
                            else -> {
                                TextButton(onClick = { SelfUpdateForegroundService.cancelUpdate(context) }) {
                                    Text("Cancel")
                                }
                            }
                        }
                    },
                    dismissButton = {
                        if (!isSelfUpdating) {
                            TextButton(onClick = { SelfUpdateServiceCoordinator.reset() }) {
                                Text("Later")
                            }
                        }
                    }
                )
            }

            // Store Self Update Alert Dialog (Published Release Detected)
            if (showStoreUpdateDialog && hasNewerStoreVersion && !isSelfUpdating &&
                selfUpdateTransfer !is SelfUpdateTransferState.PendingUserAction &&
                selfUpdateTransfer !is SelfUpdateTransferState.ReadyToInstall
            ) {
                AlertDialog(
                    onDismissRequest = {
                        if (!storeSelfUpdate.isMandatory) {
                            repository.dismissStoreUpdatePrompt(storeSelfUpdate.latestVersionCode)
                            showStoreUpdateDialog = false
                        }
                    },
                    icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = MoonAskCyanAccent) },
                    title = { Text("MoonAsk Store Update Available", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Current version: v${storeSelfUpdate.currentVersionName} (Code ${storeSelfUpdate.currentVersionCode})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "New version: v${storeSelfUpdate.latestVersionName} (Code ${storeSelfUpdate.latestVersionCode})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MoonAskCyanAccent
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("Release notes:", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = storeSelfUpdate.releaseNotes.ifBlank {
                                            "Verified MoonAsk Store release with performance and installer improvements."
                                        },
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Auto-Enable Store Update", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    Text("Automatically download published updates and open Android installer for your confirmation", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = storeSelfUpdate.autoUpdateEnabled,
                                    onCheckedChange = { repository.toggleAutoUpdateEnabled(it) }
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                if (!installerManager.canRequestPackageInstalls()) {
                                    SelfUpdateServiceCoordinator.showPermissionDialog.value = true
                                    return@Button
                                }
                                repository.dismissStoreUpdatePrompt(storeSelfUpdate.latestVersionCode)
                                showStoreUpdateDialog = false
                                SelfUpdateForegroundService.startUpdate(context, storeSelfUpdate)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Update Now", fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        if (!storeSelfUpdate.isMandatory) {
                            TextButton(
                                onClick = {
                                    repository.dismissStoreUpdatePrompt(storeSelfUpdate.latestVersionCode)
                                    showStoreUpdateDialog = false
                                }
                            ) {
                                Text("Later")
                            }
                        }
                    }
                )
            }
        }
    }
}
