@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package com.gpic.android.data.thumb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import coil.size.Dimension
import com.gpic.android.data.dji.DjiFile
import okio.Buffer
import java.io.File
import java.io.InputStream

const val DEFAULT_THUMB_SIZE_PX = 192

/** Stable cache key for a local/SAF photo or video thumbnail. */
fun thumbCacheKey(key: String, sizePx: Int, modifiedMs: Long): String =
    "$key|$sizePx|$modifiedMs"

/** Stable cache key for a WiFi camera thumbnail (`MISC/THM/...`). */
fun cameraThumbCacheKey(storage: Int, path: String, modifiedMs: Long): String =
    "camera:$storage:$path|$modifiedMs"

/** Disk cache key shared across target pixel sizes so eviction needs no density/size. */
fun diskThumbCacheKey(key: String, modifiedMs: Long): String =
    "$key|$modifiedMs"

/** True when [name] is a camera RAW format or an unsupported media extension. */
fun isRawOrUnsupported(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in DjiFile.rawExtensions || ext !in DjiFile.supported
}

/** True when [name] has a supported video extension. */
fun isVideoName(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in DjiFile.videoExtensions
}

/**
 * Thumbnail request data for Coil. Holds no Android [Context], [Bitmap], or [DjiFile].
 */
data class ThumbRequest(
    val key: String,
    val displayName: String,
    val sizePx: Int = DEFAULT_THUMB_SIZE_PX,
    val modifiedMs: Long = 0L,
    val thumbUri: String? = null,
    val cameraThumbPath: String? = null,
    val cameraStorage: Int = 0,
    val fetchCameraThumb: (suspend () -> ByteArray?)? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ThumbRequest) return false
        return key == other.key &&
            displayName == other.displayName &&
            sizePx == other.sizePx &&
            modifiedMs == other.modifiedMs &&
            thumbUri == other.thumbUri &&
            cameraThumbPath == other.cameraThumbPath &&
            cameraStorage == other.cameraStorage &&
            (fetchCameraThumb != null) == (other.fetchCameraThumb != null)
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + sizePx
        result = 31 * result + modifiedMs.hashCode()
        result = 31 * result + (thumbUri?.hashCode() ?: 0)
        result = 31 * result + (cameraThumbPath?.hashCode() ?: 0)
        result = 31 * result + cameraStorage
        result = 31 * result + (if (fetchCameraThumb != null) 1 else 0)
        return result
    }
}

/** Evicts both memory and disk cache entries for a deleted original. */
fun evict(
    imageLoader: ImageLoader,
    key: String,
    modifiedMs: Long,
    thumbUri: String? = null,
    cameraThumbPath: String? = null,
    cameraStorage: Int = 0,
) {
    val diskKey = diskThumbCacheKey(key, modifiedMs)
    val camKey = cameraThumbPath?.takeIf { it.isNotBlank() }
        ?.let { cameraThumbCacheKey(cameraStorage, it, modifiedMs) }
    val uriDiskKey = thumbUri?.takeIf { it.isNotBlank() }?.let { diskThumbCacheKey(it, modifiedMs) }

    imageLoader.memoryCache?.let { mem ->
        val mtimeSuffix = "|$modifiedMs"
        val toRemove = mem.keys.filter { mk ->
            val k = mk.key
            k == key ||
                k == diskKey ||
                (k.startsWith("$key|") && k.endsWith(mtimeSuffix)) ||
                (thumbUri != null && thumbUri.isNotBlank() && (k == thumbUri || k == uriDiskKey || (k.startsWith("$thumbUri|") && k.endsWith(mtimeSuffix)))) ||
                (camKey != null && (k == camKey || k.startsWith("$camKey|")))
        }
        toRemove.forEach { mem.remove(it) }
    }

    imageLoader.diskCache?.let { disk ->
        disk.remove(diskKey)
        disk.remove(thumbCacheKey(key, DEFAULT_THUMB_SIZE_PX, modifiedMs))
        disk.remove(key)
        thumbUri?.takeIf { it.isNotBlank() }?.let { uri ->
            disk.remove(uri)
            disk.remove(diskThumbCacheKey(uri, modifiedMs))
            disk.remove(thumbCacheKey(uri, DEFAULT_THUMB_SIZE_PX, modifiedMs))
        }
        camKey?.let { disk.remove(it) }
    }
}

internal class ThumbKeyer : Keyer<ThumbRequest> {
    override fun key(data: ThumbRequest, options: Options): String {
        val sizePx = resolveTargetSizePx(data, options)
        val camPath = data.cameraThumbPath?.takeIf { it.isNotBlank() }
        return if (camPath != null && data.thumbUri == null) {
            "${cameraThumbCacheKey(data.cameraStorage, camPath, data.modifiedMs)}|$sizePx"
        } else {
            thumbCacheKey(data.key, sizePx, data.modifiedMs)
        }
    }
}

/**
 * Extracts a scaled video thumbnail at 0 us (falling back to 1_000_000 us) using
 * [MediaMetadataRetriever] without reading the full stream, caching the result on disk.
 */
class VideoFrameFetcher(
    private val data: ThumbRequest,
    private val options: Options,
    private val imageLoader: ImageLoader,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (isRawOrUnsupported(data.displayName) || !isVideoName(data.displayName)) return null
        val thumbUri = data.thumbUri?.takeIf { it.isNotBlank() } ?: return null
        val diskKey = diskThumbCacheKey(data.key, data.modifiedMs)

        if (options.diskCachePolicy.readEnabled) {
            readDiskSourceResult(imageLoader.diskCache, diskKey, "image/jpeg")?.let { return it }
        }

        val targetPx = resolveTargetSizePx(data, options)
        val retriever = MediaMetadataRetriever()
        return try {
            val uri = Uri.parse(thumbUri)
            when (uri.scheme) {
                "file" -> retriever.setDataSource(uri.path ?: return null)
                null -> retriever.setDataSource(thumbUri)
                else -> retriever.setDataSource(options.context, uri)
            }
            val frame = extractFrame(retriever, 0L, targetPx)
                ?: extractFrame(retriever, 1_000_000L, targetPx)
                ?: return null
            val bitmap = scaleDownBitmap(frame, targetPx)
            if (bitmap !== frame) frame.recycle()
            if (options.diskCachePolicy.writeEnabled) {
                writeBitmapToDiskCache(imageLoader.diskCache, diskKey, bitmap)
            }
            DrawableResult(
                drawable = BitmapDrawable(options.context.resources, bitmap),
                isSampled = true,
                dataSource = DataSource.DISK,
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractFrame(retriever: MediaMetadataRetriever, timeUs: Long, targetPx: Int): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetPx, targetPx)
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    }

    class Factory : Fetcher.Factory<ThumbRequest> {
        override fun create(data: ThumbRequest, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (isRawOrUnsupported(data.displayName)) return null
            if (!isVideoName(data.displayName) || data.thumbUri.isNullOrBlank()) return null
            return VideoFrameFetcher(data, options, imageLoader)
        }
    }
}

/**
 * Fetches `MISC/THM/...` camera thumbnails via [ThumbRequest.fetchCameraThumb] when connected
 * and caches bytes in Coil's [DiskCache] by `camera:<storage>:<path>|mtime`.
 * Returns null gracefully when disconnected or unavailable so Coil falls back to placeholder.
 */
class CameraThumbFetcher(
    private val data: ThumbRequest,
    private val options: Options,
    private val imageLoader: ImageLoader,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (isRawOrUnsupported(data.displayName)) return null
        val path = data.cameraThumbPath?.takeIf { it.isNotBlank() } ?: return null
        val cacheKey = cameraThumbCacheKey(data.cameraStorage, path, data.modifiedMs)

        if (options.diskCachePolicy.readEnabled) {
            readDiskSourceResult(imageLoader.diskCache, cacheKey, null)?.let { return it }
        }

        val fetchBytes = data.fetchCameraThumb ?: return null
        val bytes = runCatching { fetchBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null

        if (options.diskCachePolicy.writeEnabled) {
            writeBytesToDiskCache(imageLoader.diskCache, cacheKey, bytes)?.let { snapshot ->
                return SourceResult(
                    source = ImageSource(snapshot.data, imageLoader.diskCache!!.fileSystem, cacheKey, snapshot),
                    mimeType = null,
                    dataSource = DataSource.NETWORK,
                )
            }
        }

        return SourceResult(
            source = ImageSource(Buffer().write(bytes), options.context),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory : Fetcher.Factory<ThumbRequest> {
        override fun create(data: ThumbRequest, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (isRawOrUnsupported(data.displayName)) return null
            if (data.cameraThumbPath.isNullOrBlank()) return null
            return CameraThumbFetcher(data, options, imageLoader)
        }
    }
}

/**
 * Decodes and downsamples local/SAF photo thumbnails (JPG, PNG, HEIC, WebP, etc.) with EXIF
 * orientation and caches them on disk so reopening the app paints cached tiles without SAF/MTP I/O.
 */
internal class LocalPhotoFetcher(
    private val data: ThumbRequest,
    private val options: Options,
    private val imageLoader: ImageLoader,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (isRawOrUnsupported(data.displayName) || isVideoName(data.displayName)) return null
        val thumbUri = data.thumbUri?.takeIf { it.isNotBlank() } ?: return null
        val diskKey = diskThumbCacheKey(data.key, data.modifiedMs)

        if (options.diskCachePolicy.readEnabled) {
            readDiskSourceResult(imageLoader.diskCache, diskKey, null)?.let { return it }
        }

        val targetPx = resolveTargetSizePx(data, options)
        val uri = Uri.parse(thumbUri)
        val decoded = decodeDownsampledPhoto(options.context, uri, targetPx) ?: return null
        val bitmap = scaleDownBitmap(decoded, targetPx)
        if (bitmap !== decoded) decoded.recycle()

        if (options.diskCachePolicy.writeEnabled) {
            writeBitmapToDiskCache(imageLoader.diskCache, diskKey, bitmap)
        }
        return DrawableResult(
            drawable = BitmapDrawable(options.context.resources, bitmap),
            isSampled = true,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<ThumbRequest> {
        override fun create(data: ThumbRequest, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (isRawOrUnsupported(data.displayName) || isVideoName(data.displayName)) return null
            if (data.thumbUri.isNullOrBlank()) return null
            return LocalPhotoFetcher(data, options, imageLoader)
        }
    }
}

private fun resolveTargetSizePx(data: ThumbRequest, options: Options): Int {
    val optW = (options.size.width as? Dimension.Pixels)?.px ?: 0
    val optH = (options.size.height as? Dimension.Pixels)?.px ?: 0
    val optMax = maxOf(optW, optH)
    return when {
        optMax > 0 -> optMax
        data.sizePx > 0 -> data.sizePx
        else -> DEFAULT_THUMB_SIZE_PX
    }
}

private fun readDiskSourceResult(diskCache: DiskCache?, key: String, mimeType: String?): SourceResult? {
    val cache = diskCache ?: return null
    val snapshot = runCatching { cache.openSnapshot(key) }.getOrNull() ?: return null
    return SourceResult(
        source = ImageSource(snapshot.data, cache.fileSystem, key, snapshot),
        mimeType = mimeType,
        dataSource = DataSource.DISK,
    )
}

private fun writeBitmapToDiskCache(diskCache: DiskCache?, key: String, bitmap: Bitmap) {
    val cache = diskCache ?: return
    val editor = runCatching { cache.openEditor(key) }.getOrNull() ?: return
    try {
        val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (format == Bitmap.CompressFormat.PNG) 100 else 85
        cache.fileSystem.write(editor.data) {
            bitmap.compress(format, quality, outputStream())
        }
        editor.commit()
    } catch (_: Exception) {
        runCatching { editor.abort() }
    }
}

private fun writeBytesToDiskCache(diskCache: DiskCache?, key: String, bytes: ByteArray): DiskCache.Snapshot? {
    val cache = diskCache ?: return null
    val editor = runCatching { cache.openEditor(key) }.getOrNull() ?: return null
    return try {
        cache.fileSystem.write(editor.data) {
            write(bytes)
        }
        editor.commitAndOpenSnapshot()
    } catch (_: Exception) {
        runCatching { editor.abort() }
        null
    }
}

private fun decodeDownsampledPhoto(context: Context, uri: Uri, targetPx: Int): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val viaDecoder = runCatching {
            val source = when (uri.scheme) {
                "file" -> ImageDecoder.createSource(File(uri.path ?: return@runCatching null))
                null -> ImageDecoder.createSource(File(uri.toString()))
                else -> ImageDecoder.createSource(context.contentResolver, uri)
            }
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val maxDim = maxOf(w, h)
                if (maxDim > targetPx && targetPx > 0) {
                    val scale = targetPx.toFloat() / maxDim.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        }.getOrNull()
        if (viaDecoder != null) return viaDecoder
    }

    // Fallback for API 26-27 or providers that don't support ImageDecoder sources.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openUriStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val raw = openUriStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) } ?: return null
    val orientation = openUriStream(context, uri)?.use { stream ->
        runCatching { ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    } ?: ExifInterface.ORIENTATION_NORMAL
    return applyExifOrientation(raw, orientation)
}

private fun openUriStream(context: Context, uri: Uri): InputStream? = runCatching {
    when (uri.scheme) {
        "file" -> File(uri.path ?: return@runCatching null).inputStream()
        null -> File(uri.toString()).inputStream()
        else -> context.contentResolver.openInputStream(uri)
    }
}.getOrNull()

private fun calculateInSampleSize(width: Int, height: Int, targetPx: Int): Int {
    var inSampleSize = 1
    if (targetPx <= 0) return inSampleSize
    val maxDim = maxOf(width, height)
    while (maxDim / (inSampleSize * 2) >= targetPx) {
        inSampleSize *= 2
    }
    return inSampleSize
}

private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        else -> return bitmap
    }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

private fun scaleDownBitmap(bitmap: Bitmap, maxDimPx: Int): Bitmap {
    if (maxDimPx <= 0) return bitmap
    val maxDim = maxOf(bitmap.width, bitmap.height)
    if (maxDim <= maxDimPx) return bitmap
    val scale = maxDimPx.toFloat() / maxDim.toFloat()
    val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
    val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, w, h, true)
}
