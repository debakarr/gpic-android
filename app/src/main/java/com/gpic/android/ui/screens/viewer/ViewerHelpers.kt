package com.gpic.android.ui.screens.viewer

import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.UploadStatus
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Pure zoom/pan math and metadata formatting helpers for [ViewerScreen].
 */
object ViewerMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 5f
    const val DOUBLE_TAP_ZOOM = 2.5f
    const val ZOOM_EPSILON = 1.01f
    const val EDGE_EPSILON = 1f

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** Panning is consumed only when zoomed past 1× so HorizontalPager keeps horizontal swipes. */
    fun shouldConsumePan(scale: Float): Boolean = scale > ZOOM_EPSILON

    /**
     * Size of the image as rendered inside `(containerWidth, containerHeight)` with `ContentScale.Fit`.
     * Falls back to container dimensions when intrinsic image dimensions are unavailable.
     */
    fun fittedSize(
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
    ): Pair<Float, Float> {
        if (containerWidth <= 0f || containerHeight <= 0f) return 0f to 0f
        if (imageWidth <= 0f || imageHeight <= 0f) return containerWidth to containerHeight
        val fitScale = minOf(containerWidth / imageWidth, containerHeight / imageHeight)
        return (imageWidth * fitScale) to (imageHeight * fitScale)
    }

    fun maxOffset(
        scale: Float,
        containerWidth: Float,
        containerHeight: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
    ): Pair<Float, Float> {
        if (scale <= ZOOM_EPSILON || containerWidth <= 0f || containerHeight <= 0f) return 0f to 0f
        val (fittedW, fittedH) = fittedSize(containerWidth, containerHeight, imageWidth, imageHeight)
        val maxX = ((fittedW * scale - containerWidth) / 2f).coerceAtLeast(0f)
        val maxY = ((fittedH * scale - containerHeight) / 2f).coerceAtLeast(0f)
        return maxX to maxY
    }

    fun clampOffset(
        offsetX: Float,
        offsetY: Float,
        scale: Float,
        width: Float,
        height: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
    ): Pair<Float, Float> {
        val (maxX, maxY) = maxOffset(scale, width, height, imageWidth, imageHeight)
        val cx = if (maxX <= 0f) 0f else offsetX.coerceIn(-maxX, maxX)
        val cy = if (maxY <= 0f) 0f else offsetY.coerceIn(-maxY, maxY)
        return cx to cy
    }

    /**
     * Decides whether a zoomed image should consume a pan delta `(panX, panY)`.
     * Yields horizontal drags when already at the left/right zoomed edge (or when the image does
     * not overflow horizontally) so `HorizontalPager` can swipe between pages.
     */
    fun shouldConsumePan(
        scale: Float,
        panX: Float,
        panY: Float,
        offsetX: Float,
        width: Float,
        height: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
    ): Boolean {
        if (!shouldConsumePan(scale)) return false
        val (maxX, _) = maxOffset(scale, width, height, imageWidth, imageHeight)
        if (abs(panX) > abs(panY)) {
            if (maxX <= EDGE_EPSILON) return false
            if (panX > 0f && offsetX >= maxX - EDGE_EPSILON) return false
            if (panX < 0f && offsetX <= -maxX + EDGE_EPSILON) return false
        }
        return true
    }

    /**
     * Computes `(nextScale, nextOffsetX, nextOffsetY)` for a pinch/pan step around [centroidX], [centroidY].
     * Pass [Float.NaN] for centroid coordinates when unspecified to pan without a focal shift.
     */
    fun pinchTransformStep(
        currentScale: Float,
        offsetX: Float,
        offsetY: Float,
        zoomChange: Float,
        panX: Float,
        panY: Float,
        centroidX: Float,
        centroidY: Float,
        width: Float,
        height: Float,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
    ): Triple<Float, Float, Float> {
        val nextScale = clampScale(currentScale * zoomChange)
        if (!shouldConsumePan(nextScale)) return Triple(nextScale, 0f, 0f)
        val actualZoom = if (currentScale > 0f) nextScale / currentScale else 1f
        val (rawX, rawY) = if (centroidX.isFinite() && centroidY.isFinite() && width > 0f && height > 0f) {
            val cx = centroidX - width / 2f
            val cy = centroidY - height / 2f
            ((offsetX - cx) * actualZoom + cx + panX) to ((offsetY - cy) * actualZoom + cy + panY)
        } else {
            (offsetX + panX) to (offsetY + panY)
        }
        val (clampedX, clampedY) = clampOffset(rawX, rawY, nextScale, width, height, imageWidth, imageHeight)
        return Triple(nextScale, clampedX, clampedY)
    }

    /** Returns `(scale, offsetX, offsetY)` toggling between 1× and [targetScale] anchored at the tap point. */
    fun doubleTapTarget(
        currentScale: Float,
        tapX: Float,
        tapY: Float,
        width: Float,
        height: Float,
        targetScale: Float = DOUBLE_TAP_ZOOM,
        imageWidth: Float = 0f,
        imageHeight: Float = 0f,
    ): Triple<Float, Float, Float> {
        if (currentScale > ZOOM_EPSILON) return Triple(MIN_ZOOM, 0f, 0f)
        val s = clampScale(targetScale)
        if (width <= 0f || height <= 0f) return Triple(s, 0f, 0f)
        val dx = tapX - width / 2f
        val dy = tapY - height / 2f
        val (ox, oy) = clampOffset(-dx * (s - 1f), -dy * (s - 1f), s, width, height, imageWidth, imageHeight)
        return Triple(s, ox, oy)
    }
}

data class ViewerUploadActionState(
    val label: String,
    val isActive: Boolean,
    val isIndeterminate: Boolean,
    val isDone: Boolean,
    val isRejected: Boolean,
    val isFailed: Boolean,
    val canTap: Boolean,
)

object ViewerMetadata {
    private val iso6709Regex = Regex("""^([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""")

    fun formatDimensions(width: Int, height: Int): String? =
        if (width > 0 && height > 0) "$width × $height" else null

    /** EXIF orientations 5..8 rotate 90°/270° so visual width and height swap. */
    fun isOrientationSwapped(exifOrientation: Int): Boolean =
        exifOrientation in 5..8

    fun orientedDimensions(width: Int, height: Int, exifOrientation: Int): Pair<Int, Int> =
        if (isOrientationSwapped(exifOrientation)) height to width else width to height

    fun formatGps(lat: Double?, lon: Double?): String? {
        if (lat == null || lon == null) return null
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (abs(lat) < 1e-7 && abs(lon) < 1e-7) return null
        return String.format(Locale.US, "%.5f, %.5f", lat, lon)
    }

    /** Parses Android `METADATA_KEY_LOCATION` ISO 6709 string (e.g. `+37.7749-122.4194/`). */
    fun parseIso6709Location(raw: String?): Pair<Double, Double>? {
        val trimmed = raw?.trim() ?: return null
        val match = iso6709Regex.find(trimmed) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (abs(lat) < 1e-7 && abs(lon) < 1e-7) return null
        return lat to lon
    }

    fun effectiveCaptureMs(takenMs: Long, lastModifiedMs: Long): Long =
        takenMs.takeIf { it > 0L } ?: lastModifiedMs.takeIf { it > 0L } ?: 0L

    fun formatCaptureTime(takenMs: Long, lastModifiedMs: Long): String {
        val ms = effectiveCaptureMs(takenMs, lastModifiedMs)
        if (ms <= 0L) return "Unknown"
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
    }

    fun formatUploadStatus(progress: FileProgress?): String {
        if (progress == null) return "Not uploaded"
        return when (progress.status) {
            UploadStatus.PENDING, UploadStatus.QUEUED -> "Queued"
            UploadStatus.PREPARING -> "Preparing"
            UploadStatus.HASHING -> "Hashing"
            UploadStatus.CHECKING -> "Checking library"
            UploadStatus.DOWNLOADING -> "Downloading (${progress.percentage.toInt()}%)"
            UploadStatus.UPLOADING, UploadStatus.RESUMING -> "Uploading (${progress.percentage.toInt()}%)"
            UploadStatus.COMMITTING -> "Finishing upload"
            UploadStatus.COMPLETED -> "Uploaded"
            UploadStatus.SKIPPED -> "Already backed up"
            UploadStatus.REJECTED -> progress.error?.takeIf { it.isNotBlank() }?.let { "Rejected: $it" } ?: "Rejected by Google Photos"
            UploadStatus.ERROR -> progress.error?.takeIf { it.isNotBlank() }?.let { "Failed: $it" } ?: "Failed"
            UploadStatus.CANCELLED -> "Cancelled"
        }
    }

    fun mimeTypeFor(displayName: String, isVideo: Boolean): String {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic", "heif" -> "image/heic"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            "tif", "tiff" -> "image/tiff"
            "dng" -> "image/x-adobe-dng"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "3gp" -> "video/3gpp"
            "3g2" -> "video/3gpp2"
            else -> if (isVideo) "video/*" else "image/*"
        }
    }

    fun formatClock(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun uploadActionState(progress: FileProgress?, batchBusy: Boolean): ViewerUploadActionState {
        val status = progress?.status
        val isIndeterminate = status in setOf(
            UploadStatus.PENDING,
            UploadStatus.QUEUED,
            UploadStatus.PREPARING,
            UploadStatus.HASHING,
            UploadStatus.CHECKING,
            UploadStatus.COMMITTING,
        )
        val isTransferring = status in setOf(
            UploadStatus.DOWNLOADING,
            UploadStatus.UPLOADING,
            UploadStatus.RESUMING,
        )
        val isActive = isIndeterminate || isTransferring
        val isDone = status == UploadStatus.COMPLETED || status == UploadStatus.SKIPPED
        val isRejected = status == UploadStatus.REJECTED
        val isFailed = status == UploadStatus.ERROR || status == UploadStatus.CANCELLED
        val label = when (status) {
            UploadStatus.PENDING, UploadStatus.QUEUED -> "Queued"
            UploadStatus.PREPARING -> "Preparing"
            UploadStatus.HASHING -> "Hashing"
            UploadStatus.CHECKING -> "Checking"
            UploadStatus.COMMITTING -> "Finishing"
            UploadStatus.DOWNLOADING, UploadStatus.UPLOADING, UploadStatus.RESUMING ->
                "${progress.percentage.toInt()}%"
            UploadStatus.COMPLETED, UploadStatus.SKIPPED -> "Backed up"
            UploadStatus.REJECTED -> "Rejected"
            UploadStatus.ERROR, UploadStatus.CANCELLED -> "Retry"
            null -> "Upload"
        }
        val canTap = !batchBusy && !isActive && !isDone && !isRejected
        return ViewerUploadActionState(
            label = label,
            isActive = isActive,
            isIndeterminate = isIndeterminate,
            isDone = isDone,
            isRejected = isRejected,
            isFailed = isFailed,
            canTap = canTap,
        )
    }
}
