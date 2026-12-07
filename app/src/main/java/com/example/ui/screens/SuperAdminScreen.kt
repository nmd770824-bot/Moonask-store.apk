package com.example.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.PublicationStatus
import com.example.data.model.StoreApp
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.repository.StoreRepository
import com.example.ui.components.aiFixAgentSection
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperAdminScreen(
    repository: StoreRepository,
    authorizedAdmin: com.example.data.auth.AdminAuthState.Authorized? = null,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val currentUser by repository.currentUser.collectAsState()
    val apps by repository.apps.collectAsState()
    val reports by repository.reports.collectAsState()
    val registeredUsers by repository.registeredUsers.collectAsState()
    val developerProfiles by repository.developerProfiles.collectAsState()
    val adminActions by repository.adminActions.collectAsState()
    val currentSpecialPasscode by repository.adminSpecialPasscode.collectAsState()
    val storeSelfUpdate by repository.storeSelfUpdate.collectAsState()
    val adminProductionConfig by repository.adminProductionConfig.collectAsState()
    val storeReleaseHistory by repository.storeReleaseHistory.collectAsState()
    val storeUpdateStats by repository.storeUpdateStats.collectAsState()
    val appReleases by repository.appReleases.collectAsState()
    val adminRecords by repository.adminRecords.collectAsState()
    val reviewsMap by repository.reviews.collectAsState()
    val downloadHistory by repository.downloadHistory.collectAsState()
    val isSuperAdminSessionVerified by repository.isSuperAdminSessionVerified.collectAsState()
    val isAdminSessionActive = isSuperAdminSessionVerified || authorizedAdmin != null
    val connectedAdmins by repository.connectedAdmins.collectAsState()
    val latestAdminSyncEvent by repository.latestAdminSyncEvent.collectAsState()
    val activeAdminEmail = authorizedAdmin?.record?.email?.ifBlank { null }
        ?: currentUser?.email?.ifBlank { null }
        ?: StoreRepository.SUPER_ADMIN_EMAIL

    val scope = rememberCoroutineScope()

    var allAppsQuery by remember { mutableStateOf("") }
    var allAppsStatusFilter by remember { mutableStateOf("ALL") }
    var usersQuery by remember { mutableStateOf("") }
    var usersRoleFilter by remember { mutableStateOf("ALL") }
    var reviewsQuery by remember { mutableStateOf("") }

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        "Pending Review",
        "All Apps",
        "User Accounts",
        "Developers",
        "Admin Special Apps",
        "Store Self Update",
        "AI Agent",
        "Reports & Reviews",
        "Audit Log",
        "Admins & RBAC"
    )

    val minRequiredCode = maxOf(
        repository.getMinRequiredNextVersionCode(),
        storeSelfUpdate.currentVersionCode,
        if (storeSelfUpdate.status.equals("published", ignoreCase = true)) storeSelfUpdate.latestVersionCode else 0,
        if (adminProductionConfig?.status.equals("published", ignoreCase = true)) adminProductionConfig?.latestVersionCode ?: 0 else 0
    )

    // Admin Self-Update publishing state (strictly strictly increasing versionCode)
    var updateVersionName by remember { mutableStateOf("") }
    var updateVersionCodeText by remember(minRequiredCode) {
        mutableStateOf((minRequiredCode + 1).toString())
    }
    var updateApkUrl by remember { mutableStateOf("") }
    var updateReleaseNotes by remember { mutableStateOf("") }
    var updateIsMandatory by remember { mutableStateOf(false) }

    // MoonAsk Store APK File Selection & Verified Storage Upload State
    val storeUploadController = remember { com.example.data.storage.ResumableUploadController() }
    val storeUploadState by storeUploadController.state.collectAsState()
    var activeStoreUploadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var selectedStoreApkUri by remember { mutableStateOf<Uri?>(null) }
    var stagedStoreApkPath by remember { mutableStateOf<String?>(null) }
    var selectedStoreApkName by remember { mutableStateOf("") }
    var selectedStoreApkSizeBytes by remember { mutableLongStateOf(0L) }
    var selectedStoreApkSizeMb by remember { mutableStateOf(0f) }
    var selectedStoreApkSha by remember { mutableStateOf("") }
    var selectedStoreApkCertSha by remember { mutableStateOf("") }
    var storeApkStoragePath by remember { mutableStateOf("") }
    var localStoreApkPath by remember { mutableStateOf("") }
    var isUploadingStoreApk by remember { mutableStateOf(false) }
    var isPublishingStoreRelease by remember { mutableStateOf(false) }
    var storeApkUploadProgress by remember { mutableFloatStateOf(0f) }
    var storeApkUploadText by remember { mutableStateOf("") }
    var storeApkError by remember { mutableStateOf<String?>(null) }
    var isStoreApkUploadedToCloud by remember { mutableStateOf(false) }
    var isVerifyingStoreUpdateUrl by remember { mutableStateOf(false) }
    var storeUpdateUrlStatus by remember { mutableStateOf<String?>(null) }
    var selfUpdatePipelineStatus by remember { mutableStateOf(com.example.data.model.SelfUpdateStatus.DRAFT) }
    var publishingItemId by remember { mutableStateOf<String?>(null) }
    var rollingBackReleaseId by remember { mutableStateOf<String?>(null) }
    var appToDeleteByAdmin by remember { mutableStateOf<StoreApp?>(null) }
    var userToDeleteByAdmin by remember { mutableStateOf<UserAccount?>(null) }
    var isProcessingUserAdminAction by remember { mutableStateOf(false) }

    val superStorageManager = remember { com.example.data.storage.SuperApkStorageManager(context) }

    fun launchStoreSelfUpdateUpload(stagedFileToUse: File?, sourceUri: Uri?, fileName: String) {
        activeStoreUploadJob?.cancel()
        storeUploadController.reset()
        storeApkError = null
        isStoreApkUploadedToCloud = false
        storeApkStoragePath = ""
        updateApkUrl = ""
        selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.DRAFT
        selectedStoreApkName = "MoonAsk_Store.apk"
        val sizeBytes = stagedFileToUse?.length()?.takeIf { it > 0L }
            ?: sourceUri?.let { com.example.data.storage.StoreLocalPersistenceManager.getFileSizeFromUri(context, it) }
            ?: 0L
        selectedStoreApkSizeBytes = sizeBytes
        selectedStoreApkSizeMb = if (sizeBytes > 0) sizeBytes / (1024f * 1024f) else 0f
        isUploadingStoreApk = true
        storeApkUploadProgress = 0f
        storeApkUploadText = "Validating APK package & signing certificate..."

        activeStoreUploadJob = scope.launch(Dispatchers.IO) {
            try {
                val stagedFile = if (stagedFileToUse != null && stagedFileToUse.exists() && stagedFileToUse.length() > 0L) {
                    stagedFileToUse
                } else {
                    val uri = sourceUri ?: throw IllegalStateException("No Store APK selected.")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Unable to open selected APK file stream.")
                    val stagingDir = File(context.filesDir, "store_selfupdate_staging").apply { mkdirs() }
                    val copied = File(stagingDir, "MoonAsk_Store_Update_${System.currentTimeMillis()}.apk")
                    input.use { ins ->
                        FileOutputStream(copied).use { outs -> ins.copyTo(outs) }
                    }
                    copied
                }
                withContext(Dispatchers.Main) {
                    stagedStoreApkPath = stagedFile.absolutePath
                }

                val currentMinCode = repository.getMinRequiredNextVersionCode()
                val uploadResult = superStorageManager.uploadVerifiedStoreSelfUpdateApk(
                    sourceFile = stagedFile,
                    minRequiredVersionCode = currentMinCode,
                    expectedPackageName = context.packageName,
                    superAdminEmail = activeAdminEmail,
                    onStatusChanged = { status ->
                        scope.launch(Dispatchers.Main) {
                            selfUpdatePipelineStatus = status
                        }
                    },
                    onProgress = { prog, transferred, total ->
                        val mbDone = String.format(java.util.Locale.US, "%.1f", transferred / (1024f * 1024f))
                        val mbTotal = String.format(java.util.Locale.US, "%.1f", total / (1024f * 1024f))
                        val txt = "${(prog * 100).toInt()}% ($mbDone / $mbTotal MB)"
                        storeApkUploadProgress = prog
                        storeApkUploadText = txt
                    }
                )

                withContext(Dispatchers.Main) {
                    if (uploadResult.versionName.isNotBlank()) {
                        updateVersionName = uploadResult.versionName
                    }
                    if (uploadResult.versionCode > 0) {
                        updateVersionCodeText = uploadResult.versionCode.toString()
                    }
                    selectedStoreApkSizeBytes = uploadResult.apkFileSize
                    selectedStoreApkSizeMb = if (uploadResult.apkFileSize > 0L) uploadResult.apkFileSize / (1024f * 1024f) else 0f
                    selectedStoreApkCertSha = uploadResult.signingCertificateSha256
                    selectedStoreApkSha = uploadResult.apkSha256
                    localStoreApkPath = uploadResult.localVerifiedPath
                    selfUpdatePipelineStatus = uploadResult.status
                    isUploadingStoreApk = false

                    if (uploadResult.isVerifiedInCloud && uploadResult.apkDownloadUrl.isNotBlank()) {
                        isStoreApkUploadedToCloud = true
                        storeApkStoragePath = uploadResult.apkStoragePath
                        updateApkUrl = uploadResult.apkDownloadUrl
                        storeApkError = null
                        stagedFile.delete()
                        stagedStoreApkPath = null
                        repository.saveStoreSelfUpdateReleaseRecord(
                            com.example.data.model.StoreReleaseHistoryEntry(
                                releaseId = "rel_v${uploadResult.versionCode}",
                                packageName = uploadResult.packageName,
                                versionName = uploadResult.versionName,
                                versionCode = uploadResult.versionCode,
                                apkStoragePath = uploadResult.apkStoragePath,
                                apkFileName = uploadResult.apkFileName,
                                apkFileSize = uploadResult.apkFileSize,
                                apkDownloadUrl = uploadResult.apkDownloadUrl,
                                apkSha256 = uploadResult.apkSha256,
                                signingCertificateSha256 = uploadResult.signingCertificateSha256,
                                releaseNotes = updateReleaseNotes.trim(),
                                status = com.example.data.model.SelfUpdateStatus.VERIFIED,
                                isMandatory = updateIsMandatory,
                                createdBy = activeAdminEmail
                            )
                        )
                        Toast.makeText(
                            context,
                            "APK uploaded & verified: v${uploadResult.versionName} (Code ${uploadResult.versionCode})",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (uploadResult.status == com.example.data.model.SelfUpdateStatus.UPLOADED) {
                        isStoreApkUploadedToCloud = false
                        storeApkStoragePath = ""
                        storeUpdateUrlStatus = uploadResult.errorMessage
                        storeApkError = null
                        Toast.makeText(
                            context,
                            "APK metadata extracted (SHA-256 ready). Paste direct HTTPS APK URL below and tap Verify.",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        isStoreApkUploadedToCloud = false
                        storeApkStoragePath = ""
                        updateApkUrl = ""
                        storeApkError = uploadResult.errorMessage.ifBlank {
                            "Upload verification failed."
                        }
                        if (uploadResult.versionCode > 0) {
                            repository.saveStoreSelfUpdateReleaseRecord(
                                com.example.data.model.StoreReleaseHistoryEntry(
                                    releaseId = "rel_v${uploadResult.versionCode}",
                                    packageName = uploadResult.packageName,
                                    versionName = uploadResult.versionName,
                                    versionCode = uploadResult.versionCode,
                                    apkStoragePath = uploadResult.apkStoragePath,
                                    apkFileName = uploadResult.apkFileName,
                                    apkFileSize = uploadResult.apkFileSize,
                                    apkSha256 = uploadResult.apkSha256,
                                    signingCertificateSha256 = uploadResult.signingCertificateSha256,
                                    status = com.example.data.model.SelfUpdateStatus.FAILED,
                                    createdBy = activeAdminEmail,
                                    errorMessage = storeApkError.orEmpty()
                                )
                            )
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                withContext(Dispatchers.Main) {
                    isUploadingStoreApk = false
                    isStoreApkUploadedToCloud = false
                    selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.FAILED
                    storeApkError = "Upload cancelled. Select APK or tap Retry Upload."
                }
                throw ce
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isUploadingStoreApk = false
                    isStoreApkUploadedToCloud = false
                    selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.FAILED
                    storeApkError = e.localizedMessage ?: "Error processing APK."
                    Toast.makeText(context, storeApkError!!, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val storeApkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedStoreApkUri = uri
            stagedStoreApkPath = null
            val fileName = com.example.data.storage.StoreLocalPersistenceManager.getFileNameFromUri(context, uri) ?: "MoonAsk_Store.apk"
            launchStoreSelfUpdateUpload(stagedFileToUse = null, sourceUri = uri, fileName = fileName)
        }
    }

    // Super Admin Master Password Change State (Exclusively for verified Super Admin)
    var showChangeMasterPassDialog by remember { mutableStateOf(false) }
    var currentMasterPasswordInput by remember { mutableStateOf("") }
    var newMasterPasswordInput by remember { mutableStateOf("") }
    var confirmMasterPasswordInput by remember { mutableStateOf("") }
    var masterPasswordMessage by remember { mutableStateOf<String?>(null) }

    // Super Admin AI Co-Pilot Chat State
    var aiChatHistory by remember {
        mutableStateOf(
            listOf(
                Pair(
                    false, // isUser
                    "👋 Greetings Super Admin! I am MoonAsk AI Co-Pilot. I can automatically approve pending apps, switch theme (Pure White / Dark), toggle catalogue mode, report store stats, or broadcast a store self-update. What would you like me to do?"
                )
            )
        )
    }
    var aiCommandInput by remember { mutableStateOf("") }

    // Admin login form state if not verified as Super Admin
    var adminEmailInput by remember {
        mutableStateOf(
            if (currentUser?.isTrueSuperAdmin == true) (currentUser?.email.orEmpty()) else ""
        )
    }
    var adminPassInput by remember { mutableStateOf("") }
    var showAdminPassword by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }
    var isAdminSigningIn by remember { mutableStateOf(false) }
    var lockoutSeconds by remember { mutableLongStateOf(0L) }

    LaunchedEffect(adminEmailInput, loginError) {
        val target = adminEmailInput.ifBlank { activeAdminEmail }
        lockoutSeconds = repository.checkAuthLockoutSeconds(target)
    }
    LaunchedEffect(lockoutSeconds) {
        if (lockoutSeconds > 0L) {
            delay(1000L)
            lockoutSeconds = (lockoutSeconds - 1L).coerceAtLeast(0L)
        }
    }

    // Special Passcode Editor state
    var newSpecialPasscodeInput by remember { mutableStateOf("") }
    var appForPasscodeEdit by remember { mutableStateOf<StoreApp?>(null) }
    var appSpecificPasscodeInput by remember { mutableStateOf("") }

    // Dialog state
    var selectedAppForAction by remember { mutableStateOf<StoreApp?>(null) }
    var actionType by remember { mutableStateOf<String?>(null) } // "REJECT" or "REQUEST_CHANGES"
    var actionReason by remember { mutableStateOf("") }

    val isTrueSuperAdmin = currentUser?.isTrueSuperAdmin == true
    val isAnyVerifiedAdmin = currentUser?.isAnyAdmin == true && isSuperAdminSessionVerified
    val hasClaimVerifiedRecord = authorizedAdmin?.record?.active == true && !authorizedAdmin.record.revoked
    val isSuperAdmin = isAnyVerifiedAdmin || hasClaimVerifiedRecord

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AdminPanelSettings,
                            contentDescription = null,
                            tint = MoonAskAmber
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Super Admin Console", fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        focusManager.clearFocus()
                        onBackClick()
                    }) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (!isSuperAdmin) {
            // Strict Fail-Closed 403 Access Denied Fallback (never grants admin via client-side form)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp)
                    .testTag("super_admin_access_denied_fallback"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(MoonAskRose.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Access Denied",
                        tint = MoonAskRose,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MoonAskRose.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = "HTTP 403 • ACCESS DENIED",
                        color = MoonAskRose,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Super Admin Authorization Required",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Access requires an authorized Super Admin session (${StoreRepository.SUPER_ADMIN_EMAIL} or ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL}). Sign in via an authorized Super Admin account to continue.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        onBackClick()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_denied_return_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                ) {
                    Text("Return to Store", fontWeight = FontWeight.Bold)
                }
            }
        } else {
            // Super Admin Dashboard
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("super_admin_console"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Admin Status Banner
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MoonAskAmber.copy(alpha = 0.12f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🛡️", fontSize = 24.sp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Verified Super Admin: ${currentUser?.email}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = if (isAdminSessionActive) {
                                        "MoonAsk Super Admin Session Verified"
                                    } else {
                                        "Sign in with verified Super Admin account (${StoreRepository.SUPER_ADMIN_EMAIL} or ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL})"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isAdminSessionActive) MoonAskEmerald else MoonAskAmber
                                )
                            }
                            TextButton(onClick = { repository.logout(CredentialManager.create(context), scope) }) {
                                Text("Log out", fontSize = 12.sp)
                            }
                        }
                    }
                }

                // Connected Super Admins (Live Sync) Card
                item {
                    val primaryPresence = connectedAdmins.firstOrNull {
                        it.email.equals(StoreRepository.SUPER_ADMIN_EMAIL, ignoreCase = true)
                    }
                    val secondaryPresence = connectedAdmins.firstOrNull {
                        it.email.equals(StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL, ignoreCase = true)
                    }
                    val admin1Online = primaryPresence?.status.equals("ONLINE", ignoreCase = true) ||
                        activeAdminEmail.equals(StoreRepository.SUPER_ADMIN_EMAIL, ignoreCase = true)
                    val admin2Online = secondaryPresence?.status.equals("ONLINE", ignoreCase = true) ||
                        activeAdminEmail.equals(StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL, ignoreCase = true)
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("connected_super_admins_card"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Connected Super Admins (Live Sync)",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MoonAskEmerald.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "RTDB + FIRESTORE LIVE",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MoonAskEmerald,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            listOf(
                                StoreRepository.SUPER_ADMIN_EMAIL to admin1Online,
                                StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL to admin2Online
                            ).forEach { (adminEmail, isOnline) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = adminEmail,
                                        fontSize = 11.sp,
                                        fontWeight = if (activeAdminEmail.equals(adminEmail, ignoreCase = true)) FontWeight.Bold else FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = if (isOnline) "ONLINE" else "OFFLINE",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isOnline) MoonAskEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            latestAdminSyncEvent?.let { evt ->
                                if (evt.summary.isNotBlank()) {
                                    Text(
                                        text = "Last Sync: ${evt.summary} (${evt.actorEmail})",
                                        fontSize = 10.sp,
                                        color = MoonAskCyanAccent
                                    )
                                }
                            }
                        }
                    }
                }

                // 7 KPI Dashboard Overview
                item {
                    val metrics = remember(apps, registeredUsers, developerProfiles, appReleases) {
                        repository.computeAdminDashboardMetrics()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AdminStatCard(
                                title = "Total Users",
                                value = "${metrics.totalUsers}",
                                color = MoonAskBluePrimary,
                                modifier = Modifier.weight(1f).testTag("kpi_total_users")
                            )
                            AdminStatCard(
                                title = "Developers",
                                value = "${metrics.totalDevelopers}",
                                color = MoonAskCyanAccent,
                                modifier = Modifier.weight(1f).testTag("kpi_total_developers")
                            )
                            AdminStatCard(
                                title = "Uploaded APKs",
                                value = "${metrics.totalUploadedApks}",
                                color = MoonAskBluePrimary,
                                modifier = Modifier.weight(1f).testTag("kpi_total_apks")
                            )
                            AdminStatCard(
                                title = "Pending",
                                value = "${metrics.pendingApprovals}",
                                color = MoonAskAmber,
                                modifier = Modifier.weight(1f).testTag("kpi_pending_approvals")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AdminStatCard(
                                title = "Published",
                                value = "${metrics.publishedApps}",
                                color = MoonAskEmerald,
                                modifier = Modifier.weight(1f).testTag("kpi_published_apps")
                            )
                            AdminStatCard(
                                title = "Rejected",
                                value = "${metrics.rejectedApps}",
                                color = MoonAskRose,
                                modifier = Modifier.weight(1f).testTag("kpi_rejected_apps")
                            )
                            AdminStatCard(
                                title = "Downloads",
                                value = "${metrics.totalDownloads}",
                                color = MoonAskEmerald,
                                modifier = Modifier.weight(1f).testTag("kpi_total_downloads")
                            )
                        }
                    }
                }

                // Store Display Mode Controller (Admin requirement: show only real user-uploaded apps)
                item {
                    val showOnlyRealApps by repository.showOnlyRealApps.collectAsState()
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Store Catalogue Mode", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(
                                        text = if (showOnlyRealApps) "Showing ONLY user-uploaded approved apps" else "Showing user apps + demo catalog",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (showOnlyRealApps) MoonAskEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                androidx.compose.material3.Switch(
                                    checked = showOnlyRealApps,
                                    onCheckedChange = { repository.toggleShowOnlyRealApps() }
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        repository.clearDemoApps()
                                        Toast.makeText(context, "Demo apps cleared! Store now holds only real uploaded apps.", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("Clear Demo Apps", color = MoonAskRose, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                // MoonAsk Backend & Security Status Card
                item {
                    val webClientId = remember(context) {
                        com.example.data.auth.GoogleAuthManager.resolveDefaultWebClientId(context)
                            ?: "Optional Google OAuth not configured"
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_security_diagnostics_card"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MoonAskEmerald.copy(alpha = 0.45f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Security,
                                        contentDescription = null,
                                        tint = MoonAskEmerald,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "MoonAsk Backend & Admin Guard",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MoonAskEmerald.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = authorizedAdmin?.record?.role ?: "VERIFIED",
                                        color = MoonAskEmerald,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Package: ${context.packageName} • OAuth Client: $webClientId",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (authorizedAdmin != null) {
                                Text(
                                    text = "Admin: ${authorizedAdmin.record.email} (${authorizedAdmin.record.uid})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        repository.refreshStoreData()
                                        Toast.makeText(context, "Store catalog sync refreshed!", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Sync Now", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                // Navigation Tabs
                item {
                    ScrollableTabRow(
                        selectedTabIndex = selectedTabIndex,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        edgePadding = 8.dp,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp))
                    ) {
                        tabs.forEachIndexed { index, title ->
                            Tab(
                                selected = selectedTabIndex == index,
                                onClick = { selectedTabIndex = index },
                                text = { Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                // Tab 0: Pending Review & Staged Approvals Queue (Apps + Version Releases)
                if (selectedTabIndex == 0) {
                    val pendingApps = apps.filter {
                        it.publicationStatus == PublicationStatus.PENDING_REVIEW ||
                            it.publicationStatus == PublicationStatus.APPROVED
                    }
                    val pendingAppIds = pendingApps.map { it.id }.toSet()
                    val pendingVersionReleases = appReleases.filter { rel ->
                        (rel.status == PublicationStatus.PENDING_REVIEW || rel.status == PublicationStatus.APPROVED) &&
                            rel.appId !in pendingAppIds
                    }
                    if (pendingApps.isEmpty() && pendingVersionReleases.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("🎉", fontSize = 42.sp)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Review queue is clear!", fontWeight = FontWeight.Bold)
                                    Text("All developer submissions have been evaluated.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    } else {
                        items(pendingApps, key = { it.id }) { app ->
                            AdminAppReviewCard(
                                app = app,
                                onApproveStaging = {
                                    if (publishingItemId != null) return@AdminAppReviewCard
                                    publishingItemId = app.id
                                    scope.launch {
                                        val res = repository.approveReleaseOnlyVerified(app.id)
                                        publishingItemId = null
                                        if (res.isSuccess) {
                                            Toast.makeText(context, "${app.name} approved & live in MoonAsk Store!", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, res.exceptionOrNull()?.message ?: "Approval failed", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                onApprove = {
                                    if (publishingItemId != null) return@AdminAppReviewCard
                                    publishingItemId = app.id
                                    scope.launch {
                                        val res = repository.approveAndPublishAppVerified(app.id)
                                        publishingItemId = null
                                        if (res.isSuccess) {
                                            Toast.makeText(context, "${app.name} verified in Storage & Published!", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(
                                                context,
                                                res.exceptionOrNull()?.message ?: "Publish blocked: Storage verification failed.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                },
                                onRequestChanges = {
                                    selectedAppForAction = app
                                    actionType = "REQUEST_CHANGES"
                                    actionReason = ""
                                },
                                onReject = {
                                    selectedAppForAction = app
                                    actionType = "REJECT"
                                    actionReason = ""
                                }
                            )
                        }
                        if (pendingVersionReleases.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Pending App Release Updates (${pendingVersionReleases.size})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MoonAskCyanAccent,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            items(pendingVersionReleases, key = { it.id }) { rel ->
                                val parentApp = apps.find { it.id == rel.appId }
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "${parentApp?.name ?: rel.packageName} • v${rel.versionName} (Code ${rel.versionCode})",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp
                                        )
                                        Text(
                                            text = "Package: ${rel.packageName} • Status: ${rel.status.name} • SDK ${rel.minSdk}–${rel.targetSdk}",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        if (rel.supportedArchitectures.isNotEmpty()) {
                                            Text(
                                                text = "ABIs: ${rel.supportedArchitectures.joinToString(", ")}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MoonAskCyanAccent
                                            )
                                        }
                                        if (rel.resolvedStoragePath.isNotBlank()) {
                                            Text(
                                                text = "Storage Path: ${rel.resolvedStoragePath}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                color = MoonAskCyanAccent
                                            )
                                        }
                                        if (rel.resolvedSha256.isNotBlank()) {
                                            Text(
                                                text = "APK SHA-256: ${rel.resolvedSha256}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (rel.resolvedSigningCertSha256.isNotBlank()) {
                                            Text(
                                                text = "Signer SHA-256: ${rel.resolvedSigningCertSha256}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                color = MoonAskEmerald
                                            )
                                        }
                                        if (rel.releaseNotes.isNotBlank()) {
                                            Text(text = "Notes: ${rel.releaseNotes}", style = MaterialTheme.typography.bodySmall)
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            Button(
                                                onClick = {
                                                    if (publishingItemId != null) return@Button
                                                    publishingItemId = rel.id
                                                    scope.launch {
                                                        val res = repository.publishReleaseByIdVerified(rel.id)
                                                        publishingItemId = null
                                                        if (res.isSuccess) {
                                                            Toast.makeText(context, "Release v${rel.versionName} verified & published!", Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            Toast.makeText(
                                                                context,
                                                                res.exceptionOrNull()?.message ?: "Publish failed",
                                                                Toast.LENGTH_LONG
                                                            ).show()
                                                        }
                                                    }
                                                },
                                                enabled = publishingItemId != rel.id,
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White),
                                                modifier = Modifier.testTag("admin_publish_release_${rel.id}")
                                            ) {
                                                Text(
                                                    if (publishingItemId == rel.id) "Verifying..." else "Publish Release",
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

                // Tab 1: All Apps (Search, Filter, Featured, Special, Passcode, Publish, Unpublish & Suspend)
                if (selectedTabIndex == 1) {
                    val filteredAllApps = apps.filter { app ->
                        val q = allAppsQuery.trim().lowercase()
                        val matchesQ = q.isBlank() ||
                            app.name.lowercase().contains(q) ||
                            app.packageName.lowercase().contains(q) ||
                            app.developerName.lowercase().contains(q)
                        val matchesStatus = allAppsStatusFilter == "ALL" ||
                            app.publicationStatus.name.equals(allAppsStatusFilter, ignoreCase = true)
                        matchesQ && matchesStatus
                    }
                    item {
                        AdminSearchAndFilterBar(
                            query = allAppsQuery,
                            onQueryChange = { allAppsQuery = it },
                            placeholder = "Search apps by name, package, or developer...",
                            filters = listOf("ALL", "PUBLISHED", "PENDING_REVIEW", "APPROVED", "SUSPENDED", "REJECTED"),
                            selectedFilter = allAppsStatusFilter,
                            onSelectFilter = { allAppsStatusFilter = it },
                            searchTag = "admin_all_apps_search"
                        )
                    }
                    items(filteredAllApps, key = { it.id }) { app ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(10.dp))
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
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(app.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            if (app.isAdminSpecial) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = MoonAskAmber.copy(alpha = 0.2f)
                                                ) {
                                                    Text(
                                                        text = "SPECIAL",
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                        fontSize = 8.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = MoonAskAmber
                                                    )
                                                }
                                            }
                                        }
                                        Text("${app.packageName} • v${app.versionName} • ${app.publicationStatus.name}", style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            text = "SDK ${app.minSdk}+ • ABIs: ${app.supportedArchitectures.ifEmpty { listOf("universal") }.joinToString(", ")}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { repository.toggleFeaturedApp(app.id) }) {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = "Feature App",
                                            tint = if (app.isFeatured) MoonAskAmber else Color.Gray
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                                ) {
                                    if (app.publicationStatus == PublicationStatus.PUBLISHED) {
                                        OutlinedButton(
                                            onClick = {
                                                repository.unpublishApp(app.id)
                                                Toast.makeText(context, "${app.name} unpublished from public catalog.", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp).testTag("admin_unpublish_app_${app.id}")
                                        ) {
                                            Text("Unpublish", fontSize = 11.sp, color = MoonAskAmber, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    if (app.publicationStatus == PublicationStatus.APPROVED ||
                                        app.publicationStatus == PublicationStatus.DRAFT ||
                                        app.publicationStatus == PublicationStatus.SUSPENDED
                                    ) {
                                        Button(
                                            onClick = {
                                                if (publishingItemId != null) return@Button
                                                publishingItemId = app.id
                                                scope.launch {
                                                    val res = repository.approveAndPublishAppVerified(app.id)
                                                    publishingItemId = null
                                                    if (res.isSuccess) {
                                                        Toast.makeText(context, "${app.name} verified & published to MoonAsk Store!", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            res.exceptionOrNull()?.message ?: "Publish blocked: Storage verification failed.",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                }
                                            },
                                            enabled = publishingItemId != app.id,
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp).testTag("admin_publish_app_${app.id}")
                                        ) {
                                            Text(if (publishingItemId == app.id) "Verifying..." else "Publish", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    if (app.publicationStatus != PublicationStatus.REJECTED) {
                                        OutlinedButton(
                                            onClick = {
                                                selectedAppForAction = app
                                                actionType = "REJECT"
                                                actionReason = ""
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp).testTag("admin_reject_app_${app.id}")
                                        ) {
                                            Text("Reject", fontSize = 11.sp, color = MoonAskAmber, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    if (app.publicationStatus != PublicationStatus.SUSPENDED) {
                                        OutlinedButton(
                                            onClick = {
                                                selectedAppForAction = app
                                                actionType = "SUSPEND"
                                                actionReason = ""
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp).testTag("admin_suspend_app_${app.id}")
                                        ) {
                                            Text("Suspend", fontSize = 11.sp, color = MoonAskRose, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    IconButton(
                                        onClick = { appToDeleteByAdmin = app },
                                        modifier = Modifier.size(48.dp).testTag("admin_delete_app_${app.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete ${app.name}",
                                            tint = MoonAskRose,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            repository.toggleAppSpecial(
                                                appId = app.id,
                                                isSpecial = !app.isAdminSpecial,
                                                passcode = app.specialAccessPasscode.ifBlank { currentSpecialPasscode }
                                            )
                                            Toast.makeText(
                                                context,
                                                if (!app.isAdminSpecial) "${app.name} marked as Special App" else "${app.name} unmarked as Special App",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp).testTag("admin_toggle_special_${app.id}")
                                    ) {
                                        Text(
                                            if (app.isAdminSpecial) "Unmark Special" else "Mark Special",
                                            fontSize = 11.sp,
                                            color = MoonAskAmber,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            appForPasscodeEdit = app
                                            appSpecificPasscodeInput = app.specialAccessPasscode.ifBlank { currentSpecialPasscode }
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp).testTag("admin_edit_passcode_${app.id}")
                                    ) {
                                        Icon(imageVector = Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(12.dp), tint = MoonAskCyanAccent)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Passcode", fontSize = 11.sp, color = MoonAskCyanAccent, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 2: Registered User Accounts Management
                if (selectedTabIndex == 2) {
                    // True Super Admin Master Password Change (Completely hidden from sub-super admin and admin)
                    if (isTrueSuperAdmin) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.6f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Security,
                                            contentDescription = null,
                                            tint = MoonAskAmber,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "👑 Super Admin Master Password",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp
                                            )
                                            Text(
                                                text = "Exclusively accessible by True Super Admin",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            showChangeMasterPassDialog = true
                                            masterPasswordMessage = null
                                            currentMasterPasswordInput = ""
                                            newMasterPasswordInput = ""
                                            confirmMasterPasswordInput = ""
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text("Change", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    val filteredUsers = registeredUsers.filter { u ->
                        val q = usersQuery.trim().lowercase()
                        val matchesQ = q.isBlank() ||
                            u.displayName.lowercase().contains(q) ||
                            u.email.lowercase().contains(q) ||
                            u.uid.lowercase().contains(q)
                        val matchesFilter = when (usersRoleFilter) {
                            "DEVELOPER" -> u.role == UserRole.DEVELOPER
                            "USER" -> u.role == UserRole.USER
                            "BLOCKED" -> u.isBlocked
                            else -> true
                        }
                        matchesQ && matchesFilter
                    }

                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "👥 User Registry & Role Management",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = "Total registered accounts: ${registeredUsers.size} • Showing: ${filteredUsers.size}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                AdminSearchAndFilterBar(
                                    query = usersQuery,
                                    onQueryChange = { usersQuery = it },
                                    placeholder = "Search users by name, email, or UID...",
                                    filters = listOf("ALL", "DEVELOPER", "USER", "BLOCKED"),
                                    selectedFilter = usersRoleFilter,
                                    onSelectFilter = { usersRoleFilter = it },
                                    searchTag = "admin_users_search"
                                )
                            }
                        }
                    }

                    items(filteredUsers, key = { it.uid }) { user ->
                        val isPrimarySuperAdmin = user.isTrueSuperAdmin
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (user.isBlocked) MoonAskRose.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = if (user.isBlocked) androidx.compose.foundation.BorderStroke(1.dp, MoonAskRose.copy(alpha = 0.4f)) else null
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isPrimarySuperAdmin) MoonAskAmber.copy(alpha = 0.2f)
                                                else if (user.isBlocked) MoonAskRose.copy(alpha = 0.2f)
                                                else MoonAskCyanAccent.copy(alpha = 0.2f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isPrimarySuperAdmin) Icons.Default.AdminPanelSettings else Icons.Default.Person,
                                            contentDescription = null,
                                            tint = if (isPrimarySuperAdmin) MoonAskAmber else if (user.isBlocked) MoonAskRose else MoonAskCyanAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(user.displayName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(4.dp),
                                                color = if (user.isBlocked) MoonAskRose.copy(alpha = 0.2f) else MoonAskEmerald.copy(alpha = 0.2f)
                                            ) {
                                                Text(
                                                    text = if (user.isBlocked) "BLOCKED" else "ACTIVE",
                                                    color = if (user.isBlocked) MoonAskRose else MoonAskEmerald,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${user.email} • Role: ${user.role.name}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Safe Auth & Verification Status Row (Never exposes plaintext passwords or hashes)
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.Security,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                tint = MoonAskEmerald
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Auth: ${user.authProvider.ifBlank { "EMAIL" }}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        Text(
                                            text = buildString {
                                                append(if (user.isEmailVerified) "Email ✓" else "Email •")
                                                append("  ")
                                                append(if (user.isPhoneVerified) "OTP Phone ✓" else "No OTP")
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (user.isEmailVerified || user.isPhoneVerified) MoonAskEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Free Upload Status, Role Management & Action Buttons
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (user.hasFreeUpload) MoonAskEmerald.copy(alpha = 0.15f) else Color.Gray.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = if (user.hasFreeUpload) "✓ Free Upload" else "Restricted",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (user.hasFreeUpload) MoonAskEmerald else Color.Gray
                                        )
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (!isPrimarySuperAdmin) {
                                            val nextRole = if (user.role == UserRole.DEVELOPER) UserRole.USER else UserRole.DEVELOPER
                                            OutlinedButton(
                                                onClick = {
                                                    val res = repository.updateUserRole(user.uid, nextRole)
                                                    if (res.isSuccess) {
                                                        Toast.makeText(context, "${user.displayName} is now ${nextRole.name}", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, res.exceptionOrNull()?.message ?: "Role change denied", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Text(if (user.role == UserRole.DEVELOPER) "Set User" else "Set Dev", fontSize = 10.sp)
                                            }
                                        }

                                        // Toggle Free Upload
                                        OutlinedButton(
                                            onClick = {
                                                repository.toggleFreeUpload(user.uid)
                                                Toast.makeText(context, "Free Upload toggled for ${user.email}", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.height(32.dp)
                                        ) {
                                            Text(if (user.hasFreeUpload) "Revoke" else "Grant", fontSize = 10.sp)
                                        }

                                        // Block/Unblock Button (never allow blocking Super Admin)
                                        if (!isPrimarySuperAdmin) {
                                            Button(
                                                onClick = {
                                                    if (user.isBlocked) {
                                                        repository.unblockUser(user.uid)
                                                        Toast.makeText(context, "User unblocked", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        repository.blockUser(user.uid)
                                                        Toast.makeText(context, "User blocked and logged out", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (user.isBlocked) MoonAskEmerald else MoonAskRose,
                                                    contentColor = Color.White
                                                ),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Icon(imageVector = Icons.Default.Block, contentDescription = null, modifier = Modifier.size(12.dp))
                                                Spacer(modifier = Modifier.width(3.dp))
                                                Text(if (user.isBlocked) "Unblock" else "Block", fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                                if (!isPrimarySuperAdmin || user.email.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (!isPrimarySuperAdmin) {
                                            OutlinedButton(
                                                onClick = {
                                                    if (!isProcessingUserAdminAction) {
                                                        isProcessingUserAdminAction = true
                                                        scope.launch {
                                                            val res = repository.forceOutUserConfirmed(user.uid)
                                                            isProcessingUserAdminAction = false
                                                            Toast.makeText(
                                                                context,
                                                                if (res.isSuccess) "Forced log out sent for ${user.displayName}"
                                                                else (res.exceptionOrNull()?.message ?: "Force log out failed"),
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                },
                                                enabled = !isProcessingUserAdminAction,
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp).testTag("admin_force_logout_${user.uid}")
                                            ) {
                                                Icon(imageVector = Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Force log out", modifier = Modifier.size(13.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Force Out", fontSize = 10.sp)
                                            }

                                            Button(
                                                onClick = { userToDeleteByAdmin = user },
                                                enabled = !isProcessingUserAdminAction,
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MoonAskRose,
                                                    contentColor = Color.White
                                                ),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp).testTag("admin_delete_user_${user.uid}")
                                            ) {
                                                Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete user account", modifier = Modifier.size(13.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Delete", fontSize = 10.sp)
                                            }
                                        }
                                        if (user.email.isNotBlank()) {
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        val res = repository.sendAdminPasswordReset(user.email)
                                                        Toast.makeText(
                                                            context,
                                                            if (res.isSuccess) "Password reset sent to ${user.email}" else (res.exceptionOrNull()?.message ?: "Reset failed"),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp).testTag("admin_reset_pass_${user.uid}")
                                            ) {
                                                Text("Reset Pass", fontSize = 10.sp, color = MoonAskCyanAccent)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 3: Developer Management Directory
                if (selectedTabIndex == 3) {
                    val devUsersById = registeredUsers.associateBy { it.uid }
                    val mergedDevIds = (developerProfiles.map { it.userId } +
                        registeredUsers.filter { it.role == UserRole.DEVELOPER }.map { it.uid })
                        .distinct()
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "Developer Management (${mergedDevIds.size})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = "Verify developer identities, monitor APK counts & storage usage, manage roles, or suspend accounts.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (mergedDevIds.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No developer accounts registered yet.", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else {
                        items(mergedDevIds) { devUid ->
                            val prof = developerProfiles.find { it.userId == devUid || it.id == devUid }
                            val devUser = devUsersById[devUid]
                            val devName = prof?.developerName?.ifBlank { null }
                                ?: devUser?.displayName?.ifBlank { null }
                                ?: devUid
                            val devEmail = prof?.contactEmail?.ifBlank { null }
                                ?: devUser?.email.orEmpty()
                            val devAppCount = apps.count { it.developerUid == devUid || (devEmail.isNotBlank() && it.developerEmail.equals(devEmail, ignoreCase = true)) }
                            val devStorageBytes = remember(apps, appReleases, devUid) {
                                repository.getDeveloperStorageUsageBytes(devUid)
                            }
                            val devQuotaBytes = prof?.maxStorageQuotaBytes ?: com.example.data.storage.SuperApkStorageManager.MAX_APK_UPLOAD_BYTES
                            val isVerified = prof?.isVerified == true
                            val isBlocked = devUser?.isBlocked == true

                            Card(
                                modifier = Modifier.fillMaxWidth().testTag("admin_developer_card_$devUid"),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isBlocked) MoonAskRose.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(devName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = if (isVerified) MoonAskEmerald.copy(alpha = 0.18f) else MoonAskAmber.copy(alpha = 0.18f)
                                                ) {
                                                    Text(
                                                        text = if (isVerified) "VERIFIED DEV" else "UNVERIFIED",
                                                        color = if (isVerified) MoonAskEmerald else MoonAskAmber,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            val quotaText = if (devQuotaBytes >= Long.MAX_VALUE / 2) "Unlimited" else "${devQuotaBytes / (1024 * 1024)} MB"
                                            Text(
                                                text = "${devEmail.ifBlank { devUid }} • $devAppCount APKs • ${String.format(java.util.Locale.US, "%.1f", devStorageBytes / (1024f * 1024f))} MB / $quotaText",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                                    ) {
                                        Button(
                                            onClick = {
                                                val res = repository.verifyDeveloperProfile(devUid, !isVerified)
                                                Toast.makeText(
                                                    context,
                                                    res.exceptionOrNull()?.message ?: if (!isVerified) "Developer $devName verified!" else "Verification removed for $devName",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isVerified) MoonAskAmber else MoonAskEmerald,
                                                contentColor = if (isVerified) Color.Black else Color.White
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp).testTag("admin_verify_dev_$devUid")
                                        ) {
                                            Text(if (isVerified) "Revoke Verify" else "Verify Dev", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }

                                        if (devUser != null && !devUser.isAnyAdmin) {
                                            OutlinedButton(
                                                onClick = {
                                                    val nextRole = if (devUser.role == UserRole.DEVELOPER) UserRole.USER else UserRole.DEVELOPER
                                                    repository.updateUserRole(devUid, nextRole)
                                                    Toast.makeText(context, "$devName role set to ${nextRole.name}", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.height(34.dp)
                                            ) {
                                                Text(if (devUser.role == UserRole.DEVELOPER) "Demote User" else "Set Dev", fontSize = 11.sp)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    if (isBlocked) repository.unblockUser(devUid) else repository.blockUser(devUid)
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.height(34.dp)
                                            ) {
                                                Text(if (isBlocked) "Unblock" else "Suspend", fontSize = 11.sp, color = MoonAskRose)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 4: Admin Special Apps & Passcode Configuration
                if (selectedTabIndex == 4) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.4f))
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.VpnKey,
                                        contentDescription = null,
                                        tint = MoonAskAmber
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Admin Special App Passcode",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Admin Special Apps are hidden from the public MoonAsk Store. Users must enter the matching passcode in Profile → Admin Special Apps to unlock and download the selected app.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(14.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("Current Active Passcode:", fontSize = 12.sp)
                                        Text(
                                            text = currentSpecialPasscode,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 18.sp,
                                            color = MoonAskAmber,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = newSpecialPasscodeInput,
                                        onValueChange = { newSpecialPasscodeInput = it },
                                        label = { Text("New Passcode (e.g. 7996)") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true
                                    )

                                    Button(
                                        onClick = {
                                            if (newSpecialPasscodeInput.isNotBlank()) {
                                                repository.setAdminSpecialPasscode(newSpecialPasscodeInput)
                                                Toast.makeText(context, "Admin Special Passcode updated to '$newSpecialPasscodeInput'!", Toast.LENGTH_LONG).show()
                                                newSpecialPasscodeInput = ""
                                            } else {
                                                Toast.makeText(context, "Enter a valid passcode", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black)
                                    ) {
                                        Text("Update", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "All Store Apps - Toggle Special & Passcode",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MoonAskAmber.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = "${apps.count { it.isAdminSpecial }} Special Active",
                                    color = MoonAskAmber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "Toggle 'Special Status' on any app below and assign a custom passcode. Special apps remain hidden from public listings unless unlocked with their matching passcode.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    items(apps, key = { it.id }) { app ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (app.isAdminSpecial) MoonAskAmber.copy(alpha = 0.6f) else Color.Transparent
                            )
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surface)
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
                                            Text(app.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            if (app.isAdminSpecial) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Icon(
                                                    imageVector = Icons.Default.Lock,
                                                    contentDescription = null,
                                                    tint = MoonAskAmber,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${app.packageName} • v${app.versionName}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    // Special Switch
                                    Switch(
                                        checked = app.isAdminSpecial,
                                        onCheckedChange = { isChecked ->
                                            repository.toggleAppSpecial(app.id, isChecked, currentSpecialPasscode)
                                            Toast.makeText(
                                                context,
                                                if (isChecked) "${app.name} set as Admin Special App" else "${app.name} reverted to Public Store App",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.Black,
                                            checkedTrackColor = MoonAskAmber
                                        )
                                    )
                                }

                                if (app.isAdminSpecial) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.3f))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    imageVector = Icons.Default.VpnKey,
                                                    contentDescription = null,
                                                    tint = MoonAskAmber,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "Access Passcode: ",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = app.specialAccessPasscode.ifBlank { currentSpecialPasscode },
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 13.sp,
                                                    color = MoonAskAmber,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    appForPasscodeEdit = app
                                                    appSpecificPasscodeInput = app.specialAccessPasscode.ifBlank { currentSpecialPasscode }
                                                },
                                                shape = RoundedCornerShape(6.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.height(30.dp)
                                            ) {
                                                Icon(imageVector = Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(12.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Assign Passcode", fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 5: Store Self Update Control Center (Admin Upload & Broadcast)
                if (selectedTabIndex == 5) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.4f))
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MoonAskCyanAccent)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "MoonAsk Store Self-Update Engine",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = when (selfUpdatePipelineStatus) {
                                            com.example.data.model.SelfUpdateStatus.VERIFIED,
                                            com.example.data.model.SelfUpdateStatus.PUBLISHED -> MoonAskEmerald.copy(alpha = 0.16f)
                                            com.example.data.model.SelfUpdateStatus.FAILED -> MoonAskRose.copy(alpha = 0.16f)
                                            else -> MoonAskCyanAccent.copy(alpha = 0.14f)
                                        }
                                    ) {
                                        Text(
                                            text = selfUpdatePipelineStatus.label,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = when (selfUpdatePipelineStatus) {
                                                com.example.data.model.SelfUpdateStatus.VERIFIED,
                                                com.example.data.model.SelfUpdateStatus.PUBLISHED -> MoonAskEmerald
                                                com.example.data.model.SelfUpdateStatus.FAILED -> MoonAskRose
                                                else -> MoonAskCyanAccent
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Upload signed MoonAsk_Store.apk to store-self-updates/{versionCode}/MoonAsk_Store.apk. Requires verified Super Admin session (${StoreRepository.SUPER_ADMIN_EMAIL} or ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL}) and strictly higher versionCode > $minRequiredCode.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                                )

                                // Super Admin Session Status Card
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isAdminSessionActive) MoonAskEmerald.copy(alpha = 0.10f) else MoonAskAmber.copy(alpha = 0.12f),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (isAdminSessionActive) MoonAskEmerald.copy(alpha = 0.4f) else MoonAskAmber.copy(alpha = 0.5f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = if (isAdminSessionActive) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                                contentDescription = null,
                                                tint = if (isAdminSessionActive) MoonAskEmerald else MoonAskAmber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = if (isAdminSessionActive) {
                                                    "Super Admin Session Active: $activeAdminEmail"
                                                } else {
                                                    "Super Admin Sign-In Required (${StoreRepository.SUPER_ADMIN_EMAIL} / ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL})"
                                                },
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isAdminSessionActive) MoonAskEmerald else MoonAskAmber
                                            )
                                        }
                                        if (!isAdminSessionActive) {
                                            val selfUpdateLegacyGoogleLauncher = rememberLauncherForActivityResult(
                                                contract = ActivityResultContracts.StartActivityForResult()
                                            ) { activityResult ->
                                                com.example.data.auth.GoogleAuthManager.completeLegacyGoogleSignInResult(
                                                    context = context,
                                                    data = activityResult.data,
                                                    scope = scope,
                                                    onAuthSuccess = { googleAccount ->
                                                        repository.loginWithGoogleUser(googleAccount, fromVerifiedGoogleIdToken = true)
                                                        scope.launch {
                                                            val state = com.example.data.auth.AdminAuthProvider(context).verifyAuthorization(forceServer = true)
                                                            if (state is com.example.data.auth.AdminAuthState.Authorized) {
                                                                repository.syncAdminSession(state)
                                                                Toast.makeText(context, "Super Admin session verified!", Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                val errMsg = (state as? com.example.data.auth.AdminAuthState.Unauthorized)?.reason
                                                                    ?: "This Google account lacks Super Admin authorization."
                                                                Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    },
                                                    onAuthError = { err ->
                                                        Toast.makeText(context, "Google Sign-In failed: $err", Toast.LENGTH_LONG).show()
                                                    }
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    val credMgr = CredentialManager.create(context)
                                                    com.example.data.auth.GoogleAuthManager.onGoogleSignInClicked(
                                                        context = context,
                                                        credentialManager = credMgr,
                                                        scope = scope,
                                                        onAuthSuccess = { googleAccount ->
                                                            repository.loginWithGoogleUser(googleAccount, fromVerifiedGoogleIdToken = true)
                                                            scope.launch {
                                                                val state = com.example.data.auth.AdminAuthProvider(context).verifyAuthorization(forceServer = true)
                                                                if (state is com.example.data.auth.AdminAuthState.Authorized) {
                                                                    repository.syncAdminSession(state)
                                                                    Toast.makeText(context, "Super Admin session verified!", Toast.LENGTH_SHORT).show()
                                                                } else {
                                                                    val errMsg = (state as? com.example.data.auth.AdminAuthState.Unauthorized)?.reason
                                                                        ?: "This Google account lacks Super Admin authorization."
                                                                    Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                                                }
                                                            }
                                                        },
                                                        onAuthError = { err ->
                                                            Toast.makeText(context, "Google Sign-In failed: $err", Toast.LENGTH_LONG).show()
                                                        },
                                                        onLaunchLegacyFallback = { intent ->
                                                            selfUpdateLegacyGoogleLauncher.launch(intent)
                                                        }
                                                    )
                                                },
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text("Sign in with Google (Super Admin)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text("Installed Store Version", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("v${storeSelfUpdate.currentVersionName} (Code ${storeSelfUpdate.currentVersionCode})", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            val publishedRelease = adminProductionConfig?.takeIf {
                                                it.status.equals("Published", ignoreCase = true) && it.latestVersionCode > 0
                                            } ?: storeSelfUpdate.takeIf {
                                                it.status.equals("Published", ignoreCase = true) && it.latestVersionCode > 0
                                            }
                                            Text("Latest Published Release", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                text = if (publishedRelease != null) {
                                                    "v${publishedRelease.latestVersionName} (Code ${publishedRelease.latestVersionCode})"
                                                } else {
                                                    "None published yet"
                                                },
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp,
                                                color = if (publishedRelease != null) MoonAskCyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                // Super Admin MoonAsk Store APK File Picker
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (selfUpdatePipelineStatus == com.example.data.model.SelfUpdateStatus.FAILED) MoonAskRose.copy(alpha = 0.5f)
                                        else MoonAskCyanAccent.copy(alpha = 0.3f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.UploadFile, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("MoonAsk Store APK File Selection", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        }
                                        Text(
                                            text = "Select signed MoonAsk_Store.apk (package '${context.packageName}', matching key, versionCode > $minRequiredCode):",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
                                        )

                                        Button(
                                            onClick = {
                                                storeApkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.testTag("admin_select_store_apk_btn")
                                        ) {
                                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(if (selectedStoreApkUri != null) "Change Selected APK" else "Select Store APK File", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }

                                        if (isUploadingStoreApk) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(
                                                text = "${selfUpdatePipelineStatus.label}: ${storeApkUploadText.ifBlank { "${(storeApkUploadProgress * 100).toInt()}%" }}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MoonAskCyanAccent
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            LinearProgressIndicator(
                                                progress = { storeApkUploadProgress },
                                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                                color = MoonAskCyanAccent
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End
                                            ) {
                                                OutlinedButton(
                                                    onClick = { activeStoreUploadJob?.cancel() },
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Text("Cancel", fontSize = 11.sp, color = MoonAskRose)
                                                }
                                            }
                                        }

                                        if (storeApkError != null) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MoonAskRose.copy(alpha = 0.1f),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text("Upload Failed: ${storeApkError!!}", fontSize = 11.sp, color = MoonAskRose, fontWeight = FontWeight.SemiBold)
                                                    if (stagedStoreApkPath != null || selectedStoreApkUri != null) {
                                                        Spacer(modifier = Modifier.height(6.dp))
                                                        OutlinedButton(
                                                            onClick = {
                                                                val staged = stagedStoreApkPath?.let { File(it) }?.takeIf { it.exists() }
                                                                launchStoreSelfUpdateUpload(
                                                                    stagedFileToUse = staged,
                                                                    sourceUri = selectedStoreApkUri,
                                                                    fileName = "MoonAsk_Store.apk"
                                                                )
                                                            },
                                                            shape = RoundedCornerShape(8.dp)
                                                        ) {
                                                            Text("Retry Upload", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        if (isStoreApkUploadedToCloud &&
                                            !isUploadingStoreApk &&
                                            selfUpdatePipelineStatus == com.example.data.model.SelfUpdateStatus.VERIFIED &&
                                            updateApkUrl.isNotBlank()
                                        ) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text("Verified APK URL Ready: ${selectedStoreApkName.ifBlank { "MoonAsk_Store.apk" }}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MoonAskEmerald)
                                            if (selectedStoreApkSizeBytes > 0L) {
                                                Text("Size: ${String.format(java.util.Locale.US, "%.2f MB", selectedStoreApkSizeMb)} ($selectedStoreApkSizeBytes bytes)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (storeApkStoragePath.isNotBlank()) {
                                                Text("Storage Path: $storeApkStoragePath", fontSize = 10.sp, color = MoonAskCyanAccent)
                                            }
                                            if (selectedStoreApkSha.isNotBlank()) {
                                                Text("APK SHA-256: ${selectedStoreApkSha.take(28)}...", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (selectedStoreApkCertSha.isNotBlank()) {
                                                Text("Signing Cert SHA-256: ${selectedStoreApkCertSha.take(24)}...", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedTextField(
                                        value = updateVersionName,
                                        onValueChange = { updateVersionName = it },
                                        label = { Text("New Version Name *") },
                                        placeholder = { Text("e.g. 1.1") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = updateVersionCodeText,
                                        onValueChange = { updateVersionCodeText = it.filter { c -> c.isDigit() } },
                                        label = { Text("Version Code *") },
                                        placeholder = { Text("e.g. ${minRequiredCode + 1}") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedTextField(
                                    value = updateApkUrl,
                                    onValueChange = {
                                        updateApkUrl = it
                                        isStoreApkUploadedToCloud = false
                                        storeUpdateUrlStatus = null
                                        storeApkError = null
                                        selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.DRAFT
                                    },
                                    label = { Text("Direct HTTPS APK Download URL *") },
                                    placeholder = { Text("https://.../moonask-store.apk (Supabase / GitHub Release)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("admin_store_update_url_input")
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val candidateUrl = updateApkUrl.trim()
                                            if (candidateUrl.isBlank()) {
                                                storeUpdateUrlStatus = "Enter a direct HTTPS APK URL first."
                                                return@OutlinedButton
                                            }
                                            isVerifyingStoreUpdateUrl = true
                                            storeUpdateUrlStatus = "Checking HTTP HEAD / Range headers..."
                                            storeApkError = null
                                            scope.launch {
                                                val res = superStorageManager.verifyDirectApkDownloadUrl(
                                                    url = candidateUrl,
                                                    expectedSizeBytes = selectedStoreApkSizeBytes,
                                                    appId = "moonask_store_self_update"
                                                )
                                                isVerifyingStoreUpdateUrl = false
                                                res.onSuccess { probe ->
                                                    updateApkUrl = probe.resolvedUrl.ifBlank { candidateUrl }
                                                    if (selectedStoreApkSizeBytes <= 0L && probe.contentLength > 0L) {
                                                        selectedStoreApkSizeBytes = probe.contentLength
                                                        selectedStoreApkSizeMb = probe.contentLength / (1024f * 1024f)
                                                    }
                                                    isStoreApkUploadedToCloud = true
                                                    selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.VERIFIED
                                                    storeUpdateUrlStatus = "Verified HTTP ${probe.httpCode} (${if (probe.contentLength > 0L) "${probe.contentLength} bytes" else "reachable APK"})"
                                                }.onFailure { err ->
                                                    isStoreApkUploadedToCloud = false
                                                    selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.FAILED
                                                    storeUpdateUrlStatus = err.message ?: "APK URL verification failed."
                                                    storeApkError = storeUpdateUrlStatus
                                                }
                                            }
                                        },
                                        enabled = !isVerifyingStoreUpdateUrl && updateApkUrl.isNotBlank(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.testTag("admin_verify_store_update_url_btn")
                                    ) {
                                        if (isVerifyingStoreUpdateUrl) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Verifying...", fontSize = 11.sp)
                                        } else {
                                            Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Verify APK URL", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    storeUpdateUrlStatus?.let { statusMsg ->
                                        Text(
                                            text = statusMsg,
                                            fontSize = 11.sp,
                                            color = if (isStoreApkUploadedToCloud) MoonAskEmerald else MoonAskRose,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedTextField(
                                    value = updateReleaseNotes,
                                    onValueChange = { updateReleaseNotes = it },
                                    label = { Text("What's New / Release Notes *") },
                                    placeholder = { Text("Describe exact fixes & improvements in this release") },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Mandatory Security Update", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        Text("Requires user confirmation via Android Package Installer", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(
                                        checked = updateIsMandatory,
                                        onCheckedChange = { updateIsMandatory = it }
                                    )
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                val parsedCode = updateVersionCodeText.toIntOrNull() ?: 0
                                val canPublish = !isUploadingStoreApk &&
                                    !isVerifyingStoreUpdateUrl &&
                                    !isPublishingStoreRelease &&
                                    isStoreApkUploadedToCloud &&
                                    selfUpdatePipelineStatus == com.example.data.model.SelfUpdateStatus.VERIFIED &&
                                    updateApkUrl.isNotBlank() &&
                                    parsedCode > minRequiredCode &&
                                    updateVersionName.isNotBlank() &&
                                    updateReleaseNotes.isNotBlank()

                                Button(
                                    onClick = {
                                        if (parsedCode <= minRequiredCode) {
                                            Toast.makeText(context, "Version Code must be at least ${minRequiredCode + 1}.", Toast.LENGTH_LONG).show()
                                            return@Button
                                        }
                                        isPublishingStoreRelease = true
                                        scope.launch {
                                            val res = repository.publishStoreSelfUpdateVerified(
                                                versionName = updateVersionName.trim(),
                                                versionCode = parsedCode,
                                                apkUrl = updateApkUrl.trim(),
                                                releaseNotes = updateReleaseNotes.trim(),
                                                isMandatory = updateIsMandatory,
                                                localApkPath = localStoreApkPath,
                                                apkStoragePath = storeApkStoragePath,
                                                apkSha256 = selectedStoreApkSha,
                                                apkFileName = selectedStoreApkName.ifBlank { "MoonAsk_Store.apk" },
                                                apkFileSize = selectedStoreApkSizeBytes,
                                                signingCertificateSha256 = selectedStoreApkCertSha
                                            )
                                            isPublishingStoreRelease = false
                                            if (res.isSuccess) {
                                                selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.PUBLISHED
                                                storeApkError = null
                                                Toast.makeText(
                                                    context,
                                                    "MoonAsk Store v${updateVersionName.trim()} (Code $parsedCode) published!",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            } else {
                                                selfUpdatePipelineStatus = com.example.data.model.SelfUpdateStatus.FAILED
                                                storeApkError = res.exceptionOrNull()?.message ?: "Failed to publish Store release."
                                                Toast.makeText(context, storeApkError!!, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                    enabled = canPublish,
                                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("admin_publish_store_release_btn"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                                ) {
                                    if (isPublishingStoreRelease) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.Black)
                                    } else {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(if (isPublishingStoreRelease) "Verifying & Publishing..." else "Publish Release", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Device Update Adoption Statistics Card (Privacy-safe anonymous metrics)
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Device Update Adoption", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    text = "Anonymous version reporting from MoonAsk Store installations (no personal identifiers).",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("${storeUpdateStats.totalReportingDevices}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                                            Text("Reporting", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MoonAskEmerald.copy(alpha = 0.1f)
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("${storeUpdateStats.onLatestCount}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = MoonAskEmerald)
                                            Text("Up To Date", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MoonAskAmber.copy(alpha = 0.1f)
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("${storeUpdateStats.outdatedCount}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = MoonAskAmber)
                                            Text("Need Update", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (storeUpdateStats.versionBreakdown.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    storeUpdateStats.versionBreakdown.forEach { (verLabel, count) ->
                                        Text(
                                            text = "$verLabel: $count device(s)",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Store Release History & Rollback
                    if (storeReleaseHistory.isNotEmpty()) {
                        item {
                            Text(
                                text = "Release History & Rollback",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                        items(storeReleaseHistory, key = { it.releaseId.ifBlank { "v${it.versionCode}" } }) { rel ->
                            val isActivePublished = rel.status == com.example.data.model.SelfUpdateStatus.PUBLISHED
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
                                            text = "v${rel.versionName.ifBlank { "?" }} (Code ${rel.versionCode})",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = rel.status.label,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = when (rel.status) {
                                                com.example.data.model.SelfUpdateStatus.PUBLISHED -> MoonAskEmerald
                                                com.example.data.model.SelfUpdateStatus.VERIFIED -> MoonAskCyanAccent
                                                com.example.data.model.SelfUpdateStatus.FAILED -> MoonAskRose
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                    if (rel.apkStoragePath.isNotBlank()) {
                                        Text(rel.apkStoragePath, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (rel.releaseNotes.isNotBlank()) {
                                        Text(rel.releaseNotes, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                                    }
                                    if (rel.errorMessage.isNotBlank()) {
                                        Text(rel.errorMessage, fontSize = 11.sp, color = MoonAskRose, modifier = Modifier.padding(top = 4.dp))
                                    }
                                    val canRollback = !isActivePublished &&
                                        rel.apkStoragePath.isNotBlank() &&
                                        rel.status != com.example.data.model.SelfUpdateStatus.FAILED
                                    if (canRollback) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedButton(
                                            onClick = {
                                                rollingBackReleaseId = rel.releaseId
                                                scope.launch {
                                                    val rb = repository.rollbackStoreSelfUpdate(rel)
                                                    rollingBackReleaseId = null
                                                    if (rb.isSuccess) {
                                                        Toast.makeText(context, "Rolled back storeConfig to v${rel.versionName}!", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, rb.exceptionOrNull()?.message ?: "Rollback failed", Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            },
                                            enabled = rollingBackReleaseId == null,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                if (rollingBackReleaseId == rel.releaseId) "Rolling Back..." else "Rollback to This Release",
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

                // Tab 6: AI Fix Agent (Super Admin ONLY - Cloud Functions + Secret admin_secrets/ai)
                if (selectedTabIndex == 6 && isAdminSessionActive) {
                    aiFixAgentSection(
                        repository = repository,
                        isAdminSessionActive = isAdminSessionActive
                    )
                }

                // Tab 7: Abuse Reports & Review Moderation
                if (selectedTabIndex == 7) {
                    if (reports.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No abuse reports submitted.", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else {
                        items(reports, key = { it.id }) { rep ->
                            val isResolved = rep.status.equals("RESOLVED", ignoreCase = true)
                            val isDismissed = rep.status.equals("DISMISSED", ignoreCase = true)
                            val badgeColor = when {
                                isResolved -> MoonAskEmerald
                                isDismissed -> Color.Gray
                                else -> MoonAskRose
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(rep.appName, fontWeight = FontWeight.Bold)
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = badgeColor.copy(alpha = 0.2f)
                                        ) {
                                            Text(
                                                text = "${rep.reason} • ${rep.status}",
                                                color = badgeColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(rep.description, style = MaterialTheme.typography.bodySmall)
                                    if (!isResolved && !isDismissed) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    repository.suspendApp(rep.appId, "Suspended via abuse report: ${rep.reason}")
                                                    repository.resolveReport(rep.id, "RESOLVED")
                                                    Toast.makeText(context, "${rep.appName} suspended & report resolved", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("admin_suspend_reported_app_${rep.id}")
                                            ) {
                                                Text("Suspend App", fontSize = 11.sp, color = MoonAskRose, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    repository.resolveReport(rep.id, "DISMISSED")
                                                    Toast.makeText(context, "Report dismissed", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("admin_dismiss_report_${rep.id}")
                                            ) {
                                                Text("Dismiss", fontSize = 11.sp)
                                            }
                                            Button(
                                                onClick = {
                                                    repository.resolveReport(rep.id, "RESOLVED")
                                                    Toast.makeText(context, "Report marked resolved", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("admin_resolve_report_${rep.id}")
                                            ) {
                                                Text("Resolve", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val allReviewsList = reviewsMap.values.flatten().filter { rev ->
                        val q = reviewsQuery.trim().lowercase()
                        val appLabel = apps.find { it.id == rev.appId }?.name.orEmpty()
                        q.isBlank() ||
                            rev.authorName.lowercase().contains(q) ||
                            rev.comment.lowercase().contains(q) ||
                            appLabel.lowercase().contains(q)
                    }
                    item {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("User Review Moderation (${allReviewsList.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = reviewsQuery,
                            onValueChange = { reviewsQuery = it },
                            label = { Text("Filter reviews by app, author, or text") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().testTag("admin_reviews_search")
                        )
                    }
                    if (allReviewsList.isEmpty()) {
                        item {
                            Text(
                                text = "No matching user reviews to moderate.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    } else {
                        items(allReviewsList, key = { "${it.appId}_${it.id}" }) { rev ->
                            val appLabel = apps.find { it.id == rev.appId }?.name ?: rev.appId
                            AdminReviewModerationCard(
                                review = rev,
                                appName = appLabel,
                                onDeleteReview = {
                                    val res = repository.deleteReviewByAdmin(rev.appId, rev.id)
                                    Toast.makeText(
                                        context,
                                        if (res.isSuccess) "Review deleted and app rating recalculated" else (res.exceptionOrNull()?.message ?: "Failed to delete review"),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                        }
                    }
                }

                // Tab 8: Admin Audit Log & APK Download Telemetry
                if (selectedTabIndex == 8) {
                    item {
                        AdminDownloadTelemetryCard(downloadHistory)
                    }
                    if (adminActions.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No admin moderation actions recorded yet.", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else {
                        items(adminActions) { act ->
                            Card(
                                modifier = Modifier.fillMaxWidth().testTag("admin_audit_item_${act.id}"),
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
                                            text = "${act.actionType} • ${act.targetType} (${act.targetId})",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MoonAskCyanAccent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = if (act.previousStatus.isNotBlank()) "${act.previousStatus} → ${act.newStatus}" else act.newStatus,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MoonAskCyanAccent,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    if (act.notes.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(act.notes, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("By: ${act.adminEmail}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                // Tab 9: Admins & Strict RBAC Guard Directory
                if (selectedTabIndex == 9) {
                    item {
                        LaunchedEffect(selectedTabIndex) {
                            repository.refreshAdminRecords()
                        }
                        AdminRbacPolicyBanner(
                            authorizedEmail = activeAdminEmail,
                            adminCount = adminRecords.size,
                            onRefreshAdmins = {
                                scope.launch {
                                    val res = repository.refreshAdminRecords()
                                    Toast.makeText(
                                        context,
                                        if (res.isSuccess) "Admin directory refreshed (${res.getOrNull()?.size ?: 0} records)" else (res.exceptionOrNull()?.message ?: "Refresh failed"),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                    if (adminRecords.isEmpty()) {
                        item {
                            Text(
                                text = "Authorized Super Admins: ${StoreRepository.SUPER_ADMIN_EMAIL}, ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL} (Tap Refresh to load /admins directory)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    } else {
                        items(adminRecords, key = { it.uid.ifBlank { it.id } }) { rec ->
                            AdminRecordDirectoryCard(rec)
                        }
                    }
                }
            }
        }
    }

    // Reason Dialog for Rejection / Changes Requested / Suspension
    if (selectedAppForAction != null && actionType != null) {
        val app = selectedAppForAction!!
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                selectedAppForAction = null
                actionType = null
            },
            title = {
                Text(
                    when (actionType) {
                        "REJECT" -> "Reject ${app.name}"
                        "SUSPEND" -> "Suspend ${app.name}"
                        else -> "Request Changes for ${app.name}"
                    }
                )
            },
            text = {
                Column {
                    Text(
                        "Please provide specific feedback for developer ${app.developerName}:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = actionReason,
                        onValueChange = { actionReason = it },
                        label = { Text("Reason / Feedback *") },
                        placeholder = { Text("e.g. Incompatible permissions, broken download link, etc.") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (actionReason.isNotBlank()) {
                            when (actionType) {
                                "REJECT" -> {
                                    repository.rejectApp(app.id, actionReason)
                                    Toast.makeText(context, "${app.name} has been rejected.", Toast.LENGTH_SHORT).show()
                                }
                                "SUSPEND" -> {
                                    repository.suspendApp(app.id, actionReason)
                                    Toast.makeText(context, "${app.name} has been suspended.", Toast.LENGTH_SHORT).show()
                                }
                                else -> {
                                    repository.requestChanges(app.id, actionReason)
                                    Toast.makeText(context, "Changes requested for ${app.name}.", Toast.LENGTH_SHORT).show()
                                }
                            }
                            selectedAppForAction = null
                            actionType = null
                        } else {
                            Toast.makeText(context, "Please enter a reason", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (actionType == "REJECT" || actionType == "SUSPEND") MoonAskRose else MoonAskAmber,
                        contentColor = Color.White
                    )
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    selectedAppForAction = null
                    actionType = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Assign Custom Numerical Passcode Dialog
    if (appForPasscodeEdit != null) {
        val targetApp = appForPasscodeEdit!!
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                appForPasscodeEdit = null
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = Icons.Default.VpnKey, contentDescription = null, tint = MoonAskAmber)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Assign Passcode")
                }
            },
            text = {
                Column {
                    Text(
                        text = "Set custom access passcode for '${targetApp.name}'. Only users who enter this code can download or install this app.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = appSpecificPasscodeInput,
                        onValueChange = { appSpecificPasscodeInput = it.filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' } },
                        label = { Text("Access Passcode (e.g. 7996 or VIP1)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (appSpecificPasscodeInput.isNotBlank()) {
                            repository.updateAppPasscode(targetApp.id, appSpecificPasscodeInput)
                            Toast.makeText(context, "Passcode updated to '$appSpecificPasscodeInput' for ${targetApp.name}", Toast.LENGTH_SHORT).show()
                            appForPasscodeEdit = null
                        } else {
                            Toast.makeText(context, "Please enter a valid passcode", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black)
                ) {
                    Text("Save Passcode", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    appForPasscodeEdit = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Verified Super Admin Master Password Rotation Dialog
    if (showChangeMasterPassDialog && isSuperAdmin) {
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }
        AlertDialog(
            onDismissRequest = {
                focusManager.clearFocus()
                showChangeMasterPassDialog = false
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = MoonAskAmber)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Super Admin Master Password")
                }
            },
            text = {
                Column {
                    Text(
                        text = "Rotate the Super Admin password. Your current password is required and the new credential is stored as a salted PBKDF2 hash.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = currentMasterPasswordInput,
                        onValueChange = { currentMasterPasswordInput = it; masterPasswordMessage = null },
                        label = { Text("Current Super Admin Password *") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newMasterPasswordInput,
                        onValueChange = { newMasterPasswordInput = it; masterPasswordMessage = null },
                        label = { Text("New Master Password (8+ chars) *") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirmMasterPasswordInput,
                        onValueChange = { confirmMasterPasswordInput = it; masterPasswordMessage = null },
                        label = { Text("Confirm Master Password *") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (masterPasswordMessage != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(masterPasswordMessage!!, color = MoonAskRose, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (currentMasterPasswordInput.isBlank()) {
                            masterPasswordMessage = "Current Super Admin password is required."
                        } else if (newMasterPasswordInput != confirmMasterPasswordInput) {
                            masterPasswordMessage = "Passwords do not match."
                        } else {
                            val res = repository.changeSuperAdminPassword(currentMasterPasswordInput, newMasterPasswordInput)
                            if (res.isSuccess) {
                                Toast.makeText(context, "Super Admin password updated securely!", Toast.LENGTH_SHORT).show()
                                showChangeMasterPassDialog = false
                            } else {
                                masterPasswordMessage = res.exceptionOrNull()?.message ?: "Failed to update password."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskAmber, contentColor = Color.Black)
                ) {
                    Text("Save Password", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    focusManager.clearFocus()
                    showChangeMasterPassDialog = false
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (appToDeleteByAdmin != null) {
        val target = appToDeleteByAdmin!!
        AlertDialog(
            onDismissRequest = { appToDeleteByAdmin = null },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MoonAskRose) },
            title = { Text("Delete ${target.name}?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Permanently delete '${target.name}' (${target.packageName})? This cleans up app/release records and stored APK/icon/screenshot files."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        appToDeleteByAdmin = null
                        scope.launch {
                            val res = repository.deleteAppVerified(target.id)
                            if (res.isSuccess) {
                                Toast.makeText(context, "${target.name} deleted & cloud artifacts cleaned up.", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, res.exceptionOrNull()?.message ?: "Delete failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose, contentColor = Color.White),
                    modifier = Modifier.testTag("admin_confirm_delete_app_button")
                ) {
                    Text("Delete Permanently", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { appToDeleteByAdmin = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (userToDeleteByAdmin != null) {
        val targetUser = userToDeleteByAdmin!!
        AlertDialog(
            onDismissRequest = { userToDeleteByAdmin = null },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MoonAskRose) },
            title = { Text("Delete Account ${targetUser.displayName}?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Permanently delete '${targetUser.email.ifBlank { targetUser.uid }}' from MoonAsk Store and Firebase Authentication? This will terminate all active sessions and remove their user profile."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        userToDeleteByAdmin = null
                        isProcessingUserAdminAction = true
                        scope.launch {
                            val res = repository.deleteUserAccount(targetUser.uid)
                            isProcessingUserAdminAction = false
                            if (res.isSuccess) {
                                Toast.makeText(context, "Deleted account ${targetUser.displayName}", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, res.exceptionOrNull()?.message ?: "Delete user failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose, contentColor = Color.White),
                    modifier = Modifier.testTag("admin_confirm_delete_user_button")
                ) {
                    Text("Delete Account", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { userToDeleteByAdmin = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun AdminStatCard(title: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = color)
            Text(title, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun AdminAppReviewCard(
    app: StoreApp,
    onApproveStaging: () -> Unit,
    onApprove: () -> Unit,
    onRequestChanges: () -> Unit,
    onReject: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            val formattedDate = remember(app.submittedAt) {
                java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.US)
                    .format(java.util.Date(app.submittedAt))
            }
            val displayApkName = app.apkFileName.ifBlank {
                app.storagePath.substringAfterLast('/').ifBlank { "${app.packageName}-v${app.versionName}.apk" }
            }
            val formattedSize = if (app.fileSizeBytes > 0L) {
                String.format(java.util.Locale.US, "%.2f MB (%d bytes)", app.fileSizeBytes / (1024f * 1024f), app.fileSizeBytes)
            } else {
                String.format(java.util.Locale.US, "%.2f MB", app.sizeMb)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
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
                        Text(app.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MoonAskCyanAccent.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = app.publicationStatus.name.replace('_', ' '),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MoonAskCyanAccent
                            )
                        }
                    }
                    Text("Developer: ${app.developerName} • Submitted: $formattedDate", style = MaterialTheme.typography.labelSmall)
                    Text("${app.packageName} • v${app.versionName} (Code ${app.versionCode})", style = MaterialTheme.typography.labelSmall)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(app.shortDescription, style = MaterialTheme.typography.bodySmall)

            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "APK File: $displayApkName ($formattedSize)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "SDK Range: ${app.minAndroidVersion.ifBlank { "SDK ${app.minSdk}+" }} → ${app.targetAndroidVersion.ifBlank { "SDK ${app.targetSdk}" }}",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Supported ABIs: ${app.supportedArchitectures.ifEmpty { listOf("universal") }.joinToString(", ")}",
                        fontSize = 10.sp,
                        color = MoonAskCyanAccent
                    )
                    if (app.apkStoragePath.isNotBlank()) {
                        Text(
                            text = "Storage Path: ${app.apkStoragePath}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            color = MoonAskCyanAccent
                        )
                    }
                    Text(
                        text = "SHA-256: ${app.sha256Checksum}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (app.signingCertSha256.isNotBlank() || app.signingSchemes.isNotBlank()) {
                        Text(
                            text = "Signing (${app.signingSchemes.ifBlank { "Verified" }}): ${app.signingCertSha256.ifBlank { "Present" }}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            color = MoonAskEmerald
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (app.publicationStatus == PublicationStatus.PENDING_REVIEW) {
                    OutlinedButton(
                        onClick = onApproveStaging,
                        modifier = Modifier.weight(1f).testTag("admin_approve_staging_${app.id}"),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                    ) {
                        Text("Approve", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = onApprove,
                    modifier = Modifier.weight(1.2f).testTag("admin_approve_publish_${app.id}"),
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Publish", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onRequestChanges,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    Icon(imageVector = Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Changes", fontSize = 11.sp)
                }
                Button(
                    onClick = onReject,
                    modifier = Modifier.weight(0.9f),
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskRose, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    Icon(imageVector = Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Reject", fontSize = 11.sp)
                }
            }
        }
    }
}
