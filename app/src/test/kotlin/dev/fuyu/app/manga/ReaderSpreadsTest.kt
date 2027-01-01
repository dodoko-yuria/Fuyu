// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test

class ReaderSpreadsTest {
    @Test fun coverWideAndLastKeepOriginalIndices() {
        assertEquals(emptyList<List<Int>>(), readerSpreads(0))
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4), listOf(5)), readerSpreads(6))
        val spreads = readerSpreads(7, setOf(2, 5))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2), listOf(3, 4), listOf(5), listOf(6)), spreads)
        assertEquals(3, spreadIndex(spreads, 4))
        assertEquals(5, spreadStep(spreads, 4, 1))
        assertNull(spreadStep(spreads, 0, -1))
        assertNull(spreadStep(spreads, 6, 1))
    }

    @Test fun tapGridKeepsAllNineZonesAndClampsEdges() {
        for (row in 0..2) for (column in 0..2) {
            assertEquals(row * 3 + column, tapZone((column + .5f) / 3, (row + .5f) / 3))
        }
        assertEquals(0, tapZone(-1f, -1f))
        assertEquals(8, tapZone(1f, 1f))
        assertEquals(ReaderTap.MENU, defaultTapZones()[4])
    }

    @Test fun refreshCountsActualChanges() {
        assertFalse(einkRefreshDue(0, 1))
        assertFalse(einkRefreshDue(2, 3))
        assertTrue(einkRefreshDue(3, 3))
        assertFalse(einkRefreshDue(3, 0))
    }
}
