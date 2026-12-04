package com.gpic.android.ui.screens.viewer

import com.gpic.android.data.progress.FileProgress
import com.gpic.android.data.progress.UploadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerHelpersTest {
    @Test
    fun zoomClampAndPanGate() {
        assertEquals(1f, ViewerMath.clampScale(0.2f), 0.001f)
        assertEquals(5f, ViewerMath.clampScale(8.5f), 0.001f)
        assertEquals(2.5f, ViewerMath.clampScale(2.5f), 0.001f)

        assertFalse(ViewerMath.shouldConsumePan(1f))
        assertFalse(ViewerMath.shouldConsumePan(1.01f))
        assertTrue(ViewerMath.shouldConsumePan(1.05f))
        assertTrue(ViewerMath.shouldConsumePan(2.5f))
    }

    @Test
    fun panOffsetClampsWithinScaledBounds() {
        assertEquals(0f to 0f, ViewerMath.clampOffset(100f, -50f, 1f, 1000f, 2000f))
        // At 2× on 1000×2000, maxX = (2000 - 1000)/2 = 500, maxY = (4000 - 2000)/2 = 1000
        val (ox, oy) = ViewerMath.clampOffset(700f, -1500f, 2f, 1000f, 2000f)
        assertEquals(500f, ox, 0.001f)
        assertEquals(-1000f, oy, 0.001f)
    }

    @Test
    fun contentScaleFitClampsToRenderedImageBounds() {
        // Landscape 2000×1000 inside portrait 1000×2000 container fits to 1000×500.
        val (fitW, fitH) = ViewerMath.fittedSize(1000f, 2000f, 2000f, 1000f)
        assertEquals(1000f, fitW, 0.001f)
        assertEquals(500f, fitH, 0.001f)

        // At 2× zoom, scaled image is 2000×1000: horizontal pan allowed (±500), vertical pan stays 0 (no black bar pan).
        val (ox2, oy2) = ViewerMath.clampOffset(900f, 400f, 2f, 1000f, 2000f, 2000f, 1000f)
        assertEquals(500f, ox2, 0.001f)
        assertEquals(0f, oy2, 0.001f)

        // At 5× zoom, scaled image is 5000×2500: maxX = 2000, maxY = (2500 - 2000)/2 = 250.
        val (ox5, oy5) = ViewerMath.clampOffset(-2500f, 900f, 5f, 1000f, 2000f, 2000f, 1000f)
        assertEquals(-2000f, ox5, 0.001f)
        assertEquals(250f, oy5, 0.001f)

        // Portrait 1000×2000 inside landscape 2000×1000 container fits to 500×1000.
        val (pOx, pOy) = ViewerMath.clampOffset(300f, -800f, 2f, 2000f, 1000f, 1000f, 2000f)
        assertEquals(0f, pOx, 0.001f)
        assertEquals(-500f, pOy, 0.001f)
    }

    @Test
    fun zoomedEdgeYieldHorizontalPanToPager() {
        // Container 1000×2000, image 2000×1000 (fitted 1000×500). At 2× zoom, maxX = 500, maxY = 0.
        assertFalse(ViewerMath.shouldConsumePan(1f, 20f, 0f, 0f, 1000f, 2000f, 2000f, 1000f))

        // Mid-pan: both left and right drags consumed.
        assertTrue(ViewerMath.shouldConsumePan(2f, 20f, 0f, 0f, 1000f, 2000f, 2000f, 1000f))
        assertTrue(ViewerMath.shouldConsumePan(2f, -20f, 0f, 0f, 1000f, 2000f, 2000f, 1000f))

        // At left edge (+500): dragging right yields to pager, dragging left pans back inside.
        assertFalse(ViewerMath.shouldConsumePan(2f, 25f, 2f, 500f, 1000f, 2000f, 2000f, 1000f))
        assertTrue(ViewerMath.shouldConsumePan(2f, -25f, 2f, 500f, 1000f, 2000f, 2000f, 1000f))

        // At right edge (-500): dragging left yields to pager, dragging right pans back inside.
        assertFalse(ViewerMath.shouldConsumePan(2f, -25f, 2f, -500f, 1000f, 2000f, 2000f, 1000f))
        assertTrue(ViewerMath.shouldConsumePan(2f, 25f, 2f, -500f, 1000f, 2000f, 2000f, 1000f))

        // Vertical-dominant drag at horizontal edge stays consumed.
        assertTrue(ViewerMath.shouldConsumePan(2f, 5f, 30f, 500f, 1000f, 2000f, 2000f, 1000f))

        // Narrow portrait image (500×2000 in 1000×2000) at 1.5× (fitted 500 -> 750 < 1000, maxX = 0):
        // horizontal drags yield immediately so pager still swipes.
        assertFalse(ViewerMath.shouldConsumePan(1.5f, 20f, 0f, 0f, 1000f, 2000f, 500f, 2000f))
    }

    @Test
    fun doubleTapTogglesAndAnchorsOffset() {
        val (s1, ox1, oy1) = ViewerMath.doubleTapTarget(1f, 500f, 1000f, 1000f, 2000f)
        assertEquals(2.5f, s1, 0.001f)
        assertEquals(0f, ox1, 0.001f)
        assertEquals(0f, oy1, 0.001f)

        // Tapping top-left corner shifts image right/down up to clamped max
        val (s2, ox2, oy2) = ViewerMath.doubleTapTarget(1f, 0f, 0f, 1000f, 2000f)
        assertEquals(2.5f, s2, 0.001f)
        assertEquals(750f, ox2, 0.001f)
        assertEquals(1500f, oy2, 0.001f)

        // Tapping again resets to 1×
        val (s3, ox3, oy3) = ViewerMath.doubleTapTarget(2.5f, 200f, 400f, 1000f, 2000f)
        assertEquals(1f, s3, 0.001f)
        assertEquals(0f, ox3, 0.001f)
        assertEquals(0f, oy3, 0.001f)
    }

    @Test
    fun pinchTransformStepZoomsAroundCentroidAndClamps() {
        // Pinch 100px right of center on 1000×2000 (center = 500, 1000) to 2×
        val (s, ox, oy) = ViewerMath.pinchTransformStep(
            currentScale = 1f,
            offsetX = 0f,
            offsetY = 0f,
            zoomChange = 2f,
            panX = 0f,
            panY = 0f,
            centroidX = 600f,
            centroidY = 1000f,
            width = 1000f,
            height = 2000f,
        )
        assertEquals(2f, s, 0.001f)
        assertEquals(-100f, ox, 0.001f)
        assertEquals(0f, oy, 0.001f)

        // Zooming back to 1× resets offset
        val (sReset, oxReset, oyReset) = ViewerMath.pinchTransformStep(
            currentScale = 2f,
            offsetX = -100f,
            offsetY = 50f,
            zoomChange = 0.5f,
            panX = 10f,
            panY = 10f,
            centroidX = Float.NaN,
            centroidY = Float.NaN,
            width = 1000f,
            height = 2000f,
        )
        assertEquals(1f, sReset, 0.001f)
        assertEquals(0f, oxReset, 0.001f)
        assertEquals(0f, oyReset, 0.001f)
    }

    @Test
    fun dimensionsAndExifOrientationSwap() {
        assertNull(ViewerMetadata.formatDimensions(0, 1080))
        assertNull(ViewerMetadata.formatDimensions(1920, -1))
        assertEquals("1920 × 1080", ViewerMetadata.formatDimensions(1920, 1080))

        assertEquals(1920 to 1080, ViewerMetadata.orientedDimensions(1920, 1080, 1))
        assertEquals(1080 to 1920, ViewerMetadata.orientedDimensions(1920, 1080, 6))
        assertEquals(1080 to 1920, ViewerMetadata.orientedDimensions(1920, 1080, 8))
    }

    @Test
    fun gpsFormattingAndIso6709Parsing() {
        assertNull(ViewerMetadata.formatGps(null, 10.0))
        assertNull(ViewerMetadata.formatGps(0.0, 0.0))
        assertNull(ViewerMetadata.formatGps(Double.NaN, 10.0))
        assertEquals("37.77490, -122.41940", ViewerMetadata.formatGps(37.7749, -122.4194))

        assertNull(ViewerMetadata.parseIso6709Location(null))
        assertNull(ViewerMetadata.parseIso6709Location("+0.0000+0.0000/"))
        assertNull(ViewerMetadata.parseIso6709Location("invalid"))
        val parsed = ViewerMetadata.parseIso6709Location("+28.6139+077.2090+216.0/")
        assertNotNull(parsed)
        assertEquals(28.6139, parsed!!.first, 0.0001)
        assertEquals(77.2090, parsed.second, 0.0001)
    }

    @Test
    fun uploadStatusFormattingAndMimeTypes() {
        assertEquals("Not uploaded", ViewerMetadata.formatUploadStatus(null))
        assertEquals("Uploaded", ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.COMPLETED)))
        assertEquals("Already backed up", ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.SKIPPED)))
        assertEquals(
            "Uploading (50%)",
            ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", totalBytes = 100, bytesUploaded = 50, status = UploadStatus.UPLOADING)),
        )
        assertEquals(
            "Failed: timeout",
            ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.ERROR, error = "timeout")),
        )

        assertEquals("image/jpeg", ViewerMetadata.mimeTypeFor("IMG_001.JPG", isVideo = false))
        assertEquals("video/quicktime", ViewerMetadata.mimeTypeFor("clip.MOV", isVideo = true))
        assertEquals("video/mp4", ViewerMetadata.mimeTypeFor("DJI_001.mp4", isVideo = true))
        assertEquals("0:05", ViewerMetadata.formatClock(5_000L))
        assertEquals("1:02:03", ViewerMetadata.formatClock(3_723_000L))
        assertEquals("Preparing", ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.PREPARING)))
        assertEquals("Hashing", ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.HASHING)))
        assertEquals("Checking library", ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.CHECKING)))
        assertEquals("Rejected by Google Photos", ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.REJECTED)))
        assertEquals(
            "Rejected: invalid image",
            ViewerMetadata.formatUploadStatus(FileProgress("k", "a.jpg", status = UploadStatus.REJECTED, error = "invalid image")),
        )
    }

    @Test
    fun uploadActionStateHandlesTerminalRejectedAndIndeterminatePhases() {
        val idle = ViewerMetadata.uploadActionState(null, batchBusy = false)
        assertEquals("Upload", idle.label)
        assertTrue(idle.canTap)
        assertFalse(idle.isIndeterminate)

        listOf(
            UploadStatus.PENDING to "Queued",
            UploadStatus.QUEUED to "Queued",
            UploadStatus.PREPARING to "Preparing",
            UploadStatus.HASHING to "Hashing",
            UploadStatus.CHECKING to "Checking",
            UploadStatus.COMMITTING to "Finishing",
        ).forEach { (status, expectedLabel) ->
            val st = ViewerMetadata.uploadActionState(FileProgress("k", "a.jpg", status = status), batchBusy = false)
            assertEquals(expectedLabel, st.label)
            assertTrue(st.isActive)
            assertTrue(st.isIndeterminate)
            assertFalse(st.canTap)
        }

        val uploading = ViewerMetadata.uploadActionState(
            FileProgress("k", "a.jpg", totalBytes = 100, bytesUploaded = 42, status = UploadStatus.UPLOADING),
            batchBusy = false,
        )
        assertEquals("42%", uploading.label)
        assertFalse(uploading.isIndeterminate)
        assertFalse(uploading.canTap)

        val rejected = ViewerMetadata.uploadActionState(
            FileProgress("k", "a.jpg", status = UploadStatus.REJECTED, error = "bad webp"),
            batchBusy = false,
        )
        assertEquals("Rejected", rejected.label)
        assertTrue(rejected.isRejected)
        assertFalse(rejected.canTap)

        val completed = ViewerMetadata.uploadActionState(
            FileProgress("k", "a.jpg", status = UploadStatus.COMPLETED),
            batchBusy = false,
        )
        assertEquals("Backed up", completed.label)
        assertTrue(completed.isDone)
        assertFalse(completed.canTap)

        val failed = ViewerMetadata.uploadActionState(
            FileProgress("k", "a.jpg", status = UploadStatus.ERROR),
            batchBusy = false,
        )
        assertEquals("Retry", failed.label)
        assertTrue(failed.isFailed)
        assertTrue(failed.canTap)

        val failedWhileBusy = ViewerMetadata.uploadActionState(
            FileProgress("k", "a.jpg", status = UploadStatus.ERROR),
            batchBusy = true,
        )
        assertFalse(failedWhileBusy.canTap)
    }
}
