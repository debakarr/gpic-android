package com.gpic.android.data.dji

import android.net.Uri

/**
 * A photo/video to back up: a SAF Uri (USB camera or phone storage), a local File (staged
 * download), or a path on a WiFi-connected DJI camera.
 */
data class DjiFile(
    val displayName: String,
    val sizeBytes: Long,
    val lastModified: Long, // epoch millis
    val uri: Uri? = null, // for SAF DocumentFile
    val file: java.io.File? = null, // for direct file path (if DJI mounts as storage)
    val cameraPath: String? = null, // over WiFi: DCIM/... served by the camera's /v2?storage=&path=
    val cameraStorage: Int = 0,
    val cameraHandle: Long = 0L,
    val cameraCmdHandle: Long = 0L,
    /** Capture time when known (EXIF or modified time, whichever is earlier); 0 = not computed. */
    val takenMs: Long = 0L,
    /** Video duration in milliseconds when known cheaply (e.g. MediaStore or camera manifest); 0 = unknown. */
    val durationMs: Long = 0L,
    /** The picked folder it was found in (several folders can be scanned together); null for single picks. */
    val group: String? = null,
    val thumbUri: String? = null,
    val cameraThumbPath: String? = null,
    val extension: String = displayName.substringAfterLast('.', "").lowercase(),
    val isVideo: Boolean = extension in videoExtensions,
    val isPhoto: Boolean = extension in photoExtensions,
) {
    val kind: MediaKind get() = when {
        isVideo -> MediaKind.VIDEO
        extension in rawExtensions -> MediaKind.RAW
        else -> MediaKind.PHOTO
    }

    companion object {
        val photoExtensions = setOf("jpg","jpeg","png","heic","heif","dng","webp","tif","tiff","bmp","arw","nef","cr2","cr3","raf","orf","rw2","pef","sr2","avif","ico")
        val videoExtensions = setOf("mp4","mov","avi","mkv","mts","m2ts","m2t","m4v","mod","tod","wmv","asf","divx","3gp","3g2","mpg","mpeg","mmv","ts")
        val supported = photoExtensions + videoExtensions
        /** Camera RAW (DJI shoots DNG); a subset of [photoExtensions]. */
        val rawExtensions = setOf("dng","arw","nef","cr2","cr3","raf","orf","rw2","pef","sr2")
    }

    /** Stable identity: progress map, resume cache and list keys all use this. */
    // Camera path first: a staged copy (file set) must keep its camera identity in the list.
    val key: String get() = cameraPath?.let { "camera:$cameraStorage:$it" } ?: uri?.toString() ?: file?.absolutePath ?: displayName

    val typeLabel: String get() = when {
        isVideo -> "Video"
        isPhoto -> "Photo"
        else -> "File"
    }
}

/** What the type filter selects on. */
enum class MediaKind(val label: String) { PHOTO("Photos"), RAW("RAW"), VIDEO("Videos") }
