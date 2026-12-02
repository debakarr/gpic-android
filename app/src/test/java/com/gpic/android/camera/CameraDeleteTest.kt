package com.gpic.android.camera

import com.gpic.android.camera.osmosis.core.CameraFile
import com.gpic.android.data.dji.DjiFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraDeleteTest {

    private class FakeCameraDeleteSession(
        override var isConnected: Boolean = true,
        private val deleteHandler: (storage: Int, handles: List<Long>) -> Int? = { _, _ -> 0 },
        private val listHandler: () -> List<CameraFile>? = { emptyList() },
    ) : CameraDeleteSession {
        val deleteCalls = mutableListOf<Pair<Int, List<Long>>>()
        var listCalls = 0

        override fun deleteHandles(storage: Int, handles: List<Long>): Int? {
            deleteCalls += storage to handles
            return deleteHandler(storage, handles)
        }

        override fun listFiles(): List<CameraFile>? {
            listCalls++
            return listHandler()
        }
    }

    private fun camDji(
        name: String,
        storage: Int = 0,
        folder: String = "DCIM/DJI_001",
        handle: Long = 0L,
        cmdHandle: Long = 0L,
    ): DjiFile = DjiFile(
        displayName = name,
        sizeBytes = 1024L,
        lastModified = 1_700_000_000_000L,
        cameraPath = "$folder/$name",
        cameraStorage = storage,
        cameraHandle = handle,
        cameraCmdHandle = cmdHandle,
        group = folder,
    )

    private fun listed(
        name: String,
        storage: Int = 0,
        folder: String = "DCIM/DJI_001",
        handle: Long = 0L,
    ): CameraFile = CameraFile(
        path = "$folder/$name",
        thumbPath = "",
        storage = storage,
        handle = handle,
    )

    @Test
    fun selectsHandleForVideosAndCmdHandleForPhotosAndFailsWhenBothZero() {
        val video = camDji("DJI_0001.MP4", storage = 0, handle = 0x00040010L, cmdHandle = 0x00040011L)
        val photo = camDji("DJI_0002.JPG", storage = 0, handle = 0L, cmdHandle = 0x00040020L)
        val missing = camDji("DJI_0003.JPG", storage = 0, handle = 0L, cmdHandle = 0L)

        val session = FakeCameraDeleteSession(listHandler = { emptyList() })
        val results = CameraDeleter(session).delete(listOf(video, photo, missing))

        assertEquals(
            listOf(
                0 to listOf(0x00040010L),
                0 to listOf(0x00040020L),
            ),
            session.deleteCalls,
        )
        assertEquals(1, session.listCalls)
        assertNull(results[video.key])
        assertNull(results[photo.key])
        val missingErr = results[missing.key]
        assertNotNull(missingErr)
        assertTrue(missingErr!!.contains("handle", ignoreCase = true))
    }

    @Test
    fun groupsDeletesByCameraStorage() {
        val sd1 = camDji("SD_1.MP4", storage = 0, handle = 0x00040001L)
        val int1 = camDji("INT_1.MP4", storage = 1, handle = 0x40040001L)
        val sd2 = camDji("SD_2.MP4", storage = 0, handle = 0x00040002L)
        val int2 = camDji("INT_2.MP4", storage = 1, handle = 0x40040002L)

        val session = FakeCameraDeleteSession(listHandler = { emptyList() })
        val results = CameraDeleter(session).delete(listOf(sd1, int1, sd2, int2))

        // All storage=0 handles must be sent together before storage=1 handles.
        assertEquals(
            listOf(
                0 to listOf(0x00040001L),
                0 to listOf(0x00040002L),
                1 to listOf(0x40040001L),
                1 to listOf(0x40040002L),
            ),
            session.deleteCalls,
        )
        assertEquals(4, results.size)
        assertTrue(results.values.all { it == null })
    }

    @Test
    fun timeoutNeverRetriesHandleAndReportsMayStillExist() {
        val f1 = camDji("DJI_0010.MP4", storage = 0, handle = 0x00040100L)
        val f2 = camDji("DJI_0011.MP4", storage = 0, handle = 0x00040110L)

        val session = FakeCameraDeleteSession(
            deleteHandler = { _, handles ->
                if (handles.single() == 0x00040100L) null else 0
            },
            listHandler = { emptyList() },
        )
        val results = CameraDeleter(session).delete(listOf(f1, f2))

        // Handle 0x00040100L was attempted ONCE and never retried.
        assertEquals(1, session.deleteCalls.count { it.second == listOf(0x00040100L) })
        assertEquals(CameraDeleter.TIMEOUT_ERROR, results[f1.key])
        assertTrue(results[f1.key]!!.contains("may still exist", ignoreCase = true))
        // Second file succeeded and verified absent.
        assertNull(results[f2.key])
    }

    @Test
    fun unknownProtocolStatusStopsBatchAndReportsRemainingAsSkipped() {
        val f1 = camDji("DJI_0020.MP4", storage = 0, handle = 0x00040200L)
        val f2 = camDji("DJI_0021.MP4", storage = 0, handle = 0x00040210L)
        val f3 = camDji("DJI_0022.MP4", storage = 0, handle = 0x00040220L)
        val f4 = camDji("DJI_0023.MP4", storage = 1, handle = 0x40040230L)

        val session = FakeCameraDeleteSession(
            deleteHandler = { _, handles ->
                when (handles.single()) {
                    0x00040200L -> 0
                    0x00040210L -> 0x00d6
                    else -> 0
                }
            },
            listHandler = { emptyList() },
        )
        val results = CameraDeleter(session).delete(listOf(f1, f2, f3, f4))

        // Batch stopped on f2; f3 and f4 were never sent to the camera.
        assertEquals(
            listOf(
                0 to listOf(0x00040200L),
                0 to listOf(0x00040210L),
            ),
            session.deleteCalls,
        )
        // f1 (already acked 0 before f2 failed) was verified absent via re-list.
        assertEquals(1, session.listCalls)
        assertNull(results[f1.key])
        assertTrue(results[f2.key]!!.contains("0x00d6"))
        assertTrue(results[f3.key]!!.contains("skipped", ignoreCase = true))
        assertTrue(results[f4.key]!!.contains("skipped", ignoreCase = true))
    }

    @Test
    fun relistVerificationDetectsSurvivingFileAndFailedRelist() {
        val gone = camDji("GONE.MP4", storage = 0, handle = 0x00040300L)
        val survivor = camDji("STAYS.MP4", storage = 0, handle = 0x00040310L)

        val sessionWithSurvivor = FakeCameraDeleteSession(
            listHandler = { listOf(listed("STAYS.MP4", storage = 0, handle = 0x00040310L)) },
        )
        val results1 = CameraDeleter(sessionWithSurvivor).delete(listOf(gone, survivor))
        assertNull(results1[gone.key])
        assertEquals(CameraDeleter.STILL_PRESENT_ERROR, results1[survivor.key])

        // Re-list fails (returns null) -> files are not marked deleted.
        val sessionRelistFails = FakeCameraDeleteSession(listHandler = { null })
        val results2 = CameraDeleter(sessionRelistFails).delete(listOf(gone))
        assertNotNull(results2[gone.key])
        assertTrue(results2[gone.key]!!.contains("may still exist", ignoreCase = true))
    }

    @Test
    fun disconnectedSessionReportsErrorWithoutIssuingDeletes() {
        val f = camDji("OFFLINE.MP4", storage = 0, handle = 0x00040400L)
        val session = FakeCameraDeleteSession(isConnected = false)
        val results = CameraDeleter(session).delete(listOf(f))

        assertTrue(session.deleteCalls.isEmpty())
        assertEquals(0, session.listCalls)
        assertTrue(results[f.key]!!.contains("disconnected", ignoreCase = true))
    }
}
