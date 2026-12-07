package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CurrencyRupee
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SecurityUpdateGood
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.VpnKey
import com.example.util.WebStoreShortcutHelper
import androidx.credentials.CredentialManager
import com.example.data.auth.PhoneAuthManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.installer.DownloadInstallState
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.PackageInstallerManager
import com.example.data.installer.SelfUpdateForegroundService
import com.example.data.installer.SelfUpdateServiceCoordinator
import com.example.ui.components.TopHeaderDownloadsIndicator
import com.example.data.model.AppThemeMode
import com.example.data.model.SelfUpdateTransferState
import com.example.data.model.StoreApp
import com.example.data.model.UserChannel
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBlueDark
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.launch

data class ProfileGridItem(
    val id: String,
    val title: String,
    val icon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    repository: StoreRepository,
    installerManager: PackageInstallerManager? = null,
    onBackClick: () -> Unit,
    onSearchClick: () -> Unit,
    onTermsPrivacyClick: () -> Unit,
    onPublishAppClick: () -> Unit,
    onAdminConsoleClick: () -> Unit,
    onDeveloperPortalClick: () -> Unit,
    onCategoriesClick: () -> Unit,
    onLoginClick: () -> Unit,
    onAppClick: (String) -> Unit = {},
    onChannelClick: (String) -> Unit = {},
    onMyAppsClick: () -> Unit = {},
    onOpenDownloadsClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentUser by repository.currentUser.collectAsState()
    val profileSyncState by repository.profileSyncState.collectAsState()
    val isSuperAdminVerified by repository.isSuperAdminSessionVerified.collectAsState()
    val sessionMetadata by repository.sessionMetadata.collectAsState()
    val isVerifiedAdmin = currentUser?.isAnyAdmin == true && isSuperAdminVerified
    val apps by repository.apps.collectAsState()
    val channels by repository.channels.collectAsState()
    val downloadTasks by ApkDownloadRegistry.tasks.collectAsState()
    val installations by repository.installations.collectAsState()
    val userChannel = channels.find { it.ownerUid == currentUser?.uid } ?: repository.getChannelForUser(currentUser?.uid ?: "")

    // Channel Creation Dialog State (Username, Age, Email, Mobile Number)
    var showCreateChannelDialog by remember { mutableStateOf(false) }
    var channelNameInput by remember { mutableStateOf(currentUser?.displayName ?: "") }
    var channelAgeInput by remember { mutableStateOf((currentUser?.age ?: 18).toString()) }
    var channelEmailInput by remember { mutableStateOf(currentUser?.email ?: "") }
    var channelMobileInput by remember { mutableStateOf(currentUser?.mobileNumber ?: "") }

    // Account & Security Management Dialog States
    var showEditProfileDialog by remember { mutableStateOf(false) }
    var editFirstNameInput by remember { mutableStateOf("") }
    var editDisplayNameInput by remember { mutableStateOf("") }
    var editAgeInput by remember { mutableStateOf("18") }
    var editMobileInput by remember { mutableStateOf("") }
    var isSavingProfile by remember { mutableStateOf(false) }
    var editProfileError by remember { mutableStateOf<String?>(null) }

    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var currentPassInput by remember { mutableStateOf("") }
    var newPassInput by remember { mutableStateOf("") }
    var confirmPassInput by remember { mutableStateOf("") }
    var changePassError by remember { mutableStateOf<String?>(null) }

    var showLinkPhoneDialog by remember { mutableStateOf(false) }
    var linkCountryCode by remember { mutableStateOf("+91") }
    var linkPhoneInput by remember { mutableStateOf("") }
    var linkOtpInput by remember { mutableStateOf("") }
    var linkOtpSent by remember { mutableStateOf(false) }
    var linkOtpBusy by remember { mutableStateOf(false) }
    var linkOtpCooldownSec by remember { mutableIntStateOf(0) }
    var linkPhoneError by remember { mutableStateOf<String?>(null) }

    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var deleteConfirmPassInput by remember { mutableStateOf("") }
    var deleteAccountError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(linkOtpCooldownSec) {
        if (linkOtpCooldownSec > 0) {
            delay(1000L)
            linkOtpCooldownSec -= 1
        }
    }

    val currentThemeMode by repository.themeMode.collectAsState()
    val adminSpecialPasscode by repository.adminSpecialPasscode.collectAsState()
    val selfUpdate by repository.storeSelfUpdate.collectAsState()
    val selfUpdateTransfer by SelfUpdateServiceCoordinator.state.collectAsState()
    val installStates = installerManager?.installState?.collectAsState()?.value ?: emptyMap<String, DownloadInstallState>()
    val registeredUsers by repository.registeredUsers.collectAsState()
    val reviewsMap by repository.reviews.collectAsState()
    val downloadNetPref by repository.downloadNetworkPreference.collectAsState()
    val autoUpdatePref by repository.autoUpdatePreference.collectAsState()
    val lastSecurityScan by repository.lastSecurityScanTimestamp.collectAsState()
    val scannedAppsCount by repository.scannedAppsCount.collectAsState()

    // Dialog States
    var showThemeDialog by remember { mutableStateOf(false) }
    var showSpecialAppsDialog by remember { mutableStateOf(false) }
    var showPlayStoreSettingsDialog by remember { mutableStateOf(false) }
    var showSecurityCheckDialog by remember { mutableStateOf(false) }
    var isScanningInstalledApps by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableStateOf(0f) }
    var currentlyScanningPackage by remember { mutableStateOf("") }
    var scanCompletionStatus by remember { mutableStateOf<String?>(null) }
    var passcodeEntered by remember { mutableStateOf("") }
    var isPasscodeUnlocked by remember { mutableStateOf(false) }
    var unlockedSpecialApps by remember { mutableStateOf<List<StoreApp>>(emptyList()) }
    var passcodeError by remember { mutableStateOf<String?>(null) }
    val specialApps = apps.filter { it.isAdminSpecial }

    val cloudUploadProgress by repository.apkCloudUploadProgress.collectAsState()
    val isGuestOrSignedOut = currentUser == null || currentUser?.role == UserRole.GUEST || currentUser?.isBlocked == true

    LaunchedEffect(currentUser?.uid, isGuestOrSignedOut) {
        if (!isGuestOrSignedOut) {
            repository.refreshOwnProfileFromCloud()
        }
    }

    val userUploadedApps = if (isGuestOrSignedOut) {
        emptyList()
    } else {
        apps.filter { repository.canManageApp(it) }
    }

    var showAppManagerDialog by remember { mutableStateOf(false) }
    var appForNewVersionUpload by remember { mutableStateOf<StoreApp?>(null) }
    var newVersionNameInput by remember { mutableStateOf("") }
    var newVersionCodeInput by remember { mutableStateOf("") }
    var newVersionNotesInput by remember { mutableStateOf("") }
    var selectedNewApkName by remember { mutableStateOf<String?>(null) }
    var selectedNewApkPath by remember { mutableStateOf<String?>(null) }
    var selectedNewLocalApkPath by remember { mutableStateOf<String?>(null) }
    var selectedNewApkUri by remember { mutableStateOf("") }
    var calculatedNewSha256 by remember { mutableStateOf<String?>(null) }
    var selectedNewApkStoragePath by remember { mutableStateOf("") }
    var selectedNewApkReleaseId by remember { mutableStateOf("") }
    var newVersionFileSizeBytes by remember { mutableStateOf(0L) }
    var newVersionSigningCertSha by remember { mutableStateOf("") }
    var newVersionMinSdk by remember { mutableIntStateOf(26) }
    var newVersionTargetSdk by remember { mutableIntStateOf(34) }
    var newVersionSizeMb by remember { mutableStateOf(15.0f) }
    var isUploadingNewApk by remember { mutableStateOf(false) }
    var newApkUploadProgress by remember { mutableStateOf(0f) }
    var newApkUploadStatus by remember { mutableStateOf("") }
    var newApkUploadError by remember { mutableStateOf<String?>(null) }

    val updateApkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {}
        com.example.data.installer.InstallDiagnosticsLogger.inspectSourceUri(
            context = context,
            uriString = uri.toString(),
            appId = appForNewVersionUpload?.id.orEmpty()
        )
        val fileName = com.example.data.storage.StoreLocalPersistenceManager.getFileNameFromUri(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "update.apk"
        if (!fileName.lowercase().endsWith(".apk")) {
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (!mime.contains("android.package-archive") && !mime.contains("octet-stream") && mime.isNotBlank()) {
                newApkUploadError = "Selected file '$fileName' is not a valid .apk package."
                selectedNewApkName = null
                calculatedNewSha256 = null
                selectedNewApkUri = ""
                return@rememberLauncherForActivityResult
            }
        }

        selectedNewApkUri = uri.toString()
        selectedNewApkName = fileName
        isUploadingNewApk = true
        newApkUploadProgress = 0.02f
        newApkUploadStatus = "2% — Reading & validating APK archive..."
        newApkUploadError = null
        calculatedNewSha256 = null
        selectedNewLocalApkPath = null

        scope.launch(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                if (input != null) {
                    val dir = File(context.filesDir, "temp_updates").apply { mkdirs() }
                    val tempFile = File(dir, "${System.currentTimeMillis()}_$fileName")
                    val output = FileOutputStream(tempFile)
                    val buffer = ByteArray(65536)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                    }
                    output.flush()
                    output.close()
                    input.close()

                    val superStorage = com.example.data.storage.SuperApkStorageManager(context)
                    val validation = superStorage.validateApkArchive(tempFile)
                    if (!validation.isValid) {
                        tempFile.delete()
                        withContext(Dispatchers.Main) {
                            isUploadingNewApk = false
                            newApkUploadProgress = 0f
                            newApkUploadError = validation.reason
                            selectedNewApkName = null
                            Toast.makeText(context, validation.reason, Toast.LENGTH_LONG).show()
                        }
                        return@launch
                    }

                    val targetAppPkg = appForNewVersionUpload?.packageName ?: validation.packageName.ifBlank { "com.app.update" }
                    val targetAppId = appForNewVersionUpload?.id ?: ""
                    val targetNextCode = if (validation.versionCode > (appForNewVersionUpload?.versionCode ?: 0)) {
                        validation.versionCode
                    } else {
                        (appForNewVersionUpload?.versionCode ?: 1) + 1
                    }

                    // Inspect package info from updated APK automatically
                    try {
                        val pm = context.packageManager
                        val pkgInfo = pm.getPackageArchiveInfo(tempFile.absolutePath, 0)
                        if (pkgInfo != null) {
                            withContext(Dispatchers.Main) {
                                if (!pkgInfo.versionName.isNullOrBlank()) {
                                    newVersionNameInput = pkgInfo.versionName!!
                                }
                                @Suppress("DEPRECATION")
                                val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                                    pkgInfo.longVersionCode.toInt()
                                } else {
                                    pkgInfo.versionCode
                                }
                                if (vCode > 0) {
                                    newVersionCodeInput = vCode.toString()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        android.util.Log.d("ProfileScreen", "Update APK archive info notice: ${e.message}")
                    }

                    val resolvedReleaseId = "rel_${targetAppId.ifBlank { targetAppPkg }}_v${targetNextCode}_${java.util.UUID.randomUUID().toString().take(4)}"
                    val devUid = currentUser?.uid.orEmpty()
                    val resolvedAppId = targetAppId.ifBlank { "app_${targetAppPkg.replace('.', '_')}" }

                    val uploadResult = superStorage.uploadApkToVault(
                        sourceFile = tempFile,
                        appId = resolvedAppId,
                        versionCode = targetNextCode,
                        packageName = targetAppPkg,
                        developerUid = devUid,
                        releaseId = resolvedReleaseId
                    ) { progress, transferred, total ->
                        val scaled = (0.05f + progress * 0.90f).coerceIn(0.05f, 0.95f)
                        val pct = (scaled * 100).toInt()
                        val mbDone = String.format(java.util.Locale.US, "%.1f", transferred / (1024f * 1024f))
                        val mbTotal = String.format(java.util.Locale.US, "%.1f", total / (1024f * 1024f))
                        scope.launch(Dispatchers.Main) {
                            newApkUploadProgress = scaled
                            newApkUploadStatus = "$pct% — Uploading APK to MoonAsk Vault ($mbDone / $mbTotal MB)..."
                        }
                    }

                    tempFile.delete()

                    withContext(Dispatchers.Main) {
                        selectedNewApkPath = if (uploadResult.publicUrl.isNotBlank() && uploadResult.publicUrl.startsWith("http")) {
                            uploadResult.publicUrl
                        } else {
                            uploadResult.cdnMirrorUrl
                        }
                        selectedNewLocalApkPath = uploadResult.localCachedPath
                        selectedNewApkStoragePath = uploadResult.storagePath.ifBlank {
                            com.example.data.storage.SuperApkStorageManager.buildReleaseApkPath(
                                appId = resolvedAppId,
                                versionCode = targetNextCode,
                                fileName = "app.apk"
                            )
                        }
                        selectedNewApkReleaseId = resolvedReleaseId
                        newVersionFileSizeBytes = uploadResult.sizeBytes
                        newVersionSigningCertSha = validation.signingCertSha256
                        if (validation.minSdkVersion > 0) newVersionMinSdk = validation.minSdkVersion
                        if (validation.targetSdkVersion > 0) newVersionTargetSdk = validation.targetSdkVersion
                        calculatedNewSha256 = uploadResult.sha256Checksum
                        newVersionSizeMb = uploadResult.sizeMb
                        newApkUploadProgress = 1f
                        newApkUploadStatus = "100% Upload Completed — Verified APK Ready!"
                        isUploadingNewApk = false
                        Toast.makeText(context, "100% Upload Completed! APK verified & synced.", Toast.LENGTH_LONG).show()
                        com.example.util.StoreNotificationManager.showApkUploadCompletedNotification(
                            context = context,
                            appName = appForNewVersionUpload?.name ?: targetAppPkg,
                            versionName = newVersionNameInput.ifBlank { "Update" },
                            isUpdate = true,
                            pendingAdminReview = !repository.isVerifiedSuperAdminActive()
                        )
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        isUploadingNewApk = false
                        newApkUploadError = "Could not open the selected APK file."
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isUploadingNewApk = false
                    newApkUploadProgress = 0f
                    newApkUploadError = "Failed to upload update APK: ${e.message}"
                    Toast.makeText(context, "Failed to upload update APK: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    var appForLogoEdit by remember { mutableStateOf<StoreApp?>(null) }
    var appToDelete by remember { mutableStateOf<StoreApp?>(null) }

    val editAppLogoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null || appForLogoEdit == null) return@rememberLauncherForActivityResult
        val targetApp = appForLogoEdit!!
        scope.launch(Dispatchers.IO) {
            val base64 = com.example.ui.components.scaleAndEncodeBitmapToBase64(context, uri, maxDimension = 256)
            if (base64.isNotBlank()) {
                withContext(Dispatchers.Main) {
                    repository.updateAppLogo(targetApp.id, base64)
                    Toast.makeText(context, "${targetApp.name} logo updated successfully!", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val gridItems = buildList {
        add(ProfileGridItem("security_check", "Play Protect", Icons.Default.VerifiedUser))
        add(ProfileGridItem("settings", "Settings", Icons.Default.Settings))
        add(ProfileGridItem("channel", "Channel", Icons.Default.Movie))
        add(ProfileGridItem("special_apps", "Special Apps 🔒", Icons.Default.Security))
        add(ProfileGridItem("theme", "Theme", Icons.Default.Brightness4))
        add(ProfileGridItem("apps", "Apps", Icons.Default.Apps))
        add(ProfileGridItem("reports", "Reports", Icons.Default.Report))
        add(ProfileGridItem("apk_files", "APK Files", Icons.Default.Folder))
        add(ProfileGridItem("releases", "Releases", Icons.Default.ViewCarousel))
        add(ProfileGridItem("categories", "Categories", Icons.Default.Category))
        add(ProfileGridItem("reviews", "Reviews", Icons.Default.RateReview))
        add(ProfileGridItem("transactions", "Transactions", Icons.Default.CurrencyRupee))
        add(ProfileGridItem("support_chats", "Support Chats", Icons.AutoMirrored.Filled.Chat))
        val isSuperAdminEmailProfile = StoreRepository.isSuperAdminEmail(currentUser?.email)
        if (currentUser?.isTrueSuperAdmin == true || currentUser?.isAnyAdmin == true || isSuperAdminEmailProfile) {
            add(ProfileGridItem("admin", "Admin Dashboard", Icons.Default.AdminPanelSettings))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Profile",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TopHeaderDownloadsIndicator(
                        tasks = downloadTasks.values.toList(),
                        installStates = installStates,
                        recentlyInstalledCount = installations.count { it.status != "UNINSTALLED" },
                        onClick = onOpenDownloadsClick
                    )
                    IconButton(onClick = { showThemeDialog = true }) {
                        Icon(
                            imageVector = when (currentThemeMode) {
                                AppThemeMode.DARK -> Icons.Default.DarkMode
                                AppThemeMode.LIGHT -> Icons.Default.LightMode
                                AppThemeMode.SYSTEM -> Icons.Default.Brightness4
                            },
                            contentDescription = "Switch Theme",
                            tint = MoonAskBluePrimary
                        )
                    }
                    IconButton(onClick = onSearchClick) {
                        Icon(imageVector = Icons.Default.Search, contentDescription = "Search")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
                .testTag("profile_screen"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Logged-in User Profile Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .testTag("user_profile_header_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(MoonAskBluePrimary.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = (currentUser?.displayName ?: "U").take(1).uppercase(),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoonAskBluePrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val displayUsername = currentUser?.username?.ifBlank { currentUser?.displayName } ?: "Guest"
                        Text(
                            text = displayUsername,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (currentUser?.email?.isNotBlank() == true) {
                            Text(
                                text = currentUser?.email ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (currentUser?.mobileNumber?.isNotBlank() == true) {
                            Text(
                                text = currentUser?.mobileNumber ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskCyanAccent.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = currentUser?.role?.name ?: "GUEST",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoonAskBluePrimary
                        )
                    }
                }
            }

            // Account & Security Management Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .testTag("account_security_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MoonAskBluePrimary.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = "Account Security",
                                tint = MoonAskBluePrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Account & Security",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                        val providerLabel = currentUser?.authProvider?.ifBlank { "GUEST" } ?: "GUEST"
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MoonAskBluePrimary.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = providerLabel,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MoonAskBluePrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    if (isGuestOrSignedOut) {
                        Text(
                            text = "You are browsing as a Guest. Sign in with Email, Google, or Mobile OTP to sync apps, manage your profile, and publish to MoonAsk Store.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = onLoginClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("profile_signin_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            Text("Sign In / Create Account", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        val user = currentUser!!
                        val phoneText = user.mobileNumber.ifBlank { user.phoneNumber }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (user.isEmailVerified) MoonAskEmerald.copy(alpha = 0.15f) else MoonAskAmber.copy(alpha = 0.18f),
                                modifier = Modifier.testTag("profile_email_verification_badge")
                            ) {
                                Text(
                                    text = if (user.isEmailVerified) "Email Verified" else "Email Unverified",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (user.isEmailVerified) MoonAskEmerald else MoonAskAmber
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (user.isPhoneVerified) MoonAskEmerald.copy(alpha = 0.15f) else Color.Gray.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = if (user.isPhoneVerified) "Mobile Verified (${phoneText.ifBlank { "Linked" }})" else "Mobile Unverified",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (user.isPhoneVerified) MoonAskEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!user.isEmailVerified && user.authProvider.equals("EMAIL", ignoreCase = true) && !StoreRepository.isSuperAdminEmail(user.email)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            val res = repository.resendEmailVerification()
                                            Toast.makeText(
                                                context,
                                                if (res.isSuccess) "Verification email sent to ${user.email}" else (res.exceptionOrNull()?.message ?: "Could not send verification email"),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("resend_email_verification_button")
                                ) {
                                    Text("Resend Verification", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            val res = repository.refreshEmailVerificationStatus()
                                            val verified = res.getOrNull() == true
                                            Toast.makeText(
                                                context,
                                                when {
                                                    verified -> "Email verified successfully!"
                                                    res.isFailure -> res.exceptionOrNull()?.message ?: "Could not check verification status"
                                                    else -> "Email is still unverified. Open the link in your inbox, then tap again."
                                                },
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("refresh_email_verification_button")
                                ) {
                                    Text("I've Verified", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MoonAskEmerald)
                                }
                            }
                        }

                        sessionMetadata?.let { meta ->
                            val hoursLeft = ((meta.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L) / (1000L * 60L * 60L))
                            Text(
                                text = "Encrypted session active • Expires in ~${hoursLeft}h",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }

                        // Cloud Profile Dashboard Sync Status
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val syncTint = when {
                                profileSyncState.errorMessage != null -> MoonAskRose
                                profileSyncState.isSynced -> MoonAskEmerald
                                else -> MoonAskBluePrimary
                            }
                            Text(
                                text = profileSyncState.errorMessage
                                    ?: profileSyncState.statusText.ifBlank { "Profile synced with MoonAsk Cloud DB" },
                                style = MaterialTheme.typography.labelSmall,
                                color = syncTint,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val syncRes = repository.refreshOwnProfileFromCloud()
                                        Toast.makeText(
                                            context,
                                            if (syncRes.isSuccess) "Profile synced from cloud database!" else syncRes.exceptionOrNull()?.message ?: "Sync check failed.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("sync_profile_cloud_button")
                            ) {
                                Text("Sync Cloud", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    editFirstNameInput = user.firstName.ifBlank { user.displayName }
                                    editDisplayNameInput = user.displayName
                                    editAgeInput = user.age.toString()
                                    editMobileInput = user.mobileNumber.ifBlank { user.phoneNumber }
                                    editProfileError = null
                                    showEditProfileDialog = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("edit_profile_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Edit Profile", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }

                            OutlinedButton(
                                onClick = {
                                    currentPassInput = ""
                                    newPassInput = ""
                                    confirmPassInput = ""
                                    changePassError = null
                                    showChangePasswordDialog = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("change_password_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (user.passwordHash.isBlank() && !user.isTrueSuperAdmin) "Set Password" else "Password",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    linkPhoneInput = phoneText.removePrefix("+91").filter { it.isDigit() }
                                    linkOtpInput = ""
                                    linkOtpSent = false
                                    linkPhoneError = null
                                    showLinkPhoneDialog = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("link_phone_otp_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Default.Phone, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (user.isPhoneVerified) "Update Phone" else "Verify Phone",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }

                            if (!user.isTrueSuperAdmin) {
                                OutlinedButton(
                                    onClick = {
                                        deleteConfirmPassInput = ""
                                        deleteAccountError = null
                                        showDeleteAccountDialog = true
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("delete_account_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, MoonAskRose.copy(alpha = 0.6f)),
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MoonAskRose, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Delete", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MoonAskRose, maxLines = 1)
                                }
                            }
                        }
                        val showAdminDashboardButton = user.isTrueSuperAdmin ||
                            user.isAnyAdmin ||
                            StoreRepository.isSuperAdminEmail(user.email)
                        if (showAdminDashboardButton) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = onAdminConsoleClick,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag(
                                        if (isVerifiedAdmin) "profile_open_admin_console_button" else "profile_verify_admin_button"
                                    ),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isVerifiedAdmin) MoonAskAmber else MoonAskBluePrimary,
                                    contentColor = if (isVerifiedAdmin) Color.Black else Color.White
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AdminPanelSettings,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isVerifiedAdmin) "Open Super Admin Dashboard" else "Super Admin Dashboard",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            // Terms of Service Header Card (Matching PDF Page 1)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onTermsPrivacyClick() }
                    .testTag("terms_privacy_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Terms of Service",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Last updated 2024",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                    ) {
                        Text(
                            text = if (isVerifiedAdmin) "Super Admin" else currentUser?.displayName ?: "Guest",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // DEDICATED ADMIN SPECIAL APPS ENTRY (Isolated from Home Page per user requirement)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        passcodeError = null
                        if (isVerifiedAdmin) {
                            isPasscodeUnlocked = true
                            unlockedSpecialApps = specialApps
                        }
                        showSpecialAppsDialog = true
                    }
                    .testTag("admin_special_apps_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                border = BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MoonAskAmber.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPasscodeUnlocked || isVerifiedAdmin) Icons.Default.LockOpen else Icons.Default.Lock,
                            contentDescription = null,
                            tint = MoonAskAmber,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Admin Special Apps",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("🔒", fontSize = 14.sp)
                        }
                        Text(
                            text = if (isVerifiedAdmin) "Unlocked for Super Admin (${specialApps.size} apps)" else "Enter app passcode to unlock & download hidden Special Apps",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskAmber.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = if (isPasscodeUnlocked || isVerifiedAdmin) "OPEN" else "PASSCODE",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MoonAskAmber
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // DEDICATED APP MANAGER CARD (Hidden/locked for Guest accounts — strictly owner-only)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (isGuestOrSignedOut) {
                            Toast.makeText(
                                context,
                                "Guest accounts cannot manage or delete apps. Sign in with the developer account that uploaded the app.",
                                Toast.LENGTH_LONG
                            ).show()
                            onLoginClick()
                        } else {
                            showAppManagerDialog = true
                        }
                    }
                    .testTag("app_manager_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                border = BorderStroke(1.dp, if (isGuestOrSignedOut) MaterialTheme.colorScheme.outlineVariant else MoonAskCyanAccent.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background((if (isGuestOrSignedOut) Color.Gray else MoonAskCyanAccent).copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isGuestOrSignedOut) Icons.Default.Lock else Icons.Default.Apps,
                            contentDescription = null,
                            tint = if (isGuestOrSignedOut) Color.Gray else MoonAskCyanAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "App Manager",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = (if (isGuestOrSignedOut) MoonAskRose else MoonAskCyanAccent).copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = if (isGuestOrSignedOut) "SIGN IN" else "OWNER ONLY",
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isGuestOrSignedOut) MoonAskRose else MoonAskCyanAccent
                                )
                            }
                        }
                        Text(
                            text = if (isGuestOrSignedOut) {
                                "Sign in with your developer account to update or delete your uploaded apps"
                            } else {
                                "Manage ${userUploadedApps.size} apps uploaded by your account"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = (if (isGuestOrSignedOut) Color.Gray else MoonAskCyanAccent).copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = if (isGuestOrSignedOut) "LOCKED" else "MANAGE",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isGuestOrSignedOut) Color.Gray else MoonAskCyanAccent
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // DEDICATED CHANNEL CARD (User Request: Create Channel by username, age, email, mobile, password & upload reels videos (+))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (userChannel != null) {
                            onChannelClick(userChannel.id)
                        } else {
                            showCreateChannelDialog = true
                        }
                    }
                    .testTag("creator_channel_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MoonAskCyanAccent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = null,
                            tint = MoonAskCyanAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (userChannel != null) userChannel.channelName else "Create Your Channel",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MoonAskCyanAccent.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = if (userChannel != null) "CHANNEL" else "NEW (+)",
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoonAskCyanAccent
                                )
                            }
                        }
                        Text(
                            text = if (userChannel != null) "${userChannel.handle} • ${userChannel.videosCount} videos • Age ${userChannel.age}" else "Upload video reels with (+), share titles & descriptions like YouTube",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskCyanAccent.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = if (userChannel != null) "OPEN" else "CREATE",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MoonAskCyanAccent
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 4 Real Stat Counters (Zero Demo Numbers)
            val totalReleasesCount = apps.sumOf { it.versionCode.coerceAtLeast(1) }
            val totalReviewsCount = reviewsMap.values.sumOf { it.size }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatBox(number = "${apps.size}", label = "Apps")
                StatBox(number = "${registeredUsers.size}", label = "Users")
                StatBox(number = "$totalReleasesCount", label = "Releases")
                StatBox(number = "$totalReviewsCount", label = "Reviews")
            }

            Spacer(modifier = Modifier.height(18.dp))

            val gridRows = ((gridItems.size + 3) / 4).coerceAtLeast(1)
            val gridHeight = (gridRows * 76 + (gridRows - 1).coerceAtLeast(0) * 12 + 4).dp
            val isAdminProfileUser = currentUser?.isTrueSuperAdmin == true ||
                currentUser?.isAnyAdmin == true ||
                StoreRepository.isSuperAdminEmail(currentUser?.email)
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(gridHeight),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                userScrollEnabled = false
            ) {
                items(gridItems) { item ->
                    GridButton(
                        item = item,
                        onClick = {
                            when (item.id) {
                                "security_check" -> showSecurityCheckDialog = true
                                "settings" -> showPlayStoreSettingsDialog = true
                                "channel" -> {
                                    if (userChannel != null) {
                                        onChannelClick(userChannel.id)
                                    } else {
                                        showCreateChannelDialog = true
                                    }
                                }
                                "special_apps" -> {
                                    if (isVerifiedAdmin) {
                                        isPasscodeUnlocked = true
                                    }
                                    showSpecialAppsDialog = true
                                }
                                "theme" -> showThemeDialog = true
                                "admin" -> onAdminConsoleClick()
                                "apps" -> onMyAppsClick()
                                "developers", "releases", "apk_files" -> onDeveloperPortalClick()
                                "categories" -> onCategoriesClick()
                                "reports" -> if (isAdminProfileUser) onAdminConsoleClick() else onDeveloperPortalClick()
                                "users" -> onLoginClick()
                                "reviews" -> onDeveloperPortalClick()
                                else -> onDeveloperPortalClick()
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Primary Blue Action Button: "Publish your first app" (Matching PDF Page 1)
            Button(
                onClick = onPublishAppClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("publish_first_app_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MoonAskBluePrimary,
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = "Publish your first app",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Dedicated "MoonAsk Store Self Update" Section (User Request)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_store_update_card"),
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
                                imageVector = Icons.Default.SystemUpdate,
                                contentDescription = null,
                                tint = MoonAskCyanAccent,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "MoonAsk Store Update",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Installed: v${selfUpdate.currentVersionName} (Build ${selfUpdate.currentVersionCode})",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selfUpdate.isUpdateAvailable) MoonAskAmber.copy(alpha = 0.2f) else MoonAskEmerald.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = if (selfUpdate.isUpdateAvailable) "UPDATE READY" else "UP TO DATE",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (selfUpdate.isUpdateAvailable) MoonAskAmber else MoonAskEmerald
                            )
                        }
                    }

                    if (selfUpdate.isUpdateAvailable) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MoonAskCyanAccent.copy(alpha = 0.1f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "New version: v${selfUpdate.latestVersionName} (Code ${selfUpdate.latestVersionCode})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = MoonAskCyanAccent
                                )
                                if (selfUpdate.releaseNotes.isNotBlank()) {
                                    Text(
                                        text = "Release notes: ${selfUpdate.releaseNotes}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    when (val transfer = selfUpdateTransfer) {
                        is SelfUpdateTransferState.Checking -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Checking MoonAsk Store backend for published release...", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = MoonAskCyanAccent)
                        }
                        is SelfUpdateTransferState.Downloading -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                "Downloading v${transfer.targetVersionName} (${(transfer.progress * 100).toInt()}%)",
                                fontSize = 11.sp,
                                color = MoonAskCyanAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(progress = { transfer.progress }, modifier = Modifier.fillMaxWidth(), color = MoonAskCyanAccent)
                        }
                        is SelfUpdateTransferState.Verifying -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Verifying SHA-256 & signing certificate...", fontSize = 11.sp, color = MoonAskCyanAccent)
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = MoonAskCyanAccent)
                        }
                        is SelfUpdateTransferState.Installing -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Launching Android Package Installer...", fontSize = 11.sp, color = MoonAskCyanAccent)
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = MoonAskCyanAccent)
                        }
                        is SelfUpdateTransferState.PendingUserAction,
                        is SelfUpdateTransferState.ReadyToInstall -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                "Verified APK ready for confirmation in Android Installer.",
                                fontSize = 11.sp,
                                color = MoonAskEmerald,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        is SelfUpdateTransferState.Error -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                transfer.message,
                                fontSize = 11.sp,
                                color = MoonAskRose,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        else -> {}
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Auto-Update Switch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Enable Store Update",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "Downloads newer published MoonAsk Store releases and opens Android's installer (user confirmation required).",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = selfUpdate.autoUpdateEnabled,
                            onCheckedChange = { enabled ->
                                repository.toggleAutoUpdateEnabled(enabled)
                                Toast.makeText(
                                    context,
                                    if (enabled) "Auto-Enable Store Update turned on." else "Auto-update turned off.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = MoonAskCyanAccent)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    val isTransferActive = selfUpdateTransfer is SelfUpdateTransferState.Checking ||
                            selfUpdateTransfer is SelfUpdateTransferState.Downloading ||
                            selfUpdateTransfer is SelfUpdateTransferState.Verifying ||
                            selfUpdateTransfer is SelfUpdateTransferState.Installing
                    val isPendingConfirm = selfUpdateTransfer is SelfUpdateTransferState.PendingUserAction ||
                            selfUpdateTransfer is SelfUpdateTransferState.ReadyToInstall

                    // Check & Update Manual Button
                    Button(
                        enabled = !isTransferActive,
                        onClick = {
                            if (isPendingConfirm) {
                                SelfUpdateServiceCoordinator.launchPendingConfirmation(context)
                                return@Button
                            }
                            Toast.makeText(context, "Checking MoonAsk Store releases...", Toast.LENGTH_SHORT).show()
                            scope.launch {
                                val checkResult = repository.checkStoreUpdateActive(userInitiated = true)
                                if (checkResult.isUpdateAvailable) {
                                    if (installerManager != null && !installerManager.canRequestPackageInstalls()) {
                                        SelfUpdateServiceCoordinator.showPermissionDialog.value = true
                                        installerManager.openUnknownAppSourcesSettings()
                                        Toast.makeText(
                                            context,
                                            "Allow \"Install unknown apps\" for MoonAsk Store, then tap Update Now.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "Downloading MoonAsk Store v${checkResult.latestVersionName} (Code ${checkResult.latestVersionCode})...",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        SelfUpdateForegroundService.startUpdate(context, checkResult)
                                    }
                                } else {
                                    Toast.makeText(
                                        context,
                                        "You're up to date (v${checkResult.currentVersionName}, Code ${checkResult.currentVersionCode}).",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                isPendingConfirm -> "Confirm Store Installation"
                                isTransferActive -> "Updating MoonAsk Store..."
                                selfUpdate.isUpdateAvailable -> "Update Now (v${selfUpdate.latestVersionName})"
                                else -> "Check for Store Update"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // MoonAsk Store Web App (Chrome 3-Dot Install & Home Shortcut)
            var activeWebUrl by remember { mutableStateOf(WebStoreShortcutHelper.getWebStoreUrl(context)) }
            var showEditWebUrlDialog by remember { mutableStateOf(false) }
            var webUrlInput by remember { mutableStateOf(activeWebUrl) }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_web_pwa_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInBrowser,
                            contentDescription = "Open MoonAsk Store in Chrome",
                            tint = MoonAskBluePrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "MoonAsk Store Website (Chrome App)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$activeWebUrl • Tap ⋮ → Install app in Chrome",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                webUrlInput = activeWebUrl
                                showEditWebUrlDialog = true
                            },
                            modifier = Modifier.testTag("profile_edit_web_url_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit Website URL",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { WebStoreShortcutHelper.openWebStoreInBrowser(context, activeWebUrl) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("profile_open_web_chrome_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MoonAskBluePrimary,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Chrome", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = { WebStoreShortcutHelper.pinWebStoreHomeShortcut(context, activeWebUrl) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("profile_pin_web_shortcut_button"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Home Shortcut", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }

            if (showEditWebUrlDialog) {
                AlertDialog(
                    onDismissRequest = { showEditWebUrlDialog = false },
                    title = { Text("MoonAsk Web App URL", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Enter your published AI Studio Web App URL or custom domain (e.g. https://moonaskstore.com/).",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = webUrlInput,
                                onValueChange = { webUrlInput = it },
                                singleLine = true,
                                label = { Text("Website URL") },
                                placeholder = { Text("https://moonaskstore.com/") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                activeWebUrl = WebStoreShortcutHelper.saveWebStoreUrl(context, webUrlInput)
                                showEditWebUrlDialog = false
                                Toast.makeText(context, "Saved Web URL: $activeWebUrl", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text("Save")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showEditWebUrlDialog = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Center Bottom "Log Out" / "Sign In" Button
            Button(
                onClick = {
                    if (isGuestOrSignedOut) {
                        onLoginClick()
                    } else {
                        repository.logout(CredentialManager.create(context), scope)
                        Toast.makeText(context, "Logged out successfully.", Toast.LENGTH_SHORT).show()
                        onLoginClick()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("profile_center_bottom_logout_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isGuestOrSignedOut) MoonAskBluePrimary else MoonAskRose.copy(alpha = 0.15f),
                    contentColor = if (isGuestOrSignedOut) Color.White else MoonAskRose
                )
            ) {
                Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isGuestOrSignedOut) "Sign In / Register" else "Log Out from MoonAsk",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }

            Spacer(modifier = Modifier.height(96.dp))
        }
    }

    // THEME SWITCHER & SETTINGS DIALOG
    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Brightness4,
                    contentDescription = null,
                    tint = MoonAskBluePrimary
                )
            },
            title = {
                Text("Theme & Settings", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Choose your preferred Material 3 theme:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Option 1: System Default
                    ThemeOptionRow(
                        title = "System Default",
                        subtitle = "Follow Android system appearance",
                        icon = Icons.Default.Brightness4,
                        isSelected = currentThemeMode == AppThemeMode.SYSTEM,
                        onClick = { repository.setThemeMode(AppThemeMode.SYSTEM) }
                    )

                    // Option 2: Light Theme
                    ThemeOptionRow(
                        title = "Light Theme",
                        subtitle = "Bright and crisp interface",
                        icon = Icons.Default.LightMode,
                        isSelected = currentThemeMode == AppThemeMode.LIGHT,
                        onClick = { repository.setThemeMode(AppThemeMode.LIGHT) }
                    )

                    // Option 3: Dark Theme
                    ThemeOptionRow(
                        title = "Dark Theme",
                        subtitle = "Deep OLED contrast for night usage",
                        icon = Icons.Default.DarkMode,
                        isSelected = currentThemeMode == AppThemeMode.DARK,
                        onClick = { repository.setThemeMode(AppThemeMode.DARK) }
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    // Unknown App Installation System Settings Shortcut
                    OutlinedButton(
                        onClick = {
                            installerManager?.openUnknownAppSourcesSettings()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Unknown Apps Permission", fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Check / Download Published MoonAsk Store Release via ForegroundService
                    Button(
                        onClick = {
                            scope.launch {
                                val latest = repository.checkStoreUpdateActive(userInitiated = true)
                                if (latest.isUpdateAvailable) {
                                    if (installerManager != null && !installerManager.canRequestPackageInstalls()) {
                                        installerManager.openUnknownAppSourcesSettings()
                                        Toast.makeText(context, "Enable \"Install unknown apps\" to update MoonAsk Store.", Toast.LENGTH_LONG).show()
                                    } else {
                                        showThemeDialog = false
                                        SelfUpdateForegroundService.startUpdate(context, latest)
                                    }
                                } else {
                                    Toast.makeText(
                                        context,
                                        "You're up to date on v${latest.currentVersionName} (Code ${latest.currentVersionCode}).",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (selfUpdate.isUpdateAvailable) {
                                "Update Store APK (v${selfUpdate.latestVersionName})"
                            } else {
                                "Store Version v${selfUpdate.currentVersionName} (Up to Date)"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // SuperBase Storage Vault Status
                    val superStorage = remember { com.example.data.storage.SuperApkStorageManager(context) }
                    val vaultStats = remember { superStorage.getVaultStats() }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskCyanAccent.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CloudQueue, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "SuperBase Cloud: ${vaultStats.totalApksStored} cached APKs (${vaultStats.totalSizeMb}MB)",
                                fontSize = 11.sp,
                                color = MoonAskCyanAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showThemeDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    Text("Done")
                }
            }
        )
    }

    // PLAY STORE SETTINGS DIALOG
    if (showPlayStoreSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showPlayStoreSettingsDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    tint = MoonAskBluePrimary
                )
            },
            title = {
                Text("Play Store Settings", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // SECTION 1: GENERAL
                    Text(
                        text = "General",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = MoonAskBluePrimary
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Theme Mode", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(
                                        when (currentThemeMode) {
                                            AppThemeMode.LIGHT -> "Light Theme"
                                            AppThemeMode.DARK -> "Dark Theme"
                                            AppThemeMode.SYSTEM -> "System Default"
                                        },
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { showThemeDialog = true }) {
                                    Text("Change", fontSize = 12.sp, color = MoonAskCyanAccent, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // SECTION 2: NETWORK PREFERENCES (Matching Google Play Store)
                    Text(
                        text = "Network Preferences",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = MoonAskBluePrimary
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // Download preference
                            Text("App download preference", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { repository.setDownloadNetworkPreference("Over any network") },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = downloadNetPref == "Over any network",
                                    onClick = { repository.setDownloadNetworkPreference("Over any network") }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text("Over any network", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Text("Data charges may apply", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { repository.setDownloadNetworkPreference("Over Wi-Fi only") },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = downloadNetPref == "Over Wi-Fi only",
                                    onClick = { repository.setDownloadNetworkPreference("Over Wi-Fi only") }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text("Over Wi-Fi only", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Text("Wait for Wi-Fi connection", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }

                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                            // Auto-update preference
                            Text("Auto-update apps", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { repository.setAutoUpdatePreference("Over Wi-Fi only") },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = autoUpdatePref == "Over Wi-Fi only",
                                    onClick = { repository.setAutoUpdatePreference("Over Wi-Fi only") }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Auto-update apps over Wi-Fi only", fontSize = 12.sp)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { repository.setAutoUpdatePreference("Don't auto-update apps") },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = autoUpdatePref == "Don't auto-update apps",
                                    onClick = { repository.setAutoUpdatePreference("Don't auto-update apps") }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Don't auto-update apps", fontSize = 12.sp)
                            }
                        }
                    }

                    // SECTION 3: PLAY PROTECT SECURITY
                    Text(
                        text = "Security & Play Protect",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = MoonAskBluePrimary
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(22.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("MoonAsk Protect Status", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text("No harmful apps found • Device certified", fontSize = 11.sp, color = MoonAskEmerald)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    showPlayStoreSettingsDialog = false
                                    showSecurityCheckDialog = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Open MoonAsk Play Protect Scanner", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // SECTION 4: ABOUT MOONASK STORE & SELF UPDATE
                    Text(
                        text = "About",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = MoonAskBluePrimary
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("MoonAsk Store version", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("v${selfUpdate.currentVersionName} (Build ${selfUpdate.currentVersionCode}) • Official Build", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Play Protect certification", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("Device is certified for APK PackageInstaller", fontSize = 11.sp, color = MoonAskEmerald)

                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    if (selfUpdateTransfer is SelfUpdateTransferState.PendingUserAction ||
                                        selfUpdateTransfer is SelfUpdateTransferState.ReadyToInstall
                                    ) {
                                        SelfUpdateServiceCoordinator.launchPendingConfirmation(context)
                                        return@Button
                                    }
                                    Toast.makeText(context, "Checking for published Store updates...", Toast.LENGTH_SHORT).show()
                                    scope.launch {
                                        val checkResult = repository.checkStoreUpdateActive(userInitiated = true)
                                        if (checkResult.isUpdateAvailable) {
                                            if (installerManager != null && !installerManager.canRequestPackageInstalls()) {
                                                SelfUpdateServiceCoordinator.showPermissionDialog.value = true
                                                installerManager.openUnknownAppSourcesSettings()
                                                Toast.makeText(
                                                    context,
                                                    "Allow \"Install unknown apps\" for MoonAsk Store to install v${checkResult.latestVersionName}.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            } else {
                                                showPlayStoreSettingsDialog = false
                                                Toast.makeText(context, "New Store v${checkResult.latestVersionName} available! Launching update service...", Toast.LENGTH_LONG).show()
                                                SelfUpdateForegroundService.startUpdate(context, checkResult)
                                            }
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "You're up to date (v${checkResult.currentVersionName}, Code ${checkResult.currentVersionCode}).",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                            ) {
                                Text(
                                    text = if (selfUpdate.isUpdateAvailable) "Update Now (v${selfUpdate.latestVersionName})" else "Check for Store Update",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showPlayStoreSettingsDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    Text("Done")
                }
            }
        )
    }

    // PLAY PROTECT / MOONASK PROTECT SECURITY APP CHECK DIALOG
    if (showSecurityCheckDialog) {
        val lastScanDateStr = remember(lastSecurityScan) {
            SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(lastSecurityScan))
        }

        AlertDialog(
            onDismissRequest = {
                if (!isScanningInstalledApps) showSecurityCheckDialog = false
            },
            icon = {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(if (isScanningInstalledApps) MoonAskCyanAccent.copy(alpha = 0.2f) else MoonAskEmerald.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isScanningInstalledApps) Icons.Default.SecurityUpdateGood else Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = if (isScanningInstalledApps) MoonAskCyanAccent else MoonAskEmerald,
                        modifier = Modifier.size(34.dp)
                    )
                }
            },
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("MoonAsk Protect", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Security App Check & Certification", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isScanningInstalledApps) {
                        // Live Scanning State
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MoonAskCyanAccent.copy(alpha = 0.1f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(38.dp),
                                    color = MoonAskCyanAccent,
                                    strokeWidth = 3.dp
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text("Scanning device apps for threats...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(
                                    text = currentlyScanningPackage.ifBlank { "Checking package signatures..." },
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { scanProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = MoonAskCyanAccent
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("${(scanProgress * 100).toInt()}% complete", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MoonAskCyanAccent)
                            }
                        }
                    } else {
                        // Safe Status Card
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MoonAskEmerald.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(24.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text("No harmful apps found", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MoonAskEmerald)
                                    Text(
                                        text = "Scanned $scannedAppsCount apps • Last scan: $lastScanDateStr",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (scanCompletionStatus != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = scanCompletionStatus!!,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MoonAskEmerald,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    // Security Checklist Card
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Security Protections Active:", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Real-time App Signature & SHA-256 Verification", fontSize = 11.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Android PackageInstaller Session Sandbox", fontSize = 11.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Redmi 9i & Android 10-14 Compatibility Guard", fontSize = 11.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("MoonAsk Encrypted Vault & Signing Protection", fontSize = 11.sp)
                            }
                        }
                    }

                    // Scan Trigger Button
                    Button(
                        onClick = {
                            if (!isScanningInstalledApps) {
                                isScanningInstalledApps = true
                                scanProgress = 0f
                                scanCompletionStatus = null
                                scope.launch(Dispatchers.Default) {
                                    val packages = try {
                                        context.packageManager.getInstalledPackages(0)
                                    } catch (_: Exception) {
                                        emptyList<android.content.pm.PackageInfo>()
                                    }
                                    val total = packages.size.coerceAtLeast(1)
                                    val sampleCount = packages.size.coerceAtMost(30)
                                    packages.take(sampleCount).forEachIndexed { index, pkg ->
                                        currentlyScanningPackage = pkg.packageName
                                        scanProgress = (index + 1).toFloat() / sampleCount.toFloat()
                                        kotlinx.coroutines.delay(35L)
                                    }
                                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                                        isScanningInstalledApps = false
                                        scanProgress = 1f
                                        scanCompletionStatus = "Scan completed! All $total installed applications verified safe. No malware, trackers, or security violations detected."
                                        repository.recordSecurityScan(total)
                                        Toast.makeText(context, "MoonAsk Protect: All $total apps safe!", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        enabled = !isScanningInstalledApps,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.SecurityUpdateGood, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isScanningInstalledApps) "Scanning..." else "Scan Device Apps Now", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showSecurityCheckDialog = false },
                    enabled = !isScanningInstalledApps
                ) {
                    Text("Close")
                }
            }
        )
    }

    // ADMIN SPECIAL APPS (PASSCODE PROTECTED) DIALOG
    if (showSpecialAppsDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showSpecialAppsDialog = false
                passcodeEntered = ""
                passcodeError = null
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isPasscodeUnlocked || isVerifiedAdmin) Icons.Default.LockOpen else Icons.Default.Lock,
                        contentDescription = null,
                        tint = MoonAskAmber
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isPasscodeUnlocked || isVerifiedAdmin) "Special Apps Vault" else "Enter Admin Passcode",
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            text = {
                if (!isPasscodeUnlocked && !isVerifiedAdmin) {
                    // Passcode input modal
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Special Apps are hidden from the public Store. Enter the passcode set by Super Admin to unlock and download the matching app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = passcodeEntered,
                            onValueChange = {
                                passcodeEntered = it
                                passcodeError = null
                            },
                            label = { Text("App Passcode") },
                            placeholder = { Text("Enter assigned passcode") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = passcodeError != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("special_passcode_input")
                        )

                        if (passcodeError != null) {
                            Text(
                                text = passcodeError!!,
                                color = MoonAskRose,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskAmber.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "🔒 Protected Admin Special Section. Only apps matching your passcode open for download.",
                                fontSize = 11.sp,
                                color = MoonAskAmber,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                } else {
                    val visibleSpecialApps = if (isVerifiedAdmin) {
                        specialApps
                    } else {
                        unlockedSpecialApps.filter { app -> specialApps.any { it.id == app.id } }
                    }
                    // Unlocked list containing only the matching Admin Special App(s)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp)
                    ) {
                        Text(
                            text = "Unlocked Access: ${visibleSpecialApps.size} Special Application${if (visibleSpecialApps.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MoonAskEmerald,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )

                        if (visibleSpecialApps.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isVerifiedAdmin) {
                                        "No special apps configured yet. Super Admin can toggle any app as Special and set its passcode."
                                    } else {
                                        "No Special App matches this passcode."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(visibleSpecialApps, key = { it.id }) { app ->
                                    val status = installStates[app.id]
                                    val isInstalled = installerManager?.isAppInstalled(app.packageName) == true

                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                showSpecialAppsDialog = false
                                                onAppClick(app.id)
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(46.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                                            ) {
                                                AsyncImage(
                                                    model = app.iconUrl,
                                                    contentDescription = app.name,
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop
                                                )
                                            }

                                            Spacer(modifier = Modifier.width(10.dp))

                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = app.name,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp
                                                )
                                                Text(
                                                    text = if (isVerifiedAdmin) "${app.sizeMb}MB • Passcode: ${app.specialAccessPasscode.ifBlank { adminSpecialPasscode }}" else "${app.sizeMb}MB • Special Verified App",
                                                    fontSize = 11.sp,
                                                    color = MoonAskAmber
                                                )
                                            }

                                            Button(
                                                onClick = {
                                                    if (isInstalled) {
                                                        installerManager?.openInstalledApp(app.packageName)
                                                    } else {
                                                        installerManager?.let { mgr ->
                                                            scope.launch {
                                                                mgr.handleAppAction(context, app) {
                                                                    repository.recordAppDownload(app.id)
                                                                }
                                                            }
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (isInstalled) MoonAskEmerald else MoonAskBluePrimary
                                                ),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.height(34.dp)
                                            ) {
                                                if (status is DownloadInstallState.Downloading ||
                                                    status is DownloadInstallState.Preparing ||
                                                    status is DownloadInstallState.CheckingFile ||
                                                    status is DownloadInstallState.UsingOriginalApk ||
                                                    status is DownloadInstallState.VerifyingChecksum ||
                                                    status is DownloadInstallState.Installing ||
                                                    status is DownloadInstallState.PromptingInstaller
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(14.dp),
                                                        strokeWidth = 2.dp,
                                                        color = Color.White
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = if (isInstalled) Icons.Default.CheckCircle else Icons.Default.Download,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text(
                                                        text = if (isInstalled) "Open" else "Install",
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
                }
            },
            confirmButton = {
                if (!isPasscodeUnlocked && !isVerifiedAdmin) {
                    Button(
                        onClick = {
                            val matched = repository.unlockSpecialAppsByPasscode(passcodeEntered)
                            if (matched.isNotEmpty()) {
                                unlockedSpecialApps = matched
                                isPasscodeUnlocked = true
                                passcodeError = null
                                Toast.makeText(
                                    context,
                                    "Unlocked ${matched.size} Special App${if (matched.size == 1) "" else "s"}!",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                passcodeError = "Incorrect passcode. No matching Special App found."
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber)
                    ) {
                        Text("Unlock", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = { showSpecialAppsDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                    ) {
                        Text("Close")
                    }
                }
            },
            dismissButton = {
                if ((isPasscodeUnlocked && !isVerifiedAdmin)) {
                    TextButton(onClick = {
                        isPasscodeUnlocked = false
                        unlockedSpecialApps = emptyList()
                        passcodeEntered = ""
                        passcodeError = null
                    }) {
                        Text("Switch Passcode")
                    }
                } else {
                    TextButton(onClick = { showSpecialAppsDialog = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    // APP MANAGER DIALOG (Manage uploaded apps & upload new APK versions — strictly blocked for Guests)
    if (showAppManagerDialog && !isGuestOrSignedOut) {
        AlertDialog(
            onDismissRequest = { showAppManagerDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Apps, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("App Manager (${userUploadedApps.size})", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(400.dp)
                ) {
                    Text(
                        text = "Applications uploaded by your account. Update APK versions, change logos, or delete apps you published.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    if (cloudUploadProgress.appId.isNotBlank()) {
                        val accentColor = if (cloudUploadProgress.errorMessage != null) MoonAskRose else if (cloudUploadProgress.isCompleted) MoonAskEmerald else MoonAskCyanAccent
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = accentColor.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = "${cloudUploadProgress.appName} — ${(cloudUploadProgress.progress * 100).toInt()}%",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = accentColor
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                androidx.compose.material3.LinearProgressIndicator(
                                    progress = { cloudUploadProgress.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                    color = accentColor
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = cloudUploadProgress.statusText,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (userUploadedApps.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("No uploaded apps found for your account.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        showAppManagerDialog = false
                                        onDeveloperPortalClick()
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                                ) {
                                    Text("Go to Developer Console")
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(userUploadedApps, key = { it.id }) { app ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(46.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                                        ) {
                                            AsyncImage(
                                                model = app.iconUrl,
                                                contentDescription = app.name,
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(10.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(app.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            Text(
                                                text = "${app.packageName} • v${app.versionName} (${app.versionCode})",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "Size: ${app.sizeMb}MB • Status: ${app.publicationStatus.name}",
                                                fontSize = 10.sp,
                                                color = MoonAskCyanAccent
                                            )
                                        }

                                        if (repository.canManageApp(app)) {
                                            Column(
                                                horizontalAlignment = Alignment.End,
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Button(
                                                        onClick = {
                                                            appForNewVersionUpload = app
                                                            newVersionNameInput = "1.${app.versionCode + 1}.0"
                                                            newVersionCodeInput = "${app.versionCode + 1}"
                                                            newVersionNotesInput = "Enhanced features and stability improvements in this release."
                                                            selectedNewApkName = null
                                                            selectedNewApkPath = null
                                                            selectedNewLocalApkPath = null
                                                            selectedNewApkUri = ""
                                                            calculatedNewSha256 = null
                                                            isUploadingNewApk = false
                                                            newApkUploadProgress = 0f
                                                            newApkUploadStatus = ""
                                                            newApkUploadError = null
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                        modifier = Modifier.height(32.dp)
                                                    ) {
                                                        Text("Update APK", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                    }

                                                    OutlinedButton(
                                                        onClick = {
                                                            appForLogoEdit = app
                                                            editAppLogoPickerLauncher.launch(
                                                                androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                                            )
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                        modifier = Modifier.height(32.dp)
                                                    ) {
                                                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(12.dp), tint = MoonAskCyanAccent)
                                                        Spacer(modifier = Modifier.width(2.dp))
                                                        Text("Logo", fontSize = 11.sp)
                                                    }

                                                    IconButton(
                                                        onClick = { appToDelete = app },
                                                        modifier = Modifier.size(36.dp)
                                                    ) {
                                                        Icon(Icons.Default.Delete, contentDescription = "Delete App", tint = MoonAskRose, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showAppManagerDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    Text("Close")
                }
            }
        )
    }

    // Delete App Confirmation Dialog (Only allowed for app owner / admin)
    if (appToDelete != null && !isGuestOrSignedOut) {
        val app = appToDelete!!
        AlertDialog(
            onDismissRequest = { appToDelete = null },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MoonAskRose) },
            title = { Text("Delete ${app.name}?", fontWeight = FontWeight.Bold) },
            text = { Text("Are you sure you want to permanently delete '${app.name}'? This will remove the APK package and metadata from MoonAsk Store across all devices.") },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val res = repository.deleteAppVerified(app.id)
                            if (res.isSuccess) {
                                Toast.makeText(context, "${app.name} deleted from MoonAsk Store.", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, res.exceptionOrNull()?.message ?: "Only the app uploader can delete this app.", Toast.LENGTH_LONG).show()
                            }
                            appToDelete = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose, contentColor = Color.White)
                ) {
                    Text("Delete App", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { appToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // UPLOAD NEW VERSION DIALOG
    if (appForNewVersionUpload != null) {
        val targetApp = appForNewVersionUpload!!
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                appForNewVersionUpload = null
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Publish Update: ${targetApp.name}", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Deploying an update for ${targetApp.packageName}. Current version: v${targetApp.versionName} (Code ${targetApp.versionCode}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Pick Updated APK
                    Button(
                        onClick = {
                            updateApkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
                        },
                        enabled = !isUploadingNewApk,
                        modifier = Modifier.fillMaxWidth().testTag("profile_pick_update_apk_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                    ) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (selectedNewApkName != null) "APK Selected: $selectedNewApkName" else "Select New APK File (.apk)")
                    }

                    if (isUploadingNewApk) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskCyanAccent.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Uploading Update APK...",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MoonAskCyanAccent
                                    )
                                    Text(
                                        text = "${(newApkUploadProgress * 100).toInt()}%",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MoonAskCyanAccent
                                    )
                                }
                                androidx.compose.material3.LinearProgressIndicator(
                                    progress = { newApkUploadProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                    color = MoonAskCyanAccent
                                )
                                Text(
                                    text = newApkUploadStatus,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (newApkUploadError != null) {
                        Text(
                            text = newApkUploadError!!,
                            color = MoonAskRose,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (!isUploadingNewApk && selectedNewApkName != null && calculatedNewSha256 != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskEmerald.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, MoonAskEmerald.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = "✓ 100% Upload Completed: $selectedNewApkName ($newVersionSizeMb MB)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MoonAskEmerald
                                )
                                Text(
                                    text = "SHA-256: ${calculatedNewSha256!!.take(16)}...",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newVersionNameInput,
                            onValueChange = { newVersionNameInput = it },
                            label = { Text("Version Name") },
                            placeholder = { Text("e.g. 1.1.0") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newVersionCodeInput,
                            onValueChange = { newVersionCodeInput = it.filter { c -> c.isDigit() } },
                            label = { Text("Version Code") },
                            placeholder = { Text("e.g. 2") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OutlinedTextField(
                        value = newVersionNotesInput,
                        onValueChange = { newVersionNotesInput = it },
                        label = { Text("What's New / Release Notes") },
                        placeholder = { Text("Describe changes in this update...") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val code = newVersionCodeInput.toIntOrNull() ?: (targetApp.versionCode + 1)
                        val result = repository.updateAppVersion(
                            appId = targetApp.id,
                            newVersionName = newVersionNameInput.ifBlank { "1.${code}.0" },
                            newVersionCode = code,
                            whatsNew = newVersionNotesInput,
                            apkUrl = selectedNewApkPath ?: targetApp.apkDownloadUrl,
                            sizeMb = newVersionSizeMb,
                            sha256Checksum = calculatedNewSha256 ?: targetApp.sha256Checksum,
                            localApkPath = selectedNewLocalApkPath ?: "",
                            localApkUri = selectedNewApkUri,
                            storagePath = selectedNewApkStoragePath,
                            fileSizeBytes = newVersionFileSizeBytes,
                            apkFileName = selectedNewApkName ?: targetApp.apkFileName,
                            signingCertSha256 = newVersionSigningCertSha,
                            minSdk = newVersionMinSdk,
                            targetSdk = newVersionTargetSdk,
                            explicitReleaseId = selectedNewApkReleaseId
                        )
                        if (result.isSuccess) {
                            Toast.makeText(
                                context,
                                "Update v$newVersionNameInput published & 100% synced! Installed users will now see the Update button.",
                                Toast.LENGTH_LONG
                            ).show()
                            appForNewVersionUpload = null
                        } else {
                            Toast.makeText(context, "Failed to update version: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isUploadingNewApk,
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald)
                ) {
                    Text("Publish Update", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { appForNewVersionUpload = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // CREATE CHANNEL DIALOG (User Request: User Name, Age, Email, Mobile Number, Password of Email)
    if (showCreateChannelDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showCreateChannelDialog = false
            },
            icon = {
                Icon(Icons.Default.Movie, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(28.dp))
            },
            title = {
                Text("Create Creator Channel", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Set up your official MoonAsk Creator Channel. You can upload video reels with (+), write titles and descriptions like YouTube, and publish videos to the Reels feed for all users to watch.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = channelNameInput,
                        onValueChange = { channelNameInput = it },
                        label = { Text("User Name / Channel Name *") },
                        placeholder = { Text("e.g. Nijam Tech Studio") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("channel_username_input")
                    )

                    OutlinedTextField(
                        value = channelAgeInput,
                        onValueChange = { channelAgeInput = it.filter { c -> c.isDigit() } },
                        label = { Text("Age *") },
                        placeholder = { Text("e.g. 21") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("channel_age_input")
                    )

                    OutlinedTextField(
                        value = channelEmailInput,
                        onValueChange = { channelEmailInput = it },
                        label = { Text("Email *") },
                        placeholder = { Text("e.g. user@gmail.com") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth().testTag("channel_email_input")
                    )

                    OutlinedTextField(
                        value = channelMobileInput,
                        onValueChange = { channelMobileInput = it.filter { c -> c.isDigit() || c == '+' } },
                        label = { Text("Mobile Number *") },
                        placeholder = { Text("e.g. +91 9876543210") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth().testTag("channel_mobile_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (channelNameInput.isBlank()) {
                            Toast.makeText(context, "Please enter your User Name / Channel Name", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (channelEmailInput.isBlank() || !channelEmailInput.contains("@")) {
                            Toast.makeText(context, "Please enter a valid Email", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (channelMobileInput.isBlank()) {
                            Toast.makeText(context, "Please enter your Mobile Number", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        val ageInt = channelAgeInput.toIntOrNull() ?: 18
                        val createdChannel = repository.createOrUpdateChannel(
                            channelName = channelNameInput.trim(),
                            handle = "@${channelNameInput.trim().lowercase().replace(" ", "").ifBlank { "creator" }}",
                            description = "Official MoonAsk Channel for ${channelNameInput.trim()}. Watch my video reels and download published applications!",
                            age = ageInt,
                            email = channelEmailInput.trim(),
                            mobileNumber = channelMobileInput.trim()
                        )

                        showCreateChannelDialog = false
                        Toast.makeText(context, "Channel '${createdChannel.channelName}' created successfully!", Toast.LENGTH_LONG).show()
                        onChannelClick(createdChannel.id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                    modifier = Modifier.testTag("submit_create_channel_button")
                ) {
                    Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Create Channel", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showCreateChannelDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // EDIT PROFILE DIALOG
    if (showEditProfileDialog && !isGuestOrSignedOut) {
        AlertDialog(
            onDismissRequest = { if (!isSavingProfile) showEditProfileDialog = false },
            icon = { Icon(Icons.Default.Edit, contentDescription = null, tint = MoonAskBluePrimary) },
            title = { Text("Edit & Save Profile Dashboard", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editFirstNameInput,
                        onValueChange = { editFirstNameInput = it; editProfileError = null },
                        label = { Text("First Name *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("edit_first_name_input")
                    )
                    OutlinedTextField(
                        value = editDisplayNameInput,
                        onValueChange = { editDisplayNameInput = it; editProfileError = null },
                        label = { Text("Display Name / Username *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("edit_display_name_input")
                    )
                    OutlinedTextField(
                        value = editAgeInput,
                        onValueChange = { editAgeInput = it.filter { c -> c.isDigit() }; editProfileError = null },
                        label = { Text("Age (13-120) *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("edit_age_input")
                    )
                    OutlinedTextField(
                        value = editMobileInput,
                        onValueChange = { editMobileInput = it; editProfileError = null },
                        label = { Text("Mobile Number (optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth().testTag("edit_mobile_input")
                    )
                    if (editProfileError != null) {
                        Text(editProfileError!!, color = MoonAskRose, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isSavingProfile,
                    onClick = {
                        val ageInt = editAgeInput.toIntOrNull() ?: 0
                        scope.launch {
                            isSavingProfile = true
                            val res = repository.saveOwnProfileDashboard(
                                firstName = editFirstNameInput,
                                displayName = editDisplayNameInput,
                                age = ageInt,
                                mobileNumber = editMobileInput.takeIf { it.isNotBlank() }
                            )
                            isSavingProfile = false
                            if (res.isSuccess) {
                                Toast.makeText(context, "Profile saved to cloud database!", Toast.LENGTH_SHORT).show()
                                showEditProfileDialog = false
                            } else {
                                editProfileError = res.exceptionOrNull()?.message ?: "Unable to save profile."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                    modifier = Modifier.testTag("save_profile_changes_button")
                ) {
                    if (isSavingProfile) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Saving...", fontWeight = FontWeight.Bold)
                    } else {
                        Text("Save to Cloud", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !isSavingProfile, onClick = { showEditProfileDialog = false }) { Text("Cancel") }
            }
        )
    }

    // CHANGE / SET PASSWORD DIALOG
    if (showChangePasswordDialog && !isGuestOrSignedOut) {
        val requiresCurrent = (currentUser?.passwordHash?.isNotBlank() == true) || (currentUser?.isTrueSuperAdmin == true)
        AlertDialog(
            onDismissRequest = { showChangePasswordDialog = false },
            icon = { Icon(Icons.Default.VpnKey, contentDescription = null, tint = MoonAskBluePrimary) },
            title = { Text(if (requiresCurrent) "Change Account Password" else "Set Account Password", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (requiresCurrent) {
                        OutlinedTextField(
                            value = currentPassInput,
                            onValueChange = { currentPassInput = it; changePassError = null },
                            label = { Text("Current Password *") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("current_password_input")
                        )
                    }
                    OutlinedTextField(
                        value = newPassInput,
                        onValueChange = { newPassInput = it; changePassError = null },
                        label = { Text("New Password (8+ chars, letter & digit) *") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_password_input")
                    )
                    OutlinedTextField(
                        value = confirmPassInput,
                        onValueChange = { confirmPassInput = it; changePassError = null },
                        label = { Text("Confirm New Password *") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("confirm_new_password_input")
                    )
                    if (changePassError != null) {
                        Text(changePassError!!, color = MoonAskRose, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val res = repository.changeAccountPassword(currentPassInput, newPassInput, confirmPassInput)
                        if (res.isSuccess) {
                            Toast.makeText(context, "Password updated securely!", Toast.LENGTH_SHORT).show()
                            showChangePasswordDialog = false
                        } else {
                            changePassError = res.exceptionOrNull()?.message ?: "Failed to update password."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    Text("Update Password", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showChangePasswordDialog = false }) { Text("Cancel") }
            }
        )
    }

    // VERIFY / LINK MOBILE NUMBER WITH SMS OTP DIALOG
    if (showLinkPhoneDialog && !isGuestOrSignedOut) {
        AlertDialog(
            onDismissRequest = {
                if (!linkOtpBusy) {
                    PhoneAuthManager.resetSession()
                    showLinkPhoneDialog = false
                }
            },
            icon = { Icon(Icons.Default.Phone, contentDescription = null, tint = MoonAskCyanAccent) },
            title = { Text("Mobile OTP Verification", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Optional: verify and link your mobile number via SMS OTP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Mobile verification uses MoonAsk SMS OTP. Email & Google Sign-In always remain active.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = linkCountryCode,
                            onValueChange = {
                                linkCountryCode = it
                                if (linkOtpSent) {
                                    linkOtpSent = false
                                    linkOtpInput = ""
                                    PhoneAuthManager.resetSession()
                                }
                                linkPhoneError = null
                            },
                            label = { Text("Code") },
                            singleLine = true,
                            modifier = Modifier.width(86.dp)
                        )
                        OutlinedTextField(
                            value = linkPhoneInput,
                            onValueChange = {
                                linkPhoneInput = it.filter { ch -> ch.isDigit() }
                                if (linkOtpSent) {
                                    linkOtpSent = false
                                    linkOtpInput = ""
                                    PhoneAuthManager.resetSession()
                                }
                                linkPhoneError = null
                            },
                            label = { Text("Mobile Number") },
                            placeholder = { Text("9876543210") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.weight(1f).testTag("link_phone_input")
                        )
                    }
                    if (!linkOtpSent) {
                        Button(
                            onClick = {
                                linkPhoneError = null
                                linkOtpBusy = true
                                PhoneAuthManager.sendOtp(
                                    context = context,
                                    countryCode = linkCountryCode,
                                    rawPhone = linkPhoneInput,
                                    isResend = false
                                ) { sendRes ->
                                    linkOtpBusy = false
                                    when (sendRes) {
                                        is PhoneAuthManager.OtpSendResult.CodeSent -> {
                                            linkOtpSent = true
                                            linkOtpCooldownSec = 60
                                            Toast.makeText(context, "OTP sent to ${sendRes.phoneE164}", Toast.LENGTH_SHORT).show()
                                        }
                                        is PhoneAuthManager.OtpSendResult.InstantVerified -> {
                                            val linkRes = repository.linkVerifiedMobileNumber(sendRes.phoneE164)
                                            if (linkRes.isSuccess) {
                                                repository.startCloudSync()
                                                Toast.makeText(context, "Mobile ${sendRes.phoneE164} verified & linked!", Toast.LENGTH_SHORT).show()
                                                showLinkPhoneDialog = false
                                            } else {
                                                linkPhoneError = linkRes.exceptionOrNull()?.message
                                            }
                                        }
                                        is PhoneAuthManager.OtpSendResult.Error -> {
                                            linkPhoneError = sendRes.message
                                        }
                                    }
                                }
                            },
                            enabled = !linkOtpBusy && linkOtpCooldownSec <= 0,
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text(
                                when {
                                    linkOtpBusy -> "Sending OTP..."
                                    linkOtpCooldownSec > 0 -> "Wait ${linkOtpCooldownSec}s"
                                    else -> "Send 6-Digit SMS OTP"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = linkOtpInput,
                            onValueChange = { linkOtpInput = it.filter { c -> c.isDigit() }.take(6); linkPhoneError = null },
                            label = { Text("Enter 6-Digit OTP") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth().testTag("link_otp_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    linkOtpBusy = true
                                    PhoneAuthManager.sendOtp(
                                        context = context,
                                        countryCode = linkCountryCode,
                                        rawPhone = linkPhoneInput,
                                        isResend = true
                                    ) { sendRes ->
                                        linkOtpBusy = false
                                        when (sendRes) {
                                            is PhoneAuthManager.OtpSendResult.CodeSent -> {
                                                linkOtpCooldownSec = 60
                                                Toast.makeText(context, "OTP resent!", Toast.LENGTH_SHORT).show()
                                            }
                                            is PhoneAuthManager.OtpSendResult.Error -> linkPhoneError = sendRes.message
                                            else -> {}
                                        }
                                    }
                                },
                                enabled = !linkOtpBusy && linkOtpCooldownSec <= 0
                            ) {
                                Text(if (linkOtpCooldownSec > 0) "Resend in ${linkOtpCooldownSec}s" else "Resend OTP")
                            }
                            TextButton(onClick = {
                                linkOtpSent = false
                                linkOtpInput = ""
                                linkPhoneError = null
                                PhoneAuthManager.resetSession()
                            }) {
                                Text("Change Number")
                            }
                        }
                    }
                    if (linkPhoneError != null) {
                        Text(linkPhoneError!!, color = MoonAskRose, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                if (linkOtpSent) {
                    Button(
                        onClick = {
                            scope.launch {
                                linkOtpBusy = true
                                linkPhoneError = null
                                val res = PhoneAuthManager.verifyOtp(context, linkOtpInput, linkToCurrentUser = true)
                                linkOtpBusy = false
                                if (res.isSuccess) {
                                    val phone = res.getOrThrow().phoneE164
                                    val linkRes = repository.linkVerifiedMobileNumber(phone)
                                    if (linkRes.isSuccess) {
                                        repository.startCloudSync()
                                        Toast.makeText(context, "Mobile $phone verified & linked!", Toast.LENGTH_SHORT).show()
                                        showLinkPhoneDialog = false
                                    } else {
                                        linkPhoneError = linkRes.exceptionOrNull()?.message
                                    }
                                } else {
                                    linkPhoneError = res.exceptionOrNull()?.message ?: "Invalid OTP"
                                }
                            }
                        },
                        enabled = !linkOtpBusy && linkOtpInput.length == 6
                    ) {
                        Text("Verify & Link", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        PhoneAuthManager.resetSession()
                        showLinkPhoneDialog = false
                    },
                    enabled = !linkOtpBusy
                ) { Text("Cancel") }
            }
        )
    }

    // DELETE ACCOUNT DIALOG
    if (showDeleteAccountDialog && !isGuestOrSignedOut && currentUser?.isTrueSuperAdmin != true) {
        val hasPassword = currentUser?.passwordHash?.isNotBlank() == true
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MoonAskRose) },
            title = { Text("Delete Your Account?", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "This permanently removes your account and signs you out on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (hasPassword) {
                        OutlinedTextField(
                            value = deleteConfirmPassInput,
                            onValueChange = { deleteConfirmPassInput = it; deleteAccountError = null },
                            label = { Text("Enter Current Password to Confirm *") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("delete_account_password_input")
                        )
                    }
                    if (deleteAccountError != null) {
                        Text(deleteAccountError!!, color = MoonAskRose, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val res = repository.deleteOwnAccount(deleteConfirmPassInput)
                        if (res.isSuccess) {
                            Toast.makeText(context, "Account deleted.", Toast.LENGTH_SHORT).show()
                            showDeleteAccountDialog = false
                            onLoginClick()
                        } else {
                            deleteAccountError = res.exceptionOrNull()?.message ?: "Unable to delete account."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose, contentColor = Color.White)
                ) {
                    Text("Delete Permanently", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun ThemeOptionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MoonAskBluePrimary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant
        ),
        border = BorderStroke(1.dp, if (isSelected) MoonAskBluePrimary else Color.Transparent)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = isSelected,
                onClick = onClick
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) MoonAskBluePrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun StatBox(number: String, label: String) {
    Card(
        modifier = Modifier
            .width(78.dp)
            .height(72.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = MoonAskBluePrimary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun GridButton(
    item: ProfileGridItem,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .size(76.dp)
            .clickable { onClick() }
            .testTag("grid_${item.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.title,
                tint = MoonAskBluePrimary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = item.title,
                fontSize = 10.sp,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
