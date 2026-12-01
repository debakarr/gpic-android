package com.gpic.android.ui.screens.home

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.gpic.android.GpicApp
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.dji.MediaKind
import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.thumb.ThumbRequest
import com.gpic.android.data.thumb.isRawOrUnsupported
import com.gpic.android.data.thumb.isVideoName
import com.gpic.android.util.formatSize

internal fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.ACCESS_MEDIA_LOCATION,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.ACCESS_MEDIA_LOCATION,
    )
    else -> emptyArray() // nothing is redacted before Android 10
}

internal fun formatDate(ms: Long): String =
    if (ms <= 0) "—" else java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(ms))

internal fun formatVideoDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSec = durationMs / 1000L
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

internal fun plural(n: Int, word: String): String = if (n == 1) "1 $word" else "$n ${word}s"

/** Requests notification permission if needed on Android 13+, then invokes [onStart]. */
@Composable
internal fun rememberStartUpload(onStart: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onStart() }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else onStart()
    }
}

@Composable
internal fun ScrollToTopFab(visible: Boolean, onClick: () -> Unit) {
    AnimatedVisibility(visible = visible, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        SmallFloatingActionButton(onClick = onClick) {
            Icon(Icons.Default.KeyboardArrowUp, "Go to top")
        }
    }
}

/** The picked folders, each with how many files it holds and a remove button. */
@Composable
internal fun FolderList(
    folders: List<PickedFolder>,
    counts: Map<String?, Int>,
    enabled: Boolean,
    onRemove: (Uri) -> Unit,
) {
    if (folders.isEmpty()) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(vertical = 4.dp)) {
            folders.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(f.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    counts[f.label]?.let { Text(plural(it, "file"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton(onClick = { onRemove(f.uri) }, enabled = enabled) { Icon(Icons.Default.Close, "Remove ${f.label}", Modifier.size(18.dp)) }
                }
            }
        }
    }
}

/** File-list view after an upload starts. */
internal enum class ListFilter(val label: String) {
    ALL("All"), ACTIVE("Not done"), FAILED("Failed");

    fun matches(status: UploadStatus?): Boolean = when (this) {
        ALL -> true
        ACTIVE -> status !in setOf(UploadStatus.COMPLETED, UploadStatus.SKIPPED, UploadStatus.REJECTED, UploadStatus.ERROR, UploadStatus.CANCELLED)
        FAILED -> status == UploadStatus.ERROR || status == UploadStatus.CANCELLED
    }
}

@Composable
internal fun TypeFilterRow(
    files: List<DjiFile>,
    typeFilter: Set<MediaKind>,
    enabled: Boolean,
    onToggle: (MediaKind) -> Unit,
    showAllChip: Boolean = false,
    onSelectAll: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val counts = remember(files) { files.groupingBy { it.kind }.eachCount() }
    val allSelected = typeFilter.size == MediaKind.entries.size
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showAllChip && onSelectAll != null) {
            FilterChip(
                selected = allSelected,
                onClick = onSelectAll,
                enabled = enabled,
                label = { Text(if (files.isEmpty()) "All" else "All ${files.size}") },
                leadingIcon = if (allSelected) {
                    { Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }
                } else null,
            )
        }
        MediaKind.entries.forEach { kind ->
            val on = kind in typeFilter
            val count = counts[kind] ?: 0
            FilterChip(
                selected = on,
                onClick = { onToggle(kind) },
                // The VM ignores switching off the last type (it would select nothing); keep it looking on.
                enabled = enabled,
                label = { Text(if (files.isEmpty()) kind.label else "${kind.label} $count") },
                leadingIcon = {
                    Icon(
                        if (on) Icons.Default.Check
                        else when (kind) { MediaKind.PHOTO -> Icons.Default.Image; MediaKind.RAW -> Icons.Default.RawOn; MediaKind.VIDEO -> Icons.Default.Videocam },
                        null, Modifier.size(18.dp),
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProgressSection(state: HomeUiState, onCancel: () -> Unit, onCopyErrors: () -> Unit) {
    val done = state.completed + state.failed + state.skipped + state.rejected
    // Byte-weighted: with smallest-first ordering a file count races ahead of the real transfer.
    val sentBytes = state.progressMap.values.sumOf { it.settledBytes }
    val totalBytes = state.progressMap.values.sumOf { it.totalBytes }.takeIf { it > 0 } ?: state.totalBytes
    val fraction = if (totalBytes > 0) (sentBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val heading = when {
        state.cancelling -> "Cancelling…"
        state.uploadRunning -> "Uploading"
        state.wasCancelled -> "Cancelled"
        state.failed > 0 -> "Finished with errors"
        else -> "Upload complete"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(heading, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("$done / ${state.totalFiles}", style = MaterialTheme.typography.titleMedium)
            }
            LinearProgressIndicator(progress = { if (state.uploadRunning) fraction else 1f }, modifier = Modifier.fillMaxWidth())
            if (state.uploadRunning) {
                Text("${formatSize(sentBytes)} of ${formatSize(totalBytes)}", style = MaterialTheme.typography.bodySmall)
            }
            state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.completed > 0 || done == 0) CountChip(Icons.Default.CheckCircle, "${state.completed} uploaded", MaterialTheme.colorScheme.primary)
                if (state.skipped > 0) CountChip(Icons.Default.Verified, "${state.skipped} already there", MaterialTheme.colorScheme.secondary)
                if (state.relocated > 0) CountChip(Icons.Default.LocationOn, "${state.relocated} re-uploaded with location", MaterialTheme.colorScheme.tertiary)
                if (state.deleted > 0) CountChip(Icons.Default.DeleteSweep, "${state.deleted} deleted from phone", MaterialTheme.colorScheme.secondary)
                if (state.rejected > 0) CountChip(Icons.Default.Block, "${state.rejected} not accepted by Google Photos", MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.failed > 0) CountChip(Icons.Default.Error, "${state.failed} failed", MaterialTheme.colorScheme.error)
            }
            if (state.uploadRunning) {
                OutlinedButton(onClick = onCancel, enabled = !state.cancelling, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Stop, null); Spacer(Modifier.width(8.dp))
                    Text(if (state.cancelling) "Stopping current transfers…" else "Cancel")
                }
            }
            if (state.failed > 0) {
                OutlinedButton(onClick = onCopyErrors, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text("Copy ${state.failed} errors")
                }
            }
        }
    }
}

internal fun copyUploadErrors(context: Context, state: HomeUiState) {
    val sb = StringBuilder()
    sb.append("GPic upload errors: ${state.completed} done, ${state.skipped} skipped, ${state.failed} failed of ${state.totalFiles}\n")
    state.progressMap.values.filter { it.status == UploadStatus.ERROR }.forEach { fp ->
        sb.append("FAIL ${fp.fileName} [${fp.status}] ${fp.message} (err=${fp.error})\n")
    }
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("gpic-errors", sb.toString()))
    Toast.makeText(context, "Copied ${state.failed} errors — paste it here", Toast.LENGTH_LONG).show()
}

@Composable
internal fun CountChip(icon: ImageVector, label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Composable
internal fun FileRow(
    file: DjiFile,
    prog: FileProgress?,
    onFetchCameraThumb: (suspend () -> ByteArray?)? = null,
) {
    val ctx = LocalContext.current
    val active = prog != null && prog.status in setOf(
        UploadStatus.PREPARING, UploadStatus.HASHING, UploadStatus.CHECKING,
        UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.COMMITTING,
        UploadStatus.DOWNLOADING,
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        // Compact rows: a long batch should fit ~12 per screen, not 8.
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(file = file, onFetchCameraThumb = onFetchCameraThumb)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(file.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    SelectionContainer {
                        Text(
                            listOfNotNull(
                                formatSize(file.sizeBytes),
                                file.takenMs.takeIf { it > 0 }?.let { "taken ${formatDate(it)}" },
                                prog?.detailLine ?: "Queued",
                            ).joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (prog?.status == UploadStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (prog != null) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        when (prog.status) {
                            UploadStatus.COMPLETED -> Icons.Default.CheckCircle
                            UploadStatus.SKIPPED -> Icons.Default.Verified
                            UploadStatus.ERROR -> Icons.Default.Error
                            UploadStatus.CANCELLED, UploadStatus.REJECTED -> Icons.Default.Block
                            UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.DOWNLOADING -> Icons.Default.CloudUpload
                            else -> Icons.Default.HourglassTop
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = when (prog.status) {
                            UploadStatus.COMPLETED -> MaterialTheme.colorScheme.primary
                            UploadStatus.SKIPPED -> MaterialTheme.colorScheme.secondary
                            UploadStatus.ERROR -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (active) {
                    Spacer(Modifier.width(4.dp))
                    Text("${prog.percentage.toInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                if (prog != null && prog.status == UploadStatus.ERROR) {
                    IconButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("gpic-error", "FAIL ${file.displayName} [${prog.status}] ${prog.message} (err=${prog.error})"))
                        Toast.makeText(ctx, "Error copied — paste it here", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy error")
                    }
                }
            }
            if (active) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { prog.percentage / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun FileThumb(
    file: DjiFile,
    onFetchCameraThumb: (suspend () -> ByteArray?)?,
) {
    val ctx = LocalContext.current
    val imageLoader = remember(ctx) { (ctx.applicationContext as? GpicApp)?.imageLoader }
    val thumbPx = with(LocalDensity.current) { 44.dp.roundToPx() }
    val thumbUri = file.thumbUri ?: file.file?.let { Uri.fromFile(it).toString() }
    val rawOrUnsupported = isRawOrUnsupported(file.displayName)
    val canLoad = imageLoader != null && !rawOrUnsupported && (thumbUri != null || file.cameraThumbPath != null)

    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (!canLoad) {
            ThumbPlaceholder(file)
        } else {
            val reqData = remember(
                file.key,
                file.displayName,
                thumbPx,
                file.lastModified,
                thumbUri,
                file.cameraThumbPath,
                file.cameraStorage,
                onFetchCameraThumb != null,
            ) {
                ThumbRequest(
                    key = file.key,
                    displayName = file.displayName,
                    sizePx = thumbPx,
                    modifiedMs = file.lastModified,
                    thumbUri = thumbUri,
                    cameraThumbPath = file.cameraThumbPath,
                    cameraStorage = file.cameraStorage,
                    fetchCameraThumb = onFetchCameraThumb,
                )
            }
            val request = remember(ctx, reqData, thumbPx) {
                ImageRequest.Builder(ctx)
                    .data(reqData)
                    .size(thumbPx)
                    .build()
            }
            SubcomposeAsyncImage(
                model = request,
                contentDescription = file.displayName,
                imageLoader = imageLoader,
                contentScale = ContentScale.Crop,
                loading = { ThumbPlaceholder(file) },
                error = { ThumbPlaceholder(file) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isVideoName(file.displayName)) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .size(14.dp),
            )
        }
    }
}

@Composable
internal fun ThumbPlaceholder(file: DjiFile) {
    when {
        isRawOrUnsupported(file.displayName) -> {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    if (file.extension in DjiFile.rawExtensions) Icons.Default.Camera else Icons.AutoMirrored.Filled.InsertDriveFile,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (file.extension.isNotEmpty()) {
                    Text(
                        file.extension.uppercase().take(4),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        isVideoName(file.displayName) -> {
            Icon(
                Icons.Default.Videocam,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        else -> {
            Icon(
                Icons.Default.Image,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
