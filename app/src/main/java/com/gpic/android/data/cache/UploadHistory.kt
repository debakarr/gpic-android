package com.gpic.android.data.cache

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Files this install has already uploaded, keyed by name + size → media key.
 *
 * Lets single-pass sources (camera over WiFi) skip a re-run without reading every file twice to
 * hash it first. Lives in filesDir (not cache) so it survives cache clears; "Force re-upload"
 * bypasses it.
 */
class UploadHistory(private val file: File, val accountId: String) {
    constructor(context: Context, accountId: String) : this(
        AccountState.from(context).historyFile(accountId),
        accountId,
    )

    private val entries: MutableMap<String, String> = load()

    private fun id(name: String, size: Long) = "$name|$size"

    @Synchronized
    fun find(name: String, size: Long): String? = entries[id(name, size)]

    private var unsaved = 0

    /** Rewriting the whole file per upload was quadratic over big batches; it's written every 50 and on [flush]. */
    @Synchronized
    fun record(name: String, size: Long, mediaKey: String) {
        entries[id(name, size)] = mediaKey
        if (++unsaved >= 50) flush()
    }

    @Synchronized
    fun flush() {
        if (unsaved == 0) return
        unsaved = 0
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
                .put("account_id", accountId)
                .put("entries", JSONObject(entries as Map<*, *>))
            val tmp = File(file.path + ".tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(file)
        }
    }

    private fun load(): MutableMap<String, String> = runCatching {
        val root = JSONObject(file.readText())
        val o = if (root.has("entries")) {
            val fileAccount = root.optString("account_id", "")
            if (fileAccount.isNotEmpty() && fileAccount != accountId) return@runCatching mutableMapOf()
            root.getJSONObject("entries")
        } else {
            root
        }
        o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }.getOrElse { mutableMapOf() }
}
