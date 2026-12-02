package com.gpic.android.data.upload

import com.gpic.android.data.progress.UploadStatus

/**
 * Facts collected during an upload run for one file, evaluated by [DeletePolicy] before
 * deleting a local (phone/USB) or WiFi-camera original.
 */
data class DeleteEvidence(
    val status: UploadStatus,
    /** File bytes were uploaded and committed to Google Photos with a media key. */
    val uploadedAndCommitted: Boolean = false,
    /** Live Google Photos hashCheck matched this file's exact SHA-1 in the library. */
    val exactSha1Matched: Boolean = false,
    /** File was skipped using only local UploadHistory (filename+size) or unverified cache. */
    val matchedByHistoryOnly: Boolean = false,
    /** Every selected upload target confirmed either commit or exact SHA-1 match. */
    val allTargetsConfirmedExact: Boolean = false,
    /** Android may have stripped GPS metadata when reading the file. */
    val mayHaveLostLocation: Boolean = false,
    /** EXIF GPS tags were confirmed zeroed/stripped on read. */
    val knownStrippedGps: Boolean = false,
    /** Original file was hidden by Android (e.g. .nomedia), so it is the only copy with GPS. */
    val originalHidden: Boolean = false,
    /** File changed on disk between upload start and delete verification. */
    val fileModified: Boolean = false,
    /** Whether the app currently holds media-location permission (for actionable Keep messaging). */
    val hasLocationPermission: Boolean = true,
)

sealed class DeleteDecision {
    data object Allow : DeleteDecision()
    data class Keep(val reason: String) : DeleteDecision()
}

/**
 * Pure safety gate shared by SAF/USB and WiFi camera delete-after-upload flows.
 */
object DeletePolicy {
    fun evaluate(e: DeleteEvidence): DeleteDecision {
        when (e.status) {
            UploadStatus.ERROR -> return DeleteDecision.Keep("upload failed")
            UploadStatus.CANCELLED -> return DeleteDecision.Keep("upload was cancelled")
            UploadStatus.REJECTED -> return DeleteDecision.Keep("not accepted by Google Photos")
            UploadStatus.COMPLETED, UploadStatus.SKIPPED -> Unit
            else -> return DeleteDecision.Keep("upload did not finish")
        }

        if (e.fileModified) {
            return DeleteDecision.Keep("file changed since upload started")
        }

        if (e.mayHaveLostLocation || e.knownStrippedGps) {
            val reason = when {
                e.originalHidden -> "it's the only copy with the location"
                e.hasLocationPermission -> "Android didn't hand GPic the original, so its location may not have uploaded"
                else -> "allow GPic photo and video access so it can read the location"
            }
            return DeleteDecision.Keep(reason)
        }

        if (e.matchedByHistoryOnly) {
            return DeleteDecision.Keep("matched only by filename and size history, not exact hash")
        }

        if (!e.allTargetsConfirmedExact) {
            return DeleteDecision.Keep("not confirmed on every selected account")
        }

        if (!e.uploadedAndCommitted && !e.exactSha1Matched) {
            return DeleteDecision.Keep("not verified by commit or exact hash match")
        }

        return DeleteDecision.Allow
    }
}
