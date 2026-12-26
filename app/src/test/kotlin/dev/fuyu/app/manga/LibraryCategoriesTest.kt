// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test

class LibraryCategoriesTest {
    private fun entry(title: String, read: Long, added: Long, total: Int, vararg completed: Long) =
        ShelfEntry("source", title.hashCode().toLong(), "/$title", "/$title", title, null, null,
            emptySet(), true, read, added, total, completed.toSet())

    @Test
    fun uncategorizedContainsOnlyUnassignedManga() {
        val state = CategoryState(listOf(LibraryCategory(UNCATEGORIZED), LibraryCategory("one", "One")),
            mapOf("a" to setOf("one")))
        assertEquals(setOf("one"), state.membership("a"))
        assertEquals(setOf(UNCATEGORIZED), state.membership("b"))
        assertTrue(state.visible.any { it.id == UNCATEGORIZED })
    }

    @Test
    fun sortsByTitleProgressAndAddedDate() {
        val a = entry("Alpha", 2, 1, 4, 1)
        val b = entry("Beta", 5, 3, 2, 1, 2)
        val c = entry("Charlie", 3, 4, 0)
        val entries = listOf(a, b, c)
        assertEquals(listOf(b, c, a), sortLibrary(entries, LibrarySort.RECENT))
        assertEquals(listOf(a, b, c), sortLibrary(entries, LibrarySort.TITLE))
        assertEquals(listOf(b, a, c), sortLibrary(entries, LibrarySort.PROGRESS))
        assertEquals(listOf(c, b, a), sortLibrary(entries, LibrarySort.ADDED))
    }

    @Test
    fun filtersDoNotTreatUnknownChapterCountsAsFinished() {
        val partial = entry("Partial", 1, 1, 3, 1)
        val complete = entry("Complete", 2, 2, 2, 1, 2)
        val unknown = entry("Unknown", 3, 3, 0)
        val entries = listOf(partial, complete, unknown)
        assertEquals(listOf(partial), filterLibrary(entries, LibraryFilter.UNREAD))
        assertEquals(listOf(complete), filterLibrary(entries, LibraryFilter.FINISHED))
        assertEquals(listOf(partial, unknown), filterLibrary(entries, LibraryFilter.NOT_FINISHED))
    }
    @Test
    fun downloadFiltersUseMangaKeys() {
        val a = entry("Alpha", 1, 1, 2)
        val b = entry("Beta", 2, 2, 2)
        assertEquals(listOf(a), filterLibrary(listOf(a, b), LibraryFilter.DOWNLOADED, setOf(a.key)))
        assertEquals(listOf(b), filterLibrary(listOf(a, b), LibraryFilter.NOT_DOWNLOADED, setOf(a.key)))
    }

    @Test
    fun trackingRespectsCategorySettingsAndUncategorizedEntries() {
        val state = CategoryState(
            listOf(LibraryCategory(UNCATEGORIZED), LibraryCategory("one", "One", tracking = false),
                LibraryCategory("two", "Two")),
            mapOf("a" to setOf("one"), "b" to setOf("one", "two")),
        )
        assertFalse(state.shouldTrack("a"))
        assertTrue(state.shouldTrack("b"))
        assertTrue(state.shouldTrack("c"))
    }
}
