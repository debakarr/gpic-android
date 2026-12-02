package com.gpic.android.ui.screens.camera

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.gpic.android.camera.CameraState
import com.gpic.android.camera.FoundCamera
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.data.upload.UriSource
import com.gpic.android.ui.components.DeleteAfterUploadConfirmDialog
import com.gpic.android.ui.components.StatusCard
import com.gpic.android.ui.components.StatusCardState
import com.gpic.android.ui.components.UploadConfirmSheet
import com.gpic.android.ui.screens.home.FileRow
import com.gpic.android.ui.screens.home.FolderList
import com.gpic.android.ui.screens.home.HomeUiState
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.ListFilter
import com.gpic.android.ui.screens.home.ScrollToTopFab
import com.gpic.android.ui.screens.home.TypeFilterRow
import com.gpic.android.ui.screens.home.plural
import com.gpic.android.ui.screens.home.rememberStartUpload
import com.gpic.android.util.formatSize
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    vm: HomeViewModel,
    onOpenLibrary: () -> Unit,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val busy = state.uploadRunning

    LifecycleResumeEffect(Unit) {
        vm.refreshUsb()
        onPauseOrDispose {}
    }

    val cameraFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.addDjiFolder(uri)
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
    var permDenied by remember { mutableStateOf(false) }
    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permDenied = res.values.any { !it }
        if (!permDenied) vm.cameraLink?.startScan()
    }
    val startCameraScan: () -> Unit = {
        if (cameraPerms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            vm.cameraLink?.startScan()
        } else {
            cameraPermLauncher.launch(cameraPerms)
        }
    }

    var showCameraUploadConfirm by rememberSaveable { mutableStateOf(false) }
    var confirmCameraDeleteRun by remember { mutableStateOf(false) }
    var pendingTargets by remember { mutableStateOf<List<UploadTarget>?>(null) }
    var pendingDeleteAfter by remember { mutableStateOf(false) }
    val startCameraUpload = rememberStartUpload {
        vm.startCameraUpload(targets = pendingTargets, deleteAfterOverride = pendingDeleteAfter)
        pendingTargets = null
    }
    var confirmClearStaged by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    val toTop: () -> Unit = { scope.launch { listState.animateScrollToItem(0) } }
    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        topBar = {
            TopAppBar(title = { Text("Camera") })
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScrollToTopFab(visible = scrolledDown, onClick = toTop)
                val ready = state.cameraFilteredFiles.isNotEmpty() && !busy && state.hasAuth && state.authProblem == null
                val ran = state.cameraRan && state.progressMap.isNotEmpty()
                val retryable = if (ran) state.cameraFilteredFiles.count { ListFilter.FAILED.matches(state.progressMap[it.key]?.status) } else 0
                if (ready && ran && retryable > 0) {
                    ExtendedFloatingActionButton(
                        onClick = { vm.retryFailed() },
                        icon = { Icon(Icons.Default.Refresh, null) },
                        text = { Text("Retry ${plural(retryable, "file")}") },
                    )
                }
                if (ready && !ran) {
                    ExtendedFloatingActionButton(
                        onClick = { showCameraUploadConfirm = true },
                        icon = { Icon(Icons.Default.CloudUpload, null) },
                        text = { Text("Upload ${state.cameraFilteredFiles.size} · ${formatSize(state.cameraFilesBytes)}") },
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
            item(key = "wifi-camera") {
                if (!state.cameraSupported) {
                    StatusCard(
                        title = "WiFi camera pairing requires Android 10+",
                        subtitle = "Connect your camera over USB-C and pick its DCIM folder below.",
                        icon = Icons.Default.WifiOff,
                        status = StatusCardState.NEUTRAL,
                    )
                } else {
                    CameraConnectionSection(
                        state = state,
                        permDenied = permDenied,
                        onScan = startCameraScan,
                        onConnect = { vm.cameraLink?.connect(it) },
                        onDisconnect = vm::disconnectCamera,
                    )
                }
            }

            if (state.cameraSupported) {
                item(key = "transfer-mode") {
                    TransferModeCard(
                        cameraStream = state.config.cameraStream,
                        enabled = !busy,
                        onSelect = vm::setCameraStream,
                    )
                }

                item(key = "staged-copies") {
                    StagedCopiesCard(
                        stagedCount = state.stagedCount,
                        stagedBytes = state.stagedBytes,
                        enabled = !busy,
                        onClear = { confirmClearStaged = true },
                    )
                }
            }

            item(key = "usb-folder") {
                UsbCameraFolderCard(
                    state = state,
                    enabled = !busy && !state.isScanning,
                    onPickFolder = { cameraFolderPicker.launch(null) },
                    onRemoveFolder = vm::removeDjiFolder,
                    onOpenLibrary = onOpenLibrary,
                )
            }

            if (state.cameraFiles.isNotEmpty()) {
                item(key = "camera-storage") {
                    CameraStorageCard(state)
                }
                item(key = "camera-type-filter") {
                    TypeFilterRow(
                        files = state.cameraFiles,
                        typeFilter = state.typeFilter,
                        enabled = !busy,
                        onToggle = vm::toggleType,
                    )
                }
                val ran = state.cameraRan && state.progressMap.isNotEmpty()
                val counts = ListFilter.entries.associateWith { f -> state.cameraFilteredFiles.count { f.matches(state.progressMap[it.key]?.status) } }
                val filter = if (ran) listFilter else ListFilter.ALL
                item(key = "camera-files-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val of = if (state.cameraFilteredFiles.size != state.cameraFiles.size) " of ${state.cameraFiles.size}" else ""
                        Text("Camera files (${state.cameraFilteredFiles.size}$of)", style = MaterialTheme.typography.titleSmall)
                        if (ran) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ListFilter.entries.forEach { f ->
                                FilterChip(
                                    selected = filter == f,
                                    onClick = { listFilter = f },
                                    label = { Text("${f.label} ${counts[f]}") },
                                )
                            }
                        }
                    }
                }
                val cameraConnected = state.camera is CameraState.Ready
                val toShow = if (!ran) state.cameraFilteredFiles else state.cameraFilteredFiles.filter { filter.matches(state.progressMap[it.key]?.status) }
                items(toShow, key = { it.key }) { f ->
                    FileRow(
                        file = f,
                        prog = state.progressMap[f.key],
                        onFetchCameraThumb = if (f.cameraThumbPath != null && cameraConnected) {
                            { vm.fetchCameraThumb(f) }
                        } else null,
                    )
                }
            }

            item(key = "fab-spacer") { Spacer(Modifier.height(80.dp)) }
        }
    }

    if (showCameraUploadConfirm && state.config.credentials.isNotEmpty()) {
        val camTitle = (state.camera as? CameraState.Ready)?.camera?.name ?: "Camera"
        UploadConfirmSheet(
            title = "Upload ${plural(state.cameraFilteredFiles.size, "file")}",
            subtitle = "${formatSize(state.cameraFilesBytes)} · $camTitle",
            credentials = state.config.credentials,
            activeEmail = state.authEmail,
            serviceProblem = vm::serviceProblem,
            isCamera = true,
            cameraStream = state.config.cameraStream,
            deleteAfterUpload = state.config.deleteAfterUpload,
            onConfirm = { targets, deleteAfter ->
                showCameraUploadConfirm = false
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
        DeleteAfterUploadConfirmDialog(
            files = state.cameraFilteredFiles,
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

@Composable
private fun CameraConnectionSection(
    state: HomeUiState,
    permDenied: Boolean,
    onScan: () -> Unit,
    onConnect: (FoundCamera) -> Unit,
    onDisconnect: () -> Unit,
) {
    val busy = state.uploadRunning
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val cs = state.camera) {
            CameraState.Idle -> {
                StatusCard(
                    title = "Connect to a DJI camera",
                    subtitle = "Turn the camera on (screen awake). GPic pairs over Bluetooth, joins the camera's WiFi and lists its files.",
                    icon = Icons.Default.Wifi,
                    status = StatusCardState.NEUTRAL,
                )
                Button(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Filled.BluetoothSearching, null); Spacer(Modifier.width(8.dp)); Text("Find camera")
                }
            }
            is CameraState.Scanning -> {
                StatusCard(
                    title = if (cs.active) "Looking for cameras…" else if (cs.found.isEmpty()) "No camera found" else "Pick your camera",
                    subtitle = if (cs.found.isEmpty()) "Make sure the camera is on and its screen is awake, and keep it next to the phone." else "Tap Connect, then approve the pairing on the camera's screen.",
                    icon = Icons.AutoMirrored.Filled.BluetoothSearching,
                    status = StatusCardState.NEUTRAL,
                )
                if (cs.active) LinearProgressIndicator(Modifier.fillMaxWidth())
                cs.found.forEach { cam ->
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Videocam, null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(cam.name, style = MaterialTheme.typography.bodyLarge)
                                Text("${cam.model.name} • signal ${cam.rssi} dBm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FilledTonalButton(onClick = { onConnect(cam) }, enabled = !busy) { Text("Connect") }
                        }
                    }
                }
                if (!cs.active) OutlinedButton(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Scan again") }
            }
            is CameraState.Connecting -> {
                StatusCard(title = cs.camera.name, subtitle = cs.step, icon = Icons.Default.Sync, status = StatusCardState.WARN)
                LinearProgressIndicator(progress = { cs.progress }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
            is CameraState.AwaitingApproval -> {
                StatusCard(
                    title = "Approve on the camera",
                    subtitle = "${cs.camera.name} is asking to pair. Tap the check mark on the camera's screen.",
                    icon = Icons.Default.TouchApp,
                    status = StatusCardState.WARN,
                )
                TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
            is CameraState.Ready -> {
                val mode = if (state.config.cameraStream) "Streams straight to Google Photos" else "Downloads to the phone, then uploads"
                StatusCard(
                    title = "${cs.camera.name} • ${plural(state.cameraFilteredFiles.size, "file")}",
                    subtitle = "${formatSize(state.cameraFilesBytes)} • $mode",
                    icon = Icons.Default.Videocam,
                    status = StatusCardState.OK,
                    actionLabel = if (busy) null else "Disconnect",
                    onAction = onDisconnect,
                )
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
                StatusCard(title = "Camera connection failed", subtitle = cs.message, icon = Icons.Default.Error, status = StatusCardState.ERROR)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cs.camera?.let { cam -> Button(onClick = { onConnect(cam) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Retry") } }
                    OutlinedButton(onClick = onScan, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Scan again") }
                }
            }
        }
        if (permDenied) {
            Text("GPic needs Nearby devices permission to find and pair with the camera.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (!busy) state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun TransferModeCard(
    cameraStream: Boolean,
    enabled: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp).selectableGroup()) {
            Text(
                "WiFi transfer mode",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            listOf(
                Triple(false, "Download to phone first", "Works on any phone. Needs free space; leaves camera WiFi to upload."),
                Triple(true, "Stream straight to Google Photos", "No phone storage used; needs mobile data while on camera WiFi."),
            ).forEach { (stream, title, detail) ->
                ListItem(
                    headlineContent = { Text(title) },
                    supportingContent = { Text(detail) },
                    leadingContent = { RadioButton(selected = cameraStream == stream, onClick = null, enabled = enabled) },
                    modifier = Modifier.selectable(
                        selected = cameraStream == stream,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(stream) },
                    ),
                )
            }
        }
    }
}

@Composable
private fun StagedCopiesCard(
    stagedCount: Int,
    stagedBytes: Long,
    enabled: Boolean,
    onClear: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.SdStorage, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (stagedBytes > 0) "${plural(stagedCount, "camera download")} on phone" else "No staged camera copies",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    if (stagedBytes > 0) "${formatSize(stagedBytes)} — kept so a cancelled or failed upload can retry without the camera."
                    else "Temporary downloads from the camera are cleared automatically once uploaded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (stagedBytes > 0) {
                TextButton(onClick = onClear, enabled = enabled) { Text("Clear") }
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
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (state.usbConnected) Icons.Default.Usb else Icons.Default.UsbOff,
                    contentDescription = null,
                    tint = if (state.usbConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.weight(1f)) {
                    Text("USB-C camera folder", style = MaterialTheme.typography.titleSmall)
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
                if (state.djiFiles.isNotEmpty() && state.djiSource == "folder") {
                    FilledTonalButton(onClick = onOpenLibrary) { Text("View in Library") }
                }
            }
        }
    }
}

@Composable
private fun CameraStorageCard(state: HomeUiState) {
    val photos = state.cameraFiles.count { it.isPhoto }
    val videos = state.cameraFiles.count { it.isVideo }
    val storages = state.cameraFiles.map { it.cameraStorage }.distinct().size
    val totalSize = state.cameraFiles.sumOf { it.sizeBytes }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Default.Storage, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("Camera storage", style = MaterialTheme.typography.titleSmall)
                Text(
                    "${plural(photos, "photo")} • ${plural(videos, "video")} • ${formatSize(totalSize)}" +
                        if (storages > 1) " • $storages storage volumes" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
