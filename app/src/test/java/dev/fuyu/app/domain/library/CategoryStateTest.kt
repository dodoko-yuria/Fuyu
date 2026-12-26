package dev.fuyu.app.domain.library

import dev.fuyu.app.domain.manga.MangaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryStateTest {

    @Test
    fun deletingActiveCategoryChoosesAnExistingCategoryAndKeepsOtherMemberships() {
        val first = MangaCategory(CategoryId("first"), "First", 0)
        val second = MangaCategory(CategoryId("second"), "Second", 1)
        val manga = MangaId("manga-from-library")
        val original = CategoryState(
            categories = listOf(first, second),
            memberships = mapOf(manga to setOf(first.id, second.id)),
        )

        val deleted = original.deleteCategory(first.id)

        assertEquals(listOf(second.copy(position = 0)), deleted.categories)
        assertEquals(setOf(second.id), deleted.memberships[manga])
        assertEquals(second.id, CategoryRules.resolveActiveCategory(first.id, deleted.categories))
    }

    @Test
    fun deletingLastCategoryFallsBackToAllAndDoesNotInventMemberships() {
        val only = MangaCategory(CategoryId("only"), "Only", 0)
        val deleted = CategoryState(categories = listOf(only)).deleteCategory(only.id)

        assertNull(CategoryRules.resolveActiveCategory(only.id, deleted.categories))
        assertEquals(emptyMap<MangaId, Set<CategoryId>>(), deleted.memberships)
    }

    @Test
    fun trimsNamesAndRejectsWhitespaceOnlyNames() {
        assertEquals("Favorites", CategoryRules.normalizedName("  Favorites  "))
        assertNull(CategoryRules.normalizedName(" \n\t "))
    }

    @Test
    fun movingCategoryReassignsContiguousPositions() {
        val state = CategoryState(
            categories = listOf(
                MangaCategory(CategoryId("one"), "One", 0),
                MangaCategory(CategoryId("two"), "Two", 1),
                MangaCategory(CategoryId("three"), "Three", 2),
            ),
        )

        val moved = state.moveCategory(CategoryId("three"), -2)

        assertEquals(listOf("three", "one", "two"), moved.categories.map { it.id.value })
        assertEquals(listOf(0, 1, 2), moved.categories.map(MangaCategory::position))
    }
}
