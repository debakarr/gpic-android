package com.gpic.android.ui.screens.activity

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gpic.android.camera.CameraState
import com.gpic.android.ui.components.SystemStatsCard
import com.gpic.android.ui.screens.home.FileRow
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.ListFilter
import com.gpic.android.ui.screens.home.ProgressSection
import com.gpic.android.ui.screens.home.ScrollToTopFab
import com.gpic.android.ui.screens.home.copyUploadErrors
import com.gpic.android.ui.screens.home.plural
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    vm: HomeViewModel,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val busy = state.uploadRunning

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    val toTop: () -> Unit = { scope.launch { listState.animateScrollToItem(0) } }
    var statsExpanded by rememberSaveable { mutableStateOf(true) }
    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }

    val hasProgress = busy || state.progressMap.isNotEmpty() || state.completed > 0 ||
        state.failed > 0 || state.skipped > 0 || state.rejected > 0 || state.notice != null
    val retryable = if (state.progressMap.isNotEmpty()) {
        state.runFiles.count { ListFilter.FAILED.matches(state.progressMap[it.key]?.status) }
    } else 0

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Activity")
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
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScrollToTopFab(visible = scrolledDown, onClick = toTop)
                if (!busy && state.hasAuth && state.authProblem == null && retryable > 0) {
                    ExtendedFloatingActionButton(
                        onClick = { vm.retryFailed() },
                        icon = { Icon(Icons.Default.Refresh, null) },
                        text = { Text("Retry ${plural(retryable, "file")}") },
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
            if (!hasProgress && state.systemStats == null) {
                item(key = "empty") {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(
                            Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Default.CloudDone,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text("No upload activity yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Start an upload from Library or Camera to track live progress, counts, errors, and device stats here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (hasProgress) {
                item(key = "progress") {
                    ProgressSection(
                        state = state,
                        onCancel = { vm.cancelUpload() },
                        onCopyErrors = { copyUploadErrors(context, state) },
                    )
                }
            }

            if (busy || state.systemStats != null) {
                item(key = "stats") {
                    SystemStatsCard(
                        stats = state.systemStats,
                        doneCount = state.completed + state.failed + state.skipped + state.rejected,
                        totalFiles = state.totalFiles,
                        isUploading = busy,
                        expanded = statsExpanded,
                        onToggle = { statsExpanded = !statsExpanded },
                    )
                }
            }

            if (state.runFiles.isNotEmpty() && state.progressMap.isNotEmpty()) {
                val counts = ListFilter.entries.associateWith { f ->
                    state.runFiles.count { f.matches(state.progressMap[it.key]?.status) }
                }
                item(key = "run-files-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Files (${state.runFiles.size})", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ListFilter.entries.forEach { f ->
                                FilterChip(
                                    selected = listFilter == f,
                                    onClick = { listFilter = f },
                                    label = { Text("${f.label} ${counts[f]}") },
                                )
                            }
                        }
                    }
                }
                val cameraConnected = state.camera is CameraState.Ready
                val toShow = state.runFiles.filter { listFilter.matches(state.progressMap[it.key]?.status) }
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
}
