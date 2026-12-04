package com.gpic.android.ui.screens.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.gpic.android.camera.CameraState
import com.gpic.android.camera.FoundCamera
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.data.upload.UriSource
import com.gpic.android.ui.components.AuthRequiredBanner
import com.gpic.android.ui.components.DeleteAfterUploadConfirmDialog
import com.gpic.android.ui.components.StatusCard
import com.gpic.android.ui.components.StatusCardState
import com.gpic.android.ui.components.UploadConfirmSheet
import com.gpic.android.ui.screens.home.FileRow
import com.gpic.android.ui.screens.home.FolderList
import com.gpic.android.ui.screens.home.HomeUiState
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.ListFilter
import com.gpic.android.ui.screens.home.ListFilterRow
import com.gpic.android.ui.screens.home.ScrollToTopFab
import com.gpic.android.ui.screens.home.Source
import com.gpic.android.ui.screens.home.TypeFilterRow
import com.gpic.android.ui.screens.home.mediaPermissions
import com.gpic.android.ui.screens.home.plural
import com.gpic.android.ui.screens.home.rememberStartUpload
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
    val indexByKey = remember(state.cameraFilteredFiles) {
        state.cameraFilteredFiles.withIndex().associate { (idx, file) -> file.key to idx }
    }

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        topBar = {
            TopAppBar(title = { Text("Camera") })
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScrollToTopFab(visible = scrolledDown, onClick = toTop)
                val ready = state.cameraFilteredFiles.isNotEmpty() && !busy && state.hasAuth && state.authProblem == null
                if (ready && retryableFiles.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = { vm.retryFailed() },
                        icon = { Icon(Icons.Default.Refresh, null) },
                        text = { Text("Retry ${plural(retryableFiles.size, "file")}") },
                    )
                }
                if (ready && unUploadedFiles.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            pendingUploadFiles = unUploadedFiles
                            showCameraUploadConfirm = true
                        },
                        icon = { Icon(Icons.Default.CloudUpload, null) },
                        text = { Text("Upload ${unUploadedFiles.size} · ${formatSize(unUploadedBytes)}") },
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
                        permDenied = permDenied || permBlocked,
                        permBlocked = permBlocked,
                        onScan = startCameraScan,
                        onOpenSettings = openAppSettings,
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
                item(key = "camera-storage") {
                    CameraStorageCard(state)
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
                val counts = ListFilter.entries.associateWith { f -> state.cameraFilteredFiles.count { f.matches(state.progressMap[it.key]?.status) } }
                val filter = if (ran) listFilter else ListFilter.ALL
                item(key = "camera-files-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val of = if (state.cameraFilteredFiles.size != state.cameraFiles.size) " of ${state.cameraFiles.size}" else ""
                        Text("Camera files (${state.cameraFilteredFiles.size}$of)", style = MaterialTheme.typography.titleSmall)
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
                val toShow = if (!ran) state.cameraFilteredFiles else state.cameraFilteredFiles.filter { filter.matches(state.progressMap[it.key]?.status) }
                items(toShow, key = { it.key }) { f ->
                    val viewerIndex = indexByKey[f.key] ?: 0
                    Box(
                        modifier = Modifier
                            .clip(CardDefaults.shape)
                            .clickable { onOpenViewer(viewerIndex) },
                    ) {
                        FileRow(
                            file = f,
                            prog = state.progressMap[f.key],
                            onFetchCameraThumb = if (f.cameraThumbPath != null && cameraConnected) {
                                { vm.fetchCameraThumb(f) }
                            } else null,
                        )
                    }
                }
            }

            item(key = "fab-spacer") { Spacer(Modifier.height(80.dp)) }
        }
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

@Composable
private fun CameraConnectionSection(
    state: HomeUiState,
    permDenied: Boolean,
    permBlocked: Boolean,
    onScan: () -> Unit,
    onOpenSettings: () -> Unit,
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
                if (cs.active) {
                    LinearProgressIndicator(
                        Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Scanning for cameras" },
                    )
                }
                cs.found.forEach { cam ->
                    val signalLabel = when {
                        cam.rssi >= -65 -> "Strong"
                        cam.rssi >= -80 -> "Fair"
                        else -> "Weak"
                    }
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Videocam, null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(cam.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${cam.model.name} • $signalLabel (${cam.rssi} dBm)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(onClick = { onConnect(cam) }, enabled = !busy) { Text("Connect") }
                        }
                    }
                }
                if (!cs.active) OutlinedButton(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Scan again") }
            }
            is CameraState.Connecting -> {
                CameraConnectionStepper(cs)
                StatusCard(title = cs.camera.name, subtitle = cs.step, icon = Icons.Default.Sync, status = StatusCardState.WARN)
                LinearProgressIndicator(progress = { cs.progress }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
            is CameraState.AwaitingApproval -> {
                CameraConnectionStepper(cs)
                StatusCard(
                    title = "Approve on the camera",
                    subtitle = "${cs.camera.name} is asking to pair. Tap the check mark on the camera's screen.",
                    icon = Icons.Default.TouchApp,
                    status = StatusCardState.WARN,
                )
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Waiting for pairing approval on camera" },
                )
                TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
            is CameraState.Ready -> {
                CameraConnectionStepper(cs)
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
            val permMessage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "GPic needs Nearby devices permission to find and pair with the camera."
            } else {
                "GPic needs Location permission to scan for the camera over Bluetooth."
            }
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = permMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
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
        if (!busy) state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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
    val steps = listOf("Bluetooth", "Approve", "WiFi", "Ready")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        steps.forEachIndexed { idx, label ->
            val done = idx < activeStep || (cameraState is CameraState.Ready && idx == activeStep)
            val current = idx == activeStep && cameraState !is CameraState.Ready
            val dotColor = when {
                done -> MaterialTheme.colorScheme.primary
                current -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            val textColor = when {
                done -> MaterialTheme.colorScheme.primary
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
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(12.dp),
                        )
                    } else {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (current) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurfaceVariant,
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
                    color = if (idx < activeStep) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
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
                if (mtpFolders.isNotEmpty() && state.source == Source.DEVICE && state.djiFiles.isNotEmpty() && state.djiSource == "folder") {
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
