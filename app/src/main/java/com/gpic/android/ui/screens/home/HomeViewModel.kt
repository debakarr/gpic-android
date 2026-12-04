package com.gpic.android.ui.screens.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gpic.android.camera.CameraHttpSource
import com.gpic.android.camera.CameraLink
import com.gpic.android.camera.CameraStager
import com.gpic.android.camera.CameraState
import com.gpic.android.camera.osmosis.camera.PathAddressing
import com.gpic.android.camera.osmosis.core.CameraFile
import com.gpic.android.data.auth.AppConfig
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.cache.RunHistoryEntry
import com.gpic.android.data.cache.RunHistoryStore
import com.gpic.android.data.cleanup.AgeRule
import com.gpic.android.data.cleanup.AgeUnit
import com.gpic.android.data.cleanup.isOlderThan
import com.gpic.android.data.cleanup.needsExif
import com.gpic.android.data.cleanup.takenMs
import com.gpic.android.data.auth.CredentialStore
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.dji.DjiScanner
import com.gpic.android.data.dji.MediaGroup
import com.gpic.android.data.dji.MediaGrouper
import com.gpic.android.data.dji.MediaKind
import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.ProgressTracker
import com.gpic.android.data.progress.SpeedEstimator
import com.gpic.android.data.progress.TargetUploadSummary
import com.gpic.android.data.progress.UploadRunPhase
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.progress.UploadUiState
import com.gpic.android.data.progress.buildUploadUiState
import com.gpic.android.data.stats.LiveStats
import com.gpic.android.data.stats.SystemStatsCollector
import com.gpic.android.data.upload.LocalFileSource
import com.gpic.android.data.upload.MediaSource
import com.gpic.android.data.upload.TargetUploadResult
import com.gpic.android.data.upload.UploadManager
import com.gpic.android.data.upload.UploadTarget
import com.gpic.android.data.upload.defaultSource
import com.gpic.android.upload.UploadService
import com.gpic.android.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A folder picked on the Phone / USB or Free up space tab. */
data class PickedFolder(val uri: Uri, val label: String)

data class HomeUiState(
    /** Folders scanned together on the Phone / USB tab (djiSource == "folder"). */
    val djiFolders: List<PickedFolder> = emptyList(),
    val djiSource: String = "none", // none|folder|files
    val djiFiles: List<DjiFile> = emptyList(),
    val isScanning: Boolean = false,
    val scanError: String? = null,
    val usbStatus: String = "Plug DJI Action 4 via USB-C",
    val usbConnected: Boolean = false,
    val authEmail: String? = null,
    val hasAuth: Boolean = false,
    // Saved credential that can't upload (e.g. the userinfo.profile line); shown on the account card.
    val authProblem: String? = null,
    val uploadRunning: Boolean = false,
    // Cancel requested; uploadRunning stays true until in-flight requests actually stop.
    val cancelling: Boolean = false,
    // Last batch ended because the user cancelled it.
    val wasCancelled: Boolean = false,
    val config: AppConfig = AppConfig(),
    val progressMap: Map<String, FileProgress> = emptyMap(),
    val runProgressMap: Map<String, FileProgress> = emptyMap(),
    val targetResults: List<TargetUploadResult> = emptyList(),
    val targetSummaries: List<TargetUploadSummary> = emptyList(),
    val activeTargetEmail: String? = null,
    val completed: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    /** Refused by Google Photos (stickers and the like). */
    val rejected: Int = 0,
    /** Subfolders the last folder scan left out on purpose (sticker folders). */
    val scanNote: String? = null,
    val totalFiles: Int = 0,
    val totalBytes: Long = 0L,
    val systemStats: LiveStats? = null,
    /** Where Library files come from: phone/USB storage or Free up space. */
    val source: Source = Source.DEVICE,
    val camera: CameraState = CameraState.Idle,
    /** Wireless transfers need Android 10+ (WifiNetworkSpecifier). */
    val cameraSupported: Boolean = false,
    /** Files listed from a connected WiFi camera (independent from Library's [djiFiles]). */
    val cameraFiles: List<DjiFile> = emptyList(),
    /** Files belonging to the active or most recent upload run (shown on Activity). */
    val runFiles: List<DjiFile> = emptyList(),
    val runIsCleanup: Boolean = false,
    val libraryRan: Boolean = false,
    val cameraRan: Boolean = false,
    /** One-line status for the batch (camera download, waiting for internet, space freed, …). */
    val notice: String? = null,
    /** One-shot snackbar message for Library actions (delete, add to album). */
    val libraryMessage: String? = null,
    /** Photos re-uploaded because the library only had a copy without location. */
    val relocated: Int = 0,
    /** Originals deleted from the phone/camera after upload. */
    val deleted: Int = 0,
    /** Camera downloads kept on this phone: complete copies for a retry plus partial downloads. */
    val stagedCount: Int = 0,
    val stagedBytes: Long = 0L,
    val cleanup: CleanupState = CleanupState(),
    /** File types to back up; applies to Library and Camera. Never empty. */
    val typeFilter: Set<MediaKind> = MediaKind.entries.toSet(),
) {
    /** [djiFiles] after the type filter: what Library shows and uploads. */
    val files: List<DjiFile> get() =
        if (typeFilter.size == MediaKind.entries.size) djiFiles else djiFiles.filter { it.kind in typeFilter }
    val filesBytes: Long get() = files.sumOf { it.sizeBytes }

    /** [cameraFiles] after the type filter: what Camera shows and uploads. */
    val cameraFilteredFiles: List<DjiFile> get() =
        if (typeFilter.size == MediaKind.entries.size) cameraFiles else cameraFiles.filter { it.kind in typeFilter }
    val cameraFilesBytes: Long get() = cameraFilteredFiles.sumOf { it.sizeBytes }
}

/** "Free up space": back up a folder's media older than [rule], then delete it from the phone. */
data class CleanupState(
    val folders: List<PickedFolder> = emptyList(),
    val rule: AgeRule = AgeRule(),
    val recursive: Boolean = true,
    /** Supported files in the folder, before the age filter. */
    val inFolder: Int = 0,
    val cutoffMs: Long = 0,
    /** Non-null while listing the folder or reading photo dates. */
    val progress: String? = null,
    val error: String? = null,
    /** What the last folder change did ("DCIM/Camera is already inside DCIM"), or folders GPic can't read. */
    val note: String? = null,
) {
    val folderNames: String get() = folders.joinToString { it.label }
}

enum class Source(val label: String) { DEVICE("Phone / USB"), CLEANUP("Free up space") }

/** [context] must be the Application context: this ViewModel outlives Activity recreation. */
class HomeViewModel(
    private val context: Context,
    private val credentialStore: CredentialStore,
    private val scanner: DjiScanner,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _uploadUiState = MutableStateFlow(UploadUiState())
    val uploadUiState: StateFlow<UploadUiState> = _uploadUiState.asStateFlow()

    private val _groups = MutableStateFlow<List<MediaGroup>>(emptyList())
    val groups: StateFlow<List<MediaGroup>> = _groups.asStateFlow()

    private val _selection = MutableStateFlow<Set<String>>(emptySet())
    val selection: StateFlow<Set<String>> = _selection.asStateFlow()

    private val runHistoryStore = RunHistoryStore(context)
    private val _runHistory = MutableStateFlow(runHistoryStore.load())
    val runHistory: StateFlow<List<RunHistoryEntry>> = _runHistory.asStateFlow()

    fun progressFor(key: String): Flow<FileProgress?> =
        _state.map { it.progressMap[key] }.distinctUntilChanged()

    private var uploadManager: UploadManager? = null
    private var lastRunTargets: List<UploadTarget> = emptyList()
    private var lastRunDeleteAfter: Boolean? = null
    private val prefs = context.getSharedPreferences("gpic_prefs", Context.MODE_PRIVATE)
    /** Free-up-space folder contents (unfiltered) and photo EXIF dates read so far (-1 = none). */
    private var cleanupAll: List<DjiFile> = emptyList()
    private val exifCache = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var scanJob: kotlinx.coroutines.Job? = null
    private var cleanupJob: kotlinx.coroutines.Job? = null
    private var filterJob: kotlinx.coroutines.Job? = null
    @Volatile private var cleanupListing: Boolean = false
    private var statsJob: kotlinx.coroutines.Job? = null
    private var uiTickerJob: kotlinx.coroutines.Job? = null
    private val speedEstimator = SpeedEstimator()
    private var prevMonotonicBytes: Long = 0L
    private var uploadUiDismissed: Boolean = false
    private var lastNotifyMs: Long = 0L
    private var lastNotifiedPhase: UploadRunPhase? = null
    private var lastNotifiedDone: Int = -1
    private var lastNotifiedPercent: Int = -1
    @Volatile private var batchCancelled = false

    val cameraLink: CameraLink? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) CameraLink(context) else null

    init {
        refreshAuth()
        _state.update { it.copy(cameraSupported = cameraLink != null) }
        cameraLink?.let { link ->
            viewModelScope.launch {
                link.state.collect { cs ->
                    _state.update { st ->
                        val listed = (cs as? CameraState.Ready)?.files?.map(::toDjiFile)
                        if (listed != null && !st.uploadRunning) st.copy(
                            camera = cs, cameraFiles = listed, cameraRan = false,
                        ) else st.copy(camera = cs)
                    }
                }
            }
        }
        viewModelScope.launch {
            credentialStore.configFlow.collect { c ->
                val cred = credentialStore.getActiveCredential()
                _state.update {
                    it.copy(
                        config = c,
                        authEmail = cred?.email,
                        hasAuth = cred != null,
                        authProblem = cred?.let { cr -> credentialStore.serviceProblem(cr.authString) },
                    )
                }
            }
        }
        viewModelScope.launch {
            _state
                .map { it.djiFiles to it.typeFilter }
                .distinctUntilChanged { a, b -> a.first === b.first && a.second == b.second }
                .collectLatest { (all, filter) ->
                    val filtered = if (filter.size == MediaKind.entries.size) all else all.filter { it.kind in filter }
                    val visibleKeys = filtered.mapTo(HashSet()) { it.key }
                    _selection.update { sel ->
                        if (sel.isEmpty()) sel else sel.filterTo(HashSet()) { it in visibleKeys }
                    }
                    _groups.value = withContext(Dispatchers.Default) {
                        MediaGrouper.groupByDay(filtered)
                    }
                }
        }
        refreshUsb()
        _state.update { it.copy(cleanup = loadCleanupPrefs(), typeFilter = loadTypeFilter()) }
        restoreDeviceSelection()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) refreshStaged()
    }

    /** Last folder / files picked on the Phone / USB tab (re-resolved; permissions may have lapsed). */
    private fun restoreDeviceSelection() {
        val savedFiles = prefs.getStringSet("last_dji_files", null)?.toList()
        if (!savedFiles.isNullOrEmpty()) {
            try {
                val uris = savedFiles.map { Uri.parse(it) }
                // Re-resolve without blocking init; user can reselect if permissions expired.
                viewModelScope.launch { setDjiFileUris(uris, persist = false) }
            } catch (_: Exception) {}
        } else {
            val folders = loadFolders(DJI_FOLDERS, legacy = "last_dji_uri")
            if (folders.isEmpty()) return
            _state.update { st -> st.copy(djiFolders = folders, djiSource = "folder") }
            // Phone storage is always there; a USB camera may not be plugged in, so it waits for Rescan.
            if (folders.none { it.uri.authority == com.gpic.android.data.upload.UriSource.MTP_AUTHORITY }) scanDjiFolders()
        }
    }

    /**
     * Saved folder list: one "uri<TAB>label" per line, so launching never asks a camera's provider for names on the
     * main thread. [legacy] is the single-folder key older versions wrote (its label is worked out without IPC).
     */
    private fun loadFolders(key: String, legacy: String): List<PickedFolder> {
        val saved = prefs.getString(key, null)?.lines()?.filter { it.isNotBlank() }
            ?: listOfNotNull(prefs.getString(legacy, null))
        return saved.mapNotNull { line ->
            val uri = runCatching { Uri.parse(line.substringBefore('\t')) }.getOrNull() ?: return@mapNotNull null
            PickedFolder(uri, line.substringAfter('\t', "").ifEmpty { scanner.folderLabel(uri, query = false) })
        }.distinctBy { it.uri }
    }

    private fun saveFolders(key: String, legacy: String, folders: List<PickedFolder>) {
        prefs.edit().apply { if (folders.isEmpty()) remove(key) else putString(key, folders.joinToString("\n") { "${it.uri}\t${it.label}" }) }
            .remove(legacy).apply()
    }

    /** Drops a folder's permission once neither tab lists it. */
    private fun releaseUnused(uris: Collection<Uri>) {
        val inUse = (_state.value.djiFolders + _state.value.cleanup.folders).mapTo(HashSet()) { it.uri }
        uris.filter { it !in inUse }.forEach(scanner::releasePermission)
    }

    /** Adds a folder to [current] (subfolders count as covered when [recursive]); returns the list and a note. */
    private fun addFolder(current: List<PickedFolder>, uri: Uri, recursive: Boolean, label: String): Pair<List<PickedFolder>, String?> {
        val picked = PickedFolder(uri, label)
        val r = com.gpic.android.data.dji.FolderSet.add(current, picked, recursive) { scanner.folderId(it.uri) }
        val note = when {
            r.coveredBy != null && r.coveredBy.uri == uri -> "${picked.label} is already in the list."
            r.coveredBy != null -> "${picked.label} is inside ${r.coveredBy.label}, which is already in the list."
            r.replaced.isNotEmpty() -> "Added ${picked.label}. It includes ${r.replaced.joinToString { it.label }}, so ${if (r.replaced.size == 1) "that was" else "those were"} taken off the list."
            else -> null
        }
        return r.folders to note
    }

    fun refreshAuth() {
        val cred = credentialStore.getActiveCredential()
        _state.value = _state.value.copy(
            authEmail = cred?.email,
            hasAuth = cred != null,
            authProblem = cred?.let { credentialStore.serviceProblem(it.authString) },
        )
    }

    fun setActiveAccount(email: String) {
        credentialStore.setActive(email)
    }

    fun serviceProblem(authString: String): String? = credentialStore.serviceProblem(authString)

    fun refreshUsb() {
        val connected = scanner.checkUsbConnected()
        val summary = scanner.usbDeviceSummary()
        _state.value = _state.value.copy(usbConnected = connected, usbStatus = summary)
    }

    /** Adds a folder to the Phone / USB list (switching from picked files to folders) and rescans them all. */
    fun addDjiFolder(uri: Uri) = viewModelScope.launch {
        if (_state.value.source != Source.DEVICE) {
            cleanupJob?.cancel()
            filterJob?.cancel()
        }
        scanner.takePersistablePermission(uri)
        // A camera folder's name is an IPC to its provider: not on the main thread.
        val label = withContext(Dispatchers.IO) { scanner.folderLabel(uri) }
        val current = if (_state.value.source == Source.DEVICE && _state.value.djiSource == "folder") {
            _state.value.djiFolders
        } else if (prefs.getStringSet("last_dji_files", null).isNullOrEmpty()) {
            loadFolders(DJI_FOLDERS, "last_dji_uri")
        } else {
            emptyList()
        }
        val (folders, note) = addFolder(current, uri, recursive = true, label = label)
        prefs.edit().remove("last_dji_files").apply()
        saveFolders(DJI_FOLDERS, "last_dji_uri", folders)
        // Folders taken off the list, or the new one when it was already covered, give their permission back.
        val dropped = (_state.value.djiFolders.map { it.uri } + uri) - folders.mapTo(HashSet()) { it.uri }
        _state.update { it.copy(source = Source.DEVICE, djiFolders = folders, djiSource = "folder") }
        releaseUnused(dropped)
        scanDjiFolders(note)
    }

    fun removeDjiFolder(uri: Uri) {
        if (_state.value.uploadRunning) return
        val folders = _state.value.djiFolders.filter { it.uri != uri }
        saveFolders(DJI_FOLDERS, "last_dji_uri", folders)
        _state.update { it.copy(djiFolders = folders) }
        releaseUnused(listOf(uri))
        if (folders.isEmpty()) clearSources() else scanDjiFolders()
    }

    fun setDjiFileUris(picked: List<Uri>, persist: Boolean = true) {
        // Uris are the per-file progress/list key, so they must be unique.
        val uris = picked.distinct()
        if (uris.isEmpty()) return
        uris.forEach { scanner.takePersistableFilePermission(it) }
        if (persist) {
            prefs.edit().putStringSet("last_dji_files", uris.map { it.toString() }.toSet()).apply()
            // Picked files replace the folder list.
            val old = _state.value.djiFolders.map { it.uri }
            saveFolders(DJI_FOLDERS, "last_dji_uri", emptyList())
            _state.update { it.copy(djiFolders = emptyList()) }
            releaseUnused(old)
        }
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _state.value = _state.value.copy(isScanning = true, scanError = null, djiSource = "files", scanNote = null)
            try {
                // filesFromUris already returns smallest-first sorted
                val files = com.gpic.android.util.Perf.log("pick ${uris.size} files") { scanner.filesFromUris(uris) }
                _state.value = _state.value.copy(
                    djiFiles = files,
                    libraryRan = false,
                    isScanning = false,
                    scanError = if (files.isEmpty()) "The picked files are gone or aren't photos/videos — choose again" else null
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(isScanning = false, scanError = e.message)
            }
        }
    }

    fun clearSources() {
        scanJob?.cancel()
        prefs.edit().remove("last_dji_files").apply()
        saveFolders(DJI_FOLDERS, "last_dji_uri", emptyList())
        val old = _state.value.djiFolders.map { it.uri }
        clearSelection()
        _state.value = _state.value.copy(djiFolders = emptyList(), djiSource = "none", djiFiles = emptyList(), libraryRan = false, scanNote = null, isScanning = false)
        releaseUnused(old)
    }

    fun startSelection(key: String) {
        if (key.isEmpty()) return
        _selection.update { it + key }
    }

    fun toggleSelection(key: String) {
        _selection.update { if (key in it) it - key else it + key }
    }

    fun toggleGroupSelection(keys: List<String>) {
        if (keys.isEmpty()) return
        val keySet = keys.toSet()
        _selection.update { sel ->
            if (keys.all { it in sel }) sel - keySet else sel + keySet
        }
    }

    fun selectAllVisible() {
        _selection.value = _state.value.files.mapTo(HashSet()) { it.key }
    }

    fun clearSelection() {
        _selection.value = emptySet()
    }

    fun libraryMessageShown() {
        _state.update { it.copy(libraryMessage = null) }
    }

    fun uploadSelected(targets: List<UploadTarget>? = null, deleteAfterOverride: Boolean? = null) {
        val sel = _selection.value
        if (sel.isEmpty()) return
        val chosen = _state.value.files.filter { it.key in sel }
        if (chosen.isEmpty()) return
        clearSelection()
        startUpload(only = chosen, targets = targets, deleteAfterOverride = deleteAfterOverride)
    }

    fun retrySelected() {
        val sel = _selection.value
        if (sel.isEmpty()) return
        val pMap = _state.value.progressMap
        val chosen = _state.value.files.filter {
            it.key in sel && pMap[it.key]?.status in setOf(UploadStatus.ERROR, UploadStatus.CANCELLED)
        }
        if (chosen.isEmpty()) return
        clearSelection()
        retryFailed(only = chosen)
    }

    fun deleteSelectedOrKeys(keys: Set<String> = _selection.value) {
        if (_state.value.uploadRunning || keys.isEmpty()) return
        val targets = _state.value.djiFiles.filter { it.key in keys }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val deleted = mutableListOf<DjiFile>()
            val errors = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                for (f in targets) {
                    val err = if (f.file == null && f.uri == null) {
                        "Can't delete camera-only file ${f.displayName}"
                    } else {
                        runCatching { f.defaultSource(context).delete() }
                            .getOrElse { it.message ?: "Couldn't delete ${f.displayName}" }
                    }
                    if (err == null) deleted += f else errors += err
                }
            }
            if (deleted.isNotEmpty()) {
                val deletedKeys = deleted.mapTo(HashSet()) { it.key }
                (context.applicationContext as? com.gpic.android.GpicApp)?.imageLoader?.let { loader ->
                    deleted.forEach { f ->
                        com.gpic.android.data.thumb.evict(
                            loader, f.key, f.lastModified, f.thumbUri, f.cameraThumbPath, f.cameraStorage,
                        )
                    }
                }
                cleanupAll = cleanupAll.filter { it.key !in deletedKeys }
                _selection.update { it - deletedKeys }
                _state.update { st ->
                    val remaining = st.djiFiles.filter { it.key !in deletedKeys }
                    if (st.djiSource == "files") {
                        val remUris = remaining.mapNotNull { it.uri?.toString() }.toSet()
                        if (remUris.isEmpty()) prefs.edit().remove("last_dji_files").apply()
                        else prefs.edit().putStringSet("last_dji_files", remUris).apply()
                    }
                    st.copy(
                        djiFiles = remaining,
                        djiSource = if (st.djiSource == "files" && remaining.isEmpty()) "none" else st.djiSource,
                        cleanup = if (st.source == Source.CLEANUP) st.cleanup.copy(inFolder = cleanupAll.size) else st.cleanup,
                    )
                }
            }
            val msg = when {
                errors.isEmpty() -> "Deleted ${plural(deleted.size, "file")}"
                deleted.isEmpty() -> errors.first()
                else -> "Deleted ${deleted.size} of ${targets.size}: ${errors.first()}"
            }
            _state.update { it.copy(libraryMessage = msg) }
        }
    }

    suspend fun indexedMediaKeysFor(keys: Set<String>): List<String> = withContext(Dispatchers.IO) {
        val cred = credentialStore.getActiveCredential() ?: return@withContext emptyList()
        val targets = (_state.value.djiFiles + _state.value.cameraFiles)
            .distinctBy { it.key }
            .filter { it.key in keys }
        if (targets.isEmpty()) return@withContext emptyList()
        val index = com.gpic.android.data.albums.MediaIndex.forAccount(context, cred.accountId)
        val byUri = index.all().mapNotNull { m -> m.localUri?.let { it to m.mediaKey } }.toMap()
        val checked = com.gpic.android.data.cache.CheckedCache(context, cred.accountId)
        targets.mapNotNull { f ->
            val uriStr = f.thumbUri ?: f.uri?.toString()
            byUri[uriStr]
                ?: checked.find(f.key, f.sizeBytes, f.lastModified)
                    ?.takeIf { it != com.gpic.android.data.cache.CheckedCache.REJECTED }
        }.distinct()
    }

    fun addKeysToAlbum(keys: Set<String>, albumTitle: String) {
        val title = albumTitle.trim()
        if (title.isEmpty() || keys.isEmpty()) return
        val cred = credentialStore.getActiveCredential()
        if (cred == null) {
            _state.update { it.copy(libraryMessage = "Link Google Photos first") }
            return
        }
        viewModelScope.launch {
            val mediaKeys = indexedMediaKeysFor(keys)
            if (mediaKeys.isEmpty()) {
                _state.update { it.copy(libraryMessage = "Upload selected files first to add them to an album") }
                return@launch
            }
            val api = com.gpic.android.data.api.GooglePhotosApi(cred.authString, cred.language, accountId = cred.accountId)
            val index = com.gpic.android.data.albums.MediaIndex.forAccount(context, cred.accountId)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val batches = mediaKeys.chunked(250)
                    val albumKey = api.createAlbum(title, batches.first())
                    batches.drop(1).forEach { api.addMediaToAlbum(albumKey, it) }
                    index.markAlbum(mediaKeys, title)
                }
            }
            result.onSuccess {
                clearSelection()
                _state.update { it.copy(libraryMessage = "Created “$title” with ${plural(mediaKeys.size, "item")}") }
            }.onFailure { e ->
                _state.update { it.copy(libraryMessage = "Couldn't create album: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    /** Scans every Phone / USB folder; [note] is what the last folder change did. */
    private fun scanDjiFolders(note: String? = null) {
        val folders = _state.value.djiFolders.map { it.uri }
        if (folders.isEmpty()) return
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _state.value = _state.value.copy(isScanning = true, scanError = null)
            try {
                val left = mutableListOf<String>()
                val unreadable = mutableListOf<Uri>()
                val files = com.gpic.android.util.Perf.log("folder scan") { scanner.listTrees(folders, recursive = true, left, unreadable).sortedBy { it.sizeBytes } }
                val lost = _state.value.djiFolders.filter { it.uri in unreadable }
                _state.value = _state.value.copy(
                    djiFiles = files,
                    libraryRan = false,
                    isScanning = false,
                    scanNote = listOfNotNull(
                        note,
                        lost.takeIf { it.isNotEmpty() }?.let { l -> "Can't read ${l.joinToString { it.label }} any more (removed, or access was revoked). Remove it and add it again." },
                        left.takeIf { it.isNotEmpty() }?.let { names ->
                            "Left out ${names.distinct().joinToString { "“$it”" }}: Google Photos doesn't accept stickers."
                        },
                    ).joinToString("\n").ifEmpty { null },
                    scanError = when {
                        lost.size == folders.size -> "Couldn't read the chosen folders"
                        files.isEmpty() -> "No photos or videos in ${if (folders.size == 1) "this folder" else "these folders"}"
                        else -> null
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(isScanning = false, scanError = e.message)
            }
        }
    }

    fun rescan() {
        if (_state.value.djiSource == "folder") scanDjiFolders()
    }

    fun rescanActive() {
        if (_state.value.uploadRunning) return
        when (_state.value.source) {
            Source.CLEANUP -> scanCleanup()
            Source.DEVICE -> when (_state.value.djiSource) {
                "folder" -> scanDjiFolders()
                "files" -> {
                    val uris = _state.value.djiFiles.mapNotNull { it.uri }
                    if (uris.isNotEmpty()) setDjiFileUris(uris, persist = false)
                }
            }
        }
    }

    fun selectSource(source: Source, restore: Boolean = true) {
        if (_state.value.uploadRunning || source == _state.value.source) return
        cleanupJob?.cancel()
        filterJob?.cancel()
        scanJob?.cancel()
        clearSelection()
        _state.update {
            it.copy(source = source, djiFiles = emptyList(), libraryRan = false, djiSource = "none",
                isScanning = false, scanError = null, cleanup = it.cleanup.copy(progress = null, error = null))
        }
        if (restore) {
            when (source) {
                Source.DEVICE -> restoreDeviceSelection()
                Source.CLEANUP -> scanCleanup()
            }
        }
    }

    private fun loadTypeFilter(): Set<MediaKind> =
        prefs.getStringSet("type_filter", null)
            ?.mapNotNull { runCatching { MediaKind.valueOf(it) }.getOrNull() }?.toSet()
            ?.takeIf { it.isNotEmpty() } ?: MediaKind.entries.toSet()

    /** Turn one file type on or off; the last one left stays on (an empty filter would upload nothing). */
    fun toggleType(kind: MediaKind) {
        val now = _state.value.typeFilter.let { if (kind in it) it - kind else it + kind }
        if (now.isEmpty()) return
        prefs.edit().putStringSet("type_filter", now.mapTo(HashSet()) { it.name }).apply()
        _state.update { it.copy(typeFilter = now) }
    }

    fun selectAllTypes() {
        val all = MediaKind.entries.toSet()
        if (_state.value.typeFilter == all) return
        prefs.edit().putStringSet("type_filter", all.mapTo(HashSet()) { it.name }).apply()
        _state.update { it.copy(typeFilter = all) }
    }

    // ---- free up space ---------------------------------------------------------------------------

    private fun loadCleanupPrefs(): CleanupState {
        val unit = runCatching { AgeUnit.valueOf(prefs.getString("cleanup_unit", null) ?: "") }.getOrDefault(AgeUnit.MONTHS)
        return CleanupState(
            folders = loadFolders(CLEANUP_FOLDERS, legacy = "cleanup_uri"),
            rule = AgeRule(prefs.getInt("cleanup_amount", 6).coerceIn(1, AgeRule.MAX_AMOUNT), unit),
            recursive = prefs.getBoolean("cleanup_recursive", true),
        )
    }

    fun addCleanupFolder(uri: Uri) = viewModelScope.launch {
        if (_state.value.uploadRunning) return@launch
        scanner.takePersistablePermission(uri)
        val label = withContext(Dispatchers.IO) { scanner.folderLabel(uri) }
        val (folders, note) = addFolder(_state.value.cleanup.folders, uri, _state.value.cleanup.recursive, label)
        val dropped = (_state.value.cleanup.folders.map { it.uri } + uri) - folders.mapTo(HashSet()) { it.uri }
        saveFolders(CLEANUP_FOLDERS, "cleanup_uri", folders)
        cleanupAll = emptyList()
        setCleanup { it.copy(folders = folders) }
        releaseUnused(dropped)
        scanCleanup(note)
    }

    fun removeCleanupFolder(uri: Uri) {
        if (_state.value.uploadRunning) return
        val folders = _state.value.cleanup.folders.filter { it.uri != uri }
        saveFolders(CLEANUP_FOLDERS, "cleanup_uri", folders)
        cleanupAll = emptyList()
        setCleanup { it.copy(folders = folders, note = null, error = null, inFolder = 0) }
        releaseUnused(listOf(uri))
        if (folders.isEmpty()) {
            filterJob?.cancel()
            cleanupJob?.cancel()
            setCleanup { it.copy(progress = null) }
            setList(emptyList())
        } else {
            scanCleanup()
        }
    }

    fun setCleanupRule(rule: AgeRule) {
        // At least 1: "older than 0 days" would select (and delete) everything.
        val r = rule.copy(amount = rule.amount.coerceIn(1, AgeRule.MAX_AMOUNT))
        val prev = _state.value.cleanup.rule
        if (r == prev) return
        prefs.edit().putInt("cleanup_amount", r.amount).putString("cleanup_unit", r.unit.name).apply()
        _state.update { it.copy(cleanup = it.cleanup.copy(rule = r)) }
        filterCleanup(debounceMs = if (r.amount != prev.amount) CLEANUP_FILTER_DEBOUNCE_MS else 0L)
    }

    fun setCleanupRecursive(on: Boolean) {
        prefs.edit().putBoolean("cleanup_recursive", on).apply()
        _state.update { it.copy(cleanup = it.cleanup.copy(recursive = on)) }
        scanCleanup()
    }

    /** List the folders, then apply the age filter. [note] is what the last folder change did. */
    fun scanCleanup(note: String? = null) {
        if (_state.value.uploadRunning) return
        val picked = _state.value.cleanup.folders
        if (picked.isEmpty()) return
        val recursive = _state.value.cleanup.recursive
        filterJob?.cancel()
        cleanupJob?.cancel()
        cleanupJob = viewModelScope.launch {
            cleanupListing = true
            setCleanup { it.copy(progress = "Listing ${it.folderNames}…", error = null, note = note) }
            try {
                val unreadable = mutableListOf<Uri>()
                cleanupAll = com.gpic.android.util.Perf.log("cleanup scan") { scanner.listTrees(picked.map { it.uri }, recursive, unreadable = unreadable) }
                cleanupListing = false
                val lost = picked.filter { it.uri in unreadable }
                if (lost.size == picked.size) throw SecurityException("no folder readable")
                setCleanup { it.copy(inFolder = cleanupAll.size, note = listOfNotNull(note, lost.takeIf { l -> l.isNotEmpty() }?.let { l ->
                    "Can't read ${l.joinToString { f -> f.label }} any more (removed, or access was revoked). Remove it and add it again."
                }).joinToString("\n").ifEmpty { null }) }
                applyAgeFilter()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("HomeViewModel", "cleanup scan failed", e)
                cleanupAll = emptyList()
                setCleanup { it.copy(progress = null, inFolder = 0, error = if (e is SecurityException) "Lost access to ${if (picked.size == 1) "the folder" else "the folders"}. Remove and add ${if (picked.size == 1) "it" else "them"} again." else "Couldn't read the folder: ${e.message}") }
                setList(emptyList())
            } finally {
                cleanupListing = false
            }
        }
    }

    private fun filterCleanup(debounceMs: Long = CLEANUP_FILTER_DEBOUNCE_MS) {
        if (_state.value.uploadRunning || _state.value.cleanup.folders.isEmpty() || cleanupListing) return
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            applyAgeFilter()
        }
    }

    private suspend fun applyAgeFilter() {
        val cutoff = _state.value.cleanup.rule.cutoffMs()
        val all = cleanupAll
        val toRead = all.filter { it.isPhoto && needsExif(it.lastModified, cutoff) && exifCache[it.key] == null }
        if (toRead.isNotEmpty()) com.gpic.android.util.Perf.log("cleanup EXIF dates for ${toRead.size}") { withContext(Dispatchers.IO) {
            // A few readers at once: each read is mostly waiting on storage/IPC.
            val done = java.util.concurrent.atomic.AtomicInteger()
            coroutineScope {
                toRead.chunked((toRead.size + EXIF_READERS - 1) / EXIF_READERS).forEach { part ->
                    launch {
                        for (f in part) {
                            val n = done.incrementAndGet()
                            if (n % 25 == 1) setCleanup { it.copy(progress = "Reading photo dates $n of ${toRead.size}…") }
                            kotlinx.coroutines.yield() // cancellable when the age changes mid-read
                            exifCache[f.key] = scanner.exifTakenMs(f) ?: -1L
                        }
                    }
                }
            }
        } }
        val old = all.mapNotNull { f ->
            val taken = takenMs(f.lastModified, exifCache[f.key]?.takeIf { it > 0 })
            if (isOlderThan(taken, cutoff)) f.copy(takenMs = taken) else null
        }.sortedBy { it.sizeBytes }
        setCleanup { it.copy(progress = null, cutoffMs = cutoff) }
        setList(old)
    }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

    /** Google Photos keeps the old GPS-less upload; there's no API call here to edit or remove it. */
    private fun staleCopiesNote(n: Int) =
        "${plural(n, "photo")} re-uploaded with location. The older ${if (n == 1) "copy" else "copies"} without it " +
            "(same date, no location) ${if (n == 1) "is" else "are"} still in Google Photos — delete ${if (n == 1) "it" else "them"} there."

    private fun setCleanup(f: (CleanupState) -> CleanupState) = _state.update { it.copy(cleanup = f(it.cleanup)) }

    private fun setList(files: List<DjiFile>) = _state.update {
        it.copy(djiFiles = files, djiSource = "cleanup", libraryRan = false)
    }

    /** After a free-up-space run: drop deleted files so the list (and a retry) only has what's left. */
    private fun finishCleanup(result: Map<String, FileProgress>) {
        val gone = result.values.filter { it.deleted }
        val goneKeys = gone.mapTo(HashSet()) { it.filePath }
        (context.applicationContext as? com.gpic.android.GpicApp)?.imageLoader?.let { loader ->
            _state.value.djiFiles.filter { it.key in goneKeys }.forEach { f ->
                com.gpic.android.data.thumb.evict(loader, f.key, f.lastModified, f.thumbUri, f.cameraThumbPath, f.cameraStorage)
            }
        }
        cleanupAll = cleanupAll.filter { it.key !in goneKeys }
        // totalFiles stays the batch size: the progress header reads "done / total" for the finished run.
        _state.update { st -> st.copy(djiFiles = st.djiFiles.filter { it.key !in goneKeys }) }
        val left = _state.value.files
        setCleanup { it.copy(inFolder = cleanupAll.size) }
        val freed = gone.sumOf { it.totalBytes }
        val relocated = result.values.count { it.staleKey != null }
        notice(listOfNotNull(
            when {
                gone.isEmpty() -> "Nothing was deleted from the phone — see each file below for why."
                left.isEmpty() -> "Freed ${formatSize(freed)}: deleted ${plural(gone.size, "backed-up file")} from the phone."
                else -> "Freed ${formatSize(freed)}: deleted ${plural(gone.size, "file")}. ${left.size} kept — see each file for why."
            },
            relocated.takeIf { it > 0 }?.let { staleCopiesNote(it) },
        ).joinToString("\n"))
    }

    /** Upload what failed or was cancelled in the last run (same source, targets, and delete rules). */
    fun retryFailed(only: List<DjiFile>? = null) {
        val pool = only ?: _state.value.runFiles.ifEmpty { _state.value.files }
        val failed = pool.filter {
            _state.value.progressMap[it.key]?.status in setOf(UploadStatus.ERROR, UploadStatus.CANCELLED)
        }
        if (failed.isEmpty()) return
        val lastTargets = lastRunTargets
        val prevResults = _state.value.targetResults
        val retryTargets = if (lastTargets.isNotEmpty() && prevResults.isNotEmpty()) {
            UploadManager.retryTargetsFor(lastTargets, failed, prevResults)
        } else {
            lastTargets.ifEmpty {
                credentialStore.getActiveCredential()?.let { listOf(UploadTarget(it)) }.orEmpty()
            }
        }
        if (retryTargets.isEmpty()) return
        val retryKeys = retryTargets.flatMapTo(HashSet()) { it.fileKeys ?: failed.map { f -> f.key } }
        val filesToRetry = failed.filter { it.key in retryKeys }
        startUpload(
            filesToRetry,
            isCleanup = _state.value.runIsCleanup,
            targets = retryTargets,
            deleteAfterOverride = lastRunDeleteAfter,
        )
    }

    fun startCameraUpload(
        only: List<DjiFile>? = null,
        targets: List<UploadTarget>? = null,
        deleteAfterOverride: Boolean? = null,
    ) = startUpload(
        only ?: _state.value.cameraFilteredFiles,
        isCleanup = false,
        targets = targets,
        deleteAfterOverride = deleteAfterOverride,
    )

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun clearRunHistory() {
        runHistoryStore.clear()
        _runHistory.value = emptyList()
    }

    fun dismissUploadBar() {
        if (_state.value.uploadRunning) return
        uploadUiDismissed = true
        refreshUploadUiState()
    }

    private fun resetProgressTracking() {
        speedEstimator.reset()
        prevMonotonicBytes = 0L
    }

    private fun refreshUploadUiState(
        nowMs: Long = System.currentTimeMillis(),
        forceNotify: Boolean = false,
    ) {
        val st = _state.value
        val ui = buildUploadUiState(
            runFiles = st.runFiles,
            progressMap = st.progressMap,
            totalFiles = st.totalFiles,
            totalBytes = st.totalBytes,
            uploadRunning = st.uploadRunning,
            cancelling = st.cancelling,
            wasCancelled = st.wasCancelled,
            notice = st.notice,
            prevMonotonicBytes = prevMonotonicBytes,
            speedEstimator = speedEstimator,
            nowMs = nowMs,
            dismissed = uploadUiDismissed,
            targetResults = st.targetSummaries,
            activeTargetEmail = st.activeTargetEmail,
            runProgressMap = st.runProgressMap.ifEmpty { st.progressMap },
        )
        prevMonotonicBytes = ui.processedBytes
        _uploadUiState.value = ui

        if (st.uploadRunning) {
            val shouldNotify = forceNotify ||
                ui.phase != lastNotifiedPhase ||
                ui.doneCount != lastNotifiedDone ||
                ui.percent != lastNotifiedPercent ||
                nowMs - lastNotifyMs >= 1000L
            if (shouldNotify) {
                lastNotifyMs = nowMs
                lastNotifiedPhase = ui.phase
                lastNotifiedDone = ui.doneCount
                lastNotifiedPercent = ui.percent
                UploadService.update(context, ui)
            }
        }
    }

    fun startUpload(
        only: List<DjiFile>? = null,
        isCleanup: Boolean = _state.value.source == Source.CLEANUP,
        targets: List<UploadTarget>? = null,
        deleteAfterOverride: Boolean? = null,
    ) {
        if (_state.value.uploadRunning) return
        val files = (only ?: _state.value.files).sortedBy { it.sizeBytes }
        if (files.isEmpty()) return
        val activeTargets = targets?.takeIf { it.isNotEmpty() }
            ?: credentialStore.getActiveCredential()?.let { listOf(UploadTarget(it)) }
            ?: return
        lastRunTargets = activeTargets
        lastRunDeleteAfter = deleteAfterOverride
        val cfg = credentialStore.loadConfig()
        val effectiveDeleteAfter = deleteAfterOverride ?: cfg.deleteAfterUpload
        val fromCamera = files.any { it.cameraPath != null }
        val cleanupRun = !fromCamera && isCleanup
        val totalPlannedFiles = activeTargets.sumOf { t -> t.fileKeys?.let { keys -> files.count { it.key in keys } } ?: files.size }
        val totalPlannedBytes = activeTargets.sumOf { t ->
            t.fileKeys?.let { keys -> files.filter { it.key in keys }.sumOf { it.sizeBytes } } ?: files.sumOf { it.sizeBytes }
        }
        val initialSummaries = activeTargets.map { t ->
            val count = t.fileKeys?.let { keys -> files.count { it.key in keys } } ?: files.size
            TargetUploadSummary(
                accountId = t.credential.accountId,
                email = t.credential.email,
                totalFiles = count,
                isPending = true,
            )
        }
        val runStartedMs = System.currentTimeMillis()
        viewModelScope.launch {
            batchCancelled = false
            uploadUiDismissed = false
            lastNotifyMs = 0L
            lastNotifiedPhase = null
            lastNotifiedDone = -1
            lastNotifiedPercent = -1
            resetProgressTracking()
            _state.value = _state.value.copy(
                uploadRunning = true, cancelling = false, wasCancelled = false,
                progressMap = emptyMap(), runProgressMap = emptyMap(),
                targetResults = emptyList(), targetSummaries = initialSummaries, activeTargetEmail = null,
                runFiles = files, runIsCleanup = cleanupRun,
                libraryRan = if (fromCamera) _state.value.libraryRan else true,
                cameraRan = if (fromCamera) true else _state.value.cameraRan,
                totalFiles = totalPlannedFiles, totalBytes = totalPlannedBytes,
                completed = 0, failed = 0, skipped = 0, rejected = 0, relocated = 0, deleted = 0, notice = null,
            )
            refreshUploadUiState(forceNotify = true)
            UploadService.start(context)
            uiTickerJob?.cancel()
            uiTickerJob = launch {
                while (isActive) {
                    delay(UI_STATE_INTERVAL_MS)
                    refreshUploadUiState()
                }
            }
            try {
                when {
                    fromCamera && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                        uploadFromCamera(files, cfg, activeTargets, deleteAfter = effectiveDeleteAfter)
                    // Free up space always deletes what made it (never on a name-only match; see UploadManager).
                    cleanupRun -> finishCleanup(runUploads(files, cfg, activeTargets, deleteAfter = true))
                    else -> {
                        runUploads(files, cfg, activeTargets, deleteAfter = effectiveDeleteAfter)
                        val relocatedCount = _state.value.runProgressMap.values.count { it.staleKey != null }
                        if (relocatedCount > 0) notice(staleCopiesNote(relocatedCount))
                    }
                }
            } finally {
                uiTickerJob?.cancel()
                statsJob?.cancel()
                _state.value = _state.value.copy(
                    uploadRunning = false,
                    cancelling = false,
                    wasCancelled = _state.value.cancelling,
                    activeTargetEmail = null,
                )
                refreshUploadUiState()
                val finalUi = _uploadUiState.value
                if (finalUi.phase.isFinished && (finalUi.doneCount > 0 || finalUi.cancelled > 0 || finalUi.wasCancelled)) {
                    val finishedAt = System.currentTimeMillis()
                    val sourceLabel = when {
                        fromCamera -> "Camera"
                        cleanupRun -> "Free up space"
                        else -> "Library"
                    }
                    val entry = RunHistoryEntry(
                        id = "${runStartedMs}-${finalUi.totalFiles}",
                        timestampMs = finishedAt,
                        sourceLabel = sourceLabel,
                        targetEmails = activeTargets.map { it.credential.email },
                        totalFiles = finalUi.totalFiles,
                        totalBytes = finalUi.totalBytes,
                        uploaded = finalUi.uploaded,
                        alreadyThere = finalUi.alreadyThere,
                        skipped = finalUi.skipped,
                        rejected = finalUi.rejected,
                        failed = finalUi.failed,
                        cancelled = finalUi.cancelled,
                        deleted = finalUi.deleted,
                        wasCancelled = finalUi.wasCancelled,
                        durationMs = (finishedAt - runStartedMs).coerceAtLeast(0L),
                    )
                    _runHistory.value = runHistoryStore.record(entry)
                }
                UploadService.stop(context)
                // A cancel or a failure can leave a full or partial camera copy behind.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) refreshStaged()
            }
        }
    }

    /**
     * Upload [files] through UploadManager, mirroring its progress into UI state.
     * @param sourceFor null = files are local (phone, USB, or staged camera copies).
     * @return final per-file progress.
     */
    private suspend fun runUploads(
        files: List<DjiFile>,
        cfg: AppConfig,
        targets: List<UploadTarget>,
        sourceFor: ((DjiFile) -> MediaSource)? = null,
        deleteAfter: Boolean = cfg.deleteAfterUpload,
        batchDeleter: ((List<DjiFile>) -> Map<String, String?>)? = null,
    ): Map<String, FileProgress> = coroutineScope {
        resetProgressTracking()
        val mgr = UploadManager(
            context, targets,
            threads = cfg.uploadThreads,
            force = cfg.forceUpload,
            saver = cfg.saverMode,
            useQuota = cfg.useQuota,
            deleteAfter = deleteAfter,
            sourceFor = sourceFor ?: { it.defaultSource(context) },
            batchDeleter = batchDeleter,
        )
        uploadManager = mgr
        if (batchCancelled) mgr.cancel()
        fun syncFromManager() {
            val tracker = mgr.progress
            _state.value = _state.value.copy(
                progressMap = mgr.progressFlow.value,
                runProgressMap = mgr.runProgressFlow.value,
                targetSummaries = mgr.targetSummariesFlow.value,
                activeTargetEmail = mgr.activeTargetFlow.value,
                completed = tracker.completed,
                failed = tracker.failed,
                skipped = tracker.skipped,
                rejected = tracker.rejected,
                relocated = tracker.relocated,
                deleted = tracker.deleted,
            )
        }
        val job = launch { mgr.progressFlow.collect { syncFromManager() } }
        val targetJob = launch { mgr.targetSummariesFlow.collect { syncFromManager() } }
        // Morphe-style live CPU/RAM/network while uploading
        statsJob?.cancel()
        statsJob = launch {
            val collector = SystemStatsCollector(
                context,
                uploadedBytesProvider = {
                    try { mgr.totalBytesUploaded } catch (_: Exception) { 0L }
                }
            )
            collector.statsFlow().collect { s ->
                _state.value = _state.value.copy(systemStats = s)
            }
        }
        try {
            mgr.start(files)
        } finally {
            job.cancel()
            targetJob.cancel()
            statsJob?.cancel()
        }
        val finalSnapshot = mgr.progressFlow.value
        val tracker = mgr.progress
        _state.value = _state.value.copy(
            progressMap = finalSnapshot,
            runProgressMap = mgr.runProgressFlow.value,
            targetResults = mgr.targetResults,
            targetSummaries = mgr.targetSummariesFlow.value,
            activeTargetEmail = null,
            completed = tracker.completed,
            failed = tracker.failed,
            skipped = tracker.skipped,
            rejected = tracker.rejected,
            relocated = tracker.relocated,
            deleted = tracker.deleted,
        )
        finalSnapshot
    }

    // ---- camera over WiFi ------------------------------------------------------------------------

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun uploadFromCamera(
        files: List<DjiFile>,
        cfg: AppConfig,
        targets: List<UploadTarget>,
        deleteAfter: Boolean,
    ) {
        val link = cameraLink!!
        // Local copies from an earlier attempt: just upload them.
        if (files.all { it.file != null }) return finishStagedUpload(link, files, cfg, targets, deleteAfter)
        val sizedFiles = checkCameraSizes(link, files)
        val canStream = link.state.value is CameraState.Ready && link.hasInternet()
        val multiTarget = targets.size > 1
        if (cfg.cameraStream && canStream && !multiTarget) {
            notice("Streaming from the camera to Google Photos")
            val deleter: ((List<DjiFile>) -> Map<String, String?>)? = if (deleteAfter) {
                { eligible ->
                    notice("Deleting ${plural(eligible.size, "verified file")} from the camera…")
                    link.delete(eligible)
                }
            } else null
            val result = runUploads(
                sizedFiles,
                cfg,
                targets,
                sourceFor = { CameraHttpSource(link, it) { batchCancelled } },
                deleteAfter = deleteAfter,
                batchDeleter = deleter,
            )
            if (deleteAfter) {
                finishCameraDeletion(link, sizedFiles, result)
            }
            return
        }
        if (link.state.value !is CameraState.Ready) return notice("Camera disconnected — reconnect to download")
        if (cfg.cameraStream && multiTarget) {
            notice("Multi-account camera upload: downloading once before uploading to ${targets.size} accounts")
        } else if (cfg.cameraStream) {
            notice("No internet while on the camera's WiFi — downloading to the phone first instead")
        }
        val staged = stageFromCamera(link, sizedFiles) ?: return
        if (batchCancelled || staged.isEmpty()) return
        finishStagedUpload(link, staged, cfg, targets, deleteAfter)
    }

    fun disconnectCamera() {
        cameraLink?.disconnect()
        if (!_state.value.uploadRunning) {
            _state.update { it.copy(cameraFiles = emptyList(), cameraRan = false) }
        }
    }

    fun setCameraStream(stream: Boolean) {
        if (_state.value.uploadRunning) return
        credentialStore.saveConfig(credentialStore.loadConfig().copy(cameraStream = stream))
    }

    /**
     * The manifest's u32 size of a video over 4 GB can wrap (8 GB lists as 4 GB less), which would download
     * a truncated clip: confirm each video's size with the camera's HTTP server before transferring.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun checkCameraSizes(link: CameraLink, files: List<DjiFile>): List<DjiFile> = withContext(Dispatchers.IO) {
        val videos = files.count { it.file == null && it.cameraPath != null && it.isVideo }
        if (videos == 0) return@withContext files
        notice("Checking video sizes on the camera…")
        val out = files.map { f ->
            if (f.file != null || f.cameraPath == null || !f.isVideo || batchCancelled) f
            else f.copy(sizeBytes = link.fileSize(PathAddressing.byPath(f.cameraStorage, f.cameraPath), f.sizeBytes))
        }
        notice(null)
        val byKey = out.associateBy { it.key }
        _state.update { st -> st.copy(cameraFiles = st.cameraFiles.map { byKey[it.key] ?: it }) }
        out
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun finishStagedUpload(
        link: CameraLink,
        staged: List<DjiFile>,
        cfg: AppConfig,
        targets: List<UploadTarget>,
        deleteAfter: Boolean,
    ) {
        // Stay on camera WiFi only when we need to delete from the camera AND already have mobile-data internet.
        val stayConnectedForDelete = deleteAfter && link.state.value is CameraState.Ready && link.hasInternet()
        if (!stayConnectedForDelete) {
            // Leave the camera's WiFi so the phone can get back online (most phones can't do both).
            link.disconnect()
            notice("Downloaded ${staged.size} files. Waiting for internet…")
            if (!awaitInternet()) {
                _state.update { it.copy(cameraRan = false) }
                notice("No internet after leaving the camera's WiFi. Downloaded files are kept — tap Upload when online.")
                return
            }
        }
        notice(null)
        val result = if (stayConnectedForDelete) {
            runUploads(
                staged,
                cfg,
                targets,
                sourceFor = { f -> LocalFileSource(f, f.file!!, deleteFile = false) },
                deleteAfter = true,
                batchDeleter = { eligible ->
                    notice("Deleting ${plural(eligible.size, "verified file")} from the camera…")
                    link.delete(eligible)
                },
            )
        } else {
            runUploads(staged, cfg, targets, deleteAfter = false)
        }
        // Free phone storage for everything that made it to EVERY selected target; keep failures for a retry.
        // Refused files would only be refused again, so their downloads go too.
        val targetResults = _state.value.targetResults
        val done = staged.filter { file ->
            val expectedIds = targets
                .filter { it.fileKeys == null || file.key in it.fileKeys }
                .map { it.credential.accountId }
            if (targetResults.isNotEmpty() && expectedIds.isNotEmpty()) {
                expectedIds.all { id ->
                    val r = targetResults.firstOrNull { it.accountId == id }
                        ?.results?.firstOrNull { it.filePath == file.key }
                    r != null && (r.success || r.rejected)
                }
            } else {
                result[file.key]?.status in setOf(UploadStatus.COMPLETED, UploadStatus.SKIPPED, UploadStatus.REJECTED)
            }
        }
        stager().clean(done)
        refreshStaged()
        if (stayConnectedForDelete) {
            finishCameraDeletion(link, staged, result, extraCleaned = done)
        } else {
            val left = _state.value.cameraFiles.filter { f -> done.none { it.key == f.key } }
            _state.update { it.copy(cameraFiles = left) }
            val parts = buildList {
                if (deleteAfter && done.isNotEmpty()) {
                    add("Camera originals were kept because the phone left camera WiFi to reach the internet.")
                }
                if (left.isNotEmpty()) {
                    add("${left.size} files not uploaded yet; downloaded copies are kept for a retry.")
                }
            }
            if (parts.isNotEmpty()) notice(parts.joinToString(" "))
        }
    }

    /**
     * After a delete-enabled WiFi camera run: clean staged copies, evict deleted thumbnails,
     * sync the refreshed camera list, and surface a clear deletion summary.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun finishCameraDeletion(
        link: CameraLink,
        attempted: List<DjiFile>,
        result: Map<String, FileProgress>,
        extraCleaned: List<DjiFile> = emptyList(),
    ) {
        val deletedFiles = attempted.filter { result[it.key]?.deleted == true }
        val deletedKeys = deletedFiles.mapTo(HashSet()) { it.key }
        if (deletedFiles.isNotEmpty()) {
            stager().clean(deletedFiles)
            refreshStaged()
            (context.applicationContext as? com.gpic.android.GpicApp)?.imageLoader?.let { loader ->
                deletedFiles.forEach { f ->
                    com.gpic.android.data.thumb.evict(
                        loader, f.key, f.lastModified, f.thumbUri, f.cameraThumbPath, f.cameraStorage,
                    )
                }
            }
        }
        val cleanedKeys = (deletedFiles + extraCleaned).mapTo(HashSet()) { it.key }
        val refreshed = (link.state.value as? CameraState.Ready)?.files?.map(::toDjiFile)
        _state.update { st ->
            val updatedFiles = if (refreshed != null) {
                val stagedByKey = st.cameraFiles.filter { it.file != null && it.key !in cleanedKeys }.associateBy { it.key }
                refreshed.map { f ->
                    stagedByKey[f.key]?.let { prev -> f.copy(file = prev.file, thumbUri = prev.thumbUri) } ?: f
                }
            } else {
                st.cameraFiles.filter { it.key !in deletedKeys }
            }
            st.copy(cameraFiles = updatedFiles)
        }
        val deletedCount = deletedFiles.size
        val keptCount = attempted.size - deletedCount
        val summary = when {
            deletedCount > 0 && keptCount == 0 -> "$deletedCount deleted from camera"
            deletedCount > 0 && keptCount > 0 -> "$deletedCount deleted from camera • $keptCount kept"
            else -> "0 deleted from camera — see each file for why."
        }
        notice(summary)
    }

    private fun stagingDir() = File(context.getExternalFilesDir(null) ?: context.filesDir, "camera-staging")

    private fun stager() = CameraStager(stagingDir())

    /** Size of the camera downloads kept on the phone (nothing else lists them after a restart). */
    private fun refreshStaged() = viewModelScope.launch {
        val (count, bytes) = withContext(Dispatchers.IO) {
            val files = stager().filesOnDisk()
            files.size to files.sumOf { it.length() }
        }
        _state.update { it.copy(stagedCount = count, stagedBytes = bytes) }
    }

    /** Deletes the camera copies kept on the phone; the files themselves stay on the camera. */
    fun clearStagedDownloads() {
        if (_state.value.uploadRunning) return
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) { stager().clearAll() }
            _state.update { st ->
                st.copy(
                    // Still on the camera, just without a local copy: uploading again downloads them.
                    cameraFiles = st.cameraFiles.map { f -> if (f.file != null) f.copy(file = null, thumbUri = null) else f },
                    cameraRan = false,
                    stagedCount = 0,
                    stagedBytes = 0,
                    notice = if (freed > 0) "Freed ${formatSize(freed)}. The files are still on the camera." else "No downloaded camera copies to clear.",
                )
            }
        }
    }

    /** Download every file; returns local copies of the ones that completed, or null if it couldn't start. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun stageFromCamera(link: CameraLink, files: List<DjiFile>): List<DjiFile>? = withContext(Dispatchers.IO) {
        val stager = stager()
        val dir = stagingDir().apply { mkdirs() }
        val need = stager.bytesNeeded(files)
        val free = StatFs(dir.path).availableBytes
        if (need > free - FREE_SPACE_MARGIN) {
            _state.update { it.copy(cameraRan = false) }
            notice("Not enough space on the phone: need ${formatSize(need)}, ${formatSize(free)} free. Pick fewer files, clear the downloaded copies below, or use stream mode.")
            return@withContext null
        }
        resetProgressTracking()
        val tracker = ProgressTracker()
        files.forEach { tracker.addFile(it.key, it.sizeBytes, it.displayName) }
        fun emit() = _state.update { it.copy(progressMap = tracker.snapshot()) }
        emit()
        val staged = mutableListOf<DjiFile>()
        for ((i, f) in files.withIndex()) {
            if (batchCancelled) break
            val fp = tracker.get(f.key)
            fp.status = UploadStatus.DOWNLOADING
            notice("Downloading ${i + 1} of ${files.size} from the camera")
            emit()
            try {
                val local = stager.download(link, f, { batchCancelled }) { got ->
                    if (fp.trackUpload(got, f.sizeBytes)) emit()
                }
                fp.status = UploadStatus.QUEUED
                fp.message = "Downloaded"
                staged += f.copy(file = local, thumbUri = Uri.fromFile(local).toString())
            } catch (e: Exception) {
                fp.status = if (batchCancelled) UploadStatus.CANCELLED else UploadStatus.ERROR
                fp.message = "Download failed: ${e.message}"
                fp.error = e.message
                Log.w(CameraLink.TAG, "download failed ${f.displayName}: ${e.message}")
            }
            emit()
        }
        // Remember the local copies so a failed or cancelled upload can be retried without the camera.
        val stagedKeys = staged.associateBy { it.key }
        _state.update { st -> st.copy(cameraFiles = st.cameraFiles.map { stagedKeys[it.key] ?: it }) }
        refreshStaged()
        staged
    }

    /** Wait (up to ~90 s) for a validated internet connection, e.g. home WiFi coming back. */
    private suspend fun awaitInternet(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        repeat(90) {
            if (batchCancelled) return false
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true
            delay(1000)
        }
        return false
    }

    private fun notice(msg: String?) = _state.update { it.copy(notice = msg) }

    /** Fetches a camera thumbnail (`MISC/THM/...`) while connected; null on disconnect or unsupported API. */
    suspend fun fetchCameraThumb(file: DjiFile): ByteArray? {
        val path = file.cameraThumbPath ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return cameraLink?.fetchThumbBytes(file.cameraStorage, path)
    }

    /** Camera manifest record → list item. DJI names carry a local-time capture stamp. */
    private fun toDjiFile(f: CameraFile): DjiFile {
        val ms = runCatching {
            java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).parse(f.timestamp)?.time
        }.getOrNull() ?: f.mtimeEpoch.takeIf { it > 0 }?.times(1000L) ?: 0L
        return DjiFile(
            displayName = f.name,
            sizeBytes = f.sizeBytes,
            lastModified = ms,
            cameraPath = f.path,
            cameraStorage = f.storage,
            cameraHandle = f.handle,
            cameraCmdHandle = f.cmdHandle,
            takenMs = ms,
            durationMs = f.durationSec * 1000L,
            group = f.path.substringBeforeLast('/', "").ifEmpty { null },
            cameraThumbPath = f.thumbPath.takeIf { it.isNotBlank() },
        )
    }

    /** Requests cancellation; [HomeUiState.uploadRunning] clears once the workers have stopped. */
    fun cancelUpload() {
        if (!_state.value.uploadRunning) return
        batchCancelled = true
        uploadManager?.cancel()
        _state.value = _state.value.copy(cancelling = true)
        refreshUploadUiState(forceNotify = true)
    }

    override fun onCleared() {
        batchCancelled = true
        scanJob?.cancel()
        cleanupJob?.cancel()
        filterJob?.cancel()
        uiTickerJob?.cancel()
        uploadManager?.cancel()
        cameraLink?.disconnect()
        UploadService.stop(context)
    }

    companion object {
        private const val FREE_SPACE_MARGIN = 200L * 1024 * 1024
        private const val DJI_FOLDERS = "dji_folders"
        private const val CLEANUP_FOLDERS = "cleanup_folders"
        private const val UI_STATE_INTERVAL_MS = 250L
        private const val CLEANUP_FILTER_DEBOUNCE_MS = 350L
    }
}

private const val EXIF_READERS = 4
