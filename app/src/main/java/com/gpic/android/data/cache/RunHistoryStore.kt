package com.gpic.android.data.cache

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Summary of a completed, cancelled, or partially failed upload batch persisted for the Activity tab.
 * Stores only summary counts and target email labels — never auth tokens, secrets, or credentials.
 */
data class RunHistoryEntry(
    val id: String,
    val timestampMs: Long,
    val sourceLabel: String,
    val targetEmails: List<String>,
    val totalFiles: Int,
    val totalBytes: Long,
    val uploaded: Int,
    val alreadyThere: Int,
    val skipped: Int,
    val rejected: Int,
    val failed: Int,
    val cancelled: Int,
    val deleted: Int,
    val wasCancelled: Boolean,
    val durationMs: Long,
) {
    val doneCount: Int get() = uploaded + alreadyThere + skipped + rejected + failed

    fun summaryLine(): String {
        val parts = buildList {
            if (uploaded > 0) add("$uploaded uploaded")
            if (alreadyThere > 0) add("$alreadyThere already there")
            if (skipped > 0) add("$skipped skipped")
            if (rejected > 0) add("$rejected rejected")
            if (failed > 0) add("$failed failed")
            if (cancelled > 0) add("$cancelled cancelled")
        }
        if (parts.isEmpty()) {
            return if (wasCancelled) "Cancelled" else "Completed"
        }
        val joined = parts.joinToString(" · ")
        return if (wasCancelled && cancelled == 0 && failed == 0) "Cancelled · $joined" else joined
    }
}

/**
 * Persistent bounded store (`filesDir/gpic_run_history.json`) of up to [maxEntries] recent upload runs.
 */
class RunHistoryStore(
    private val file: File,
    private val maxEntries: Int = MAX_ENTRIES,
) {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    @Synchronized
    fun load(): List<RunHistoryEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    parseEntry(obj)?.let(::add)
                }
            }.take(maxEntries)
        }.getOrElse { emptyList() }
    }

    @Synchronized
    fun record(entry: RunHistoryEntry): List<RunHistoryEntry> {
        val updated = buildList {
            add(entry)
            load().filterTo(this) { it.id != entry.id }
        }.take(maxEntries)
        write(updated)
        return updated
    }

    @Synchronized
    fun clear() {
        runCatching {
            if (file.exists()) file.delete()
            val tmp = File(file.path + ".tmp")
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun write(entries: List<RunHistoryEntry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(toJson(it)) }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun toJson(e: RunHistoryEntry): JSONObject = JSONObject().apply {
        put("id", e.id)
        put("ts", e.timestampMs)
        put("src", e.sourceLabel)
        put("emails", JSONArray(e.targetEmails))
        put("total_files", e.totalFiles)
        put("total_bytes", e.totalBytes)
        put("uploaded", e.uploaded)
        put("already_there", e.alreadyThere)
        put("skipped", e.skipped)
        put("rejected", e.rejected)
        put("failed", e.failed)
        put("cancelled", e.cancelled)
        put("deleted", e.deleted)
        put("was_cancelled", e.wasCancelled)
        put("duration_ms", e.durationMs)
    }

    private fun parseEntry(obj: JSONObject): RunHistoryEntry? {
        val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: return null
        val emailsArr = obj.optJSONArray("emails")
        val emails = buildList {
            if (emailsArr != null) {
                for (i in 0 until emailsArr.length()) {
                    val email = emailsArr.optString(i, "").trim()
                    if (email.isNotEmpty()) add(email)
                }
            }
        }
        return RunHistoryEntry(
            id = id,
            timestampMs = obj.optLong("ts", 0L),
            sourceLabel = obj.optString("src", "Library"),
            targetEmails = emails,
            totalFiles = obj.optInt("total_files", 0),
            totalBytes = obj.optLong("total_bytes", 0L),
            uploaded = obj.optInt("uploaded", 0),
            alreadyThere = obj.optInt("already_there", 0),
            skipped = obj.optInt("skipped", 0),
            rejected = obj.optInt("rejected", 0),
            failed = obj.optInt("failed", 0),
            cancelled = obj.optInt("cancelled", 0),
            deleted = obj.optInt("deleted", 0),
            wasCancelled = obj.optBoolean("was_cancelled", false),
            durationMs = obj.optLong("duration_ms", 0L),
        )
    }

    companion object {
        const val MAX_ENTRIES = 20
        const val FILE_NAME = "gpic_run_history.json"
    }
}
