package com.gpic.android.data.cache

import com.gpic.android.data.albums.IndexedMedia
import com.gpic.android.data.albums.MediaIndex
import com.gpic.android.data.api.GooglePhotosApi
import com.gpic.android.data.auth.Credential
import com.gpic.android.data.auth.accountIdFromAuth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AccountStateTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun auth(androidId: String, email: String, token: String) =
        "androidId=$androidId&Email=$email&Token=$token&service=oauth2:https://www.googleapis.com/auth/photos.native"

    @Test
    fun accountIdStableAcrossTokenRotationAndCase() {
        val a1 = Credential("Alice@Example.com", auth("id123", "Alice@Example.com", "tok_one"))
        val a2 = Credential("alice@example.com", auth("id123", "alice@example.com", "tok_two"))
        val b = Credential("bob@example.com", auth("id123", "bob@example.com", "tok_one"))
        val otherDevice = Credential("alice@example.com", auth("id999", "alice@example.com", "tok_one"))

        assertEquals(a1.accountId, a2.accountId)
        assertEquals(32, a1.accountId.length)
        assertEquals(a1.accountId, accountIdFromAuth(a2.authString))
        assertNotEquals(a1.accountId, b.accountId)
        assertNotEquals(a1.accountId, otherDevice.accountId)
    }

    @Test
    fun checkedCacheIsolatesAccountsAndReadsLegacyFlatFormat() {
        val files = tmp.newFolder("files")
        val cache = tmp.newFolder("cache")
        val state = AccountState(files, cache)

        val checkedA = CheckedCache(state.checkedFile("acct_a"), "acct_a")
        checkedA.record("doc://1", 100L, 123456L, "key_a")
        checkedA.flush()

        val checkedB = CheckedCache(state.checkedFile("acct_b"), "acct_b")
        assertNull(checkedB.find("doc://1", 100L, 123456L))
        checkedB.record("doc://1", 100L, 123456L, "key_b")
        checkedB.flush()

        // Re-read each account independently
        assertEquals("key_a", CheckedCache(state.checkedFile("acct_a"), "acct_a").find("doc://1", 100L, 123456L))
        assertEquals("key_b", CheckedCache(state.checkedFile("acct_b"), "acct_b").find("doc://1", 100L, 123456L))

        // Mis-scoped file (acct_a file opened as acct_b) is ignored
        assertNull(CheckedCache(state.checkedFile("acct_a"), "acct_b").find("doc://1", 100L, 123456L))

        // Legacy flat JSON file is accepted when migrated
        val legacyFile = File(tmp.root, "legacy_checked.json")
        legacyFile.writeText(
            JSONObject().put(
                "doc://legacy",
                JSONObject().put("s", 50L).put("m", 999L).put("k", "key_legacy").put("t", System.currentTimeMillis())
            ).toString()
        )
        val migrated = CheckedCache(legacyFile, "acct_a")
        assertEquals("key_legacy", migrated.find("doc://legacy", 50L, 999L))
        migrated.record("doc://new", 60L, 1000L, "key_new")
        migrated.flush()
        assertEquals("acct_a", JSONObject(legacyFile.readText()).getString("account_id"))
    }

    @Test
    fun uploadHistoryAndUploadCacheIsolateAccounts() {
        val files = tmp.newFolder("files")
        val cache = tmp.newFolder("cache")
        val state = AccountState(files, cache)

        val histA = UploadHistory(state.historyFile("acct_a"), "acct_a")
        histA.record("IMG_001.JPG", 4200L, "mk_a")
        histA.flush()

        val histB = UploadHistory(state.historyFile("acct_b"), "acct_b")
        assertNull(histB.find("IMG_001.JPG", 4200L))
        assertNull(UploadHistory(state.historyFile("acct_a"), "acct_b").find("IMG_001.JPG", 4200L))

        val upA = UploadCache(state.uploadCacheFile("acct_a"), "acct_a")
        upA.set("uri://1", "upload_id_a", 10_000L)
        val upB = UploadCache(state.uploadCacheFile("acct_b"), "acct_b")
        assertNull(upB.get("uri://1"))
        // Mis-scoped file cannot resume under B
        assertNull(UploadCache(state.uploadCacheFile("acct_a"), "acct_b").get("uri://1"))
        assertEquals("upload_id_a", UploadCache(state.uploadCacheFile("acct_a"), "acct_a").get("uri://1")?.getString("upload_id"))
    }

    @Test
    fun mediaIndexIsolatesAccountsAndRejectsMismatch() {
        val files = tmp.newFolder("files")
        val cache = tmp.newFolder("cache")
        val state = AccountState(files, cache)

        val idxA = MediaIndex(state.mediaIndexFile("acct_a"), "acct_a")
        idxA.record(IndexedMedia("mk_1", "a.jpg", 1000L, null, null, null))
        idxA.dismiss("sugg_1")
        idxA.flush()

        val idxB = MediaIndex(state.mediaIndexFile("acct_b"), "acct_b")
        assertTrue(idxB.all().isEmpty())
        assertTrue(idxB.dismissedIds().isEmpty())

        // Mis-scoped file read under wrong account yields empty
        val wrong = MediaIndex(state.mediaIndexFile("acct_a"), "acct_b")
        assertTrue(wrong.all().isEmpty())

        val reloadedA = MediaIndex(state.mediaIndexFile("acct_a"), "acct_a")
        assertEquals(1, reloadedA.size())
        assertTrue("sugg_1" in reloadedA.dismissedIds())
    }

    @Test
    fun migrationMovesLegacyFilesOnceAndDefersWithoutActiveAccount() {
        val files = tmp.newFolder("files")
        val cache = tmp.newFolder("cache")
        val state = AccountState(files, cache)

        val legacyChecked = File(files, "gpic_checked.json").apply {
            writeText(JSONObject().put("k1", JSONObject().put("s", 1L).put("m", 2L).put("k", "mk").put("t", System.currentTimeMillis())).toString())
        }
        val legacyHistory = File(files, "gpic_upload_history.json").apply {
            writeText(JSONObject().put("f.jpg|1", "mk").toString())
        }
        val legacyIndex = File(files, "gpic_media_index.json").apply {
            writeText(JSONObject().put("items", JSONArray()).put("dismissed", JSONArray()).toString())
        }
        val legacyUploadCache = File(cache, "gpic_upload_cache.json").apply {
            writeText(
                JSONObject().put(
                    "uri://x",
                    JSONObject().put("upload_id", "uid_1").put("file_size", 500L).put("timestamp", System.currentTimeMillis() / 1000)
                ).toString()
            )
        }

        // No active account yet: defer migration without writing marker
        state.migrateIfNeeded(null)
        assertTrue(legacyChecked.exists())
        assertFalse(File(files, "accounts/.state_version").exists())

        // Migrate to acct_a
        state.migrateIfNeeded("acct_a")
        assertFalse(legacyChecked.exists())
        assertFalse(legacyHistory.exists())
        assertFalse(legacyIndex.exists())
        assertFalse(legacyUploadCache.exists())
        assertTrue(state.checkedFile("acct_a").exists())
        assertTrue(state.historyFile("acct_a").exists())
        assertTrue(state.mediaIndexFile("acct_a").exists())
        assertTrue(state.uploadCacheFile("acct_a").exists())
        assertTrue(File(files, "accounts/.state_version").exists())

        // Migrated upload cache has account_id stamped and can resume under acct_a only
        val ucA = UploadCache(state.uploadCacheFile("acct_a"), "acct_a")
        assertEquals("uid_1", ucA.get("uri://x")?.getString("upload_id"))

        // Idempotent: second call doesn't overwrite or duplicate
        state.migrateIfNeeded("acct_b")
        assertFalse(state.checkedFile("acct_b").exists())

        // Deleting acct_a removes only acct_a state
        val checkedB = CheckedCache(state.checkedFile("acct_b"), "acct_b")
        checkedB.record("doc://b", 10L, 100L, "mk_b")
        checkedB.flush()
        state.deleteAccountState("acct_a")
        assertFalse(state.accountFilesDir("acct_a").exists())
        assertFalse(state.accountCacheDir("acct_a").exists())
        assertTrue(state.checkedFile("acct_b").exists())
    }

    @Test
    fun rateStateIsIsolatedPerAccount() {
        val stateA = GooglePhotosApi.rateStateFor("test_acct_a")
        val stateB = GooglePhotosApi.rateStateFor("test_acct_b")
        try {
            stateA.pauseForQuota(60_000L)
            stateA.pacer.onRateLimited()

            assertTrue(stateA.quotaPauseUntil > System.currentTimeMillis())
            assertEquals(0L, stateB.quotaPauseUntil)
            assertEquals(8.0, stateB.pacer.perSec, 0.001)
            assertTrue(stateA.pacer.perSec < stateB.pacer.perSec)
        } finally {
            GooglePhotosApi.clearRateState("test_acct_a")
            GooglePhotosApi.clearRateState("test_acct_b")
        }
    }
}
