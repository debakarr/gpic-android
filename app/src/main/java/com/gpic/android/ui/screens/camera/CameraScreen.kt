package com.gpic.android.ui.screens.camera

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.gpic.android.R
import com.gpic.android.camera.CameraState
import com.gpic.android.camera.FoundCamera
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.dji.MediaKind
import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.data.upload.UriSource
import com.gpic.android.ui.components.AuthRequiredBanner
import com.gpic.android.ui.components.CancelUploadConfirmDialog
import com.gpic.android.ui.components.DeleteAfterUploadConfirmDialog
import com.gpic.android.ui.components.UploadConfirmSheet
import com.gpic.android.ui.screens.home.FileThumb
import com.gpic.android.ui.screens.home.FolderList
import com.gpic.android.ui.screens.home.GpicGradientProgressBar
import com.gpic.android.ui.screens.home.GpicUploadFab
import com.gpic.android.ui.screens.home.HomeUiState
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.ListFilter
import com.gpic.android.ui.screens.home.ListFilterRow
import com.gpic.android.ui.screens.home.ScrollToTopFab
import com.gpic.android.ui.screens.home.Source
import com.gpic.android.ui.screens.home.TypeFilterRow
import com.gpic.android.ui.screens.home.formatVideoDuration
import com.gpic.android.ui.screens.home.mediaPermissions
import com.gpic.android.ui.screens.home.plural
import com.gpic.android.ui.screens.home.rememberStartUpload
import com.gpic.android.ui.theme.GpicBentoColors
import com.gpic.android.ui.theme.GpicBrandColors
import com.gpic.android.ui.theme.tabular
import com.gpic.android.util.formatSize
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    vm: HomeViewModel,
    onOpenLibrary: () -> Unit,
    onNavigateAuth: () -> Unit = {},
    onOpenViewer: (Int) -> Unit = {},
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val busy = state.uploadRunning
    val prefs = remember { context.getSharedPreferences("gpic_prefs", Context.MODE_PRIVATE) }

    val cameraFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            vm.selectSource(Source.DEVICE, restore = false)
            vm.addDjiFolder(uri)
        }
    }

    val mediaPerms = remember { mediaPermissions() }
    fun mediaGranted() = mediaPerms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var pendingFolderPick by rememberSaveable { mutableStateOf(false) }
    val mediaPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (pendingFolderPick) {
            pendingFolderPick = false
            cameraFolderPicker.launch(null)
        }
    }
    fun mediaPromptBlocked(): Boolean {
        val activity = context as? Activity ?: return false
        return prefs.getBoolean("media_perm_asked", false) &&
            mediaPerms.none { activity.shouldShowRequestPermissionRationale(it) }
    }
    fun pickUsbFolder() {
        if (mediaGranted() || mediaPromptBlocked()) {
            cameraFolderPicker.launch(null)
        } else {
            pendingFolderPick = true
            prefs.edit().putBoolean("media_perm_asked", true).apply()
            mediaPermLauncher.launch(mediaPerms)
        }
    }

    val cameraPerms = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }.toTypedArray()
    }
    fun cameraPermsGranted() = cameraPerms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    fun cameraPromptBlocked(): Boolean {
        val activity = context as? Activity ?: return false
        return prefs.getBoolean("camera_perm_asked", false) &&
            !cameraPermsGranted() &&
            cameraPerms.none { activity.shouldShowRequestPermissionRationale(it) }
    }

    var permDenied by remember { mutableStateOf(false) }
    var permBlocked by remember { mutableStateOf(cameraPromptBlocked()) }

    LifecycleResumeEffect(Unit) {
        vm.refreshUsb()
        if (cameraPermsGranted()) {
            permDenied = false
            permBlocked = false
        } else {
            permBlocked = cameraPromptBlocked()
        }
        onPauseOrDispose {}
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val anyDenied = res.values.any { !it }
        permDenied = anyDenied
        permBlocked = anyDenied && cameraPromptBlocked()
        if (!anyDenied) vm.cameraLink?.startScan()
    }
    val startCameraScan: () -> Unit = {
        if (cameraPermsGranted()) {
            permDenied = false
            permBlocked = false
            vm.cameraLink?.startScan()
        } else if (cameraPromptBlocked()) {
            permDenied = true
            permBlocked = true
        } else {
            prefs.edit().putBoolean("camera_perm_asked", true).apply()
            cameraPermLauncher.launch(cameraPerms)
        }
    }
    val openAppSettings: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
            val permName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Nearby devices" else "Location"
            Toast.makeText(context, "Permissions → $permName → Allow", Toast.LENGTH_LONG).show()
        }
    }

    var showCameraUploadConfirm by rememberSaveable { mutableStateOf(false) }
    var confirmCameraDeleteRun by remember { mutableStateOf(false) }
    var confirmCancelUpload by remember { mutableStateOf(false) }
    var pendingUploadFiles by remember { mutableStateOf<List<DjiFile>>(emptyList()) }
    var pendingTargets by remember { mutableStateOf<List<UploadTarget>?>(null) }
    var pendingDeleteAfter by remember { mutableStateOf(false) }
    val startCameraUpload = rememberStartUpload {
        vm.startCameraUpload(
            only = pendingUploadFiles.takeIf { it.isNotEmpty() },
            targets = pendingTargets,
            deleteAfterOverride = pendingDeleteAfter,
        )
        pendingTargets = null
        pendingUploadFiles = emptyList()
    }
    var confirmClearStaged by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    val toTop: () -> Unit = { scope.launch { listState.animateScrollToItem(0) } }
    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }

    val ran = state.cameraRan && state.progressMap.isNotEmpty()
    val settledStatuses = remember { setOf(UploadStatus.COMPLETED, UploadStatus.SKIPPED, UploadStatus.REJECTED) }
    val activeStatuses = remember {
        setOf(
            UploadStatus.PREPARING, UploadStatus.HASHING, UploadStatus.CHECKING,
            UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.COMMITTING,
            UploadStatus.DOWNLOADING,
        )
    }
    val retryableStatuses = remember { setOf(UploadStatus.ERROR, UploadStatus.CANCELLED) }
    val retryableFiles = remember(ran, state.cameraFilteredFiles, state.progressMap) {
        if (!ran) emptyList()
        else state.cameraFilteredFiles.filter { state.progressMap[it.key]?.status in retryableStatuses }
    }
    val unUploadedFiles = remember(ran, state.cameraFilteredFiles, state.progressMap) {
        if (!ran) state.cameraFilteredFiles
        else state.cameraFilteredFiles.filter {
            val st = state.progressMap[it.key]?.status
            st == null || (st !in settledStatuses && st !in retryableStatuses)
        }
    }
    val unUploadedBytes = remember(unUploadedFiles) { unUploadedFiles.sumOf { it.sizeBytes } }
    val activeTransferCount = remember(ran, state.cameraFilteredFiles, state.progressMap) {
        if (!ran) 0
        else state.cameraFilteredFiles.count { state.progressMap[it.key]?.status in activeStatuses }
    }
    val queuedTransferCount = remember(ran, state.cameraFilteredFiles, state.progressMap) {
        if (!ran) state.cameraFilteredFiles.size
        else state.cameraFilteredFiles.count {
            val st = state.progressMap[it.key]?.status
            st == null || st == UploadStatus.PENDING || st == UploadStatus.QUEUED || st in activeStatuses
        }
    }
    val verifiedFiles = remember(ran, state.cameraFilteredFiles, state.progressMap) {
        if (!ran) emptyList()
        else state.cameraFilteredFiles.filter {
            val st = state.progressMap[it.key]?.status
            st == UploadStatus.COMPLETED || st == UploadStatus.SKIPPED
        }
    }
    val verifiedBytes = remember(verifiedFiles) { verifiedFiles.sumOf { it.sizeBytes } }
    val indexByKey = remember(state.cameraFilteredFiles) {
        state.cameraFilteredFiles.withIndex().associate { (idx, file) -> file.key to idx }
    }

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        topBar = {
            TopAppBar(
                title = { Text("Camera Import", fontWeight = FontWeight.SemiBold) },
                actions = {
                    val canScan = state.cameraSupported && !busy &&
                        state.camera !is CameraState.Connecting &&
                        state.camera !is CameraState.AwaitingApproval
                    if (canScan) {
                        IconButton(onClick = startCameraScan) {
                            Icon(Icons.Default.Refresh, contentDescription = "Scan for camera")
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScrollToTopFab(visible = scrolledDown, onClick = toTop)
                val ready = state.cameraFilteredFiles.isNotEmpty() && !busy && state.hasAuth && state.authProblem == null
                if (ready && retryableFiles.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = { vm.retryFailed() },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        icon = { Icon(Icons.Default.Refresh, null) },
                        text = { Text("Retry ${plural(retryableFiles.size, "file")}", style = MaterialTheme.typography.labelLarge.tabular()) },
                    )
                }
                if (ready && unUploadedFiles.isNotEmpty()) {
                    GpicUploadFab(
                        label = "Upload",
                        count = unUploadedFiles.size,
                        sizeLabel = formatSize(unUploadedBytes),
                        onClick = {
                            pendingUploadFiles = unUploadedFiles
                            showCameraUploadConfirm = true
                        },
                    )
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "camera-hero") {
                CameraHeroConnectionCard(
                    state = state,
                    queuedCount = queuedTransferCount,
                    permDenied = permDenied || permBlocked,
                    permBlocked = permBlocked,
                    onScan = startCameraScan,
                    onOpenSettings = openAppSettings,
                    onConnect = { vm.cameraLink?.connect(it) },
                    onDisconnect = vm::disconnectCamera,
                    onSelectStream = vm::setCameraStream,
                )
            }

            if (state.cameraSupported && (state.stagedBytes > 0 || state.cameraFiles.isNotEmpty())) {
                item(key = "staged-strip") {
                    CameraStagedSummaryStrip(
                        stagedCount = state.stagedCount,
                        stagedBytes = state.stagedBytes,
                        verifiedCount = verifiedFiles.size,
                        verifiedBytes = verifiedBytes,
                        enabled = !busy,
                        onVerifyAndClean = { confirmClearStaged = true },
                    )
                }
            }

            item(key = "usb-folder") {
                UsbCameraFolderCard(
                    state = state,
                    enabled = !busy && !state.isScanning,
                    onPickFolder = ::pickUsbFolder,
                    onRemoveFolder = vm::removeDjiFolder,
                    onOpenLibrary = onOpenLibrary,
                )
            }

            if (state.cameraFiles.isNotEmpty()) {
                if (!state.hasAuth || state.authProblem != null) {
                    item(key = "auth-banner") {
                        AuthRequiredBanner(
                            hasAuth = state.hasAuth,
                            authProblem = state.authProblem,
                            fileCount = state.cameraFilteredFiles.size.takeIf { it > 0 } ?: state.cameraFiles.size,
                            onFixAuth = onNavigateAuth,
                        )
                    }
                }
                item(key = "camera-type-filter") {
                    TypeFilterRow(
                        files = state.cameraFiles,
                        typeFilter = state.typeFilter,
                        enabled = !busy,
                        onToggle = vm::toggleType,
                        showAllChip = true,
                        onSelectAll = vm::selectAllTypes,
                    )
                }
                val counts = ListFilter.entries.associateWith { f ->
                    state.cameraFilteredFiles.count { f.matches(state.progressMap[it.key]?.status) }
                }
                val filter = if (ran) listFilter else ListFilter.ALL
                item(key = "camera-files-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Transfer Queue",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val countLabel = when {
                                busy && activeTransferCount > 0 -> " · $activeTransferCount active"
                                state.cameraFilteredFiles.size != state.cameraFiles.size ->
                                    " · ${state.cameraFilteredFiles.size} of ${state.cameraFiles.size}"
                                else -> " · ${plural(state.cameraFilteredFiles.size, "item")}"
                            }
                            Text(
                                text = countLabel,
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (busy) {
                                TextButton(
                                    onClick = { confirmCancelUpload = true },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("Cancel")
                                }
                            }
                        }
                        if (ran) {
                            ListFilterRow(
                                selected = listFilter,
                                counts = counts,
                                onSelect = { listFilter = it },
                            )
                        }
                    }
                }
                val cameraConnected = state.camera is CameraState.Ready
                val toShow = if (!ran) state.cameraFilteredFiles else state.cameraFilteredFiles.filter {
                    filter.matches(state.progressMap[it.key]?.status)
                }
                items(toShow, key = { it.key }) { f ->
                    val viewerIndex = indexByKey[f.key] ?: 0
                    CameraTransferRow(
                        file = f,
                        prog = state.progressMap[f.key],
                        onFetchCameraThumb = if (f.cameraThumbPath != null && cameraConnected) {
                            { vm.fetchCameraThumb(f) }
                        } else null,
                        onClick = { onOpenViewer(viewerIndex) },
                    )
                }
            }

            item(key = "fab-spacer") { Spacer(Modifier.height(84.dp)) }
        }
    }

    if (confirmCancelUpload) {
        CancelUploadConfirmDialog(
            onConfirm = {
                confirmCancelUpload = false
                vm.cancelUpload()
            },
            onDismiss = { confirmCancelUpload = false },
        )
    }

    if (showCameraUploadConfirm && state.config.credentials.isNotEmpty()) {
        val camTitle = (state.camera as? CameraState.Ready)?.camera?.name ?: "Camera"
        val filesToConfirm = pendingUploadFiles.ifEmpty { unUploadedFiles.ifEmpty { state.cameraFilteredFiles } }
        val bytesToConfirm = filesToConfirm.sumOf { it.sizeBytes }
        UploadConfirmSheet(
            title = "Upload ${plural(filesToConfirm.size, "file")}",
            subtitle = "${formatSize(bytesToConfirm)} · $camTitle",
            credentials = state.config.credentials,
            activeEmail = state.authEmail,
            serviceProblem = vm::serviceProblem,
            isCamera = true,
            cameraStream = state.config.cameraStream,
            deleteAfterUpload = state.config.deleteAfterUpload,
            onFixAccount = {
                showCameraUploadConfirm = false
                onNavigateAuth()
            },
            onConfirm = { targets, deleteAfter ->
                showCameraUploadConfirm = false
                pendingUploadFiles = filesToConfirm
                pendingTargets = targets
                pendingDeleteAfter = deleteAfter
                if (deleteAfter) {
                    confirmCameraDeleteRun = true
                } else {
                    startCameraUpload()
                }
            },
            onDismiss = { showCameraUploadConfirm = false },
        )
    }

    if (confirmCameraDeleteRun) {
        val ready = state.camera as? CameraState.Ready
        val extraNote = if (ready != null && !ready.hasInternet) {
            "No internet while on the camera's WiFi: if the phone has to leave camera WiFi to upload, camera originals will be kept."
        } else null
        val filesForDelete = pendingUploadFiles.ifEmpty { state.cameraFilteredFiles }
        DeleteAfterUploadConfirmDialog(
            files = filesForDelete,
            targetCount = pendingTargets?.size ?: 1,
            sourceLabel = "camera",
            extraNote = extraNote,
            onConfirm = {
                confirmCameraDeleteRun = false
                startCameraUpload()
            },
            onDismiss = {
                confirmCameraDeleteRun = false
                pendingTargets = null
                pendingUploadFiles = emptyList()
            },
        )
    }

    if (confirmClearStaged) {
        AlertDialog(
            onDismissRequest = { confirmClearStaged = false },
            icon = { Icon(Icons.Default.SdStorage, null) },
            title = { Text("Delete camera downloads?") },
            text = {
                Text(
                    "GPic keeps camera files it downloaded on this phone (${plural(state.stagedCount, "file")}, " +
                        "${formatSize(state.stagedBytes)}) so a cancelled or failed upload can retry without the camera. " +
                        "This frees that space. The files stay on the camera, and uploading them again downloads them again."
                )
            },
            confirmButton = {
                Button(onClick = { confirmClearStaged = false; vm.clearStagedDownloads() }) { Text("Delete copies") }
            },
            dismissButton = { TextButton(onClick = { confirmClearStaged = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraHeroConnectionCard(
    state: HomeUiState,
    queuedCount: Int,
    permDenied: Boolean,
    permBlocked: Boolean,
    onScan: () -> Unit,
    onOpenSettings: () -> Unit,
    onConnect: (FoundCamera) -> Unit,
    onDisconnect: () -> Unit,
    onSelectStream: (Boolean) -> Unit,
) {
    val bento = GpicBentoColors.current
    val busy = state.uploadRunning
    val cs = state.camera
    val cameraTitle = when (cs) {
        is CameraState.Ready -> cs.camera.name
        is CameraState.Connecting -> cs.camera.name
        is CameraState.AwaitingApproval -> cs.camera.name
        else -> "DJI Action 4"
    }
    val transportLabel = when {
        cs is CameraState.Ready && state.usbConnected -> "Connected · USB-C / WiFi"
        cs is CameraState.Ready -> "Connected · WiFi"
        cs is CameraState.Connecting -> "Connecting · WiFi"
        cs is CameraState.AwaitingApproval -> "Approve on camera · WiFi"
        cs is CameraState.Failed -> "Connection failed"
        state.usbConnected -> "Connected · USB-C"
        !state.cameraSupported -> "USB-C only"
        else -> "WiFi · USB-C"
    }
    val connected = cs is CameraState.Ready || state.usbConnected
    val emeraldAccent = GpicBrandColors.emeraldAccent()
    val statusContainer = when {
        cs is CameraState.Failed -> MaterialTheme.colorScheme.errorContainer
        cs is CameraState.Connecting || cs is CameraState.AwaitingApproval -> MaterialTheme.colorScheme.tertiaryContainer
        connected -> GpicBrandColors.emeraldContainer()
        else -> bento.peachChipSurface
    }
    val statusContent = when {
        cs is CameraState.Failed -> MaterialTheme.colorScheme.onErrorContainer
        cs is CameraState.Connecting || cs is CameraState.AwaitingApproval -> MaterialTheme.colorScheme.onTertiaryContainer
        connected -> GpicBrandColors.onEmeraldContainer()
        else -> bento.peachInk
    }
    val statusIcon = when {
        cs is CameraState.Failed -> Icons.Default.ErrorOutline
        cs is CameraState.Connecting || cs is CameraState.AwaitingApproval -> Icons.Default.Sync
        connected -> Icons.Default.CheckCircle
        else -> Icons.Default.Wifi
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.dp, if (connected) emeraldAccent.copy(alpha = 0.45f) else bento.bentoBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bento.peachBrush)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = cameraTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = bento.peachInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (cs is CameraState.Ready && !busy) {
                            TextButton(
                                onClick = onDisconnect,
                                colors = ButtonDefaults.textButtonColors(contentColor = bento.peachInk),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text("Disconnect", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = statusContainer,
                        contentColor = statusContent,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(statusIcon, contentDescription = null, modifier = Modifier.size(13.dp))
                            Text(
                                text = transportLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (state.cameraFiles.isNotEmpty()) {
                            val storages = remember(state.cameraFiles) {
                                state.cameraFiles.map { it.cameraStorage }.distinct().size
                            }
                            val volSuffix = if (storages > 1) " · $storages vols" else ""
                            CameraMetaPill(
                                icon = Icons.Default.SdStorage,
                                text = "${plural(state.cameraFiles.size, "file")} · ${formatSize(state.cameraFilesBytes)}$volSuffix",
                                containerColor = bento.peachChipSurface,
                                contentColor = bento.peachInk,
                            )
                        }
                        if (queuedCount > 0 && state.cameraFiles.isNotEmpty()) {
                            CameraMetaPill(
                                icon = Icons.Default.CloudUpload,
                                text = "$queuedCount queued",
                                containerColor = bento.peachChipSurface,
                                contentColor = bento.peachInk,
                            )
                        }
                        if (state.stagedCount > 0) {
                            CameraMetaPill(
                                icon = Icons.Default.DownloadDone,
                                text = "${state.stagedCount} staged · ${formatSize(state.stagedBytes)}",
                                containerColor = bento.peachChipSurface,
                                contentColor = bento.peachInk,
                            )
                        }
                        if (state.cameraFiles.isEmpty() && state.stagedCount == 0 && state.cameraSupported) {
                            CameraMetaPill(
                                icon = Icons.Default.Bluetooth,
                                text = "BLE pair · 5 GHz WiFi",
                                containerColor = bento.peachChipSurface,
                                contentColor = bento.peachInk,
                            )
                        }
                    }
                }
                Image(
                    painter = painterResource(id = R.drawable.spot_camera),
                    contentDescription = "DJI Action camera",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(84.dp),
                )
            }

            if (!state.cameraSupported) {
                Text(
                    text = "Connect your camera over USB-C and pick its DCIM folder below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = bento.peachSubtleInk,
                )
            } else {
                when (cs) {
                    CameraState.Idle -> {
                        Text(
                            text = "Turn the camera on (screen awake). GPic pairs via Bluetooth, joins the camera's WiFi, and lists its files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = bento.peachSubtleInk,
                        )
                        Button(
                            onClick = onScan,
                            enabled = !busy,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = bento.ctaContainer,
                                contentColor = bento.ctaContent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.BluetoothSearching, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Find camera", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is CameraState.Scanning -> {
                        Text(
                            text = if (cs.found.isEmpty()) {
                                if (cs.active) "Looking for DJI cameras nearby…" else "No camera found. Keep the camera awake next to this phone."
                            } else {
                                "Tap Connect, then approve the pairing prompt on the camera screen."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (cs.active) {
                            GpicGradientProgressBar(
                                progress = null,
                                height = 5.dp,
                                contentDescription = "Scanning for cameras",
                            )
                        }
                        cs.found.forEach { cam ->
                            val signalLabel = when {
                                cam.rssi >= -65 -> "Strong"
                                cam.rssi >= -80 -> "Fair"
                                else -> "Weak"
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.Videocam, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(cam.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            "${cam.model.name} • $signalLabel (${cam.rssi} dBm)",
                                            style = MaterialTheme.typography.bodySmall.tabular(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    FilledTonalButton(onClick = { onConnect(cam) }, enabled = !busy) { Text("Connect") }
                                }
                            }
                        }
                        if (!cs.active) {
                            OutlinedButton(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                                Text("Scan again")
                            }
                        }
                    }
                    is CameraState.Connecting -> {
                        CameraConnectionStepper(cs)
                        Text(
                            text = cs.step,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        GpicGradientProgressBar(progress = cs.progress, height = 5.dp)
                        TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                    }
                    is CameraState.AwaitingApproval -> {
                        CameraConnectionStepper(cs)
                        Text(
                            text = "${cs.camera.name} is asking to pair. Tap the check mark on the camera's screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        GpicGradientProgressBar(
                            progress = null,
                            height = 5.dp,
                            contentDescription = "Waiting for pairing approval on camera",
                        )
                        TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                    }
                    is CameraState.Ready -> {
                        CameraConnectionStepper(cs)
                        if (state.config.cameraStream && !cs.hasInternet) {
                            Text(
                                "This phone has no internet while on the camera's WiFi (no mobile data), so files will be downloaded first.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        if (state.config.deleteAfterUpload) {
                            Text(
                                "Delete after upload is enabled — verified files will be removed from the camera after confirmation.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    is CameraState.Failed -> {
                        Text(
                            text = cs.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            cs.camera?.let { cam ->
                                Button(onClick = { onConnect(cam) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                                    Text("Retry")
                                }
                            }
                            OutlinedButton(onClick = onScan, enabled = !busy, modifier = Modifier.weight(1f)) {
                                Text("Scan again")
                            }
                        }
                    }
                }
            }

            if (permDenied) {
                val permMessage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    "GPic needs Nearby devices permission to find and pair with the camera."
                } else {
                    "GPic needs Location permission to scan for the camera over Bluetooth."
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = permMessage,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = if (permBlocked) onOpenSettings else onScan,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                        ) {
                            Text(if (permBlocked) "Open Settings" else "Allow")
                        }
                    }
                }
            }

            if (!busy) {
                state.notice?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (state.cameraSupported) {
                HorizontalDivider(color = bento.bentoBorder)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val segColors = SegmentedButtonDefaults.colors(
                        activeContainerColor = bento.ctaContainer,
                        activeContentColor = bento.ctaContent,
                        activeBorderColor = bento.ctaContainer,
                        inactiveContainerColor = bento.peachChipSurface,
                        inactiveContentColor = bento.peachInk,
                        inactiveBorderColor = bento.bentoBorder,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = !state.config.cameraStream,
                            onClick = { onSelectStream(false) },
                            enabled = !busy,
                            colors = segColors,
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            icon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Download", fontWeight = if (!state.config.cameraStream) FontWeight.SemiBold else FontWeight.Medium) },
                        )
                        SegmentedButton(
                            selected = state.config.cameraStream,
                            onClick = { onSelectStream(true) },
                            enabled = !busy,
                            colors = segColors,
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            icon = { Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Stream", fontWeight = if (state.config.cameraStream) FontWeight.SemiBold else FontWeight.Medium) },
                        )
                    }
                    Text(
                        text = if (state.config.cameraStream) {
                            "Streams straight to Google Photos — uses no phone space; requires mobile data on camera WiFi."
                        } else {
                            "Downloads to phone first — works on any phone without mobile data."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = bento.peachSubtleInk,
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraMetaPill(
    icon: ImageVector,
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(0.75.dp, GpicBentoColors.current.bentoBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp), tint = contentColor)
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CameraTransferRow(
    file: DjiFile,
    prog: FileProgress?,
    onFetchCameraThumb: (suspend () -> ByteArray?)?,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val active = prog != null && prog.status in setOf(
        UploadStatus.PREPARING, UploadStatus.HASHING, UploadStatus.CHECKING,
        UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.COMMITTING,
        UploadStatus.DOWNLOADING,
    )
    val synced = prog?.status == UploadStatus.COMPLETED || prog?.status == UploadStatus.SKIPPED
    val failed = prog?.status == UploadStatus.ERROR
    val gpsIntact = file.cameraPath != null || prog?.staleKey != null
    val emeraldAccent = GpicBrandColors.emeraldAccent()
    val emeraldContainer = GpicBrandColors.emeraldContainer()
    val onEmeraldContainer = GpicBrandColors.onEmeraldContainer()

    val mediaMeta = remember(file.kind, file.extension, file.sizeBytes, file.durationMs) {
        val kindTag = when {
            file.isVideo -> formatVideoDuration(file.durationMs).ifEmpty { "VIDEO" }
            file.kind == MediaKind.RAW -> file.extension.uppercase().ifEmpty { "RAW" }
            else -> file.extension.uppercase().ifEmpty { "PHOTO" }
        }
        "$kindTag · ${formatSize(file.sizeBytes)}"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                failed -> MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                synced -> emeraldAccent.copy(alpha = 0.35f)
                else -> GpicBrandColors.hairlineBorder()
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FileThumb(
                    file = file,
                    onFetchCameraThumb = onFetchCameraThumb,
                    size = 52.dp,
                    cornerRadius = 10.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = file.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            active -> Text(
                                text = "${prog.percentage.toInt()}%",
                                style = MaterialTheme.typography.labelLarge.tabular(),
                                fontWeight = FontWeight.Bold,
                                color = emeraldAccent,
                            )
                            synced -> Surface(
                                shape = CircleShape,
                                color = emeraldContainer,
                                contentColor = onEmeraldContainer,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Icon(Icons.Default.CheckCircle, null, modifier = Modifier.size(12.dp))
                                    Text(
                                        text = if (prog.status == UploadStatus.SKIPPED) "Verified" else "Synced",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Error,
                                    contentDescription = "Failed",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                IconButton(
                                    onClick = {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(
                                            ClipData.newPlainText(
                                                "gpic-error",
                                                "FAIL ${file.displayName} [${prog.status}] ${prog.message} (err=${prog.error})",
                                            ),
                                        )
                                        Toast.makeText(ctx, "Error copied", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy error", modifier = Modifier.size(16.dp))
                                }
                            }
                            prog?.status == UploadStatus.CANCELLED || prog?.status == UploadStatus.REJECTED -> {
                                Icon(
                                    Icons.Default.Block,
                                    contentDescription = prog.statusLabel,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = if (prog != null && (active || failed)) {
                            "$mediaMeta · ${prog.detailLine}"
                        } else if (prog == null) {
                            mediaMeta
                        } else {
                            "$mediaMeta · ${prog.detailLine}"
                        },
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (active || (gpsIntact && (active || synced)) || prog?.deleted == true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (active) {
                        GpicGradientProgressBar(
                            progress = (prog.percentage / 100f).coerceIn(0f, 1f),
                            height = 5.dp,
                            modifier = Modifier.weight(1f),
                        )
                    } else if (synced) {
                        GpicGradientProgressBar(
                            progress = 1f,
                            height = 4.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (gpsIntact && (active || synced)) {
                        Surface(
                            shape = CircleShape,
                            color = emeraldContainer,
                            contentColor = onEmeraldContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(Icons.Default.CheckCircle, null, modifier = Modifier.size(11.dp))
                                Text(
                                    text = "GPS intact",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    if (prog?.deleted == true) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Text(
                                text = "Cleared",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraStagedSummaryStrip(
    stagedCount: Int,
    stagedBytes: Long,
    verifiedCount: Int,
    verifiedBytes: Long,
    enabled: Boolean,
    onVerifyAndClean: () -> Unit,
) {
    val emeraldAccent = GpicBrandColors.emeraldAccent()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (stagedBytes > 0) emeraldAccent.copy(alpha = 0.4f) else GpicBrandColors.hairlineBorder(),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                if (stagedBytes > 0) Icons.Default.SdStorage else Icons.Default.VerifiedUser,
                contentDescription = null,
                tint = if (stagedBytes > 0) MaterialTheme.colorScheme.primary else emeraldAccent,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (stagedBytes > 0) {
                        "Safe to free up ${formatSize(stagedBytes)} staged"
                    } else if (verifiedCount > 0) {
                        "${plural(verifiedCount, "file")} verified (${formatSize(verifiedBytes)})"
                    } else {
                        "No staged copies on phone"
                    },
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (stagedBytes > 0) {
                        "${plural(stagedCount, "copy")} on phone · originals stay on camera"
                    } else {
                        "Temporary camera downloads clear automatically once verified."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (stagedBytes > 0) {
                Button(
                    onClick = onVerifyAndClean,
                    enabled = enabled,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = emeraldAccent,
                        contentColor = Color.White,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("Verify & Clean", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CameraConnectionStepper(cameraState: CameraState) {
    val activeStep = when (cameraState) {
        is CameraState.Connecting -> if (cameraState.progress < 0.25f) 0 else 2
        is CameraState.AwaitingApproval -> 1
        is CameraState.Ready -> 3
        else -> return
    }
    val emeraldAccent = GpicBrandColors.emeraldAccent()
    val steps = listOf("Bluetooth", "Approve", "WiFi", "Ready")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        steps.forEachIndexed { idx, label ->
            val done = idx < activeStep || (cameraState is CameraState.Ready && idx == activeStep)
            val current = idx == activeStep && cameraState !is CameraState.Ready
            val dotColor = when {
                done -> emeraldAccent
                current -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val textColor = when {
                done -> emeraldAccent
                current -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = "$label complete",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp),
                        )
                    } else {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = if (current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (current || done) FontWeight.SemiBold else FontWeight.Normal,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (idx < steps.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp).padding(bottom = 14.dp),
                    color = if (idx < activeStep) emeraldAccent else GpicBrandColors.hairlineBorder(),
                )
            }
        }
    }
}

@Composable
private fun UsbCameraFolderCard(
    state: HomeUiState,
    enabled: Boolean,
    onPickFolder: () -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val mtpFolders = remember(state.djiFolders) {
        state.djiFolders.filter { it.uri.authority == UriSource.MTP_AUTHORITY }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (state.usbConnected) GpicBrandColors.emeraldContainer() else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (state.usbConnected) Icons.Default.Usb else Icons.Default.UsbOff,
                            contentDescription = null,
                            tint = if (state.usbConnected) GpicBrandColors.emeraldAccent() else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("USB-C camera folder", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(state.usbStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (mtpFolders.isNotEmpty()) {
                FolderList(
                    folders = mtpFolders,
                    counts = state.djiFiles.groupingBy { it.group }.eachCount(),
                    enabled = enabled,
                    onRemove = onRemoveFolder,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickFolder, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.FolderOpen, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (mtpFolders.isEmpty()) "Choose camera folder" else "Add camera folder")
                }
                if (mtpFolders.isNotEmpty() && state.source == Source.DEVICE && state.djiFiles.isNotEmpty() && state.djiSource == "folder") {
                    FilledTonalButton(onClick = onOpenLibrary) { Text("View in Library") }
                }
            }
        }
    }
}
