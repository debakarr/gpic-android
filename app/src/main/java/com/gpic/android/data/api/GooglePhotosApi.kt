package com.gpic.android.data.api

import android.util.Log
import com.gpic.android.data.auth.AuthManager
import com.gpic.android.data.auth.accountIdFromAuth
import gphotos.AddMediaToAlbumOuterClass
import gphotos.CommitTokenOuterClass
import gphotos.CommitUploadOuterClass
import gphotos.CommitUploadResponseOuterClass
import gphotos.CreateAlbumOuterClass
import gphotos.CreateAlbumResponseOuterClass
import gphotos.GetUploadTokenOuterClass
import gphotos.HashCheckOuterClass
import gphotos.RemoteMatchesOuterClass
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Port of `gphotos/api.py` GooglePhotosAPI to Kotlin/OkHttp, conforming to the shared
 * `gpic-core` protocol contract (`core.version` = `core-v1`):
 * - Contract & fixtures: https://github.com/debakarr/gpic-core
 * - Architecture ADR: https://github.com/debakarr/gpic-desktop/blob/master/docs/architecture/0001-shared-core-strategy.md
 *
 * ### Contract Invariants (`core-v1`)
 * - **Batch limits:** [HASH_BATCH] (`100`) hashes per `HashCheck`; [COMMIT_BATCH] (`20`) items per
 *   `CommitUpload` (replies matched strictly by request position); [ALBUM_BATCH] (`250`) keys per
 *   album call.
 * - **SHA-1 boundaries:** `GetUploadToken` `X-Goog-Hash` header uses standard Base64 ([sha1Base64]);
 *   `HashCheck`, `RemoteMatches`, and `CommitUpload` protobuf fields use raw 20-byte digests;
 *   in-memory lookup maps use lowercase 40-char hex ([hex]).
 * - **Error taxonomy ([CoreErrorCode]):**
 *   - `auth_invalid`: missing/malformed auth string, HTTP 401, or HTTP 400 `UNREGISTERED_ON_API_CONSOLE`
 *   - `auth_scope`: non-`photos.native` service or HTTP 403
 *   - `rate_limited`: HTTP 429 (`Retry-After` seconds if `> 0`, else `[10, 20, 40, 60]`s schedule)
 *   - `upload_expired`: HTTP 404/410 on resumable upload probe/session
 *   - `media_rejected`: other non-429 HTTP 4xx or refused media bytes
 *   - `no_media_key`: empty or mismatched `CommitUploadResponse` / `CreateAlbumResponse` key
 *   - `network`: transport I/O errors or HTTP 5xx
 *   - `cancelled`: explicit [cancel]
 *   - `partial`: batch completed with both succeeded and failed items
 */
class GooglePhotosApi(
    private val authString: String,
    private val language: String = "en",
    private val saverMode: Boolean = false,
    private val useQuota: Boolean = false,
    private val client: OkHttpClient = defaultClient(),
    private val accountId: String = accountIdFromAuth(authString),
) {
    private val auth = AuthManager(client, language)
    private val retryConfig = RetryConfig(maxRetries = 3)
    private val userAgent = "com.google.android.apps.photos/49029607 (Linux; U; Android 9; en; Pixel XL; Build/PQ2A.190205.001; Cronet/127.0.6510.5) (gzip)"
    private val rateState = rateStateFor(accountId)
    val libraryPacer: Pacer get() = rateState.pacer

    private val model: String = when {
        useQuota -> "Pixel 8"
        saverMode -> "Pixel 2"
        else -> "Pixel XL"
    }
    private val make = "Google"
    private val androidApiVersion = 28L

    @Volatile private var cancelled = false
    fun cancel() { cancelled = true }

    internal class AccountRateState(
        val pacer: Pacer = Pacer(initialPerSec = 8.0, minPerSec = 1.0, maxPerSec = 12.0),
    ) {
        @Volatile var quotaPauseUntil: Long = 0L
        @Volatile var quotaLogged: Boolean = false

        @Synchronized
        fun pauseForQuota(ms: Long) {
            quotaPauseUntil = maxOf(quotaPauseUntil, System.currentTimeMillis() + ms)
        }
    }

    companion object {
        /** Pinned gpic-core contract tag (must match repository `core.version`). */
        const val CORE_CONTRACT_VERSION = "core-v1"
        /** Max hashes per `HashCheck` RPC (core-v1 contract). */
        const val HASH_BATCH = 100
        /** Max items per `CommitUpload` RPC (core-v1 contract). */
        const val COMMIT_BATCH = 20
        /** Streaming upload PUT chunk size in bytes (256 KiB, core-v1 contract). */
        const val UPLOAD_CHUNK_BYTES = 256 * 1024
        /** Max media keys per `CreateAlbum` / `AddMediaToAlbum` batch. */
        const val ALBUM_BATCH = 250

        private val rateStates = ConcurrentHashMap<String, AccountRateState>()

        internal fun rateStateFor(accountKey: String): AccountRateState =
            rateStates.computeIfAbsent(accountKey) { AccountRateState() }

        fun clearRateState(accountKey: String) {
            rateStates.remove(accountKey)
        }

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

        fun sha1Base64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

        private const val LIBRARY_HOST = "https://photosdata-pa.googleapis.com/"

        private const val QUOTA_RETRIES = 6

        private val WINDOWS_DRIVE_ROOT = Regex("^[A-Za-z]:$")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            // Per-I/O-operation, not whole-call: a long upload is fine, a stalled one now fails
            // (and is retried/resumed) instead of hanging forever.
            .readTimeout(2, TimeUnit.MINUTES)
            .writeTimeout(2, TimeUnit.MINUTES)
            .retryOnConnectionFailure(false) // we handle retry manually
            .build()

        fun supportedExtensions(): Set<String> = setOf(
            ".avif",".bmp",".gif",".heic",".heif",".ico",
            ".jpg",".jpeg",".png",".tif",".tiff",".webp",
            ".cr2",".cr3",".nef",".arw",".orf",".raf",".rw2",".pef",".sr2",".dng",
            ".3gp",".3g2",".asf",".avi",".divx",".m2t",".m2ts",".m4v",".mkv",
            ".mmv",".mod",".mov",".mp4",".mpg",".mpeg",".mts",".tod",".wmv",".ts",
        )

        /** Lowercase leading-dot file extension for POSIX or Windows paths, or `""` if none. */
        fun normalizeExtension(path: String): String {
            val fileName = path.split('/', '\\').lastOrNull { it.isNotEmpty() } ?: return ""
            val dot = fileName.lastIndexOf('.')
            return if (dot > 0 && dot < fileName.lastIndex) fileName.substring(dot).lowercase() else ""
        }

        /** Whether [path] has an extension supported by Google Photos (`gpic-core` contract). */
        fun isSupportedPath(path: String): Boolean = normalizeExtension(path) in supportedExtensions()

        /** Immediate parent folder name for cross-platform paths, falling back to `"Uploads"`. */
        fun autoAlbumForPath(path: String): String {
            val parts = path.split('/', '\\')
                .filter { it.isNotEmpty() && !WINDOWS_DRIVE_ROOT.matches(it) }
            return if (parts.size >= 2) parts[parts.size - 2] else "Uploads"
        }

        fun formatExtensions(): String = supportedExtensions().joinToString(", ")
    }

    private fun bearer(): String = auth.getBearerTokenBlocking(authString)

    private fun postProtoRaw(
        url: String,
        data: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
        endpoint: String = "request",
    ): okhttp3.Response {
        val headers = mutableMapOf(
            "Content-Type" to "application/x-protobuf",
            "Authorization" to "Bearer ${bearer()}",
            "User-Agent" to userAgent,
            "Accept-Language" to language,
        )
        headers.putAll(extraHeaders)

        var lastError: Exception? = null
        var attempt = 0
        var quotaHits = 0
        val paced = url.startsWith(LIBRARY_HOST)
        while (true) {
            awaitQuota()
            if (paced) rateState.pacer.await()
            try {
                val req = Request.Builder()
                    .url(url)
                    .apply { headers.forEach { (k, v) -> header(k, v) } }
                    .post(data.toRequestBody("application/x-protobuf".toMediaType()))
                    .build()
                val resp = client.newCall(req).execute()
                if (resp.isSuccessful) {
                    if (paced) rateState.pacer.onSuccess()
                    return resp
                }
                val code = resp.code
                val retryAfterHeader = resp.header("Retry-After")
                val bodyPreview = readPreview(resp)
                resp.close()
                if (!shouldRetry(code)) {
                    throw GpicApiException(
                        classifyHttpError(code, bodyPreview, endpoint),
                        "[$endpoint] Request failed $code: $bodyPreview",
                    )
                }
                lastError = GpicApiException(
                    classifyHttpError(code, bodyPreview, endpoint),
                    "[$endpoint] HTTP $code: $bodyPreview",
                )
                if (code == 429) {
                    // Google limits these calls per minute per account. Pause every worker (not just this one) long
                    // enough for the window to roll over, instead of failing files after a few seconds of retries.
                    if (paced) rateState.pacer.onRateLimited()
                    if (++quotaHits > QUOTA_RETRIES) break
                    val wait = rateLimitDelayMs(quotaHits, retryAfterHeader)
                    rateState.pauseForQuota(wait)
                    Log.w("GooglePhotosApi", "[$endpoint] rate-limited by Google (429); account requests pause ${wait / 1000}s (hit $quotaHits)")
                    continue
                }
                if (attempt >= retryConfig.maxRetries) break
                val delay = calculateBackoff(attempt++, retryConfig)
                Log.i("GooglePhotosApi", "Retrying [$endpoint] $url in ${delay}ms attempt ${attempt + 1}")
                Thread.sleep(delay)
            } catch (e: Exception) {
                lastError = e
                if (isNonRetryable(e)) throw e
                // Network errors / 5xx retry; 4xx already rethrown above
                if (attempt >= retryConfig.maxRetries) break
                val delay = calculateBackoff(attempt++, retryConfig)
                Log.i("GooglePhotosApi", "Retrying [$endpoint] due to ${e.message} in ${delay}ms")
                Thread.sleep(delay)
            }
        }
        val err = lastError
        val finalCode = when {
            quotaHits > QUOTA_RETRIES -> CoreErrorCode.RATE_LIMITED
            err is GpicApiException -> err.code
            else -> CoreErrorCode.NETWORK
        }
        throw GpicApiException(
            finalCode,
            "[$endpoint] Request failed after ${attempt + quotaHits + 1} attempts: $lastError",
            lastError,
        )
    }

    private fun awaitQuota() {
        val wait = rateState.quotaPauseUntil - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
    }
    private fun gunzipMaybe(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 || bytes[0] != 0x1f.toByte() || bytes[1] != 0x8b.toByte()) return bytes
        return try {
            java.util.zip.GZIPInputStream(bytes.inputStream()).readBytes()
        } catch (_: Exception) { bytes }
    }

    private fun readPreview(resp: okhttp3.Response): String {
        return try {
            // Whole body (error replies are small): a cut-off gzip stream doesn't inflate.
            val text = resp.body?.bytes()?.let { gunzipMaybe(it) } ?: return ""
            if (resp.code == 429 && !rateState.quotaLogged) {
                rateState.quotaLogged = true
                Log.w("GooglePhotosApi", "429 body: " + String(text).filter { it.code in 32..126 })
            }
            previewBytes(text)
        } catch (_: Exception) { "" } ?: ""
    }

    private fun previewBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        // Internal API errors are often protobuf/binary — String() shows as encrypted garbage.
        // Show readable text when possible, else compact hex for copy/paste debugging.
        val printable = bytes.count { it.toInt() in 32..126 || it.toInt() == 10 || it.toInt() == 13 } 
        return if (printable * 100 / bytes.size > 70) {
            String(bytes).take(500)
        } else {
            "bin:" + bytes.take(64).joinToString("") { "%02x".format(it) } + "...(${bytes.size}B)"
        }
    }

    private fun isNonRetryable(e: Exception): Boolean {
        if (e is GpicApiException) {
            // Only transient network/5xx and 429 rate-limit errors retry in-place;
            // non-429 4xx (including 404/410 upload_expired, which needs a fresh token) fail fast.
            return e.code != CoreErrorCode.NETWORK && e.code != CoreErrorCode.RATE_LIMITED
        }
        val m = e.message ?: return false
        var code: Int? = null
        var idx = m.indexOf("Request failed ")
        if (idx >= 0) {
            val num = m.substring(idx + 15).trim().take(3)
            code = num.toIntOrNull()
        }
        if (code == null) {
            idx = m.indexOf("Upload rejected (")
            if (idx >= 0) {
                val num = m.substring(idx + 17).trim().take(3)
                code = num.toIntOrNull()
            }
        }
        if (code != null) return !shouldRetry(code)
        return false
    }


    fun getUploadToken(sha1B64: String, fileSize: Long): String {
        val msg = GetUploadTokenOuterClass.GetUploadToken.newBuilder()
            .setF1(2).setF2(2).setF3(1).setF4(3)
            .setFileSizeBytes(fileSize)
            .build()
        val resp = postProtoRaw(
            "https://photos.googleapis.com/data/upload/uploadmedia/interactive",
            msg.toByteArray(),
            mapOf("X-Goog-Hash" to "sha1=$sha1B64", "X-Upload-Content-Length" to fileSize.toString()),
        endpoint = "getUploadToken"
        )
        resp.use {
            val id = it.header("X-GUploader-UploadID") ?: it.header("x-gUploader-uploadID")
            if (id.isNullOrBlank()) throw GpicApiException(CoreErrorCode.NETWORK, "Missing X-GUploader-UploadID")
            return id
        }
    }

    fun getUploadTokenSkipHash(fileSize: Long): String {
        val msg = GetUploadTokenOuterClass.GetUploadToken.newBuilder()
            .setF1(2).setF2(2).setF3(1).setF4(3)
            .setFileSizeBytes(fileSize)
            .build()
        val resp = postProtoRaw(
            "https://photos.googleapis.com/data/upload/uploadmedia/interactive",
            msg.toByteArray(),
            mapOf("X-Upload-Content-Length" to fileSize.toString()),
        endpoint = "getUploadToken"
        )
        resp.use {
            val id = it.header("X-GUploader-UploadID") ?: it.header("x-gUploader-uploadID")
            if (id.isNullOrBlank()) throw GpicApiException(CoreErrorCode.NETWORK, "Missing X-GUploader-UploadID")
            return id
        }
    }

    /**
     * Streaming upload with resume. Port of _do_upload_attempt.
     *
     * @param openStream fresh stream positioned at the given offset, one per attempt.
     * @param hashOut receives the SHA-1 of the whole file, but only from an attempt that streamed
     *   it from byte 0 — a resumed attempt sees only the tail, and its digest would be wrong.
     */
    fun uploadStream(
        openStream: (offset: Long) -> java.io.InputStream,
        fileSize: Long,
        uploadId: String,
        onProgress: ((bytesRead: Long, total: Long) -> Unit)? = null,
        resumeOffset: Long = 0,
        hashOut: MutableList<ByteArray>? = null,
    ): CommitTokenOuterClass.CommitToken {
        val uploadUrl = uploadUrl(uploadId)
        var attemptOffset = resumeOffset
        var lastError: Exception? = null
        for (attempt in 0..retryConfig.maxRetries) {
            if (cancelled) throw GpicApiException(CoreErrorCode.CANCELLED, "Upload cancelled")
            if (attempt > 0) {
                val (nextByte, existingToken) = tryResume(uploadUrl, fileSize)
                if (existingToken != null) return existingToken
                if (nextByte != null) attemptOffset = nextByte
            }
            try {
                return doUploadStreamAttempt(openStream, uploadUrl, fileSize, onProgress, attemptOffset, hashOut)
            } catch (e: Exception) {
                lastError = e
                if (cancelled || isNonRetryable(e)) throw e
                if (attempt < retryConfig.maxRetries) {
                    val delay = calculateBackoff(attempt, retryConfig)
                    Log.i("GooglePhotosApi", "Stream upload retry in ${delay}ms attempt ${attempt + 2} due to ${e.message}")
                    Thread.sleep(delay)
                }
            }
        }
        val finalCode = (lastError as? GpicApiException)?.code ?: CoreErrorCode.NETWORK
        throw GpicApiException(finalCode, "Upload failed after ${retryConfig.maxRetries + 1}: $lastError", lastError)
    }

    private fun doUploadStreamAttempt(
        openStream: (Long) -> java.io.InputStream,
        uploadUrl: String,
        fileSize: Long,
        onProgress: ((Long, Long) -> Unit)?,
        startByte: Long,
        hashOut: MutableList<ByteArray>?,
    ): CommitTokenOuterClass.CommitToken {
        if (cancelled) throw GpicApiException(CoreErrorCode.CANCELLED, "Upload cancelled")
        if (startByte < 0 || startByte > fileSize) throw RuntimeException("Invalid resume offset $startByte/$fileSize")
        val sha1 = if (hashOut != null && startByte == 0L) MessageDigest.getInstance("SHA-1") else null
        val contentLength = fileSize - startByte

        val body = object : okhttp3.RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = contentLength
            override fun writeTo(sink: okio.BufferedSink) {
                openStream(startByte).use { raw ->
                    val buffer = ByteArray(UPLOAD_CHUNK_BYTES)
                    var totalRead = startByte
                    while (totalRead < fileSize) {
                        if (cancelled) throw GpicApiException(CoreErrorCode.CANCELLED, "Upload cancelled")
                        val read = raw.read(buffer, 0, minOf(buffer.size.toLong(), fileSize - totalRead).toInt())
                        if (read == -1) break
                        totalRead += read
                        sha1?.update(buffer, 0, read)
                        sink.write(buffer, 0, read)
                        onProgress?.invoke(totalRead, fileSize)
                    }
                    if (totalRead != fileSize) {
                        throw GpicApiException(CoreErrorCode.NETWORK, "Stream ended early: $totalRead/$fileSize bytes")
                    }
                }
                if (sha1 != null && hashOut != null && hashOut.isEmpty()) hashOut.add(sha1.digest())
            }
        }

        val req = Request.Builder()
            .url(uploadUrl)
            .header("Authorization", "Bearer ${bearer()}")
            .header("Content-Type", "application/octet-stream")
            .header("Content-Length", contentLength.toString())
            .header("Content-Range", "bytes $startByte-${fileSize - 1}/$fileSize")
            .header("User-Agent", userAgent)
            .put(body)
            .build()

        client.newCall(req).execute().use { resp ->
            if (resp.code >= 400) {
                val preview = try { resp.body?.bytes()?.take(1200)?.toByteArray()?.let { previewBytes(gunzipMaybe(it)) } } catch (_: Exception) { "" } ?: ""
                Log.e("GooglePhotosApi", "Stream upload failed ${resp.code}: $preview")
                val errCode = classifyHttpError(
                    resp.code,
                    preview,
                    endpoint = if (resp.code == 404 || resp.code == 410) "resume" else "upload",
                )
                throw GpicApiException(errCode, "Upload rejected (${resp.code}): $preview")
            }
            val bytes = resp.body?.bytes() ?: throw GpicApiException(CoreErrorCode.NETWORK, "Empty upload response")
            return CommitTokenOuterClass.CommitToken.parseFrom(bytes)
        }
    }

    /**
     * Hash a stream with progress (for GB files hashing also looks stuck).
     */
    fun calculateSha1WithProgress(
        openStream: (offset: Long) -> java.io.InputStream,
        fileSize: Long,
        onProgress: ((bytesRead: Long, total: Long) -> Unit)? = null,
    ): ByteArray {
        val md = MessageDigest.getInstance("SHA-1")
        openStream(0).use { s ->
            val buf = ByteArray(1024 * 1024)
            var total = 0L
            while (true) {
                if (cancelled) throw GpicApiException(CoreErrorCode.CANCELLED, "Upload cancelled")
                val r = s.read(buf)
                if (r == -1) break
                md.update(buf, 0, r)
                total += r
                onProgress?.invoke(total, fileSize)
            }
        }
        return md.digest()
    }

    /**
     * Ask the server how much of [uploadUrl] it already has.
     * @return (next byte to send, null) for a 308; (null, token) when the upload already finished;
     *   (null, null) when the session is unknown/expired.
     */
    private fun tryResume(uploadUrl: String, fileSize: Long): Pair<Long?, CommitTokenOuterClass.CommitToken?> {
        return try {
            val req = Request.Builder()
                .url(uploadUrl)
                .header("Authorization", "Bearer ${bearer()}")
                .header("Content-Length", "0")
                .header("Content-Range", "bytes */$fileSize")
                .header("User-Agent", userAgent)
                .put(ByteArray(0).toRequestBody(null))
                .build()
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    200, 201 -> null to CommitTokenOuterClass.CommitToken.parseFrom(resp.body?.bytes())
                    308 -> nextByteFromRange(resp.header("Range")) to null
                    else -> null to null
                }
            }
        } catch (e: Exception) {
            null to null
        }
    }

    fun tryResumeSession(uploadId: String, fileSize: Long): Pair<Long?, CommitTokenOuterClass.CommitToken?> =
        tryResume(uploadUrl(uploadId), fileSize)

    private fun uploadUrl(uploadId: String) =
        "https://photos.googleapis.com/data/upload/uploadmedia/interactive?upload_id=$uploadId"

    /** One upload to commit: what the PUT returned, plus the file's name, SHA-1 and modified time (seconds). */
    class CommitItem(
        val token: CommitTokenOuterClass.CommitToken,
        val fileName: String,
        val sha1Hash: ByteArray,
        val timestamp: Long,
    )

    fun commitUpload(
        commitToken: CommitTokenOuterClass.CommitToken,
        fileName: String,
        sha1Hash: ByteArray,
        timestamp: Long,
    ): String = commitUploads(listOf(CommitItem(commitToken, fileName, sha1Hash, timestamp))).single()
        ?: throw RejectedByPhotosException(code = CoreErrorCode.NO_MEDIA_KEY)

    /**
     * Commits several uploads in one request. Google handles one account's commits one at a time (~1 s each,
     * however many are sent in parallel), but a request with 20 items also takes ~1 s: measured, keys verified.
     * Returns one media key per item in order; null where Photos refused that item (no key).
     */
    fun commitUploads(items: List<CommitItem>): List<String?> {
        require(items.isNotEmpty() && items.size <= COMMIT_BATCH) {
            "CommitUpload batch size must be 1..$COMMIT_BATCH (got ${items.size})"
        }
        val msg = CommitUploadOuterClass.CommitUpload.newBuilder()
            .addAllField1(items.map { item ->
                CommitUploadOuterClass.CommitUpload.Field1Type.newBuilder()
                    .setField1(
                        CommitUploadOuterClass.CommitUpload.Field1Type.InnerField1Type.newBuilder()
                            .setField1(item.token.field1)
                            .setField2(item.token.field2)
                            .build()
                    )
                    .setFileName(item.fileName)
                    .setSha1Hash(com.google.protobuf.ByteString.copyFrom(item.sha1Hash))
                    .setField4(
                        CommitUploadOuterClass.CommitUpload.Field1Type.Field4Type.newBuilder()
                            .setFileLastModifiedTimestamp(item.timestamp)
                            .setField2(46000000)
                            .build()
                    )
                    .setQuality(if (model == "Pixel 2") 1 else 3)
                    .setField10(1)
                    .build()
            })
            .setField2(
                CommitUploadOuterClass.CommitUpload.Field2Type.newBuilder()
                    .setModel(model)
                    .setMake(make)
                    .setAndroidApiVersion(androidApiVersion)
                    .build()
            )
            .setField3(com.google.protobuf.ByteString.copyFrom(byteArrayOf(0x01, 0x03)))
            .build()

        val resp = postProtoRaw(
            "https://photosdata-pa.googleapis.com/6439526531001121323/16538846908252377752",
            msg.toByteArray(),
            mapOf("x-goog-ext-173412678-bin" to "CgcIAhClARgC", "x-goog-ext-174067345-bin" to "CgIIAg=="),
        endpoint = "commitUpload"
        )
        resp.use {
            val raw = it.body?.bytes() ?: throw GpicApiException(CoreErrorCode.NO_MEDIA_KEY, "[commitUpload] Empty commit response")
            val bytes = gunzipMaybe(raw)
            if (bytes.isEmpty()) {
                throw GpicApiException(CoreErrorCode.NO_MEDIA_KEY, "[commitUpload] Empty commit response")
            }
            val parsed = try {
                CommitUploadResponseOuterClass.CommitUploadResponse.parseFrom(bytes)
            } catch (e: Exception) {
                throw GpicApiException(
                    CoreErrorCode.NO_MEDIA_KEY,
                    "[commitUpload] bad reply (" + bytes.size + "B): " + previewBytes(bytes),
                    e,
                )
            }
            // Keys are matched to items by position, so a reply that doesn't line up is unusable.
            if (parsed.field1Count != items.size) {
                throw GpicApiException(
                    CoreErrorCode.NO_MEDIA_KEY,
                    "[commitUpload] reply has ${parsed.field1Count} items for ${items.size} uploads",
                )
            }
            // A missing key: the bytes arrived but Photos won't make an item of them (seen with WhatsApp stickers).
            return parsed.field1List.map { r -> r.field3.mediaKey.takeIf { k -> !k.isNullOrEmpty() } }
        }
    }

    fun findMediaByHash(sha1Hash: ByteArray): String = findMediaByHashes(listOf(sha1Hash))[hex(sha1Hash)] ?: ""

    /**
     * Which of [hashes] are already in the library, in one request (100 hashes took ~0.6 s). Each match echoes
     * its hash, so the map is keyed by lowercase hex SHA-1; hashes with no match are absent.
     * Dedup is best-effort: an unreadable reply means "none found" and those files simply upload.
     */
    fun findMediaByHashes(hashes: List<ByteArray>): Map<String, String> {
        require(hashes.isNotEmpty() && hashes.size <= HASH_BATCH) {
            "HashCheck batch size must be 1..$HASH_BATCH (got ${hashes.size})"
        }
        val msg = HashCheckOuterClass.HashCheck.newBuilder()
            .setField1(
                HashCheckOuterClass.HashCheck.Field1Type.newBuilder()
                    .addAllField1(hashes.map { h ->
                        HashCheckOuterClass.HashCheck.Field1Type.InnerField1Type.newBuilder()
                            .setSha1Hash(com.google.protobuf.ByteString.copyFrom(h))
                            .build()
                    })
                    .setField2(HashCheckOuterClass.HashCheck.Field1Type.InnerField2Type.newBuilder().build())
                    .build()
            )
            .build()
        val resp = postProtoRaw(
            "https://photosdata-pa.googleapis.com/6439526531001121323/5084965799730810217",
            msg.toByteArray(),
        endpoint = "hashCheck"
        )
        resp.use {
            val raw = it.body?.bytes() ?: return emptyMap()
            val bytes = gunzipMaybe(raw)
            val parsed = try {
                RemoteMatchesOuterClass.RemoteMatches.parseFrom(bytes)
            } catch (e: Exception) {
                Log.w("GooglePhotosApi", "[hashCheck] unparseable reply (" + bytes.size + "B): " + previewBytes(bytes))
                return emptyMap()
            }
            if (!parsed.hasField1()) return emptyMap()
            return parsed.field1.field2List
                .filter { m -> m.hasField2() && !m.field2.mediaKey.isNullOrEmpty() }
                .associate { m -> hex(m.field1.sha1Hash.toByteArray()) to m.field2.mediaKey }
        }
    }

    fun createAlbum(albumName: String, mediaKeys: List<String>): String {
        val protoKeys = mediaKeys.map {
            CreateAlbumOuterClass.CreateAlbum.Field4Type.newBuilder()
                .setField1(CreateAlbumOuterClass.CreateAlbum.Field4Type.Field1Type.newBuilder().setMediaKey(it).build())
                .build()
        }
        val msg = CreateAlbumOuterClass.CreateAlbum.newBuilder()
            .setAlbumName(albumName)
            .setTimestamp(System.currentTimeMillis() / 1000)
            .setField3(1)
            .addAllMediaKeys(protoKeys)
            .setField7(CreateAlbumOuterClass.CreateAlbum.Field7Type.newBuilder().setField1(3).build())
            .setDeviceInfo(
                CreateAlbumOuterClass.CreateAlbum.Field8Type.newBuilder()
                    .setModel(model).setMake(make).setAndroidApiVersion(androidApiVersion).build()
            )
            .build()
        val resp = postProtoRaw(
            "https://photosdata-pa.googleapis.com/6439526531001121323/8386163679468898444",
            msg.toByteArray(),
            mapOf("x-goog-ext-173412678-bin" to "CgcIAhClARgC", "x-goog-ext-174067345-bin" to "CgIIAg=="),
        endpoint = "createAlbum"
        )
        resp.use {
            val bytes = it.body?.bytes() ?: throw GpicApiException(CoreErrorCode.NO_MEDIA_KEY, "Empty create album response")
            // Replies can be gzipped like the other photosdata calls.
            val parsed = CreateAlbumResponseOuterClass.CreateAlbumResponse.parseFrom(gunzipMaybe(bytes))
            return parsed.field1.albumMediaKey.ifEmpty {
                throw GpicApiException(CoreErrorCode.NO_MEDIA_KEY, "[createAlbum] no album key in reply")
            }
        }
    }

    fun addMediaToAlbum(albumMediaKey: String, mediaKeys: List<String>) {
        val msg = AddMediaToAlbumOuterClass.AddMediaToAlbum.newBuilder()
            .addAllMediaKeys(mediaKeys)
            .setAlbumMediaKey(albumMediaKey)
            .setField5(AddMediaToAlbumOuterClass.AddMediaToAlbum.Field5Type.newBuilder().setField1(2).build())
            .setDeviceInfo(
                AddMediaToAlbumOuterClass.AddMediaToAlbum.Field6Type.newBuilder()
                    .setModel(model).setMake(make).setAndroidApiVersion(androidApiVersion).build()
            )
            .setTimestamp(System.currentTimeMillis() / 1000)
            .build()
        postProtoRaw(
            "https://photosdata-pa.googleapis.com/6439526531001121323/484917746253879292",
            msg.toByteArray(),
            mapOf("x-goog-ext-173412678-bin" to "CgcIAhClARgC", "x-goog-ext-174067345-bin" to "CgIIAg=="),
            endpoint = "addToAlbum"
        ).close()
    }
}

/**
 * Next byte to send, from a resumable-upload 308 `Range` header. The header names the last byte
 * the server holds, inclusive (`bytes=0-999` → resume at 1000); no header means nothing arrived.
 */
internal fun nextByteFromRange(range: String?): Long {
    val last = range?.substringAfter('=', "")?.substringAfter('-', "")?.trim()?.toLongOrNull()
    return if (last == null) 0L else last + 1
}

/** Google Photos took the upload but returned no media key: it won't add this file to the library. */
class RejectedByPhotosException(
    message: String = "Upload rejected: no media key",
    code: CoreErrorCode = CoreErrorCode.MEDIA_REJECTED,
) : GpicApiException(code, message)
