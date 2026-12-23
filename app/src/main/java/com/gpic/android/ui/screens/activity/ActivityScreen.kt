package com.gpic.android.ui.screens.activity

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gpic.android.camera.CameraState
import com.gpic.android.data.cache.RunHistoryEntry
import com.gpic.android.data.progress.UploadRunPhase
import com.gpic.android.data.progress.UploadUiState
import com.gpic.android.ui.components.CancelUploadConfirmDialog
import com.gpic.android.ui.components.ErrorGroupCard
import com.gpic.android.ui.components.OverallProgressHeader
import com.gpic.android.ui.components.RollingCounterText
import com.gpic.android.ui.components.SystemStatsCard
import com.gpic.android.ui.components.TargetResultsSummaryCard
import com.gpic.android.ui.components.UploadProgressCountsRow
import com.gpic.android.ui.components.UploadSheetFileRow
import com.gpic.android.ui.components.copyErrorsToClipboard
import com.gpic.android.ui.components.phaseHeading
import com.gpic.android.ui.components.targetAccountSubtitle
import com.gpic.android.ui.screens.home.HomeViewModel
import com.gpic.android.ui.screens.home.ListFilter
import com.gpic.android.ui.screens.home.ListFilterRow
import com.gpic.android.ui.screens.home.ScrollToTopFab
import com.gpic.android.ui.screens.home.plural
import com.gpic.android.ui.theme.GpicBentoColors
import com.gpic.android.ui.theme.tabular
import com.gpic.android.util.formatSize
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    vm: HomeViewModel,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
) {
    val state by vm.state.collectAsState()
    val uiState by vm.uploadUiState.collectAsState()
    val runHistory by vm.runHistory.collectAsState()
    val context = LocalContext.current
    val busy = uiState.phase.isActive

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    val toTop: () -> Unit = { scope.launch { listState.animateScrollToItem(0) } }
    var statsExpanded by rememberSaveable { mutableStateOf(false) }
    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }
    val expandedErrors = remember { mutableStateMapOf<String, Boolean>() }
    var confirmCancel by remember { mutableStateOf(false) }

    val hasProgress = uiState.phase != UploadRunPhase.IDLE
    val retryable = uiState.retryableCount
    val visibleHistory = remember(runHistory, hasProgress, uiState.phase) {
        if (hasProgress && uiState.phase.isFinished && runHistory.isNotEmpty()) runHistory.drop(1) else runHistory
    }
    val rhythm = remember(runHistory) { buildBackupRhythmWindow(runHistory) }
    var selectedDayIndex by rememberSaveable(rhythm.defaultSelectedIndex) {
        mutableIntStateOf(rhythm.defaultSelectedIndex)
    }
    val safeSelectedIndex = selectedDayIndex.coerceIn(0, rhythm.days.lastIndex)
    val selectedDayRunIds = rhythm.days[safeSelectedIndex].runIds

    if (confirmCancel) {
        CancelUploadConfirmDialog(
            onConfirm = {
                confirmCancel = false
                vm.cancelUpload()
            },
            onDismiss = { confirmCancel = false },
        )
    }

    Scaffold(
        contentWindowInsets = contentWindowInsets,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Activity")
                        if (busy) {
                            Text(
                                text = uiState.barSummary(),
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
            if (!hasProgress && state.notice != null) {
                item(key = "notice-banner") {
                    NoticeBannerCard(
                        notice = state.notice!!,
                        onDismiss = vm::clearNotice,
                    )
                }
            }

            if (!hasProgress && state.systemStats == null && visibleHistory.isEmpty()) {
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
                            Text(
                                "No upload activity yet",
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                "Start an upload from Library or Camera to track live progress, counts, errors, and device stats here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            if (hasProgress) {
                item(key = "progress") {
                    ActivityProgressCard(
                        uiState = uiState,
                        onCancel = { confirmCancel = true },
                        onCopyErrors = { copyErrorsToClipboard(context, uiState) },
                    )
                }
            }

            if (uiState.targetResults.size > 1) {
                item(key = "target-results") {
                    TargetResultsSummaryCard(targets = uiState.targetResults)
                }
            }

            if (uiState.errorGroups.isNotEmpty()) {
                item(key = "errors-header") {
                    Text(
                        text = "Grouped errors (${uiState.failed})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                items(uiState.errorGroups, key = { "err:${it.key}" }) { group ->
                    val expanded = expandedErrors[group.key] == true
                    ErrorGroupCard(
                        group = group,
                        expanded = expanded,
                        onToggle = { expandedErrors[group.key] = !expanded },
                    )
                }
            }

            if (busy || state.systemStats != null) {
                item(key = "stats") {
                    SystemStatsCard(
                        stats = state.systemStats,
                        doneCount = uiState.doneCount,
                        totalFiles = uiState.totalFiles,
                        isUploading = busy,
                        expanded = statsExpanded,
                        onToggle = { statsExpanded = !statsExpanded },
                    )
                }
            }

            if (hasProgress && uiState.items.isNotEmpty()) {
                val counts = ListFilter.entries.associateWith { f ->
                    uiState.items.count { f.matches(it.status) }
                }
                item(key = "run-files-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Files (${uiState.items.size})", style = MaterialTheme.typography.titleSmall)
                        ListFilterRow(
                            selected = listFilter,
                            counts = counts,
                            onSelect = { listFilter = it },
                        )
                    }
                }
                val cameraConnected = state.camera is CameraState.Ready
                val toShow = uiState.items.filter { listFilter.matches(it.status) }
                items(toShow, key = { it.key }) { item ->
                    UploadSheetFileRow(
                        item = item,
                        onFetchCameraThumb = if (item.file.cameraThumbPath != null && cameraConnected) {
                            { vm.fetchCameraThumb(item.file) }
                        } else null,
                    )
                }
            }

            if (runHistory.isNotEmpty()) {
                item(key = "backup-rhythm") {
                    BackupRhythmCard(
                        window = rhythm,
                        selectedIndex = safeSelectedIndex,
                        onSelectDay = { selectedDayIndex = it },
                    )
                }
            }

            if (visibleHistory.isNotEmpty()) {
                item(key = "history-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Recent runs",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = vm::clearRunHistory) {
                            Text("Clear")
                        }
                    }
                }
                items(visibleHistory, key = { "hist:${it.id}" }) { entry ->
                    RunHistoryCard(
                        entry = entry,
                        highlighted = entry.id in selectedDayRunIds,
                    )
                }
            }

            item(key = "fab-spacer") { Spacer(Modifier.height(80.dp)) }
        }
    }
}

@Composable
private fun NoticeBannerCard(
    notice: String,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Dismiss notice",
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun BackupRhythmCard(
    window: BackupRhythmWindow,
    selectedIndex: Int,
    onSelectDay: (Int) -> Unit,
) {
    val bento = GpicBentoColors.current
    val haptic = LocalHapticFeedback.current
    val selectedDay = window.days[selectedIndex.coerceIn(0, window.days.lastIndex)]
    val maxBarHeight = 96.dp
    val minBarHeight = 16.dp

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.dp, bento.bentoBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bento.skyBrush)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "YOUR BACKUP RHYTHM",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp,
                    color = bento.skySubtleInk,
                )
                Text(
                    text = selectedDay.fullDateLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = bento.skyInk,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RollingCounterText(
                        text = plural(selectedDay.backedUpCount, "file"),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = bento.skyInk,
                    )
                    if (selectedDay.totalBytes > 0L) {
                        Surface(
                            shape = CircleShape,
                            color = bento.skySelectedBar.copy(alpha = 0.72f),
                        ) {
                            RollingCounterText(
                                text = formatSize(selectedDay.totalBytes),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = bento.skyCobalt,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                Text(
                    text = "${plural(selectedDay.runCount, "run")} · ${selectedDay.sharePercent}% of 7-day total",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = bento.skySubtleInk,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                window.days.forEachIndexed { index, day ->
                    val isSelected = index == selectedIndex
                    val targetFraction = if (day.heightFraction > 0f) {
                        day.heightFraction.coerceIn(0.16f, 1f)
                    } else {
                        0f
                    }
                    val animatedHeightFrac by animateFloatAsState(
                        targetValue = targetFraction,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                        label = "rhythmBarHeight_$index",
                    )
                    val barScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.07f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        label = "rhythmBarScale_$index",
                    )
                    val barColor by animateColorAsState(
                        targetValue = when {
                            isSelected -> bento.skySelectedBar
                            day.backedUpCount > 0 -> bento.skyBar
                            else -> bento.skyBarMuted.copy(alpha = 0.55f)
                        },
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "rhythmBarColor_$index",
                    )
                    val haloColor by animateColorAsState(
                        targetValue = if (isSelected) bento.skyCobalt else Color.Transparent,
                        animationSpec = spring(stiffness = Spring.StiffnessMedium),
                        label = "rhythmHalo_$index",
                    )
                    val haloScale by animateFloatAsState(
                        targetValue = if (isSelected) 1f else 0.85f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        label = "rhythmHaloScale_$index",
                    )
                    val dayNumColor by animateColorAsState(
                        targetValue = if (isSelected) bento.skySelectedText else bento.skyInk,
                        label = "rhythmDayNum_$index",
                    )
                    val barHeight = minBarHeight + (maxBarHeight - minBarHeight) * animatedHeightFrac
                    val interaction = remember { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectDay(index)
                            }
                            .semantics {
                                selected = isSelected
                                contentDescription = "${day.fullDateLabel}, ${plural(day.backedUpCount, "file")} backed up"
                            }
                            .padding(vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(maxBarHeight),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(24.dp)
                                    .height(barHeight)
                                    .graphicsLayer {
                                        scaleX = barScale
                                        scaleY = barScale
                                    }
                                    .clip(CircleShape)
                                    .background(barColor)
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                width = 1.5.dp,
                                                color = bento.skyCobalt.copy(alpha = 0.48f),
                                                shape = CircleShape,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }

                        Text(
                            text = day.dayInitial,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = bento.skySubtleInk,
                        )

                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .graphicsLayer {
                                    scaleX = haloScale
                                    scaleY = haloScale
                                }
                                .clip(CircleShape)
                                .background(haloColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${day.dayNumber}",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = dayNumColor,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = bento.skySelectedBar.copy(alpha = 0.45f),
                ) {
                    Text(
                        text = window.rangeLabel,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        fontWeight = FontWeight.SemiBold,
                        color = bento.skyInk,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RunHistoryCard(
    entry: RunHistoryEntry,
    highlighted: Boolean = false,
) {
    val bento = GpicBentoColors.current
    val stamp = remember(entry.timestampMs) {
        if (entry.timestampMs <= 0L) ""
        else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.timestampMs))
    }
    val accounts = remember(entry.targetEmails) {
        when (entry.targetEmails.size) {
            0 -> ""
            1 -> entry.targetEmails.first()
            else -> "${entry.targetEmails.size} accounts"
        }
    }
    val meta = remember(entry.sourceLabel, accounts, entry.totalBytes, stamp) {
        listOfNotNull(
            entry.sourceLabel.takeIf { it.isNotBlank() },
            accounts.takeIf { it.isNotBlank() },
            formatSize(entry.totalBytes).takeIf { entry.totalBytes > 0L },
            stamp.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
    val containerColor by animateColorAsState(
        targetValue = if (highlighted) bento.skyHighlightSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        label = "runCardBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) bento.skyCobalt.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant,
        label = "runCardBorder",
    )
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = containerColor),
        border = BorderStroke(if (highlighted) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = entry.summaryLine(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (entry.failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (highlighted) {
                    Surface(
                        shape = CircleShape,
                        color = bento.skyCobalt.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = "Selected day",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = bento.skyCobalt,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ActivityProgressCard(
    uiState: UploadUiState,
    onCancel: () -> Unit,
    onCopyErrors: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column {
                Text(phaseHeading(uiState), style = MaterialTheme.typography.titleMedium)
                targetAccountSubtitle(uiState)?.let { acct ->
                    Text(
                        text = acct,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            OverallProgressHeader(state = uiState)
            UploadProgressCountsRow(state = uiState)
            if (uiState.phase.isActive) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = uiState.phase != UploadRunPhase.CANCELLING,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Stop, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (uiState.phase == UploadRunPhase.CANCELLING) "Stopping current transfers…" else "Cancel")
                }
            }
            if (uiState.errorGroups.isNotEmpty()) {
                OutlinedButton(onClick = onCopyErrors, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ContentCopy, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (uiState.failed == 1) "Copy 1 error" else "Copy ${uiState.failed} errors")
                }
            }
        }
    }
}
