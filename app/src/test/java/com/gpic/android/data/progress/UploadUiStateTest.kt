package com.gpic.android.data.progress

import com.gpic.android.data.dji.DjiFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadUiStateTest {

    private fun dji(name: String, size: Long): DjiFile = DjiFile(
        displayName = name,
        sizeBytes = size,
        lastModified = 1_700_000_000_000L,
        file = java.io.File("/tmp/$name"),
    )

    private fun fp(
        file: DjiFile,
        status: UploadStatus,
        uploaded: Long = 0L,
        message: String = "",
        error: String? = null,
        deleted: Boolean = false,
        staleKey: String? = null,
    ): Pair<String, FileProgress> = file.key to FileProgress(
        filePath = file.key,
        fileName = file.displayName,
        totalBytes = file.sizeBytes,
        bytesUploaded = uploaded,
        status = status,
        message = message,
        error = error,
        deleted = deleted,
        staleKey = staleKey,
    )

    @Test
    fun idleWhenNoRunAndNoFiles() {
        val state = buildUploadUiState(
            runFiles = emptyList(),
            progressMap = emptyMap(),
            totalFiles = 0,
            totalBytes = 0L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = SpeedEstimator(),
            nowMs = 1_000L,
        )
        assertEquals(UploadRunPhase.IDLE, state.phase)
        assertFalse(state.showBar)
        assertEquals("", state.barSummary())
    }

    @Test
    fun monotonicBytesPreventBackwardProgressFromWorkerUpdates() {
        val f1 = dji("a.jpg", 1_000L)
        val f2 = dji("b.jpg", 1_000L)
        val est = SpeedEstimator()

        // First snapshot: f1 at 600 bytes uploading -> 600 / 2000 = 30%
        val first = buildUploadUiState(
            runFiles = listOf(f1, f2),
            progressMap = mapOf(
                fp(f1, UploadStatus.UPLOADING, uploaded = 600L),
                fp(f2, UploadStatus.HASHING, uploaded = 100L),
            ),
            totalFiles = 2,
            totalBytes = 2_000L,
            uploadRunning = true,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = est,
            nowMs = 1_000L,
        )
        assertEquals(700L, first.processedBytes)
        assertEquals(35, first.percent)
        assertEquals(0.35f, first.fraction, 0.001f)

        // Out-of-order / hashing reset drops raw settled bytes to 400 -> must stay monotonic at 700.
        val regressed = buildUploadUiState(
            runFiles = listOf(f1, f2),
            progressMap = mapOf(
                fp(f1, UploadStatus.UPLOADING, uploaded = 400L),
                fp(f2, UploadStatus.CHECKING, uploaded = 0L),
            ),
            totalFiles = 2,
            totalBytes = 2_000L,
            uploadRunning = true,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = first.processedBytes,
            speedEstimator = est,
            nowMs = 1_250L,
        )
        assertEquals(700L, regressed.processedBytes)
        assertEquals(35, regressed.percent)
        assertEquals(0.35f, regressed.fraction, 0.001f)
    }

    @Test
    fun speedEstimatorUsesSliding5sWindowAndComputesEta() {
        val est = SpeedEstimator(windowMs = 5_000L)

        // Single sample yields 0 B/s and null ETA.
        assertEquals(0L, est.record(0L, 0L))
        assertNull(SpeedEstimator.estimateEtaSeconds(10_000L, 0L))

        // Early 10 MB/s burst from t=0 to t=1000.
        assertEquals(10_000_000L, est.record(10_000_000L, 1_000L))

        // Steady 1 MB/s from t=1000 to t=7000.
        for (sec in 2..7) {
            val bytes = 10_000_000L + (sec - 1) * 1_000_000L
            est.record(bytes, sec * 1_000L)
        }
        // At t=7000, window is [2000..7000]: 5 MB in 5 s = 1_000_000 B/s (initial burst evicted).
        val speedAt7s = est.record(16_000_000L, 7_000L)
        assertEquals(1_000_000L, speedAt7s)
        assertEquals(20L, SpeedEstimator.estimateEtaSeconds(20_000_000L, speedAt7s))
        assertEquals(0L, SpeedEstimator.estimateEtaSeconds(0L, speedAt7s))

        est.reset()
        assertEquals(0L, est.record(500L, 8_000L))
    }

    @Test
    fun errorGroupingCategorizesHttpStatusExceptionsAndMessagePrefixes() {
        val f1 = dji("img1.jpg", 100L)
        val f2 = dji("img2.jpg", 100L)
        val f3 = dji("img3.jpg", 100L)
        val f4 = dji("img4.jpg", 100L)
        val f5 = dji("img5.jpg", 100L)
        val f6 = dji("img6.jpg", 100L)

        val state = buildUploadUiState(
            runFiles = listOf(f1, f2, f3, f4, f5, f6),
            progressMap = mapOf(
                fp(f1, UploadStatus.ERROR, error = "[hashCheck] Request failed 403: Forbidden"),
                fp(f2, UploadStatus.ERROR, error = "[commitUpload] Request failed 403: Forbidden"),
                fp(f3, UploadStatus.ERROR, error = "Upload rejected (403): scope denied"),
                fp(f4, UploadStatus.ERROR, error = "Upload failed after 4: java.net.SocketTimeoutException: timeout"),
                fp(f5, UploadStatus.ERROR, error = "RuntimeException: java.net.SocketTimeoutException: read timed out"),
                fp(f6, UploadStatus.ERROR, message = "Android didn't hand over the original file, so its location would be lost."),
            ),
            totalFiles = 6,
            totalBytes = 600L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 600L,
            speedEstimator = SpeedEstimator(),
            nowMs = 5_000L,
        )

        assertEquals(UploadRunPhase.COMPLETE_WITH_ERRORS, state.phase)
        assertEquals(6, state.failed)
        assertEquals(3, state.errorGroups.size)

        // Largest group first: HTTP 403 (3 files)
        assertEquals("http:403", state.errorGroups[0].key)
        assertEquals("HTTP 403 (Forbidden)", state.errorGroups[0].title)
        assertEquals(3, state.errorGroups[0].count)

        // Next: SocketTimeoutException (2 files)
        assertEquals("ex:SocketTimeoutException", state.errorGroups[1].key)
        assertEquals(2, state.errorGroups[1].count)

        // Next: normalized message prefix (1 file)
        assertTrue(state.errorGroups[2].key.startsWith("msg:"))
        assertEquals(1, state.errorGroups[2].count)
    }

    @Test
    fun completionSummaryAndCountsMatchStatusBreakdown() {
        val f1 = dji("u1.jpg", 100L)
        val f2 = dji("u2.jpg", 100L)
        val f3 = dji("a1.jpg", 100L)
        val f4 = dji("s1.jpg", 100L)
        val f5 = dji("r1.webp", 100L)
        val f6 = dji("e1.jpg", 100L)

        val state = buildUploadUiState(
            runFiles = listOf(f1, f2, f3, f4, f5, f6),
            progressMap = mapOf(
                fp(f1, UploadStatus.COMPLETED, uploaded = 100L, deleted = true),
                fp(f2, UploadStatus.COMPLETED, uploaded = 100L, staleKey = "old-key"),
                fp(f3, UploadStatus.SKIPPED, message = "Already in library", deleted = true),
                fp(f4, UploadStatus.SKIPPED, message = "Uploaded before from this phone"),
                fp(f5, UploadStatus.REJECTED, message = "Stickers rejected"),
                fp(f6, UploadStatus.ERROR, error = "[commitUpload] HTTP 500: internal"),
            ),
            totalFiles = 6,
            totalBytes = 600L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 600L,
            speedEstimator = SpeedEstimator(),
            nowMs = 10_000L,
        )

        assertEquals(UploadRunPhase.COMPLETE_WITH_ERRORS, state.phase)
        assertEquals(2, state.uploaded)
        assertEquals(1, state.alreadyThere)
        assertEquals(1, state.skipped)
        assertEquals(1, state.rejected)
        assertEquals(1, state.failed)
        assertEquals(2, state.deleted)
        assertEquals(1, state.relocated)
        assertEquals(6, state.doneCount)
        assertEquals(1, state.retryableCount)
        assertEquals(
            "2 uploaded · 1 already there · 1 skipped · 1 rejected · 1 failed",
            state.barSummary(),
        )
        assertEquals(state.barSummary(), state.notificationSummary().title)
    }

    @Test
    fun activeBarAndNotificationTextAreAlignedAndShowSpeedAndEta() {
        val f1 = dji("done.jpg", 1024L * 1024L)
        val f2 = dji("active.mp4", 4L * 1024L * 1024L)
        val est = SpeedEstimator()
        est.record(0L, 0L)

        val active = buildUploadUiState(
            runFiles = listOf(f1, f2),
            progressMap = mapOf(
                fp(f1, UploadStatus.COMPLETED, uploaded = 1024L * 1024L),
                fp(f2, UploadStatus.UPLOADING, uploaded = 1024L * 1024L),
            ),
            totalFiles = 2,
            totalBytes = 5L * 1024L * 1024L,
            uploadRunning = true,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = est,
            nowMs = 2_000L, // 2 MB in 2 s = 1 MB/s, 3 MB remaining = 3s left
        )

        assertEquals(UploadRunPhase.UPLOADING, active.phase)
        assertEquals(40, active.percent)
        assertEquals(1_048_576L, active.bytesPerSec)
        assertEquals(3L, active.etaSeconds)
        val expected = "Uploading 1 of 2 · 40% · 1.0 MB/s · 3s left"
        assertEquals(expected, active.barSummary())
        val notif = active.notificationSummary()
        assertEquals(expected, notif.title)
        assertEquals(40, notif.progress)
        assertEquals(100, notif.max)
        assertFalse(notif.indeterminate)

        // Active items sorted before completed items for the sheet list
        assertEquals("active.mp4", active.items.first().file.displayName)
    }

    @Test
    fun dismissHidesFinishedBarButActiveRunResetsDismissState() {
        val f1 = dji("a.jpg", 500L)
        val finished = buildUploadUiState(
            runFiles = listOf(f1),
            progressMap = mapOf(fp(f1, UploadStatus.COMPLETED, uploaded = 500L)),
            totalFiles = 1,
            totalBytes = 500L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 500L,
            speedEstimator = SpeedEstimator(),
            nowMs = 1_000L,
            dismissed = true,
        )
        assertEquals(UploadRunPhase.COMPLETE, finished.phase)
        assertFalse(finished.showBar)

        val restarted = buildUploadUiState(
            runFiles = listOf(f1),
            progressMap = emptyMap(),
            totalFiles = 1,
            totalBytes = 500L,
            uploadRunning = true,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = SpeedEstimator(),
            nowMs = 2_000L,
            dismissed = true,
        )
        assertEquals(UploadRunPhase.PREPARING, restarted.phase)
        assertTrue(restarted.showBar)
        assertFalse(restarted.dismissed)
    }

    @Test
    fun cancelledProgressExcludesCancelledFromSettledBytesAndNeverReports100Percent() {
        val f1 = dji("done.jpg", 500L)
        val f2 = dji("canc0.jpg", 500L)
        val f3 = dji("canc25.mp4", 1_000L)

        val (_, fp2) = fp(f2, UploadStatus.CANCELLED, uploaded = 0L)
        val (_, fp3) = fp(f3, UploadStatus.CANCELLED, uploaded = 250L)
        assertEquals(0L, fp2.settledBytes)
        assertEquals(250L, fp3.settledBytes)

        val state = buildUploadUiState(
            runFiles = listOf(f1, f2, f3),
            progressMap = mapOf(
                fp(f1, UploadStatus.COMPLETED, uploaded = 500L),
                f2.key to fp2,
                f3.key to fp3,
            ),
            totalFiles = 3,
            totalBytes = 2_000L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = true,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = SpeedEstimator(),
            nowMs = 5_000L,
        )

        assertEquals(UploadRunPhase.COMPLETE, state.phase)
        assertEquals(1, state.doneCount)
        assertEquals(2, state.cancelled)
        assertEquals(750L, state.processedBytes)
        assertEquals(37, state.percent)
        assertEquals(0.375f, state.fraction, 0.001f)
        val (displayPercent, displayFraction) = computeDisplayProgress(state)
        assertEquals(37, displayPercent)
        assertEquals(0.375f, displayFraction, 0.001f)
        assertEquals(37, state.notificationSummary().progress)
    }

    @Test
    fun zeroByteCancelledOrFailedRunDoesNotReport100Percent() {
        val f1 = dji("a.jpg", 0L)
        val f2 = dji("b.jpg", 0L)

        val cancelledState = buildUploadUiState(
            runFiles = listOf(f1, f2),
            progressMap = mapOf(
                fp(f1, UploadStatus.COMPLETED, uploaded = 0L),
                fp(f2, UploadStatus.CANCELLED, uploaded = 0L),
            ),
            totalFiles = 2,
            totalBytes = 0L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = true,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = SpeedEstimator(),
            nowMs = 1_000L,
        )
        assertEquals(50, cancelledState.percent)
        assertEquals(50 to 0.5f, computeDisplayProgress(cancelledState))

        val failedState = buildUploadUiState(
            runFiles = listOf(f1, f2),
            progressMap = mapOf(
                fp(f1, UploadStatus.COMPLETED, uploaded = 0L),
                fp(f2, UploadStatus.ERROR, error = "HTTP 500"),
            ),
            totalFiles = 2,
            totalBytes = 0L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = SpeedEstimator(),
            nowMs = 1_000L,
        )
        assertEquals(UploadRunPhase.COMPLETE_WITH_ERRORS, failedState.phase)
        assertEquals(50, failedState.percent)
        assertEquals(50 to 0.5f, computeDisplayProgress(failedState))
        assertEquals(50, failedState.notificationSummary().progress)
    }

    @Test
    fun computeDisplayProgressAndPinnedBarHelpers() {
        val clean = UploadUiState(phase = UploadRunPhase.COMPLETE, percent = 100, fraction = 1f)
        assertEquals(100 to 1f, computeDisplayProgress(clean))

        val withErr = UploadUiState(phase = UploadRunPhase.COMPLETE_WITH_ERRORS, failed = 1, percent = 60, fraction = 0.6f)
        assertEquals(60 to 0.6f, computeDisplayProgress(withErr))

        assertNull(pinnedBarActionText(retryableCount = 0, canRetry = true))
        assertNull(pinnedBarActionText(retryableCount = 0, canRetry = false))
        assertEquals("Retry", pinnedBarActionText(retryableCount = 2, canRetry = true))
        assertEquals("Fix account", pinnedBarActionText(retryableCount = 2, canRetry = false))

        assertFalse(usesErrorContrast(UploadRunPhase.UPLOADING, failed = 2))
        assertFalse(usesErrorContrast(UploadRunPhase.COMPLETE, failed = 0))
        assertTrue(usesErrorContrast(UploadRunPhase.COMPLETE_WITH_ERRORS, failed = 1))

        assertEquals("Copied 1 error", formatCopiedErrorsMessage(1))
        assertEquals("Copied 4 errors", formatCopiedErrorsMessage(4))
    }
}
