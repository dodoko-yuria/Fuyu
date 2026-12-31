// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.ThemePalette
import dev.fuyu.app.reader.erase.PageMask
import dev.fuyu.app.reader.erase.SourceRegion
import dev.fuyu.app.ui.SnowClock
import dev.fuyu.app.ui.SnowField
import dev.fuyu.app.ui.WinterBlock
import dev.fuyu.app.ui.WinterVisibility
import dev.fuyu.app.ui.winterVisibility
import org.junit.Assert.*
import org.junit.Test

class Winter2027Test {
    @Test fun palettesRestoreLegacyAndStableIds() {
        assertEquals(ThemePalette.DYNAMIC, ThemePalette.restore(null, true))
        assertEquals(ThemePalette.CUSTOM, ThemePalette.restore(null, false))
        assertEquals(ThemePalette.CUSTOM, ThemePalette.restore("future", false))
        ThemePalette.entries.forEach { palette ->
            assertEquals(palette, ThemePalette.restore(palette.id, false))
            assertEquals(palette, ThemePalette.restore(ThemePalette.restore(palette.id, true).id, false))
        }
        assertEquals(listOf(ThemePalette.TOTORO, ThemePalette.DYNAMIC, ThemePalette.EXPRESSIVE,
            ThemePalette.MIKU, ThemePalette.FROST_NIGHT, ThemePalette.CHRISTMAS, ThemePalette.AURORA), ThemePalette.cards)
    }

    @Test fun winterTitleSurvivesHistoryMenuAndRespectsOtherBlocks() {
        ThemePalette.entries.forEach { palette ->
            val visible = WinterVisibility(palette.winter, palette.winter)
            val blocks = mutableListOf<WinterBlock>()
            assertEquals(visible, winterVisibility(palette, false, blocks, false))
            blocks.add(WinterBlock.SNOW_ONLY)
            assertEquals(WinterVisibility(palette.winter, false), winterVisibility(palette, false, blocks, false))
            blocks.add(WinterBlock.ALL)
            assertEquals(WinterVisibility(false, false), winterVisibility(palette, false, blocks, false))
            blocks.remove(WinterBlock.ALL)
            assertEquals(WinterVisibility(palette.winter, false), winterVisibility(palette, false, blocks, false))
            blocks.add(WinterBlock.ALL)
            blocks.remove(WinterBlock.SNOW_ONLY)
            assertEquals(WinterVisibility(false, false), winterVisibility(palette, false, blocks, false))
            blocks.remove(WinterBlock.ALL)
            assertEquals(visible, winterVisibility(palette, false, blocks, false))
            assertEquals(WinterVisibility(false, false), winterVisibility(palette, true, emptyList(), false))
            assertEquals(WinterVisibility(false, false), winterVisibility(palette, false, emptyList(), true))
        }
    }

    @Test fun snowRestartsWithoutTimeJumpsAndWrapsIndividually() {
        val clock = SnowClock()
        assertEquals(0f, clock.step(1_000_000_000), 0f)
        assertEquals(.02f, clock.step(1_020_000_000), .00001f)
        assertEquals(.05f, clock.step(9_000_000_000), .00001f)
        assertEquals(0f, SnowClock().step(20_000_000_000), 0f)
        val field = SnowField(400f, 800f)
        val first = field.particles.first()
        first.y = 900f
        val secondY = field.particles[1].y
        field.advance(.02f)
        assertEquals(-first.radius, first.y, 0f)
        assertTrue(field.particles[1].y >= secondY || field.particles[1].y < 0f)
        assertTrue(field.particles.size in 40..65)
    }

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
