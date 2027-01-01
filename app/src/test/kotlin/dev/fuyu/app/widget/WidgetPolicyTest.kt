// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.widget

import dev.fuyu.app.manga.*
import org.junit.Assert.*
import org.junit.Test

class WidgetPolicyTest {
    @Test fun instancesUseIndependentCategories() {
        val a = ShelfEntry("source", 1, "/1", "", "One", null, null, emptySet(), true, 10)
        val b = a.copy(id = 2, title = "Two", lastRead = 20)
        val c = a.copy(id = 3, title = "Three", lastRead = 0, favorite = false)
        val categories = CategoryState(listOf(LibraryCategory(UNCATEGORIZED), LibraryCategory("a"), LibraryCategory("b")),
            mapOf(a.key to setOf("a"), b.key to setOf("b")))
        val shelf = listOf(a, b, c)
        assertEquals(listOf(a), widgetEntries(false, WidgetConfig("a", 5), shelf, categories))
        assertEquals(listOf(b), widgetEntries(false, WidgetConfig("b", 5), shelf, categories))
        assertEquals(listOf(b), widgetEntries(true, WidgetConfig(count = 1), shelf, categories))
        assertTrue(widgetEntries(false, WidgetConfig("deleted"), shelf, categories).isEmpty())
    }
}
