package com.gpic.android.data.api

import com.gpic.android.data.auth.AppConfig
import com.gpic.android.data.auth.AuthManager
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.auth.parseAuthParams
import com.gpic.android.data.auth.serviceProblemForAuth
import com.gpic.android.data.auth.validateAuthString
import com.gpic.android.data.progress.UploadStatus
import com.gpic.android.data.upload.DeleteDecision
import com.gpic.android.data.upload.DeleteEvidence
import com.gpic.android.data.upload.DeletePolicy
import com.google.protobuf.ByteString
import gphotos.AddMediaToAlbumOuterClass
import gphotos.CommitTokenOuterClass
import gphotos.CommitUploadOuterClass
import gphotos.CreateAlbumOuterClass
import gphotos.HashCheckOuterClass
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPOutputStream

/**
 * Conformance test suite executing all 7 `gpic-core@core-v1` JSON fixtures from
 * `app/src/test/resources/core-fixtures/` against real Android protocol and policy classes.
 */
class CoreConformanceTest {

    companion object {
        private const val SYNTHETIC_AUTH =
            "androidId=0000000000000001" +
                "&Email=conformance@example.com" +
                "&Token=SYNTHETIC_MASTER_TOKEN_CONFORMANCE" +
                "&service=oauth2:https://www.googleapis.com/auth/photos.native"

        private val EXPECTED_FIXTURES = listOf(
            "albums.json",
            "auth_parsing.json",
            "commit_replies.json",
            "duplicate_skip.json",
            "hash_check.json",
            "path_normalization.json",
            "rate_limit.json",
        )
    }

    private fun loadFixtureText(name: String): String {
        val stream = javaClass.classLoader?.getResourceAsStream("core-fixtures/$name")
            ?: error("Missing core fixture resource: core-fixtures/$name")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun loadFixture(name: String): JSONObject = JSONObject(loadFixtureText(name))

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun decodeB64(b64: String): ByteArray =
        if (b64.isEmpty()) ByteArray(0) else Base64.getDecoder().decode(b64)

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { it.write(bytes) }
            out.toByteArray()
        }

    private fun requestBodyBytes(request: Request): ByteArray {
        val body = request.body ?: return ByteArray(0)
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readByteArray()
    }

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun textResponse(
        request: Request,
        code: Int,
        text: String,
        headers: Map<String, String> = emptyMap(),
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .apply { headers.forEach { (k, v) -> header(k, v) } }
        .body(text.toResponseBody("text/plain".toMediaType()))
        .build()

    private fun bytesResponse(
        request: Request,
        code: Int,
        bytes: ByteArray,
        headers: Map<String, String> = emptyMap(),
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .apply { headers.forEach { (k, v) -> header(k, v) } }
        .body(bytes.toResponseBody("application/x-protobuf".toMediaType()))
        .build()

    /** Builds a real [GooglePhotosApi] backed by an OkHttp interceptor that stubs `/auth`. */
    private fun mockedApi(
        accountId: String = "conformance-test",
        photosHandler: (Request) -> Response,
    ): GooglePhotosApi {
        GooglePhotosApi.clearRateState(accountId)
        val client = mockClient { req ->
            if (req.url.toString() == "https://android.googleapis.com/auth") {
                textResponse(req, 200, "Auth=SYNTHETIC_BEARER_TOKEN\nExpiry=9999999999\n")
            } else {
                photosHandler(req)
            }
        }
        return GooglePhotosApi(authString = SYNTHETIC_AUTH, client = client, accountId = accountId)
    }

    // -------------------------------------------------------------------------
    // Meta: fixture inventory, zero real secrets, taxonomy & batch invariants
    // -------------------------------------------------------------------------

    @Test
    fun fixturesContainNoRealSecretsAndMatchTaxonomyInvariants() {
        for (name in EXPECTED_FIXTURES) {
            val raw = loadFixtureText(name)
            assertFalse("Real master token prefix in $name", raw.contains("aas_et/"))
            assertFalse("Real bearer token prefix in $name", raw.contains("ya29."))
            assertFalse("Real gmail address in $name", raw.lowercase().contains("@gmail.com"))
        }

        val expectedCodes = mapOf(
            "auth_invalid" to false,
            "auth_scope" to false,
            "rate_limited" to true,
            "upload_expired" to true,
            "media_rejected" to false,
            "no_media_key" to false,
            "network" to true,
            "cancelled" to false,
            "partial" to false,
        )
        assertEquals(expectedCodes.keys, CoreErrorCode.entries.map { it.wireName }.toSet())
        for ((wire, retryable) in expectedCodes) {
            val code = CoreErrorCode.fromWireName(wire)
            assertNotNull("Missing CoreErrorCode for $wire", code)
            assertEquals("Retryable mismatch for $wire", retryable, code!!.retryable)
        }

        val rejected: GpicApiException = RejectedByPhotosException()
        assertEquals(CoreErrorCode.MEDIA_REJECTED, rejected.code)

        assertEquals("core-v1", GooglePhotosApi.CORE_CONTRACT_VERSION)
        assertEquals(100, GooglePhotosApi.HASH_BATCH)
        assertEquals(20, GooglePhotosApi.COMMIT_BATCH)
        assertEquals(256 * 1024, GooglePhotosApi.UPLOAD_CHUNK_BYTES)
        assertEquals(250, GooglePhotosApi.ALBUM_BATCH)
    }

    // -------------------------------------------------------------------------
    // 1. auth_parsing.json
    // -------------------------------------------------------------------------

    @Test
    fun conformanceAuthParsing() {
        val fixture = loadFixture("auth_parsing.json")

        val parseCases = fixture.getJSONArray("parse_cases")
        for (i in 0 until parseCases.length()) {
            val case = parseCases.getJSONObject(i)
            val id = case.getString("id")
            val authString = case.getString("auth_string")
            if (case.getBoolean("valid")) {
                val validated = validateAuthString(authString)
                val expected = case.getJSONObject("expected_fields")
                assertEquals(id, expected.getString("android_id"), validated.androidId)
                assertEquals(id, expected.getString("email"), validated.email)
                assertEquals(id, expected.getString("service"), validated.service)
                assertEquals(id, expected.getString("language"), validated.language)
                assertNull("$id should have no serviceProblem", serviceProblemForAuth(authString))
                assertTrue(id, parseAuthParams(authString).isNotEmpty())
            } else {
                try {
                    validateAuthString(authString)
                    fail("$id: expected GpicApiException")
                } catch (e: GpicApiException) {
                    assertEquals(id, case.getString("error_code"), e.code.wireName)
                    val needle = case.getString("error_contains")
                    assertTrue(
                        "$id: expected message to contain '$needle' but was '${e.message}'",
                        e.message?.contains(needle) == true,
                    )
                }
                if (case.getString("error_code") == CoreErrorCode.AUTH_SCOPE.wireName) {
                    assertNotNull("$id should report serviceProblem", serviceProblemForAuth(authString))
                }
            }
        }

        val lookupCases = fixture.getJSONArray("account_lookup_cases")
        for (i in 0 until lookupCases.length()) {
            val case = lookupCases.getJSONObject(i)
            val id = case.getString("id")
            val emailsJson = case.getJSONArray("stored_emails")
            val creds = (0 until emailsJson.length()).map { idx ->
                val email = emailsJson.getString(idx)
                Credential(
                    email = email,
                    authString = "androidId=0000000000000001&Email=$email&Token=SYNTHETIC_MASTER_TOKEN&service=oauth2:https://www.googleapis.com/auth/photos.native",
                )
            }
            val cfg = AppConfig(credentials = creds)
            val found = cfg.findCredential(case.getString("query"))
            if (case.isNull("expected_email")) {
                assertNull(id, found)
            } else {
                assertNotNull(id, found)
                assertEquals(id, case.getString("expected_email"), found!!.email)
            }
        }

        val tokenCases = fixture.getJSONArray("token_exchange_cases")
        for (i in 0 until tokenCases.length()) {
            val case = tokenCases.getJSONObject(i)
            val id = case.getString("id")
            val capturedForms = mutableListOf<Map<String, String>>()
            val client = mockClient { req ->
                assertEquals("https://android.googleapis.com/auth", req.url.toString())
                val formBody = req.body as FormBody
                val fields = LinkedHashMap<String, String>()
                for (j in 0 until formBody.size) {
                    fields[formBody.name(j)] = formBody.value(j)
                }
                capturedForms += fields
                textResponse(req, 200, "Auth=SYNTHETIC_BEARER_EXCHANGED\nExpiry=9999999999\n")
            }
            val authManager = AuthManager(client)
            val bearer = authManager.getBearerTokenBlocking(case.getString("auth_string"))
            assertEquals(id, "SYNTHETIC_BEARER_EXCHANGED", bearer)
            assertEquals(1, capturedForms.size)

            val form = capturedForms.single()
            val expectedPresent = case.getJSONObject("expected_form_present")
            for (key in expectedPresent.keys()) {
                assertEquals("$id: form[$key]", expectedPresent.getString(key), form[key])
            }
            val expectedAbsent = case.getJSONArray("expected_form_absent")
            for (j in 0 until expectedAbsent.length()) {
                val absentKey = expectedAbsent.getString(j)
                assertFalse("$id: unexpected form key $absentKey", form.containsKey(absentKey))
            }
        }
    }

    // -------------------------------------------------------------------------
    // 2. hash_check.json
    // -------------------------------------------------------------------------

    @Test
    fun conformanceHashCheck() {
        val fixture = loadFixture("hash_check.json")

        val sha1Cases = fixture.getJSONArray("sha1_encoding_cases")
        for (i in 0 until sha1Cases.length()) {
            val case = sha1Cases.getJSONObject(i)
            val id = case.getString("id")
            val payload = case.getString("payload_utf8").toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-1").digest(payload)

            assertEquals(id, case.getString("sha1_hex"), GooglePhotosApi.hex(digest))
            val sha1B64 = GooglePhotosApi.sha1Base64(digest)
            assertEquals(id, case.getString("sha1_base64"), sha1B64)

            var capturedHashHeader: String? = null
            var capturedLengthHeader: String? = null
            val api = mockedApi { req ->
                capturedHashHeader = req.header("X-Goog-Hash")
                capturedLengthHeader = req.header("X-Upload-Content-Length")
                bytesResponse(req, 200, ByteArray(0), mapOf("X-GUploader-UploadID" to "UPLOAD_ID_1"))
            }
            val uploadId = api.getUploadToken(sha1B64, payload.size.toLong())
            assertEquals(id, "UPLOAD_ID_1", uploadId)
            assertEquals(id, case.getString("x_goog_hash_header"), capturedHashHeader)
            assertEquals(id, payload.size.toString(), capturedLengthHeader)
        }

        val matchCases = fixture.getJSONArray("remote_matches_cases")
        for (i in 0 until matchCases.length()) {
            val case = matchCases.getJSONObject(i)
            val id = case.getString("id")
            val reqHexJson = case.getJSONArray("requested_sha1_hex")
            val requestedBytes = (0 until reqHexJson.length()).map { hexToBytes(reqHexJson.getString(it)) }
            val replyBytes = decodeB64(case.getString("response_b64"))

            val expectedMatchesObj = case.getJSONObject("expected_matches")
            val expectedMatches = LinkedHashMap<String, String>()
            for (k in expectedMatchesObj.keys()) {
                expectedMatches[k] = expectedMatchesObj.getString(k)
            }

            // Test both raw and gzipped protobuf responses (core-v1 §4.1)
            for (useGzip in listOf(false, true)) {
                if (useGzip && replyBytes.isEmpty()) continue
                val wireBytes = if (useGzip) gzip(replyBytes) else replyBytes
                val capturedRequests = mutableListOf<ByteArray>()
                val api = mockedApi { req ->
                    capturedRequests += requestBodyBytes(req)
                    bytesResponse(req, 200, wireBytes)
                }

                val actual = api.findMediaByHashes(requestedBytes)
                assertEquals("$id (gzip=$useGzip)", 1, capturedRequests.size)
                val sent = HashCheckOuterClass.HashCheck.parseFrom(capturedRequests.single())
                assertEquals(
                    "$id (gzip=$useGzip)",
                    requestedBytes.map { GooglePhotosApi.hex(it) },
                    sent.field1.field1List.map { GooglePhotosApi.hex(it.sha1Hash.toByteArray()) },
                )
                assertEquals("$id (gzip=$useGzip)", expectedMatches, actual)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. commit_replies.json
    // -------------------------------------------------------------------------

    @Test
    fun conformanceCommitReplies() {
        val fixture = loadFixture("commit_replies.json")
        val cases = fixture.getJSONArray("cases")

        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val id = case.getString("id")
            val itemCount = case.getInt("item_count")
            val replyBytes = decodeB64(case.getString("response_b64"))

            val items = (0 until itemCount).map { idx ->
                val token = CommitTokenOuterClass.CommitToken.newBuilder()
                    .setField1(100L + idx)
                    .setField2(ByteString.copyFromUtf8("tok-$idx"))
                    .build()
                val sha1 = MessageDigest.getInstance("SHA-1").digest("photo-$idx".toByteArray())
                GooglePhotosApi.CommitItem(token, "photo_$idx.jpg", sha1, 1_700_000_000L + idx)
            }

            val capturedRequests = mutableListOf<ByteArray>()
            val api = mockedApi { req ->
                capturedRequests += requestBodyBytes(req)
                bytesResponse(req, 200, replyBytes)
            }

            if (case.getBoolean("expect_ok")) {
                val keys = api.commitUploads(items)
                val expectedJson = case.getJSONArray("expected_keys")
                val expectedKeys = (0 until expectedJson.length()).map { idx ->
                    if (expectedJson.isNull(idx)) null else expectedJson.getString(idx)
                }
                assertEquals(id, expectedKeys, keys)

                val sent = CommitUploadOuterClass.CommitUpload.parseFrom(capturedRequests.single())
                assertEquals(id, itemCount, sent.field1Count)
                assertArrayEquals(id, byteArrayOf(0x01, 0x03), sent.field3.toByteArray())

                if (case.has("rejected_indices")) {
                    val rejectedIndices = case.getJSONArray("rejected_indices")
                    for (j in 0 until rejectedIndices.length()) {
                        assertNull(id, keys[rejectedIndices.getInt(j)])
                    }
                }

                if (case.has("single_item_error_code")) {
                    val emptySingleReply = decodeB64("CgIaAA==")
                    val singleApi = mockedApi { req -> bytesResponse(req, 200, emptySingleReply) }
                    val first = items.first()
                    try {
                        singleApi.commitUpload(first.token, first.fileName, first.sha1Hash, first.timestamp)
                        fail("$id: expected RejectedByPhotosException")
                    } catch (e: RejectedByPhotosException) {
                        assertEquals(id, case.getString("single_item_error_code"), e.code.wireName)
                    }
                }
            } else {
                try {
                    api.commitUploads(items)
                    fail("$id: expected GpicApiException")
                } catch (e: GpicApiException) {
                    assertEquals(id, case.getString("error_code"), e.code.wireName)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. albums.json
    // -------------------------------------------------------------------------

    @Test
    fun conformanceAlbums() {
        val fixture = loadFixture("albums.json")

        val createCases = fixture.getJSONArray("create_album_cases")
        for (i in 0 until createCases.length()) {
            val case = createCases.getJSONObject(i)
            val id = case.getString("id")
            val albumName = case.getString("album_name")
            val mediaKeysJson = case.getJSONArray("media_keys")
            val mediaKeys = (0 until mediaKeysJson.length()).map { mediaKeysJson.getString(it) }
            val replyBytes = decodeB64(case.getString("response_b64"))

            val captured = mutableListOf<ByteArray>()
            val api = mockedApi { req ->
                captured += requestBodyBytes(req)
                bytesResponse(req, 200, replyBytes)
            }

            if (case.getBoolean("expect_ok")) {
                val albumKey = api.createAlbum(albumName, mediaKeys)
                assertEquals(id, case.getString("expected_album_key"), albumKey)

                val sent = CreateAlbumOuterClass.CreateAlbum.parseFrom(captured.single())
                assertEquals(id, albumName, sent.albumName)
                assertEquals(id, mediaKeys, sent.mediaKeysList.map { it.field1.mediaKey })
                val expectedReq = case.getJSONObject("expected_request_fields")
                assertEquals(id, expectedReq.getLong("field3"), sent.field3)
                assertEquals(id, expectedReq.getLong("field7_field1"), sent.field7.field1)
            } else {
                try {
                    api.createAlbum(albumName, mediaKeys)
                    fail("$id: expected GpicApiException")
                } catch (e: GpicApiException) {
                    assertEquals(id, CoreErrorCode.NO_MEDIA_KEY, e.code)
                }
            }
        }

        val addCases = fixture.getJSONArray("add_media_to_album_cases")
        for (i in 0 until addCases.length()) {
            val case = addCases.getJSONObject(i)
            val id = case.getString("id")
            val albumMediaKey = case.getString("album_media_key")
            val mediaKeysJson = case.getJSONArray("media_keys")
            val mediaKeys = (0 until mediaKeysJson.length()).map { mediaKeysJson.getString(it) }

            val captured = mutableListOf<ByteArray>()
            val api = mockedApi { req ->
                captured += requestBodyBytes(req)
                bytesResponse(req, 200, ByteArray(0))
            }

            api.addMediaToAlbum(albumMediaKey, mediaKeys)
            assertEquals(id, 1, captured.size)
            val sent = AddMediaToAlbumOuterClass.AddMediaToAlbum.parseFrom(captured.single())
            assertEquals(id, albumMediaKey, sent.albumMediaKey)
            assertEquals(id, mediaKeys, sent.mediaKeysList)
            val expectedReq = case.getJSONObject("expected_request_fields")
            assertEquals(id, expectedReq.getLong("field5_field1"), sent.field5.field1)
        }
    }

    // -------------------------------------------------------------------------
    // 5. rate_limit.json
    // -------------------------------------------------------------------------

    @Test
    fun conformanceRateLimitAndHttpClassification() {
        val fixture = loadFixture("rate_limit.json")

        val statusCases = fixture.getJSONArray("http_status_cases")
        for (i in 0 until statusCases.length()) {
            val case = statusCases.getJSONObject(i)
            val status = case.getInt("status")
            val body = case.getString("body")
            val retryable = case.getBoolean("retryable")

            assertEquals("shouldRetry($status)", retryable, shouldRetry(status))

            if (case.has("error_code")) {
                val expectedCode = case.getString("error_code")
                val actual = classifyHttpError(status, body, endpoint = "commitUpload")
                assertEquals("status=$status body=$body", expectedCode, actual.wireName)

                // Non-retryable 4xx must fast-fail in GooglePhotosApi with the exact CoreErrorCode
                if (!retryable) {
                    var callCount = 0
                    val api = mockedApi { req ->
                        callCount++
                        textResponse(req, status, body)
                    }
                    try {
                        api.getUploadTokenSkipHash(1024L)
                        fail("Expected GpicApiException for HTTP $status")
                    } catch (e: GpicApiException) {
                        assertEquals("HTTP $status fast-fail code", expectedCode, e.code.wireName)
                        assertEquals("HTTP $status must not retry", 1, callCount)
                    }
                }
            }

            if (case.has("resume_error_code")) {
                val expectedResume = case.getString("resume_error_code")
                val actualResume = classifyHttpError(status, body, endpoint = "resume")
                assertEquals("resume status=$status", expectedResume, actualResume.wireName)
            }
        }

        val delayCases = fixture.getJSONArray("rate_limit_delay_cases")
        for (i in 0 until delayCases.length()) {
            val case = delayCases.getJSONObject(i)
            val hit = case.getInt("quota_hit")
            val retryAfter = if (case.isNull("retry_after")) null else case.getString("retry_after")
            val expectedMs = (case.getDouble("expected_seconds") * 1000.0).toLong()
            assertEquals("hit=$hit retryAfter=$retryAfter", expectedMs, rateLimitDelayMs(hit, retryAfter))
        }

        val backoffCases = fixture.getJSONArray("backoff_cases")
        for (i in 0 until backoffCases.length()) {
            val case = backoffCases.getJSONObject(i)
            val cfg = RetryConfig(
                initialDelayMs = (case.getDouble("initial") * 1000.0).toLong(),
                maxDelayMs = (case.getDouble("max_delay") * 1000.0).toLong(),
                backoffFactor = case.getDouble("factor"),
            )
            val attempt = case.getInt("attempt")
            val minMs = (case.getDouble("min_seconds") * 1000.0).toLong()
            val maxMs = (case.getDouble("max_seconds") * 1000.0).toLong()
            repeat(20) {
                val delayMs = calculateBackoff(attempt, cfg)
                assertTrue(
                    "attempt=$attempt delayMs=$delayMs not in [$minMs, $maxMs]",
                    delayMs in minMs..maxMs,
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // 6. duplicate_skip.json
    // -------------------------------------------------------------------------

    @Test
    fun conformanceDuplicateSkipAndSafeDelete() {
        val fixture = loadFixture("duplicate_skip.json")
        val cases = fixture.getJSONArray("cases")

        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val id = case.getString("id")
            val deletePolicyMode = case.getString("delete_policy")
            val expectDeleted = case.getBoolean("expect_deleted")

            val status = when (case.getString("status")) {
                "uploaded" -> UploadStatus.COMPLETED
                "skipped" -> UploadStatus.SKIPPED
                "failed" -> UploadStatus.ERROR
                "cancelled" -> UploadStatus.CANCELLED
                else -> error("Unknown status in fixture: ${case.getString("status")}")
            }
            val verification = case.getString("verification")
            val evidence = DeleteEvidence(
                status = status,
                uploadedAndCommitted = verification == "committed",
                exactSha1Matched = verification == "sha1_match",
                matchedByHistoryOnly = verification == "name_size_match",
                allTargetsConfirmedExact = verification == "committed" || verification == "sha1_match",
                fileModified = case.getBoolean("file_modified"),
            )

            val shouldDelete = deletePolicyMode == "delete_verified" &&
                DeletePolicy.evaluate(evidence) == DeleteDecision.Allow
            assertEquals(id, expectDeleted, shouldDelete)
        }
    }

    // -------------------------------------------------------------------------
    // 7. path_normalization.json
    // -------------------------------------------------------------------------

    @Test
    fun conformancePathNormalization() {
        val fixture = loadFixture("path_normalization.json")
        val cases = fixture.getJSONArray("cases")

        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val id = case.getString("id")
            val path = case.getString("path")

            assertEquals(id, case.getString("expected_extension"), GooglePhotosApi.normalizeExtension(path))
            assertEquals(id, case.getBoolean("supported"), GooglePhotosApi.isSupportedPath(path))
            assertEquals(id, case.getString("expected_auto_album"), GooglePhotosApi.autoAlbumForPath(path))
        }
    }
}
