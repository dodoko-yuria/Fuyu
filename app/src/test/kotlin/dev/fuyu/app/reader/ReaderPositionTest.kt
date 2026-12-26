package dev.fuyu.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.MangaChapter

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

    @Test fun chapterNavigationStaysInTheSelectedBranch() {
        fun chapter(id: Long, branch: String?) = MangaChapter(id, null, 0f, 0, "url", null, 0L, branch, source)
        val chapters = listOf(chapter(1, "A"), chapter(2, "B"), chapter(3, "A"), chapter(4, null))
        assertEquals(listOf(1L, 3L), chapters.inBranch(1).map { it.id })
        assertEquals(listOf(4L), chapters.inBranch(4).map { it.id })
        assertEquals(emptyList<MangaChapter>(), chapters.inBranch(99))
    }
}
