package com.example.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import com.example.data.model.UserRole
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Checkbox
import com.example.data.ai.GeminiStoreAssistant
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import com.example.ui.components.DeveloperAnalyticsDashboard
import com.example.ui.components.scaleAndEncodeBitmapToBase64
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperPortalScreen(
    repository: StoreRepository,
    onBackClick: () -> Unit,
    onAppClick: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps by repository.apps.collectAsState()
    val categories by repository.categories.collectAsState()
    val currentUser by repository.currentUser.collectAsState()
    val developerProfiles by repository.developerProfiles.collectAsState()
    val appReleases by repository.appReleases.collectAsState()

    val cloudUploadProgress by repository.apkCloudUploadProgress.collectAsState()

    val isSuperAdminVerified by repository.isSuperAdminSessionVerified.collectAsState()
    val isAdminUser = currentUser?.isAnyAdmin == true && isSuperAdminVerified
    val myApps = apps.filter { repository.canManageApp(it) }
    val activeDeveloperProfile = developerProfiles.find { it.userId == currentUser?.uid || it.id == currentUser?.uid }
    val usedQuotaBytes = remember(myApps, appReleases, currentUser?.uid) {
        repository.getDeveloperStorageUsageBytes(currentUser?.uid ?: "")
    }
    val isUnlimitedQuota = true
    val maxQuotaBytes = Long.MAX_VALUE

    val activeDevicesCount by repository.activeDevicesCount.collectAsState()
    val developerAnalyticsDays by repository.developerAnalyticsDays.collectAsState()
    var selectedDevTab by remember { mutableIntStateOf(0) }
    var selectedStatusFilter by remember { mutableStateOf("ALL") }
    var selectedRangeDays by remember { mutableIntStateOf(30) }
    LaunchedEffect(selectedRangeDays, myApps.size) {
        repository.refreshDeveloperAnalytics(selectedRangeDays)
    }
    val trendPoints = remember(selectedRangeDays, developerAnalyticsDays, activeDevicesCount) {
        repository.getDeveloperAnalytics(selectedRangeDays)
    }

    var showCreateAppDialog by remember { mutableStateOf(false) }
    var showDevProfileDialog by remember { mutableStateOf(false) }
    var isSubmittingApp by remember { mutableStateOf(false) }
    var isReleasingUpdate by remember { mutableStateOf(false) }

    // Developer profile form state
    var devProfileNameInput by remember(activeDeveloperProfile, currentUser) {
        mutableStateOf(activeDeveloperProfile?.developerName ?: currentUser?.displayName ?: "")
    }
    var devOrgNameInput by remember(activeDeveloperProfile) {
        mutableStateOf(activeDeveloperProfile?.organizationName ?: "")
    }
    var devContactEmailInput by remember(activeDeveloperProfile, currentUser) {
        mutableStateOf(activeDeveloperProfile?.contactEmail?.ifBlank { null } ?: currentUser?.email ?: "")
    }
    var devContactPhoneInput by remember(activeDeveloperProfile, currentUser) {
        mutableStateOf(activeDeveloperProfile?.contactPhone?.ifBlank { null } ?: currentUser?.mobileNumber ?: "")
    }
    var devWebsiteInput by remember(activeDeveloperProfile) {
        mutableStateOf(activeDeveloperProfile?.websiteUrl?.ifBlank { null } ?: "https://moonask.store/developer")
    }
    var devPrivacyInput by remember(activeDeveloperProfile) {
        mutableStateOf(activeDeveloperProfile?.privacyPolicyUrl?.ifBlank { null } ?: "https://moonask.store/privacy")
    }
    var devBioInput by remember(activeDeveloperProfile) {
        mutableStateOf(activeDeveloperProfile?.bio ?: "")
    }
    var devProfileError by remember { mutableStateOf<String?>(null) }

    // Form state
    var appName by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(categories.firstOrNull()?.id ?: "tools") }
    var categoryExpanded by remember { mutableStateOf(false) }
    var shortDesc by remember { mutableStateOf("") }
    var fullDesc by remember { mutableStateOf("") }
    var versionName by remember { mutableStateOf("1.0.0") }
    var versionCode by remember { mutableIntStateOf(1) }
    var sizeMb by remember { mutableStateOf("12.5") }
    var whatsNew by remember { mutableStateOf("Initial release on MoonAsk Store.") }

    // App Logo, Developer Name, Official Website, Privacy Policy, Support Email & 4 Screenshots
    var appLogoUrl by remember { mutableStateOf("https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=200") }
    var developerNameInput by remember(activeDeveloperProfile, currentUser) {
        mutableStateOf(activeDeveloperProfile?.developerName?.ifBlank { null } ?: currentUser?.displayName ?: "Independent Creator")
    }
    var websiteUrlInput by remember(activeDeveloperProfile) {
        mutableStateOf(activeDeveloperProfile?.websiteUrl?.ifBlank { null } ?: "https://moonask.store/developer")
    }
    var privacyPolicyUrlInput by remember(activeDeveloperProfile) {
        mutableStateOf(activeDeveloperProfile?.privacyPolicyUrl?.ifBlank { null } ?: "https://moonask.store/privacy")
    }
    var supportEmailInput by remember(activeDeveloperProfile, currentUser) {
        mutableStateOf(activeDeveloperProfile?.contactEmail?.ifBlank { null } ?: currentUser?.email ?: "")
    }
    var screenshot1Url by remember { mutableStateOf("https://images.unsplash.com/photo-1551650975-87deedd944c3?w=600") }
    var screenshot2Url by remember { mutableStateOf("https://images.unsplash.com/photo-1526470608268-f674ce90ebd4?w=600") }
    var screenshot3Url by remember { mutableStateOf("https://images.unsplash.com/photo-1550751827-4bd374c3f58b?w=600") }
    var screenshot4Url by remember { mutableStateOf("https://images.unsplash.com/photo-1517842645767-c639042777db?w=600") }
    var screenshotDraftKey by remember { mutableStateOf("draft_${UUID.randomUUID().toString().take(8)}") }
    var draftAppId by remember { mutableStateOf("app_${UUID.randomUUID().toString().take(8)}") }
    var draftReleaseId by remember { mutableStateOf("rel_${UUID.randomUUID().toString().take(8)}") }
    var draftScreenshotModels by remember { mutableStateOf<Map<Int, com.example.data.model.AppScreenshot>>(emptyMap()) }

    // Secure APK File Picker, Resumable Upload & SHA-256 state
    val uploadController = remember { com.example.data.storage.ResumableUploadController() }
    val uploadSessionState by uploadController.state.collectAsState()
    var selectedApkName by remember { mutableStateOf<String?>(null) }
    var selectedApkUri by remember { mutableStateOf<Uri?>(null) }
    var stagedApkPath by remember { mutableStateOf<String?>(null) }
    var extractedApkLabel by remember { mutableStateOf("") }
    var selectedMinSdk by remember { mutableIntStateOf(0) }
    var selectedTargetSdk by remember { mutableIntStateOf(0) }
    var selectedSigningCertSha256 by remember { mutableStateOf("") }
    var selectedSigningSchemes by remember { mutableStateOf("") }
    var selectedSupportedArchs by remember { mutableStateOf<List<String>>(emptyList()) }
    var isSplitBundleDetected by remember { mutableStateOf(false) }
    var splitBundleWarning by remember { mutableStateOf("") }
    var packageAvailability by remember { mutableStateOf<com.example.data.model.PackageAvailabilityResult?>(null) }
    var activeUploadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var calculatedSha256 by remember { mutableStateOf<String?>(null) }
    var localSavedApkPath by remember { mutableStateOf<String?>(null) }
    var isCalculatingSha256 by remember { mutableStateOf(false) }
    var sha256Progress by remember { mutableStateOf(0f) }
    var sha256ProgressText by remember { mutableStateOf("") }
    var apkValidationError by remember { mutableStateOf<String?>(null) }

    // Admin Special App options
    var isSpecialAppUpload by remember { mutableStateOf(false) }
    val adminSpecialPasscode by repository.adminSpecialPasscode.collectAsState()
    var customPasscodeInput by remember { mutableStateOf("") }

    // AI and Reel Promo state
    val aiAssistant = remember { GeminiStoreAssistant() }
    var isLogoAiAdjusted by remember { mutableStateOf(false) }
    var isOptimizingListing by remember { mutableStateOf(false) }
    var attachPromoReel by remember { mutableStateOf(true) }
    var promoReelTitle by remember { mutableStateOf("") }
    var promoReelVideoUrl by remember { mutableStateOf("https://assets.mixkit.co/videos/preview/mixkit-software-developer-working-on-code-41584-large.mp4") }
    var selectedPromoVideoName by remember { mutableStateOf<String?>(null) }
    var selectedPromoVideoPath by remember { mutableStateOf<String?>(null) }

    val promoVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = getFileNameFromUri(context, uri) ?: "walkthrough_video.mp4"
            selectedPromoVideoName = fileName
            scope.launch(Dispatchers.IO) {
                try {
                    val vDir = File(context.filesDir, "promo_videos").apply { mkdirs() }
                    val vFile = File(vDir, "reel_${System.currentTimeMillis()}_$fileName")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(vFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    val path = vFile.absolutePath
                    withContext(Dispatchers.Main) {
                        selectedPromoVideoPath = path
                        promoReelVideoUrl = path
                        Toast.makeText(context, "Selected video file: $fileName", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Failed to load video: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    var activeScreenshotSlot by remember { mutableIntStateOf(1) }

    // SuperBase / Google Drive Storage Manager
    val superStorageManager = remember { com.example.data.storage.SuperApkStorageManager(context) }
    val driveStatus by com.example.data.storage.GoogleDriveStorageService.connectionStatus.collectAsState()
    var pendingDriveUploadAction by remember { mutableStateOf("NONE") }

    // Re-upload / Update Version Dialog State
    val updateUploadController = remember { com.example.data.storage.ResumableUploadController() }
    val updateUploadSessionState by updateUploadController.state.collectAsState()
    var activeUpdateUploadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var showUpdateVersionDialog by remember { mutableStateOf(false) }
    var selectedAppForUpdate by remember { mutableStateOf<StoreApp?>(null) }
    var selectedUpdateApkUri by remember { mutableStateOf<Uri?>(null) }
    var stagedUpdateApkPath by remember { mutableStateOf<String?>(null) }
    var updateVersionName by remember { mutableStateOf("") }
    var updateVersionCode by remember { mutableIntStateOf(2) }
    var updateWhatsNew by remember { mutableStateOf("") }
    var updateApkName by remember { mutableStateOf<String?>(null) }
    var updateSha256 by remember { mutableStateOf<String?>(null) }
    var updateLocalSavedApkPath by remember { mutableStateOf<String?>(null) }
    var updateCloudApkUrl by remember { mutableStateOf<String?>(null) }
    var updateStoragePath by remember { mutableStateOf("") }
    var updateReleaseId by remember { mutableStateOf("") }
    var updateFileSizeBytes by remember { mutableStateOf(0L) }
    var updateStorageBucket by remember { mutableStateOf(com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET) }
    var updateStorageType by remember { mutableStateOf("LOCAL_VAULT") }
    var updateStorageProvider by remember { mutableStateOf("MoonAsk Cloud Vault") }
    var updateDriveFileId by remember { mutableStateOf("") }
    var updateDriveOwnerEmail by remember { mutableStateOf("") }
    var updatePublishImmediately by remember { mutableStateOf(true) }
    var updateIsChunked by remember { mutableStateOf(false) }
    var updateNumChunks by remember { mutableIntStateOf(0) }
    var updateChunksCol by remember { mutableStateOf("") }
    var updateSigningCertSha256 by remember { mutableStateOf("") }
    var updateMinSdk by remember { mutableIntStateOf(26) }
    var updateTargetSdk by remember { mutableIntStateOf(34) }
    var updateSupportedArchs by remember { mutableStateOf<List<String>>(emptyList()) }
    var updateIsSplitBundle by remember { mutableStateOf(false) }
    var updateSplitWarning by remember { mutableStateOf("") }
    var updateSizeMb by remember { mutableStateOf("15.0") }
    var isUpdatingAppVersion by remember { mutableStateOf(false) }
    var updateApkProgress by remember { mutableStateOf(0f) }
    var updateApkProgressText by remember { mutableStateOf("") }
    var updateApkError by remember { mutableStateOf<String?>(null) }
    var isUpdateApkUploadedToCloud by remember { mutableStateOf(false) }
    var isVerifyingUpdateUrl by remember { mutableStateOf(false) }
    var updateUrlVerifyStatus by remember { mutableStateOf<String?>(null) }

    var pendingLaunchNewAppUpload: (() -> Unit)? = null
    var pendingLaunchUpdateAppUpload: (() -> Unit)? = null
    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val actionToResume = pendingDriveUploadAction
        pendingDriveUploadAction = "NONE"
        scope.launch {
            val authOutcome = com.example.data.storage.GoogleDriveStorageService.handleAuthorizationIntentResult(
                context = context,
                resultCode = result.resultCode,
                data = result.data
            )
            when (authOutcome) {
                is com.example.data.storage.DriveAuthOutcome.Authorized -> {
                    Toast.makeText(
                        context,
                        "Google Drive connected (${authOutcome.ownerEmail.ifBlank { "Account ready" }})!",
                        Toast.LENGTH_SHORT
                    ).show()
                    when (actionToResume) {
                        "NEW_APP" -> pendingLaunchNewAppUpload?.invoke()
                        "UPDATE_VERSION" -> pendingLaunchUpdateAppUpload?.invoke()
                    }
                }
                is com.example.data.storage.DriveAuthOutcome.Failed -> {
                    val msg = authOutcome.message
                    if (actionToResume == "NEW_APP") apkValidationError = msg
                    if (actionToResume == "UPDATE_VERSION") updateApkError = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
                is com.example.data.storage.DriveAuthOutcome.NeedsConsent -> Unit
            }
        }
    }

    fun launchUpdateVersionApkUpload(stagedFileToUse: File?, sourceUri: Uri?, displayName: String) {
        val targetApp = selectedAppForUpdate
        activeUpdateUploadJob?.cancel()
        updateUploadController.reset()
        updateApkError = null
        updateSha256 = null
        isUpdateApkUploadedToCloud = false
        updateApkName = displayName
        isUpdatingAppVersion = true
        updateApkProgress = 0f
        val fileSize = stagedFileToUse?.length()?.takeIf { it > 0L }
            ?: sourceUri?.let { getFileSizeFromUri(context, it).coerceAtLeast(0L) }
            ?: 0L
        updateApkProgressText = if (fileSize > 0) {
            "0% (0.0 MB / ${String.format(java.util.Locale.US, "%.1f", fileSize.toFloat() / (1024f * 1024f))} MB)"
        } else {
            "Staging APK..."
        }

        activeUpdateUploadJob = scope.launch(Dispatchers.IO) {
            try {
                val workFile = if (stagedFileToUse != null && stagedFileToUse.exists() && stagedFileToUse.length() > 0L) {
                    stagedFileToUse
                } else {
                    val uriToRead = sourceUri ?: throw IllegalStateException("No update APK selected.")
                    val input = context.contentResolver.openInputStream(uriToRead)
                        ?: throw IllegalStateException("Could not open selected update APK stream.")
                    val dir = File(context.filesDir, "temp_staging").apply { mkdirs() }
                    val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "update.apk" }
                    val copied = File(dir, "update_${System.currentTimeMillis()}_$safeName")
                    input.use { ins ->
                        FileOutputStream(copied).use { outs -> ins.copyTo(outs) }
                    }
                    copied
                }

                withContext(Dispatchers.Main) {
                    stagedUpdateApkPath = workFile.absolutePath
                }

                val validation = superStorageManager.validateApkArchive(workFile, enforceDeviceMinSdk = false)
                if (!validation.isValid) {
                    workFile.delete()
                    withContext(Dispatchers.Main) {
                        stagedUpdateApkPath = null
                        isUpdatingAppVersion = false
                        updateIsSplitBundle = validation.isSplitApkBundle
                        updateSplitWarning = validation.splitApkWarning
                        updateApkError = validation.reason
                        Toast.makeText(context, validation.reason, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                val resolvedNextCode = if (validation.versionCode > 0) validation.versionCode else updateVersionCode
                val resolvedReleaseId = updateReleaseId.ifBlank { "rel_${targetApp?.id ?: "app"}_v${resolvedNextCode}_${UUID.randomUUID().toString().take(4)}" }
                withContext(Dispatchers.Main) {
                    if (validation.versionCode > 0) updateVersionCode = validation.versionCode
                    if (validation.versionName.isNotBlank()) updateVersionName = validation.versionName
                    updateReleaseId = resolvedReleaseId
                    updateFileSizeBytes = validation.fileSizeBytes
                    updateSigningCertSha256 = validation.signingCertSha256
                    if (validation.minSdkVersion > 0) updateMinSdk = validation.minSdkVersion
                    if (validation.targetSdkVersion > 0) updateTargetSdk = validation.targetSdkVersion
                    updateSupportedArchs = validation.supportedArchitectures
                    updateIsSplitBundle = validation.isSplitApkBundle
                    updateSplitWarning = validation.splitApkWarning
                }

                if (validation.fileSizeBytes <= 1024L) {
                    val errText = "Update APK file is invalid or too small."
                    withContext(Dispatchers.Main) {
                        isUpdatingAppVersion = false
                        updateApkError = errText
                        Toast.makeText(context, errText, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                val devUid = currentUser?.uid?.takeIf { it.isNotBlank() && currentUser?.role != UserRole.GUEST }
                if (devUid.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        updateSha256 = validation.sha256
                        updateLocalSavedApkPath = workFile.absolutePath
                        updateFileSizeBytes = validation.fileSizeBytes
                        updateSizeMb = String.format(java.util.Locale.US, "%.2f", validation.fileSizeBytes.toFloat() / (1024f * 1024f))
                        isUpdateApkUploadedToCloud = false
                        isUpdatingAppVersion = false
                        updateApkError = "APK verified locally, but developer sign-in is required. Sign in with Email/Password, Mobile OTP, or Google and tap Retry Upload."
                    }
                    return@launch
                }

                val targetPackage = targetApp?.packageName?.ifBlank { validation.packageName } ?: validation.packageName.ifBlank { "com.developer.app" }
                val targetAppId = targetApp?.id ?: "app_${targetPackage.replace('.', '_')}"
                val canonicalUpdatePath = com.example.data.storage.SuperApkStorageManager.buildReleaseApkPath(
                    appId = targetAppId,
                    versionCode = resolvedNextCode,
                    fileName = "app.apk"
                )

                val uploadResult = superStorageManager.uploadApkToVault(
                    sourceFile = workFile,
                    appId = targetAppId,
                    versionCode = resolvedNextCode,
                    packageName = targetPackage,
                    developerUid = devUid,
                    releaseId = resolvedReleaseId,
                    uploadController = updateUploadController,
                    precomputedSha256 = validation.sha256
                ) { progress, transferred, total ->
                    val mbDone = String.format(java.util.Locale.US, "%.1f", transferred / (1024f * 1024f))
                    val mbTotal = String.format(java.util.Locale.US, "%.1f", total / (1024f * 1024f))
                    val speedStr = com.example.data.installer.NetworkDataMonitor.formatSpeed(updateUploadController.state.value.speedBytesPerSec)
                    val text = "${(progress * 100).toInt()}% ($mbDone MB / $mbTotal MB)${if (speedStr.isNotBlank()) " • $speedStr" else ""}"
                    scope.launch(Dispatchers.Main) {
                        updateApkProgress = progress
                        updateApkProgressText = text
                    }
                }

                withContext(Dispatchers.Main) {
                    if (uploadResult.requiresDriveAuth && uploadResult.driveConsentIntentSender != null) {
                        updateSha256 = uploadResult.sha256Checksum
                        updateLocalSavedApkPath = uploadResult.localCachedPath
                        updateFileSizeBytes = uploadResult.sizeBytes
                        updateSizeMb = String.format(java.util.Locale.US, "%.2f", uploadResult.sizeMb.coerceAtLeast(0.01f))
                        isUpdatingAppVersion = false
                        updateApkProgressText = "Google Drive permission required"
                        updateApkError = "Approve Google Drive access to upload APK to your Google Account."
                        pendingDriveUploadAction = "UPDATE_VERSION"
                        driveConsentLauncher.launch(
                            IntentSenderRequest.Builder(uploadResult.driveConsentIntentSender).build()
                        )
                        return@withContext
                    }
                    updateApkProgress = 1f
                    updateApkProgressText = if (uploadResult.isUploadedToCloud) {
                        "100% Upload Completed (${String.format(java.util.Locale.US, "%.2f", uploadResult.sizeMb)} MB)"
                    } else {
                        "Upload Failed (${uploadResult.uploadError.ifBlank { "Storage unreachable" }})"
                    }
                    updateSha256 = uploadResult.sha256Checksum
                    updateLocalSavedApkPath = uploadResult.localCachedPath
                    updateCloudApkUrl = uploadResult.publicUrl
                    updateStorageBucket = uploadResult.storageBucket
                    updateStorageType = uploadResult.storageType
                    updateStorageProvider = uploadResult.storageProvider
                    updateDriveFileId = uploadResult.driveFileId
                    updateDriveOwnerEmail = uploadResult.driveOwnerEmail
                    updateIsChunked = uploadResult.isChunked
                    updateNumChunks = uploadResult.numChunks
                    updateChunksCol = uploadResult.chunksCol
                    updateStoragePath = if (uploadResult.isUploadedToCloud) uploadResult.storagePath.ifBlank { canonicalUpdatePath } else ""
                    updateFileSizeBytes = uploadResult.sizeBytes
                    updateSizeMb = String.format(java.util.Locale.US, "%.2f", uploadResult.sizeMb.coerceAtLeast(0.01f))
                    isUpdateApkUploadedToCloud = uploadResult.isUploadedToCloud && (uploadResult.publicUrl.isNotBlank() || uploadResult.storagePath.isNotBlank())
                    updateApkError = if (!isUpdateApkUploadedToCloud) {
                        "APK verified locally, but storage upload failed: ${uploadResult.uploadError.ifBlank { "Check Google Drive / storage connectivity and Retry Upload." }}"
                    } else null
                    isUpdatingAppVersion = false
                    Toast.makeText(
                        context,
                        if (isUpdateApkUploadedToCloud) "Update APK uploaded to ${uploadResult.storageProvider} & verified!"
                        else "Update APK verified locally, but cloud upload failed. Tap Retry Upload.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                withContext(Dispatchers.Main) {
                    isUpdatingAppVersion = false
                    updateApkError = "Upload cancelled. Your selected APK and release notes are preserved."
                }
                throw ce
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isUpdatingAppVersion = false
                    updateApkError = "Failed to process APK: ${e.message}"
                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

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
            appId = selectedAppForUpdate?.id.orEmpty()
        )
        val fileName = getFileNameFromUri(context, uri) ?: "update.apk"
        selectedUpdateApkUri = uri
        stagedUpdateApkPath = null
        launchUpdateVersionApkUpload(stagedFileToUse = null, sourceUri = uri, displayName = fileName)
    }

    // Visual media picker for App Logo (stores PNG locally / Supabase Storage with Base64 fallback)
    val logoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val base64DataUri = scaleAndEncodeBitmapToBase64(context, uri, maxDimension = 512)
                    val iconBytes = try {
                        val b64Payload = base64DataUri.substringAfter("base64,", "")
                        if (b64Payload.isNotBlank()) android.util.Base64.decode(b64Payload, android.util.Base64.DEFAULT) else null
                    } catch (_: Exception) { null }

                    val cloudRes = if (iconBytes != null && iconBytes.isNotEmpty()) {
                        superStorageManager.uploadAppIcon(iconBytes, draftAppId)
                    } else null

                    val resolvedIconUrl = cloudRes?.getOrNull()?.first?.takeIf { it.isNotBlank() } ?: base64DataUri
                    if (resolvedIconUrl.isNotBlank()) {
                        withContext(Dispatchers.Main) {
                            appLogoUrl = resolvedIconUrl
                            isLogoAiAdjusted = true
                            Toast.makeText(
                                context,
                                if (cloudRes?.isSuccess == true) "App Logo saved to MoonAsk Vault!"
                                else "App Logo prepared & secured for sync!",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Failed to decode image file", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Error processing logo: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    var appForLogoEdit by remember { mutableStateOf<StoreApp?>(null) }
    var appToDelete by remember { mutableStateOf<StoreApp?>(null) }
    val editAppLogoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        val target = appForLogoEdit
        if (uri != null && target != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val base64DataUri = scaleAndEncodeBitmapToBase64(context, uri, maxDimension = 512)
                    val iconBytes = try {
                        val b64Payload = base64DataUri.substringAfter("base64,", "")
                        if (b64Payload.isNotBlank()) android.util.Base64.decode(b64Payload, android.util.Base64.DEFAULT) else null
                    } catch (_: Exception) { null }
                    val cloudUrl = if (iconBytes != null && iconBytes.isNotEmpty()) {
                        superStorageManager.uploadAppIcon(iconBytes, target.id).getOrNull()?.first
                    } else null
                    val finalUrl = cloudUrl?.takeIf { it.isNotBlank() } ?: base64DataUri
                    if (finalUrl.isNotBlank()) {
                        repository.updateAppLogo(target.id, finalUrl)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "${target.name} logo updated across all devices!", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Failed to update logo: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // Media picker for 4 screenshots -> stores locally and syncs to Supabase Storage when configured
    val screenshotPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val screensDir = File(context.filesDir, "app_screenshots").apply { mkdirs() }
                    val imageId = "shot_${activeScreenshotSlot}_${UUID.randomUUID().toString().take(6)}"
                    val screenFile = File(screensDir, "$imageId.jpg")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(screenFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    val localPath = screenFile.absolutePath
                    val vaultRes = superStorageManager.uploadAppScreenshot(screenFile, draftAppId, imageId)
                    val vaultPair = vaultRes.getOrNull()
                    val uploadedUrl = vaultPair?.first?.takeIf { it.isNotBlank() } ?: localPath
                    val storagePathForShot = vaultPair?.second ?: ""
                    withContext(Dispatchers.Main) {
                        when (activeScreenshotSlot) {
                            1 -> screenshot1Url = uploadedUrl
                            2 -> screenshot2Url = uploadedUrl
                            3 -> screenshot3Url = uploadedUrl
                            4 -> screenshot4Url = uploadedUrl
                        }
                        draftScreenshotModels = draftScreenshotModels + (
                            activeScreenshotSlot to com.example.data.model.AppScreenshot(
                                id = imageId,
                                appId = draftAppId,
                                storageBucket = if (storagePathForShot.isNotBlank()) com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET else "local",
                                storagePath = storagePathForShot,
                                imageUrl = uploadedUrl,
                                sortOrder = activeScreenshotSlot
                            )
                        )
                        val statusMsg = when {
                            vaultRes.isSuccess -> "Screenshot #$activeScreenshotSlot saved to MoonAsk Vault!"
                            else -> "Screenshot #$activeScreenshotSlot stored locally"
                        }
                        Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Failed to attach screenshot: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    var superBaseBucketKey by remember { mutableStateOf("") }
    var superBaseCdnUrl by remember { mutableStateOf("") }
    var cloudApkDownloadUrl by remember { mutableStateOf("") }
    var superStorageBucket by remember { mutableStateOf(com.example.data.storage.SuperApkStorageManager.DEFAULT_VAULT_BUCKET) }
    var superStoragePath by remember { mutableStateOf("") }
    var superStorageType by remember { mutableStateOf("LOCAL_VAULT") }
    var superStorageProvider by remember { mutableStateOf("MoonAsk Cloud Vault") }
    var superDriveFileId by remember { mutableStateOf("") }
    var superDriveOwnerEmail by remember { mutableStateOf("") }
    var publishDirectToStore by remember { mutableStateOf(true) }
    var superIsChunked by remember { mutableStateOf(false) }
    var superNumChunks by remember { mutableIntStateOf(0) }
    var superChunksCol by remember { mutableStateOf("") }
    var superFileSizeBytes by remember { mutableStateOf(0L) }
    var isApkUploadedToCloud by remember { mutableStateOf(false) }
    var isVerifyingDirectApkUrl by remember { mutableStateOf(false) }
    var directApkUrlVerifyStatus by remember { mutableStateOf<String?>(null) }

    fun launchApkValidationAndUpload(stagedFileToUse: File?, sourceUri: Uri?, displayName: String) {
        activeUploadJob?.cancel()
        uploadController.reset()
        apkValidationError = null
        calculatedSha256 = null
        isApkUploadedToCloud = false
        cloudApkDownloadUrl = ""
        superStoragePath = ""
        selectedApkName = displayName
        isCalculatingSha256 = true
        sha256Progress = 0f
        val initialBytes = stagedFileToUse?.length()?.takeIf { it > 0L }
            ?: sourceUri?.let { getFileSizeFromUri(context, it).coerceAtLeast(0L) }
            ?: 0L
        sha256ProgressText = if (initialBytes > 0L) {
            "0% (0.0 MB / ${String.format(java.util.Locale.US, "%.1f", initialBytes.toFloat() / (1024f * 1024f))} MB)"
        } else {
            "Reading & verifying APK..."
        }

        activeUploadJob = scope.launch(Dispatchers.IO) {
            try {
                val stagingDir = File(context.filesDir, "temp_staging").apply { mkdirs() }
                val workFile = if (stagedFileToUse != null && stagedFileToUse.exists() && stagedFileToUse.length() > 0L) {
                    stagedFileToUse
                } else {
                    val uriToRead = sourceUri ?: throw IllegalStateException("No APK file selected.")
                    val input = context.contentResolver.openInputStream(uriToRead)
                        ?: throw IllegalStateException("Could not open selected APK stream. Please re-select the file.")
                    val safeFileName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "application.apk" }
                    val copiedFile = File(stagingDir, "${System.currentTimeMillis()}_$safeFileName")
                    input.use { inStream ->
                        FileOutputStream(copiedFile).use { outStream ->
                            inStream.copyTo(outStream)
                        }
                    }
                    copiedFile
                }

                withContext(Dispatchers.Main) {
                    stagedApkPath = workFile.absolutePath
                }

                val validation = superStorageManager.validateApkArchive(workFile, enforceDeviceMinSdk = false)
                if (!validation.isValid) {
                    if (validation.errorCategory == com.example.data.storage.ApkValidationError.CORRUPTED_ZIP ||
                        validation.errorCategory == com.example.data.storage.ApkValidationError.NOT_AN_APK_ARCHIVE ||
                        validation.errorCategory == com.example.data.storage.ApkValidationError.MISSING_MANIFEST ||
                        validation.errorCategory == com.example.data.storage.ApkValidationError.UNSIGNED_APK ||
                        validation.errorCategory == com.example.data.storage.ApkValidationError.INVALID_SIGNATURE
                    ) {
                        workFile.delete()
                        withContext(Dispatchers.Main) { stagedApkPath = null }
                    }
                    withContext(Dispatchers.Main) {
                        apkValidationError = validation.reason
                        isCalculatingSha256 = false
                        Toast.makeText(context, validation.reason, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    extractedApkLabel = validation.appLabel
                    if (validation.packageName.isNotBlank() && (packageName.isBlank() || packageName == "com.developer.app")) {
                        packageName = validation.packageName
                    }
                    if (appName.isBlank() && validation.appLabel.isNotBlank()) {
                        appName = validation.appLabel
                    }
                    if (validation.versionName.isNotBlank()) {
                        versionName = validation.versionName
                    }
                    if (validation.versionCode > 0) {
                        versionCode = validation.versionCode
                    }
                    selectedMinSdk = validation.minSdkVersion
                    selectedTargetSdk = validation.targetSdkVersion
                    selectedSigningCertSha256 = validation.signingCertSha256
                    selectedSigningSchemes = validation.signingSchemes.joinToString("+")
                    selectedSupportedArchs = validation.supportedArchitectures
                    isSplitBundleDetected = validation.isSplitApkBundle
                    splitBundleWarning = validation.splitApkWarning
                    superFileSizeBytes = validation.fileSizeBytes
                    sizeMb = String.format(java.util.Locale.US, "%.2f", validation.fileSizeBytes.toFloat() / (1024f * 1024f))
                    val effectivePkg = validation.packageName.ifBlank { packageName }.trim()
                    packageAvailability = if (effectivePkg.isNotBlank()) {
                        repository.checkPackageNameAvailability(effectivePkg, draftAppId)
                    } else null
                }

                if (validation.fileSizeBytes <= 1024L) {
                    val errText = "Selected APK file is invalid or too small."
                    withContext(Dispatchers.Main) {
                        isCalculatingSha256 = false
                        apkValidationError = errText
                        sha256ProgressText = "Invalid APK Size"
                        Toast.makeText(context, errText, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                val devUid = currentUser?.uid?.takeIf { it.isNotBlank() && currentUser?.role != UserRole.GUEST }
                if (devUid.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        calculatedSha256 = validation.sha256
                        localSavedApkPath = workFile.absolutePath
                        superFileSizeBytes = validation.fileSizeBytes
                        sizeMb = String.format(java.util.Locale.US, "%.2f", validation.fileSizeBytes.toFloat() / (1024f * 1024f))
                        isApkUploadedToCloud = false
                        isCalculatingSha256 = false
                        sha256ProgressText = "Developer Sign-In Required for Upload"
                        apkValidationError = "APK verified locally, but developer sign-in is required. Sign in with Email/Password, Mobile OTP, or Google and tap Retry Upload."
                    }
                    return@launch
                }

                val resolvedCode = if (validation.versionCode > 0) validation.versionCode else versionCode
                val canonicalApkPath = com.example.data.storage.SuperApkStorageManager.buildReleaseApkPath(
                    appId = draftAppId,
                    versionCode = resolvedCode,
                    fileName = "app.apk"
                )

                val uploadResult = superStorageManager.uploadApkToVault(
                    sourceFile = workFile,
                    appId = draftAppId,
                    versionCode = resolvedCode,
                    packageName = validation.packageName.ifBlank { packageName.ifBlank { "com.developer.app" } },
                    developerUid = devUid,
                    releaseId = draftReleaseId,
                    uploadController = uploadController,
                    precomputedSha256 = validation.sha256
                ) { progress, transferred, total ->
                    val speedStr = com.example.data.installer.NetworkDataMonitor.formatSpeed(uploadController.state.value.speedBytesPerSec)
                    val text = "${(progress * 100).toInt()}% (${String.format(java.util.Locale.US, "%.1f", transferred / (1024f * 1024f))} MB / ${String.format(java.util.Locale.US, "%.1f", total / (1024f * 1024f))} MB)${if (speedStr.isNotBlank()) " • $speedStr" else ""}"
                    scope.launch(Dispatchers.Main) {
                        sha256Progress = progress
                        sha256ProgressText = text
                    }
                }

                withContext(Dispatchers.Main) {
                    if (uploadResult.requiresDriveAuth && uploadResult.driveConsentIntentSender != null) {
                        calculatedSha256 = uploadResult.sha256Checksum
                        localSavedApkPath = uploadResult.localCachedPath
                        superFileSizeBytes = uploadResult.sizeBytes
                        sizeMb = String.format(java.util.Locale.US, "%.2f", uploadResult.sizeMb.coerceAtLeast(0.01f))
                        isCalculatingSha256 = false
                        sha256ProgressText = "Google Drive permission required"
                        apkValidationError = "Approve Google Drive permission to host this APK in your Google Account."
                        pendingDriveUploadAction = "NEW_APP"
                        driveConsentLauncher.launch(
                            IntentSenderRequest.Builder(uploadResult.driveConsentIntentSender).build()
                        )
                        return@withContext
                    }
                    sha256Progress = 1f
                    calculatedSha256 = uploadResult.sha256Checksum
                    localSavedApkPath = uploadResult.localCachedPath
                    superBaseBucketKey = uploadResult.bucketKey
                    superBaseCdnUrl = uploadResult.cdnMirrorUrl
                    cloudApkDownloadUrl = uploadResult.publicUrl
                    superStorageBucket = uploadResult.storageBucket
                    superStorageType = uploadResult.storageType
                    superStorageProvider = uploadResult.storageProvider
                    superDriveFileId = uploadResult.driveFileId
                    superDriveOwnerEmail = uploadResult.driveOwnerEmail
                    superIsChunked = uploadResult.isChunked
                    superNumChunks = uploadResult.numChunks
                    superChunksCol = uploadResult.chunksCol
                    superFileSizeBytes = uploadResult.sizeBytes
                    sizeMb = String.format(java.util.Locale.US, "%.2f", uploadResult.sizeMb.coerceAtLeast(0.01f))
                    isApkUploadedToCloud = uploadResult.isUploadedToCloud && (uploadResult.publicUrl.isNotBlank() || uploadResult.storagePath.isNotBlank())
                    superStoragePath = if (isApkUploadedToCloud) uploadResult.storagePath.ifBlank { canonicalApkPath } else ""
                    sha256ProgressText = if (isApkUploadedToCloud) {
                        "100% Upload Complete (${String.format(java.util.Locale.US, "%.2f", uploadResult.sizeMb)} MB)"
                    } else {
                        "Upload Failed (${uploadResult.uploadError.ifBlank { "Storage unreachable" }})"
                    }
                    apkValidationError = if (!isApkUploadedToCloud) {
                        "APK verified locally, but storage upload failed: ${uploadResult.uploadError.ifBlank { "Check Google Drive / storage connectivity and Retry Upload." }}"
                    } else null
                    isCalculatingSha256 = false
                    Toast.makeText(
                        context,
                        if (isApkUploadedToCloud) "APK verified & uploaded to ${uploadResult.storageProvider}!"
                        else "APK verified locally, but cloud upload failed. Tap Retry Upload.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                withContext(Dispatchers.Main) {
                    isCalculatingSha256 = false
                    apkValidationError = "Upload cancelled. Your selected APK and form details are preserved."
                }
                throw ce
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    apkValidationError = "Upload error: ${e.message}"
                    isCalculatingSha256 = false
                }
            }
        }
    }

    pendingLaunchNewAppUpload = {
        val existingStage = stagedApkPath?.let { File(it) }?.takeIf { it.exists() }
        if (existingStage != null || selectedApkUri != null) {
            launchApkValidationAndUpload(
                stagedFileToUse = existingStage,
                sourceUri = selectedApkUri,
                displayName = selectedApkName ?: "application.apk"
            )
        }
    }
    pendingLaunchUpdateAppUpload = {
        val existingStage = stagedUpdateApkPath?.let { File(it) }?.takeIf { it.exists() }
        if (existingStage != null || selectedUpdateApkUri != null) {
            launchUpdateVersionApkUpload(
                stagedFileToUse = existingStage,
                sourceUri = selectedUpdateApkUri,
                displayName = updateApkName ?: "update.apk"
            )
        }
    }

    // File picker launcher supporting SAF providers & MIME/content inspection
    val apkPickerLauncher = rememberLauncherForActivityResult(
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
            appId = draftAppId
        )

        val fileName = getFileNameFromUri(context, uri) ?: "application.apk"
        selectedApkUri = uri
        stagedApkPath = null
        launchApkValidationAndUpload(stagedFileToUse = null, sourceUri = uri, displayName = fileName)
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Developer Portal", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBackClick) {
                            Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
                TabRow(
                    selectedTabIndex = selectedDevTab,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MoonAskCyanAccent
                ) {
                    Tab(
                        selected = selectedDevTab == 0,
                        onClick = { selectedDevTab = 0 },
                        text = { Text("Charts & Trends", fontWeight = FontWeight.Bold) },
                        icon = { Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedDevTab == 1,
                        onClick = { selectedDevTab = 1 },
                        text = { Text("Applications (${myApps.size})", fontWeight = FontWeight.Bold) },
                        icon = { Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    // Reset upload form for a clean submission
                    draftAppId = "app_${UUID.randomUUID().toString().take(8)}"
                    draftReleaseId = "rel_${UUID.randomUUID().toString().take(8)}"
                    draftScreenshotModels = emptyMap()
                    uploadController.reset()
                    selectedApkName = null
                    calculatedSha256 = null
                    localSavedApkPath = null
                    apkValidationError = null
                    superStoragePath = ""
                    cloudApkDownloadUrl = ""
                    superBaseBucketKey = ""
                    superDriveFileId = ""
                    superDriveOwnerEmail = ""
                    superStorageProvider = "MoonAsk Cloud Vault"
                    publishDirectToStore = true
                    isApkUploadedToCloud = false
                    selectedSupportedArchs = emptyList()
                    isSplitBundleDetected = false
                    splitBundleWarning = ""
                    packageAvailability = null
                    showCreateAppDialog = true
                },
                containerColor = MoonAskBluePrimary,
                contentColor = Color.White,
                modifier = Modifier.testTag("dev_add_app_fab")
            ) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Submit New App")
            }
        }
    ) { innerPadding ->
        val isAuthorized = currentUser != null && currentUser?.role != UserRole.GUEST && currentUser?.isBlocked != true
        if (!isAuthorized) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp)
                    .testTag("developer_portal_unauthorized"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(MoonAskRose.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Access Denied",
                        tint = MoonAskRose,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Developer Account Required",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Please sign in or create an account to access the Developer Portal, manage apps, and track installs.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = onBackClick,
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Return to Store")
                }
            }
        } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("developer_portal_screen"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (cloudUploadProgress.appId.isNotBlank()) {
                item {
                    val isDone = cloudUploadProgress.isCompleted
                    val hasErr = cloudUploadProgress.errorMessage != null
                    val accentColor = when {
                        hasErr -> MoonAskRose
                        isDone -> MoonAskEmerald
                        else -> MoonAskCyanAccent
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_cloud_upload_progress_card"),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = accentColor.copy(alpha = 0.12f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.5f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${cloudUploadProgress.appName} • ${(cloudUploadProgress.progress * 100).toInt()}%",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = accentColor
                                )
                                if (isDone || hasErr) {
                                    TextButton(
                                        onClick = { repository.clearApkCloudUploadProgress() },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text("Dismiss", fontSize = 11.sp)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { cloudUploadProgress.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = accentColor
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = cloudUploadProgress.statusText,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
            if (selectedDevTab == 0) {
                item {
                    DeveloperAnalyticsDashboard(
                        apps = myApps,
                        trendPoints = trendPoints,
                        selectedRangeDays = selectedRangeDays,
                        onRangeSelected = { selectedRangeDays = it },
                        activeDevicesCount = activeDevicesCount
                    )
                }
            } else {
            // Summary Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(MoonAskCyanAccent.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("💻", fontSize = 18.sp)
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Developer Console",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Publisher: ${currentUser?.displayName ?: "Developer"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        val isSignedInDev = currentUser != null && currentUser?.role != UserRole.GUEST
                        Text(
                            text = "Upload signed APK packages (.apk) with unlimited file size. APKs are validated on device, hashed (SHA-256), stored in MoonAsk Vault ('apps/{appId}/releases/{versionCode}/app.apk') or Supabase Storage, and queued for Super Admin approval.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSignedInDev) MoonAskEmerald.copy(alpha = 0.10f) else MoonAskRose.copy(alpha = 0.10f),
                            modifier = Modifier.fillMaxWidth().testTag("developer_auth_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isSignedInDev) Icons.Default.CloudDone else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = if (isSignedInDev) MoonAskEmerald else MoonAskRose,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isSignedInDev) {
                                        "Developer Upload Session Active (${currentUser?.email?.ifBlank { currentUser?.uid } ?: ""})"
                                    } else {
                                        "Developer session inactive — sign in via Email/Password, Mobile OTP, or Google to upload APKs."
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSignedInDev) MoonAskEmerald else MoonAskRose
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))

                        // Developer Registration & Storage Quota Card
                        val usedMb = usedQuotaBytes.toFloat() / (1024f * 1024f)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (activeDeveloperProfile != null) MoonAskEmerald.copy(alpha = 0.4f) else MoonAskAmber.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("developer_profile_quota_card")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (activeDeveloperProfile != null) {
                                                "Developer: ${activeDeveloperProfile.developerName}"
                                            } else {
                                                "Developer Registration Recommended"
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = if (activeDeveloperProfile != null) MoonAskEmerald else MoonAskAmber
                                        )
                                        Text(
                                            text = if (activeDeveloperProfile != null) {
                                                "${activeDeveloperProfile.contactEmail} • Used: ${String.format(java.util.Locale.US, "%.1f", usedMb)} MB / Unlimited"
                                            } else {
                                                "Register your studio name, support email & privacy policy URL (Unlimited APK size)."
                                            },
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = {
                                            devProfileError = null
                                            showDevProfileDialog = true
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("dev_register_profile_button")
                                    ) {
                                        Text(
                                            text = if (activeDeveloperProfile != null) "Edit Profile" else "Register",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MoonAskEmerald.copy(alpha = 0.14f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Unlimited APK Upload & Cloud Quota Active",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MoonAskEmerald,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = (if (driveStatus.isConnected) MoonAskEmerald else MoonAskCyanAccent).copy(alpha = 0.12f),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                (if (driveStatus.isConnected) MoonAskEmerald else MoonAskCyanAccent).copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("dev_google_drive_status_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Default.UploadFile,
                                        contentDescription = null,
                                        tint = if (driveStatus.isConnected) MoonAskEmerald else MoonAskCyanAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = if (driveStatus.isConnected) {
                                                "Google Account Storage Connected (${driveStatus.ownerEmail.ifBlank { currentUser?.email ?: "Drive Ready" }})"
                                            } else {
                                                "Google Account Storage (Google Drive) + Firestore Sync"
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = if (driveStatus.isConnected) MoonAskEmerald else MoonAskCyanAccent
                                        )
                                        Text(
                                            text = "APKs upload to your Google Drive ('MoonAsk Store APKs') & publish via MoonAsk Firestore for all users",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (!driveStatus.isConnected) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                when (val outcome = com.example.data.storage.GoogleDriveStorageService.authorizeDrive(
                                                    context = context,
                                                    preferredEmail = currentUser?.email.orEmpty()
                                                )) {
                                                    is com.example.data.storage.DriveAuthOutcome.Authorized -> {
                                                        Toast.makeText(
                                                            context,
                                                            "Google Drive connected (${outcome.ownerEmail.ifBlank { "Ready" }})",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                    is com.example.data.storage.DriveAuthOutcome.NeedsConsent -> {
                                                        pendingDriveUploadAction = "NONE"
                                                        driveConsentLauncher.launch(
                                                            IntentSenderRequest.Builder(outcome.intentSender).build()
                                                        )
                                                    }
                                                    is com.example.data.storage.DriveAuthOutcome.Failed -> {
                                                        Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("dev_connect_google_drive_button")
                                    ) {
                                        Text("Connect Drive", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        if (currentUser?.hasFreeUpload == true) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MoonAskEmerald.copy(alpha = 0.15f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskEmerald.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MoonAskEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Free Upload Status: Active (Store publishing fee waived: $0.00)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = MoonAskEmerald
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                val filterOptions = listOf(
                    "ALL" to "All (${myApps.size})",
                    "PENDING" to "Pending (${myApps.count { it.publicationStatus == PublicationStatus.PENDING_REVIEW || it.publicationStatus == PublicationStatus.APPROVED }})",
                    "PUBLISHED" to "Published (${myApps.count { it.publicationStatus == PublicationStatus.PUBLISHED }})",
                    "DRAFT" to "Draft / Changes (${myApps.count { it.publicationStatus == PublicationStatus.DRAFT || it.publicationStatus == PublicationStatus.CHANGES_REQUESTED }})",
                    "REJECTED" to "Rejected / Suspended (${myApps.count { it.publicationStatus == PublicationStatus.REJECTED || it.publicationStatus == PublicationStatus.SUSPENDED }})"
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isAdminUser) "All Applications (${myApps.size}) [Super Admin Mode]" else "My Applications (${myApps.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        filterOptions.forEach { (key, label) ->
                            val selected = selectedStatusFilter == key
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MoonAskBluePrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (selected) MoonAskBluePrimary else Color.Transparent
                                ),
                                modifier = Modifier
                                    .clickable { selectedStatusFilter = key }
                                    .testTag("dev_filter_${key.lowercase()}")
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) MoonAskBluePrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            val filteredMyApps = when (selectedStatusFilter) {
                "PENDING" -> myApps.filter {
                    it.publicationStatus == PublicationStatus.PENDING_REVIEW ||
                        it.publicationStatus == PublicationStatus.APPROVED
                }
                "PUBLISHED" -> myApps.filter { it.publicationStatus == PublicationStatus.PUBLISHED }
                "DRAFT" -> myApps.filter {
                    it.publicationStatus == PublicationStatus.DRAFT ||
                        it.publicationStatus == PublicationStatus.CHANGES_REQUESTED
                }
                "REJECTED" -> myApps.filter {
                    it.publicationStatus == PublicationStatus.REJECTED ||
                        it.publicationStatus == PublicationStatus.SUSPENDED
                }
                else -> myApps
            }

            if (filteredMyApps.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (myApps.isEmpty()) "No applications published yet" else "No apps in this status filter",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (myApps.isEmpty()) {
                                    "Click '+' below to upload your APK & submit for MoonAsk Store Admin review."
                                } else {
                                    "Switch status filter above to view your other applications."
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(filteredMyApps, key = { it.id }) { app ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAppClick(app.id) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                        ) {
                            AsyncImage(
                                model = app.iconUrl,
                                contentDescription = app.name,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = app.name,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                if (app.isUserUploaded) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MoonAskCyanAccent.copy(alpha = 0.2f)
                                    ) {
                                        Text(
                                            text = "APK UPLOAD",
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = MoonAskCyanAccent
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "${app.packageName} • v${app.versionName} • ${app.sizeMb}MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(4.dp))

                            // Status Pill
                            StatusPill(status = app.publicationStatus, rejectionReason = app.rejectionReason)

                            if (repository.canManageApp(app) && (app.publicationStatus == PublicationStatus.DRAFT || app.publicationStatus == PublicationStatus.CHANGES_REQUESTED)) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        val res = repository.submitDraftForReview(app.id)
                                        if (res.isSuccess) {
                                            Toast.makeText(context, "${app.name} submitted for Super Admin review!", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, res.exceptionOrNull()?.message ?: "Submit failed", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("dev_submit_draft_${app.id}")
                                ) {
                                    Icon(imageVector = Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (app.publicationStatus == PublicationStatus.CHANGES_REQUESTED) "Resubmit for Review" else "Submit Draft for Review",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Re-upload / Update Version & Delete Action Buttons (Strictly gated by app ownership)
                            if (repository.canManageApp(app)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            selectedAppForUpdate = app
                                            updateUploadController.reset()
                                            selectedUpdateApkUri = null
                                            stagedUpdateApkPath = null
                                            updateReleaseId = "rel_${app.id}_v${app.versionCode + 1}_${UUID.randomUUID().toString().take(4)}"
                                            updateVersionName = "v${app.versionCode + 1}.0"
                                            updateVersionCode = app.versionCode + 1
                                            updateWhatsNew = "Bug fixes, performance optimizations, and latest feature updates."
                                            updateApkName = null
                                            updateSha256 = null
                                            updateLocalSavedApkPath = null
                                            updateCloudApkUrl = null
                                            updateStoragePath = ""
                                            updateFileSizeBytes = 0L
                                            updateSigningCertSha256 = app.signingCertSha256
                                            updateSizeMb = "${app.sizeMb}"
                                            updateApkError = null
                                            showUpdateVersionDialog = true
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MoonAskCyanAccent,
                                            contentColor = Color.Black
                                        ),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.UploadFile,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Re-upload / New Version",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            appForLogoEdit = app
                                            editAppLogoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(14.dp), tint = MoonAskCyanAccent)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Update Logo", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { onAppClick(app.id) },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Text("View in Store", fontSize = 11.sp)
                                    }
                                    IconButton(
                                        onClick = { appToDelete = app },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete Application", tint = MoonAskRose, modifier = Modifier.size(20.dp))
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
        }
    // Developer Portal Delete App Confirmation Dialog
    if (appToDelete != null) {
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
                                Toast.makeText(context, "${app.name} deleted successfully.", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, res.exceptionOrNull()?.message ?: "Permission denied", Toast.LENGTH_LONG).show()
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

    // Submit New App Dialog with Secure File Picker & SHA-256 Validation
    if (showCreateAppDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showCreateAppDialog = false
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.UploadFile,
                        contentDescription = null,
                        tint = MoonAskBluePrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Submit New APK for Review", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = (if (publishDirectToStore && !isSpecialAppUpload) MoonAskEmerald else MoonAskAmber).copy(alpha = 0.12f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            (if (publishDirectToStore && !isSpecialAppUpload) MoonAskEmerald else MoonAskAmber).copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (publishDirectToStore && !isSpecialAppUpload) {
                                "Your verified APK uploads to your Google Drive ('MoonAsk Store APKs') and publishes via MoonAsk Firestore so every MoonAsk user can discover & install it."
                            } else {
                                "APK metadata & verified package will be saved for Admin Review. Your app goes live in MoonAsk Store once an Admin approves it."
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    // SECURE APK FILE PICKER SECTION
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (apkValidationError != null) MoonAskRose else if (calculatedSha256 != null) MoonAskEmerald else MoonAskBluePrimary.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Security,
                                        contentDescription = null,
                                        tint = if (calculatedSha256 != null) MoonAskEmerald else MoonAskBluePrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "APK Package File *",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                                Button(
                                    onClick = {
                                        // Trigger file picker for .apk files
                                        apkPickerLauncher.launch(arrayOf("*/*"))
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("choose_apk_file_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Choose APK", fontSize = 11.sp)
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            when {
                                isCalculatingSha256 -> {
                                    val isPaused = uploadSessionState.status == com.example.data.storage.ApkUploadStatus.PAUSED
                                    val totalBytes = uploadSessionState.fileSizeBytes.takeIf { it > 0L } ?: superFileSizeBytes
                                    val totalMbText = if (totalBytes > 0L) String.format(java.util.Locale.US, "%.2f MB", totalBytes / (1024f * 1024f)) else "Calculating..."
                                    val statusLabel = when (uploadSessionState.status) {
                                        com.example.data.storage.ApkUploadStatus.PREPARING -> "Preparing APK..."
                                        com.example.data.storage.ApkUploadStatus.VALIDATING -> "Validating APK..."
                                        com.example.data.storage.ApkUploadStatus.PAUSED -> "Upload Paused"
                                        com.example.data.storage.ApkUploadStatus.UPLOADING -> "Uploading APK..."
                                        else -> "Uploading & verifying APK..."
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "File: ${selectedApkName ?: "application.apk"} ($totalMbText)",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (!isPaused) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                        color = MoonAskCyanAccent
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                }
                                                Text(
                                                    text = statusLabel,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isPaused) MoonAskAmber else MoonAskCyanAccent
                                                )
                                            }
                                            Text(
                                                text = sha256ProgressText,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isPaused) MoonAskAmber else MoonAskCyanAccent
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { sha256Progress },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp)),
                                            color = if (isPaused) MoonAskAmber else MoonAskCyanAccent
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    if (isPaused) uploadController.resume() else uploadController.pause()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.testTag("pause_resume_apk_upload_button")
                                            ) {
                                                Text(if (isPaused) "Resume" else "Pause", fontSize = 11.sp)
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    uploadController.cancel()
                                                    activeUploadJob?.cancel()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.testTag("cancel_apk_upload_button")
                                            ) {
                                                Text("Cancel Upload", fontSize = 11.sp, color = MoonAskRose)
                                            }
                                        }
                                    }
                                }
                                apkValidationError != null -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = apkValidationError!!,
                                            color = MoonAskRose,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (stagedApkPath != null || selectedApkUri != null) {
                                            OutlinedButton(
                                                onClick = {
                                                    val existingStage = stagedApkPath?.let { File(it) }?.takeIf { it.exists() }
                                                    launchApkValidationAndUpload(
                                                        stagedFileToUse = existingStage,
                                                        sourceUri = selectedApkUri,
                                                        displayName = selectedApkName ?: "application.apk"
                                                    )
                                                },
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text("Retry Upload", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                                selectedApkName != null && (calculatedSha256 != null || isApkUploadedToCloud) -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = if (isApkUploadedToCloud) Icons.Default.CheckCircle else Icons.Default.Warning,
                                                contentDescription = null,
                                                tint = if (isApkUploadedToCloud) MoonAskEmerald else MoonAskAmber,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = if (isApkUploadedToCloud) {
                                                    "Uploaded to Cloud: $selectedApkName ($sizeMb MB)"
                                                } else {
                                                    "Verified Locally — Cloud Upload Required: $selectedApkName ($sizeMb MB)"
                                                },
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                color = if (isApkUploadedToCloud) MoonAskEmerald else MoonAskAmber
                                            )
                                        }
                                        Text(
                                            text = "Label: ${extractedApkLabel.ifBlank { appName.ifBlank { "—" } }} • Pkg: ${packageName.ifBlank { "—" }}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "Version: v$versionName (Code $versionCode) • Min SDK: ${if (selectedMinSdk > 0) "API $selectedMinSdk" else "—"} • Target: ${if (selectedTargetSdk > 0) "API $selectedTargetSdk" else "—"}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (selectedSupportedArchs.isNotEmpty()) {
                                            Text(
                                                text = "Supported ABIs: ${selectedSupportedArchs.joinToString(", ")}",
                                                fontSize = 10.sp,
                                                color = MoonAskCyanAccent,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Text(
                                            text = if (calculatedSha256 != null) {
                                                "APK SHA-256: ${calculatedSha256!!.take(16)}...${calculatedSha256!!.takeLast(8)}"
                                            } else {
                                                "APK SHA-256: Optional (Admin Fast Upload)"
                                            },
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (selectedSigningCertSha256.isNotBlank() || selectedSigningSchemes.isNotBlank()) {
                                            Text(
                                                text = "Signing (${selectedSigningSchemes.ifBlank { "APK Signer" }}): ${selectedSigningCertSha256.take(20)}...",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                color = MoonAskEmerald
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = (if (isApkUploadedToCloud) MoonAskCyanAccent else MoonAskAmber).copy(alpha = 0.15f),
                                            modifier = Modifier.padding(top = 2.dp)
                                        ) {
                                            Text(
                                                text = if (isApkUploadedToCloud) {
                                                    "Cloud Path ($superStorageBucket): ${superStoragePath.ifBlank { superBaseBucketKey }}"
                                                } else {
                                                    "Not uploaded to Cloud Storage — tap Retry Upload before submitting"
                                                },
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isApkUploadedToCloud) MoonAskCyanAccent else MoonAskAmber,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    Text(
                                        text = "Pick a local '.apk' file to auto-extract package details & SHA-256, OR paste a direct HTTPS APK URL below (Supabase Storage public URL or GitHub Release asset).",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = cloudApkDownloadUrl,
                                onValueChange = {
                                    cloudApkDownloadUrl = it
                                    directApkUrlVerifyStatus = null
                                    if (!it.trim().startsWith("supabase://", ignoreCase = true)) {
                                        isApkUploadedToCloud = false
                                    }
                                },
                                label = { Text("Google Drive / Direct HTTPS APK URL *") },
                                placeholder = { Text("Auto-filled from Drive upload or paste https://...") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dev_direct_apk_url_input")
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val candidate = cloudApkDownloadUrl.trim()
                                        if (candidate.isBlank()) {
                                            apkValidationError = "Enter a Google Drive or HTTPS APK download URL first."
                                            return@OutlinedButton
                                        }
                                        isVerifyingDirectApkUrl = true
                                        apkValidationError = null
                                        directApkUrlVerifyStatus = null
                                        scope.launch {
                                            val normalizedCandidate = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(candidate)
                                            val probeRes = superStorageManager.verifyDirectApkDownloadUrl(
                                                url = normalizedCandidate,
                                                expectedSizeBytes = superFileSizeBytes,
                                                appId = draftAppId
                                            )
                                            isVerifyingDirectApkUrl = false
                                            if (probeRes.isSuccess) {
                                                val reach = probeRes.getOrThrow()
                                                if (reach.contentLength > 0L) {
                                                    superFileSizeBytes = reach.contentLength
                                                    sizeMb = String.format(
                                                        java.util.Locale.US,
                                                        "%.2f",
                                                        reach.contentLength.toFloat() / (1024f * 1024f)
                                                    )
                                                }
                                                val driveId = com.example.data.storage.GoogleDriveStorageService.extractGoogleDriveFileId(normalizedCandidate).orEmpty()
                                                if (driveId.isNotBlank()) {
                                                    cloudApkDownloadUrl = normalizedCandidate
                                                    superDriveFileId = driveId
                                                    superDriveOwnerEmail = superDriveOwnerEmail.ifBlank { currentUser?.email.orEmpty() }
                                                    superStorageType = "GOOGLE_DRIVE"
                                                    superStorageBucket = "google-drive"
                                                    superStorageProvider = "Google Drive Share Link"
                                                    superStoragePath = "drive/$driveId"
                                                } else {
                                                    superStorageType = if (candidate.startsWith("supabase://", ignoreCase = true)) "SUPABASE" else "DIRECT_HTTPS"
                                                    superStorageBucket = if (superStorageType == "SUPABASE") "app-apks" else "direct-https"
                                                    superStorageProvider = if (superStorageType == "SUPABASE") "Supabase Private Storage" else "MoonAsk Direct HTTPS"
                                                }
                                                isApkUploadedToCloud = true
                                                directApkUrlVerifyStatus = "Verified HTTPS APK URL (${reach.httpCode}, $sizeMb MB)"
                                            } else {
                                                isApkUploadedToCloud = false
                                                val err = probeRes.exceptionOrNull()?.message ?: "URL check failed."
                                                apkValidationError = err
                                                directApkUrlVerifyStatus = err
                                            }
                                        }
                                    },
                                    enabled = !isVerifyingDirectApkUrl && cloudApkDownloadUrl.isNotBlank(),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.testTag("dev_verify_apk_url_button")
                                ) {
                                    Text(
                                        text = if (isVerifyingDirectApkUrl) "Checking HTTP..." else "Verify APK URL",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (!directApkUrlVerifyStatus.isNullOrBlank()) {
                                    Text(
                                        text = directApkUrlVerifyStatus!!,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isApkUploadedToCloud) MoonAskEmerald else MoonAskRose,
                                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    // 1. APP LOGO / ICON CARD (GOOGLE PLAY CONSOLE STYLE)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(60.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                                        .border(1.dp, MoonAskBluePrimary.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = appLogoUrl,
                                        contentDescription = "App Logo Preview",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "App Icon / Logo (512x512) *",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "High-resolution icon for MoonAsk Store & Android launcher",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        logoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pick Photo", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }

                                Button(
                                    onClick = {
                                        appLogoUrl = aiAssistant.autoAdjustLogo(appLogoUrl)
                                        isLogoAiAdjusted = true
                                        Toast.makeText(context, "✨ AI auto-adjusted photo to 512x512 Android Icon Standard!", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.weight(1.2f),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("AI Auto-Adjust", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = appLogoUrl,
                                onValueChange = {
                                    appLogoUrl = it
                                    isLogoAiAdjusted = true
                                },
                                label = { Text("Logo Image URL or Local URI") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )

                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MoonAskEmerald.copy(alpha = 0.12f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "AI Auto-Crop formats icon to 512x512 Android standard (subject to review).",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MoonAskEmerald
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Quick Logo Presets:", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "Rocket 🚀" to "https://images.unsplash.com/photo-1517976487502-52504892c90c?w=512",
                                    "Shield 🛡️" to "https://images.unsplash.com/photo-1563986768609-322da13575f3?w=512",
                                    "Notes 📝" to "https://images.unsplash.com/photo-1517842645767-c639042777db?w=512",
                                    "Music 🎵" to "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=512",
                                    "Brain 🧠" to "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=512",
                                    "Game 🎮" to "https://images.unsplash.com/photo-1529699211952-734e80c4d42b?w=512"
                                ).forEach { (label, url) ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (appLogoUrl == url) MoonAskBluePrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, if (appLogoUrl == url) MoonAskBluePrimary else Color.Transparent),
                                        modifier = Modifier.clickable {
                                            appLogoUrl = url
                                            isLogoAiAdjusted = true
                                        }
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = appName,
                        onValueChange = { appName = it },
                        label = { Text("App Name *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = packageName,
                        onValueChange = { nextPkg ->
                            packageName = nextPkg
                            packageAvailability = if (nextPkg.trim().length >= 3) {
                                repository.checkPackageNameAvailability(nextPkg.trim(), draftAppId)
                            } else null
                        },
                        label = { Text("Package Name (e.g. com.my.app) *") },
                        isError = packageAvailability?.isAvailable == false,
                        modifier = Modifier.fillMaxWidth().testTag("dev_package_name_input"),
                        singleLine = true
                    )

                    if (packageAvailability?.isAvailable == false) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskRose.copy(alpha = 0.12f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskRose.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("dev_duplicate_package_warning")
                        ) {
                            Text(
                                text = packageAvailability!!.reason,
                                color = MoonAskRose,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    // 2. DEVELOPER / USER NAME & OFFICIAL WEBSITE
                    OutlinedTextField(
                        value = developerNameInput,
                        onValueChange = { developerNameInput = it },
                        label = { Text("Developer / User Name *") },
                        leadingIcon = { Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = MoonAskBluePrimary, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = websiteUrlInput,
                        onValueChange = { websiteUrlInput = it },
                        label = { Text("Official App Website URL *") },
                        leadingIcon = { Icon(imageVector = Icons.Default.Language, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = privacyPolicyUrlInput,
                        onValueChange = { privacyPolicyUrlInput = it },
                        label = { Text("Privacy Policy URL *") },
                        placeholder = { Text("https://yourdomain.com/privacy") },
                        leadingIcon = { Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = MoonAskBluePrimary, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.fillMaxWidth().testTag("dev_privacy_policy_input"),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = supportEmailInput,
                        onValueChange = { supportEmailInput = it },
                        label = { Text("Developer Support Contact Email *") },
                        placeholder = { Text("support@yourdomain.com") },
                        leadingIcon = { Icon(imageVector = Icons.Default.Info, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.fillMaxWidth().testTag("dev_support_email_input"),
                        singleLine = true
                    )

                    // 3. 4 SCREENSHOT SLOTS (GOOGLE PLAY STORE CONSOLE STYLE)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Image,
                                        contentDescription = null,
                                        tint = MoonAskCyanAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Phone Screenshots (4 Slots) *",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MoonAskCyanAccent.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = "4 of 4 Ready",
                                        color = MoonAskCyanAccent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Preview cards showing what users will see on your MoonAsk Store listing:",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
                            )

                            // 4 Screenshot cards in a horizontal scrollable row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    Triple("Screenshot 1", screenshot1Url) { newUrl: String -> screenshot1Url = newUrl },
                                    Triple("Screenshot 2", screenshot2Url) { newUrl: String -> screenshot2Url = newUrl },
                                    Triple("Screenshot 3", screenshot3Url) { newUrl: String -> screenshot3Url = newUrl },
                                    Triple("Screenshot 4", screenshot4Url) { newUrl: String -> screenshot4Url = newUrl }
                                ).forEachIndexed { index, (label, url, setter) ->
                                    Card(
                                        modifier = Modifier.width(96.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskBluePrimary.copy(alpha = 0.4f))
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(84.dp)
                                                    .height(130.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color.Black)
                                            ) {
                                                AsyncImage(
                                                    model = url,
                                                    contentDescription = label,
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = Color.Black.copy(alpha = 0.7f),
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(4.dp)
                                                ) {
                                                    Text(
                                                        text = "#${index + 1}",
                                                        color = Color.White,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = label,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Button(
                                                onClick = {
                                                    activeScreenshotSlot = index + 1
                                                    screenshotPickerLauncher.launch(
                                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                                    )
                                                },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(24.dp),
                                                contentPadding = PaddingValues(0.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text("Pick Image", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            // Quick Screenshot Theme Presets
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Preset Themes:", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
                                OutlinedButton(
                                    onClick = {
                                        screenshot1Url = "https://images.unsplash.com/photo-1551650975-87deedd944c3?w=600"
                                        screenshot2Url = "https://images.unsplash.com/photo-1526470608268-f674ce90ebd4?w=600"
                                        screenshot3Url = "https://images.unsplash.com/photo-1550751827-4bd374c3f58b?w=600"
                                        screenshot4Url = "https://images.unsplash.com/photo-1517842645767-c639042777db?w=600"
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("Modern Dark", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        screenshot1Url = "https://images.unsplash.com/photo-1544717305-2782549b5136?w=600"
                                        screenshot2Url = "https://images.unsplash.com/photo-1584438784894-089d6a62b8fa?w=600"
                                        screenshot3Url = "https://images.unsplash.com/photo-1461896836934-ffe607ba8211?w=600"
                                        screenshot4Url = "https://images.unsplash.com/photo-1580541832626-2a7131ee809f?w=600"
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("Productivity & Tech", fontSize = 10.sp)
                                }
                            }
                        }
                    }

                    // Category Dropdown
                    ExposedDropdownMenuBox(
                        expanded = categoryExpanded,
                        onExpandedChange = { categoryExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = categories.find { it.id == selectedCategory }?.name ?: "Select Category",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Category") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                        )
                        ExposedDropdownMenu(
                            expanded = categoryExpanded,
                            onDismissRequest = { categoryExpanded = false }
                        ) {
                            categories.forEach { cat ->
                                DropdownMenuItem(
                                    text = { Text(cat.name) },
                                    onClick = {
                                        selectedCategory = cat.id
                                        categoryExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = shortDesc,
                        onValueChange = { shortDesc = it },
                        label = { Text("Short Description *") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )

                    OutlinedTextField(
                        value = fullDesc,
                        onValueChange = { fullDesc = it },
                        label = { Text("Full Description & Features") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )

                    // AI Store Distribution & ASO Optimizer
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("AI Store Distribution", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MoonAskCyanAccent)
                                Text("Auto-optimize title, ASO keywords & store copy", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        isOptimizingListing = true
                                        val result = aiAssistant.optimizeAppListing(appName, shortDesc, selectedCategory)
                                        result.fold(
                                            onSuccess = { opt ->
                                                if (shortDesc.isBlank() || shortDesc.length < 10) {
                                                    shortDesc = opt.optimizedShortDesc
                                                }
                                                if (fullDesc.isBlank() || fullDesc.length < 20) {
                                                    fullDesc = opt.optimizedFullDesc
                                                }
                                                Toast.makeText(
                                                    context,
                                                    "Store listing optimized with Gemini AI (${opt.seoKeywords.take(3).joinToString(", ")})",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            },
                                            onFailure = { err ->
                                                Toast.makeText(
                                                    context,
                                                    "Gemini AI Error: ${err.message ?: "Unable to optimize listing."}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        )
                                        isOptimizingListing = false
                                    }
                                },
                                enabled = !isOptimizingListing,
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                if (isOptimizingListing) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = Color.Black)
                                } else {
                                    Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("AI Optimize", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = versionName,
                            onValueChange = { versionName = it },
                            label = { Text("Version Name") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = sizeMb,
                            onValueChange = { sizeMb = it },
                            label = { Text("Size (MB)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }

                    OutlinedTextField(
                        value = whatsNew,
                        onValueChange = { whatsNew = it },
                        label = { Text("What's New in this release") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    // PROMO REEL VIDEO ATTACHMENT SECTION (Google Play / MoonAsk Reels Feed)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.VideoLibrary,
                                        contentDescription = null,
                                        tint = MoonAskBluePrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Attach Promo Reel Video 🎬",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Reels Feed", fontSize = 10.sp)
                                    Checkbox(
                                        checked = attachPromoReel,
                                        onCheckedChange = { attachPromoReel = it }
                                    )
                                }
                            }

                            if (attachPromoReel) {
                                Text(
                                    text = "This promo video will automatically show in the MoonAsk Reels tab linked to your app for users to play and scroll through.",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(8.dp))

                                // Pick Video File Option (User Request)
                                Button(
                                    onClick = {
                                        promoVideoPickerLauncher.launch(arrayOf("video/*", "application/octet-stream", "*/*"))
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Movie,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (selectedPromoVideoName != null) "Selected: $selectedPromoVideoName" else "Pick Video File (.mp4)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }

                                if (selectedPromoVideoName != null) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MoonAskEmerald.copy(alpha = 0.15f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "✓ Video Ready: $selectedPromoVideoName",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoonAskEmerald
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = promoReelTitle,
                                    onValueChange = { promoReelTitle = it },
                                    label = { Text("Reel Video Title") },
                                    placeholder = { Text("e.g. $appName Walkthrough") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = promoReelVideoUrl,
                                    onValueChange = { promoReelVideoUrl = it },
                                    label = { Text("Video MP4 Cloud URL / Path") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text("Quick Reel Presets:", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        "Tech Code 💻" to "https://assets.mixkit.co/videos/preview/mixkit-software-developer-working-on-code-41584-large.mp4",
                                        "Mobile Phone 📱" to "https://assets.mixkit.co/videos/preview/mixkit-hands-holding-a-smart-phone-in-vertical-position-42517-large.mp4",
                                        "Studio Audio 🎧" to "https://assets.mixkit.co/videos/preview/mixkit-hands-of-a-dj-mixing-music-on-a-sound-console-42777-large.mp4",
                                        "Cyber HUD 🌐" to "https://assets.mixkit.co/videos/preview/mixkit-vertical-animation-of-futuristic-circuits-and-codes-43642-large.mp4"
                                    ).forEach { (label, url) ->
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (promoReelVideoUrl == url) MoonAskBluePrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, if (promoReelVideoUrl == url) MoonAskBluePrimary else Color.Transparent),
                                            modifier = Modifier.clickable { promoReelVideoUrl = url }
                                        ) {
                                            Text(
                                                text = label,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Super Admin Release Type Selector (Strictly restricted to verified uddinsknijam102@gmail.com session)
                    if (isAdminUser) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.4f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Release Type (Super Admin Mode)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MoonAskAmber)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { isSpecialAppUpload = false }
                                ) {
                                    RadioButton(selected = !isSpecialAppUpload, onClick = { isSpecialAppUpload = false })
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Column {
                                        Text("Public Store App", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        Text("Shows in store for all users, free to download and install.", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { isSpecialAppUpload = true }
                                ) {
                                    RadioButton(selected = isSpecialAppUpload, onClick = { isSpecialAppUpload = true })
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Column {
                                        Text("Admin Special App", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MoonAskAmber)
                                        Text("Shows in store with lock badge; requires passcode to access & install.", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (isSpecialAppUpload) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = if (customPasscodeInput.isNotBlank()) customPasscodeInput else adminSpecialPasscode,
                                        onValueChange = { customPasscodeInput = it },
                                        label = { Text("Special Access Passcode") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true
                                    )
                                }
                            }
                        }
                    }
                    if (!isSpecialAppUpload) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                (if (publishDirectToStore) MoonAskEmerald else MoonAskAmber).copy(alpha = 0.45f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Publish live to MoonAsk Store (all users)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (publishDirectToStore) MoonAskEmerald else MoonAskAmber
                                    )
                                    Text(
                                        text = if (publishDirectToStore) {
                                            "Verified APKs go live immediately in MoonAsk Store for all devices."
                                        } else {
                                            "Off — saves to Admin review queue before appearing in public store."
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = publishDirectToStore,
                                    onCheckedChange = { publishDirectToStore = it },
                                    modifier = Modifier.testTag("dev_publish_direct_switch")
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                fun performSubmit(saveAsDraft: Boolean) {
                    if (appName.isBlank() || packageName.isBlank() || shortDesc.isBlank()) {
                        Toast.makeText(context, "Please complete all required fields (*)", Toast.LENGTH_SHORT).show()
                        return
                    }
                    if (!packageName.contains(".") || packageName.length < 5) {
                        Toast.makeText(context, "Enter a valid package name (e.g. com.developer.app)", Toast.LENGTH_SHORT).show()
                        return
                    }
                    val trimmedUrlInput = cloudApkDownloadUrl.trim()
                    val hasDirectRemoteUrl = trimmedUrlInput.startsWith("https://", ignoreCase = true) ||
                        trimmedUrlInput.startsWith("http://", ignoreCase = true) ||
                        trimmedUrlInput.startsWith("supabase://", ignoreCase = true)
                    if (!saveAsDraft && calculatedSha256 == null && !isAdminUser && !hasDirectRemoteUrl) {
                        Toast.makeText(context, "Choose an APK file (Google Drive) or enter a direct HTTPS APK URL.", Toast.LENGTH_LONG).show()
                        return
                    }
                    if (!saveAsDraft && !hasDirectRemoteUrl) {
                        Toast.makeText(
                            context,
                            "Upload the APK to your Google Drive or enter a direct HTTPS APK URL before publishing.",
                            Toast.LENGTH_LONG
                        ).show()
                        return
                    }
                    if (!saveAsDraft && (privacyPolicyUrlInput.isBlank() || !supportEmailInput.contains("@"))) {
                        Toast.makeText(context, "Privacy Policy URL and valid Support Email are required", Toast.LENGTH_LONG).show()
                        return
                    }
                    val pkgCheck = repository.checkPackageNameAvailability(packageName, draftAppId)
                    if (!pkgCheck.isAvailable) {
                        packageAvailability = pkgCheck
                        Toast.makeText(context, pkgCheck.reason, Toast.LENGTH_LONG).show()
                        return
                    }

                    val parsedSize = sizeMb.toFloatOrNull() ?: 12.5f
                    val finalCloudApkUrl = when {
                        cloudApkDownloadUrl.isNotBlank() -> cloudApkDownloadUrl
                        superBaseCdnUrl.isNotBlank() -> superBaseCdnUrl
                        else -> ""
                    }
                    val normalizedFinalUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(finalCloudApkUrl)
                    val resolvedDriveId = superDriveFileId.ifBlank {
                        com.example.data.storage.GoogleDriveStorageService.extractGoogleDriveFileId(normalizedFinalUrl).orEmpty()
                    }
                    val resolvedProvider = when {
                        superStorageProvider.isNotBlank() && superStorageProvider != "MoonAsk Cloud Vault" -> superStorageProvider
                        resolvedDriveId.isNotBlank() -> "Google Drive (${superDriveOwnerEmail.ifBlank { currentUser?.email ?: "Account" }})"
                        normalizedFinalUrl.startsWith("supabase://") -> "Supabase Private Storage"
                        else -> "MoonAsk Direct HTTPS"
                    }
                    val wantsDirectPublish = publishDirectToStore && !isSpecialAppUpload && !saveAsDraft

                    isSubmittingApp = true
                    scope.launch {
                        val submitResult = repository.submitAppVerified(
                            name = appName,
                            packageName = packageName,
                            categoryId = selectedCategory,
                            shortDesc = shortDesc,
                            fullDesc = fullDesc.ifBlank { shortDesc },
                            iconUrl = appLogoUrl.ifBlank { "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=512" },
                            versionName = versionName,
                            versionCode = versionCode,
                            sizeMb = parsedSize,
                            permissions = listOf("INTERNET", "ACCESS_NETWORK_STATE"),
                            whatsNew = whatsNew,
                            apkUrl = normalizedFinalUrl,
                            sha256Checksum = calculatedSha256.orEmpty(),
                            isUserUploaded = true,
                            localApkPath = localSavedApkPath ?: "",
                            isAdminSpecial = isSpecialAppUpload,
                            specialAccessPasscode = if (isSpecialAppUpload) (customPasscodeInput.ifBlank { adminSpecialPasscode }) else "",
                            websiteUrl = websiteUrlInput.ifBlank { "https://moonask.store/developer" },
                            developerName = developerNameInput.ifBlank { currentUser?.displayName ?: "Independent Creator" },
                            screenshots = listOf(screenshot1Url, screenshot2Url, screenshot3Url, screenshot4Url),
                            storageBucketKey = superBaseBucketKey,
                            storageProvider = resolvedProvider,
                            privacyPolicyUrl = privacyPolicyUrlInput.ifBlank { "https://moonask.store/privacy" },
                            supportEmail = supportEmailInput.ifBlank { currentUser?.email ?: "support@moonask.store" },
                            minAndroidVersion = if (selectedMinSdk > 0) "Android SDK $selectedMinSdk" else "Android 8.0 (API 26)",
                            targetAndroidVersion = if (selectedTargetSdk > 0) "Android SDK $selectedTargetSdk" else "Android 14 (API 34)",
                            saveAsDraft = saveAsDraft,
                            storageBucket = superStorageBucket,
                            storagePath = superStoragePath.ifBlank { superBaseBucketKey },
                            fileSizeBytes = superFileSizeBytes,
                            apkFileName = selectedApkName ?: "${packageName}-v${versionName}.apk",
                            signingCertSha256 = selectedSigningCertSha256,
                            signingSchemes = selectedSigningSchemes,
                            explicitAppId = draftAppId,
                            explicitReleaseId = draftReleaseId,
                            minSdk = if (selectedMinSdk > 0) selectedMinSdk else 26,
                            targetSdk = if (selectedTargetSdk > 0) selectedTargetSdk else 34,
                            screenshotModels = draftScreenshotModels.toSortedMap().values.toList(),
                            localApkUri = selectedApkUri?.toString().orEmpty(),
                            supportedArchitectures = selectedSupportedArchs,
                            isSplitApkBundle = isSplitBundleDetected,
                            splitApkWarning = splitBundleWarning,
                            storageType = superStorageType,
                            isChunked = superIsChunked,
                            numChunks = superNumChunks,
                            chunksCol = superChunksCol,
                            driveFileId = resolvedDriveId,
                            driveOwnerEmail = superDriveOwnerEmail,
                            publishImmediately = wantsDirectPublish
                        )
                        isSubmittingApp = false
                        if (submitResult.isFailure) {
                            val errMsg = submitResult.exceptionOrNull()?.localizedMessage ?: "Submission failed."
                            apkValidationError = errMsg
                            Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        val submittedApp = submitResult.getOrThrow()

                        if (attachPromoReel) {
                            val effectiveVideo = selectedPromoVideoPath ?: promoReelVideoUrl.ifBlank { "https://assets.mixkit.co/videos/preview/mixkit-software-developer-working-on-code-41584-large.mp4" }
                            repository.addReel(
                                title = promoReelTitle.ifBlank { "$appName Official Walkthrough & Demo" },
                                videoUrl = effectiveVideo,
                                description = "$appName showcase on MoonAsk Store! Download now.",
                                linkedAppId = submittedApp.id,
                                linkedAppName = submittedApp.name,
                                creatorName = developerNameInput.ifBlank { currentUser?.displayName ?: "MoonAsk Creator" },
                                thumbnailUrl = submittedApp.iconUrl
                            )
                        }

                        focusManager.clearFocus()
                        showCreateAppDialog = false
                        Toast.makeText(
                            context,
                            when {
                                saveAsDraft -> "Saved '${submittedApp.name}' as Draft! You can submit anytime."
                                submittedApp.publicationStatus == PublicationStatus.PUBLISHED -> "'${submittedApp.name}' is live on MoonAsk Store for all users!"
                                else -> "Submitted '${submittedApp.name}' for Super Admin Review!"
                            },
                            Toast.LENGTH_LONG
                        ).show()
                        appName = ""
                        packageName = ""
                        shortDesc = ""
                        fullDesc = ""
                        selectedApkName = null
                        selectedApkUri = null
                        stagedApkPath?.let { path -> try { File(path).delete() } catch (_: Exception) {} }
                        stagedApkPath = null
                        extractedApkLabel = ""
                        selectedMinSdk = 0
                        selectedTargetSdk = 0
                        selectedSigningCertSha256 = ""
                        selectedSigningSchemes = ""
                        selectedSupportedArchs = emptyList()
                        isSplitBundleDetected = false
                        splitBundleWarning = ""
                        packageAvailability = null
                        calculatedSha256 = null
                        localSavedApkPath = null
                        superBaseBucketKey = ""
                        superStoragePath = ""
                        superStorageType = "LOCAL_VAULT"
                        superStorageProvider = "MoonAsk Cloud Vault"
                        superDriveFileId = ""
                        superDriveOwnerEmail = ""
                        superIsChunked = false
                        superNumChunks = 0
                        superChunksCol = ""
                        superFileSizeBytes = 0L
                        isSpecialAppUpload = false
                        customPasscodeInput = ""
                        promoReelTitle = ""
                        selectedPromoVideoName = null
                        selectedPromoVideoPath = null
                        draftScreenshotModels = emptyMap()
                        draftAppId = "app_${UUID.randomUUID().toString().take(8)}"
                        draftReleaseId = "rel_${UUID.randomUUID().toString().take(8)}"
                        uploadController.reset()
                        screenshotDraftKey = "draft_${UUID.randomUUID().toString().take(8)}"
                    }
                }

                val canShowLivePublishLabel = publishDirectToStore &&
                    !isSpecialAppUpload &&
                    calculatedSha256?.length == 64 &&
                    cloudApkDownloadUrl.startsWith("https://", ignoreCase = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { performSubmit(saveAsDraft = true) },
                        enabled = !isSubmittingApp && !isCalculatingSha256,
                        modifier = Modifier.testTag("dev_save_draft_button")
                    ) {
                        Text(if (isSubmittingApp) "Saving..." else "Save Draft", fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { performSubmit(saveAsDraft = false) },
                        enabled = !isSubmittingApp && !isCalculatingSha256,
                        modifier = Modifier.testTag("dev_submit_app_button")
                    ) {
                        Text(
                            text = when {
                                isSubmittingApp -> "Publishing..."
                                canShowLivePublishLabel -> "Publish Live"
                                else -> "Submit for Review"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showCreateAppDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Developer Registration & Profile Dialog
    if (showDevProfileDialog) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showDevProfileDialog = false
            },
            title = { Text("Developer Account Profile", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Define your publisher identity, support contact details, and privacy policy URL for MoonAsk Store listings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = devProfileNameInput,
                        onValueChange = { devProfileNameInput = it; devProfileError = null },
                        label = { Text("Developer / Studio Name *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("dev_profile_name_input")
                    )
                    OutlinedTextField(
                        value = devOrgNameInput,
                        onValueChange = { devOrgNameInput = it },
                        label = { Text("Organization / Legal Entity (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = devContactEmailInput,
                        onValueChange = { devContactEmailInput = it; devProfileError = null },
                        label = { Text("Support Contact Email *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("dev_profile_email_input")
                    )
                    OutlinedTextField(
                        value = devContactPhoneInput,
                        onValueChange = { devContactPhoneInput = it },
                        label = { Text("Support Phone (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = devWebsiteInput,
                        onValueChange = { devWebsiteInput = it },
                        label = { Text("Developer Website URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = devPrivacyInput,
                        onValueChange = { devPrivacyInput = it },
                        label = { Text("Privacy Policy URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = devBioInput,
                        onValueChange = { devBioInput = it },
                        label = { Text("Developer Bio") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (devProfileError != null) {
                        Text(text = devProfileError!!, color = MoonAskRose, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        val res = repository.registerOrUpdateDeveloperProfile(
                            developerName = devProfileNameInput,
                            organizationName = devOrgNameInput,
                            contactEmail = devContactEmailInput,
                            contactPhone = devContactPhoneInput,
                            websiteUrl = devWebsiteInput,
                            privacyPolicyUrl = devPrivacyInput,
                            bio = devBioInput
                        )
                        if (res.isSuccess) {
                            showDevProfileDialog = false
                            Toast.makeText(context, "Developer profile saved!", Toast.LENGTH_SHORT).show()
                        } else {
                            devProfileError = res.exceptionOrNull()?.message ?: "Failed to save developer profile"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary),
                    modifier = Modifier.testTag("dev_profile_save_button")
                ) {
                    Text("Save Profile", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showDevProfileDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Re-upload / Update Version Dialog
    if (showUpdateVersionDialog && selectedAppForUpdate != null) {
        val targetApp = selectedAppForUpdate!!
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showUpdateVersionDialog = false
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = MoonAskCyanAccent,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Update App Version",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // App Info Card
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                            ) {
                                AsyncImage(
                                    model = targetApp.iconUrl,
                                    contentDescription = targetApp.name,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(targetApp.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(targetApp.packageName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Current: v${targetApp.versionName} (Build: ${targetApp.versionCode})", fontSize = 11.sp, color = MoonAskCyanAccent)
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskCyanAccent.copy(alpha = 0.1f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.3f))
                    ) {
                        Text(
                            text = "💡 Re-uploading with a new version code automatically prompts all users who installed the app with an UPDATE button. Other users will see the INSTALL button.",
                            fontSize = 11.sp,
                            modifier = Modifier.padding(10.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Pick New APK Button
                    Button(
                        onClick = {
                            updateApkPickerLauncher.launch(
                                arrayOf(
                                    "application/vnd.android.package-archive",
                                    "application/octet-stream",
                                    "*/*"
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (updateSha256 != null) MoonAskEmerald else MoonAskCyanAccent,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = if (updateSha256 != null) Icons.Default.CheckCircle else Icons.Default.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (updateApkName != null) "Selected: $updateApkName" else "Pick New APK File (.apk)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }

                    if (isUpdatingAppVersion) {
                        val isPaused = updateUploadSessionState.status == com.example.data.storage.ApkUploadStatus.PAUSED
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${if (isPaused) "Paused" else "Uploading APK"} (${updateApkName ?: "update.apk"}): $updateApkProgressText",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isPaused) MoonAskAmber else MoonAskCyanAccent
                            )
                            LinearProgressIndicator(
                                progress = { updateApkProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = if (isPaused) MoonAskAmber else MoonAskCyanAccent
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (isPaused) updateUploadController.resume() else updateUploadController.pause()
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(if (isPaused) "Resume" else "Pause", fontSize = 11.sp)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        updateUploadController.cancel()
                                        activeUpdateUploadJob?.cancel()
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Cancel", fontSize = 11.sp, color = MoonAskRose)
                                }
                            }
                        }
                    }

                    if (updateSha256 != null) {
                        val cloudReady = isUpdateApkUploadedToCloud && !updateCloudApkUrl.isNullOrBlank()
                        val accentColor = if (cloudReady) MoonAskEmerald else MoonAskAmber
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = accentColor.copy(alpha = 0.12f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (cloudReady) Icons.Default.CheckCircle else Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (cloudReady) "APK Verified & Uploaded ($updateSizeMb MB)" else "Verified Locally — Cloud Upload Failed ($updateSizeMb MB)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = accentColor
                                    )
                                }
                                Text("SHA-256: ${updateSha256?.take(20)}...", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (updateSupportedArchs.isNotEmpty()) {
                                    Text("ABIs: ${updateSupportedArchs.joinToString(", ")} • Min SDK: API $updateMinSdk", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (cloudReady && updateStoragePath.isNotBlank()) {
                                    Text("Vault Path: $updateStoragePath", fontSize = 10.sp, color = MoonAskCyanAccent)
                                }
                            }
                        }
                    }

                    if (updateApkError != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(updateApkError!!, color = MoonAskRose, fontSize = 11.sp)
                            if (stagedUpdateApkPath != null || selectedUpdateApkUri != null) {
                                OutlinedButton(
                                    onClick = {
                                        val existingStage = stagedUpdateApkPath?.let { File(it) }?.takeIf { it.exists() }
                                        launchUpdateVersionApkUpload(
                                            stagedFileToUse = existingStage,
                                            sourceUri = selectedUpdateApkUri,
                                            displayName = updateApkName ?: "update.apk"
                                        )
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Retry Upload", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = updateCloudApkUrl ?: "",
                        onValueChange = {
                            updateCloudApkUrl = it
                            updateUrlVerifyStatus = null
                            if (!it.trim().startsWith("supabase://", ignoreCase = true)) {
                                isUpdateApkUploadedToCloud = false
                            }
                        },
                        label = { Text("Google Drive / Direct HTTPS APK URL *") },
                        placeholder = { Text("Auto-filled from Drive upload or paste https://...") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_update_direct_apk_url_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                val candidate = (updateCloudApkUrl ?: "").trim()
                                if (candidate.isBlank()) {
                                    updateApkError = "Enter a Google Drive or HTTPS APK download URL first."
                                    return@OutlinedButton
                                }
                                isVerifyingUpdateUrl = true
                                updateApkError = null
                                updateUrlVerifyStatus = null
                                scope.launch {
                                    val normalizedCandidate = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(candidate)
                                    val probeRes = superStorageManager.verifyDirectApkDownloadUrl(
                                        url = normalizedCandidate,
                                        expectedSizeBytes = updateFileSizeBytes,
                                        appId = targetApp.id
                                    )
                                    isVerifyingUpdateUrl = false
                                    if (probeRes.isSuccess) {
                                        val reach = probeRes.getOrThrow()
                                        if (reach.contentLength > 0L) {
                                            updateFileSizeBytes = reach.contentLength
                                            updateSizeMb = String.format(
                                                java.util.Locale.US,
                                                "%.2f",
                                                reach.contentLength.toFloat() / (1024f * 1024f)
                                            )
                                        }
                                        val driveId = com.example.data.storage.GoogleDriveStorageService.extractGoogleDriveFileId(normalizedCandidate).orEmpty()
                                        if (driveId.isNotBlank()) {
                                            updateCloudApkUrl = normalizedCandidate
                                            updateDriveFileId = driveId
                                            updateDriveOwnerEmail = updateDriveOwnerEmail.ifBlank { currentUser?.email.orEmpty() }
                                            updateStorageType = "GOOGLE_DRIVE"
                                            updateStorageBucket = "google-drive"
                                            updateStorageProvider = "Google Drive Share Link"
                                            updateStoragePath = "drive/$driveId"
                                        } else {
                                            updateStorageType = if (candidate.startsWith("supabase://", ignoreCase = true)) "SUPABASE" else "DIRECT_HTTPS"
                                            updateStorageBucket = if (updateStorageType == "SUPABASE") "app-apks" else "direct-https"
                                            updateStorageProvider = if (updateStorageType == "SUPABASE") "Supabase Private Storage" else "MoonAsk Direct HTTPS"
                                        }
                                        isUpdateApkUploadedToCloud = true
                                        updateUrlVerifyStatus = "Verified (${reach.httpCode}, $updateSizeMb MB)"
                                    } else {
                                        isUpdateApkUploadedToCloud = false
                                        val err = probeRes.exceptionOrNull()?.message ?: "URL check failed."
                                        updateApkError = err
                                        updateUrlVerifyStatus = err
                                    }
                                }
                            },
                            enabled = !isVerifyingUpdateUrl && !(updateCloudApkUrl.isNullOrBlank()),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("dev_update_verify_apk_url_button")
                        ) {
                            Text(
                                text = if (isVerifyingUpdateUrl) "Checking HTTP..." else "Verify APK URL",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!updateUrlVerifyStatus.isNullOrBlank()) {
                            Text(
                                text = updateUrlVerifyStatus!!,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isUpdateApkUploadedToCloud) MoonAskEmerald else MoonAskRose,
                                modifier = Modifier.weight(1f).padding(start = 8.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = updateVersionName,
                        onValueChange = { updateVersionName = it },
                        label = { Text("New Version Name (e.g. 2.0.1) *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = if (updateVersionCode > 0) updateVersionCode.toString() else "",
                        onValueChange = { v ->
                            val parsed = v.filter { it.isDigit() }.toIntOrNull() ?: 0
                            updateVersionCode = parsed
                        },
                        label = { Text("New Version Code (Must be > ${targetApp.versionCode}) *") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = updateWhatsNew,
                        onValueChange = { updateWhatsNew = it },
                        label = { Text("What's New in this update") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    if (!targetApp.isAdminSpecial) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = (if (updatePublishImmediately) MoonAskEmerald else MoonAskAmber).copy(alpha = 0.1f),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                (if (updatePublishImmediately) MoonAskEmerald else MoonAskAmber).copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Publish update live to all users",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = if (updatePublishImmediately) MoonAskEmerald else MoonAskAmber
                                    )
                                    Text(
                                        text = "Users across MoonAsk Store receive the new APK immediately.",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = updatePublishImmediately,
                                    onCheckedChange = { updatePublishImmediately = it },
                                    modifier = Modifier.testTag("dev_update_publish_direct_switch")
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (updateVersionName.isBlank()) {
                            Toast.makeText(context, "Please enter new version name", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val trimmedUpdateUrl = (updateCloudApkUrl ?: "").trim()
                        val hasRemoteUpdateUrl = trimmedUpdateUrl.startsWith("https://", ignoreCase = true) ||
                            trimmedUpdateUrl.startsWith("http://", ignoreCase = true) ||
                            trimmedUpdateUrl.startsWith("supabase://", ignoreCase = true)
                        if (!hasRemoteUpdateUrl) {
                            Toast.makeText(
                                context,
                                "Upload the APK to Google Drive or enter a direct HTTPS APK URL before releasing.",
                                Toast.LENGTH_LONG
                            ).show()
                            return@Button
                        }
                        if (updateVersionCode <= targetApp.resolvedPublishedVersionCode) {
                            Toast.makeText(
                                context,
                                "New Version Code ($updateVersionCode) must be higher than current (${targetApp.resolvedPublishedVersionCode}) before releasing.",
                                Toast.LENGTH_LONG
                            ).show()
                            return@Button
                        }
                        val parsedSize = updateSizeMb.toFloatOrNull() ?: targetApp.sizeMb
                        val finalApkUrl = com.example.data.storage.GoogleDriveStorageService.normalizeDriveDownloadUrl(trimmedUpdateUrl)
                        val resolvedDriveId = updateDriveFileId.ifBlank {
                            com.example.data.storage.GoogleDriveStorageService.extractGoogleDriveFileId(finalApkUrl).orEmpty()
                        }

                        isReleasingUpdate = true
                        scope.launch {
                            val res = repository.updateAppVersionVerified(
                                appId = targetApp.id,
                                newVersionName = updateVersionName,
                                newVersionCode = updateVersionCode,
                                whatsNew = updateWhatsNew.ifBlank { "New version update available." },
                                apkUrl = finalApkUrl,
                                sizeMb = parsedSize,
                                sha256Checksum = updateSha256 ?: targetApp.sha256Checksum,
                                localApkPath = updateLocalSavedApkPath ?: "",
                                localApkUri = selectedUpdateApkUri?.toString().orEmpty(),
                                storagePath = updateStoragePath,
                                fileSizeBytes = updateFileSizeBytes,
                                apkFileName = updateApkName ?: targetApp.apkFileName,
                                signingCertSha256 = updateSigningCertSha256,
                                minSdk = updateMinSdk,
                                targetSdk = updateTargetSdk,
                                explicitReleaseId = updateReleaseId,
                                supportedArchitectures = updateSupportedArchs,
                                isSplitApkBundle = updateIsSplitBundle,
                                splitApkWarning = updateSplitWarning,
                                storageType = updateStorageType,
                                isChunked = updateIsChunked,
                                numChunks = updateNumChunks,
                                chunksCol = updateChunksCol,
                                storageBucket = updateStorageBucket,
                                storageProvider = updateStorageProvider,
                                driveFileId = resolvedDriveId,
                                driveOwnerEmail = updateDriveOwnerEmail,
                                publishImmediately = updatePublishImmediately && !targetApp.isAdminSpecial
                            )
                            isReleasingUpdate = false
                            focusManager.clearFocus()
                            if (res.isSuccess) {
                                val updatedApp = res.getOrThrow()
                                stagedUpdateApkPath?.let { p -> try { File(p).delete() } catch (_: Exception) {} }
                                stagedUpdateApkPath = null
                                selectedUpdateApkUri = null
                                updateUploadController.reset()
                                showUpdateVersionDialog = false
                                Toast.makeText(
                                    context,
                                    if (updatedApp.publicationStatus == PublicationStatus.PUBLISHED) {
                                        "${targetApp.name} v$updateVersionName published live to MoonAsk Store!"
                                    } else {
                                        "${targetApp.name} v$updateVersionName release submitted for Admin review!"
                                    },
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                val err = res.exceptionOrNull()?.message ?: "Release update failed."
                                updateApkError = err
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = !isUpdatingAppVersion && !isReleasingUpdate,
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                ) {
                    Text(if (isReleasingUpdate) "Saving Release..." else "Release Update Version", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        focusManager.clearFocus()
                        showUpdateVersionDialog = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
}

private fun getFileNameFromUri(context: Context, uri: Uri): String? {
    var fileName: String? = null
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index != -1) {
                    fileName = it.getString(index)
                }
            }
        }
    }
    if (fileName == null) {
        fileName = uri.path?.substringAfterLast('/')
    }
    return fileName
}

private fun getFileSizeFromUri(context: Context, uri: Uri): Long {
    var size: Long = -1L
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.SIZE)
                if (index != -1) {
                    size = it.getLong(index)
                }
            }
        }
    }
    return size
}

@Composable
fun StatusPill(status: PublicationStatus, rejectionReason: String = "") {
    val (text, color, icon) = when (status) {
        PublicationStatus.PUBLISHED -> Triple("Published", MoonAskEmerald, Icons.Default.CheckCircle)
        PublicationStatus.PENDING_REVIEW -> Triple("Pending Review", MoonAskAmber, Icons.Default.Info)
        PublicationStatus.CHANGES_REQUESTED -> Triple("Changes Requested", MoonAskAmber, Icons.Default.Warning)
        PublicationStatus.REJECTED -> Triple("Rejected", MoonAskRose, Icons.Default.Warning)
        PublicationStatus.DRAFT -> Triple("Draft", Color.Gray, Icons.Default.Info)
        PublicationStatus.APPROVED -> Triple("Approved", MoonAskCyanAccent, Icons.Default.CheckCircle)
        PublicationStatus.SUSPENDED -> Triple("Suspended", MoonAskRose, Icons.Default.Warning)
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.15f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = text,
                color = color,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            if (rejectionReason.isNotBlank()) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "($rejectionReason)",
                    color = color,
                    fontSize = 9.sp
                )
            }
        }
    }
}

