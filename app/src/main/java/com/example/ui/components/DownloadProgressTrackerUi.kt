package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DownloadForOffline
import com.example.data.installer.ApkDownloadTaskSnapshot
import com.example.data.installer.ApkPreparationStage
import com.example.data.installer.DownloadInstallState
import com.example.data.model.InstallationRecord
import com.example.data.model.StoreApp
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApkPreparationProgressCard(
    snapshot: ApkDownloadTaskSnapshot,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onInstallPrepared: () -> Unit,
    onHeaderClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val accentColor = when (snapshot.stage) {
        ApkPreparationStage.READY_FOR_INSTALL,
        ApkPreparationStage.COMPLETED -> MoonAskEmerald
        ApkPreparationStage.PAUSED -> MoonAskAmber
        ApkPreparationStage.FAILED,
        ApkPreparationStage.CANCELLED -> MoonAskRose
        ApkPreparationStage.VERIFYING_INTEGRITY,
        ApkPreparationStage.STAGING_FILE_PROVIDER,
        ApkPreparationStage.INSTALLING -> MoonAskBluePrimary
        else -> MoonAskCyanAccent
    }

    val animatedProgress by animateFloatAsState(
        targetValue = snapshot.progress.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 280f),
        label = "ApkDownloadProgressAnim"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("apk_preparation_progress_card_${snapshot.appId}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            accentColor.copy(alpha = 0.10f),
                            Color.Transparent
                        )
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Icon + App Name + Stage Badge + Percentage
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (onHeaderClick != null) Modifier.clickable { onHeaderClick() } else Modifier),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (snapshot.iconUrl.isNotBlank()) {
                        AppIconImage(
                            iconUrl = snapshot.iconUrl,
                            appName = snapshot.appName,
                            size = 44.dp,
                            cornerRadius = 12.dp
                        )
                    } else {
                        Icon(
                            imageVector = when (snapshot.stage) {
                                ApkPreparationStage.READY_FOR_INSTALL -> Icons.Default.InstallMobile
                                ApkPreparationStage.COMPLETED -> Icons.Default.CheckCircle
                                ApkPreparationStage.VERIFYING_INTEGRITY -> Icons.Default.VerifiedUser
                                ApkPreparationStage.STAGING_FILE_PROVIDER -> Icons.Default.FolderZip
                                ApkPreparationStage.FAILED, ApkPreparationStage.CANCELLED -> Icons.Default.ErrorOutline
                                else -> Icons.Default.CloudDownload
                            },
                            contentDescription = snapshot.stage.label,
                            tint = accentColor,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.appName.ifBlank { snapshot.packageName },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = snapshot.statusDetail.ifBlank { snapshot.stage.label },
                        style = MaterialTheme.typography.labelSmall,
                        color = accentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("apk_tracker_status_detail")
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = when (snapshot.stage) {
                            ApkPreparationStage.READY_FOR_INSTALL -> "Ready"
                            ApkPreparationStage.COMPLETED -> "Done"
                            ApkPreparationStage.FAILED -> "Error"
                            ApkPreparationStage.CANCELLED -> "Stopped"
                            else -> "${snapshot.progressPercent}%"
                        },
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("apk_tracker_percent_badge"),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = accentColor
                    )
                }
            }

            // 5-Step Preparation Pipeline Rail
            PreparationMilestoneRail(currentStep = snapshot.stage.stepIndex, accentColor = accentColor)

            // Progress Bar
            if (snapshot.stage == ApkPreparationStage.QUEUED ||
                snapshot.stage == ApkPreparationStage.RESOLVING_SOURCE ||
                snapshot.stage == ApkPreparationStage.VERIFYING_INTEGRITY ||
                snapshot.stage == ApkPreparationStage.STAGING_FILE_PROVIDER ||
                snapshot.stage == ApkPreparationStage.INSTALLING ||
                (snapshot.stage == ApkPreparationStage.DOWNLOADING && snapshot.totalBytes <= 0L)
            ) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .testTag("apk_tracker_progress_bar"),
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.18f)
                )
            } else {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .testTag("apk_tracker_progress_bar"),
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.18f)
                )
            }

            // Transfer Metrics & Metadata Chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val transferText = snapshot.formattedTransferBytes()
                if (transferText.isNotBlank()) {
                    TelemetryChip(
                        text = transferText,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val speedText = snapshot.formattedSpeed()
                if (speedText.isNotBlank() && snapshot.stage == ApkPreparationStage.DOWNLOADING) {
                    TelemetryChip(
                        text = speedText,
                        color = MoonAskCyanAccent
                    )
                }
                val etaText = snapshot.formattedEta()
                if (etaText.isNotBlank() && snapshot.stage == ApkPreparationStage.DOWNLOADING) {
                    TelemetryChip(
                        text = etaText,
                        color = MoonAskCyanAccent
                    )
                }
                if (snapshot.networkType.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (snapshot.networkType.contains("Wi-Fi", ignoreCase = true)) {
                                    Icons.Default.Wifi
                                } else {
                                    Icons.Default.SignalCellularAlt
                                },
                                contentDescription = snapshot.networkType,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = snapshot.networkType,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (snapshot.sha256Verified) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MoonAskEmerald.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = "SHA-256 Verified",
                                tint = MoonAskEmerald,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "SHA-256 Verified",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MoonAskEmerald
                            )
                        }
                    }
                }
                if (snapshot.storagePath.isNotBlank()) {
                    TelemetryChip(
                        text = "Vault: ${snapshot.storagePath.substringAfterLast('/')}",
                        color = MoonAskBluePrimary
                    )
                }
            }

            if (!snapshot.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MoonAskRose.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MoonAskRose.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = snapshot.errorMessage,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MoonAskRose
                    )
                }
            }

            // Interactive Action Controls (48dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (snapshot.stage) {
                    ApkPreparationStage.DOWNLOADING -> {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("apk_tracker_pause_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause Download", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("apk_tracker_cancel_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel Download", tint = MoonAskRose, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel", color = MoonAskRose, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    ApkPreparationStage.PAUSED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("apk_tracker_resume_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume Download", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Resume", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("apk_tracker_cancel_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel Download", tint = MoonAskRose, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel", color = MoonAskRose, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    ApkPreparationStage.READY_FOR_INSTALL -> {
                        Button(
                            onClick = onInstallPrepared,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("apk_tracker_install_prepared_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskEmerald, contentColor = Color.White)
                        ) {
                            Icon(Icons.Default.InstallMobile, contentDescription = "Install Prepared APK", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Install Prepared APK", fontWeight = FontWeight.Bold)
                        }
                    }
                    ApkPreparationStage.FAILED, ApkPreparationStage.CANCELLED -> {
                        if (snapshot.canRetry) {
                            Button(
                                onClick = onRetry,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("apk_tracker_retry_button"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary, contentColor = Color.White)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Retry Download", modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry Download", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    ApkPreparationStage.QUEUED,
                    ApkPreparationStage.RESOLVING_SOURCE,
                    ApkPreparationStage.VERIFYING_INTEGRITY,
                    ApkPreparationStage.STAGING_FILE_PROVIDER -> {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("apk_tracker_cancel_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel Preparation", tint = MoonAskRose, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel", color = MoonAskRose, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun PreparationMilestoneRail(currentStep: Int, accentColor: Color) {
    val steps = listOf(
        1 to "Resolve",
        2 to "Download",
        3 to "Verify",
        4 to "Stage",
        5 to "Ready"
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        steps.forEach { (stepNumber, label) ->
            val reached = currentStep >= stepNumber
            val active = currentStep == stepNumber
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (active) 10.dp else 8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                reached -> accentColor
                                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                            }
                        )
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = label,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (reached) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TelemetryChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun FloatingDownloadTrackerPill(
    tasks: List<ApkDownloadTaskSnapshot>,
    onOpenQueue: () -> Unit,
    onPauseResume: (ApkDownloadTaskSnapshot) -> Unit,
    onInstallPrepared: (ApkDownloadTaskSnapshot) -> Unit,
    onCancel: (ApkDownloadTaskSnapshot) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryTask = tasks.firstOrNull { it.stage.isActive }
        ?: tasks.firstOrNull { it.stage == ApkPreparationStage.READY_FOR_INSTALL || it.stage == ApkPreparationStage.PAUSED }
        ?: tasks.firstOrNull()

    AnimatedVisibility(
        visible = primaryTask != null,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = modifier
    ) {
        if (primaryTask != null) {
            val activeCount = tasks.count { !it.stage.isTerminal }
            val accent = when (primaryTask.stage) {
                ApkPreparationStage.READY_FOR_INSTALL -> MoonAskEmerald
                ApkPreparationStage.PAUSED -> MoonAskAmber
                ApkPreparationStage.FAILED -> MoonAskRose
                else -> MoonAskCyanAccent
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenQueue() }
                    .testTag("floating_download_tracker_pill"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.48f))
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIconImage(
                            iconUrl = primaryTask.iconUrl,
                            appName = primaryTask.appName,
                            size = 40.dp,
                            cornerRadius = 10.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = primaryTask.appName,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (activeCount > 1) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MoonAskBluePrimary.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "+${activeCount - 1} more",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MoonAskBluePrimary
                                        )
                                    }
                                }
                            }
                            val subtitle = buildString {
                                append(primaryTask.stage.label)
                                if (primaryTask.stage == ApkPreparationStage.DOWNLOADING) {
                                    append(" ${primaryTask.progressPercent}%")
                                    val speed = primaryTask.formattedSpeed()
                                    if (speed.isNotBlank()) append(" • $speed")
                                    val eta = primaryTask.formattedEta()
                                    if (eta.isNotBlank()) append(" • $eta")
                                } else if (primaryTask.stage == ApkPreparationStage.READY_FOR_INSTALL) {
                                    append(" • Tap Install")
                                }
                            }
                            Text(
                                text = subtitle,
                                fontSize = 11.sp,
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (primaryTask.stage == ApkPreparationStage.READY_FOR_INSTALL) {
                            IconButton(
                                onClick = { onInstallPrepared(primaryTask) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("floating_tracker_install_button")
                            ) {
                                Icon(Icons.Default.InstallMobile, contentDescription = "Install Prepared APK", tint = MoonAskEmerald)
                            }
                        } else if (primaryTask.stage == ApkPreparationStage.DOWNLOADING || primaryTask.stage == ApkPreparationStage.PAUSED) {
                            IconButton(
                                onClick = { onPauseResume(primaryTask) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("floating_tracker_pause_resume_button")
                            ) {
                                Icon(
                                    imageVector = if (primaryTask.stage == ApkPreparationStage.PAUSED) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = if (primaryTask.stage == ApkPreparationStage.PAUSED) "Resume" else "Pause",
                                    tint = accent
                                )
                            }
                        }

                        IconButton(
                            onClick = { onCancel(primaryTask) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("floating_tracker_cancel_button")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    if (primaryTask.stage == ApkPreparationStage.DOWNLOADING && primaryTask.totalBytes > 0L) {
                        LinearProgressIndicator(
                            progress = { primaryTask.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = accent
                        )
                    } else if (primaryTask.stage == ApkPreparationStage.READY_FOR_INSTALL) {
                        LinearProgressIndicator(
                            progress = { 1f },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = MoonAskEmerald
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = accent
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TopHeaderDownloadsIndicator(
    tasks: List<ApkDownloadTaskSnapshot>,
    installStates: Map<String, DownloadInstallState> = emptyMap(),
    recentlyInstalledCount: Int = 0,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTasks = tasks.filter {
        it.stage.isActive ||
            it.stage == ApkPreparationStage.READY_FOR_INSTALL ||
            it.stage == ApkPreparationStage.PAUSED
    }
    val hasActiveFromStates = installStates.values.any {
        it is DownloadInstallState.Downloading ||
            it is DownloadInstallState.CheckingFile ||
            it is DownloadInstallState.VerifyingChecksum ||
            it is DownloadInstallState.ReadyToInstall ||
            it is DownloadInstallState.Installing
    }
    val isDownloading = activeTasks.isNotEmpty() || hasActiveFromStates
    val primaryTask = activeTasks.firstOrNull { it.stage == ApkPreparationStage.DOWNLOADING }
        ?: activeTasks.firstOrNull()
    val stateProgress = installStates.values
        .filterIsInstance<DownloadInstallState.Downloading>()
        .firstOrNull()?.progress
    val displayProgress = (primaryTask?.progress ?: stateProgress ?: 0f).coerceIn(0f, 1f)
    val pct = (displayProgress * 100f).toInt().coerceIn(0, 100)

    if (isDownloading) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .minimumInteractiveComponentSize()
                .testTag("header_downloads_indicator"),
            shape = RoundedCornerShape(16.dp),
            color = MoonAskCyanAccent.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.55f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier.size(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (displayProgress > 0f && displayProgress < 1f) {
                        CircularProgressIndicator(
                            progress = { displayProgress },
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.2.dp,
                            color = MoonAskCyanAccent
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.2.dp,
                            color = MoonAskCyanAccent
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = "Active APK Downloads",
                        tint = MoonAskCyanAccent,
                        modifier = Modifier.size(11.dp)
                    )
                }
                Text(
                    text = if (activeTasks.size > 1) "${activeTasks.size} • $pct%" else "$pct%",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MoonAskCyanAccent,
                    maxLines = 1
                )
            }
        }
    } else {
        IconButton(
            onClick = onClick,
            modifier = modifier
                .minimumInteractiveComponentSize()
                .testTag("header_downloads_indicator")
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    imageVector = Icons.Default.DownloadForOffline,
                    contentDescription = "Downloads & Installed Apps",
                    tint = MaterialTheme.colorScheme.onSurface
                )
                if (recentlyInstalledCount > 0) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(MoonAskEmerald)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadManagerModalSheet(
    tasks: List<ApkDownloadTaskSnapshot>,
    onDismiss: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (ApkDownloadTaskSnapshot) -> Unit,
    onInstallPrepared: (String) -> Unit,
    onClearFinished: () -> Unit,
    onOpenAppDetails: (String) -> Unit,
    recentlyInstalled: List<InstallationRecord> = emptyList(),
    appsByIdOrPkg: List<StoreApp> = emptyList(),
    onOpenInstalledApp: (String) -> Unit = {},
    onUninstallInstalledApp: (String) -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val recentInstalls = recentlyInstalled
        .filter { it.packageName.isNotBlank() && it.status != "UNINSTALLED" }
        .sortedByDescending { it.updatedAt }
        .take(10)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("download_manager_modal_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Downloads & Installed Apps",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "MoonAsk Cloud Vault • Live Transfer Queue & Device Installs",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (tasks.any { it.stage.isTerminal }) {
                    TextButton(
                        onClick = onClearFinished,
                        modifier = Modifier.testTag("download_manager_clear_finished")
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (tasks.isEmpty() && recentInstalls.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp)
                        .testTag("download_manager_empty_state"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DownloadDone,
                        contentDescription = null,
                        tint = MoonAskCyanAccent,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = "No active APK downloads",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = "Tap Install on any app to track live download progress and recently installed apps here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    if (tasks.isNotEmpty()) {
                        item(key = "header_active_downloads") {
                            Text(
                                text = "Active & Recent Downloads (${tasks.size})",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MoonAskCyanAccent
                            )
                        }
                        items(tasks, key = { "task_${it.appId}" }) { task ->
                            ApkPreparationProgressCard(
                                snapshot = task,
                                onPause = { onPause(task.appId) },
                                onResume = { onResume(task.appId) },
                                onCancel = { onCancel(task.appId) },
                                onRetry = { onRetry(task) },
                                onInstallPrepared = { onInstallPrepared(task.appId) },
                                onHeaderClick = { onOpenAppDetails(task.appId) }
                            )
                        }
                    } else {
                        item(key = "no_active_downloads_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DownloadDone,
                                        contentDescription = null,
                                        tint = MoonAskCyanAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "No active APK downloads right now.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (recentInstalls.isNotEmpty()) {
                        item(key = "header_recent_installs") {
                            Column {
                                if (tasks.isNotEmpty()) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                }
                                Text(
                                    text = "Recently Installed Apps (${recentInstalls.size})",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MoonAskEmerald
                                )
                            }
                        }
                        items(recentInstalls, key = { "inst_${it.packageName}" }) { record ->
                            val catalogApp = appsByIdOrPkg.find {
                                it.id == record.appId || it.packageName == record.packageName
                            }
                            RecentInstalledAppRow(
                                record = record,
                                iconUrl = catalogApp?.iconUrl ?: "",
                                displayName = catalogApp?.name ?: record.appName.ifBlank { record.packageName },
                                onOpenDetails = {
                                    if (catalogApp != null) onOpenAppDetails(catalogApp.id)
                                },
                                onOpenApp = { onOpenInstalledApp(record.packageName) },
                                onUninstall = { onUninstallInstalledApp(record.packageName) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentInstalledAppRow(
    record: InstallationRecord,
    iconUrl: String,
    displayName: String,
    onOpenDetails: () -> Unit,
    onOpenApp: () -> Unit,
    onUninstall: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenDetails() }
            .testTag("recent_installed_row_${record.packageName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconImage(
                iconUrl = iconUrl,
                appName = displayName,
                size = 40.dp,
                cornerRadius = 10.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "v${record.installedVersionName.ifBlank { "1.0" }} • ${record.status}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MoonAskEmerald,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            OutlinedButton(
                onClick = onOpenApp,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("recent_installed_open_${record.packageName}"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("Open", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(
                onClick = onUninstall,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("recent_installed_uninstall_${record.packageName}")
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Uninstall $displayName",
                    tint = MoonAskRose
                )
            }
        }
    }
}
