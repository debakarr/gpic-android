package com.gpic.android.ui.screens.activity

import com.gpic.android.data.cache.RunHistoryEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * One calendar day bucket inside the 7-day "Your Backup Rhythm" chart.
 */
data class BackupRhythmDay(
    val date: LocalDate,
    val dayInitial: String,
    val dayNumber: Int,
    val fullDateLabel: String,
    val backedUpCount: Int,
    val uploadedCount: Int,
    val totalBytes: Long,
    val runCount: Int,
    val runIds: Set<String>,
    val heightFraction: Float,
    val sharePercent: Int,
)

/**
 * Aggregated 7-day backup rhythm window ending on today's local date.
 */
data class BackupRhythmWindow(
    val days: List<BackupRhythmDay>,
    val rangeLabel: String,
    val totalBackedUp: Int,
    val totalBytes: Long,
    val defaultSelectedIndex: Int,
)

/**
 * Buckets [entries] into the last 7 local calendar days (oldest -> newest) for the
 * Activity tab's interactive "Your Backup Rhythm" capsule bar chart.
 */
fun buildBackupRhythmWindow(
    entries: List<RunHistoryEntry>,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): BackupRhythmWindow {
    val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val dates = (6 downTo 0).map { offset -> today.minusDays(offset.toLong()) }
    val byDate = entries
        .filter { it.timestampMs > 0L }
        .groupBy { Instant.ofEpochMilli(it.timestampMs).atZone(zoneId).toLocalDate() }

    val fullFmt = DateTimeFormatter.ofPattern("EEEE, d MMM", locale)
    val shortFmt = DateTimeFormatter.ofPattern("d MMM", locale)

    val rawCounts = dates.map { date ->
        val dayRuns = byDate[date].orEmpty()
        dayRuns.sumOf { (it.uploaded + it.alreadyThere).coerceAtLeast(0) }
    }
    val maxCount = rawCounts.maxOrNull() ?: 0
    val totalBackedUp = rawCounts.sum()

    val days = dates.mapIndexed { idx, date ->
        val dayRuns = byDate[date].orEmpty()
        val backedUp = rawCounts[idx]
        val uploaded = dayRuns.sumOf { it.uploaded.coerceAtLeast(0) }
        val bytes = dayRuns.sumOf { it.totalBytes.coerceAtLeast(0L) }
        val heightFraction = when {
            maxCount <= 0 -> 0f
            backedUp > 0 -> (backedUp.toFloat() / maxCount.toFloat()).coerceIn(0f, 1f)
            dayRuns.isNotEmpty() -> 0.14f
            else -> 0f
        }
        val sharePercent = if (totalBackedUp > 0) {
            ((backedUp * 100.0) / totalBackedUp).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        BackupRhythmDay(
            date = date,
            dayInitial = date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
            dayNumber = date.dayOfMonth,
            fullDateLabel = date.format(fullFmt),
            backedUpCount = backedUp,
            uploadedCount = uploaded,
            totalBytes = bytes,
            runCount = dayRuns.size,
            runIds = dayRuns.mapTo(HashSet()) { it.id },
            heightFraction = heightFraction,
            sharePercent = sharePercent,
        )
    }

    val totalBytes = days.sumOf { it.totalBytes }
    val defaultSelectedIndex = days.indexOfLast { it.runCount > 0 }.let { if (it >= 0) it else days.lastIndex }
    val rangeLabel = "${dates.first().format(shortFmt)} — ${dates.last().format(shortFmt)}"

    return BackupRhythmWindow(
        days = days,
        rangeLabel = rangeLabel,
        totalBackedUp = totalBackedUp,
        totalBytes = totalBytes,
        defaultSelectedIndex = defaultSelectedIndex,
    )
}
