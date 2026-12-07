package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.AppReel
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.ui.components.ReelsFeed
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReelsScreen(
    repository: StoreRepository,
    installerManager: PackageInstallerManager? = null,
    initialReelId: String? = null,
    onAppClick: (String) -> Unit,
    onInstallApp: ((StoreApp) -> Unit)? = null,
    onChannelClick: (String) -> Unit = {}
) {
    val reels by repository.reels.collectAsState()
    val isReelsLoading by repository.isReelsLoading.collectAsState()
    val reelsSyncError by repository.reelsSyncError.collectAsState()
    val reelCommentsMap by repository.reelComments.collectAsState()
    val currentUser by repository.currentUser.collectAsState()

    val visibleReels = remember(reels, currentUser?.uid) {
        val uid = currentUser?.uid.orEmpty()
        reels.filter { reel ->
            val st = reel.status.uppercase()
            st in setOf("PUBLISHED", "APPROVED", "") ||
                (uid.isNotBlank() && reel.creatorUid == uid) ||
                repository.isVerifiedSuperAdminActive()
        }
    }

    var showCommentsSheet by remember { mutableStateOf(false) }
    var currentReelForComments by remember { mutableStateOf<AppReel?>(null) }

    LaunchedEffect(showCommentsSheet, currentReelForComments?.id) {
        val reelId = currentReelForComments?.id
        if (showCommentsSheet && !reelId.isNullOrBlank()) {
            repository.loadReelComments(reelId)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("reels_screen")
    ) {
        when {
            visibleReels.isEmpty() && isReelsLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("reels_screen_loading"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MoonAskCyanAccent)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Loading MoonAsk Reels...", color = Color.White, fontSize = 14.sp)
                    }
                }
            }

            visibleReels.isEmpty() && !reelsSyncError.isNullOrBlank() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                        .testTag("reels_screen_error"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MoonAskAmber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, MoonAskAmber.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Could not load Reels",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = reelsSyncError.orEmpty(),
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedButton(
                                onClick = { repository.refreshReelsFromFirestore() },
                                border = BorderStroke(1.dp, MoonAskCyanAccent)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.discover_reels_sync_retry), color = MoonAskCyanAccent)
                            }
                        }
                    }
                }
            }

            visibleReels.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                        .testTag("reels_screen_empty"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.VideoLibrary,
                            contentDescription = null,
                            tint = MoonAskCyanAccent,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.discover_reels_empty),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Publish a short vertical preview video from a creator channel or the Developer Portal.",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { repository.refreshReelsFromFirestore() },
                            colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync Reels", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            else -> {
                // High-performance vertical scrolling ReelsFeed with automatic center playback
                ReelsFeed(
                    reels = visibleReels,
                    initialReelId = initialReelId,
                    onLikeClick = { id -> repository.toggleLikeReel(id) },
                    onCommentClick = { reel ->
                        currentReelForComments = reel
                        showCommentsSheet = true
                    },
                    onAppClick = onAppClick,
                    onInstallApp = { targetApp ->
                        onInstallApp?.invoke(targetApp)
                    },
                    installerManager = installerManager,
                    onChannelClick = onChannelClick,
                    onReelViewed = { id -> repository.recordReelView(id) },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Top Floating Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 40.dp, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "MoonAsk Reels",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.Black.copy(alpha = 0.55f)
            ) {
                Text(
                    text = if (visibleReels.isNotEmpty()) "${visibleReels.size} Previews" else "Auto-Play Demos",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    color = MoonAskCyanAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    // Comments Bottom Sheet (backed by Firestore reels/{reelId}/comments)
    val commentReel = currentReelForComments
    if (showCommentsSheet && commentReel != null) {
        val sheetState = rememberModalBottomSheetState()
        val comments = reelCommentsMap[commentReel.id].orEmpty()
        var newCommentText by remember { mutableStateOf("") }

        val focusManager = LocalFocusManager.current
        DisposableEffect(Unit) {
            onDispose {
                focusManager.clearFocus()
            }
        }

        ModalBottomSheet(
            onDismissRequest = {
                focusManager.clearFocus()
                showCommentsSheet = false
            },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Comments (${comments.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (comments.isEmpty()) {
                    Text(
                        text = "No comments yet. Be the first to share feedback on this app preview.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    ) {
                        items(comments, key = { it.id }) { comment ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(MoonAskBluePrimary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = comment.authorName.take(1).uppercase().ifBlank { "M" },
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(comment.authorName, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text(comment.text, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newCommentText,
                        onValueChange = { newCommentText = it },
                        placeholder = { Text("Add a comment...") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reel_comment_input"),
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            if (newCommentText.isNotBlank()) {
                                repository.addReelComment(commentReel.id, newCommentText)
                                newCommentText = ""
                            }
                        },
                        modifier = Modifier.testTag("reel_comment_post_btn")
                    ) {
                        Text("Post")
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
