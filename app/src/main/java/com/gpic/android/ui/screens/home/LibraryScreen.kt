package com.gpic.android.ui.screens.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.gpic.android.GpicApp
import com.gpic.android.data.auth.AppConfig
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.cleanup.AgeRule
import com.gpic.android.data.cleanup.AgeUnit
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.dji.MediaGroup
import com.gpic.android.data.dji.MediaKind
import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.thumb.DEFAULT_THUMB_SIZE_PX
import com.gpic.android.data.thumb.ThumbRequest
import com.gpic.android.data.thumb.isRawOrUnsupported
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.data.upload.UriSource
import com.gpic.android.ui.components.AccountAvatar
import com.gpic.android.ui.components.AccountModalSheet
import com.gpic.android.ui.components.AuthRequiredBanner
import com.gpic.android.ui.components.DeleteAfterUploadConfirmDialog
import com.gpic.android.ui.components.RemoveAccountDialog
import com.gpic.android.ui.components.StatusCard
import com.gpic.android.ui.components.StatusCardState
import com.gpic.android.ui.components.UploadConfirmSheet
import com.gpic.android.ui.components.UploadTelemetryHeroCard
import com.gpic.android.ui.components.UploadToSection
import com.gpic.android.ui.components.performRemoveAccount
import com.gpic.android.ui.theme.GpicBrandColors
import com.gpic.android.ui.theme.tabular
import com.gpic.android.util.formatSize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    vm: HomeViewModel,
    onNavigateAuth: () -> Unit,
    onNavigateSettings: () -> Unit,
    onNavigateAlbums: () -> Unit = {},
    onNavigateEditor: () -> Unit = {},
    onOpenCamera: () -> Unit = {},
    onOpenViewer: (Int) -> Unit = {},
    onOpenUploadSheet: () -> Unit = {},
    albumSuggestions: Int = 0,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
) {
    val state by vm.state.collectAsState()
    val uploadUiState by vm.uploadUiState.collectAsState()
    val groups by vm.groups.collectAsState()
    val selection by vm.selection.collectAsState()
    val selecting = selection.isNotEmpty()
    val visibleCount = remember(groups) { groups.sumOf { it.items.size } }
    val selectedFiles = remember(selection, state.files) {
        if (selection.isEmpty()) emptyList() else state.files.filter { it.key in selection }
    }
    val selectedBytes = remember(selectedFiles) { selectedFiles.sumOf { it.sizeBytes } }

    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }
    LaunchedEffect(uploadUiState.showBar, state.source) {
        if (!uploadUiState.showBar) listFilter = ListFilter.ALL
    }
    val statusFilterCounts = remember(state.files, state.progressMap) {
        ListFilter.entries.associateWith { f ->
            state.files.count { f.matches(state.progressMap[it.key]?.status) }
        }
    }
    val flatIndexByKey = remember(groups) {
        buildMap(visibleCount) {
            var idx = 0
            groups.forEach { group ->
                group.items.forEach { file ->
                    put(file.key, idx)
                    idx++
                }
            }
        }
    }
    val displayGroups = remember(groups, uploadUiState.showBar, listFilter, state.progressMap) {
        if (!uploadUiState.showBar || listFilter == ListFilter.ALL) groups
        else groups.mapNotNull { group ->
            val matched = group.items.filter { listFilter.matches(state.progressMap[it.key]?.status) }
            if (matched.isEmpty()) null else group.copy(items = matched)
        }
    }

    val ran = state.libraryRan && state.progressMap.isNotEmpty()
    val settledStatuses = remember { setOf(UploadStatus.COMPLETED, UploadStatus.SKIPPED, UploadStatus.REJECTED) }
    val retryableStatuses = remember { setOf(UploadStatus.ERROR, UploadStatus.CANCELLED) }
    val retryableFiles = remember(ran, state.files, state.progressMap) {
        if (!ran) emptyList()
        else state.files.filter { state.progressMap[it.key]?.status in retryableStatuses }
    }
    val unUploadedFiles = remember(ran, state.files, state.progressMap) {
        if (!ran) state.files
        else state.files.filter {
            val st = state.progressMap[it.key]?.status
            st == null || (st !in settledStatuses && st !in retryableStatuses)
        }
    }
    val unUploadedBytes = remember(unUploadedFiles) { unUploadedFiles.sumOf { it.sizeBytes } }

    val context = LocalContext.current
    val imageLoader = remember(context) { (context.applicationContext as? GpicApp)?.imageLoader }
    val busy = state.uploadRunning
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.libraryMessage) {
        state.libraryMessage?.let {
            snackbar.showSnackbar(it)
            vm.libraryMessageShown()
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.addDjiFolder(uri)
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.setDjiFileUris(uris)
    }
    val cleanupFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.addCleanupFolder(uri)
    }

    // Without media access Android strips GPS from photos it hands GPic, so uploads lose their location.
    val mediaPerms = remember { mediaPermissions() }
    fun mediaGranted() = mediaPerms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var mediaAccess by remember { mutableStateOf(mediaGranted()) }
    LifecycleResumeEffect(Unit) {
        mediaAccess = mediaGranted()
        vm.refreshUsb()
        onPauseOrDispose {}
    }

    var pendingPick by rememberSaveable { mutableStateOf<String?>(null) }
    val mediaPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        mediaAccess = mediaGranted()
        when (pendingPick) {
            "folder" -> folderPicker.launch(null)
            "files" -> filesPicker.launch(arrayOf("image/*", "video/*"))
            "cleanup" -> cleanupFolderPicker.launch(null)
        }
        pendingPick = null
    }
    val prefs = remember { context.getSharedPreferences("gpic_prefs", Context.MODE_PRIVATE) }
    fun promptBlocked(): Boolean {
        val activity = context as? Activity ?: return false
        return prefs.getBoolean("media_perm_asked", false) &&
            mediaPerms.none { activity.shouldShowRequestPermissionRationale(it) }
    }
    fun requestMedia() {
        prefs.edit().putBoolean("media_perm_asked", true).apply()
        mediaPermLauncher.launch(mediaPerms)
    }
    fun pick(what: String, launch: () -> Unit) {
        if (mediaAccess || promptBlocked()) launch() else { pendingPick = what; requestMedia() }
    }

    var showSourcesSheet by rememberSaveable { mutableStateOf(false) }
    var showAccountSheet by rememberSaveable { mutableStateOf(false) }
    var pendingRemoveAccount by remember { mutableStateOf<Credential?>(null) }
    var showUploadConfirm by rememberSaveable { mutableStateOf(false) }
    var showSelectedUploadConfirm by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteConfirm by remember { mutableStateOf<Triple<List<DjiFile>, List<UploadTarget>, Boolean>?>(null) }
    var confirmCleanup by remember { mutableStateOf(false) }
    var confirmCleanupSelection by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var albumDialogKeys by remember { mutableStateOf<List<String>?>(null) }
    var pendingUploadAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launchWithNotif = rememberStartUpload {
        pendingUploadAction?.invoke()
        pendingUploadAction = null
    }
    val startSelectedRetry = rememberStartUpload { vm.retrySelected() }

    // Back from the root tab would finish the Activity and clear the ViewModel mid-upload; background instead.
    BackHandler(enabled = busy) { (context as? Activity)?.moveTaskToBack(true) }
    // Selection exits before back navigation / backgrounding.
    BackHandler(enabled = selecting) { vm.clearSelection() }

    LaunchedEffect(Unit) { vm.refreshAuth(); vm.refreshUsb() }

    // Persist scroll index + offset across tab switches, rotation, and process death without saving selection.
    var savedScrollIndex by rememberSaveable { mutableIntStateOf(0) }
    var savedScrollOffset by rememberSaveable { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = savedScrollIndex,
        initialFirstVisibleItemScrollOffset = savedScrollOffset,
    )
    LaunchedEffect(gridState, groups.isNotEmpty()) {
        if (groups.isNotEmpty()) {
            snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                .collect { (idx, off) ->
                    savedScrollIndex = idx
                    savedScrollOffset = off
                }
        }
    }
    val scrolledDown by remember { derivedStateOf { gridState.firstVisibleItemIndex > 2 } }
    val toTop: () -> Unit = { scope.launch { gridState.animateScrollToItem(0) } }

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = vm::clearSelection) {
                            Icon(Icons.Default.Close, contentDescription = "Close selection")
                        }
                    },
                    title = {
                        Text(
                            text = "${selection.size} selected · ${formatSize(selectedBytes)}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        val allSelected = visibleCount > 0 && selection.size == visibleCount
                        TextButton(onClick = { if (allSelected) vm.clearSelection() else vm.selectAllVisible() }) {
                            Text(if (allSelected) "Select none" else "Select all")
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("Library", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        AccountChip(
                            hasAuth = state.hasAuth,
                            email = state.authEmail,
                            problem = state.authProblem,
                            onClick = { showAccountSheet = true },
                        )
                        IconButton(onClick = { showSourcesSheet = true }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Sources")
                        }
                        IconButton(onClick = onNavigateAlbums) {
                            BadgedBox(badge = { if (albumSuggestions > 0) Badge { Text("$albumSuggestions") } }) {
                                Icon(Icons.Default.PhotoAlbum, contentDescription = "Album suggestions")
                            }
                        }
                        IconButton(onClick = onNavigateEditor) {
                            Icon(Icons.Default.MovieCreation, contentDescription = "Video editor")
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (selecting) {
                val retryableSelected = remember(selection, state.progressMap) {
                    selection.count { k ->
                        state.progressMap[k]?.status in setOf(UploadStatus.ERROR, UploadStatus.CANCELLED)
                    }
                }
                val canUpload = !busy && state.hasAuth && state.authProblem == null
                SelectionBottomBar(
                    canUpload = canUpload,
                    canRetry = canUpload && retryableSelected > 0,
                    canDelete = !busy,
                    canAddToAlbum = !busy && state.hasAuth && state.authProblem == null,
                    addNavigationInset = !uploadUiState.showBar,
                    onUpload = {
                        if (state.source == Source.CLEANUP) confirmCleanupSelection = true else showSelectedUploadConfirm = true
                    },
                    onRetry = startSelectedRetry,
                    onDelete = { confirmDelete = true },
                    onAddToAlbum = {
                        val keysSnapshot = selection.toSet()
                        scope.launch {
                            val mediaKeys = vm.indexedMediaKeysFor(keysSnapshot)
                            if (mediaKeys.isEmpty()) {
                                snackbar.showSnackbar("Upload selected files first to add them to an album")
                            } else {
                                albumDialogKeys = mediaKeys
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!selecting) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScrollToTopFab(visible = scrolledDown, onClick = toTop)
                    val ready = state.files.isNotEmpty() && !busy && state.hasAuth && state.authProblem == null &&
                        state.cleanup.progress.let { it == null || state.source != Source.CLEANUP }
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
                        val cleanup = state.source == Source.CLEANUP
                        GpicUploadFab(
                            label = if (cleanup) "Back up & delete" else "Upload",
                            count = unUploadedFiles.size,
                            sizeLabel = formatSize(unUploadedBytes),
                            icon = if (cleanup) Icons.Default.CleaningServices else Icons.Default.CloudUpload,
                            destructive = cleanup,
                            onClick = { if (cleanup) confirmCleanup = true else showUploadConfirm = true },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            CompactSourceBar(
                state = state,
                onClick = { showSourcesSheet = true },
            )
            if (uploadUiState.showBar && !selecting) {
                UploadTelemetryHeroCard(
                    state = uploadUiState,
                    listFilter = listFilter,
                    filterCounts = statusFilterCounts,
                    canRetry = state.hasAuth && state.authProblem == null,
                    onSelectFilter = { listFilter = it },
                    onOpenSheet = onOpenUploadSheet,
                    onRetry = { vm.retryFailed() },
                    onFixAccount = onNavigateAuth,
                    onDismiss = { vm.dismissUploadBar() },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            TypeFilterRow(
                files = state.djiFiles,
                typeFilter = state.typeFilter,
                enabled = true,
                onToggle = vm::toggleType,
                showAllChip = true,
                onSelectAll = vm::selectAllTypes,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            val refreshing = state.isScanning || state.cleanup.progress != null
            var userRefreshing by remember { mutableStateOf(false) }
            LaunchedEffect(refreshing) {
                if (!refreshing) userRefreshing = false
            }
            InlineStatusStrip(state = state, showProgressBar = !(userRefreshing && refreshing))
            if (state.djiFiles.isNotEmpty() && (!state.hasAuth || state.authProblem != null)) {
                AuthRequiredBanner(
                    hasAuth = state.hasAuth,
                    authProblem = state.authProblem,
                    fileCount = state.files.size.takeIf { it > 0 } ?: state.djiFiles.size,
                    onFixAuth = onNavigateAuth,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }

            val pullState = rememberPullToRefreshState()
            val canPullRefresh = !busy && state.djiSource != "none"
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pullToRefresh(
                        isRefreshing = userRefreshing && refreshing,
                        state = pullState,
                        enabled = canPullRefresh,
                        onRefresh = {
                            if (!busy) {
                                userRefreshing = true
                                vm.rescanActive()
                            }
                        },
                    ),
            ) {
                when {
                    displayGroups.isNotEmpty() -> {
                        LibraryMediaGrid(
                            groups = displayGroups,
                            flatIndexByKey = flatIndexByKey,
                            selection = selection,
                            selecting = selecting,
                            gridState = gridState,
                            imageLoader = imageLoader,
                            progressFor = vm::progressFor,
                            onTap = onOpenViewer,
                            onLongPress = vm::startSelection,
                            onToggleSelect = vm::toggleSelection,
                            onToggleGroup = vm::toggleGroupSelection,
                        )
                    }
                    groups.isNotEmpty() -> {
                        StatusFilteredEmptyState(
                            filter = listFilter,
                            onShowAll = { listFilter = ListFilter.ALL },
                        )
                    }
                    refreshing -> {
                        Box(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = state.cleanup.progress ?: "Scanning…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    state.djiFiles.isNotEmpty() -> {
                        FilteredEmptyState(
                            typeFilter = state.typeFilter,
                            onShowAll = vm::selectAllTypes,
                        )
                    }
                    else -> {
                        LibraryEmptyState(
                            isCleanup = state.source == Source.CLEANUP,
                            onPickFolder = {
                                if (state.source == Source.CLEANUP) showSourcesSheet = true
                                else pick("folder") { folderPicker.launch(null) }
                            },
                            onOpenCamera = onOpenCamera,
                            onOpenSources = { showSourcesSheet = true },
                        )
                    }
                }
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = userRefreshing && refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }
    }

    if (showSourcesSheet) {
        ModalBottomSheet(onDismissRequest = { showSourcesSheet = false }) {
            SourcesSheetContent(
                state = state,
                mediaAccess = mediaAccess,
                enabled = !busy,
                onSelectSource = vm::selectSource,
                onPickFolder = { pick("folder") { folderPicker.launch(null) } },
                onRescan = vm::rescan,
                onRemoveFolder = vm::removeDjiFolder,
                onPickFiles = { pick("files") { filesPicker.launch(arrayOf("image/*", "video/*")) } },
                onClearSources = vm::clearSources,
                onPickCleanupFolder = { pick("cleanup") { cleanupFolderPicker.launch(null) } },
                onRemoveCleanupFolder = vm::removeCleanupFolder,
                onCleanupRule = vm::setCleanupRule,
                onCleanupRecursive = vm::setCleanupRecursive,
                onCleanupRescan = { vm.scanCleanup() },
                onAllowMedia = {
                    if (promptBlocked()) runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                        Toast.makeText(context, "Permissions → Photos and videos → Allow", Toast.LENGTH_LONG).show()
                    } else requestMedia()
                },
                onEditSettings = {
                    showSourcesSheet = false
                    onNavigateSettings()
                },
                onClose = { showSourcesSheet = false },
            )
        }
    }

    if (showAccountSheet) {
        AccountModalSheet(
            config = state.config,
            activeEmail = state.authEmail,
            authProblem = state.authProblem,
            uploadRunning = busy,
            serviceProblem = vm::serviceProblem,
            onSelectAccount = vm::setActiveAccount,
            onAddAccount = onNavigateAuth,
            onManageAccounts = onNavigateAuth,
            onRemoveAccount = { cred -> pendingRemoveAccount = cred },
            onDismiss = { showAccountSheet = false },
        )
    }

    pendingRemoveAccount?.let { cred ->
        val store = (context.applicationContext as? GpicApp)?.credentialStore
        if (store != null) {
            RemoveAccountDialog(
                email = cred.email,
                onDismiss = { pendingRemoveAccount = null },
                onConfirm = { deleteLocalHistory ->
                    val msg = performRemoveAccount(context, store, cred, deleteLocalHistory)
                    pendingRemoveAccount = null
                    scope.launch { snackbar.showSnackbar(msg) }
                },
            )
        }
    }

    if (showUploadConfirm && state.config.credentials.isNotEmpty()) {
        val sourceDesc = when {
            state.djiSource == "files" -> "Selected files"
            state.djiFolders.size > 1 -> "${state.djiFolders.size} folders"
            state.djiFolders.size == 1 -> state.djiFolders[0].label
            else -> "Library"
        }
        val filesToUpload = unUploadedFiles.ifEmpty { state.files }
        val bytesToUpload = filesToUpload.sumOf { it.sizeBytes }
        UploadConfirmSheet(
            title = "Upload ${plural(filesToUpload.size, "file")}",
            subtitle = "${formatSize(bytesToUpload)} · $sourceDesc",
            credentials = state.config.credentials,
            activeEmail = state.authEmail,
            serviceProblem = vm::serviceProblem,
            isCamera = false,
            cameraStream = state.config.cameraStream,
            deleteAfterUpload = state.config.deleteAfterUpload,
            onFixAccount = {
                showUploadConfirm = false
                onNavigateAuth()
            },
            onConfirm = { targets, deleteAfter ->
                showUploadConfirm = false
                if (deleteAfter) {
                    pendingDeleteConfirm = Triple(filesToUpload, targets, false)
                } else {
                    pendingUploadAction = {
                        vm.startUpload(
                            only = if (ran) filesToUpload else null,
                            targets = targets,
                            deleteAfterOverride = false,
                        )
                    }
                    launchWithNotif()
                }
            },
            onDismiss = { showUploadConfirm = false },
        )
    }

    if (showSelectedUploadConfirm && state.config.credentials.isNotEmpty()) {
        UploadConfirmSheet(
            title = "Upload ${plural(selectedFiles.size, "selected file")}",
            subtitle = formatSize(selectedBytes),
            credentials = state.config.credentials,
            activeEmail = state.authEmail,
            serviceProblem = vm::serviceProblem,
            isCamera = false,
            cameraStream = state.config.cameraStream,
            deleteAfterUpload = state.config.deleteAfterUpload,
            onFixAccount = {
                showSelectedUploadConfirm = false
                onNavigateAuth()
            },
            onConfirm = { targets, deleteAfter ->
                showSelectedUploadConfirm = false
                if (deleteAfter) {
                    pendingDeleteConfirm = Triple(selectedFiles, targets, true)
                } else {
                    pendingUploadAction = { vm.uploadSelected(targets = targets, deleteAfterOverride = false) }
                    launchWithNotif()
                }
            },
            onDismiss = { showSelectedUploadConfirm = false },
        )
    }

    pendingDeleteConfirm?.let { (filesToDelete, targets, selectedOnly) ->
        val isUsb = remember(filesToDelete) {
            filesToDelete.isNotEmpty() && filesToDelete.all { it.uri?.authority == UriSource.MTP_AUTHORITY }
        }
        val mixedUsb = remember(filesToDelete) {
            !isUsb && filesToDelete.any { it.uri?.authority == UriSource.MTP_AUTHORITY }
        }
        val sourceLabel = when {
            isUsb -> "USB camera"
            mixedUsb -> "camera or phone storage"
            else -> "phone storage"
        }
        DeleteAfterUploadConfirmDialog(
            files = filesToDelete,
            targetCount = targets.size,
            sourceLabel = sourceLabel,
            onConfirm = {
                pendingDeleteConfirm = null
                pendingUploadAction = {
                    if (selectedOnly) vm.uploadSelected(targets = targets, deleteAfterOverride = true)
                    else vm.startUpload(only = filesToDelete, targets = targets, deleteAfterOverride = true)
                }
                launchWithNotif()
            },
            onDismiss = { pendingDeleteConfirm = null },
        )
    }

    if (confirmCleanup || confirmCleanupSelection) {
        val selectedOnly = confirmCleanupSelection
        val targets = remember(selectedOnly, selectedFiles, unUploadedFiles, state.files) {
            if (selectedOnly) selectedFiles else unUploadedFiles.ifEmpty { state.files }
        }
        val targetBytes = remember(targets) { targets.sumOf { it.sizeBytes } }
        val validCreds = remember(state.config.credentials) {
            state.config.credentials.filter { vm.serviceProblem(it.authString) == null }
        }
        val activeCred = remember(validCreds, state.authEmail) {
            validCreds.firstOrNull { it.email.equals(state.authEmail, ignoreCase = true) }
                ?: validCreds.firstOrNull()
        }
        var selectedAccountIds by remember(validCreds, activeCred?.accountId, confirmCleanup, confirmCleanupSelection) {
            mutableStateOf(setOfNotNull(activeCred?.accountId))
        }
        val chosenUploadTargets = remember(validCreds, selectedAccountIds) {
            validCreds.filter { it.accountId in selectedAccountIds }.map { UploadTarget(it) }
        }
        AlertDialog(
            onDismissRequest = { confirmCleanup = false; confirmCleanupSelection = false },
            icon = { Icon(Icons.Default.DeleteSweep, null) },
            title = { Text("Back up, then delete from phone?") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val destDesc = when (chosenUploadTargets.size) {
                        0 -> "selected accounts"
                        1 -> chosenUploadTargets.first().credential.email
                        else -> "${chosenUploadTargets.size} selected accounts"
                    }
                    Text(
                        "GPic uploads ${plural(targets.size, "file")} (${formatSize(targetBytes)}) taken before " +
                            "${formatDate(state.cleanup.cutoffMs)} to $destDesc, then deletes each one " +
                            "from this phone once Google Photos has it. Anything that fails to upload is kept. " +
                            "Copies in Google Photos are never touched."
                    )
                    if (!selectedOnly && state.cleanup.folders.size > 1) {
                        val byFolder = targets.groupBy { it.group }
                        state.cleanup.folders.forEach { f ->
                            val files = byFolder[f.label].orEmpty()
                            Text("• ${f.label}: ${plural(files.size, "file")}, ${formatSize(files.sumOf { it.sizeBytes })}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    UploadToSection(
                        credentials = state.config.credentials,
                        activeEmail = state.authEmail,
                        selectedIds = selectedAccountIds,
                        onToggle = { cred ->
                            if (vm.serviceProblem(cred.authString) == null) {
                                selectedAccountIds = if (cred.accountId in selectedAccountIds) {
                                    selectedAccountIds - cred.accountId
                                } else {
                                    selectedAccountIds + cred.accountId
                                }
                            }
                        },
                        serviceProblem = vm::serviceProblem,
                        deleteAfterUpload = true,
                        onFixAccount = {
                            confirmCleanup = false
                            confirmCleanupSelection = false
                            onNavigateAuth()
                        },
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = chosenUploadTargets.isNotEmpty(),
                    onClick = {
                        val wasSel = confirmCleanupSelection
                        val uploadTargets = chosenUploadTargets
                        confirmCleanup = false
                        confirmCleanupSelection = false
                        pendingUploadAction = {
                            if (wasSel) vm.uploadSelected(targets = uploadTargets)
                            else vm.startUpload(only = targets, targets = uploadTargets)
                        }
                        launchWithNotif()
                    },
                ) { Text("Back up & delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCleanup = false; confirmCleanupSelection = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmDelete) {
        val selCount = selectedFiles.size
        val isUsb = remember(selectedFiles) {
            selectedFiles.isNotEmpty() && selectedFiles.all { it.uri?.authority == UriSource.MTP_AUTHORITY }
        }
        val mixedUsb = remember(selectedFiles) {
            !isUsb && selectedFiles.any { it.uri?.authority == UriSource.MTP_AUTHORITY }
        }
        val locationDesc = when {
            isUsb -> "from the USB camera"
            mixedUsb -> "from the USB camera and this device"
            else -> "from this device"
        }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Default.DeleteForever, null) },
            title = { Text("Delete ${plural(selCount, "file")}?") },
            text = {
                Text("This permanently deletes ${plural(selCount, "selected file")} (${formatSize(selectedBytes)}) $locationDesc. Copies already in Google Photos stay there.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    onClick = {
                        confirmDelete = false
                        vm.deleteSelectedOrKeys(selection)
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    albumDialogKeys?.let { mediaKeys ->
        var title by rememberSaveable { mutableStateOf("GPic Selection") }
        AlertDialog(
            onDismissRequest = { albumDialogKeys = null },
            icon = { Icon(Icons.Default.PhotoAlbum, null) },
            title = { Text("Create album") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Adding ${plural(mediaKeys.size, "backed-up item")} to a new Google Photos album.",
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
                        val selKeys = selection.toSet()
                        val albumTitle = title
                        albumDialogKeys = null
                        vm.addKeysToAlbum(selKeys, albumTitle)
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { albumDialogKeys = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LibraryMediaGrid(
    groups: List<MediaGroup>,
    flatIndexByKey: Map<String, Int>,
    selection: Set<String>,
    selecting: Boolean,
    gridState: LazyGridState,
    imageLoader: ImageLoader?,
    progressFor: (String) -> Flow<FileProgress?>,
    onTap: (Int) -> Unit,
    onLongPress: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onToggleGroup: (List<String>) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 104.dp),
    ) {
        groups.forEach { group ->
            val groupKeys = group.items.map { it.key }
            val allGroupSelected = selecting && groupKeys.isNotEmpty() && groupKeys.all { it in selection }
            item(
                key = "hdr:${group.id}",
                span = { GridItemSpan(maxLineSpan) },
                contentType = { "header" },
            ) {
                DateSectionHeader(
                    label = group.label,
                    count = group.items.size,
                    selecting = selecting,
                    allSelected = allGroupSelected,
                    onToggleGroup = { onToggleGroup(groupKeys) },
                )
            }
            itemsIndexed(
                items = group.items,
                key = { _, file -> file.key },
                contentType = { _, _ -> "media" },
            ) { _, file ->
                MediaGridCell(
                    file = file,
                    flatIndex = flatIndexByKey[file.key] ?: 0,
                    selecting = selecting,
                    selected = file.key in selection,
                    imageLoader = imageLoader,
                    progressFor = progressFor,
                    onTap = onTap,
                    onLongPress = onLongPress,
                    onToggleSelect = onToggleSelect,
                )
            }
        }
    }
}

@Composable
private fun DateSectionHeader(
    label: String,
    count: Int,
    selecting: Boolean,
    allSelected: Boolean,
    onToggleGroup: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (selecting) Modifier.clickable(onClick = onToggleGroup) else Modifier)
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = " · ${plural(count, "item")}",
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (selecting) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (allSelected) "Deselect" else "Select",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridCell(
    file: DjiFile,
    flatIndex: Int,
    selecting: Boolean,
    selected: Boolean,
    imageLoader: ImageLoader?,
    progressFor: (String) -> Flow<FileProgress?>,
    onTap: (Int) -> Unit,
    onLongPress: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val prog by remember(file.key) { progressFor(file.key) }.collectAsState(initial = null)
    val thumbUri = file.thumbUri ?: file.file?.let { Uri.fromFile(it).toString() }
    val rawOrUnsupported = isRawOrUnsupported(file.displayName)
    val canLoad = imageLoader != null && !rawOrUnsupported && (thumbUri != null || file.cameraThumbPath != null)
    val tileShape = RoundedCornerShape(12.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(tileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(
                width = if (selecting && selected) 2.dp else 0.5.dp,
                color = if (selecting && selected) MaterialTheme.colorScheme.primary else GpicBrandColors.hairlineBorder(),
                shape = tileShape,
            )
            .semantics {
                if (selecting) this.selected = selected
            }
            .combinedClickable(
                onClick = { if (selecting) onToggleSelect(file.key) else onTap(flatIndex) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress(file.key)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!canLoad) {
            ThumbPlaceholder(file)
        } else {
            var loaded by remember(file.key) { mutableStateOf(false) }
            val reqData = remember(
                file.key,
                file.displayName,
                file.lastModified,
                thumbUri,
                file.cameraThumbPath,
                file.cameraStorage,
            ) {
                ThumbRequest(
                    key = file.key,
                    displayName = file.displayName,
                    sizePx = DEFAULT_THUMB_SIZE_PX,
                    modifiedMs = file.lastModified,
                    thumbUri = thumbUri,
                    cameraThumbPath = file.cameraThumbPath,
                    cameraStorage = file.cameraStorage,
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
                contentDescription = file.displayName,
                imageLoader = imageLoader,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { loaded = false },
                onLoading = { loaded = false },
                modifier = Modifier.fillMaxSize(),
            )
            if (!loaded) {
                ThumbPlaceholder(file)
            }
        }

        if (selecting) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (selected) 0.32f else 0.14f)),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f))
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        // Standardized frosted dark media badge: top-left normally, shifted to bottom-left during selection.
        val mediaBadgeAlignment = if (selecting) Alignment.BottomStart else Alignment.TopStart
        if (file.isVideo) {
            val dur = remember(file.durationMs) { formatVideoDuration(file.durationMs) }
            FrostedMediaBadge(
                text = dur.ifEmpty { "VIDEO" },
                showPlayIcon = dur.isNotEmpty(),
                modifier = Modifier.align(mediaBadgeAlignment).padding(6.dp),
            )
        } else if (file.kind == MediaKind.RAW) {
            val rawTag = remember(file.extension) {
                file.extension.uppercase().ifEmpty { "RAW" }.take(4)
            }
            FrostedMediaBadge(
                text = rawTag,
                showPlayIcon = false,
                modifier = Modifier.align(mediaBadgeAlignment).padding(6.dp),
            )
        }

        prog?.let { p ->
            CellUploadBadge(
                prog = p,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            )
        }
    }
}

@Composable
private fun FrostedMediaBadge(
    text: String,
    showPlayIcon: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = GpicBrandColors.BadgeBackdrop,
        contentColor = Color.White,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.5.dp, GpicBrandColors.BadgeBorder),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (showPlayIcon) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(11.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.tabular(),
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.3.sp,
            )
        }
    }
}

@Composable
private fun CellUploadBadge(prog: FileProgress, modifier: Modifier = Modifier) {
    when (prog.status) {
        UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.DOWNLOADING -> {
            Surface(
                color = GpicBrandColors.BadgeBackdrop,
                contentColor = Color.White,
                shape = CircleShape,
                border = BorderStroke(0.5.dp, GpicBrandColors.BadgeBorder),
                modifier = modifier,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CircularProgressIndicator(
                        progress = { (prog.percentage / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.8.dp,
                        color = GpicBrandColors.SapphireLight,
                        trackColor = Color.White.copy(alpha = 0.25f),
                    )
                    Text(
                        "${prog.percentage.toInt()}%",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        UploadStatus.PENDING, UploadStatus.QUEUED -> {
            Surface(
                color = GpicBrandColors.BadgeBackdrop,
                contentColor = Color.White,
                shape = CircleShape,
                border = BorderStroke(0.75.dp, GpicBrandColors.BadgeBorder),
                modifier = modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.HourglassTop, contentDescription = "Queued", modifier = Modifier.size(12.dp))
                }
            }
        }
        UploadStatus.PREPARING, UploadStatus.HASHING, UploadStatus.CHECKING, UploadStatus.COMMITTING -> {
            Surface(
                color = GpicBrandColors.BadgeBackdrop,
                contentColor = Color.White,
                shape = CircleShape,
                border = BorderStroke(0.75.dp, GpicBrandColors.BadgeBorder),
                modifier = modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(12.dp)
                            .semantics { contentDescription = prog.statusLabel },
                        strokeWidth = 1.8.dp,
                        color = GpicBrandColors.SapphireLight,
                    )
                }
            }
        }
        UploadStatus.COMPLETED -> {
            Surface(
                color = GpicBrandColors.EmeraldBright,
                contentColor = Color.White,
                shape = CircleShape,
                border = BorderStroke(1.25.dp, Color.White.copy(alpha = 0.9f)),
                modifier = modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.CloudDone, contentDescription = "Uploaded", modifier = Modifier.size(13.dp))
                }
            }
        }
        UploadStatus.SKIPPED -> {
            Surface(
                color = GpicBrandColors.Emerald,
                contentColor = Color.White,
                shape = CircleShape,
                border = BorderStroke(1.25.dp, Color.White.copy(alpha = 0.9f)),
                modifier = modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.CloudDone, contentDescription = "Already backed up", modifier = Modifier.size(13.dp))
                }
            }
        }
        UploadStatus.ERROR, UploadStatus.CANCELLED -> {
            Surface(
                color = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
                shape = CircleShape,
                border = BorderStroke(1.25.dp, Color.White.copy(alpha = 0.9f)),
                modifier = modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Error, contentDescription = "Failed", modifier = Modifier.size(13.dp))
                }
            }
        }
        UploadStatus.REJECTED -> {
            Surface(
                color = GpicBrandColors.BadgeBackdrop,
                contentColor = Color.White,
                shape = CircleShape,
                border = BorderStroke(0.75.dp, GpicBrandColors.BadgeBorder),
                modifier = modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Block, contentDescription = "Rejected", modifier = Modifier.size(12.dp))
                }
            }
        }
    }
}

@Composable
private fun CompactSourceBar(state: HomeUiState, onClick: () -> Unit) {
    val label = remember(state.source, state.djiSource, state.djiFolders, state.djiFiles.size, state.cleanup.folders) {
        when (state.source) {
            Source.CLEANUP -> when (state.cleanup.folders.size) {
                0 -> "Free up space · No folder"
                1 -> "Free up space · ${state.cleanup.folders[0].label}"
                else -> "Free up space · ${state.cleanup.folders.size} folders"
            }
            Source.DEVICE -> when {
                state.djiSource == "files" -> "Picked · ${plural(state.djiFiles.size, "file")}"
                state.djiFolders.isEmpty() -> "No source selected"
                state.djiFolders.any { it.uri.authority == UriSource.MTP_AUTHORITY } ->
                    if (state.djiFolders.size == 1) "USB · ${state.djiFolders[0].label}" else "USB · ${state.djiFolders.size} folders"
                else ->
                    if (state.djiFolders.size == 1) "Phone · ${state.djiFolders[0].label}" else "Phone · ${state.djiFolders.size} folders"
            }
        }
    }
    val icon = when {
        state.source == Source.CLEANUP -> Icons.Default.CleaningServices
        state.djiFolders.any { it.uri.authority == UriSource.MTP_AUTHORITY } -> Icons.Default.Usb
        else -> Icons.Default.Folder
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.files.isNotEmpty()) {
                Text(
                    text = "${state.files.size} · ${formatSize(state.filesBytes)}",
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Default.ExpandMore, contentDescription = "Open Sources", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InlineStatusStrip(state: HomeUiState, showProgressBar: Boolean = true) {
    val scanning = state.isScanning || state.cleanup.progress != null
    if (scanning) {
        Column(Modifier.fillMaxWidth()) {
            if (showProgressBar) {
                LinearProgressIndicator(
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = state.cleanup.progress ?: "Scanning media" },
                )
            }
            Text(
                text = state.cleanup.progress ?: "Scanning…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
    }
    val err = state.scanError ?: state.cleanup.error
    if (err != null) {
        Text(
            text = err,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SelectionBottomBar(
    canUpload: Boolean,
    canRetry: Boolean,
    canDelete: Boolean,
    canAddToAlbum: Boolean,
    addNavigationInset: Boolean,
    onUpload: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onAddToAlbum: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (addNavigationInset) Modifier.navigationBarsPadding() else Modifier)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionActionButton(Icons.Default.CloudUpload, "Upload", enabled = canUpload, onClick = onUpload)
            SelectionActionButton(Icons.Default.Refresh, "Retry", enabled = canRetry, onClick = onRetry)
            SelectionActionButton(
                Icons.Default.Delete,
                "Delete",
                enabled = canDelete,
                contentColor = MaterialTheme.colorScheme.error,
                onClick = onDelete,
            )
            SelectionActionButton(Icons.Default.PhotoAlbum, "Album", enabled = canAddToAlbum, onClick = onAddToAlbum)
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    contentColor: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = if (contentColor != Color.Unspecified) {
            ButtonDefaults.textButtonColors(contentColor = contentColor)
        } else {
            ButtonDefaults.textButtonColors()
        },
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LibraryEmptyState(
    isCleanup: Boolean,
    onPickFolder: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenSources: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Default.PhotoLibrary,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text("No media yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (isCleanup) "Choose folders and an age cutoff in Sources to find older files to back up and delete."
            else "Pick a phone or USB-C folder, or connect a DJI camera over WiFi.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onPickFolder) {
                Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isCleanup) "Open Sources" else "Pick folder")
            }
            OutlinedButton(onClick = onOpenCamera) {
                Icon(Icons.Default.Videocam, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Connect camera")
            }
        }
        if (!isCleanup) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onOpenSources) { Text("More source options") }
        }
    }
}

@Composable
private fun FilteredEmptyState(
    typeFilter: Set<MediaKind>,
    onShowAll: () -> Unit,
) {
    val kinds = typeFilter.joinToString(" / ") { it.label.lowercase() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Default.FilterListOff,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text("No matching $kinds", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "Files in this source are hidden by the active type filter.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onShowAll) { Text("Show all types") }
    }
}

@Composable
private fun StatusFilteredEmptyState(
    filter: ListFilter,
    onShowAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Default.CheckCircleOutline,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text("No ${filter.label.lowercase()} items", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "Switch back to All to see every item in this library.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onShowAll) { Text("Show all") }
    }
}

@Composable
private fun SourcesSheetContent(
    state: HomeUiState,
    mediaAccess: Boolean,
    enabled: Boolean,
    onSelectSource: (Source) -> Unit,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onPickFiles: () -> Unit,
    onClearSources: () -> Unit,
    onPickCleanupFolder: () -> Unit,
    onRemoveCleanupFolder: (Uri) -> Unit,
    onCleanupRule: (AgeRule) -> Unit,
    onCleanupRecursive: (Boolean) -> Unit,
    onCleanupRescan: () -> Unit,
    onAllowMedia: () -> Unit,
    onEditSettings: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Sources", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close") }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Source.entries.forEachIndexed { i, src ->
                SegmentedButton(
                    selected = state.source == src,
                    onClick = { onSelectSource(src) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(i, Source.entries.size),
                    icon = {},
                ) { Text(src.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (state.source == Source.CLEANUP) {
            CleanupSection(
                state = state,
                mediaAccess = mediaAccess,
                enabled = enabled,
                onPickFolder = onPickCleanupFolder,
                onRemoveFolder = onRemoveCleanupFolder,
                onRule = onCleanupRule,
                onRecursive = onCleanupRecursive,
                onRescan = onCleanupRescan,
                onAllowMedia = onAllowMedia,
            )
        } else {
            SourceSection(
                state = state,
                mediaAccess = mediaAccess,
                enabled = enabled,
                onPickFolder = onPickFolder,
                onRescan = onRescan,
                onRemoveFolder = onRemoveFolder,
                onPickFiles = onPickFiles,
                onClear = onClearSources,
                onAllowMedia = onAllowMedia,
            )
        }
        SettingsSummary(
            config = state.config,
            deletes = state.config.deleteAfterUpload || state.source == Source.CLEANUP,
            enabled = enabled,
            onEdit = onEditSettings,
        )
    }
}

@Composable
private fun AccountChip(
    hasAuth: Boolean,
    email: String?,
    problem: String?,
    onClick: () -> Unit,
) {
    val desc = when {
        problem != null -> "Account needs re-link"
        hasAuth && !email.isNullOrBlank() -> "Account: $email"
        hasAuth -> "Account"
        else -> "Sign in"
    }
    IconButton(onClick = onClick) {
        when {
            problem != null -> BadgedBox(
                badge = { Badge(containerColor = MaterialTheme.colorScheme.error) },
            ) {
                if (hasAuth && !email.isNullOrBlank()) {
                    AccountAvatar(email = email, isActive = false, size = 30.dp)
                } else {
                    Icon(Icons.Default.AccountCircle, contentDescription = desc, tint = MaterialTheme.colorScheme.error)
                }
            }
            hasAuth && !email.isNullOrBlank() -> {
                AccountAvatar(
                    email = email,
                    isActive = true,
                    size = 32.dp,
                    showVerifiedDot = true,
                    modifier = Modifier.semantics { contentDescription = desc },
                )
            }
            else -> {
                Icon(Icons.Default.AccountCircle, contentDescription = desc)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupSection(
    state: HomeUiState,
    mediaAccess: Boolean,
    enabled: Boolean,
    onPickFolder: () -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onRule: (AgeRule) -> Unit,
    onRecursive: (Boolean) -> Unit,
    onRescan: () -> Unit,
    onAllowMedia: () -> Unit,
) {
    val c = state.cleanup
    val title = when {
        c.folders.isEmpty() -> "Free up space"
        c.progress != null -> "Scanning…"
        c.error != null -> "Can't read the folder"
        state.files.isEmpty() && state.djiFiles.isNotEmpty() -> "Nothing older than ${c.rule.description} of the chosen types"
        state.files.isEmpty() -> "Nothing older than ${c.rule.description}"
        else -> "${plural(state.files.size, "file")} • ${formatSize(state.filesBytes)} to free"
    }
    val subtitle = when {
        c.folders.isEmpty() -> "Back up photos and videos older than a set age from one or more folders, then delete them from this phone. Google Photos keeps its copies."
        c.progress != null -> c.progress
        c.error != null -> c.error
        c.inFolder == 0 -> "No photos or videos in ${c.folderNames} — ${if (c.folders.size == 1) "it's" else "they're"} empty, or moved or deleted."
        else -> "Taken before ${formatDate(c.cutoffMs)}, out of ${plural(c.inFolder, "file")} in ${if (c.folders.size == 1) c.folderNames else "${c.folders.size} folders"}. " +
            "Photo dates come from EXIF when the file has it, otherwise the file date."
    }
    val cardState = when {
        c.error != null -> StatusCardState.ERROR
        state.files.isNotEmpty() && c.progress == null -> StatusCardState.OK
        else -> StatusCardState.NEUTRAL
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusCard(title = title, subtitle = subtitle, icon = Icons.Default.CleaningServices, status = cardState)
        if (c.progress != null) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = c.progress },
            )
        }
        FolderList(c.folders, counts = state.djiFiles.groupingBy { it.group }.eachCount(), enabled = enabled && c.progress == null, onRemove = onRemoveFolder)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onPickFolder, enabled = enabled, modifier = Modifier.weight(1f)) {
                Icon(if (c.folders.isEmpty()) Icons.Default.FolderOpen else Icons.Default.CreateNewFolder, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (c.folders.isEmpty()) "Choose folder" else "Add folder", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (c.folders.isNotEmpty()) {
                IconButton(onClick = onRescan, enabled = enabled && c.progress == null) { Icon(Icons.Default.Refresh, "Rescan folders") }
            }
        }
        c.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        var amountText by rememberSaveable { mutableStateOf(c.rule.amount.toString()) }
        LaunchedEffect(c.rule.amount) {
            if (amountText.isNotEmpty() && amountText.toIntOrNull() != c.rule.amount) {
                amountText = c.rule.amount.toString()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Older than", style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = amountText,
                onValueChange = { v ->
                    val digits = v.filter(Char::isDigit).take(AgeRule.MAX_AMOUNT.toString().length)
                    val parsed = digits.toIntOrNull()
                    if (parsed != null) {
                        val coerced = parsed.coerceIn(1, AgeRule.MAX_AMOUNT)
                        amountText = coerced.toString()
                        onRule(c.rule.copy(amount = coerced))
                    } else {
                        amountText = digits
                    }
                },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .width(96.dp)
                    .onFocusChanged { focusState ->
                        if (!focusState.isFocused && amountText.isEmpty()) {
                            amountText = c.rule.amount.toString()
                        }
                    },
            )
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            AgeUnit.entries.forEachIndexed { i, u ->
                SegmentedButton(
                    selected = c.rule.unit == u,
                    onClick = { onRule(c.rule.copy(unit = u)) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(i, AgeUnit.entries.size),
                    icon = {},
                ) { Text(u.label, maxLines = 1) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Include subfolders", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = c.recursive, onCheckedChange = onRecursive, enabled = enabled)
        }
        if (!mediaAccess) {
            MediaLocationWarningCard(
                message = "Allow photo and video access so GPic can read locations. Without it Android hides them, so anything that may have a location is uploaded but kept on the phone (JPEGs without one are still deleted).",
                onAllowMedia = onAllowMedia,
            )
        }
    }
}

@Composable
private fun MediaLocationWarningCard(
    message: String,
    onAllowMedia: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onAllowMedia,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) {
                Text("Allow")
            }
        }
    }
}

@Composable
private fun SourceSection(
    state: HomeUiState,
    mediaAccess: Boolean,
    enabled: Boolean,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onPickFiles: () -> Unit,
    onClear: () -> Unit,
    onAllowMedia: () -> Unit,
) {
    val title = when {
        state.isScanning -> "Scanning…"
        state.files.isNotEmpty() -> "${plural(state.files.size, "file")} • ${formatSize(state.filesBytes)}"
        state.djiFiles.isNotEmpty() -> "All ${plural(state.djiFiles.size, "file")} hidden by the type filter"
        state.djiFolders.isNotEmpty() || state.djiSource == "files" -> "Selection ready"
        else -> "Choose what to back up"
    }
    val subtitle = when {
        state.isScanning -> if (state.djiSource == "files") "Reading selected files…" else "Reading ${if (state.djiFolders.size == 1) state.djiFolders[0].label else "${state.djiFolders.size} folders"}…"
        state.files.isNotEmpty() -> {
            val photos = state.files.count { it.isPhoto }
            val videos = state.files.count { it.isVideo }
            val src = when {
                state.djiSource == "files" -> "selected files"
                state.djiFolders.size > 1 -> "${state.djiFolders.size} folders"
                state.djiFolders.firstOrNull()?.uri?.authority == UriSource.MTP_AUTHORITY -> "the camera"
                else -> "the chosen folder"
            }
            "${plural(photos, "photo")} • ${plural(videos, "video")} • from $src"
        }
        state.djiFiles.isNotEmpty() -> {
            val kinds = state.typeFilter.joinToString(" / ") { it.label.lowercase() }
            "None of them are $kinds. Turn on more types in Library."
        }
        state.usbConnected -> "${state.usbStatus}\nNow pick the DCIM folder or individual files"
        else -> "Plug the camera in over USB-C, or pick files already on this phone"
    }
    val cardState = when {
        state.files.isNotEmpty() -> StatusCardState.OK
        state.usbConnected -> StatusCardState.WARN
        else -> StatusCardState.NEUTRAL
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusCard(title = title, subtitle = subtitle, icon = Icons.Default.PhotoLibrary, status = cardState)
        if (state.isScanning) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Scanning source folders" },
            )
        }
        if (state.djiSource == "folder") {
            FolderList(state.djiFolders, counts = state.djiFiles.groupingBy { it.group }.eachCount(), enabled = enabled && !state.isScanning, onRemove = onRemoveFolder)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val haveFolders = state.djiSource == "folder" && state.djiFolders.isNotEmpty()
            OutlinedButton(onClick = onPickFolder, enabled = enabled && !state.isScanning, modifier = Modifier.weight(1f)) {
                Icon(if (haveFolders) Icons.Default.CreateNewFolder else Icons.Default.FolderOpen, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (haveFolders) "Add folder" else "Choose folder")
            }
            OutlinedButton(onClick = onPickFiles, enabled = enabled && !state.isScanning, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.FileOpen, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Choose files")
            }
            if (haveFolders) {
                IconButton(onClick = onRescan, enabled = enabled && !state.isScanning) { Icon(Icons.Default.Refresh, "Rescan folders") }
            }
        }
        if (state.djiFiles.isNotEmpty()) {
            TextButton(onClick = onClear, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Clear source") }
        }
        state.scanNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (state.scanError != null) {
            Text("Scan error: ${state.scanError}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (!mediaAccess) {
            MediaLocationWarningCard(
                message = "Allow photo and video access so GPic can read original GPS locations. Without it Android strips GPS coordinates from folder reads.",
                onAllowMedia = onAllowMedia,
            )
        }
    }
}

@Composable
private fun SettingsSummary(config: AppConfig, deletes: Boolean, enabled: Boolean, onEdit: () -> Unit) {
    val quality = when {
        config.useQuota -> "Original • counts against storage"
        config.saverMode -> "Storage saver"
        else -> "Original quality"
    }
    val threads = if (config.uploadThreads <= 0) "auto parallel" else "${config.uploadThreads} at a time"
    val dedup = if (config.forceUpload) "re-upload duplicates" else "skip duplicates"
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Tune, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(quality, style = MaterialTheme.typography.bodyMedium)
                Text("$threads • $dedup", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (deletes) {
                    Text("Deletes originals after upload", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            TextButton(onClick = onEdit, enabled = enabled) { Text("Edit") }
        }
    }
}
