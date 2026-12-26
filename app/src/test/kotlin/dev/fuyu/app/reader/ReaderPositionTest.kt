package dev.fuyu.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaSource

class ReaderPositionTest {
    private val source = object : MangaSource { override val name = "test" }
    private fun page(chapter: Long, index: Int) = ReaderPage(
        id = chapter * 100 + index, url = "page", preview = null,
        chapterId = chapter, index = index, source = source,
    )

    @Test fun findsExactAndNearestPageInEitherOrder() {
        val pages = listOf(page(1, 4), page(1, 2), page(1, 0), page(2, 0))
        assertEquals(1, pages.indexOfPosition(1, 2))
        assertEquals(0, pages.indexOfPosition(1, 3))
        assertEquals(0, pages.indexOfPosition(1, 9))
        assertNull(pages.indexOfPosition(3, 0))
    }

    @Test fun chaptersKeepIndependentRanges() {
        val pages = ChapterPages()
        pages.addLast(2, listOf(page(2, 0), page(2, 1)))
        pages.addFirst(1, listOf(page(1, 0)))
        assertEquals(1, pages.size(1))
        assertEquals(2, pages.size(2))
        pages.removeFirst()
        assertEquals(2, pages.size(2))
        pages.removeLast()
        assertEquals(0, pages.size)
    }
}
