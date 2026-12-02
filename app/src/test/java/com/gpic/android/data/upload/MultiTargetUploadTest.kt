package com.gpic.android.data.upload

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import com.gpic.android.data.api.GooglePhotosApi
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.cache.AccountState
import com.gpic.android.data.cache.UploadHistory
import com.gpic.android.data.dji.DjiFile
import com.gpic.android.data.progress.SpeedEstimator
import com.gpic.android.data.progress.UploadRunPhase
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.progress.buildUploadUiState
import com.google.protobuf.ByteString
import gphotos.CommitTokenOuterClass
import gphotos.CommitUploadOuterClass
import gphotos.CommitUploadResponseOuterClass
import gphotos.HashCheckOuterClass
import gphotos.RemoteMatchesOuterClass
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

class MultiTargetUploadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class TestContext(
        private val files: File,
        private val cache: File,
    ) : ContextWrapper(null) {
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = cache
        override fun getExternalFilesDir(type: String?): File = cache
        override fun getApplicationContext(): Context = this
        override fun checkSelfPermission(permission: String): Int = PackageManager.PERMISSION_DENIED
    }

    private fun testContext(): Context =
        TestContext(tmp.newFolder("files_${System.nanoTime()}"), tmp.newFolder("cache_${System.nanoTime()}"))

    private fun cred(email: String, androidId: String = "aid_${email.substringBefore('@')}"): Credential =
        Credential(
            email = email,
            authString = "androidId=$androidId&Email=$email&Token=master_${email}&service=oauth2:https://www.googleapis.com/auth/photos.native",
        )

    private fun jpegBytes(tag: String, size: Int = 2048): ByteArray {
        val out = ByteArray(size)
        // Valid JPEG SOI + APP0 header so MediaSniff passes
        out[0] = 0xFF.toByte()
        out[1] = 0xD8.toByte()
        out[2] = 0xFF.toByte()
        out[3] = 0xE0.toByte()
        val tagBytes = tag.toByteArray()
        for (i in 4 until size) {
            out[i] = tagBytes[(i - 4) % tagBytes.size]
        }
        return out
    }

    private fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun djiFile(name: String, bytes: ByteArray): DjiFile = DjiFile(
        displayName = name,
        sizeBytes = bytes.size.toLong(),
        lastModified = 1_700_000_000_000L,
        file = File("/virtual/$name"),
    )

    private class TrackingMediaSource(
        private val file: DjiFile,
        private val bytes: ByteArray,
        override val singlePass: Boolean = false,
        private val deleteError: String? = null,
    ) : MediaSource {
        override val key: String get() = file.key
        override val displayName: String get() = file.displayName
        override val sizeBytes: Long get() = bytes.size.toLong()
        override val lastModifiedMs: Long get() = file.lastModified

        val sniffReads = AtomicInteger(0)
        val fullReads = AtomicInteger(0)
        val deleteCalls = AtomicInteger(0)
        @Volatile var deleted = false

        override fun checkReadable(): String? = null

        override fun open(offset: Long): InputStream {
            val inner = ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt())
            return object : InputStream() {
                var readCount = 0
                var counted = false

                private fun record(n: Int) {
                    if (n > 0) readCount += n
                    if (!counted && offset == 0L) {
                        if (n == -1 && readCount >= bytes.size) {
                            counted = true
                            fullReads.incrementAndGet()
                        } else if (n == -1 && readCount in 1..MediaSniff.HEAD_BYTES) {
                            counted = true
                            sniffReads.incrementAndGet()
                        }
                    }
                }

                override fun read(): Int {
                    val b = inner.read()
                    record(if (b == -1) -1 else 1)
                    return b
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val r = inner.read(b, off, len)
                    record(r)
                    return r
                }

                override fun close() {
                    if (!counted && offset == 0L && readCount in 1..MediaSniff.HEAD_BYTES) {
                        counted = true
                        sniffReads.incrementAndGet()
                    }
                    inner.close()
                }
            }
        }

        override fun delete(): String? {
            deleteCalls.incrementAndGet()
            if (deleteError == null) deleted = true
            return deleteError
        }
    }

    private class FakeBackend(
        private val existingByHex: Map<String, String> = emptyMap(),
        private val authFailCode: Int? = null,
        private val failCommitForNames: Set<String> = emptySet(),
        private val failUploadForNames: Set<String> = emptySet(),
        private val rateLimit429Count: Int = 0,
        private val mediaKeyPrefix: String = "mk",
    ) {
        val hashChecks = AtomicInteger(0)
        val commits = AtomicInteger(0)
        private val uploadIdToName = mutableMapOf<String, String>()
        private val uploadSeq = AtomicInteger(0)
        private var remaining429 = rateLimit429Count

        fun api(cred: Credential): GooglePhotosApi {
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain -> handle(chain.request()) })
                .build()
            return GooglePhotosApi(
                authString = cred.authString,
                language = cred.language,
                client = client,
                accountId = cred.accountId,
            )
        }

        private fun handle(req: Request): Response {
            val url = req.url.toString()
            return when {
                url.startsWith("https://android.googleapis.com/auth") -> {
                    if (authFailCode != null) {
                        resp(req, authFailCode, "Auth rejected".toByteArray(), "text/plain")
                    } else {
                        val body = "Auth=bearer_ok\nExpiry=${System.currentTimeMillis() / 1000 + 3600}\n".toByteArray()
                        resp(req, 200, body, "text/plain")
                    }
                }
                url.contains("/5084965799730810217") -> { // hashCheck
                    if (remaining429 > 0) {
                        remaining429--
                        return Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(429)
                            .message("Too Many Requests")
                            .header("Retry-After", "0")
                            .body("rate limited".toByteArray().toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                    hashChecks.incrementAndGet()
                    val parsed = HashCheckOuterClass.HashCheck.parseFrom(reqBytes(req))
                    val f1Builder = RemoteMatchesOuterClass.RemoteMatches.RMField1Type.newBuilder()
                    for (item in parsed.field1.field1List) {
                        val hex = GooglePhotosApi.hex(item.sha1Hash.toByteArray())
                        val key = existingByHex[hex]
                        if (key != null) {
                            f1Builder.addField2(
                                RemoteMatchesOuterClass.RemoteMatches.RMField1Type.RMField2Type.newBuilder()
                                    .setField1(
                                        RemoteMatchesOuterClass.RemoteMatches.RMField1Type.RMField2Type.RMField1Inner.newBuilder()
                                            .setSha1Hash(item.sha1Hash)
                                    )
                                    .setField2(
                                        RemoteMatchesOuterClass.RemoteMatches.RMField1Type.RMField2Type.RMField2Inner.newBuilder()
                                            .setMediaKey(key)
                                    )
                            )
                        }
                    }
                    val out = RemoteMatchesOuterClass.RemoteMatches.newBuilder().setField1(f1Builder).build()
                    resp(req, 200, out.toByteArray(), "application/x-protobuf")
                }
                url.startsWith("https://photos.googleapis.com/data/upload/uploadmedia/interactive") && req.method == "POST" -> {
                    val id = "up_${uploadSeq.incrementAndGet()}"
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("X-GUploader-UploadID", id)
                        .body(ByteArray(0).toResponseBody(null))
                        .build()
                }
                url.startsWith("https://photos.googleapis.com/data/upload/uploadmedia/interactive") && req.method == "PUT" -> {
                    // Drain request body
                    reqBytes(req)
                    val id = req.url.queryParameter("upload_id").orEmpty()
                    if (uploadIdToName[id] in failUploadForNames) {
                        return resp(req, 400, "Upload failed".toByteArray(), "text/plain")
                    }
                    val token = CommitTokenOuterClass.CommitToken.newBuilder()
                        .setField1(100L)
                        .setField2(ByteString.copyFromUtf8("commit_tok"))
                        .build()
                    resp(req, 200, token.toByteArray(), "application/x-protobuf")
                }
                url.contains("/16538846908252377752") -> { // commitUpload
                    val parsed = CommitUploadOuterClass.CommitUpload.parseFrom(reqBytes(req))
                    if (parsed.field1List.any { it.fileName in failCommitForNames }) {
                        return resp(req, 400, "Bad request for item".toByteArray(), "text/plain")
                    }
                    commits.incrementAndGet()
                    val builder = CommitUploadResponseOuterClass.CommitUploadResponse.newBuilder()
                    for ((idx, item) in parsed.field1List.withIndex()) {
                        builder.addField1(
                            CommitUploadResponseOuterClass.CommitUploadResponse.Field1Type.newBuilder()
                                .setField3(
                                    CommitUploadResponseOuterClass.CommitUploadResponse.Field1Type.Field3Type.newBuilder()
                                        .setMediaKey("${mediaKeyPrefix}_${item.fileName}_$idx")
                                )
                        )
                    }
                    resp(req, 200, builder.build().toByteArray(), "application/x-protobuf")
                }
                else -> resp(req, 404, "Not found".toByteArray(), "text/plain")
            }
        }

        private fun reqBytes(req: Request): ByteArray {
            val buf = Buffer()
            req.body?.writeTo(buf)
            return buf.readByteArray()
        }

        private fun resp(req: Request, code: Int, body: ByteArray, mime: String): Response =
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "ERR")
                .body(body.toResponseBody(mime.toMediaType()))
                .build()
    }

    @Test
    fun singleHashAndSniffReusedAcrossMultipleTargets() = runBlocking {
        val ctx = testContext()
        val credA = cred("alice_reuse@example.com")
        val credB = cred("bob_reuse@example.com")
        val credC = cred("carol_reuse@example.com")

        val bytes1 = jpegBytes("photo1")
        val bytes2 = jpegBytes("photo2")
        val f1 = djiFile("IMG_0001.JPG", bytes1)
        val f2 = djiFile("IMG_0002.JPG", bytes2)

        val src1 = TrackingMediaSource(f1, bytes1)
        val src2 = TrackingMediaSource(f2, bytes2)
        val sources = mapOf(f1.key to src1, f2.key to src2)

        // Already present on all 3 accounts: hashCheck returns match so uploadStream never reads bytes.
        val existing = mapOf(sha1Hex(bytes1) to "k1", sha1Hex(bytes2) to "k2")
        val backends = mapOf(
            credA.accountId to FakeBackend(existingByHex = existing),
            credB.accountId to FakeBackend(existingByHex = existing),
            credC.accountId to FakeBackend(existingByHex = existing),
        )

        val mgr = UploadManager(
            context = ctx,
            targets = listOf(UploadTarget(credA), UploadTarget(credB), UploadTarget(credC)),
            threads = 2,
            sourceFor = { sources.getValue(it.key) },
            apiFactory = { c -> backends.getValue(c.accountId).api(c) },
        )
        mgr.start(listOf(f1, f2))

        // Across 3 targets, each file is sniffed ONCE and hashed ONCE (not 3 times).
        assertEquals(1, src1.sniffReads.get())
        assertEquals(1, src2.sniffReads.get())
        assertEquals(1, src1.fullReads.get())
        assertEquals(1, src2.fullReads.get())

        assertEquals(3, mgr.targetResults.size)
        assertTrue(mgr.targetResults.all { it.skipped == 2 && it.failed == 0 && it.error == null })
    }

    @Test
    fun sequentialTargetIsolationAndPartialFailureLeavesOtherTargetSucceeding() = runBlocking {
        val ctx = testContext()
        val credA = cred("alice_fail@example.com")
        val credB = cred("bob_ok@example.com")

        val bytes1 = jpegBytes("seq1")
        val bytes2 = jpegBytes("seq2")
        val f1 = djiFile("IMG_0010.JPG", bytes1)
        val f2 = djiFile("IMG_0011.JPG", bytes2)

        val sources = mapOf(f1.key to TrackingMediaSource(f1, bytes1), f2.key to TrackingMediaSource(f2, bytes2))
        val events = mutableListOf<String>()

        // Target A fails auth (401) and had a 429; Target B must still run and succeed completely.
        val backendA = FakeBackend(authFailCode = 401, rateLimit429Count = 2, mediaKeyPrefix = "mkA")
        val backendB = FakeBackend(mediaKeyPrefix = "mkB")

        val mgr = UploadManager(
            context = ctx,
            targets = listOf(UploadTarget(credA), UploadTarget(credB)),
            threads = 2,
            sourceFor = { sources.getValue(it.key) },
            apiFactory = { c ->
                events += c.email
                if (c.accountId == credA.accountId) backendA.api(c) else backendB.api(c)
            },
        )
        mgr.start(listOf(f1, f2))

        // Targets executed sequentially in order A then B.
        assertEquals(listOf(credA.email, credB.email), events)
        assertEquals(2, mgr.targetResults.size)

        val resA = mgr.targetResults[0]
        assertEquals(credA.accountId, resA.accountId)
        assertEquals(0, resA.uploaded)
        assertEquals(2, resA.failed)
        assertNotNull(resA.error)

        val resB = mgr.targetResults[1]
        assertEquals(credB.accountId, resB.accountId)
        assertEquals(2, resB.uploaded)
        assertEquals(0, resB.failed)
        assertNull(resB.error)
        assertTrue(resB.results.all { it.success && it.mediaKey.startsWith("mkB_") })

        // Rate-limit on A must not affect B (clear state after check).
        GooglePhotosApi.clearRateState(credA.accountId)
        GooglePhotosApi.clearRateState(credB.accountId)
    }

    @Test
    fun multiTargetDeleteGatingDeletesOnlyWhenAllTargetsConfirmExactMatchOrCommit() = runBlocking {
        // Case 1: Target A commits, Target B fails -> original MUST be kept.
        val ctx1 = testContext()
        val credA = cred("alice_del1@example.com")
        val credB = cred("bob_del1@example.com")
        val bytes1 = jpegBytes("del1")
        val f1 = djiFile("DEL_0001.JPG", bytes1)
        val srcKeepOnFailure = TrackingMediaSource(f1, bytes1)

        val mgr1 = UploadManager(
            context = ctx1,
            targets = listOf(UploadTarget(credA), UploadTarget(credB)),
            threads = 1,
            deleteAfter = true,
            sourceFor = { srcKeepOnFailure },
            apiFactory = { c ->
                if (c.accountId == credA.accountId) FakeBackend(mediaKeyPrefix = "mkA").api(c)
                else FakeBackend(failCommitForNames = setOf(f1.displayName)).api(c)
            },
        )
        mgr1.start(listOf(f1))
        assertFalse("original must be kept if target B fails", srcKeepOnFailure.deleted)
        assertEquals(0, srcKeepOnFailure.deleteCalls.get())

        // Case 2: Single-pass source matched ONLY via UploadHistory name+size -> MUST NOT delete.
        val ctx2 = testContext()
        val credHistA = cred("alice_hist@example.com")
        val bytesHist = jpegBytes("hist")
        val fHist = djiFile("HIST_0001.JPG", bytesHist)
        val state2 = AccountState.from(ctx2)
        UploadHistory(state2.historyFile(credHistA.accountId), credHistA.accountId).apply {
            record(fHist.displayName, fHist.sizeBytes, "old_mk_a")
            flush()
        }
        val srcSinglePassHist = TrackingMediaSource(fHist, bytesHist, singlePass = true)
        val mgr2 = UploadManager(
            context = ctx2,
            targets = listOf(UploadTarget(credHistA)),
            threads = 1,
            deleteAfter = true,
            sourceFor = { srcSinglePassHist },
            apiFactory = { c -> FakeBackend(mediaKeyPrefix = c.accountId.take(4)).api(c) },
        )
        mgr2.start(listOf(fHist))
        assertFalse("original must be kept when matched only by name+size", srcSinglePassHist.deleted)
        assertEquals(0, srcSinglePassHist.deleteCalls.get())

        // Case 2b: Multi-target single-pass source is staged ONCE and uploaded to both A & B;
        // if B fails, original is still kept.
        val ctx2b = testContext()
        val credStageA = cred("alice_stage@example.com")
        val credStageB = cred("bob_stage@example.com")
        val bytesStage = jpegBytes("stage")
        val fStage = djiFile("STAGE_0001.JPG", bytesStage)
        val srcSinglePassMulti = TrackingMediaSource(fStage, bytesStage, singlePass = true)
        val backendStageA = FakeBackend(mediaKeyPrefix = "stA")
        val backendStageB = FakeBackend(failCommitForNames = setOf(fStage.displayName), mediaKeyPrefix = "stB")
        val mgr2b = UploadManager(
            context = ctx2b,
            targets = listOf(UploadTarget(credStageA), UploadTarget(credStageB)),
            threads = 1,
            deleteAfter = true,
            sourceFor = { srcSinglePassMulti },
            apiFactory = { c ->
                if (c.accountId == credStageA.accountId) backendStageA.api(c) else backendStageB.api(c)
            },
        )
        mgr2b.start(listOf(fStage))
        assertEquals("single-pass source must be read once for staging", 1, srcSinglePassMulti.fullReads.get())
        assertEquals(1, backendStageA.commits.get())
        assertFalse("original must be kept if second target fails commit", srcSinglePassMulti.deleted)
        assertEquals(0, srcSinglePassMulti.deleteCalls.get())

        // Case 3: Target A commits and Target B has exact SHA-1 match -> original IS deleted once.
        val ctx3 = testContext()
        val credAllA = cred("alice_del3@example.com")
        val credAllB = cred("bob_del3@example.com")
        val bytes3 = jpegBytes("del3")
        val f3 = djiFile("DEL_0003.JPG", bytes3)
        val srcDelete = TrackingMediaSource(f3, bytes3)
        val mgr3 = UploadManager(
            context = ctx3,
            targets = listOf(UploadTarget(credAllA), UploadTarget(credAllB)),
            threads = 1,
            deleteAfter = true,
            sourceFor = { srcDelete },
            apiFactory = { c ->
                if (c.accountId == credAllA.accountId) FakeBackend(mediaKeyPrefix = "mkA").api(c)
                else FakeBackend(existingByHex = mapOf(sha1Hex(bytes3) to "existing_b")).api(c)
            },
        )
        mgr3.start(listOf(f3))
        assertTrue("original must be deleted once every target confirms commit or exact SHA-1", srcDelete.deleted)
        assertEquals(1, srcDelete.deleteCalls.get())
    }

    @Test
    fun retryTargetFilteringRetriesOnlyFailedTargetFilePairs() = runBlocking {
        val ctx = testContext()
        val credA = cred("alice_retry@example.com")
        val credB = cred("bob_retry@example.com")

        val bytes1 = jpegBytes("retry1")
        val bytes2 = jpegBytes("retry2")
        val f1 = djiFile("R_0001.JPG", bytes1)
        val f2 = djiFile("R_0002.JPG", bytes2)
        val files = listOf(f1, f2)
        val sources = mapOf(f1.key to TrackingMediaSource(f1, bytes1), f2.key to TrackingMediaSource(f2, bytes2))

        // First run: Target A fails f1 (succeeds f2); Target B succeeds both f1 & f2.
        val mgr1 = UploadManager(
            context = ctx,
            targets = listOf(UploadTarget(credA), UploadTarget(credB)),
            threads = 1,
            sourceFor = { sources.getValue(it.key) },
            apiFactory = { c ->
                if (c.accountId == credA.accountId) {
                    FakeBackend(failCommitForNames = setOf(f1.displayName), mediaKeyPrefix = "mkA").api(c)
                } else {
                    FakeBackend(mediaKeyPrefix = "mkB").api(c)
                }
            },
        )
        mgr1.start(files)

        val retryTargets = UploadManager.retryTargetsFor(
            targets = listOf(UploadTarget(credA), UploadTarget(credB)),
            files = files,
            targetResults = mgr1.targetResults,
        )
        // Only Target A with ONLY f1.key should be retried; Target B is completely excluded.
        assertEquals(1, retryTargets.size)
        assertEquals(credA.accountId, retryTargets[0].credential.accountId)
        assertEquals(setOf(f1.key), retryTargets[0].fileKeys)

        // Second run: retry with fixed Target A -> only Target A runs, only f1 is processed.
        val backendARetry = FakeBackend(mediaKeyPrefix = "mkA2")
        val backendBRetry = FakeBackend(mediaKeyPrefix = "mkB2")
        val retryMgr = UploadManager(
            context = ctx,
            targets = retryTargets,
            threads = 1,
            sourceFor = { sources.getValue(it.key) },
            apiFactory = { c ->
                if (c.accountId == credA.accountId) backendARetry.api(c) else backendBRetry.api(c)
            },
        )
        retryMgr.start(files)

        assertEquals(1, retryMgr.targetResults.size)
        assertEquals(1, retryMgr.targetResults[0].uploaded)
        assertEquals(0, retryMgr.targetResults[0].failed)
        assertEquals(1, retryMgr.targetResults[0].results.size)
        assertEquals(f1.key, retryMgr.targetResults[0].results[0].filePath)
        assertEquals(0, backendBRetry.hashChecks.get())
        assertEquals(0, backendBRetry.commits.get())

        // Also check multi-target UploadUiState aggregation.
        val ui = buildUploadUiState(
            runFiles = files,
            progressMap = mgr1.progressFlow.value,
            totalFiles = 4,
            totalBytes = (bytes1.size + bytes2.size) * 2L,
            uploadRunning = false,
            cancelling = false,
            wasCancelled = false,
            notice = null,
            prevMonotonicBytes = 0L,
            speedEstimator = SpeedEstimator(),
            nowMs = 1_000L,
            targetResults = mgr1.targetSummariesFlow.value,
            activeTargetEmail = null,
            runProgressMap = mgr1.runProgressFlow.value,
        )
        assertEquals(UploadRunPhase.COMPLETE_WITH_ERRORS, ui.phase)
        assertEquals(3, ui.uploaded)
        assertEquals(1, ui.failed)
        assertEquals(2, ui.targetResults.size)
        assertEquals(1, ui.errorGroups.size)
        assertEquals(credA.email, ui.errorGroups[0].files[0].accountEmail)
    }

    @Test
    fun batchDeleterReceivesOnlyVerifiedFilesAndSkipsFailedFile() = runBlocking {
        val ctx = testContext()
        val credA = cred("alice_camdel@example.com")

        val b1 = jpegBytes("cam1")
        val b2 = jpegBytes("cam2")
        val b3 = jpegBytes("cam3")
        val f1 = DjiFile("CAM_0001.JPG", b1.size.toLong(), 1_700_000_000_000L, cameraPath = "DCIM/DJI_001/CAM_0001.JPG", cameraStorage = 0, cameraHandle = 0x10L)
        val f2 = DjiFile("CAM_0002.JPG", b2.size.toLong(), 1_700_000_000_000L, cameraPath = "DCIM/DJI_001/CAM_0002.JPG", cameraStorage = 0, cameraHandle = 0x20L)
        val f3 = DjiFile("CAM_0003.JPG", b3.size.toLong(), 1_700_000_000_000L, cameraPath = "DCIM/DJI_001/CAM_0003.JPG", cameraStorage = 0, cameraHandle = 0x30L)
        val sources = mapOf(
            f1.key to TrackingMediaSource(f1, b1),
            f2.key to TrackingMediaSource(f2, b2),
            f3.key to TrackingMediaSource(f3, b3),
        )

        val batchCalls = mutableListOf<List<String>>()
        val mgr = UploadManager(
            context = ctx,
            targets = listOf(UploadTarget(credA)),
            threads = 1,
            deleteAfter = true,
            sourceFor = { sources.getValue(it.key) },
            batchDeleter = { eligible ->
                batchCalls += eligible.map { it.key }
                eligible.associate { it.key to null }
            },
            apiFactory = { c ->
                FakeBackend(failCommitForNames = setOf(f2.displayName), mediaKeyPrefix = "cam").api(c)
            },
        )
        mgr.start(listOf(f1, f2, f3))

        assertEquals(1, batchCalls.size)
        assertEquals(setOf(f1.key, f3.key), batchCalls.single().toSet())
        assertEquals(2, mgr.progress.deleted)
        assertTrue(mgr.progressFlow.value[f1.key]?.deleted == true)
        assertTrue(mgr.progressFlow.value[f1.key]?.message?.contains("deleted from camera") == true)
        assertFalse(mgr.progressFlow.value[f2.key]?.deleted == true)
        assertTrue(mgr.progressFlow.value[f3.key]?.deleted == true)
    }
}
