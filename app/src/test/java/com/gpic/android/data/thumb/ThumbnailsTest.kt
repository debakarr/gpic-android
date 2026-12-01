@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package com.gpic.android.data.thumb

import android.app.Application
import coil.ComponentRegistry
import coil.ImageLoader
import coil.decode.DataSource
import coil.disk.DiskCache
import coil.fetch.SourceResult
import coil.memory.MemoryCache
import coil.request.DefaultRequestOptions
import coil.request.Disposable
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.Options
import com.gpic.android.data.dji.DjiFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThumbnailsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun cacheKeysAreStableAndReflectInputs() {
        val k1 = thumbCacheKey("content://media/1", 144, 1_700_000_000L)
        val k2 = thumbCacheKey("content://media/1", 144, 1_700_000_000L)
        assertEquals(k1, k2)
        assertNotEquals(k1, thumbCacheKey("content://media/2", 144, 1_700_000_000L))
        assertNotEquals(k1, thumbCacheKey("content://media/1", 192, 1_700_000_000L))
        assertNotEquals(k1, thumbCacheKey("content://media/1", 144, 1_700_000_001L))

        val c1 = cameraThumbCacheKey(0, "MISC/THM/DJI_001/DJI_0001.scr", 1_700_000_000L)
        assertEquals("camera:0:MISC/THM/DJI_001/DJI_0001.scr|1700000000", c1)
        assertEquals(c1, cameraThumbCacheKey(0, "MISC/THM/DJI_001/DJI_0001.scr", 1_700_000_000L))
        assertNotEquals(c1, cameraThumbCacheKey(1, "MISC/THM/DJI_001/DJI_0001.scr", 1_700_000_000L))
        assertNotEquals(c1, cameraThumbCacheKey(0, "MISC/THM/DJI_001/DJI_0002.scr", 1_700_000_000L))
        assertNotEquals(c1, cameraThumbCacheKey(0, "MISC/THM/DJI_001/DJI_0001.scr", 1_700_000_999L))
    }

    @Test
    fun rawUnsupportedAndVideoDetection() {
        val rawExts = listOf("dng", "cr2", "cr3", "nef", "arw", "orf", "raf", "rw2", "pef", "sr2")
        for (ext in rawExts) {
            assertTrue("expected RAW for .$ext", isRawOrUnsupported("IMG_001.$ext"))
            assertTrue("expected RAW for .${ext.uppercase()}", isRawOrUnsupported("IMG_001.${ext.uppercase()}"))
            assertFalse("RAW is not video: .$ext", isVideoName("IMG_001.$ext"))
        }

        assertTrue(isRawOrUnsupported("notes.txt"))
        assertTrue(isRawOrUnsupported("document.pdf"))
        assertTrue(isRawOrUnsupported("no_extension"))

        for (photo in listOf("a.jpg", "b.JPEG", "c.png", "d.heic", "e.HEIF", "f.webp", "g.avif")) {
            assertFalse("supported photo: $photo", isRawOrUnsupported(photo))
            assertFalse("not video: $photo", isVideoName(photo))
        }

        for (video in listOf("clip.mp4", "clip.MOV", "clip.mkv", "clip.avi", "clip.3gp")) {
            assertFalse("supported video: $video", isRawOrUnsupported(video))
            assertTrue("video: $video", isVideoName(video))
        }
    }

    @Test
    fun djiFileFieldsAndThumbRequestEquality() {
        val compat = DjiFile("a.jpg", 100L, 1234L)
        assertNull(compat.thumbUri)
        assertNull(compat.cameraThumbPath)
        assertEquals(0, compat.cameraStorage)

        val cam = DjiFile(
            displayName = "DJI_0001.MP4",
            sizeBytes = 5000L,
            lastModified = 9000L,
            cameraPath = "DCIM/DJI_001/DJI_0001.MP4",
            cameraStorage = 1,
            cameraThumbPath = "MISC/THM/DJI_001/DJI_0001.scr",
        )
        assertEquals("camera:1:DCIM/DJI_001/DJI_0001.MP4", cam.key)
        assertEquals("MISC/THM/DJI_001/DJI_0001.scr", cam.cameraThumbPath)

        val r1 = ThumbRequest("k", "a.jpg", 192, 100L, cameraThumbPath = "p", fetchCameraThumb = { null })
        val r2 = ThumbRequest("k", "a.jpg", 192, 100L, cameraThumbPath = "p", fetchCameraThumb = { byteArrayOf(1) })
        val r3 = ThumbRequest("k", "a.jpg", 192, 100L, cameraThumbPath = "p", fetchCameraThumb = null)
        assertEquals(r1, r2)
        assertEquals(r1.hashCode(), r2.hashCode())
        assertNotEquals(r1, r3)
    }

    @Test
    fun fetcherFactoriesRejectRawAndMissingSources() {
        val disk = DiskCache.Builder().directory(tmp.newFolder("factory-thumbs")).maxSizeBytes(1024L * 1024L).build()
        val loader = TestImageLoader(FakeMemoryCache(), disk)
        val options = Options(Application())

        val videoFactory = VideoFrameFetcher.Factory()
        val camFactory = CameraThumbFetcher.Factory()

        val rawReq = ThumbRequest("k1", "IMG_001.DNG", thumbUri = "content://x/1", cameraThumbPath = "MISC/THM/1.scr")
        assertNull(videoFactory.create(rawReq, options, loader))
        assertNull(camFactory.create(rawReq, options, loader))

        val photoReq = ThumbRequest("k2", "IMG_001.JPG", thumbUri = "content://x/2")
        assertNull(videoFactory.create(photoReq, options, loader))
        assertNull(camFactory.create(photoReq, options, loader))

        val videoNoUri = ThumbRequest("k3", "VID_001.MP4", thumbUri = null)
        assertNull(videoFactory.create(videoNoUri, options, loader))

        val videoWithUri = ThumbRequest("k4", "VID_001.MP4", thumbUri = "file:///tmp/v.mp4")
        assertNotNull(videoFactory.create(videoWithUri, options, loader))

        val camReq = ThumbRequest("k5", "VID_002.MP4", cameraThumbPath = "MISC/THM/2.scr", cameraStorage = 0)
        assertNotNull(camFactory.create(camReq, options, loader))
    }

    @Test
    fun cameraFetcherCachesToDiskAndHandlesDisconnectGracefully() = runBlocking {
        val disk = DiskCache.Builder().directory(tmp.newFolder("cam-thumbs")).maxSizeBytes(1024L * 1024L).build()
        val loader = TestImageLoader(FakeMemoryCache(), disk)
        val options = Options(Application())
        val camFactory = CameraThumbFetcher.Factory()

        // Disconnected (no fetch provider) and nothing in disk cache -> returns null without crashing
        val disconnectedReq = ThumbRequest(
            key = "camera:0:DCIM/DJI_001.MP4",
            displayName = "DJI_001.MP4",
            modifiedMs = 5000L,
            cameraThumbPath = "MISC/THM/DJI_001.scr",
            cameraStorage = 0,
            fetchCameraThumb = null,
        )
        val disconnectedFetcher = camFactory.create(disconnectedReq, options, loader)!!
        assertNull(disconnectedFetcher.fetch())

        // Connected -> fetches bytes and writes to DiskCache under camera:<storage>:<path>|mtime
        val payload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val connectedReq = disconnectedReq.copy(fetchCameraThumb = { payload })
        val fetched = camFactory.create(connectedReq, options, loader)!!.fetch() as SourceResult
        assertEquals(DataSource.NETWORK, fetched.dataSource)
        fetched.source.close()

        val expectedDiskKey = cameraThumbCacheKey(0, "MISC/THM/DJI_001.scr", 5000L)
        disk.openSnapshot(expectedDiskKey).use { snap ->
            assertNotNull(snap)
        }

        // Subsequent load while disconnected serves from DiskCache
        val offlineHit = camFactory.create(disconnectedReq, options, loader)!!.fetch() as SourceResult
        assertEquals(DataSource.DISK, offlineHit.dataSource)
        val readBack = offlineHit.source.source().use { it.readByteArray() }
        assertArrayEquals(payload, readBack)
    }

    @Test
    fun evictDropsTargetMemoryAndDiskEntriesOnly() {
        val mem = FakeMemoryCache()
        val disk = DiskCache.Builder().directory(tmp.newFolder("evict-thumbs")).maxSizeBytes(1024L * 1024L).build()
        val loader = TestImageLoader(mem, disk)

        val targetKey = "content://media/42"
        val targetUri = "content://media/42"
        val targetMtime = 1_700_000_000L
        val camPath = "MISC/THM/DJI_042.scr"

        // Target entries (multiple sizes in memory + disk entries)
        mem.putKey(thumbCacheKey(targetKey, 144, targetMtime))
        mem.putKey(thumbCacheKey(targetKey, 192, targetMtime))
        mem.putKey(cameraThumbCacheKey(1, camPath, targetMtime))
        writeDisk(disk, diskThumbCacheKey(targetKey, targetMtime), byteArrayOf(1, 2, 3))
        writeDisk(disk, cameraThumbCacheKey(1, camPath, targetMtime), byteArrayOf(4, 5, 6))

        // Sibling entries that must survive eviction
        val siblingKey = "content://media/420"
        val otherMtimeKey = thumbCacheKey(targetKey, 192, targetMtime + 1)
        mem.putKey(thumbCacheKey(siblingKey, 192, targetMtime))
        mem.putKey(otherMtimeKey)
        writeDisk(disk, diskThumbCacheKey(siblingKey, targetMtime), byteArrayOf(7, 8))
        writeDisk(disk, diskThumbCacheKey(targetKey, targetMtime + 1), byteArrayOf(9, 10))

        evict(
            imageLoader = loader,
            key = targetKey,
            modifiedMs = targetMtime,
            thumbUri = targetUri,
            cameraThumbPath = camPath,
            cameraStorage = 1,
        )

        // Target memory entries gone
        assertFalse(MemoryCache.Key(thumbCacheKey(targetKey, 144, targetMtime)) in mem.keys)
        assertFalse(MemoryCache.Key(thumbCacheKey(targetKey, 192, targetMtime)) in mem.keys)
        assertFalse(MemoryCache.Key(cameraThumbCacheKey(1, camPath, targetMtime)) in mem.keys)

        // Target disk entries gone
        assertNull(disk.openSnapshot(diskThumbCacheKey(targetKey, targetMtime)))
        assertNull(disk.openSnapshot(cameraThumbCacheKey(1, camPath, targetMtime)))

        // Sibling and different-mtime entries preserved
        assertTrue(MemoryCache.Key(thumbCacheKey(siblingKey, 192, targetMtime)) in mem.keys)
        assertTrue(MemoryCache.Key(otherMtimeKey) in mem.keys)
        disk.openSnapshot(diskThumbCacheKey(siblingKey, targetMtime)).use { assertNotNull(it) }
        disk.openSnapshot(diskThumbCacheKey(targetKey, targetMtime + 1)).use { assertNotNull(it) }
    }

    private fun writeDisk(disk: DiskCache, key: String, bytes: ByteArray) {
        val editor = disk.openEditor(key)!!
        disk.fileSystem.write(editor.data) { write(bytes) }
        editor.commit()
    }

    private class FakeMemoryCache : MemoryCache {
        private val stored = LinkedHashMap<MemoryCache.Key, MemoryCache.Value?>()
        override val size: Int get() = stored.size
        override val maxSize: Int get() = 1024 * 1024
        override val keys: Set<MemoryCache.Key> get() = stored.keys.toSet()
        fun putKey(key: String) { stored[MemoryCache.Key(key)] = null }
        override fun get(key: MemoryCache.Key): MemoryCache.Value? = stored[key]
        override fun set(key: MemoryCache.Key, value: MemoryCache.Value) { stored[key] = value }
        override fun remove(key: MemoryCache.Key): Boolean = (key in stored).also { stored.remove(key) }
        override fun clear() = stored.clear()
        override fun trimMemory(level: Int) {}
    }

    private class TestImageLoader(
        override val memoryCache: MemoryCache?,
        override val diskCache: DiskCache?,
    ) : ImageLoader {
        override val defaults: DefaultRequestOptions = DefaultRequestOptions()
        override val components: ComponentRegistry = ComponentRegistry()
        override fun enqueue(request: ImageRequest): Disposable = throw UnsupportedOperationException()
        override suspend fun execute(request: ImageRequest): ImageResult = throw UnsupportedOperationException()
        override fun shutdown() {}
        override fun newBuilder(): ImageLoader.Builder = throw UnsupportedOperationException()
    }
}
