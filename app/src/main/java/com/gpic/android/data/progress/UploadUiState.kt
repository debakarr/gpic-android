package com.gpic.android.data.progress

import com.gpic.android.data.dji.DjiFile
import com.gpic.android.util.formatSize
import java.util.ArrayDeque

/**
 * Lifecycle phase of an upload batch, shared by the pinned status bar, progress sheet,
 * Activity screen, and foreground notification.
 */
enum class UploadRunPhase {
    IDLE,
    PREPARING,
    UPLOADING,
    CANCELLING,
    COMPLETE,
    COMPLETE_WITH_ERRORS;

    val isActive: Boolean
        get() = this == PREPARING || this == UPLOADING || this == CANCELLING

    val isFinished: Boolean
        get() = this == COMPLETE || this == COMPLETE_WITH_ERRORS
}

data class NotificationSummary(
    val title: String,
    val text: String,
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
)

data class ErrorFileItem(
    val key: String,
    val fileName: String,
    val message: String,
    val error: String?,
    val accountEmail: String? = null,
)

data class ErrorGroup(
    val key: String,
    val title: String,
    val sampleMessage: String,
    val files: List<ErrorFileItem>,
) {
    val count: Int get() = files.size
}

data class TargetUploadSummary(
    val accountId: String,
    val email: String,
    val totalFiles: Int,
    val uploaded: Int = 0,
    val skipped: Int = 0,
    val rejected: Int = 0,
    val failed: Int = 0,
    val cancelled: Int = 0,
    val isRunning: Boolean = false,
    val isPending: Boolean = false,
    val error: String? = null,
)

data class UploadFileItem(
    val key: String,
    val file: DjiFile,
    val status: UploadStatus,
    val statusLabel: String,
    val detailLine: String,
    val rawMessage: String,
    val percentage: Float,
    val bytesUploaded: Long,
    val totalBytes: Long,
    val error: String?,
    val deleted: Boolean,
    val staleKey: String?,
    val accountEmail: String? = null,
) {
    val isActive: Boolean get() = status in ACTIVE_STATUSES
    val isFailed: Boolean get() = status == UploadStatus.ERROR || status == UploadStatus.CANCELLED
}

/**
 * Single source of truth for upload progress across the pinned status bar,
 * expandable modal bottom sheet, Activity screen, and foreground notification.
 */
data class UploadUiState(
    val phase: UploadRunPhase = UploadRunPhase.IDLE,
    val totalFiles: Int = 0,
    val totalBytes: Long = 0L,
    val processedBytes: Long = 0L,
    val fraction: Float = 0f,
    val percent: Int = 0,
    val bytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val uploaded: Int = 0,
    val alreadyThere: Int = 0,
    val skipped: Int = 0,
    val rejected: Int = 0,
    val failed: Int = 0,
    val cancelled: Int = 0,
    val deleted: Int = 0,
    val relocated: Int = 0,
    val wasCancelled: Boolean = false,
    val notice: String? = null,
    val dismissed: Boolean = false,
    val items: List<UploadFileItem> = emptyList(),
    val errorGroups: List<ErrorGroup> = emptyList(),
    val targetResults: List<TargetUploadSummary> = emptyList(),
    val activeTargetEmail: String? = null,
) {
    val doneCount: Int get() = uploaded + alreadyThere + skipped + rejected + failed
    val retryableCount: Int get() = failed + cancelled
    val hasErrors: Boolean get() = failed > 0

    /** Visible whenever a run is active, or finished and not yet dismissed by the user. */
    val showBar: Boolean get() = phase != UploadRunPhase.IDLE && (phase.isActive || !dismissed)

    fun barSummary(): String = when (phase) {
        UploadRunPhase.IDLE -> ""
        UploadRunPhase.PREPARING -> if (totalFiles > 0) {
            "Preparing $totalFiles ${if (totalFiles == 1) "file" else "files"}…"
        } else {
            "Preparing upload…"
        }
        UploadRunPhase.UPLOADING -> buildList {
            add("Uploading $doneCount of $totalFiles")
            if (targetResults.size > 1 && !activeTargetEmail.isNullOrBlank()) {
                add(activeTargetEmail.substringBefore('@'))
            }
            add("$percent%")
            if (bytesPerSec > 0L) add("${formatSize(bytesPerSec)}/s")
            etaSeconds?.takeIf { it > 0L }?.let { add(formatEtaShort(it)) }
            if (failed > 0) add("$failed failed")
        }.joinToString(" · ")
        UploadRunPhase.CANCELLING -> buildList {
            add("Cancelling · $doneCount of $totalFiles")
            add("$percent%")
            if (failed > 0) add("$failed failed")
        }.joinToString(" · ")
        UploadRunPhase.COMPLETE, UploadRunPhase.COMPLETE_WITH_ERRORS -> completionSummary()
    }

    fun completionSummary(): String {
        val parts = buildList {
            if (uploaded > 0) add("$uploaded uploaded")
            if (alreadyThere > 0) add("$alreadyThere already there")
            if (skipped > 0) add("$skipped skipped")
            if (rejected > 0) add("$rejected rejected")
            if (failed > 0) add("$failed failed")
            if (cancelled > 0) add("$cancelled cancelled")
        }
        if (parts.isEmpty()) {
            return if (wasCancelled) "Cancelled" else "Upload complete"
        }
        val joined = parts.joinToString(" · ")
        return if (wasCancelled && cancelled == 0 && failed == 0) "Cancelled · $joined" else joined
    }

    fun notificationSummary(): NotificationSummary = when (phase) {
        UploadRunPhase.IDLE -> NotificationSummary(
            title = "GPic",
            text = "Preparing upload…",
            progress = 0,
            max = 0,
            indeterminate = true,
        )
        UploadRunPhase.PREPARING -> NotificationSummary(
            title = barSummary(),
            text = notice ?: "Preparing files…",
            progress = 0,
            max = 0,
            indeterminate = true,
        )
        UploadRunPhase.UPLOADING, UploadRunPhase.CANCELLING -> NotificationSummary(
            title = barSummary(),
            text = buildString {
                append("${formatSize(processedBytes)} of ${formatSize(totalBytes)}")
                if (failed > 0) append(" · $failed failed")
            },
            progress = percent,
            max = 100,
            indeterminate = totalBytes <= 0L,
        )
        UploadRunPhase.COMPLETE, UploadRunPhase.COMPLETE_WITH_ERRORS -> {
            val (displayPercent, _) = computeDisplayProgress(this)
            NotificationSummary(
                title = barSummary(),
                text = notice ?: "${formatSize(processedBytes)} of ${formatSize(totalBytes)}",
                progress = displayPercent,
                max = 100,
                indeterminate = false,
            )
        }
    }

    fun formatErrorsForClipboard(): String = buildString {
        append(
            "GPic upload errors: $uploaded uploaded, ${alreadyThere + skipped} skipped, $failed failed of $totalFiles\n",
        )
        errorGroups.forEach { group ->
            append("\n[${group.title}] (${group.count})\n")
            group.files.forEach { file ->
                val acct = file.accountEmail?.let { "[$it] " }.orEmpty()
                append("FAIL $acct${file.fileName}: ${file.error ?: file.message}\n")
            }
        }
    }
}

/**
 * Computes rolling throughput in bytes/second over a sliding [windowMs] (default 5 s) window
 * using monotonic byte counts from [ProgressTracker].
 */
class SpeedEstimator(private val windowMs: Long = DEFAULT_WINDOW_MS) {
    private data class Sample(val timeMs: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()
    private var lastTimeMs: Long = Long.MIN_VALUE
    private var lastBytes: Long = 0L

    fun reset() {
        samples.clear()
        lastTimeMs = Long.MIN_VALUE
        lastBytes = 0L
    }

    fun record(bytes: Long, nowMs: Long): Long {
        val t = if (lastTimeMs == Long.MIN_VALUE) nowMs else maxOf(nowMs, lastTimeMs)
        val b = if (samples.isEmpty()) bytes.coerceAtLeast(0L) else maxOf(lastBytes, bytes)
        lastTimeMs = t
        lastBytes = b

        if (samples.isNotEmpty() && samples.last.timeMs == t) {
            samples.removeLast()
        }
        samples.addLast(Sample(t, b))

        val cutoff = t - windowMs
        while (samples.size > 2) {
            val iter = samples.iterator()
            iter.next()
            val second = iter.next()
            if (second.timeMs <= cutoff) {
                samples.removeFirst()
            } else {
                break
            }
        }

        if (samples.size < 2) return 0L
        val oldest = samples.first
        val newest = samples.last
        val dtMs = newest.timeMs - oldest.timeMs
        if (dtMs <= 0L) return 0L
        val deltaBytes = (newest.bytes - oldest.bytes).coerceAtLeast(0L)
        return (deltaBytes * 1000L) / dtMs
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 5_000L

        fun estimateEtaSeconds(remainingBytes: Long, bytesPerSec: Long): Long? {
            if (remainingBytes <= 0L) return 0L
            if (bytesPerSec <= 0L) return null
            return remainingBytes / bytesPerSec
        }
    }
}

private val ACTIVE_STATUSES = setOf(
    UploadStatus.PREPARING,
    UploadStatus.HASHING,
    UploadStatus.CHECKING,
    UploadStatus.UPLOADING,
    UploadStatus.RESUMING,
    UploadStatus.COMMITTING,
    UploadStatus.DOWNLOADING,
)

private val PREPARING_ONLY_STATUSES = setOf(
    UploadStatus.PENDING,
    UploadStatus.QUEUED,
    UploadStatus.PREPARING,
)

private val HTTP_CODE_PATTERNS = listOf(
    Regex("""\b(?:HTTP|Request failed|status)\s+(\d{3})\b""", RegexOption.IGNORE_CASE),
    Regex("""\brejected\s*\((\d{3})\)""", RegexOption.IGNORE_CASE),
    Regex(
        """\b(4\d{2}|5\d{2})\s+(?:Forbidden|Unauthorized|Bad Request|Not Found|Too Many Requests|Internal Server Error|Bad Gateway|Service Unavailable)\b""",
        RegexOption.IGNORE_CASE,
    ),
)

private val EXCEPTION_CLASS_PATTERN = Regex("""\b([A-Z][A-Za-z0-9]*(?:Exception|Error))\b""")

/** Formats short ETA strings like `45s left`, `2m left`, `1h 5m left`. */
fun formatEtaShort(seconds: Long): String {
    if (seconds <= 0L) return ""
    if (seconds < 60L) return "${seconds}s left"
    val totalMin = seconds / 60L
    if (totalMin < 60L) return "${totalMin}m left"
    val hours = totalMin / 60L
    val mins = totalMin % 60L
    return if (mins == 0L) "${hours}h left" else "${hours}h ${mins}m left"
}

/**
 * Classifies an error into `(groupKey, humanTitle)` by HTTP status code, Java/Kotlin exception class,
 * or normalized message prefix.
 */
fun classifyError(error: String?, message: String?): Pair<String, String> {
    val raw = error?.trim()?.takeIf { it.isNotEmpty() }
        ?: message?.trim()?.takeIf { it.isNotEmpty() }
        ?: return "msg:unknown error" to "Unknown error"

    for (pattern in HTTP_CODE_PATTERNS) {
        val code = pattern.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (code != null && code in 400..599) {
            val title = when (code) {
                401 -> "HTTP 401 (Auth expired)"
                403 -> "HTTP 403 (Forbidden)"
                404 -> "HTTP 404 (Not found)"
                429 -> "HTTP 429 (Rate limited)"
                in 500..599 -> "HTTP $code (Server error)"
                else -> "HTTP $code"
            }
            return "http:$code" to title
        }
    }

    val exceptions = EXCEPTION_CLASS_PATTERN.findAll(raw).map { it.groupValues[1] }.toList()
    if (exceptions.isNotEmpty()) {
        val chosen = exceptions.lastOrNull { it != "RuntimeException" && it != "Exception" } ?: exceptions.first()
        return "ex:$chosen" to chosen
    }

    val firstLine = raw.lineSequence().firstOrNull()?.trim().orEmpty()
    val withoutEndpoint = firstLine.replace(Regex("""^\[[^]]+]\s*"""), "")
    val colonIdx = withoutEndpoint.indexOf(':')
    val prefixCandidate = if (colonIdx >= 6) withoutEndpoint.substring(0, colonIdx) else withoutEndpoint
    val dotIdx = prefixCandidate.indexOf('.')
    val sentence = if (dotIdx >= 10) prefixCandidate.substring(0, dotIdx) else prefixCandidate
    val clean = sentence.trim().take(48).ifEmpty { "Unknown error" }
    return "msg:${clean.lowercase()}" to clean
}

/** Groups failed items by HTTP code, exception type, or normalized message prefix (largest group first). */
fun groupErrors(items: List<UploadFileItem>): List<ErrorGroup> {
    val failed = items.filter { it.status == UploadStatus.ERROR }
    if (failed.isEmpty()) return emptyList()
    return failed
        .groupBy { classifyError(it.error, it.rawMessage) }
        .map { (classified, groupItems) ->
            val (key, title) = classified
            val sample = groupItems.firstNotNullOfOrNull { it.error?.takeIf(String::isNotBlank) }
                ?: groupItems.first().rawMessage.ifBlank { title }
            ErrorGroup(
                key = key,
                title = title,
                sampleMessage = sample,
                files = groupItems.map { item ->
                    ErrorFileItem(
                        key = item.key,
                        fileName = item.file.displayName,
                        message = item.rawMessage,
                        error = item.error,
                        accountEmail = item.accountEmail,
                    )
                },
            )
        }
        .sortedWith(compareByDescending<ErrorGroup> { it.count }.thenBy { it.title })
}

private fun isAlreadyInLibraryMessage(message: String): Boolean =
    message.contains("already in library", ignoreCase = true) ||
        message.contains("already backed up", ignoreCase = true)

private fun itemSortBucket(status: UploadStatus): Int = when (status) {
    UploadStatus.UPLOADING, UploadStatus.RESUMING, UploadStatus.DOWNLOADING -> 0
    UploadStatus.COMMITTING, UploadStatus.CHECKING, UploadStatus.HASHING, UploadStatus.PREPARING -> 1
    UploadStatus.ERROR, UploadStatus.CANCELLED -> 2
    UploadStatus.QUEUED, UploadStatus.PENDING -> 3
    UploadStatus.COMPLETED, UploadStatus.SKIPPED, UploadStatus.REJECTED -> 4
}

/**
 * Pure builder deriving [UploadUiState] from a progress snapshot, enforcing monotonic byte progress
 * and 5-second rolling throughput + ETA.
 */
fun buildUploadUiState(
    runFiles: List<DjiFile>,
    progressMap: Map<String, FileProgress>,
    totalFiles: Int,
    totalBytes: Long,
    uploadRunning: Boolean,
    cancelling: Boolean,
    wasCancelled: Boolean,
    notice: String?,
    prevMonotonicBytes: Long,
    speedEstimator: SpeedEstimator,
    nowMs: Long,
    dismissed: Boolean = false,
    targetResults: List<TargetUploadSummary> = emptyList(),
    activeTargetEmail: String? = null,
    runProgressMap: Map<String, FileProgress> = progressMap,
): UploadUiState {
    val multiTarget = targetResults.size > 1
    val activeMap = if (multiTarget) runProgressMap else progressMap
    if (!uploadRunning && totalFiles == 0 && activeMap.isEmpty() && runFiles.isEmpty()) {
        return UploadUiState(phase = UploadRunPhase.IDLE)
    }

    val effectiveTotalFiles = if (multiTarget) {
        maxOf(totalFiles, activeMap.size)
    } else {
        maxOf(totalFiles, runFiles.size, activeMap.size)
    }
    val mapTotalBytes = activeMap.values.sumOf { it.totalBytes }
    val runTotalBytes = if (multiTarget) 0L else runFiles.sumOf { it.sizeBytes }
    val effectiveTotalBytes = maxOf(totalBytes, mapTotalBytes, runTotalBytes)

    val rawSettledBytes = activeMap.values.sumOf { it.settledBytes }.coerceIn(0L, effectiveTotalBytes)
    val monotonicBytes = maxOf(prevMonotonicBytes, rawSettledBytes).coerceIn(0L, effectiveTotalBytes)

    var uploaded = 0
    var alreadyThere = 0
    var skipped = 0
    var rejected = 0
    var failed = 0
    var cancelled = 0
    var deleted = 0
    var relocated = 0

    for (fp in activeMap.values) {
        when (fp.status) {
            UploadStatus.COMPLETED -> uploaded++
            UploadStatus.SKIPPED -> if (isAlreadyInLibraryMessage(fp.message)) alreadyThere++ else skipped++
            UploadStatus.REJECTED -> rejected++
            UploadStatus.ERROR -> failed++
            UploadStatus.CANCELLED -> cancelled++
            else -> {}
        }
        if (fp.staleKey != null) relocated++
    }
    for (fp in progressMap.values) {
        if (fp.deleted) deleted++
    }

    val phase = when {
        uploadRunning && cancelling -> UploadRunPhase.CANCELLING
        uploadRunning && (activeMap.isEmpty() || activeMap.values.all { it.status in PREPARING_ONLY_STATUSES }) ->
            UploadRunPhase.PREPARING
        uploadRunning -> UploadRunPhase.UPLOADING
        failed > 0 -> UploadRunPhase.COMPLETE_WITH_ERRORS
        else -> UploadRunPhase.COMPLETE
    }

    val fraction = if (effectiveTotalBytes > 0L) {
        (monotonicBytes.toFloat() / effectiveTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else if (phase == UploadRunPhase.COMPLETE && !wasCancelled && cancelled == 0 && failed == 0) {
        1f
    } else if (phase.isFinished && effectiveTotalFiles > 0) {
        ((uploaded + alreadyThere + skipped + rejected).toFloat() / effectiveTotalFiles.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val percent = (fraction * 100f).toInt().coerceIn(0, 100)

    val bytesPerSec: Long
    val etaSeconds: Long?
    if (uploadRunning && !cancelling) {
        bytesPerSec = speedEstimator.record(monotonicBytes, nowMs)
        val remaining = (effectiveTotalBytes - monotonicBytes).coerceAtLeast(0L)
        etaSeconds = SpeedEstimator.estimateEtaSeconds(remaining, bytesPerSec)
    } else {
        bytesPerSec = 0L
        etaSeconds = null
    }

    val rawItems = if (multiTarget) {
        val byKey = runFiles.associateBy { it.key }
        val emailByAccount = targetResults.associate { it.accountId to it.email }
        activeMap.entries.map { (compositeKey, fp) ->
            val accountId = compositeKey.substringBefore("::", "")
            val email = emailByAccount[accountId]
            val file = byKey[fp.filePath] ?: DjiFile(
                displayName = fp.fileName,
                sizeBytes = fp.totalBytes,
                lastModified = 0L,
            )
            toUploadFileItem(compositeKey, file, fp, accountEmail = email)
        }
    } else {
        val seenKeys = HashSet<String>(runFiles.size + progressMap.size)
        buildList(runFiles.size + progressMap.size) {
            for (file in runFiles) {
                val key = file.key
                seenKeys += key
                val fp = progressMap[key]
                add(toUploadFileItem(key, file, fp))
            }
            for ((key, fp) in progressMap) {
                if (seenKeys.add(key)) {
                    val synthetic = DjiFile(
                        displayName = fp.fileName,
                        sizeBytes = fp.totalBytes,
                        lastModified = 0L,
                    )
                    add(toUploadFileItem(key, synthetic, fp))
                }
            }
        }
    }
    val sortedItems = rawItems.sortedWith(compareBy { itemSortBucket(it.status) })
    val errorGroups = groupErrors(sortedItems)

    return UploadUiState(
        phase = phase,
        totalFiles = effectiveTotalFiles,
        totalBytes = effectiveTotalBytes,
        processedBytes = monotonicBytes,
        fraction = fraction,
        percent = percent,
        bytesPerSec = bytesPerSec,
        etaSeconds = etaSeconds,
        uploaded = uploaded,
        alreadyThere = alreadyThere,
        skipped = skipped,
        rejected = rejected,
        failed = failed,
        cancelled = cancelled,
        deleted = deleted,
        relocated = relocated,
        wasCancelled = wasCancelled,
        notice = notice,
        dismissed = if (phase.isActive) false else dismissed,
        items = sortedItems,
        errorGroups = errorGroups,
        targetResults = targetResults,
        activeTargetEmail = activeTargetEmail,
    )
}

private fun toUploadFileItem(
    key: String,
    file: DjiFile,
    fp: FileProgress?,
    accountEmail: String? = null,
): UploadFileItem {
    if (fp == null) {
        return UploadFileItem(
            key = key,
            file = file,
            status = UploadStatus.QUEUED,
            statusLabel = "Queued",
            detailLine = "Queued",
            rawMessage = "",
            percentage = 0f,
            bytesUploaded = 0L,
            totalBytes = file.sizeBytes,
            error = null,
            deleted = false,
            staleKey = null,
            accountEmail = accountEmail,
        )
    }
    return UploadFileItem(
        key = key,
        file = file,
        status = fp.status,
        statusLabel = fp.statusLabel,
        detailLine = fp.detailLine,
        rawMessage = fp.message,
        percentage = fp.percentage.coerceIn(0f, 100f),
        bytesUploaded = fp.bytesUploaded,
        totalBytes = fp.totalBytes,
        error = fp.error,
        deleted = fp.deleted,
        staleKey = fp.staleKey,
        accountEmail = accountEmail,
    )
}

/**
 * Display `(percent, fraction)` for [OverallProgressHeader] and notifications:
 * only returns `(100, 1f)` when the run finished cleanly without cancellation or errors.
 */
fun computeDisplayProgress(state: UploadUiState): Pair<Int, Float> {
    val cleanComplete = state.phase == UploadRunPhase.COMPLETE &&
        !state.wasCancelled &&
        state.cancelled == 0 &&
        !state.hasErrors
    return if (cleanComplete) {
        100 to 1f
    } else {
        state.percent.coerceIn(0, 100) to state.fraction.coerceIn(0f, 1f)
    }
}

/** Label for the secondary CTA on [PinnedUploadStatusBar] when retryable items exist. */
fun pinnedBarActionText(retryableCount: Int, canRetry: Boolean): String? = when {
    retryableCount <= 0 -> null
    canRetry -> "Retry"
    else -> "Fix account"
}

/** True when [PinnedUploadStatusBar] renders with `errorContainer` and requires `onErrorContainer` buttons. */
fun usesErrorContrast(phase: UploadRunPhase, failed: Int): Boolean =
    !phase.isActive && failed > 0

/** Singular/plural toast text for copying batch errors. */
fun formatCopiedErrorsMessage(failedCount: Int): String =
    if (failedCount == 1) "Copied 1 error" else "Copied $failedCount errors"
