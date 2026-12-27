// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource

class ReaderBehaviorTest {
    @Test fun doubleTapWindowRespectsSystemMinimumAndLocalMaximum() {
        assertEquals(200L, readerDoubleTapTimeout(300))
        assertEquals(150L, readerDoubleTapTimeout(150))
        assertFalse(isReaderSecondTap(1000, 1039, 40, 200))
        assertTrue(isReaderSecondTap(1000, 1040, 40, 200))
        assertTrue(isReaderSecondTap(1000, 1199, 40, 200))
        assertFalse(isReaderSecondTap(1000, 1200, 40, 200))
    }

    @Test fun neighboursMatchChapterSequenceAcrossBranchesAndTranslations() {
        val source = object : MangaSource { override val name = "reader-test" }
        val chapters = (0 until 10_000).map { i ->
            MangaChapter(i.toLong(), null, i.toFloat(), 0, "/$i",
                if (i % 3 == 0) " A " else if (i % 7 == 0) null else "B",
                0, if (i % 5 == 0) " side " else "main", source)
        }
        for (index in listOf(0, 1, 2, 3, 5, 37, 5001, 9998, 9999)) {
            val current = chapters[index]
            val sequence = chapterSequence(chapters, current)
            val position = sequence.indexOfFirst { it.id == current.id }
            val neighbors = chapterNeighbors(chapters, current)
            assertEquals(sequence.getOrNull(position - 1), neighbors.previous)
            assertEquals(sequence.getOrNull(position + 1), neighbors.next)
        }
        val missing = MangaChapter(-1, null, 0f, 0, "/missing", "B", 0, "main", source)
        assertEquals(ChapterNeighbors(null, null), chapterNeighbors(chapters, missing))
    }
}
