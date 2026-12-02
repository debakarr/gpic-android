package com.gpic.android.data.upload

import com.gpic.android.data.progress.UploadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletePolicyTest {

    @Test
    fun allowsDeleteWhenSingleTargetCommitted() {
        val decision = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = true,
                allTargetsConfirmedExact = true,
            ),
        )
        assertEquals(DeleteDecision.Allow, decision)
    }

    @Test
    fun allowsDeleteWhenExactSha1MatchedOnAllTargets() {
        val decision = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.SKIPPED,
                exactSha1Matched = true,
                allTargetsConfirmedExact = true,
            ),
        )
        assertEquals(DeleteDecision.Allow, decision)
    }

    @Test
    fun allowsDeleteOnMultiTargetWhenEveryTargetConfirmedCommitOrExactSha1() {
        val decision = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = true,
                exactSha1Matched = true,
                allTargetsConfirmedExact = true,
            ),
        )
        assertEquals(DeleteDecision.Allow, decision)
    }

    @Test
    fun keepsOriginalWhenMultiTargetNotAllConfirmed() {
        val decision = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = true,
                allTargetsConfirmedExact = false,
            ),
        )
        assertTrue(decision is DeleteDecision.Keep)
    }

    @Test
    fun keepsOriginalOnUploadHistoryNameAndSizeMatch() {
        val decision = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.SKIPPED,
                exactSha1Matched = false,
                matchedByHistoryOnly = true,
                allTargetsConfirmedExact = false,
            ),
        )
        assertTrue(decision is DeleteDecision.Keep)
        assertTrue((decision as DeleteDecision.Keep).reason.contains("history", ignoreCase = true))

        // Even if caller mistakenly set allTargetsConfirmedExact = true, history-only must still keep.
        val defensive = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.SKIPPED,
                exactSha1Matched = true,
                matchedByHistoryOnly = true,
                allTargetsConfirmedExact = true,
            ),
        )
        assertTrue(defensive is DeleteDecision.Keep)
    }

    @Test
    fun keepsOriginalWhenLocationMayHaveBeenLostOrGpsStripped() {
        val noPerm = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = true,
                allTargetsConfirmedExact = true,
                mayHaveLostLocation = true,
                hasLocationPermission = false,
            ),
        )
        assertTrue(noPerm is DeleteDecision.Keep)
        assertTrue((noPerm as DeleteDecision.Keep).reason.contains("location", ignoreCase = true))

        val hidden = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = true,
                allTargetsConfirmedExact = true,
                mayHaveLostLocation = true,
                originalHidden = true,
                hasLocationPermission = true,
            ),
        )
        assertTrue(hidden is DeleteDecision.Keep)
        assertTrue((hidden as DeleteDecision.Keep).reason.contains("only copy", ignoreCase = true))

        val stripped = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = true,
                allTargetsConfirmedExact = true,
                mayHaveLostLocation = false,
                knownStrippedGps = true,
                hasLocationPermission = true,
            ),
        )
        assertTrue(stripped is DeleteDecision.Keep)
    }

    @Test
    fun keepsOriginalOnFailedCancelledRejectedOrUnfinishedStatuses() {
        val blockedStatuses = listOf(
            UploadStatus.ERROR,
            UploadStatus.CANCELLED,
            UploadStatus.REJECTED,
            UploadStatus.PENDING,
            UploadStatus.QUEUED,
            UploadStatus.UPLOADING,
            UploadStatus.COMMITTING,
        )
        for (status in blockedStatuses) {
            val decision = DeletePolicy.evaluate(
                DeleteEvidence(
                    status = status,
                    uploadedAndCommitted = true,
                    exactSha1Matched = true,
                    allTargetsConfirmedExact = true,
                ),
            )
            assertTrue("Expected Keep for status $status", decision is DeleteDecision.Keep)
        }
    }

    @Test
    fun keepsOriginalWithoutCommitOrExactSha1Proof() {
        val decision = DeletePolicy.evaluate(
            DeleteEvidence(
                status = UploadStatus.COMPLETED,
                uploadedAndCommitted = false,
                exactSha1Matched = false,
                allTargetsConfirmedExact = true,
            ),
        )
        assertTrue(decision is DeleteDecision.Keep)
    }
}
