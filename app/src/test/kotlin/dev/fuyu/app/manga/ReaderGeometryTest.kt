// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.reader.erase.PageMask
import dev.fuyu.app.reader.erase.SourceRegion
import org.junit.Assert.*
import org.junit.Test

class ReaderGeometryTest {
    @Test fun selectsCenterOrMostVisibleAndRejectsOffscreenPages() {
        val pages = listOf(VisibleReaderPage(0, -80, 120), VisibleReaderPage(1, 45, 80))
        assertEquals(1, centerReaderPage(pages, 0, 100)?.index)
        assertEquals(0, centerReaderPage(pages, 0, 80)?.index)
        assertNull(centerReaderPage(pages, 200, 300))
        assertEquals(1, centerReaderPage(listOf(VisibleReaderPage(0, 0, 40), VisibleReaderPage(1, 55, 45)), 0, 100)?.index)
    }

    @Test fun selectionsMapThroughCropMasksAndLetterboxing() {
        val mask = PageMask(1000, 2000, listOf(SourceRegion(0, 500, 1000, 600)), emptyList())
        val geometry = ReaderPageCoordinates(mask, 100, 1900, 50, 950)
        assertEquals(SourceRegion(50, 100, 950, 1900), geometry.sourceWindow(0f, 0f, 1f, 1f))
        val middle = geometry.sourceWindow(.25f, .25f, .75f, .75f)!!
        assertEquals(275, middle.left)
        assertEquals(725, middle.right)
        assertTrue(middle.top > 500 && middle.bottom < 1900)
        assertNull(geometry.sourceWindow(Float.NaN, 0f, 1f, 1f))
        assertNull(geometry.sourceWindow(.7f, 0f, .2f, 1f))
        val preview = erasePreview(SourceRegion(100, 200, 500, 1000), 400f, 400f)!!
        assertEquals(100, preview.left.toInt())
        assertEquals(100 to 200, preview.point(100f, 0f))
        assertEquals(500 to 1000, preview.point(300f, 400f))
        assertEquals(SourceRegion(233, 467, 366, 733), initialEraseRegion(SourceRegion(100, 200, 500, 1000)))
    }
}
