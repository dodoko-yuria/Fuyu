// SPDX-License-Identifier: GPL-3.0-only
// Reader mode detection and reading pace adapted from Kotatsu-Redo reader use cases.
package dev.fuyu.app.manga

import kotlin.math.roundToInt

internal enum class ReaderFit { FIT, WIDTH }

internal data class ReaderDisplay(
    val gap: Int = 0, val fit: ReaderFit = ReaderFit.FIT, val maxZoom: Float = 4f,
    val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f, val inverted: Boolean = false, val economy: Boolean = false,
)

internal fun detectReaderMode(width: Int, heights: List<Int>): MangaReaderMode? {
    if (width <= 0 || heights.isEmpty() || heights.any { it <= 0 }) return null
    val tall = heights.count { it.toDouble() / width >= 1.8 }
    return if (tall * 2 >= heights.size && tall > 0) MangaReaderMode.WEBTOON else null
}

/** One-based chapter position is based on the selected branch and translation. */
internal fun readerProgress(chapterIndex: Int, chapterCount: Int, page: Int, pages: Int,
    fraction: Float? = null, atEnd: Boolean = false): Pair<Pair<Int, Int>?, Int?> {
    val chapter = if (chapterCount > 0 && chapterIndex in 0 until chapterCount) (chapterIndex + 1) to chapterCount else null
    val percent = if (pages <= 0 || page !in 0 until pages) null else when {
        atEnd -> 100
        fraction != null -> ((page + fraction.coerceIn(0f, 1f)) * 100f / pages).toInt().coerceIn(0, 100)
        pages == 1 -> 100
        else -> (page * 100f / (pages - 1)).toInt().coerceIn(0, 100)
    }
    return chapter to percent
}

internal fun zoomAnchorOffset(size: Int, actual: Float, offset: Int, center: Float, pan: Float): Int {
    if (size <= 0 || !actual.isFinite() || actual <= 0) return 0
    val fraction = ((center - offset) / size).coerceIn(0f, 1f)
    return (size * actual * fraction - center - pan).roundToInt()
}

/** RGBA transform. Inversion is applied after the other image adjustments. */
internal fun readerColorMatrix(display: ReaderDisplay): FloatArray {
    val s = display.saturation
    val c = display.contrast
    val b = 128f * (1f - c) + 255f * display.brightness
    val r = .213f * (1f - s)
    val g = .715f * (1f - s)
    val blue = .072f * (1f - s)
    val matrix = floatArrayOf(
        (r + s)*c, g*c, blue*c, 0f, b, r*c, (g+s)*c, blue*c, 0f, b,
        r*c, g*c, (blue+s)*c, 0f, b, 0f, 0f, 0f, 1f, 0f,
    )
    if (display.inverted) for (row in 0..2) {
        for (column in 0..3) matrix[row * 5 + column] *= -1f
        matrix[row * 5 + 4] = 255f - matrix[row * 5 + 4]
    }
    return matrix
}

internal fun volumeNavigationStep(step: Int, inverted: Boolean): Int = if (inverted) -step else step

/** An offset belongs to one source page, even when chapters are prepended to the reader. */
internal fun pageOffsetFor(anchor: Pair<String, Float>?, pageKey: String?): Float =
    anchor?.takeIf { it.first == pageKey }?.second?.coerceIn(0f, 1f) ?: 0f
