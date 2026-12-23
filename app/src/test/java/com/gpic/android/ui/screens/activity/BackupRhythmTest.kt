package com.gpic.android.ui.screens.activity

import com.gpic.android.data.cache.RunHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class BackupRhythmTest {

    private fun runAt(
        id: String,
        date: LocalDate,
        uploaded: Int,
        alreadyThere: Int = 0,
        totalBytes: Long = 1024L,
    ): RunHistoryEntry {
        val ts = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        return RunHistoryEntry(
            id = id,
            timestampMs = ts,
            sourceLabel = "Library",
            targetEmails = listOf("user@example.com"),
            totalFiles = uploaded + alreadyThere,
            totalBytes = totalBytes,
            uploaded = uploaded,
            alreadyThere = alreadyThere,
            skipped = 0,
            rejected = 0,
            failed = 0,
            cancelled = 0,
            deleted = 0,
            wasCancelled = false,
            durationMs = 1000L,
        )
    }

    @Test
    fun bucketsSevenDaysAndSelectsMostRecentActiveDay() {
        val today = LocalDate.of(2026, 12, 23)
        val nowMs = today.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val twoDaysAgo = today.minusDays(2)
        val fiveDaysAgo = today.minusDays(5)
        val tooOld = today.minusDays(10)

        val entries = listOf(
            runAt("r1", twoDaysAgo, uploaded = 30, alreadyThere = 10, totalBytes = 4000L),
            runAt("r2", twoDaysAgo, uploaded = 10, alreadyThere = 0, totalBytes = 1000L),
            runAt("r3", fiveDaysAgo, uploaded = 25, alreadyThere = 0, totalBytes = 2500L),
            runAt("old", tooOld, uploaded = 99, totalBytes = 9999L),
        )

        val window = buildBackupRhythmWindow(
            entries = entries,
            nowMs = nowMs,
            zoneId = ZoneOffset.UTC,
            locale = Locale.US,
        )

        assertEquals(7, window.days.size)
        assertEquals(today.minusDays(6), window.days.first().date)
        assertEquals(today, window.days.last().date)
        assertEquals(75, window.totalBackedUp)
        assertEquals(7500L, window.totalBytes)
        // Most recent active day is twoDaysAgo -> index 4
        assertEquals(4, window.defaultSelectedIndex)

        val peakDay = window.days[4]
        assertEquals(50, peakDay.backedUpCount)
        assertEquals(2, peakDay.runCount)
        assertEquals(setOf("r1", "r2"), peakDay.runIds)
        assertEquals(1f, peakDay.heightFraction, 0.001f)
        assertEquals(67, peakDay.sharePercent)

        val earlierDay = window.days[1]
        assertEquals(25, earlierDay.backedUpCount)
        assertEquals(0.5f, earlierDay.heightFraction, 0.001f)
        assertEquals(33, earlierDay.sharePercent)
        assertTrue(window.days.last().runIds.isEmpty())
    }

    @Test
    fun emptyHistoryDefaultsToTodayWithZeroHeights() {
        val today = LocalDate.of(2026, 12, 23)
        val nowMs = today.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val window = buildBackupRhythmWindow(
            entries = emptyList(),
            nowMs = nowMs,
            zoneId = ZoneOffset.UTC,
            locale = Locale.US,
        )
        assertEquals(7, window.days.size)
        assertEquals(6, window.defaultSelectedIndex)
        assertEquals(0, window.totalBackedUp)
        assertTrue(window.days.all { it.heightFraction == 0f && it.runCount == 0 })
    }
}
