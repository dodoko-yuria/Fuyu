// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.reader.erase.PageMask

/** Saved positions use the original page even when the displayed page is cropped or masked. */
internal data class ReaderPageCoordinates(val mask: PageMask, val top: Int, val bottom: Int) {
    private val sourceHeight get() = mask.sourceHeight.coerceAtLeast(1)
    private val visibleTop get() = mask.toVisible(top)
    private val visibleBottom get() = mask.toVisible(bottom)
    fun sourceFraction(displayFraction: Float): Float {
        val span = visibleBottom - visibleTop
        val row = if (span > 0) mask.toSource(visibleTop + (span * displayFraction.coerceIn(0f, 1f)).toInt())
            .coerceIn(top, bottom) else top
        return (row.toFloat() / sourceHeight).coerceIn(0f, 1f)
    }
    fun displayFraction(sourceFraction: Float): Float {
        val span = visibleBottom - visibleTop
        if (span <= 0) return 0f
        val row = (sourceHeight * sourceFraction.coerceIn(0f, 1f)).toInt().coerceIn(top, bottom)
        return ((mask.toVisible(row) - visibleTop).toFloat() / span).coerceIn(0f, 1f)
    }
}
