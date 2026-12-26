package dev.fuyu.app.domain.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MangaModelsTest {

    @Test
    fun sameTitleFromDifferentSourcesHasDifferentIdentity() {
        val first = Manga(
            id = MangaId("internal-one"),
            sourceId = SourceId("source-one"),
            sourceKey = "same-source-key",
            title = "Winter Story",
        )
        val second = Manga(
            id = MangaId("internal-two"),
            sourceId = SourceId("source-two"),
            sourceKey = "same-source-key",
            title = "Winter Story",
        )

        assertNotEquals(first.identity, second.identity)
    }

    @Test
    fun sameChapterLabelInDifferentBranchesHasDifferentIdentity() {
        val mangaId = MangaId("manga")
        val first = Chapter(
            id = ChapterId("group-a-chapter-10"),
            mangaId = mangaId,
            sourceKey = "chapter-10",
            branchId = "group-a",
            label = "10",
            numberLabel = "10",
        )
        val second = Chapter(
            id = ChapterId("group-b-chapter-10"),
            mangaId = mangaId,
            sourceKey = "chapter-10",
            branchId = "group-b",
            label = "10",
            numberLabel = "10",
        )

        assertNotEquals(first.identity, second.identity)
    }

    @Test
    fun naturalOrderUsesStableLexicalTieBreakForLeadingZeros() {
        assertEquals(
            listOf("1.jpg", "02.jpg", "2.jpg", "10.jpg"),
            listOf("10.jpg", "2.jpg", "1.jpg", "02.jpg").sortedWith(NaturalPageOrder),
        )
    }

    @Test
    fun naturalOrderComparesNestedPathSegmentsNumerically() {
        assertEquals(
            listOf("vol2/2.jpg", "vol2/10.jpg", "vol10/1.jpg"),
            listOf("vol10/1.jpg", "vol2/2.jpg", "vol2/10.jpg").sortedWith(NaturalPageOrder),
        )
    }

    @Test
    fun emptyPageSequenceHasNoCurrentOrNextPage() {
        val empty = PageSequence.ordered(emptyList())

        assertEquals(0, empty.size)
        assertEquals("0 / 0", empty.labelAt(0))
        assertNull(empty.pageAt(0))
        assertNull(empty.nextIndex(0))
    }

    @Test
    fun pageSequenceAssignsZeroBasedIndicesAfterOrdering() {
        val chapter = ChapterId("chapter")
        val pages = listOf(
            page("ten", chapter, "10.jpg", index = 99),
            page("one", chapter, "1.jpg", index = 42),
            page("two", chapter, "2.jpg", index = 17),
        )

        val sequence = PageSequence.ordered(pages)

        assertEquals(listOf("one", "two", "ten"), sequence.pages.map { it.id.value })
        assertEquals(listOf(0, 1, 2), sequence.pages.map(Page::index))
        assertEquals("2 / 3", sequence.labelAt(1))
        assertEquals(2, sequence.nextIndex(1))
        assertNull(sequence.nextIndex(2))
    }

    private fun page(id: String, chapterId: ChapterId, path: String, index: Int) = Page(
        id = PageId(id),
        chapterId = chapterId,
        stableKey = path,
        index = index,
        sortPath = path,
        location = PageLocation.LocalUri("content://example/$path"),
    )
}
