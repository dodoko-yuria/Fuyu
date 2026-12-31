// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.reader.erase.PageMask
import dev.fuyu.app.reader.erase.SourceRegion
import kotlin.math.ceil
import kotlin.math.floor

/** Saved positions and selections use original pixels, including after cropping or masking. */
internal data class ReaderPageCoordinates(
    val mask: PageMask, val top: Int, val bottom: Int,
    val left: Int = 0, val right: Int = mask.sourceWidth,
) {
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

    /** Fractions are in the displayed, cropped and masked image. Reject invalid geometry. */
    fun sourceWindow(x0: Float, y0: Float, x1: Float, y1: Float): SourceRegion? {
        if (listOf(x0, y0, x1, y1).any { !it.isFinite() } ||
            left < 0 || right > mask.sourceWidth || left >= right ||
            top < 0 || bottom > mask.sourceHeight || top >= bottom) return null
        val a = x0.coerceIn(0f, 1f); val b = x1.coerceIn(0f, 1f)
        val c = y0.coerceIn(0f, 1f); val d = y1.coerceIn(0f, 1f)
        val span = visibleBottom - visibleTop
        if (a >= b || c >= d || span <= 0) return null
        val l = left + floor((right - left) * a).toInt()
        val r = (left + ceil((right - left) * b).toInt()).coerceAtMost(right)
        val t = mask.toSource(visibleTop + floor(span * c).toInt()).coerceIn(top, bottom - 1)
        val end = (visibleTop + ceil(span * d).toInt() - 1).coerceIn(visibleTop, visibleBottom - 1)
        val bot = (mask.toSource(end) + 1).coerceIn(t + 1, bottom)
        return if (l < r) SourceRegion(l, t, r, bot) else null
    }
}

internal data class VisibleReaderPage(val index: Int, val offset: Int, val size: Int)
internal fun centerReaderPage(pages: List<VisibleReaderPage>, start: Int, end: Int): VisibleReaderPage? {
    if (end <= start) return null
    val center = (start.toLong() + end) / 2
    fun visible(p: VisibleReaderPage): Long =
        (minOf(p.offset.toLong() + p.size, end.toLong()) - maxOf(p.offset.toLong(), start.toLong())).coerceAtLeast(0)
    return pages.filter { it.size > 0 && visible(it) > 0 }.let { candidates ->
        candidates.firstOrNull { center >= it.offset && center < it.offset.toLong() + it.size }
            ?: candidates.maxByOrNull(::visible)
    }
}

internal data class ReaderEraseViewport(val index: Int, val window: SourceRegion)
internal class ReaderEraseViewports {
    val pages = mutableMapOf<Int, () -> SourceRegion?>()
    var webtoon: (() -> ReaderEraseViewport?)? = null
    fun current(index: Int?, continuous: Boolean): ReaderEraseViewport? =
        if (continuous) webtoon?.invoke() else index?.let { i -> pages[i]?.invoke()?.let { ReaderEraseViewport(i, it) } }
}
