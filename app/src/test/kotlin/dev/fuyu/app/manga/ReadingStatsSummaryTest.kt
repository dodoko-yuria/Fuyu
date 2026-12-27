package dev.fuyu.app.manga

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ReadingStatsSummaryTest {
    private fun row(day: String, key: String = "a", ms: Long = 60_000, chapters: Int = 1) =
        ReadingStat(day, key, "Same title", ms, chapters)

    @Test fun emptyAndInvalidDates() {
        assertTrue(ReadingStatsSummary.days(emptyList()).isEmpty())
        assertTrue(ReadingStatsSummary.days(listOf(row("2024-02-30"))).isEmpty())
        assertEquals(0L, ReadingStatsSummary.minutesInLastDays(emptyMap(), LocalDate.of(2024, 1, 1), 7))
    }

    @Test fun localMidnightAndInclusiveBoundariesAcrossYear() {
        val today = LocalDate.of(2025, 1, 1)
        val rows = listOf(row("2025-01-01", ms = 30_000), row("2025-01-01", "b", 30_000),
            row("2024-12-26"), row("2024-12-25"), row("2024-12-03"), row("2024-12-02"), row("2025-01-02"))
        val days = ReadingStatsSummary.days(rows)
        assertEquals(1L, ReadingStatsSummary.minutesInLastDays(days, today, 1))
        assertEquals(2L, ReadingStatsSummary.minutesInLastDays(days, today, 7))
        assertEquals(4L, ReadingStatsSummary.minutesInLastDays(days, today, 30))
    }

    @Test fun leapFebruaryAndDistinctSources() {
        val rows = listOf(row("2024-02-28"), row("2024-02-29", "a", 30_000),
            row("2024-02-29", "b", 30_000))
        assertEquals(2L, ReadingStatsSummary.minutesInLastDays(ReadingStatsSummary.days(rows), LocalDate.of(2024, 3, 1), 3))
        val titles = ReadingStatsSummary.titles(rows)
        assertEquals(setOf("a", "b"), titles.map { it.key }.toSet())
        assertEquals(90_000L, titles.first { it.key == "a" }.millis)
    }

    @Test fun mergeCombinesDaysOnceAndNeverTouchesOtherTitles() {
        val rows = listOf(row("2024-02-29", "a", 25_000, 2), row("2024-02-29", "b", 35_000, 3),
            row("2024-03-01", "a", 10_000, 1), row("2024-03-01", "c"))
        assertNull(ReadingStatsSummary.merge(rows, "a", "a", "same"))
        assertNull(ReadingStatsSummary.merge(rows, "missing", "b", "same"))
        val merged = requireNotNull(ReadingStatsSummary.merge(rows, "a", "b", "Target"))
        assertEquals(rows.sumOf { it.millis }, merged.sumOf { it.millis })
        assertEquals(60_000L, merged.single { it.key == "b" && it.day == "2024-02-29" }.millis)
        assertEquals(5, merged.single { it.key == "b" && it.day == "2024-02-29" }.chapters)
        assertNull(ReadingStatsSummary.merge(merged, "a", "b", "Target"))
        assertEquals(listOf("c"), merged.filterNot { it.key == "b" }.map { it.key })
    }

    @Test fun repeatedReadingAndDeletionKeepOtherRecords() {
        val rows = listOf(row("2024-02-28", "a", 10_000, 1), row("2024-02-29", "a", 20_000, 0),
            row("2024-02-29", "b", 30_000, 1))
        val title = ReadingStatsSummary.titles(rows).first { it.key == "a" }
        assertEquals(30_000L, title.millis)
        assertEquals(1L, title.chapters)
        assertEquals(30_000L, rows.filterNot { it.key == "a" }.sumOf { it.millis })
    }

    @Test fun oldBucketsAndOverflowAreSafe() {
        val rows = listOf(row("2024-01-01", ms = Long.MAX_VALUE), row("2024-01-01", "b", 10))
        assertEquals(Long.MAX_VALUE, ReadingStatsSummary.days(rows).values.single())
        assertEquals(Long.MAX_VALUE, requireNotNull(ReadingStatsSummary.merge(rows, "a", "b", "B")).single().millis)
    }
}
