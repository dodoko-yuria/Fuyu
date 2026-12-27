// SPDX-License-Identifier: GPL-3.0-only
// Derived from Kotatsu-Redo core/ui/image/TrimTransformation.kt; adapted 2026-12-27.
package dev.fuyu.app.manga

import android.graphics.Bitmap
import android.graphics.Color
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.abs

internal class MangaTrimTransformation : Transformation() {
    override val cacheKey: String = "fuyu-manga-trim-v1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val bounds = mangaTrimBounds(input)
        return if (bounds.left == 0 && bounds.top == 0 && bounds.right == input.width && bounds.bottom == input.height) input
        else Bitmap.createBitmap(input, bounds.left, bounds.top, bounds.width(), bounds.height())
    }
}

/** Find uniform borders on a bounded bitmap, preserving edges when the guard is reached. */
internal fun mangaTrimBounds(input: Bitmap): android.graphics.Rect {
        val w = input.width
        val h = input.height
        if (w < 10 || h < 10) return android.graphics.Rect(0, 0, w, h)
        fun similar(a: Int, b: Int): Boolean =
            abs(Color.red(a) - Color.red(b)) <= 20 &&
                abs(Color.green(a) - Color.green(b)) <= 20 &&
                abs(Color.blue(a) - Color.blue(b)) <= 20 &&
                abs(Color.alpha(a) - Color.alpha(b)) <= 20
        fun col(x: Int): Boolean {
            val c = input.getPixel(x, 0)
            return (1 until h).all { similar(c, input.getPixel(x, it)) }
        }
        fun row(y: Int): Boolean {
            val c = input.getPixel(0, y)
            return (1 until w).all { similar(c, input.getPixel(it, y)) }
        }
        var l = 0; var r = 0; var t = 0; var b = 0
        while (l < w / 5 && col(l)) l++
        while (r < w / 5 && col(w - 1 - r)) r++
        while (t < h / 5 && row(t)) t++
        while (b < h / 5 && row(h - 1 - b)) b++
        if (l == w / 5) l = 0
        if (r == w / 5) r = 0
        if (t == h / 5) t = 0
        if (b == h / 5) b = 0
        return android.graphics.Rect(l, t, w - r, h - b)
}
