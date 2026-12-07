package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import android.os.Build
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.ApkPreparationStage
import com.example.data.installer.DownloadInstallState
import com.example.data.installer.InstallErrorType
import com.example.data.installer.NetworkDataMonitor
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.StoreApp
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import kotlinx.coroutines.launch

/**
 * 6-Step Installation Dialog matching user specification:
 * 1. Tap Install (Triggered from outside)
 * 2. Downloading (Circular progress, %, MB data usage, Cancel button)
 * 3. Verifying (Glowing shield, "Download completed and verified!")
 * 4. Install on Android (PackageInstaller confirmation card)
 * 5. Installation... (Linear progress, Android mascot icon, "Please wait...")
 * 6. Successfully Installed! (Green checkmark, "Open" and "Done" buttons)
 */
@Composable
fun AppInstallFlowDialog(
    app: StoreApp,
    installerManager: PackageInstallerManager,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val installStates by installerManager.installState.collectAsState()
    val currentState = installStates[app.id] ?: installerManager.getStateForApp(app.id)

    // Trigger installation if not already started
    LaunchedEffect(app.id) {
        val snap = ApkDownloadRegistry.getSnapshot(app.id)
        val alreadyPreparing = snap != null && (snap.stage.isActive || snap.stage == ApkPreparationStage.READY_FOR_INSTALL)
        if (currentState is DownloadInstallState.Idle && !alreadyPreparing) {
            installerManager.downloadAndInstall(app)
        }
    }

    // Automatically hand off verified APKs to Android PackageInstaller once ReadyToInstall is reached
    LaunchedEffect(currentState) {
        when {
            currentState is DownloadInstallState.ReadyToInstall -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || installerManager.canRequestPackageInstalls()) {
                    installerManager.confirmReadyInstall(app.id, app.packageName)
                }
            }
            currentState is DownloadInstallState.PromptingInstaller &&
                (currentState.confirmIntent != null || currentState.apkUri != null) &&
                !currentState.confirmLaunched -> {
                installerManager.launchPendingConfirmation(context, app.id, app.packageName, forceRelaunch = false)
            }
        }
    }

    Dialog(
        onDismissRequest = {
            if (currentState is DownloadInstallState.Installed || currentState is DownloadInstallState.Idle || currentState is DownloadInstallState.Error) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = currentState is DownloadInstallState.Installed || currentState is DownloadInstallState.Idle,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(16.dp)
                .testTag("app_install_flow_dialog"),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Header Row with Step Indicator & Close Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val stepNumber = when (currentState) {
                        is DownloadInstallState.CheckingFile, is DownloadInstallState.UsingOriginalApk,
                        is DownloadInstallState.Preparing, is DownloadInstallState.Downloading -> 2
                        is DownloadInstallState.VerifyingChecksum, is DownloadInstallState.ReadyToInstall -> 3
                        is DownloadInstallState.PromptingInstaller -> 4
                        is DownloadInstallState.Installing -> 5
                        is DownloadInstallState.Installed -> 6
                        else -> 1
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MoonAskBluePrimary.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = "Step $stepNumber of 6",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MoonAskBluePrimary
                        )
                    }

                    IconButton(
                        onClick = {
                            if (currentState is DownloadInstallState.Downloading) {
                                installerManager.cancelDownload(app.id)
                            }
                            onDismiss()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // App Icon & Name Header
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (app.iconUrl.isNotBlank()) {
                        AsyncImage(
                            model = app.iconUrl,
                            contentDescription = app.name,
                            modifier = Modifier.size(76.dp),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Android,
                            contentDescription = null,
                            tint = MoonAskBluePrimary,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = app.name,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(20.dp))

                // Step-by-Step Interactive Content
                when (currentState) {
                    is DownloadInstallState.CheckingFile -> {
                        CircularProgressIndicator(
                            color = MoonAskBluePrimary,
                            modifier = Modifier.size(54.dp),
                            strokeWidth = 4.dp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = currentState.message.ifBlank { "Checking file..." },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    is DownloadInstallState.UsingOriginalApk -> {
                        CircularProgressIndicator(
                            color = MoonAskEmerald,
                            modifier = Modifier.size(54.dp),
                            strokeWidth = 4.dp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = currentState.message.ifBlank { "Using original APK..." },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MoonAskEmerald,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Reading verified file directly on your phone without re-downloading",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    is DownloadInstallState.Preparing -> {
                        CircularProgressIndicator(
                            color = MoonAskBluePrimary,
                            modifier = Modifier.size(54.dp),
                            strokeWidth = 4.dp
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Preparing secure APK download...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // STEP 2: DOWNLOADING (Visual Linear & Circular progress, %, MB data usage, Cancel button)
                    is DownloadInstallState.Downloading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MoonAskCyanAccent.copy(alpha = 0.15f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FileDownload,
                                        contentDescription = null,
                                        tint = MoonAskCyanAccent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "MoonAsk Cloud Vault",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MoonAskCyanAccent
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Large Percentage Display
                        val percentageInt = (currentState.progress * 100).toInt().coerceIn(0, 100)
                        Text(
                            text = "$percentageInt%",
                            fontSize = 38.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MoonAskCyanAccent,
                            letterSpacing = (-1).sp
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // Prominent Visual Linear Progress Bar with Rounded Ends
                        LinearProgressIndicator(
                            progress = { currentState.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .testTag("download_linear_progress_bar"),
                            color = MoonAskCyanAccent,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        // Consumed Data & Network Mode Card
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (currentState.networkType.contains("Wi-Fi", ignoreCase = true)) Icons.Default.Wifi else Icons.Default.SignalCellularAlt,
                                        contentDescription = null,
                                        tint = MoonAskCyanAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = currentState.networkType,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                val dataUsage = NetworkDataMonitor.formatProgressSummary(
                                    currentState.downloadedBytes,
                                    currentState.totalBytes,
                                    currentState.networkType
                                )
                                Text(
                                    text = if (currentState.speedText.isNotBlank()) "$dataUsage • ${currentState.speedText}" else dataUsage,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "Streaming verified APK from MoonAsk Cloud Storage",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        OutlinedButton(
                            onClick = {
                                installerManager.cancelDownload(app.id)
                                onDismiss()
                            },
                            modifier = Modifier
                                .fillMaxWidth(0.6f)
                                .height(44.dp)
                                .testTag("cancel_download_button"),
                            shape = RoundedCornerShape(22.dp)
                        ) {
                            Text("Cancel", fontWeight = FontWeight.Bold)
                        }
                    }

                    // STEP 3: VERIFYING / READY TO INSTALL
                    is DownloadInstallState.VerifyingChecksum -> {
                        Text(
                            text = "Verifying APK...",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MoonAskBluePrimary
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(64.dp),
                            color = MoonAskCyanAccent,
                            strokeWidth = 5.dp
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = currentState.stageText,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    is DownloadInstallState.ReadyToInstall -> {
                        Text(
                            text = "Ready to Install",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MoonAskEmerald
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            MoonAskEmerald.copy(alpha = 0.35f),
                                            MoonAskBluePrimary.copy(alpha = 0.15f),
                                            Color.Transparent
                                        )
                                    )
                                )
                                .border(2.dp, MoonAskEmerald, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = "Security Verified",
                                tint = MoonAskEmerald,
                                modifier = Modifier.size(52.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MoonAskEmerald,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Download completed & verified!",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = MoonAskEmerald
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "SHA-256 & signing certificate verified",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { installerManager.confirmReadyInstall(app.id, app.packageName) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald)
                        ) {
                            Text("Install Now", fontWeight = FontWeight.Bold)
                        }
                    }

                    // STEP 4: INSTALL ON ANDROID (System package installer prompt card)
                    is DownloadInstallState.PromptingInstaller -> {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Android,
                                    contentDescription = null,
                                    tint = MoonAskEmerald,
                                    modifier = Modifier.size(36.dp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Install on Android",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Do you want to install ${app.name}?",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(16.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            installerManager.resetState(app.id)
                                            onDismiss()
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Cancel")
                                    }
                                    Button(
                                        onClick = {
                                            installerManager.launchPendingConfirmation(context, app.id, app.packageName)
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                                    ) {
                                        Text("Install")
                                    }
                                }
                            }
                        }
                    }

                    // STEP 5: INSTALLATION... (Linear progress bar, Android green bot, "Please wait...")
                    is DownloadInstallState.Installing -> {
                        Text(
                            text = "Installing...",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MoonAskBluePrimary
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = MoonAskCyanAccent,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Green Android Mascot
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(MoonAskEmerald.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Android,
                                contentDescription = "Android Robot",
                                tint = MoonAskEmerald,
                                modifier = Modifier.size(38.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "Please wait...",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Processing PackageInstaller session on device",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }

                    // STEP 6: CONFIRMED INSTALLED VIA PACKAGE MANAGER! (Checkmark, "Open", and "Done" buttons)
                    is DownloadInstallState.Installed -> {
                        val confirmedInstalled = installerManager.isAppInstalled(app.packageName)
                        if (confirmedInstalled) {
                            // Glowing Green Circular Checkmark
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .clip(CircleShape)
                                    .background(MoonAskEmerald.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Installed",
                                    tint = MoonAskEmerald,
                                    modifier = Modifier.size(72.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "App installed successfully!",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = "${app.name} is now installed and ready to launch.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            // Big Prominent Blue "Open" Button
                            Button(
                                onClick = {
                                    installerManager.openInstalledAppWithFeedback(context, app.packageName, app.name)
                                    onDismiss()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("modal_open_app_button"),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MoonAskBluePrimary,
                                    contentColor = Color.White
                                ),
                                elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp)
                            ) {
                                Icon(
                                    imageVector = androidx.compose.material.icons.Icons.AutoMirrored.Filled.Launch,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Open",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(84.dp)
                                    .clip(CircleShape)
                                    .background(MoonAskAmber.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Installation unconfirmed",
                                    tint = MoonAskAmber,
                                    modifier = Modifier.size(48.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "Installation not confirmed on device",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                color = MoonAskAmber,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = "Android PackageManager does not show ${app.packageName} installed yet. Tap Retry to reinstall.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(20.dp))

                            Button(
                                onClick = {
                                    installerManager.resetState(app.id)
                                    scope.launch {
                                        installerManager.downloadAndInstall(app)
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("modal_unconfirmed_retry_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MoonAskAmber,
                                    contentColor = Color.Black
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Verify / Retry Install", fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // "Done" Button
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("modal_done_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Done", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    is DownloadInstallState.Error -> {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Error",
                            tint = Color.Red,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Installation Notice",
                            fontWeight = FontWeight.Bold,
                            color = Color.Red
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = currentState.message,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (currentState.errorType == InstallErrorType.USER_CANCELLED) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Installation was cancelled before completion.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Close")
                            }
                            if (currentState.errorType == InstallErrorType.INSTALL_PERMISSION_REQUIRED) {
                                Button(
                                    onClick = { installerManager.openUnknownAppSourcesSettings(app.id) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                                ) {
                                    Text("Settings", fontWeight = FontWeight.Bold)
                                }
                            } else if (currentState.canRetry) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            installerManager.downloadAndInstall(app)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    else -> {
                        Button(
                            onClick = {
                                scope.launch {
                                    installerManager.downloadAndInstall(app)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Install Now")
                        }
                    }
                }
            }
        }
    }
}
