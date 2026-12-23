package com.gpic.android.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gpic.android.R
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.progress.ErrorGroup
import com.gpic.android.data.progress.TargetUploadSummary
import com.gpic.android.data.progress.UploadFileItem
import com.gpic.android.data.progress.UploadRunPhase
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.progress.UploadUiState
import com.gpic.android.data.progress.computeDisplayProgress
import com.gpic.android.data.progress.formatCopiedErrorsMessage
import com.gpic.android.data.progress.pinnedBarActionText
import com.gpic.android.data.progress.usesErrorContrast
import com.gpic.android.ui.screens.home.CountChip
import com.gpic.android.ui.screens.home.FileThumb
import com.gpic.android.ui.screens.home.GpicGradientProgressBar
import com.gpic.android.ui.screens.home.ListFilter
import com.gpic.android.ui.screens.home.ListFilterRow
import com.gpic.android.ui.screens.home.formatDate
import com.gpic.android.ui.theme.GpicBentoColors
import com.gpic.android.ui.theme.GpicBrandColors
import com.gpic.android.ui.theme.tabular
import com.gpic.android.util.formatSize

/**
 * Pinned upload status bar shown across shell tabs above the bottom NavigationBar
 * whenever a run is active or until a completed run is dismissed.
 */
@Composable
fun PinnedUploadStatusBar(
    state: UploadUiState,
    canRetry: Boolean = true,
    onOpenSheet: () -> Unit,
    onRetry: () -> Unit,
    onFixAccount: () -> Unit = {},
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.showBar) return

    val active = state.phase.isActive
    val hasFailures = usesErrorContrast(state.phase, state.failed)
    val containerColor = when {
        active -> MaterialTheme.colorScheme.surfaceContainerHigh
        hasFailures -> MaterialTheme.colorScheme.errorContainer
        else -> GpicBrandColors.emeraldContainer()
    }
    val contentColor = when {
        active -> MaterialTheme.colorScheme.onSurface
        hasFailures -> MaterialTheme.colorScheme.onErrorContainer
        else -> GpicBrandColors.onEmeraldContainer()
    }
    val actionColors = when {
        hasFailures -> ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer)
        !active -> ButtonDefaults.textButtonColors(contentColor = GpicBrandColors.onEmeraldContainer())
        else -> ButtonDefaults.textButtonColors()
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 2.dp,
        shadowElevation = 4.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenSheet)) {
            HorizontalDivider(color = GpicBrandColors.hairlineBorder())
            if (active) {
                val indeterminate = state.phase == UploadRunPhase.PREPARING || state.totalBytes <= 0L
                val telemetry = remember(state.phase, state.bytesPerSec, state.etaSeconds, state.doneCount, state.totalFiles, state.failed) {
                    buildTelemetryLine(state)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.phase == UploadRunPhase.PREPARING || state.phase == UploadRunPhase.CANCELLING) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(16.dp)
                                    .semantics { contentDescription = state.barSummary() },
                                strokeWidth = 2.dp,
                                color = GpicBrandColors.SapphireLight,
                            )
                        } else {
                            Icon(
                                Icons.Default.CloudUpload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = heroHeading(state),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (telemetry.isNotEmpty()) {
                                Text(
                                    text = telemetry,
                                    style = MaterialTheme.typography.labelSmall.tabular(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (!indeterminate) {
                            Text(
                                text = "${state.percent}%",
                                style = MaterialTheme.typography.titleSmall.tabular(),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Icon(
                            Icons.Default.KeyboardArrowUp,
                            contentDescription = "Expand upload progress",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GpicGradientProgressBar(
                        progress = if (indeterminate) null else state.fraction,
                        height = 4.dp,
                        contentDescription = state.barSummary(),
                    )
                }
            } else {
                val secondaryAction = pinnedBarActionText(state.retryableCount, canRetry)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        if (hasFailures) Icons.Default.Error else Icons.Default.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (hasFailures) MaterialTheme.colorScheme.error else GpicBrandColors.emeraldAccent(),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = state.barSummary(),
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onOpenSheet,
                        colors = actionColors,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("Review")
                    }
                    if (secondaryAction != null) {
                        TextButton(
                            onClick = if (canRetry) onRetry else onFixAccount,
                            colors = actionColors,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(secondaryAction)
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Dismiss upload summary",
                            tint = contentColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Mintday-inspired Sage-Mint Pastel Bento upload hero card displayed at the top of the Library tab
 * during active or recent uploads. Features the 2.5D vault spot illustration, flying transfer
 * particles while uploading, rolling odometer counters for percentage/speed/ETA/counts, a
 * 10-segment spring pill meter, and inline status filter pills.
 */
@Composable
internal fun UploadTelemetryHeroCard(
    state: UploadUiState,
    listFilter: ListFilter,
    filterCounts: Map<ListFilter, Int>,
    canRetry: Boolean,
    onSelectFilter: (ListFilter) -> Unit,
    onOpenSheet: () -> Unit,
    onRetry: () -> Unit,
    onFixAccount: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.showBar) return

    val bento = GpicBentoColors.current
    val active = state.phase.isActive
    val hasFailures = usesErrorContrast(state.phase, state.failed)
    val (displayPercent, displayFraction) = computeDisplayProgress(state)
    val indeterminate = state.phase == UploadRunPhase.PREPARING || (active && state.totalBytes <= 0L)

    val bgBrush = if (hasFailures) {
        SolidColor(MaterialTheme.colorScheme.errorContainer)
    } else {
        bento.sageBrush
    }
    val inkColor = if (hasFailures) MaterialTheme.colorScheme.onErrorContainer else bento.sageInk
    val subtleInkColor = if (hasFailures) {
        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
    } else {
        bento.sageSubtleInk
    }
    val borderColor = if (hasFailures) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.38f)
    } else {
        bento.bentoBorder
    }
    val meterActiveColor = when {
        hasFailures -> MaterialTheme.colorScheme.error
        else -> bento.sageAccent
    }
    val meterTrackColor = if (hasFailures) {
        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.16f)
    } else {
        bento.sageMeterTrack
    }
    val telemetry = remember(
        state.phase,
        state.bytesPerSec,
        state.etaSeconds,
        state.processedBytes,
        state.totalBytes,
        state.doneCount,
        state.totalFiles,
        state.failed,
        state.uploaded,
        state.alreadyThere,
        state.skipped,
    ) {
        buildTelemetryLine(state)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush),
        ) {
            if (active) {
                FlyingTransferParticles(
                    active = true,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(end = 12.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenSheet),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                when {
                                    state.phase == UploadRunPhase.PREPARING || state.phase == UploadRunPhase.CANCELLING -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = inkColor,
                                        )
                                    }
                                    hasFailures -> {
                                        Icon(
                                            Icons.Default.Error,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    !active -> {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = bento.sageAccent,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = heroHeading(state),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = subtleInkColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RollingCounterText(
                                    text = if (indeterminate) "…" else "$displayPercent%",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = inkColor,
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = if (hasFailures) {
                                        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.12f)
                                    } else {
                                        bento.sageChipSurface
                                    },
                                ) {
                                    RollingCounterText(
                                        text = "${state.doneCount}/${state.totalFiles}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = inkColor,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                            }

                            if (telemetry.isNotEmpty()) {
                                RollingCounterText(
                                    text = telemetry,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = subtleInkColor,
                                )
                            }
                        }

                        Image(
                            painter = painterResource(id = R.drawable.spot_vault),
                            contentDescription = "Google Photos vault",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(72.dp),
                        )
                    }

                    SegmentedPillMeter(
                        progress = if (indeterminate) 0f else displayFraction,
                        segments = 10,
                        activeColor = meterActiveColor,
                        trackColor = meterTrackColor,
                        pillHeight = 12.dp,
                        indeterminate = indeterminate,
                        contentDescription = state.barSummary(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ListFilterRow(
                        selected = listFilter,
                        counts = filterCounts,
                        onSelect = onSelectFilter,
                        modifier = Modifier.weight(1f),
                    )
                    if (!active) {
                        val secondaryAction = pinnedBarActionText(state.retryableCount, canRetry)
                        if (secondaryAction != null) {
                            TextButton(
                                onClick = if (canRetry) onRetry else onFixAccount,
                                colors = ButtonDefaults.textButtonColors(contentColor = inkColor),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(secondaryAction, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Dismiss upload summary",
                                modifier = Modifier.size(18.dp),
                                tint = subtleInkColor,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun heroHeading(state: UploadUiState): String = when (state.phase) {
    UploadRunPhase.UPLOADING -> "Uploading to Google Photos"
    else -> phaseHeading(state)
}

private fun buildTelemetryLine(state: UploadUiState): String = when (state.phase) {
    UploadRunPhase.IDLE -> ""
    UploadRunPhase.PREPARING -> state.notice ?: "Preparing ${state.totalFiles} files…"
    UploadRunPhase.UPLOADING -> buildList {
        if (state.bytesPerSec > 0L) {
            add("${formatSize(state.bytesPerSec)}/s")
            state.etaSeconds?.takeIf { it > 0L }?.let { add("ETA ${formatEtaHero(it)}") }
        } else if (state.totalBytes > 0L) {
            add("${formatSize(state.processedBytes)} of ${formatSize(state.totalBytes)}")
        } else {
            add("${state.doneCount} of ${state.totalFiles} files")
        }
        if (state.failed > 0) add("${state.failed} failed")
    }.joinToString(" · ")
    UploadRunPhase.CANCELLING -> "Stopping active transfers…"
    UploadRunPhase.COMPLETE, UploadRunPhase.COMPLETE_WITH_ERRORS -> state.completionSummary()
}

private fun formatEtaHero(seconds: Long): String {
    if (seconds <= 0L) return ""
    if (seconds < 60L) return "${seconds}s"
    val totalMin = seconds / 60L
    if (totalMin < 60L) {
        val remSec = seconds % 60L
        return if (remSec == 0L) "${totalMin}m" else "${totalMin}m ${remSec}s"
    }
    val hours = totalMin / 60L
    val mins = totalMin % 60L
    return if (mins == 0L) "${hours}h" else "${hours}h ${mins}m"
}

@Composable
internal fun CancelUploadConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Stop, contentDescription = null) },
        title = { Text("Cancel upload?") },
        text = {
            Text(
                "Current file transfers will stop. Files already backed up stay in Google Photos, " +
                    "and resumable upload tokens are preserved so partial transfers can resume on retry.",
            )
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                onClick = onConfirm,
            ) {
                Text("Cancel upload")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Keep running") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadProgressSheet(
    state: UploadUiState,
    canRetry: Boolean,
    cameraConnected: Boolean,
    onFetchCameraThumb: suspend (DjiFile) -> ByteArray?,
    onCancel: () -> Unit,
    onRetryFailed: () -> Unit,
    onFixAccount: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var listFilter by rememberSaveable { mutableStateOf(ListFilter.ALL) }
    val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }
    val listState = rememberLazyListState()
    var confirmCancel by remember { mutableStateOf(false) }

    if (confirmCancel) {
        CancelUploadConfirmDialog(
            onConfirm = {
                confirmCancel = false
                onCancel()
            },
            onDismiss = { confirmCancel = false },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = phaseHeading(state),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    targetAccountSubtitle(state)?.let { acct ->
                        Text(
                            text = acct,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            OverallProgressHeader(state = state)

            UploadProgressCountsRow(state = state)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.phase.isActive) {
                    OutlinedButton(
                        onClick = { confirmCancel = true },
                        enabled = state.phase != UploadRunPhase.CANCELLING,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.phase == UploadRunPhase.CANCELLING) "Stopping transfers…" else "Cancel")
                    }
                } else if (state.retryableCount > 0 && canRetry) {
                    Button(
                        onClick = onRetryFailed,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retry failed (${state.retryableCount})")
                    }
                } else if (state.retryableCount > 0 && onFixAccount != null) {
                    Button(
                        onClick = {
                            onDismiss()
                            onFixAccount()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Fix account")
                    }
                }
                if (state.errorGroups.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { copyErrorsToClipboard(context, state) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy errors")
                    }
                }
            }

            val filteredItems = remember(state.items, listFilter) {
                state.items.filter { listFilter.matches(it.status) }
            }
            val filterCounts = remember(state.items) {
                ListFilter.entries.associateWith { f -> state.items.count { f.matches(it.status) } }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (state.targetResults.size > 1) {
                    item(key = "target-results") {
                        TargetResultsSummaryCard(targets = state.targetResults)
                    }
                }
                if (state.errorGroups.isNotEmpty()) {
                    item(key = "errors-header") {
                        Text(
                            text = "Grouped errors (${state.failed})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    items(state.errorGroups, key = { "err:${it.key}" }) { group ->
                        val expanded = expandedGroups[group.key] == true
                        ErrorGroupCard(
                            group = group,
                            expanded = expanded,
                            onToggle = { expandedGroups[group.key] = !expanded },
                        )
                    }
                }

                if (state.items.isNotEmpty()) {
                    item(key = "files-header") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Files (${state.items.size})",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            ListFilterRow(
                                selected = listFilter,
                                counts = filterCounts,
                                onSelect = { listFilter = it },
                            )
                        }
                    }
                    items(
                        items = filteredItems,
                        key = { "file:${it.key}" },
                        contentType = { "upload-file" },
                    ) { item ->
                        UploadSheetFileRow(
                            item = item,
                            onFetchCameraThumb = if (item.file.cameraThumbPath != null && cameraConnected) {
                                { onFetchCameraThumb(item.file) }
                            } else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun OverallProgressHeader(state: UploadUiState, modifier: Modifier = Modifier) {
    val (displayPercent, displayFraction) = computeDisplayProgress(state)
    val indeterminate = state.phase == UploadRunPhase.PREPARING || (state.phase.isActive && state.totalBytes <= 0L)
    val hasFailures = usesErrorContrast(state.phase, state.failed)
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${state.doneCount} of ${state.totalFiles} files",
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$displayPercent%",
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    fontWeight = FontWeight.Bold,
                    color = when {
                        hasFailures -> MaterialTheme.colorScheme.error
                        !state.phase.isActive -> GpicBrandColors.emeraldAccent()
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            GpicGradientProgressBar(
                progress = if (indeterminate) null else displayFraction,
                height = 6.dp,
                isError = hasFailures,
                contentDescription = phaseHeading(state),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatSize(state.processedBytes)} of ${formatSize(state.totalBytes)}",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (state.phase == UploadRunPhase.UPLOADING && state.bytesPerSec > 0L) {
                    val eta = state.etaSeconds?.takeIf { it > 0L }?.let { " · ETA ${formatEtaHero(it)}" } ?: ""
                    Text(
                        text = "${formatSize(state.bytesPerSec)}/s$eta",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = GpicBrandColors.emeraldAccent(),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            state.notice?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UploadProgressCountsRow(state: UploadUiState, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (state.uploaded > 0 || state.doneCount == 0) {
            CountChip(Icons.Default.CheckCircle, "${state.uploaded} uploaded", MaterialTheme.colorScheme.primary)
        }
        if (state.alreadyThere > 0) {
            CountChip(Icons.Default.Verified, "${state.alreadyThere} already there", MaterialTheme.colorScheme.secondary)
        }
        if (state.skipped > 0) {
            CountChip(Icons.Default.SkipNext, "${state.skipped} skipped", MaterialTheme.colorScheme.secondary)
        }
        if (state.rejected > 0) {
            CountChip(Icons.Default.Block, "${state.rejected} rejected", MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.failed > 0) {
            CountChip(Icons.Default.Error, "${state.failed} failed", MaterialTheme.colorScheme.error)
        }
        if (state.cancelled > 0) {
            CountChip(Icons.Default.Cancel, "${state.cancelled} cancelled", MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.deleted > 0) {
            val fromCamera = state.items.any { it.file.cameraPath != null }
            val deletedLabel = if (fromCamera) "${state.deleted} deleted from camera" else "${state.deleted} deleted"
            CountChip(Icons.Default.DeleteSweep, deletedLabel, MaterialTheme.colorScheme.secondary)
        }
        if (state.relocated > 0) {
            CountChip(Icons.Default.LocationOn, "${state.relocated} with location", MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
internal fun ErrorGroupCard(
    group: ErrorGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${group.title} (${group.count})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = group.sampleMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                        maxLines = if (expanded) 4 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.error.copy(alpha = 0.25f))
                    group.files.forEach { f ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = f.accountEmail?.let { "${f.fileName} · $it" } ?: f.fileName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                SelectionContainer {
                                    Text(
                                        text = f.error ?: f.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(
                                        ClipData.newPlainText(
                                            "gpic-error",
                                            "FAIL ${f.fileName}: ${f.error ?: f.message}",
                                        ),
                                    )
                                    Toast.makeText(context, "Error copied", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy error",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TargetResultsSummaryCard(
    targets: List<TargetUploadSummary>,
    modifier: Modifier = Modifier,
) {
    if (targets.isEmpty()) return
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Per-account results", style = MaterialTheme.typography.titleSmall)
            targets.forEachIndexed { idx, t ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AccountAvatar(email = t.email, isActive = t.isRunning, size = 28.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = t.email,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val summaryText = when {
                            t.isRunning -> buildList {
                                add("Uploading…")
                                if (t.uploaded > 0) add("${t.uploaded} uploaded")
                                if (t.skipped > 0) add("${t.skipped} skipped")
                                if (t.failed > 0) add("${t.failed} failed")
                            }.joinToString(" · ")
                            t.isPending -> "Pending (${t.totalFiles})"
                            else -> buildList {
                                if (t.uploaded > 0) add("${t.uploaded} uploaded")
                                if (t.skipped > 0) add("${t.skipped} skipped")
                                if (t.rejected > 0) add("${t.rejected} rejected")
                                if (t.failed > 0) add("${t.failed} failed")
                                if (t.cancelled > 0) add("${t.cancelled} cancelled")
                            }.ifEmpty { listOf("Done") }.joinToString(" · ")
                        }
                        Text(
                            text = summaryText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (t.failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!t.error.isNullOrBlank() && t.error != "Cancelled") {
                            Text(
                                text = t.error,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    when {
                        t.isRunning -> CircularProgressIndicator(
                            modifier = Modifier
                                .size(16.dp)
                                .semantics { contentDescription = "Uploading to ${t.email}" },
                            strokeWidth = 2.dp,
                        )
                        t.isPending -> Icon(
                            Icons.Default.HourglassTop,
                            contentDescription = "Pending",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        t.failed > 0 -> Icon(
                            Icons.Default.Error,
                            contentDescription = "Failed",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        t.cancelled > 0 -> Icon(
                            Icons.Default.Cancel,
                            contentDescription = "Cancelled",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = "Complete",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (idx < targets.lastIndex) {
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
internal fun UploadSheetFileRow(
    item: UploadFileItem,
    onFetchCameraThumb: (suspend () -> ByteArray?)?,
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(file = item.file, onFetchCameraThumb = onFetchCameraThumb)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.file.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(
                            item.accountEmail,
                            formatSize(item.file.sizeBytes),
                            item.file.takenMs.takeIf { it > 0 }?.let { "taken ${formatDate(it)}" },
                            item.detailLine,
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = if (item.status == UploadStatus.ERROR) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(6.dp))
                if (item.isActive) {
                    Text(
                        "${item.percentage.toInt()}%",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        fontWeight = FontWeight.SemiBold,
                        color = GpicBrandColors.emeraldAccent(),
                    )
                } else {
                    Icon(
                        when (item.status) {
                            UploadStatus.COMPLETED -> Icons.Default.CheckCircle
                            UploadStatus.SKIPPED -> Icons.Default.Verified
                            UploadStatus.ERROR -> Icons.Default.Error
                            UploadStatus.CANCELLED, UploadStatus.REJECTED -> Icons.Default.Block
                            else -> Icons.Default.HourglassTop
                        },
                        contentDescription = item.statusLabel,
                        modifier = Modifier.size(18.dp),
                        tint = when (item.status) {
                            UploadStatus.COMPLETED, UploadStatus.SKIPPED -> GpicBrandColors.emeraldAccent()
                            UploadStatus.ERROR -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (item.status == UploadStatus.ERROR) {
                    IconButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val acct = item.accountEmail?.let { "[$it] " }.orEmpty()
                            cm.setPrimaryClip(
                                ClipData.newPlainText(
                                    "gpic-error",
                                    "FAIL $acct${item.file.displayName} [${item.status}] ${item.rawMessage} (err=${item.error})",
                                ),
                            )
                            Toast.makeText(context, "Error copied", Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = "Copy error",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (item.isActive) {
                Spacer(Modifier.height(6.dp))
                GpicGradientProgressBar(
                    progress = (item.percentage / 100f).coerceIn(0f, 1f),
                    height = 4.dp,
                )
            }
        }
    }
}

internal fun phaseHeading(state: UploadUiState): String = when (state.phase) {
    UploadRunPhase.IDLE -> "Upload activity"
    UploadRunPhase.PREPARING -> "Preparing upload…"
    UploadRunPhase.UPLOADING -> "Uploading"
    UploadRunPhase.CANCELLING -> "Cancelling…"
    UploadRunPhase.COMPLETE -> if (state.wasCancelled) "Cancelled" else "Upload complete"
    UploadRunPhase.COMPLETE_WITH_ERRORS -> "Finished with errors"
}

internal fun targetAccountSubtitle(state: UploadUiState): String? = when {
    state.targetResults.size == 1 -> state.targetResults.first().email.takeIf { it.isNotBlank() }
    state.targetResults.size > 1 -> state.activeTargetEmail
        ?.takeIf { it.isNotBlank() }
        ?.let { "Uploading to $it (${state.targetResults.size} accounts)" }
        ?: "${state.targetResults.size} accounts"
    else -> state.activeTargetEmail?.takeIf { it.isNotBlank() }
}

internal fun copyErrorsToClipboard(context: Context, state: UploadUiState) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("gpic-errors", state.formatErrorsForClipboard()))
    Toast.makeText(context, formatCopiedErrorsMessage(state.failed), Toast.LENGTH_LONG).show()
}
