package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test

class MangaImageTilesTest {
    @Test fun webtoonImageFragmentsFillTheMeasuredFrameAcrossTallImageMatrix() {
        val dimensions = listOf(
            600 to 20_000,
            800 to 40_000,
            1080 to 100_000,
            1200 to 10_000,
            1440 to 65_535,
            240 to 12_000,
        )
        dimensions.forEach { (width, height) ->
            val ratio = width.toFloat() / height
            val frameRatio = mangaWebtoonFrameRatio(ratio)
            val frameWidthPx = width.toFloat()
            val frameHeightPx = frameWidthPx / frameRatio
            val imageWidthPx = mangaFittedImageWidth(frameWidthPx, frameHeightPx, ratio)
            assertTrue(
                "$width×$height image is ${frameWidthPx - imageWidthPx}px narrower than its frame",
                frameWidthPx - imageWidthPx <= 1f,
            )

            val plan = mangaTilePlan(width, height, continuous = true)
            assertEquals(height, plan.tiles.sumOf { it.height })
            assertEquals(0, plan.tiles.first().top)
            assertEquals(height, plan.tiles.last().bottom)
            assertTrue(plan.tiles.zipWithNext().all { (first, next) -> first.bottom == next.top })

            val oldFrameRatio = ratio.coerceIn(.035f, 8f)
            val oldFrameHeightPx = frameWidthPx / oldFrameRatio
            val oldImageWidthPx = mangaFittedImageWidth(frameWidthPx, oldFrameHeightPx, ratio)
            if (ratio < .035f) {
                assertTrue(
                    "The old lower clamp must be demonstrated as an image-width defect for $width×$height",
                    frameWidthPx - oldImageWidthPx > 1f,
                )
            } else assertTrue(
                "The old lower clamp must not affect wide pages $width×$height",
                frameWidthPx - oldImageWidthPx <= 1f,
            )
        }
    }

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
