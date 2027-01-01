// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemePaletteTest {
    @Test fun legacyAndCurrentSelections() {
        assertEquals(ThemePalette.DYNAMIC, ThemePalette.restore(null, true))
        assertEquals(ThemePalette.BLUE, ThemePalette.restore(null, false))
        assertEquals(ThemePalette.RED, ThemePalette.restore("custom", false, ThemePalette.RED.accent!!))
        assertEquals(ThemePalette.CUSTOM, ThemePalette.restore("custom", false, ThemePalette.RED.accent!!, legacy = false))
        assertEquals(ThemePalette.CUSTOM, ThemePalette.restore("custom", false, 0xFF123456.toInt()))
        for (old in listOf("totoro", "expressive", "miku", "frost_night", "christmas", "aurora")) {
            assertEquals(ThemePalette.DYNAMIC, ThemePalette.restore(old, false, sdk = 31))
            assertEquals(ThemePalette.GREEN, ThemePalette.restore(old, false, ThemePalette.GREEN.accent!!, 30))
        }
        ThemePalette.entries.forEach {
            assertEquals(it, ThemePalette.restore(it.id, false, legacy = false))
        }
    }
}
