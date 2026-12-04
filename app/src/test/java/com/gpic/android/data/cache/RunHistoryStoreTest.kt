package com.gpic.android.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RunHistoryStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun entry(
        id: String,
        ts: Long = 1_700_000_000_000L,
        source: String = "Library",
        emails: List<String> = listOf("user@example.com"),
        uploaded: Int = 3,
        failed: Int = 0,
        cancelled: Int = 0,
        wasCancelled: Boolean = false,
    ) = RunHistoryEntry(
        id = id,
        timestampMs = ts,
        sourceLabel = source,
        targetEmails = emails,
        totalFiles = uploaded + failed + cancelled,
        totalBytes = 10_240L,
        uploaded = uploaded,
        alreadyThere = 0,
        skipped = 0,
        rejected = 0,
        failed = failed,
        cancelled = cancelled,
        deleted = 0,
        wasCancelled = wasCancelled,
        durationMs = 1_500L,
    )

    @Test
    fun emptyLoadReturnsEmptyList() {
        val store = RunHistoryStore(File(tmp.root, "history.json"))
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun recordPersistsNewestFirstAndDeduplicatesById() {
        val file = File(tmp.root, "history.json")
        val store = RunHistoryStore(file)

        store.record(entry("run-1", ts = 1000L, uploaded = 2))
        store.record(entry("run-2", ts = 2000L, uploaded = 5, emails = listOf("a@example.com", "b@example.com")))
        store.record(entry("run-1", ts = 3000L, uploaded = 4))

        val reloaded = RunHistoryStore(file).load()
        assertEquals(2, reloaded.size)
        assertEquals("run-1", reloaded[0].id)
        assertEquals(4, reloaded[0].uploaded)
        assertEquals("run-2", reloaded[1].id)
        assertEquals(listOf("a@example.com", "b@example.com"), reloaded[1].targetEmails)
    }

    @Test
    fun recordCapsAtMaxEntries() {
        val file = File(tmp.root, "history.json")
        val store = RunHistoryStore(file, maxEntries = 20)

        for (i in 1..25) {
            store.record(entry("run-$i", ts = i * 1_000L))
        }

        val loaded = RunHistoryStore(file, maxEntries = 20).load()
        assertEquals(20, loaded.size)
        assertEquals("run-25", loaded.first().id)
        assertEquals("run-6", loaded.last().id)
    }

    @Test
    fun clearRemovesPersistedHistory() {
        val file = File(tmp.root, "history.json")
        val store = RunHistoryStore(file)
        store.record(entry("run-1"))
        assertEquals(1, store.load().size)

        store.clear()
        assertTrue(store.load().isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun corruptFileReturnsEmptyAndRecoversOnRecord() {
        val file = File(tmp.root, "history.json")
        file.writeText("{not valid json")
        val store = RunHistoryStore(file)
        assertTrue(store.load().isEmpty())

        store.record(entry("run-ok"))
        val loaded = store.load()
        assertEquals(1, loaded.size)
        assertEquals("run-ok", loaded[0].id)
    }

    @Test
    fun serializedHistoryContainsNoTokensOrSecrets() {
        val file = File(tmp.root, "history.json")
        val store = RunHistoryStore(file)
        store.record(entry("run-sec", source = "Camera", emails = listOf("person@gmail.com")))

        val raw = file.readText()
        assertFalse(raw.contains("Token", ignoreCase = true))
        assertFalse(raw.contains("authString", ignoreCase = true))
        assertFalse(raw.contains("androidId", ignoreCase = true))
        assertTrue(raw.contains("person@gmail.com"))
    }
}
