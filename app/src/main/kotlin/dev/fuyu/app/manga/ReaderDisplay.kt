// SPDX-License-Identifier: GPL-3.0-only
// Reader mode detection and reading pace adapted from Kotatsu-Redo reader use cases.
package dev.fuyu.app.manga

import kotlin.math.roundToInt

internal enum class ReaderFit { FIT, WIDTH }

internal data class ReaderDisplay(
    val gap: Int = 0, val fit: ReaderFit = ReaderFit.FIT, val maxZoom: Float = 4f,
    val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f,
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
