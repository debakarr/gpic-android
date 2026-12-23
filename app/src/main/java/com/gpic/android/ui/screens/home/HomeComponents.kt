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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.gpic.android.ui.components.RollingCounterText
import com.gpic.android.ui.theme.GpicBentoColors
import com.gpic.android.ui.theme.GpicBrandColors
import com.gpic.android.ui.theme.tabular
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

/**
 * Sleek sapphire-to-emerald gradient linear progress indicator used across the pinned upload bar,
 * hero telemetry card, progress sheet, and camera transfer queue. Pass `progress = null` for
 * indeterminate states (preparing / unknown total bytes).
 */
@Composable
internal fun GpicGradientProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    isError: Boolean = false,
    contentDescription: String? = null,
) {
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }
    if (progress == null) {
        LinearProgressIndicator(
            modifier = semanticsModifier.fillMaxWidth().height(height).clip(CircleShape),
            color = if (isError) MaterialTheme.colorScheme.error else GpicBrandColors.SapphireLight,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
        )
    } else {
        val animated by animateFloatAsState(
            targetValue = progress.coerceIn(0f, 1f),
            label = "gpicProgress",
        )
        Box(
            modifier = semanticsModifier
                .fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(trackColor),
        ) {
            if (animated > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animated)
                        .clip(CircleShape)
                        .background(
                            if (isError) SolidColor(MaterialTheme.colorScheme.error)
                            else GpicBrandColors.ProgressGradient,
                        ),
                )
            }
        }
    }
}

/**
 * Mintday-inspired tactile pill upload CTA: Deep Forest Charcoal (`#14241E`) in Light mode and
 * Sage-Mint (`#CBE8A8`) in Dark mode, with spring press-scale feedback and rolling count pill.
 * Uses error styling for destructive cleanup actions.
 */
@Composable
internal fun GpicUploadFab(
    label: String,
    count: Int,
    sizeLabel: String? = null,
    icon: ImageVector = Icons.Default.CloudUpload,
    destructive: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bento = GpicBentoColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "uploadFabScale",
    )
    val containerColor = if (destructive) MaterialTheme.colorScheme.error else bento.ctaContainer
    val contentColor = if (destructive) MaterialTheme.colorScheme.onError else bento.ctaContent
    val badgeColor = if (destructive) {
        MaterialTheme.colorScheme.onError.copy(alpha = 0.22f)
    } else {
        bento.ctaBadgeContainer
    }
    val desc = buildString {
        append("$label $count")
        if (!sizeLabel.isNullOrBlank()) append(", $sizeLabel")
    }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 6.dp,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics { contentDescription = desc },
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
            )
            Surface(
                shape = CircleShape,
                color = badgeColor,
                contentColor = contentColor,
            ) {
                RollingCounterText(
                    text = "$count",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
internal fun ScrollToTopFab(visible: Boolean, onClick: () -> Unit) {
    AnimatedVisibility(visible = visible, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        SmallFloatingActionButton(
            onClick = onClick,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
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
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
    ) {
        Column(Modifier.padding(vertical = 4.dp)) {
            folders.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(f.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    counts[f.label]?.let {
                        Text(
                            plural(it, "file"),
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
internal fun ListFilterRow(
    selected: ListFilter,
    counts: Map<ListFilter, Int>,
    onSelect: (ListFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ListFilter.entries.forEach { f ->
            val isSelected = selected == f
            val count = counts[f] ?: 0
            val isFailedPill = f == ListFilter.FAILED && count > 0
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(f) },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    labelColor = if (isFailedPill) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    selectedContainerColor = if (isFailedPill) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = if (isFailedPill) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isSelected,
                    borderColor = GpicBrandColors.hairlineBorder(),
                    selectedBorderColor = if (isFailedPill) MaterialTheme.colorScheme.error.copy(alpha = 0.4f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                ),
                label = {
                    Text(
                        text = if (count > 0 || f == ListFilter.ALL) "${f.label} $count" else f.label,
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                },
            )
        }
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
    val chipShape = RoundedCornerShape(12.dp)
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
    )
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
                shape = chipShape,
                colors = chipColors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = enabled,
                    selected = allSelected,
                    borderColor = GpicBrandColors.hairlineBorder(),
                    selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                ),
                label = {
                    Text(
                        text = if (files.isEmpty()) "All" else "All ${files.size}",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                },
                leadingIcon = if (allSelected) {
                    { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }
                } else null,
            )
        }
        MediaKind.entries.forEach { kind ->
            val on = kind in typeFilter
            val count = counts[kind] ?: 0
            val kindIcon = when (kind) {
                MediaKind.PHOTO -> Icons.Default.Image
                MediaKind.RAW -> Icons.Default.RawOn
                MediaKind.VIDEO -> Icons.Default.Videocam
            }
            FilterChip(
                selected = on,
                onClick = { onToggle(kind) },
                // The VM ignores switching off the last type (it would select nothing); keep it looking on.
                enabled = enabled,
                shape = chipShape,
                colors = chipColors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = enabled,
                    selected = on,
                    borderColor = GpicBrandColors.hairlineBorder(),
                    selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                ),
                label = {
                    Text(
                        text = if (files.isEmpty()) kind.label else "${kind.label} $count",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    )
                },
                leadingIcon = { Icon(kindIcon, null, Modifier.size(16.dp)) },
            )
        }
    }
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, GpicBrandColors.hairlineBorder()),
    ) {
        // Compact rows: a long batch should fit ~12 per screen, not 8.
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(file = file, onFetchCameraThumb = onFetchCameraThumb)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(file.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    SelectionContainer {
                        Text(
                            listOfNotNull(
                                formatSize(file.sizeBytes),
                                file.takenMs.takeIf { it > 0 }?.let { "taken ${formatDate(it)}" },
                                prog?.detailLine ?: "Queued",
                            ).joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall.tabular(),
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
                            UploadStatus.COMPLETED, UploadStatus.SKIPPED -> GpicBrandColors.emeraldAccent()
                            UploadStatus.ERROR -> MaterialTheme.colorScheme.error
                            UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (active) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${prog.percentage.toInt()}%",
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        fontWeight = FontWeight.SemiBold,
                        color = GpicBrandColors.emeraldAccent(),
                    )
                }
                if (prog != null && prog.status == UploadStatus.ERROR) {
                    IconButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("gpic-error", "FAIL ${file.displayName} [${prog.status}] ${prog.message} (err=${prog.error})"))
                        Toast.makeText(ctx, "Error copied", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy error")
                    }
                }
            }
            if (active) {
                Spacer(Modifier.height(8.dp))
                GpicGradientProgressBar(progress = prog.percentage / 100f, height = 5.dp)
            }
        }
    }
}

@Composable
internal fun FileThumb(
    file: DjiFile,
    onFetchCameraThumb: (suspend () -> ByteArray?)?,
    size: Dp = 44.dp,
    cornerRadius: Dp = 8.dp,
) {
    val ctx = LocalContext.current
    val imageLoader = remember(ctx) { (ctx.applicationContext as? GpicApp)?.imageLoader }
    val thumbPx = with(LocalDensity.current) { size.roundToPx() }
    val thumbUri = file.thumbUri ?: file.file?.let { Uri.fromFile(it).toString() }
    val rawOrUnsupported = isRawOrUnsupported(file.displayName)
    val canLoad = imageLoader != null && !rawOrUnsupported && (thumbUri != null || file.cameraThumbPath != null)

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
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
