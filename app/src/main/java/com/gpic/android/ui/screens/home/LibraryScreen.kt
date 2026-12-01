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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.gpic.android.data.auth.AppConfig
import com.gpic.android.data.cleanup.AgeRule
import com.gpic.android.data.cleanup.AgeUnit
import com.gpic.android.data.upload.UriSource
import com.gpic.android.ui.components.StatusCard
import com.gpic.android.ui.components.StatusCardState
import com.gpic.android.util.formatSize
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    vm: HomeViewModel,
    onNavigateAuth: () -> Unit,
    onNavigateSettings: () -> Unit,
    onNavigateActivity: () -> Unit,
    onNavigateAlbums: () -> Unit = {},
    onNavigateEditor: () -> Unit = {},
    albumSuggestions: Int = 0,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val busy = state.uploadRunning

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

    var confirmCleanup by remember { mutableStateOf(false) }
    val startUpload = rememberStartUpload { vm.startUpload() }

    // Back from the root tab would finish the Activity and clear the ViewModel mid-upload; background instead.
    BackHandler(enabled = busy) { (context as? Activity)?.moveTaskToBack(true) }

    LaunchedEffect(Unit) { vm.refreshAuth(); vm.refreshUsb() }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    val toTop: () -> Unit = { scope.launch { listState.animateScrollToItem(0) } }
    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        topBar = {
            TopAppBar(
                title = {
                    Column(if (busy) Modifier.clickable(onClick = onNavigateActivity) else Modifier) {
                        Text("Library")
                        if (busy) {
                            val done = state.completed + state.failed + state.skipped + state.rejected
                            Text(
                                "${if (state.cancelling) "Cancelling" else "Uploading"} $done of ${state.totalFiles}" +
                                    (if (state.failed > 0) " • ${state.failed} failed" else ""),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                actions = {
                    AccountChip(
                        hasAuth = state.hasAuth,
                        email = state.authEmail,
                        problem = state.authProblem,
                        onClick = onNavigateAuth,
                    )
                    IconButton(onClick = onNavigateAlbums) {
                        BadgedBox(badge = { if (albumSuggestions > 0) Badge { Text("$albumSuggestions") } }) {
                            Icon(Icons.Default.PhotoAlbum, "Album suggestions")
                        }
                    }
                    IconButton(onClick = onNavigateEditor) { Icon(Icons.Default.MovieCreation, "Video editor") }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScrollToTopFab(visible = scrolledDown, onClick = toTop)
                val ready = state.files.isNotEmpty() && !busy && state.hasAuth && state.authProblem == null &&
                    state.cleanup.progress.let { it == null || state.source != Source.CLEANUP }
                val ran = state.libraryRan && state.progressMap.isNotEmpty()
                val retryable = if (ran) state.files.count { ListFilter.FAILED.matches(state.progressMap[it.key]?.status) } else 0
                if (ready && ran && retryable > 0) {
                    ExtendedFloatingActionButton(
                        onClick = { vm.retryFailed() },
                        icon = { Icon(Icons.Default.Refresh, null) },
                        text = { Text("Retry ${plural(retryable, "file")}") },
                    )
                }
                if (ready && !ran) {
                    val cleanup = state.source == Source.CLEANUP
                    ExtendedFloatingActionButton(
                        onClick = { if (cleanup) confirmCleanup = true else startUpload() },
                        icon = { Icon(if (cleanup) Icons.Default.CleaningServices else Icons.Default.CloudUpload, null) },
                        text = { Text("${if (cleanup) "Back up & delete" else "Upload"} ${state.files.size} · ${formatSize(state.filesBytes)}") },
                    )
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "source-switch") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Source.entries.forEachIndexed { i, src ->
                        SegmentedButton(
                            selected = state.source == src,
                            onClick = { vm.selectSource(src) },
                            enabled = !busy,
                            shape = SegmentedButtonDefaults.itemShape(i, Source.entries.size),
                            icon = {},
                        ) { Text(src.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }

            if (state.source == Source.CLEANUP) {
                item(key = "cleanup") {
                    CleanupSection(
                        state = state,
                        mediaAccess = mediaAccess,
                        enabled = !busy,
                        onPickFolder = { pick("cleanup") { cleanupFolderPicker.launch(null) } },
                        onRemoveFolder = vm::removeCleanupFolder,
                        onRule = vm::setCleanupRule,
                        onRecursive = vm::setCleanupRecursive,
                        onRescan = { vm.scanCleanup() },
                        onAllowMedia = {
                            if (promptBlocked()) runCatching {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                                Toast.makeText(context, "Permissions → Photos and videos → Allow", Toast.LENGTH_LONG).show()
                            } else requestMedia()
                        },
                    )
                }
            } else {
                item(key = "source") {
                    SourceSection(
                        state = state,
                        enabled = !busy,
                        onPickFolder = { pick("folder") { folderPicker.launch(null) } },
                        onRescan = vm::rescan,
                        onRemoveFolder = vm::removeDjiFolder,
                        onPickFiles = { pick("files") { filesPicker.launch(arrayOf("image/*", "video/*")) } },
                        onClear = { vm.clearSelection() },
                    )
                }
            }

            if (state.djiFiles.isNotEmpty()) {
                item(key = "type-filter") {
                    TypeFilterRow(
                        files = state.djiFiles,
                        typeFilter = state.typeFilter,
                        enabled = !busy,
                        onToggle = vm::toggleType,
                    )
                }
            }

            if (state.files.isNotEmpty()) {
                item(key = "settings-summary") {
                    SettingsSummary(
                        config = state.config,
                        deletes = state.config.deleteAfterUpload || state.source == Source.CLEANUP,
                        enabled = !busy,
                        onEdit = onNavigateSettings,
                    )
                }
            }

            if (state.djiFiles.isEmpty() && !state.isScanning && state.source == Source.DEVICE) {
                item(key = "tips") {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("How it works", style = MaterialTheme.typography.titleSmall)
                            Text("1. Pick a phone folder or plug in a USB-C camera and pick its DCIM folder (or pick individual files).", style = MaterialTheme.typography.bodySmall)
                            Text("2. GPic finds JPG / DNG / MP4 / MOV etc. and hashes each file to skip ones already in your library.", style = MaterialTheme.typography.bodySmall)
                            Text("3. Track live upload progress, errors, and device stats in the Activity tab.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (state.files.isNotEmpty()) {
                val ran = state.libraryRan && state.progressMap.isNotEmpty()
                val counts = ListFilter.entries.associateWith { f -> state.files.count { f.matches(state.progressMap[it.key]?.status) } }
                val filter = if (ran) listFilter else ListFilter.ALL
                item(key = "files-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val of = if (state.files.size != state.djiFiles.size) " of ${state.djiFiles.size}" else ""
                        Text("Files (${state.files.size}$of)", style = MaterialTheme.typography.titleSmall)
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
                val toShow = if (!ran) state.files.take(30) else state.files.filter { filter.matches(state.progressMap[it.key]?.status) }
                items(toShow, key = { it.key }) { f ->
                    FileRow(file = f, prog = state.progressMap[f.key])
                }
                if (state.files.size > 30 && !ran) {
                    item(key = "files-more") {
                        Text("…and ${state.files.size - 30} more. Upload will show each file's live status in Activity.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            item(key = "fab-spacer") { Spacer(Modifier.height(80.dp)) }
        }
    }

    if (confirmCleanup) {
        AlertDialog(
            onDismissRequest = { confirmCleanup = false },
            icon = { Icon(Icons.Default.DeleteSweep, null) },
            title = { Text("Back up, then delete from phone?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "GPic uploads ${plural(state.files.size, "file")} (${formatSize(state.filesBytes)}) taken before " +
                            "${formatDate(state.cleanup.cutoffMs)} to ${state.authEmail ?: "Google Photos"}, then deletes each one " +
                            "from this phone once Google Photos has it. Anything that fails to upload is kept. " +
                            "Copies in Google Photos are never touched."
                    )
                    if (state.cleanup.folders.size > 1) {
                        val byFolder = state.files.groupBy { it.group }
                        state.cleanup.folders.forEach { f ->
                            val files = byFolder[f.label].orEmpty()
                            Text("• ${f.label}: ${plural(files.size, "file")}, ${formatSize(files.sumOf { it.sizeBytes })}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { confirmCleanup = false; startUpload() }) { Text("Back up & delete") }
            },
            dismissButton = { TextButton(onClick = { confirmCleanup = false }) { Text("Cancel") } },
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
    val container = when {
        problem != null -> MaterialTheme.colorScheme.errorContainer
        hasAuth -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when {
        problem != null -> MaterialTheme.colorScheme.onErrorContainer
        hasAuth -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when {
        problem != null -> "Re-link"
        hasAuth -> email?.substringBefore('@')?.ifBlank { "Account" } ?: "Account"
        else -> "Sign in"
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = content,
        modifier = Modifier.padding(end = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp).widthIn(max = 112.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (problem != null) {
                Icon(Icons.Default.Error, contentDescription = "Account needs attention", modifier = Modifier.size(16.dp))
            } else if (hasAuth && !email.isNullOrBlank()) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                        Text(email.first().uppercase(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            } else {
                Icon(Icons.Default.AccountCircle, contentDescription = "Account", modifier = Modifier.size(18.dp))
            }
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        if (c.progress != null) LinearProgressIndicator(Modifier.fillMaxWidth())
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
        var amountText by rememberSaveable(c.rule.amount) { mutableStateOf(c.rule.amount.toString()) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Older than", style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = amountText,
                onValueChange = { v ->
                    val digits = v.filter(Char::isDigit).take(AgeRule.MAX_AMOUNT.toString().length)
                    amountText = digits
                    digits.toIntOrNull()?.let { onRule(c.rule.copy(amount = it)) }
                },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(96.dp),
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
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Allow photo and video access so GPic can read locations. Without it Android hides them, so anything that may have a location is uploaded but kept on the phone (JPEGs without one are still deleted).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onAllowMedia) { Text("Allow") }
                }
            }
        }
    }
}

@Composable
private fun SourceSection(
    state: HomeUiState,
    enabled: Boolean,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onPickFiles: () -> Unit,
    onClear: () -> Unit,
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
            "None of them are $kinds. Turn on more types below."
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
        if (state.isScanning) LinearProgressIndicator(Modifier.fillMaxWidth())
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
            TextButton(onClick = onClear, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Clear selection") }
        }
        state.scanNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (state.scanError != null) {
            Text("Scan error: ${state.scanError}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
