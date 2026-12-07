package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AdminRecord
import com.example.data.model.AppReview
import com.example.data.model.DownloadRecord
import com.example.data.repository.StoreRepository
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose

@Composable
fun AdminSearchAndFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    filters: List<String>,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    searchTag: String
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text(placeholder, fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(searchTag)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            filters.forEach { filter ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(filter.replace('_', ' '), fontSize = 10.sp, fontWeight = FontWeight.SemiBold) }
                )
            }
        }
    }
}

@Composable
fun AdminReviewModerationCard(
    review: AppReview,
    appName: String,
    onDeleteReview: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_review_card_${review.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$appName • ${review.authorName}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Star, contentDescription = null, tint = MoonAskAmber, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "${review.rating}/5",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoonAskAmber
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDeleteReview,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(36.dp)
                        .testTag("admin_delete_review_${review.id}")
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Review", tint = MoonAskRose, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete", fontSize = 11.sp, color = MoonAskRose, fontWeight = FontWeight.Bold)
                }
            }
            if (review.comment.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(review.comment, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun AdminDownloadTelemetryCard(downloadHistory: List<DownloadRecord>) {
    val totalCount = downloadHistory.size
    val verifiedCount = downloadHistory.count { it.signatureVerified || it.status == "COMPLETED" }
    val rejectedCount = downloadHistory.count {
        it.status.contains("REJECT", ignoreCase = true) ||
            it.status.contains("CONFLICT", ignoreCase = true) ||
            it.status.contains("FAILED", ignoreCase = true)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_download_telemetry_card"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("APK Download & Signature Verification Telemetry", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Text(
                text = "Recorded Sessions: $totalCount • Signature Verified: $verifiedCount • Halted/Tampered: $rejectedCount",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            downloadHistory.take(4).forEach { rec ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text(
                            text = "${rec.packageName} • v${rec.versionName} • ${rec.status}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (rec.status.contains("REJECT", true) || rec.status.contains("FAILED", true)) MoonAskRose else MoonAskEmerald
                        )
                        if (rec.signingCertSha256.isNotBlank()) {
                            Text(
                                text = "Signer SHA-256: ${rec.signingCertSha256.take(32)}...",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminRbacPolicyBanner(
    authorizedEmail: String,
    adminCount: Int,
    onRefreshAdmins: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_rbac_policy_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MoonAskAmber, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text("Strict RBAC & /admin Route Guard", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = "Authorized: ${StoreRepository.SUPER_ADMIN_EMAIL} & ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL}",
                            fontSize = 11.sp,
                            color = MoonAskEmerald,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                OutlinedButton(
                    onClick = onRefreshAdmins,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("admin_refresh_rbac_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Refresh", fontSize = 11.sp)
                }
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = MoonAskAmber, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Active Session: $authorizedEmail",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Admin Access Policy: Super Admin actions, user moderation, and store configuration updates require a verified Super Admin email (${StoreRepository.SUPER_ADMIN_EMAIL} or ${StoreRepository.SECONDARY_SUPER_ADMIN_EMAIL}) and an active connected Super Admin session.",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Directory Records Loaded: $adminCount",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoonAskCyanAccent
                    )
                }
            }
        }
    }
}

@Composable
fun AdminRecordDirectoryCard(record: AdminRecord) {
    val isPrimary = StoreRepository.isSuperAdminEmail(record.email)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_rbac_record_${record.uid}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = if (record.active && !record.revoked) MoonAskEmerald else MoonAskRose,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(record.email.ifBlank { record.uid }, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = (if (isPrimary) MoonAskAmber else MoonAskBluePrimary).copy(alpha = 0.18f)
                ) {
                    Text(
                        text = record.role.ifBlank { "SUPER_ADMIN" },
                        color = if (isPrimary) MoonAskAmber else MoonAskBluePrimary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = "UID: ${record.uid} • Status: ${if (record.active && !record.revoked) "ACTIVE" else "REVOKED"} • Granted by: ${record.grantedBy}",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (record.permissions.isNotEmpty()) {
                Text(
                    text = "Permissions: ${record.permissions.joinToString(", ")}",
                    fontSize = 10.sp,
                    color = MoonAskCyanAccent
                )
            }
        }
    }
}
