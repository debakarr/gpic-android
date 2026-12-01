package com.gpic.android.data.dji

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class MediaGrouperTest {
    private val utc = ZoneId.of("UTC")

    private fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0, second: Int = 0, zone: ZoneId = utc): Long =
        ZonedDateTime.of(year, month, day, hour, minute, second, 0, zone).toInstant().toEpochMilli()

    private fun file(name: String, takenMs: Long = 0L, lastModified: Long = 0L) = DjiFile(
        displayName = name,
        sizeBytes = 1024L,
        lastModified = lastModified,
        takenMs = takenMs,
    )

    @Test
    fun emptyInputReturnsEmptyGroups() {
        assertTrue(MediaGrouper.groupByDay(emptyList()).isEmpty())
    }

    @Test
    fun labelsTodayYesterdayFormattedAndUnknownNewestFirst() {
        val now = epochMs(2026, 12, 1, 15, 0)
        val files = listOf(
            file("old.jpg", takenMs = epochMs(2026, 11, 5, 10, 0)),
            file("unknown.jpg", takenMs = 0L, lastModified = 0L),
            file("today.jpg", takenMs = epochMs(2026, 12, 1, 9, 30)),
            file("yesterday.jpg", lastModified = epochMs(2026, 11, 30, 20, 0)),
            file("negative.jpg", takenMs = -10L, lastModified = -1L),
        )

        val groups = MediaGrouper.groupByDay(files, nowMs = now, zoneId = utc)

        assertEquals(listOf("Today", "Yesterday", "5 Nov 2026", "Unknown"), groups.map { it.label })
        assertEquals(listOf("2026-12-01", "2026-11-30", "2026-11-05", "unknown"), groups.map { it.id })
        assertEquals(listOf("today.jpg"), groups[0].items.map { it.displayName })
        assertEquals(listOf("yesterday.jpg"), groups[1].items.map { it.displayName })
        assertEquals(listOf("old.jpg"), groups[2].items.map { it.displayName })
        assertEquals(listOf("unknown.jpg", "negative.jpg"), groups[3].items.map { it.displayName })
    }

    @Test
    fun prefersTakenMsOverLastModified() {
        val now = epochMs(2026, 12, 1, 12, 0)
        // Copied today (lastModified = today), actually taken 3 days ago.
        val copied = file(
            name = "copied.jpg",
            takenMs = epochMs(2026, 11, 28, 14, 0),
            lastModified = epochMs(2026, 12, 1, 10, 0),
        )
        // takenMs <= 0 falls back to lastModified.
        val fallback = file(
            name = "fallback.jpg",
            takenMs = 0L,
            lastModified = epochMs(2026, 12, 1, 8, 0),
        )

        val groups = MediaGrouper.groupByDay(listOf(copied, fallback), nowMs = now, zoneId = utc)
        assertEquals(listOf("Today", "28 Nov 2026"), groups.map { it.label })
        assertEquals(listOf("fallback.jpg"), groups[0].items.map { it.displayName })
        assertEquals(listOf("copied.jpg"), groups[1].items.map { it.displayName })
    }

    @Test
    fun handlesMidnightAndTimezoneRollover() {
        val ny = ZoneId.of("America/New_York") // UTC-5 in December
        val kolkata = ZoneId.of("Asia/Kolkata") // UTC+5:30

        // 2026-12-02 01:00 UTC is 2026-12-01 20:00 in NY, and 2026-12-02 06:30 in Kolkata.
        val lateUtc = epochMs(2026, 12, 2, 1, 0, zone = utc)
        // 2026-12-01 23:59 UTC is 2026-12-01 18:59 in NY, and 2026-12-02 05:29 in Kolkata.
        val beforeUtcMidnight = epochMs(2026, 12, 1, 23, 59, zone = utc)
        // 2026-12-01 15:00 UTC is 2026-12-01 10:00 in NY, and 2026-12-01 20:30 in Kolkata.
        val afternoonUtc = epochMs(2026, 12, 1, 15, 0, zone = utc)

        val items = listOf(
            file("late.jpg", takenMs = lateUtc),
            file("before_midnight.jpg", takenMs = beforeUtcMidnight),
            file("afternoon.jpg", takenMs = afternoonUtc),
        )

        // In New York at 2026-12-01 23:00 local, all three are Today (Dec 1).
        val nyNow = epochMs(2026, 12, 1, 23, 0, zone = ny)
        val nyGroups = MediaGrouper.groupByDay(items, nowMs = nyNow, zoneId = ny)
        assertEquals(1, nyGroups.size)
        assertEquals("Today", nyGroups[0].label)
        assertEquals(listOf("late.jpg", "before_midnight.jpg", "afternoon.jpg"), nyGroups[0].items.map { it.displayName })

        // In Kolkata at 2026-12-02 10:00 local, late + before_midnight are Today (Dec 2) and afternoon is Yesterday (Dec 1).
        val kolkataNow = epochMs(2026, 12, 2, 10, 0, zone = kolkata)
        val kolkataGroups = MediaGrouper.groupByDay(items, nowMs = kolkataNow, zoneId = kolkata)
        assertEquals(listOf("Today", "Yesterday"), kolkataGroups.map { it.label })
        assertEquals(listOf("late.jpg", "before_midnight.jpg"), kolkataGroups[0].items.map { it.displayName })
        assertEquals(listOf("afternoon.jpg"), kolkataGroups[1].items.map { it.displayName })
    }

    @Test
    fun ordersItemsWithinDayNewestFirst() {
        val now = epochMs(2026, 12, 1, 20, 0)
        val items = listOf(
            file("morning.jpg", takenMs = epochMs(2026, 12, 1, 8, 0)),
            file("evening.jpg", takenMs = epochMs(2026, 12, 1, 18, 0)),
            file("noon.jpg", takenMs = epochMs(2026, 12, 1, 12, 0)),
        )

        val groups = groupByDay(items, nowMs = now, zoneId = utc)
        assertEquals(1, groups.size)
        assertEquals(listOf("evening.jpg", "noon.jpg", "morning.jpg"), groups[0].items.map { it.displayName })
    }
}
