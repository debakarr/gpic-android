package com.gpic.android.ui.screens.viewer

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Scale
import coil.size.Size
import com.gpic.android.GpicApp
import com.gpic.android.camera.CameraLink
import com.gpic.android.camera.CameraState
import com.gpic.android.camera.osmosis.camera.PathAddressing
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.thumb.DEFAULT_THUMB_SIZE_PX
import com.gpic.android.data.thumb.ThumbRequest
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.data.upload.UriSource
import com.gpic.android.ui.components.DeleteAfterUploadConfirmDialog
import com.gpic.android.ui.components.UploadConfirmSheet
import com.gpic.android.ui.navigation.AppRoutes
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.Source
import com.gpic.android.ui.screens.home.rememberStartUpload
import com.gpic.android.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlin.math.abs

@kotlin.OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
fun ViewerScreen(
    vm: HomeViewModel,
    startIndex: Int,
    source: String = AppRoutes.VIEWER_SOURCE_LIBRARY,
    onBack: () -> Unit,
    onNavigateAuth: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsState()
    val groups by vm.groups.collectAsState()
    val items = remember(source, groups, state.cameraFilteredFiles) {
        if (source == AppRoutes.VIEWER_SOURCE_CAMERA) state.cameraFilteredFiles
        else groups.flatMap { it.items }
    }

    var hadItems by remember { mutableStateOf(items.isNotEmpty()) }
    LaunchedEffect(items.isEmpty(), source) {
        if (items.isNotEmpty()) {
            hadItems = true
        } else if (hadItems || source == AppRoutes.VIEWER_SOURCE_CAMERA || !state.isScanning) {
            onBack()
        }
    }

    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.libraryMessage) {
        state.libraryMessage?.let {
            snackbar.showSnackbar(it)
            vm.libraryMessageShown()
        }
    }

    var showControls by rememberSaveable { mutableStateOf(true) }

    // Immersive full-screen system bars with light-on-dark icons; restored cleanly on exit.
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevBehavior = controller?.systemBarsBehavior
        val prevLightStatus = controller?.isAppearanceLightStatusBars
        val prevLightNav = controller?.isAppearanceLightNavigationBars
        controller?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        onDispose {
            controller?.apply {
                show(WindowInsetsCompat.Type.systemBars())
                if (prevBehavior != null) systemBarsBehavior = prevBehavior
                if (prevLightStatus != null) isAppearanceLightStatusBars = prevLightStatus
                if (prevLightNav != null) isAppearanceLightNavigationBars = prevLightNav
            }
        }
    }

    LaunchedEffect(view, showControls) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        if (showControls) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    val safeStart = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeStart) { items.size }
    var showInfoSheet by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteKey by remember { mutableStateOf<String?>(null) }
    var confirmCleanupKey by remember { mutableStateOf<String?>(null) }
    var albumTargetKey by remember { mutableStateOf<String?>(null) }
    var showUploadConfirm by remember { mutableStateOf(false) }
    var confirmSingleDeleteRun by remember { mutableStateOf(false) }
    var pendingUploadItem by remember { mutableStateOf<DjiFile?>(null) }
    var pendingUploadTargets by remember { mutableStateOf<List<UploadTarget>?>(null) }
    var pendingDeleteAfter by remember { mutableStateOf(false) }

    val currentItem = items.getOrNull(pagerState.currentPage)
    val settledItem = items.getOrNull(pagerState.settledPage)
    val cameraConnected = state.camera is CameraState.Ready

    // One shared ExoPlayer bound strictly to pagerState.settledPage when that item is a video.
    val player = remember(context) { ExoPlayer.Builder(context).build() }
    var videoError by remember { mutableStateOf<String?>(null) }
    var videoLoading by remember { mutableStateOf(false) }
    var videoPlaying by remember { mutableStateOf(false) }
    var firstFrameRendered by remember { mutableStateOf(false) }
    var videoDurationMs by remember { mutableLongStateOf(0L) }
    var videoPositionMs by remember { mutableLongStateOf(0L) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var videoRetryNonce by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var interactionNonce by remember { mutableIntStateOf(0) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                videoLoading = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    val dur = player.duration
                    if (dur > 0L) videoDurationMs = dur
                }
                if (playbackState == Player.STATE_ENDED) {
                    val dur = player.duration
                    if (dur > 0L) videoDurationMs = dur
                    videoPositionMs = videoDurationMs
                    showControls = true
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                videoPlaying = isPlaying
            }

            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
                videoLoading = false
            }

            override fun onPlayerError(error: PlaybackException) {
                videoLoading = false
                videoPlaying = false
                videoError = friendlyVideoError(error)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }

    LifecycleResumeEffect(player) {
        onPauseOrDispose { player.pause() }
    }

    LaunchedEffect(muted, player) {
        player.volume = if (muted) 0f else 1f
    }

    // Pause immediately when user starts swiping away from a playing video.
    LaunchedEffect(pagerState.currentPage, pagerState.settledPage) {
        if (pagerState.currentPage != pagerState.settledPage && player.isPlaying) {
            player.pause()
        }
    }

    // Bind player to settled video page, or clear when settled on a photo.
    LaunchedEffect(settledItem?.key, videoRetryNonce, cameraConnected) {
        videoError = null
        firstFrameRendered = false
        scrubbing = false
        videoPositionMs = 0L
        videoDurationMs = settledItem?.durationMs?.coerceAtLeast(0L) ?: 0L
        if (settledItem == null || !settledItem.isVideo) {
            player.pause()
            player.clearMediaItems()
            videoLoading = false
            return@LaunchedEffect
        }
        videoLoading = true
        val source = withContext(Dispatchers.IO) {
            resolveVideoSource(context, settledItem, vm.cameraLink, state.camera)
        }
        when (source) {
            is VideoSourceResult.LocalUri -> {
                player.setMediaItem(MediaItem.fromUri(source.uri))
                player.volume = if (muted) 0f else 1f
                player.prepare()
                player.playWhenReady = true
            }
            is VideoSourceResult.CameraStream -> {
                val factory = DataSource.Factory { CameraOkHttpDataSource(source.client, settledItem.sizeBytes) }
                val mediaSource = ProgressiveMediaSource.Factory(factory)
                    .createMediaSource(MediaItem.fromUri(source.url))
                player.setMediaSource(mediaSource)
                player.volume = if (muted) 0f else 1f
                player.prepare()
                player.playWhenReady = true
            }
            is VideoSourceResult.Unavailable -> {
                player.pause()
                player.clearMediaItems()
                videoLoading = false
                videoError = source.reason
            }
        }
    }

    LaunchedEffect(player, videoPlaying, settledItem?.key, scrubbing) {
        if (!videoPlaying || scrubbing || settledItem?.isVideo != true) return@LaunchedEffect
        while (isActive) {
            videoPositionMs = player.currentPosition.coerceAtLeast(0L)
            val dur = player.duration
            if (dur > 0L) videoDurationMs = dur
            delay(200L)
        }
    }

    // Auto-hide chrome ~3 s after active video playback begins; any interaction resets the timer.
    LaunchedEffect(
        showControls,
        videoPlaying,
        settledItem?.key,
        scrubbing,
        interactionNonce,
        showInfoSheet,
        albumTargetKey,
        confirmDeleteKey,
        confirmCleanupKey,
        showUploadConfirm,
        confirmSingleDeleteRun,
    ) {
        if (showControls && videoPlaying && settledItem?.isVideo == true && !scrubbing &&
            !showInfoSheet && albumTargetKey == null && confirmDeleteKey == null &&
            confirmCleanupKey == null && !showUploadConfirm && !confirmSingleDeleteRun
        ) {
            delay(3_000L)
            showControls = false
        }
    }

    val startSingleUpload = rememberStartUpload {
        val target = pendingUploadItem ?: return@rememberStartUpload
        val targets = pendingUploadTargets
        val deleteAfter = pendingDeleteAfter
        pendingUploadItem = null
        pendingUploadTargets = null
        if (target.cameraPath != null) {
            vm.startCameraUpload(
                only = listOf(target),
                targets = targets,
                deleteAfterOverride = deleteAfter,
            )
        } else {
            vm.startUpload(
                only = listOf(target),
                targets = targets,
                deleteAfterOverride = deleteAfter,
            )
        }
    }
    val startSingleRetry = rememberStartUpload {
        currentItem?.let { item ->
            vm.retryFailed(only = listOf(item))
        }
    }

    var currentPageZoomed by remember(pagerState.settledPage) { mutableStateOf(false) }
    var dismissDragY by remember { mutableFloatStateOf(0f) }
    var dismissDragging by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 120.dp.toPx() } }
    val maxFadePx = remember(density) { with(density) { 400.dp.toPx() } }
    val bgAlpha = (1f - (dismissDragY / maxFadePx).coerceIn(0f, 0.55f))

    val togglePlay: () -> Unit = {
        interactionNonce++
        if (player.playbackState == Player.STATE_ENDED) {
            videoPositionMs = 0L
            player.seekTo(0L)
            player.play()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = bgAlpha))
            .pointerInput(currentPageZoomed) {
                if (currentPageZoomed) return@pointerInput
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var tracking = false
                    var totalDx = 0f
                    var totalDy = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes
                        if (changes.size > 1) {
                            if (tracking) {
                                dismissDragging = false
                                val startY = dismissDragY
                                scope.launch {
                                    animate(startY, 0f, animationSpec = tween(180)) { v, _ -> dismissDragY = v }
                                }
                            }
                            break
                        }
                        val change = changes.firstOrNull { it.id == down.id } ?: changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            if (tracking) {
                                dismissDragging = false
                                if (dismissDragY >= dismissThresholdPx) {
                                    onBack()
                                } else {
                                    val startY = dismissDragY
                                    scope.launch {
                                        animate(startY, 0f, animationSpec = tween(180)) { v, _ -> dismissDragY = v }
                                    }
                                }
                            }
                            break
                        }
                        if (change.isConsumed) {
                            if (tracking) {
                                dismissDragging = false
                                val startY = dismissDragY
                                scope.launch {
                                    animate(startY, 0f, animationSpec = tween(180)) { v, _ -> dismissDragY = v }
                                }
                            }
                            break
                        }
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y
                        if (!tracking) {
                            if (abs(totalDx) > touchSlop && abs(totalDx) >= abs(totalDy)) break
                            if (totalDy < -touchSlop) break
                            if (totalDy > touchSlop && totalDy > abs(totalDx) * 1.2f) {
                                tracking = true
                                dismissDragging = true
                                change.consume()
                                dismissDragY = (totalDy - touchSlop).coerceAtLeast(0f)
                            }
                        } else {
                            change.consume()
                            dismissDragY = (dismissDragY + delta.y).coerceAtLeast(0f)
                        }
                    }
                }
            },
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { index -> items.getOrNull(index)?.key ?: index },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = dismissDragY },
        ) { pageIndex ->
            val item = items.getOrNull(pageIndex) ?: return@HorizontalPager
            if (item.isVideo) {
                val isSettled = pagerState.settledPage == pageIndex
                VideoPage(
                    item = item,
                    isSettled = isSettled,
                    player = player,
                    videoError = if (isSettled) videoError else null,
                    videoLoading = if (isSettled) videoLoading else false,
                    firstFrameRendered = if (isSettled) firstFrameRendered else false,
                    videoPlaying = if (isSettled) videoPlaying else false,
                    showControls = showControls && !dismissDragging,
                    onToggleControls = {
                        interactionNonce++
                        showControls = !showControls
                    },
                    onTogglePlay = togglePlay,
                    onRetry = { videoRetryNonce++ },
                    onFetchCameraThumb = { vm.fetchCameraThumb(item) },
                )
            } else {
                PhotoPage(
                    item = item,
                    pageIndex = pageIndex,
                    pagerState = pagerState,
                    cameraConnected = cameraConnected,
                    onToggleControls = {
                        interactionNonce++
                        showControls = !showControls
                    },
                    onZoomChanged = { zoomed ->
                        if (pagerState.settledPage == pageIndex) currentPageZoomed = zoomed
                    },
                    onFetchCameraThumb = { vm.fetchCameraThumb(item) },
                )
            }
        }

        val chromeVisible = showControls && !dismissDragging

        // Top overlay bar
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ViewerTopBar(
                index = pagerState.currentPage,
                total = items.size,
                canShare = currentItem != null && (currentItem.file != null || currentItem.uri != null),
                onClose = onBack,
                onShare = {
                    val target = currentItem ?: return@ViewerTopBar
                    val err = shareMedia(context, target)
                    if (err != null) scope.launch { snackbar.showSnackbar(err) }
                },
                onInfo = { showInfoSheet = true },
            )
        }

        // Bottom overlay bar (video controls + item actions)
        val isSettledVideo = currentItem != null &&
            currentItem.isVideo &&
            pagerState.settledPage == pagerState.currentPage &&
            videoError == null

        AnimatedVisibility(
            visible = chromeVisible && currentItem != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val item = currentItem ?: return@AnimatedVisibility
            val prog = state.progressMap[item.key]
            val busy = state.uploadRunning
            val hasAuth = state.hasAuth && state.authProblem == null
            ViewerBottomBar(
                item = item,
                prog = prog,
                busy = busy,
                isSettledVideo = isSettledVideo,
                videoPlaying = videoPlaying,
                videoPositionMs = if (scrubbing) scrubPositionMs else videoPositionMs,
                videoDurationMs = videoDurationMs,
                muted = muted,
                onTogglePlay = togglePlay,
                onSeekStart = { pos ->
                    scrubbing = true
                    scrubPositionMs = pos
                    interactionNonce++
                },
                onSeekFinish = {
                    player.seekTo(scrubPositionMs)
                    videoPositionMs = scrubPositionMs
                    scrubbing = false
                    interactionNonce++
                },
                onToggleMute = {
                    muted = !muted
                    interactionNonce++
                },
                onUploadOrRetry = {
                    if (!hasAuth) {
                        scope.launch {
                            if (onNavigateAuth != null) {
                                val res = snackbar.showSnackbar(
                                    message = "Link Google Photos first to upload",
                                    actionLabel = "Link",
                                    duration = SnackbarDuration.Short,
                                )
                                if (res == SnackbarResult.ActionPerformed) onNavigateAuth()
                            } else {
                                snackbar.showSnackbar("Link Google Photos first to upload")
                            }
                        }
                    } else if (state.source == Source.CLEANUP && item.cameraPath == null) {
                        confirmCleanupKey = item.key
                    } else {
                        val st = state.progressMap[item.key]?.status
                        val isRetry = st == UploadStatus.ERROR || st == UploadStatus.CANCELLED
                        if (isRetry && !state.config.deleteAfterUpload) {
                            startSingleRetry()
                        } else if (state.config.credentials.isNotEmpty()) {
                            pendingUploadItem = item
                            showUploadConfirm = true
                        } else {
                            scope.launch { snackbar.showSnackbar("Link Google Photos first to upload") }
                        }
                    }
                },
                onDelete = { confirmDeleteKey = item.key },
                onAddToAlbum = {
                    if (!hasAuth) {
                        scope.launch {
                            if (onNavigateAuth != null) {
                                val res = snackbar.showSnackbar(
                                    message = "Link Google Photos first to add to an album",
                                    actionLabel = "Link",
                                    duration = SnackbarDuration.Short,
                                )
                                if (res == SnackbarResult.ActionPerformed) onNavigateAuth()
                            } else {
                                snackbar.showSnackbar("Link Google Photos first to add to an album")
                            }
                        }
                    } else {
                        scope.launch {
                            val mediaKeys = vm.indexedMediaKeysFor(setOf(item.key))
                            if (mediaKeys.isEmpty()) {
                                snackbar.showSnackbar("Upload this file first to add it to an album")
                            } else {
                                albumTargetKey = item.key
                            }
                        }
                    }
                },
            )
        }

        val snackbarBottomPad = when {
            !chromeVisible || currentItem == null -> 16.dp
            isSettledVideo -> 148.dp
            else -> 88.dp
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility.union(WindowInsets.displayCutout))
                .padding(bottom = snackbarBottomPad),
        )
    }

    if (showUploadConfirm) {
        val target = pendingUploadItem ?: currentItem
        if (target != null && state.config.credentials.isNotEmpty()) {
            val isCamera = target.cameraPath != null
            UploadConfirmSheet(
                title = "Upload ${target.displayName}",
                subtitle = "${target.typeLabel} · ${formatSize(target.sizeBytes)}",
                credentials = state.config.credentials,
                activeEmail = state.authEmail,
                serviceProblem = vm::serviceProblem,
                isCamera = isCamera,
                cameraStream = state.config.cameraStream,
                deleteAfterUpload = state.config.deleteAfterUpload,
                onFixAccount = {
                    showUploadConfirm = false
                    if (onNavigateAuth != null) onNavigateAuth()
                    else scope.launch { snackbar.showSnackbar("Open Accounts to fix this credential") }
                },
                onConfirm = { targets, deleteAfter ->
                    showUploadConfirm = false
                    pendingUploadItem = target
                    pendingUploadTargets = targets
                    pendingDeleteAfter = deleteAfter
                    if (deleteAfter) {
                        confirmSingleDeleteRun = true
                    } else {
                        startSingleUpload()
                    }
                },
                onDismiss = {
                    showUploadConfirm = false
                    pendingUploadItem = null
                },
            )
        }
    }

    if (confirmSingleDeleteRun) {
        val target = pendingUploadItem ?: currentItem
        if (target == null) {
            confirmSingleDeleteRun = false
        } else {
            val sourceLabel = when {
                target.cameraPath != null -> "camera"
                target.uri?.authority == UriSource.MTP_AUTHORITY -> "USB camera"
                else -> "phone storage"
            }
            val ready = state.camera as? CameraState.Ready
            val extraNote = if (target.cameraPath != null && ready != null && !ready.hasInternet) {
                "No internet while on the camera's WiFi: if the phone has to leave camera WiFi to upload, camera originals will be kept."
            } else null
            DeleteAfterUploadConfirmDialog(
                files = listOf(target),
                targetCount = pendingUploadTargets?.size ?: 1,
                sourceLabel = sourceLabel,
                extraNote = extraNote,
                onConfirm = {
                    confirmSingleDeleteRun = false
                    startSingleUpload()
                },
                onDismiss = {
                    confirmSingleDeleteRun = false
                    pendingUploadItem = null
                    pendingUploadTargets = null
                },
            )
        }
    }

    if (showInfoSheet && currentItem != null) {
        val infoItem = currentItem
        val prog = state.progressMap[infoItem.key]
        var details by remember(infoItem.key) { mutableStateOf<MediaDetails?>(null) }
        var loadingDetails by remember(infoItem.key) { mutableStateOf(true) }
        LaunchedEffect(infoItem.key) {
            loadingDetails = true
            details = withContext(Dispatchers.IO) { loadMediaDetails(context, infoItem) }
            loadingDetails = false
        }
        ModalBottomSheet(onDismissRequest = { showInfoSheet = false }) {
            MediaInfoSheetContent(
                file = infoItem,
                progress = prog,
                details = details,
                loading = loadingDetails,
            )
        }
    }

    confirmDeleteKey?.let { key ->
        val target = items.firstOrNull { it.key == key }
        if (target == null) {
            confirmDeleteKey = null
        } else {
            AlertDialog(
                onDismissRequest = { confirmDeleteKey = null },
                icon = { Icon(Icons.Default.DeleteForever, null) },
                title = { Text("Delete ${target.displayName}?") },
                text = {
                    Text(
                        "This permanently deletes ${formatSize(target.sizeBytes)} from this device. Copies already in Google Photos stay there.",
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            confirmDeleteKey = null
                            vm.deleteSelectedOrKeys(setOf(target.key))
                        },
                    ) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDeleteKey = null }) { Text("Cancel") }
                },
            )
        }
    }

    confirmCleanupKey?.let { key ->
        val target = items.firstOrNull { it.key == key }
        if (target == null) {
            confirmCleanupKey = null
        } else {
            AlertDialog(
                onDismissRequest = { confirmCleanupKey = null },
                icon = { Icon(Icons.Default.CleaningServices, null) },
                title = { Text("Back up, then delete from phone?") },
                text = {
                    Text(
                        "GPic uploads ${target.displayName} (${formatSize(target.sizeBytes)}) to ${state.authEmail ?: "Google Photos"}, then deletes it from this phone once Google Photos has it.",
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        confirmCleanupKey = null
                        vm.startUpload(only = listOf(target), isCleanup = true)
                    }) { Text("Back up & delete") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmCleanupKey = null }) { Text("Cancel") }
                },
            )
        }
    }

    albumTargetKey?.let { targetKey ->
        var title by rememberSaveable(targetKey) { mutableStateOf("GPic Selection") }
        AlertDialog(
            onDismissRequest = { albumTargetKey = null },
            icon = { Icon(Icons.Default.PhotoAlbum, null) },
            title = { Text("Add to album") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Create a new Google Photos album with this item.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Album name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank(),
                    onClick = {
                        val albumTitle = title
                        albumTargetKey = null
                        vm.addKeysToAlbum(setOf(targetKey), albumTitle)
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { albumTargetKey = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PhotoPage(
    item: DjiFile,
    pageIndex: Int,
    pagerState: PagerState,
    cameraConnected: Boolean,
    onToggleControls: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
    onFetchCameraThumb: suspend () -> ByteArray?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imageLoader = remember(context) { (context.applicationContext as? GpicApp)?.imageLoader }
    val dm = context.resources.displayMetrics
    val maxW = dm.widthPixels.coerceAtLeast(1)
    val maxH = dm.heightPixels.coerceAtLeast(1)

    var retryNonce by remember(item.key) { mutableIntStateOf(0) }
    var scale by remember(item.key) { mutableFloatStateOf(ViewerMath.MIN_ZOOM) }
    var offset by remember(item.key) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imageSize by remember(item.key) { mutableStateOf(IntSize.Zero) }
    var doubleTapJob by remember(item.key) { mutableStateOf<Job?>(null) }

    LaunchedEffect(scale) {
        onZoomChanged(ViewerMath.shouldConsumePan(scale))
    }

    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != pageIndex) {
            doubleTapJob?.cancel()
            scale = ViewerMath.MIN_ZOOM
            offset = Offset.Zero
        } else {
            onZoomChanged(ViewerMath.shouldConsumePan(scale))
        }
    }

    val transformState = rememberTransformableState { centroid, zoomChange, panChange, _ ->
        doubleTapJob?.cancel()
        val (nextScale, cx, cy) = ViewerMath.pinchTransformStep(
            currentScale = scale,
            offsetX = offset.x,
            offsetY = offset.y,
            zoomChange = zoomChange,
            panX = panChange.x,
            panY = panChange.y,
            centroidX = if (centroid.isSpecified) centroid.x else Float.NaN,
            centroidY = if (centroid.isSpecified) centroid.y else Float.NaN,
            width = containerSize.width.toFloat(),
            height = containerSize.height.toFloat(),
            imageWidth = imageSize.width.toFloat(),
            imageHeight = imageSize.height.toFloat(),
        )
        scale = nextScale
        offset = Offset(cx, cy)
    }

    val localMissing = item.file != null && !item.file.exists()
    val cameraDisconnected = item.file == null && item.uri == null && item.cameraPath != null && !cameraConnected
    val cameraNoThumb = item.file == null && item.uri == null && item.cameraPath != null && item.cameraThumbPath.isNullOrBlank()
    val preflightError = when {
        localMissing -> "Local file missing: ${item.displayName}"
        cameraDisconnected -> "Camera disconnected — reconnect to view ${item.displayName}"
        cameraNoThumb -> "Preview unavailable for ${item.displayName}"
        imageLoader == null -> "Image loader unavailable"
        item.file == null && item.uri == null && item.cameraPath == null -> "No media source for ${item.displayName}"
        else -> null
    }

    if (preflightError != null) {
        InlineMediaError(
            icon = if (cameraDisconnected) Icons.Default.VideocamOff else Icons.Default.BrokenImage,
            message = preflightError,
            onTapBackground = onToggleControls,
            onRetry = { retryNonce++ },
        )
        return
    }

    val modelData: Any = when {
        item.file != null -> item.file
        item.uri != null -> item.uri
        else -> ThumbRequest(
            key = item.key,
            displayName = item.displayName,
            sizePx = maxOf(maxW, maxH),
            modifiedMs = item.lastModified,
            cameraThumbPath = item.cameraThumbPath,
            cameraStorage = item.cameraStorage,
            fetchCameraThumb = onFetchCameraThumb,
        )
    }

    val request = remember(context, modelData, maxW, maxH, retryNonce) {
        ImageRequest.Builder(context)
            .data(modelData)
            .size(Size(maxW, maxH))
            .scale(Scale.FIT)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .setParameter("retry", retryNonce, memoryCacheKey = null)
            .build()
    }

    var loadState by remember(item.key, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    if (loadState is AsyncImagePainter.State.Error) {
        val err = (loadState as AsyncImagePainter.State.Error).result.throwable
        InlineMediaError(
            icon = Icons.Default.BrokenImage,
            message = friendlyPhotoError(item.displayName, err),
            onTapBackground = onToggleControls,
            onRetry = {
                loadState = AsyncImagePainter.State.Empty
                retryNonce++
            },
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(item.key) {
                detectTapGestures(
                    onTap = { onToggleControls() },
                    onDoubleTap = { tap ->
                        val startScale = scale
                        val startOffset = offset
                        val (targetScale, tx, ty) = ViewerMath.doubleTapTarget(
                            currentScale = startScale,
                            tapX = tap.x,
                            tapY = tap.y,
                            width = containerSize.width.toFloat(),
                            height = containerSize.height.toFloat(),
                            imageWidth = imageSize.width.toFloat(),
                            imageHeight = imageSize.height.toFloat(),
                        )
                        doubleTapJob?.cancel()
                        doubleTapJob = scope.launch {
                            animate(
                                initialValue = 0f,
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            ) { t, _ ->
                                scale = startScale + (targetScale - startScale) * t
                                offset = Offset(
                                    x = startOffset.x + (tx - startOffset.x) * t,
                                    y = startOffset.y + (ty - startOffset.y) * t,
                                )
                            }
                        }
                    },
                )
            }
            .transformable(
                state = transformState,
                lockRotationOnZoomPan = true,
                canPan = { pan ->
                    ViewerMath.shouldConsumePan(
                        scale = scale,
                        panX = pan.x,
                        panY = pan.y,
                        offsetX = offset.x,
                        width = containerSize.width.toFloat(),
                        height = containerSize.height.toFloat(),
                        imageWidth = imageSize.width.toFloat(),
                        imageHeight = imageSize.height.toFloat(),
                    )
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = item.displayName,
            imageLoader = imageLoader!!,
            contentScale = ContentScale.Fit,
            onState = { st ->
                loadState = st
                if (st is AsyncImagePainter.State.Success) {
                    val d = st.result.drawable
                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                        imageSize = IntSize(d.intrinsicWidth, d.intrinsicHeight)
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
        if (loadState is AsyncImagePainter.State.Loading) {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPage(
    item: DjiFile,
    isSettled: Boolean,
    player: ExoPlayer,
    videoError: String?,
    videoLoading: Boolean,
    firstFrameRendered: Boolean,
    videoPlaying: Boolean,
    showControls: Boolean,
    onToggleControls: () -> Unit,
    onTogglePlay: () -> Unit,
    onRetry: () -> Unit,
    onFetchCameraThumb: suspend () -> ByteArray?,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { (context.applicationContext as? GpicApp)?.imageLoader }

    if (isSettled && videoError != null) {
        InlineMediaError(
            icon = Icons.Default.VideocamOff,
            message = videoError,
            onTapBackground = onToggleControls,
            onRetry = onRetry,
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(item.key) { detectTapGestures(onTap = { onToggleControls() }) },
        contentAlignment = Alignment.Center,
    ) {
        if (isSettled) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                },
                onRelease = { view ->
                    view.player = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Show cached video thumbnail on adjacent pages and until the first decoded video frame arrives.
        if (!isSettled || !firstFrameRendered) {
            VideoPosterImage(
                item = item,
                imageLoader = imageLoader,
                onFetchCameraThumb = onFetchCameraThumb,
            )
        }

        if (isSettled && videoLoading) {
            CircularProgressIndicator(color = Color.White)
        } else if (!isSettled || showControls) {
            Surface(
                onClick = if (isSettled) onTogglePlay else onToggleControls,
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.58f),
                contentColor = Color.White,
                modifier = Modifier.size(64.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isSettled && videoPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isSettled && videoPlaying) "Pause" else "Play",
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoPosterImage(
    item: DjiFile,
    imageLoader: coil.ImageLoader?,
    onFetchCameraThumb: suspend () -> ByteArray?,
) {
    val context = LocalContext.current
    val thumbUri = item.thumbUri ?: item.file?.let { Uri.fromFile(it).toString() }
    if (imageLoader == null || (thumbUri == null && item.cameraThumbPath == null)) return
    val reqData = remember(
        item.key,
        item.displayName,
        item.lastModified,
        thumbUri,
        item.cameraThumbPath,
        item.cameraStorage,
    ) {
        ThumbRequest(
            key = item.key,
            displayName = item.displayName,
            sizePx = DEFAULT_THUMB_SIZE_PX,
            modifiedMs = item.lastModified,
            thumbUri = thumbUri,
            cameraThumbPath = item.cameraThumbPath,
            cameraStorage = item.cameraStorage,
            fetchCameraThumb = onFetchCameraThumb,
        )
    }
    val request = remember(context, reqData) {
        ImageRequest.Builder(context)
            .data(reqData)
            .size(DEFAULT_THUMB_SIZE_PX)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = item.displayName,
        imageLoader = imageLoader,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun InlineMediaError(
    icon: ImageVector,
    message: String,
    onTapBackground: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onTap = { onTapBackground() }) }
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = message,
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            OutlinedButton(
                onClick = onRetry,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Retry")
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewerTopBar(
    index: Int,
    total: Int,
    canShare: Boolean,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onInfo: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent),
                ),
            )
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
        }
        Text(
            text = "${index + 1} / $total",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onShare, enabled = canShare) {
            Icon(
                Icons.Default.Share,
                contentDescription = "Share",
                tint = if (canShare) Color.White else Color.White.copy(alpha = 0.38f),
            )
        }
        IconButton(onClick = onInfo) {
            Icon(Icons.Default.Info, contentDescription = "Info", tint = Color.White)
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewerBottomBar(
    item: DjiFile,
    prog: FileProgress?,
    busy: Boolean,
    isSettledVideo: Boolean,
    videoPlaying: Boolean,
    videoPositionMs: Long,
    videoDurationMs: Long,
    muted: Boolean,
    onTogglePlay: () -> Unit,
    onSeekStart: (Long) -> Unit,
    onSeekFinish: () -> Unit,
    onToggleMute: () -> Unit,
    onUploadOrRetry: () -> Unit,
    onDelete: () -> Unit,
    onAddToAlbum: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                ),
            )
            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility.union(WindowInsets.displayCutout))
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        if (isSettledVideo) {
            val maxDur = videoDurationMs.coerceAtLeast(1L)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onTogglePlay) {
                    Icon(
                        imageVector = if (videoPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (videoPlaying) "Pause" else "Play",
                        tint = Color.White,
                    )
                }
                Text(
                    text = ViewerMetadata.formatClock(videoPositionMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
                Slider(
                    value = videoPositionMs.toFloat().coerceIn(0f, maxDur.toFloat()),
                    onValueChange = { onSeekStart(it.toLong()) },
                    onValueChangeFinished = onSeekFinish,
                    enabled = videoDurationMs > 0L,
                    valueRange = 0f..maxDur.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                    ),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text(
                    text = ViewerMetadata.formatClock(videoDurationMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
                IconButton(onClick = onToggleMute) {
                    Icon(
                        imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (muted) "Unmute" else "Mute",
                        tint = Color.White,
                    )
                }
            }
        }

        val action = ViewerMetadata.uploadActionState(prog, batchBusy = busy)
        val uploadIcon = when {
            action.isDone -> Icons.Default.CloudDone
            action.isRejected -> Icons.Default.Block
            action.isFailed -> Icons.Default.Refresh
            else -> Icons.Default.CloudUpload
        }
        val canDelete = !busy && item.cameraPath == null && (item.file != null || item.uri != null)

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerActionButton(
                icon = uploadIcon,
                label = action.label,
                enabled = action.canTap,
                showSpinner = action.isIndeterminate,
                onClick = onUploadOrRetry,
            )
            ViewerActionButton(
                icon = Icons.Default.Delete,
                label = "Delete",
                enabled = canDelete,
                onClick = onDelete,
            )
            ViewerActionButton(
                icon = Icons.Default.PhotoAlbum,
                label = "Add to album",
                enabled = !busy,
                onClick = onAddToAlbum,
            )
        }
    }
}

@Composable
private fun ViewerActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    showSpinner: Boolean = false,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = Color.White,
            disabledContentColor = Color.White.copy(alpha = 0.42f),
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (showSpinner) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                    color = Color.White.copy(alpha = 0.8f),
                )
            } else {
                Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MediaInfoSheetContent(
    file: DjiFile,
    progress: FileProgress?,
    details: MediaDetails?,
    loading: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = file.displayName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        HorizontalDivider()

        val dims = details?.let { ViewerMetadata.formatDimensions(it.width, it.height) }
        val gps = ViewerMetadata.formatGps(details?.lat, details?.lon)
        val captureTime = ViewerMetadata.formatCaptureTime(details?.takenMs ?: file.takenMs, file.lastModified)
        val durationMs = (details?.durationMs ?: 0L).takeIf { it > 0L } ?: file.durationMs

        InfoRow(label = "Size", value = "${file.typeLabel} · ${formatSize(file.sizeBytes)}")
        if (file.isVideo && durationMs > 0L) {
            InfoRow(label = "Duration", value = ViewerMetadata.formatClock(durationMs))
        }
        InfoRow(label = "Captured", value = captureTime)
        if (dims != null) {
            InfoRow(label = "Dimensions", value = dims)
        } else if (loading) {
            InfoRow(label = "Dimensions", value = "Reading…")
        }
        if (gps != null) {
            InfoRow(label = "Location", value = gps)
        }
        InfoRow(label = "Upload status", value = ViewerMetadata.formatUploadStatus(progress))
        InfoRow(label = "Source folder", value = file.group ?: if (file.cameraPath != null) "DJI Camera" else "Picked files")
        details?.unreadableReason?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(120.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

private data class MediaDetails(
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val lat: Double? = null,
    val lon: Double? = null,
    val takenMs: Long = 0L,
    val unreadableReason: String? = null,
)

private sealed interface VideoSourceResult {
    data class LocalUri(val uri: Uri) : VideoSourceResult
    data class CameraStream(val client: OkHttpClient, val url: String) : VideoSourceResult
    data class Unavailable(val reason: String) : VideoSourceResult
}

private fun resolveVideoSource(
    context: Context,
    item: DjiFile,
    cameraLink: CameraLink?,
    cameraState: CameraState,
): VideoSourceResult {
    if (item.file != null) {
        return if (item.file.exists()) VideoSourceResult.LocalUri(Uri.fromFile(item.file))
        else VideoSourceResult.Unavailable("Local file missing: ${item.displayName}")
    }
    if (item.uri != null) {
        val err = UriSource(context, item, item.uri).checkReadable()
        return if (err != null) VideoSourceResult.Unavailable(err)
        else VideoSourceResult.LocalUri(item.uri)
    }
    if (item.cameraPath != null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return VideoSourceResult.Unavailable("WiFi camera requires Android 10 or newer")
        }
        if (cameraState !is CameraState.Ready) {
            return VideoSourceResult.Unavailable("Camera disconnected — reconnect to play ${item.displayName}")
        }
        val client = cameraLink?.httpClient()
            ?: return VideoSourceResult.Unavailable("Camera WiFi unavailable — reconnect to play ${item.displayName}")
        val url = cameraLink.url(PathAddressing.byPath(item.cameraStorage, item.cameraPath))
        return VideoSourceResult.CameraStream(client, url)
    }
    return VideoSourceResult.Unavailable("No video source for ${item.displayName}")
}

private fun loadMediaDetails(context: Context, file: DjiFile): MediaDetails {
    if (file.file != null) {
        if (!file.file.exists()) return MediaDetails(takenMs = file.takenMs, unreadableReason = "Local file missing")
        return if (file.isVideo) readLocalVideoDetails(file.file.absolutePath, file.takenMs, file.lastModified, file.durationMs)
        else readLocalPhotoDetails(file.file.absolutePath, file.takenMs, file.lastModified)
    }
    if (file.uri != null) {
        val src = UriSource(context, file, file.uri)
        val err = src.checkReadable()
        if (err != null) return MediaDetails(takenMs = file.takenMs, unreadableReason = err)
        if (file.isVideo) {
            return readUriVideoDetails(context, file.uri, file.takenMs, file.lastModified, file.durationMs)
        }
        val capture = src.captureInfo()
        var width = 0
        var height = 0
        var orientation = ExifInterface.ORIENTATION_NORMAL
        runCatching {
            src.open(0).use { s ->
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(s, null, opts)
                width = opts.outWidth.coerceAtLeast(0)
                height = opts.outHeight.coerceAtLeast(0)
            }
        }
        runCatching {
            src.open(0).use { s ->
                orientation = ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }
        val (w, h) = ViewerMetadata.orientedDimensions(width, height, orientation)
        return MediaDetails(
            width = w,
            height = h,
            lat = capture.lat,
            lon = capture.lon,
            takenMs = capture.takenMs,
        )
    }
    return MediaDetails(takenMs = file.takenMs)
}

private fun readLocalPhotoDetails(path: String, fallbackTaken: Long, lastModified: Long): MediaDetails {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeFile(path, opts) }
    var w = opts.outWidth.coerceAtLeast(0)
    var h = opts.outHeight.coerceAtLeast(0)
    var lat: Double? = null
    var lon: Double? = null
    var taken = fallbackTaken
    runCatching {
        val exif = ExifInterface(path)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val oriented = ViewerMetadata.orientedDimensions(w, h, orientation)
        w = oriented.first
        h = oriented.second
        val parsed = com.gpic.android.data.cleanup.parseExifDate(
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
            exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
        )
        if (parsed != null) taken = parsed
        val ll = FloatArray(2)
        @Suppress("DEPRECATION")
        if (exif.getLatLong(ll) && !(ll[0] == 0f && ll[1] == 0f)) {
            lat = ll[0].toDouble()
            lon = ll[1].toDouble()
        }
    }
    return MediaDetails(width = w, height = h, lat = lat, lon = lon, takenMs = taken.takeIf { it > 0 } ?: lastModified)
}

private fun readLocalVideoDetails(path: String, fallbackTaken: Long, lastModified: Long, fallbackDurationMs: Long): MediaDetails {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        extractVideoRetrieverDetails(retriever, fallbackTaken, lastModified, fallbackDurationMs)
    } catch (_: Exception) {
        MediaDetails(durationMs = fallbackDurationMs, takenMs = fallbackTaken.takeIf { it > 0 } ?: lastModified)
    } finally {
        runCatching { retriever.release() }
    }
}

private fun readUriVideoDetails(context: Context, uri: Uri, fallbackTaken: Long, lastModified: Long, fallbackDurationMs: Long): MediaDetails {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        extractVideoRetrieverDetails(retriever, fallbackTaken, lastModified, fallbackDurationMs)
    } catch (_: Exception) {
        MediaDetails(durationMs = fallbackDurationMs, takenMs = fallbackTaken.takeIf { it > 0 } ?: lastModified)
    } finally {
        runCatching { retriever.release() }
    }
}

private fun extractVideoRetrieverDetails(
    retriever: MediaMetadataRetriever,
    fallbackTaken: Long,
    lastModified: Long,
    fallbackDurationMs: Long,
): MediaDetails {
    val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
    val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
    val (w, h) = if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
    val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    val gps = ViewerMetadata.parseIso6709Location(
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION),
    )
    return MediaDetails(
        width = w,
        height = h,
        durationMs = dur.takeIf { it > 0L } ?: fallbackDurationMs,
        lat = gps?.first,
        lon = gps?.second,
        takenMs = fallbackTaken.takeIf { it > 0 } ?: lastModified,
    )
}

private fun shareMedia(context: Context, item: DjiFile): String? {
    val shareUri = when {
        item.file != null -> {
            if (!item.file.exists()) return "Local file missing: ${item.displayName}"
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", item.file)
            }.getOrElse { return "Can't share this file: ${it.message ?: it.javaClass.simpleName}" }
        }
        item.uri != null -> item.uri
        else -> return "Download from camera first to share"
    }
    val mime = ViewerMetadata.mimeTypeFor(item.displayName, item.isVideo)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, shareUri)
        clipData = ClipData.newUri(context.contentResolver, item.displayName, shareUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
        context.startActivity(Intent.createChooser(intent, item.displayName))
        null
    }.getOrElse { "No app available to share ${item.displayName}" }
}

private fun friendlyPhotoError(name: String, err: Throwable): String = when (err) {
    is SecurityException -> "Permission lost for $name. Re-pick folder or files, then retry."
    is FileNotFoundException -> "File not found (disconnected?): $name"
    else -> "Couldn't load $name${err.message?.let { ": $it" } ?: ""}"
}

private fun friendlyVideoError(error: PlaybackException): String {
    val cause = error.cause
    return when {
        cause is SecurityException -> "Permission lost for video. Re-pick folder or files, then retry."
        cause is FileNotFoundException -> "Video file not found (disconnected?)"
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Camera connection lost while playing video"
        else -> error.message ?: "Couldn't play video"
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(UnstableApi::class)
private class CameraOkHttpDataSource(
    private val client: OkHttpClient,
    private val totalSize: Long,
) : BaseDataSource(/* isNetwork = */ true) {
    private var response: Response? = null
    private var stream: InputStream? = null
    private var opened = false
    private var uri: Uri? = null
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.position + dataSpec.length - 1 else null
        val req = Request.Builder()
            .url(dataSpec.uri.toString())
            .apply {
                if (dataSpec.position > 0L || end != null) {
                    header("Range", if (end != null) "bytes=${dataSpec.position}-$end" else "bytes=${dataSpec.position}-")
                }
            }
            .build()
        val resp = try {
            client.newCall(req).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        response = resp
        if (!resp.isSuccessful) {
            val code = resp.code
            closeConnection()
            throw IOException("Camera answered HTTP $code")
        }
        val body = resp.body ?: run {
            closeConnection()
            throw IOException("Empty camera response")
        }
        stream = body.byteStream()
        val contentLength = body.contentLength()
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            contentLength >= 0L -> contentLength
            totalSize > dataSpec.position -> totalSize - dataSpec.position
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), bytesRemaining).toInt()
        val read = stream?.read(buffer, offset, toRead) ?: return C.RESULT_END_OF_INPUT
        if (read == -1) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        closeConnection()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeConnection() {
        runCatching { stream?.close() }
        runCatching { response?.close() }
        stream = null
        response = null
    }
}
