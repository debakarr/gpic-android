package com.gpic.android.data.cache

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Resolves per-account file paths and handles one-time migration from legacy global files.
 */
class AccountState(private val filesDir: File, private val cacheDir: File) {

    fun accountFilesDir(accountId: String): File = File(filesDir, "accounts/$accountId")

    fun accountCacheDir(accountId: String): File = File(cacheDir, "accounts/$accountId")

    fun checkedFile(accountId: String): File = File(accountFilesDir(accountId), LEGACY_CHECKED)

    fun historyFile(accountId: String): File = File(accountFilesDir(accountId), LEGACY_HISTORY)

    fun mediaIndexFile(accountId: String): File = File(accountFilesDir(accountId), LEGACY_INDEX)

    fun uploadCacheFile(accountId: String): File = File(accountCacheDir(accountId), LEGACY_UPLOAD_CACHE)

    private val versionFile = File(filesDir, "accounts/.state_version")

    /**
     * Moves the four legacy global state files into [activeAccountId]'s directory once.
     * Defers if legacy files exist and no account is active yet.
     */
    @Synchronized
    fun migrateIfNeeded(activeAccountId: String?) {
        if (versionFile.exists()) return
        val legacyPairs = listOf(
            File(filesDir, LEGACY_CHECKED) to { id: String -> checkedFile(id) },
            File(filesDir, LEGACY_HISTORY) to { id: String -> historyFile(id) },
            File(filesDir, LEGACY_INDEX) to { id: String -> mediaIndexFile(id) },
            File(cacheDir, LEGACY_UPLOAD_CACHE) to { id: String -> uploadCacheFile(id) },
        )
        val hasLegacy = legacyPairs.any { (src, _) -> src.exists() }
        if (!hasLegacy) {
            writeVersionMarker()
            return
        }
        if (activeAccountId.isNullOrBlank()) return

        legacyPairs.forEach { (src, targetFn) ->
            if (!src.exists()) return@forEach
            val dst = targetFn(activeAccountId)
            if (!dst.exists()) {
                moveFile(src, dst)
            }
        }
        stampUploadCacheAccount(uploadCacheFile(activeAccountId), activeAccountId)
        writeVersionMarker()
    }

    @Synchronized
    fun deleteAccountState(accountId: String) {
        accountFilesDir(accountId).deleteRecursively()
        accountCacheDir(accountId).deleteRecursively()
    }

    private fun writeVersionMarker() {
        runCatching {
            versionFile.parentFile?.mkdirs()
            versionFile.writeText(STATE_VERSION)
        }
    }

    private fun moveFile(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        if (src.renameTo(dst)) return
        runCatching {
            src.copyTo(dst, overwrite = false)
            src.delete()
        }
    }

    private fun stampUploadCacheAccount(file: File, accountId: String) {
        if (!file.exists()) return
        runCatching {
            val obj = JSONObject(file.readText())
            var changed = false
            for (k in obj.keys()) {
                val entry = obj.optJSONObject(k) ?: continue
                if (!entry.has("account_id")) {
                    entry.put("account_id", accountId)
                    changed = true
                }
            }
            if (changed) file.writeText(obj.toString())
        }
    }

    companion object {
        const val STATE_VERSION = "1"
        private const val LEGACY_CHECKED = "gpic_checked.json"
        private const val LEGACY_HISTORY = "gpic_upload_history.json"
        private const val LEGACY_INDEX = "gpic_media_index.json"
        private const val LEGACY_UPLOAD_CACHE = "gpic_upload_cache.json"

        fun from(context: Context): AccountState =
            AccountState(context.filesDir, context.cacheDir)
    }
}
