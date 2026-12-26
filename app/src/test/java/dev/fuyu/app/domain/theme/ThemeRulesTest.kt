package dev.fuyu.app.domain.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThemeRulesTest {

    @Test
    fun unknownThemeRestoresSystemMode() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("not-a-theme"))
    }

    @Test
    fun parsesRgbAndArgbAccentColors() {
        assertEquals(0xFF123456.toInt(), AccentColorRules.parseHex("#123456"))
        assertEquals(0x80123456.toInt(), AccentColorRules.parseHex("80123456"))
    }

    @Test
    fun rejectsMalformedAccentColors() {
        assertNull(AccentColorRules.parseHex("#12"))
        assertNull(AccentColorRules.parseHex("xyzxyz"))
    }
}
