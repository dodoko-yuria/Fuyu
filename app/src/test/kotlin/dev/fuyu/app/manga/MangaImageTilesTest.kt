package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test

class MangaImageTilesTest {
    @Test fun longWebtoonKeepsOriginalWidth() {
        val plan = mangaTilePlan(1200, 10000, continuous = true)
        assertEquals(1, plan.sample)
        assertEquals(5, plan.tiles.size)
        assertEquals(0, plan.tiles.first().top)
        assertEquals(10000, plan.tiles.last().bottom)
        assertTrue(plan.tiles.zipWithNext().all { (a, b) -> a.bottom == b.top })
        assertTrue(plan.tiles.all { it.height <= 2048 })
    }

    @Test fun pagedImagesAndWideImagesStayBounded() {
        val plan = mangaTilePlan(5000, 50000, continuous = false)
        val width = (5000L + plan.sample - 1) / plan.sample
        val height = (50000L + plan.sample - 1) / plan.sample
        assertTrue(width <= 2048)
        assertTrue(width * height <= 16_000_000)
        assertEquals(50000, plan.tiles.last().bottom)
    }

    @Test(expected = IllegalArgumentException::class) fun invalidDimensions() { mangaTilePlan(0, 10, true) }
}
