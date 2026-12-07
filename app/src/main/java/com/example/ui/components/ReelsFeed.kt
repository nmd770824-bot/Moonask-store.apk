package com.example.ui.components

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.view.ViewGroup
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.data.installer.PackageInstallerManager
import com.example.data.model.AppReel
import com.example.data.model.StoreApp
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Vertical scrolling 'ReelsFeed' component using Compose that automatically plays
 * videos when they enter the center of the screen.
 *
 * Features:
 * 1. Automatic center-screen detection via [VerticalPager] paging state.
 * 2. Instant playback when an item snaps to the center; automatic pausing when scrolled away.
 * 3. Video looping and resource cleanup on scroll / navigation away.
 * 4. Tap-to-pause/play toggle with animated pulse indicator.
 * 5. Double-tap to heart-like with scale burst animation.
 * 6. Sound Mute/Unmute toggle.
 * 7. Live real-time playback scrubber line.
 * 8. Linked store app card pill with 1-tap direct install / open integration.
 */
@Composable
fun ReelsFeed(
    reels: List<AppReel>,
    initialReelId: String? = null,
    onLikeClick: (String) -> Unit,
    onCommentClick: (AppReel) -> Unit,
    onAppClick: (String) -> Unit,
    onInstallApp: ((StoreApp) -> Unit)? = null,
    installerManager: PackageInstallerManager? = null,
    onChannelClick: (String) -> Unit = {},
    onReelViewed: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (reels.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = MoonAskCyanAccent)
                Spacer(modifier = Modifier.height(12.dp))
                Text("Loading MoonAsk Reels...", color = Color.White, fontSize = 14.sp)
            }
        }
        return
    }

    val initialIndex = remember(initialReelId, reels) {
        if (!initialReelId.isNullOrBlank()) {
            val idx = reels.indexOfFirst { it.id == initialReelId }
            if (idx >= 0) idx else 0
        } else 0
    }
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { reels.size })
    var isFeedMuted by remember { mutableStateOf(false) }

    LaunchedEffect(initialReelId) {
        if (!initialReelId.isNullOrBlank()) {
            val idx = reels.indexOfFirst { it.id == initialReelId }
            if (idx >= 0 && pagerState.currentPage != idx) {
                pagerState.scrollToPage(idx)
            }
        }
    }

    LaunchedEffect(pagerState.currentPage, reels.size) {
        val visibleReel = reels.getOrNull(pagerState.currentPage)
        if (visibleReel != null) {
            onReelViewed(visibleReel.id)
        }
    }

    VerticalPager(
        state = pagerState,
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("reels_feed_pager")
    ) { pageIndex ->
        val reel = reels[pageIndex]

        // Center detection: The video is considered centered when it is the current page
        // and scroll offset is within a tight threshold.
        val isItemCentered by remember {
            derivedStateOf {
                pagerState.currentPage == pageIndex &&
                        abs(pagerState.currentPageOffsetFraction) < 0.35f
            }
        }

        ReelFeedCard(
            reel = reel,
            isCentered = isItemCentered,
            isMuted = isFeedMuted,
            onToggleMute = { isFeedMuted = !isFeedMuted },
            onLikeClick = { onLikeClick(reel.id) },
            onCommentClick = { onCommentClick(reel) },
            onAppClick = { onAppClick(reel.linkedAppId) },
            onInstallApp = onInstallApp,
            installerManager = installerManager,
            onChannelClick = { onChannelClick(reel.channelId.ifBlank { reel.creatorUid }) }
        )
    }
}

@Composable
fun ReelFeedCard(
    reel: AppReel,
    isCentered: Boolean,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onLikeClick: () -> Unit,
    onCommentClick: () -> Unit,
    onAppClick: () -> Unit,
    onInstallApp: ((StoreApp) -> Unit)? = null,
    installerManager: PackageInstallerManager? = null,
    onChannelClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Playback state: user can manually pause/resume, but scrolling away forces pause
    var isUserPaused by remember { mutableStateOf(false) }
    val shouldPlay = isCentered && !isUserPaused

    var showHeartBurst by remember { mutableStateOf(false) }
    var showPlayPauseIndicator by remember { mutableStateOf(false) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }

    val likeScale by animateFloatAsState(
        targetValue = if (reel.isLiked) 1.25f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "like_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(reel.id) {
                detectTapGestures(
                    onTap = {
                        isUserPaused = !isUserPaused
                        showPlayPauseIndicator = true
                        coroutineScope.launch {
                            delay(800L)
                            showPlayPauseIndicator = false
                        }
                    },
                    onDoubleTap = {
                        if (!reel.isLiked) {
                            onLikeClick()
                        }
                        showHeartBurst = true
                        coroutineScope.launch {
                            delay(900L)
                            showHeartBurst = false
                        }
                    }
                )
            }
    ) {
        // Video Player automatically playing when centered
        ReelVideoPlayer(
            videoUrl = reel.videoUrl,
            thumbnailUrl = reel.thumbnailUrl,
            shouldPlay = shouldPlay,
            isMuted = isMuted,
            onProgressUpdate = { progress -> playbackProgress = progress },
            modifier = Modifier.fillMaxSize()
        )

        // Gradient Dark Overlays for high readability
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.45f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.88f)
                        )
                    )
                )
        )

        // Center Heart Burst Animation on Double Tap
        AnimatedVisibility(
            visible = showHeartBurst,
            enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = null,
                tint = MoonAskRose,
                modifier = Modifier.size(100.dp)
            )
        }

        // Center Play/Pause Floating Icon Indicator on Tap
        AnimatedVisibility(
            visible = showPlayPauseIndicator || (!shouldPlay && isCentered),
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (shouldPlay) Icons.Default.PlayArrow else Icons.Default.PlayArrow,
                    contentDescription = if (shouldPlay) "Playing" else "Paused",
                    tint = Color.White,
                    modifier = Modifier.size(40.dp)
                )
            }
        }

        // Top Mute / Sound Pill Button
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 44.dp, end = 16.dp)
                .clickable { onToggleMute() },
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.55f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeMute else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (isMuted) "Unmute" else "Mute",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isMuted) "Muted" else "Sound",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Right Action Bar (Likes, Comments, Share)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 120.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Like Button
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = onLikeClick,
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                        .scale(likeScale)
                ) {
                    Icon(
                        imageVector = if (reel.isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Like Reel",
                        tint = if (reel.isLiked) MoonAskRose else Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    text = "${reel.likesCount}",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Comment Button
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = onCommentClick,
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Comment,
                        contentDescription = "Comments",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Text(
                    text = "Comments",
                    color = Color.White,
                    fontSize = 11.sp
                )
            }

            // Share Button
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Check out this app reel for '${reel.linkedAppName}' on MoonAsk Store: ${reel.title}"
                            )
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share Reel"))
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Share",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Text(
                    text = "Share",
                    color = Color.White,
                    fontSize = 11.sp
                )
            }
        }

        // Bottom App Metadata and 1-Tap App Install Card Pill
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 100.dp, start = 16.dp, end = 86.dp)
        ) {
            // Creator info (Clickable to view public videos & apps)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onChannelClick() }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, MoonAskCyanAccent, CircleShape)
                ) {
                    AsyncImage(
                        model = reel.creatorAvatar,
                        contentDescription = reel.creatorName,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = reel.creatorName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Verified Creator",
                            tint = MoonAskCyanAccent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = "View Channel & Published Apps →",
                        color = MoonAskCyanAccent.copy(alpha = 0.9f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = reel.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = reel.description,
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Direct App Install Card with package installer integration
            val isInstalled = installerManager?.isAppInstalled(reel.linkedAppId) == true ||
                    installerManager?.isAppInstalled(reel.linkedAppName.lowercase().replace(" ", "")) == true

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onAppClick() },
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MoonAskBluePrimary)
                        ) {
                            AsyncImage(
                                model = reel.thumbnailUrl,
                                contentDescription = reel.linkedAppName,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = reel.linkedAppName,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Verified on MoonAsk Store",
                                color = MoonAskCyanAccent,
                                fontSize = 10.sp
                            )
                        }
                    }

                    Button(
                        onClick = onAppClick,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isInstalled) MoonAskEmerald else MoonAskBluePrimary,
                            contentColor = Color.White
                        ),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(
                            imageVector = if (isInstalled) Icons.Default.CheckCircle else Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isInstalled) "Open" else "Get App",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Bottom playback progress line
        if (playbackProgress > 0f) {
            LinearProgressIndicator(
                progress = { playbackProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.BottomCenter),
                color = MoonAskCyanAccent,
                trackColor = Color.White.copy(alpha = 0.2f)
            )
        }
    }
}

/**
 * Underlying video player utilizing Android's hardware accelerated [VideoView]
 * inside [AndroidView]. Plays seamlessly when [shouldPlay] is true, loops continuously,
 * and falls back to thumbnail preview gracefully without blank screens or network crashes.
 */
@Composable
fun ReelVideoPlayer(
    videoUrl: String,
    thumbnailUrl: String,
    shouldPlay: Boolean,
    isMuted: Boolean,
    onProgressUpdate: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var videoPrepared by remember { mutableStateOf(false) }
    var activeMediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var activeVideoView by remember { mutableStateOf<VideoView?>(null) }

    // Coroutine to track progress
    LaunchedEffect(shouldPlay, videoPrepared) {
        while (shouldPlay && videoPrepared) {
            val player = activeMediaPlayer
            if (player != null && player.isPlaying && player.duration > 0) {
                val progress = player.currentPosition.toFloat() / player.duration.toFloat()
                onProgressUpdate(progress.coerceIn(0f, 1f))
            }
            delay(250L)
        }
    }

    // React to mute toggle
    LaunchedEffect(isMuted, videoPrepared) {
        activeMediaPlayer?.let { mp ->
            val vol = if (isMuted) 0f else 1f
            try {
                mp.setVolume(vol, vol)
            } catch (_: Exception) {}
        }
    }

    // React to play/pause state changes
    LaunchedEffect(shouldPlay, videoPrepared) {
        val vv = activeVideoView
        val mp = activeMediaPlayer
        if (vv != null && videoPrepared) {
            try {
                if (shouldPlay) {
                    if (!vv.isPlaying) {
                        vv.start()
                    }
                } else {
                    if (vv.isPlaying) {
                        vv.pause()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(videoUrl) {
        onDispose {
            try {
                activeVideoView?.stopPlayback()
                activeMediaPlayer?.release()
            } catch (_: Exception) {}
            activeMediaPlayer = null
            activeVideoView = null
            videoPrepared = false
        }
    }

    Box(modifier = modifier) {
        // Thumbnail image displayed as crisp background and fallback
        AsyncImage(
            model = thumbnailUrl,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )

        // Native Android VideoView
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    activeVideoView = this
                    try {
                        setVideoURI(Uri.parse(videoUrl))
                        setOnPreparedListener { mp ->
                            activeMediaPlayer = mp
                            videoPrepared = true
                            mp.isLooping = true
                            val vol = if (isMuted) 0f else 1f
                            mp.setVolume(vol, vol)
                            if (shouldPlay) {
                                mp.start()
                            }
                        }
                        setOnCompletionListener { mp ->
                            mp.seekTo(0)
                            if (shouldPlay) {
                                mp.start()
                            }
                        }
                        setOnErrorListener { _, _, _ ->
                            // Fallback to thumbnail without throwing crash
                            videoPrepared = false
                            true
                        }
                    } catch (_: Exception) {
                        videoPrepared = false
                    }
                }
            },
            update = { videoView ->
                activeVideoView = videoView
                if (videoPrepared) {
                    try {
                        if (shouldPlay && !videoView.isPlaying) {
                            videoView.start()
                        } else if (!shouldPlay && videoView.isPlaying) {
                            videoView.pause()
                        }
                    } catch (_: Exception) {}
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}
