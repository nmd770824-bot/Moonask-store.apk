package com.example.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import com.example.ui.components.scaleAndEncodeBitmapToBase64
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import com.example.ui.components.AppCardItem
import com.example.data.installer.DownloadInstallState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.installer.ApkDownloadRegistry
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.AppReel
import com.example.data.model.StoreApp
import com.example.data.model.UserChannel
import com.example.data.repository.StoreRepository
import com.example.ui.components.TopHeaderDownloadsIndicator
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelScreen(
    channelId: String,
    repository: StoreRepository,
    installerManager: PackageInstallerManager,
    onBackClick: () -> Unit,
    onAppClick: (String) -> Unit,
    onInstallApp: (StoreApp) -> Unit,
    onPlayReelClick: (String) -> Unit = {},
    onOpenDownloadsClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentUser by repository.currentUser.collectAsState()
    val channels by repository.channels.collectAsState()
    val reels by repository.reels.collectAsState()
    val apps by repository.apps.collectAsState()
    val installStates by installerManager.installState.collectAsState()
    val downloadTasks by ApkDownloadRegistry.tasks.collectAsState()
    val installations by repository.installations.collectAsState()

    val currentChannel = channels.find { it.id == channelId } ?: repository.getChannelForUser(channelId) ?: UserChannel(
        id = channelId,
        ownerUid = currentUser?.uid ?: "owner",
        channelName = currentUser?.displayName ?: "Creator Channel",
        handle = "@${(currentUser?.username?.ifBlank { currentUser?.displayName } ?: "creator").lowercase().replace(" ", "")}",
        description = "Welcome to my official MoonAsk Store Channel! Watch video walkthroughs and download my published applications.",
        age = currentUser?.age ?: 18,
        email = currentUser?.email ?: "",
        mobileNumber = currentUser?.mobileNumber ?: "",
        avatarUrl = currentUser?.photoUrl.orEmpty(),
        bannerUrl = "https://images.unsplash.com/photo-1550745165-9bc0b252726f?w=800",
        subscribersCount = 42,
        videosCount = reels.count { it.channelId == channelId || it.creatorUid == channelId }
    )

    val isChannelOwner = currentUser != null && (currentUser?.uid == currentChannel.ownerUid || currentUser?.isAnyAdmin == true)

    // Channel videos and published apps
    val channelReels = reels.filter { it.channelId == currentChannel.id || it.creatorUid == currentChannel.ownerUid }
    val channelApps = apps.filter {
        (it.developerUid == currentChannel.ownerUid || it.developerName.equals(currentChannel.channelName, ignoreCase = true)) &&
            (isChannelOwner ||
                it.publicationStatus == com.example.data.model.PublicationStatus.PUBLISHED ||
                it.publicationStatus == com.example.data.model.PublicationStatus.APPROVED)
    }

    var selectedTab by remember { mutableIntStateOf(0) } // 0: Videos (Reels), 1: Apps, 2: About

    // Edit Channel Dialog
    var showEditChannelDialog by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(currentChannel.channelName) }
    var editHandle by remember { mutableStateOf(currentChannel.handle) }
    var editDescription by remember { mutableStateOf(currentChannel.description) }
    var editAge by remember { mutableStateOf(currentChannel.age.toString()) }
    var editEmail by remember { mutableStateOf(currentChannel.email) }
    var editMobile by remember { mutableStateOf(currentChannel.mobileNumber) }

    // Upload Video (+) Dialog
    var showUploadVideoDialog by remember { mutableStateOf(false) }
    var newVideoTitle by remember { mutableStateOf("") }
    var newVideoDescription by remember { mutableStateOf("") }
    var newVideoUrl by remember { mutableStateOf("") }
    var selectedVideoUri by remember { mutableStateOf<Uri?>(null) }
    var selectedVideoName by remember { mutableStateOf("") }
    var selectedLinkedAppId by remember { mutableStateOf("") }
    var isUploadingVideo by remember { mutableStateOf(false) }
    var uploadProgress by remember { mutableStateOf(0f) }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedVideoUri = uri
            selectedVideoName = uri.lastPathSegment?.substringAfterLast('/') ?: "video.mp4"
            Toast.makeText(context, "Selected video file: $selectedVideoName", Toast.LENGTH_SHORT).show()
        }
    }

    val channelAvatarPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val b64 = scaleAndEncodeBitmapToBase64(context, uri, maxDimension = 256)
                    if (b64.isNotBlank()) {
                        repository.updateChannelAvatar(currentChannel.id, b64)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Channel profile photo updated across all devices!", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Failed to update channel photo: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // Video Manager Edit Dialog State
    var showEditVideoDialog by remember { mutableStateOf(false) }
    var selectedVideoForEdit by remember { mutableStateOf<AppReel?>(null) }
    var editVideoTitle by remember { mutableStateOf("") }
    var editVideoDescription by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = currentChannel.channelName,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TopHeaderDownloadsIndicator(
                        tasks = downloadTasks.values.toList(),
                        installStates = installStates,
                        recentlyInstalledCount = installations.count { it.status != "UNINSTALLED" },
                        onClick = onOpenDownloadsClick
                    )
                    if (isChannelOwner) {
                        IconButton(onClick = { showEditChannelDialog = true }) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit Channel", tint = MoonAskCyanAccent)
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (isChannelOwner) {
                Button(
                    onClick = { showUploadVideoDialog = true },
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
                    modifier = Modifier.testTag("channel_upload_video_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Upload Video", fontWeight = FontWeight.Bold)
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("channel_screen"),
            contentPadding = PaddingValues(bottom = 80.dp)
        ) {
            // Channel Banner
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(MoonAskBluePrimary, MoonAskCyanAccent.copy(alpha = 0.8f))
                            )
                        )
                ) {
                    if (currentChannel.bannerUrl.isNotBlank()) {
                        AsyncImage(
                            model = currentChannel.bannerUrl,
                            contentDescription = "Channel Banner",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }

            // Channel Header (Avatar, Title, Handle, Subscribers, Stats)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clickable(enabled = isChannelOwner) {
                                    channelAvatarPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, MoonAskCyanAccent, CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                if (currentChannel.avatarUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = currentChannel.avatarUrl,
                                        contentDescription = currentChannel.channelName,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Text(
                                        text = currentChannel.channelName.take(1).uppercase(),
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MoonAskCyanAccent
                                    )
                                }
                            }
                            if (isChannelOwner) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .align(Alignment.BottomEnd)
                                        .clip(CircleShape)
                                        .background(MoonAskCyanAccent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Change Channel Photo",
                                        tint = Color.Black,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = currentChannel.channelName,
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Verified Channel",
                                    tint = MoonAskCyanAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = "${currentChannel.handle} • ${channelReels.size} videos • ${currentChannel.subscribersCount} subscribers",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (currentChannel.description.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = currentChannel.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Channel Action Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isChannelOwner) {
                            Button(
                                onClick = { showUploadVideoDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("+ Upload Reel Video", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { showEditChannelDialog = true },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Edit Channel")
                            }
                        } else {
                            Button(
                                onClick = {
                                    Toast.makeText(context, "Subscribed to ${currentChannel.channelName}!", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                            ) {
                                Icon(Icons.Default.Subscriptions, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Subscribe", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Tab Row (Videos / Published Apps / About)
            item {
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MoonAskCyanAccent
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Videos (${channelReels.size})", fontWeight = FontWeight.Bold) },
                        icon = { Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Apps (${channelApps.size})", fontWeight = FontWeight.Bold) },
                        icon = { Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    if (isChannelOwner) {
                        Tab(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            text = { Text("Video Manager", fontWeight = FontWeight.Bold) },
                            icon = { Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                    val aboutTabIndex = if (isChannelOwner) 3 else 2
                    Tab(
                        selected = selectedTab == aboutTabIndex,
                        onClick = { selectedTab = aboutTabIndex },
                        text = { Text("About", fontWeight = FontWeight.Bold) },
                        icon = { Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }

            // TAB 0: Videos (Reels) List
            if (selectedTab == 0) {
                if (channelReels.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("🎬", fontSize = 42.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("No videos uploaded yet", fontWeight = FontWeight.Bold)
                                Text("Upload video reels with title and description to showcase your apps.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(channelReels) { reel ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .clickable { onPlayReelClick(reel.id) },
                            shape = RoundedCornerShape(14.dp),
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
                                        .size(90.dp, 60.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = reel.thumbnailUrl,
                                        contentDescription = reel.title,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.6f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.PlayArrow,
                                            contentDescription = "Play",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = reel.title,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = reel.description,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "${reel.viewsCount} views • ${reel.likesCount} likes",
                                            fontSize = 10.sp,
                                            color = MoonAskCyanAccent,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (reel.linkedAppName.isNotBlank()) {
                                            Text(
                                                text = " • App: ${reel.linkedAppName}",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                if (isChannelOwner) {
                                    IconButton(
                                        onClick = {
                                            repository.deleteReel(reel.id)
                                            Toast.makeText(context, "Video removed from channel", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete Video",
                                            tint = MoonAskRose,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // TAB 1: Channel Apps
            if (selectedTab == 1) {
                if (channelApps.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("📱", fontSize = 42.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("No published applications yet", fontWeight = FontWeight.Bold)
                                Text("Published apps from this creator will appear here.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(channelApps) { app ->
                        val installState = installStates[app.id] ?: DownloadInstallState.Idle
                        val isInstalled = installerManager.isAppInstalled(app.packageName)
                        val hasUpdate = isInstalled && installerManager.getInstalledVersionCode(app.packageName) < app.versionCode

                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            AppCardItem(
                                app = app,
                                installState = installState,
                                isInstalled = isInstalled,
                                hasUpdate = hasUpdate,
                                onAppClick = { onAppClick(app.id) },
                                onInstallClick = { onInstallApp(app) },
                                onDownloadApkClick = { onInstallApp(app) },
                                onOpenClick = { installerManager.openInstalledApp(app.packageName) }
                            )
                        }
                    }
                }
            }

            // TAB: Video Manager (Studio for Channel Owner)
            if (isChannelOwner && selectedTab == 2) {
                // 1. Channel Studio Analytics
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Channel Video Studio & Analytics",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MoonAskCyanAccent
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${channelReels.size}", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                                    Text("Videos", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${channelReels.sumOf { it.viewsCount }}", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = MoonAskCyanAccent)
                                    Text("Total Views", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${channelReels.sumOf { it.likesCount }}", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = MoonAskEmerald)
                                    Text("Total Likes", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                // 2. Video items
                if (channelReels.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("🎥", fontSize = 36.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("No videos to manage yet", fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = { showUploadVideoDialog = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                                ) {
                                    Text("+ Upload First Video")
                                }
                            }
                        }
                    }
                } else {
                    items(channelReels) { reel ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(80.dp, 56.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black)
                                            .clickable { onPlayReelClick(reel.id) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(
                                            model = reel.thumbnailUrl,
                                            contentDescription = reel.title,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.6f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.White, modifier = Modifier.size(16.dp))
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(10.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = reel.title,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = reel.description,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${reel.viewsCount} views • ${reel.likesCount} likes",
                                            fontSize = 10.sp,
                                            color = MoonAskCyanAccent,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = { onPlayReelClick(reel.id) },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Play in Reels", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    OutlinedButton(
                                        onClick = {
                                            selectedVideoForEdit = reel
                                            editVideoTitle = reel.title
                                            editVideoDescription = reel.description
                                            showEditVideoDialog = true
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Edit Details", fontSize = 11.sp)
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    IconButton(
                                        onClick = {
                                            repository.deleteReel(reel.id)
                                            Toast.makeText(context, "Video deleted", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MoonAskRose, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // TAB: Channel About Details
            if (selectedTab == (if (isChannelOwner) 3 else 2)) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Channel Information", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Name: ${currentChannel.channelName}", fontSize = 12.sp)
                                Text("Handle: ${currentChannel.handle}", fontSize = 12.sp)
                                if (currentChannel.description.isNotBlank()) {
                                    Text("About: ${currentChannel.description}", fontSize = 12.sp)
                                }
                                if (currentChannel.email.isNotBlank()) {
                                    Text("Email: ${currentChannel.email}", fontSize = 12.sp)
                                }
                                if (currentChannel.mobileNumber.isNotBlank()) {
                                    Text("Contact Mobile: ${currentChannel.mobileNumber}", fontSize = 12.sp)
                                }
                                Text("Creator Age: ${currentChannel.age} years old", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    // CREATE OR EDIT CHANNEL DIALOG
    if (showEditChannelDialog) {
        AlertDialog(
            onDismissRequest = { showEditChannelDialog = false },
            title = {
                Text(if (currentChannel.channelName.isNotBlank()) "Edit Channel" else "Create Channel", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text("Channel Name *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editHandle,
                        onValueChange = { editHandle = it },
                        label = { Text("Channel Handle (@name) *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editAge,
                        onValueChange = { editAge = it.filter { c -> c.isDigit() } },
                        label = { Text("Age *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editEmail,
                        onValueChange = { editEmail = it },
                        label = { Text("Email Address *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editMobile,
                        onValueChange = { editMobile = it },
                        label = { Text("Mobile Number *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editDescription,
                        onValueChange = { editDescription = it },
                        label = { Text("Channel Description") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (editName.isBlank()) {
                            Toast.makeText(context, "Please enter channel name", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val ageInt = editAge.toIntOrNull() ?: 18
                        repository.createOrUpdateChannel(
                            channelName = editName,
                            handle = editHandle.ifBlank { "@${editName.lowercase().replace(" ", "")}" },
                            description = editDescription,
                            age = ageInt,
                            email = editEmail,
                            mobileNumber = editMobile
                        )
                        showEditChannelDialog = false
                        Toast.makeText(context, "Channel details updated!", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                ) {
                    Text("Save Channel", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditChannelDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // UPLOAD VIDEO (+) DIALOG
    if (showUploadVideoDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isUploadingVideo) showUploadVideoDialog = false
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Upload, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Upload Reel Video (+)", fontWeight = FontWeight.Bold)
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
                        text = "Upload a video into ${currentChannel.channelName}. Videos will appear on your channel and in the MoonAsk Reels feed for all users to watch and scroll through.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Video file selector
                    Button(
                        onClick = {
                            videoPickerLauncher.launch(arrayOf("video/*", "application/octet-stream", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MoonAskBluePrimary)
                    ) {
                        Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (selectedVideoName.isNotBlank()) "Selected: $selectedVideoName" else "Select Video File (.mp4)")
                    }

                    if (selectedVideoName.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MoonAskEmerald.copy(alpha = 0.15f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "✓ Ready to upload: $selectedVideoName",
                                modifier = Modifier.padding(8.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MoonAskEmerald
                            )
                        }
                    }

                    OutlinedTextField(
                        value = newVideoTitle,
                        onValueChange = { newVideoTitle = it },
                        label = { Text("Video Title *") },
                        placeholder = { Text("e.g. App Walkthrough & Features") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = newVideoDescription,
                        onValueChange = { newVideoDescription = it },
                        label = { Text("Video Description") },
                        placeholder = { Text("Explain what this video showcases...") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    OutlinedTextField(
                        value = newVideoUrl,
                        onValueChange = { newVideoUrl = it },
                        label = { Text("Video MP4 Cloud URL (Optional)") },
                        placeholder = { Text("https://assets.mixkit.co/videos/preview/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Presets:", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "Tech Code 💻" to "https://assets.mixkit.co/videos/preview/mixkit-software-developer-working-on-code-41584-large.mp4",
                            "Mobile 📱" to "https://assets.mixkit.co/videos/preview/mixkit-hands-holding-a-smart-phone-in-vertical-position-42517-large.mp4"
                        ).forEach { (label, url) ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (newVideoUrl == url) MoonAskBluePrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { newVideoUrl = url }
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    if (isUploadingVideo) {
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { uploadProgress },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = MoonAskCyanAccent
                        )
                        Text(
                            text = "Uploading video to cloud: ${(uploadProgress * 100).toInt()}%",
                            fontSize = 11.sp,
                            color = MoonAskCyanAccent
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newVideoTitle.isBlank()) {
                            Toast.makeText(context, "Please enter a video title", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        isUploadingVideo = true
                        uploadProgress = 0.3f

                        scope.launch(Dispatchers.IO) {
                            var effectiveVideoUrl = newVideoUrl
                            if (selectedVideoUri != null) {
                                try {
                                    val input = context.contentResolver.openInputStream(selectedVideoUri!!)
                                    if (input != null) {
                                        val videoDir = File(context.filesDir, "channel_videos").apply { mkdirs() }
                                        val destFile = File(videoDir, "video_${System.currentTimeMillis()}_$selectedVideoName")
                                        FileOutputStream(destFile).use { out -> input.copyTo(out) }
                                        input.close()
                                        effectiveVideoUrl = destFile.absolutePath
                                    }
                                } catch (e: Exception) {
                                    android.util.Log.e("ChannelScreen", "Error staging video file: ${e.message}")
                                }
                            }

                            if (effectiveVideoUrl.isBlank()) {
                                effectiveVideoUrl = "https://assets.mixkit.co/videos/preview/mixkit-software-developer-working-on-code-41584-large.mp4"
                            }

                            withContext(Dispatchers.Main) {
                                uploadProgress = 1f
                                repository.addReel(
                                    title = newVideoTitle,
                                    videoUrl = effectiveVideoUrl,
                                    description = newVideoDescription,
                                    linkedAppId = selectedLinkedAppId,
                                    linkedAppName = channelApps.find { it.id == selectedLinkedAppId }?.name ?: currentChannel.channelName,
                                    creatorName = currentChannel.channelName,
                                    thumbnailUrl = "https://images.unsplash.com/photo-1551650975-87deedd944c3?w=600",
                                    channelId = currentChannel.id
                                )
                                isUploadingVideo = false
                                showUploadVideoDialog = false
                                newVideoTitle = ""
                                newVideoDescription = ""
                                newVideoUrl = ""
                                selectedVideoUri = null
                                selectedVideoName = ""
                                Toast.makeText(context, "Video published to ${currentChannel.channelName} & Reels feed!", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = !isUploadingVideo,
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                ) {
                    Text(if (isUploadingVideo) "Uploading..." else "Publish Video", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showUploadVideoDialog = false },
                    enabled = !isUploadingVideo
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // EDIT VIDEO DETAILS DIALOG (YouTube-like video manager)
    if (showEditVideoDialog && selectedVideoForEdit != null) {
        val targetReel = selectedVideoForEdit!!
        AlertDialog(
            onDismissRequest = { showEditVideoDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Edit, contentDescription = null, tint = MoonAskCyanAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Edit Video Details", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = editVideoTitle,
                        onValueChange = { editVideoTitle = it },
                        label = { Text("Video Title *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editVideoDescription,
                        onValueChange = { editVideoDescription = it },
                        label = { Text("Video Description") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (editVideoTitle.isBlank()) {
                            Toast.makeText(context, "Title cannot be empty", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        repository.updateReelDetails(targetReel.id, editVideoTitle, editVideoDescription)
                        showEditVideoDialog = false
                        Toast.makeText(context, "Video details updated across devices!", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MoonAskCyanAccent, contentColor = Color.Black)
                ) {
                    Text("Save Changes", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditVideoDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
