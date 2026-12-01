package com.gpic.android.data.dji

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MediaGroup(
    val id: String,
    val label: String,
    val items: List<DjiFile>,
)

/**
 * Groups media files by capture day (using [DjiFile.takenMs] with fallback to [DjiFile.lastModified]),
 * ordered newest-first with unknown timestamps placed last under "Unknown".
 */
fun groupByDay(
    files: List<DjiFile>,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<MediaGroup> = MediaGrouper.groupByDay(files, nowMs, zoneId)

object MediaGrouper {
    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun effectiveTimestampMs(file: DjiFile): Long =
        file.takenMs.takeIf { it > 0L } ?: file.lastModified.takeIf { it > 0L } ?: 0L

    fun groupByDay(
        files: List<DjiFile>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<MediaGroup> {
        if (files.isEmpty()) return emptyList()

        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val yesterday = today.minusDays(1)

        val byDate = LinkedHashMap<LocalDate, MutableList<DjiFile>>()
        val unknown = mutableListOf<DjiFile>()

        for (file in files) {
            val ts = effectiveTimestampMs(file)
            if (ts <= 0L) {
                unknown += file
            } else {
                val date = Instant.ofEpochMilli(ts).atZone(zoneId).toLocalDate()
                byDate.getOrPut(date) { mutableListOf() } += file
            }
        }

        val groups = byDate.entries
            .sortedByDescending { it.key }
            .map { (date, items) ->
                val label = when (date) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> date.format(dateFormatter)
                }
                MediaGroup(
                    id = date.toString(),
                    label = label,
                    items = items.sortedByDescending(::effectiveTimestampMs),
                )
            }
            .toMutableList()

        if (unknown.isNotEmpty()) {
            groups += MediaGroup(
                id = "unknown",
                label = "Unknown",
                items = unknown,
            )
        }
        return groups
    }
}
