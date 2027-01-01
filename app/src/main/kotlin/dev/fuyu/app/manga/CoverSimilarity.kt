// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.Bitmap
import android.graphics.Color

/** Difference hash of adjacent luminance values in a 9 by 8 image. */
internal fun coverHash(bitmap: Bitmap): Long {
    val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
    try {
        fun light(x: Int, y: Int): Int {
            val c = small.getPixel(x, y)
            return 299 * Color.red(c) + 587 * Color.green(c) + 114 * Color.blue(c)
        }
        var result = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            result = (result shl 1) or if (light(x, y) > light(x + 1, y)) 1L else 0L
        }
        return result
    } finally { if (small !== bitmap) small.recycle() }
}

internal fun similarCovers(a: Long, b: Long): Boolean = java.lang.Long.bitCount(a xor b) <= 5
