package com.gpic.android.camera

import com.gpic.android.camera.osmosis.core.CameraFile
import com.gpic.android.data.dji.DjiFile

/**
 * Testable seam around [com.gpic.android.camera.osmosis.core.MediaSession] for deleting files on
 * a connected DJI camera and re-listing to verify removal.
 */
interface CameraDeleteSession {
    /** True while the camera datalink is connected and ready for delete commands. */
    val isConnected: Boolean

    /**
     * Issues DUML delete (`0x00/0x28`) in playback mode for [handles] on [storage].
     * Returns camera reply status (`0` = OK, non-zero = protocol error/unknown status),
     * or `null` on timeout / no reply / disconnect.
     *
     * Implementations must never retry a handle after a timeout.
     */
    fun deleteHandles(storage: Int, handles: List<Long>): Int?

    /**
     * Re-lists current camera files to verify absence after deletion.
     * Returns `null` if re-listing fails (e.g. camera disconnected).
     */
    fun listFiles(): List<CameraFile>?
}

/**
 * Coordinates safe batch deletion on a WiFi DJI camera:
 * - groups files by [DjiFile.cameraStorage];
 * - chooses [DjiFile.cameraHandle] if non-zero, else [DjiFile.cameraCmdHandle];
 * - deletes one file at a time in playback mode;
 * - NEVER retries a handle after a timeout (handles can be reused by camera firmware);
 * - stops the batch on the first unknown protocol status and reports remaining files as skipped;
 * - re-lists affected folders after the batch and treats absence as verified success.
 */
class CameraDeleter(
    private val session: CameraDeleteSession,
) {
    fun delete(files: List<DjiFile>): Map<String, String?> {
        if (files.isEmpty()) return emptyMap()
        val results = LinkedHashMap<String, String?>(files.size)

        if (!session.isConnected) {
            files.forEach { results[it.key] = "Camera disconnected" }
            return results
        }

        val valid = mutableListOf<Pair<DjiFile, Long>>()
        for (file in files) {
            val handle = selectHandle(file)
            if (handle == 0L) {
                results[file.key] = "No delete handle for ${file.displayName}"
            } else {
                valid += file to handle
            }
        }
        if (valid.isEmpty()) return results

        val grouped = valid.groupBy { (file, _) -> file.cameraStorage }
        val needsVerify = mutableListOf<DjiFile>()
        var stoppedStatus: Int? = null
        var disconnected = false

        for ((storage, entries) in grouped) {
            for ((file, handle) in entries) {
                if (stoppedStatus != null) {
                    results[file.key] = skippedAfterStatusError(stoppedStatus)
                    continue
                }
                if (disconnected || !session.isConnected) {
                    disconnected = true
                    results[file.key] = "Camera disconnected"
                    continue
                }
                val status = session.deleteHandles(storage, listOf(handle))
                when {
                    status == 0 -> needsVerify += file
                    status == null -> {
                        // CRITICAL SAFETY: never retry this handle — DJI firmware reuses file numbers/handles.
                        results[file.key] = TIMEOUT_ERROR
                        if (!session.isConnected) disconnected = true
                    }
                    else -> {
                        results[file.key] = protocolStatusError(status)
                        stoppedStatus = status
                    }
                }
            }
        }

        if (needsVerify.isNotEmpty()) {
            val listed = session.listFiles()
            if (listed == null) {
                needsVerify.forEach { file ->
                    results[file.key] = "Delete not verified (couldn't re-list camera); file may still exist on camera"
                }
            } else {
                val affectedFolders = needsVerify.mapNotNull { it.cameraFolder() }.toSet()
                val remaining = listed
                    .filter { cf ->
                        affectedFolders.isEmpty() || folderOf(cf.path) in affectedFolders
                    }
                    .mapTo(HashSet()) { it.storage to it.path }

                for (file in needsVerify) {
                    val path = file.cameraPath
                    val stillPresent = path != null && (file.cameraStorage to path) in remaining
                    results[file.key] = if (stillPresent) STILL_PRESENT_ERROR else null
                }
            }
        }

        return results
    }

    companion object {
        const val TIMEOUT_ERROR = "Delete timed out; file may still exist on camera"
        const val STILL_PRESENT_ERROR = "Still present on camera"

        fun selectHandle(file: DjiFile): Long =
            if (file.cameraHandle != 0L) file.cameraHandle else file.cameraCmdHandle

        fun protocolStatusError(status: Int): String =
            "Camera refused delete (status 0x%04x)".format(status)

        fun skippedAfterStatusError(status: Int): String =
            "Not deleted (skipped after unknown camera status 0x%04x)".format(status)

        internal fun folderOf(path: String?): String? =
            path?.substringBeforeLast('/', "")?.ifEmpty { null }
    }
}

private fun DjiFile.cameraFolder(): String? = CameraDeleter.folderOf(cameraPath)
