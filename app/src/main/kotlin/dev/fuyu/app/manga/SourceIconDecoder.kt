// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal data class IconFrame(val offset: Int, val length: Int, val width: Int, val height: Int)
internal data class IconPixels(val width: Int, val height: Int, val pixels: IntArray)

/** ICO files may contain PNGs or uncompressed Windows DIB images. */
internal fun iconFrames(bytes: ByteArray): List<IconFrame> {
    if (bytes.size < 6) return emptyList()
    val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun u16(offset: Int) = data.getShort(offset).toInt() and 0xffff
    if (u16(0) != 0 || u16(2) != 1) return emptyList()
    val count = u16(4)
    if (count !in 1..256 || 6 + count * 16 > bytes.size) return emptyList()
    return (0 until count).mapNotNull { i ->
        val entry = 6 + i * 16
        val width = (bytes[entry].toInt() and 0xff).let { if (it == 0) 256 else it }
        val height = (bytes[entry + 1].toInt() and 0xff).let { if (it == 0) 256 else it }
        val length = data.getInt(entry + 8)
        val offset = data.getInt(entry + 12)
        if (length <= 0 || offset < 6 + count * 16 || offset.toLong() + length > bytes.size) null
        else IconFrame(offset, length, width, height)
    }
}

internal fun decodeIconDib(bytes: ByteArray, frame: IconFrame): IconPixels? = runCatching {
    if (frame.offset < 0 || frame.length < 40 || frame.offset.toLong() + frame.length > bytes.size) return null
    val data = ByteBuffer.wrap(bytes, frame.offset, frame.length).slice().order(ByteOrder.LITTLE_ENDIAN)
    val header = data.getInt(0)
    val width = data.getInt(4)
    val doubledHeight = data.getInt(8)
    val bpp = data.getShort(14).toInt() and 0xffff
    val compression = data.getInt(16)
    if (header !in 40..frame.length || width !in 1..256 || doubledHeight !in -512..512 ||
        doubledHeight == 0 || doubledHeight % 2 != 0 || bpp !in setOf(1, 4, 8, 24, 32) || compression != 0) return null
    val height = abs(doubledHeight) / 2
    if (height !in 1..256 || width != frame.width || height != frame.height) return null
    val paletteSize = if (bpp <= 8) {
        val used = data.getInt(32)
        if (used == 0) 1 shl bpp else used.takeIf { it in 1..(1 shl bpp) } ?: return null
    } else 0
    val start = header + paletteSize * 4
    val stride = ((width * bpp + 31) / 32) * 4
    val maskStride = ((width + 31) / 32) * 4
    val maskStart = start + stride * height
    if (maskStart > frame.length) return null
    val hasMask = maskStart + maskStride * height <= frame.length
    val palette = IntArray(paletteSize) { i ->
        val p = header + i * 4
        if (p + 3 >= frame.length) return null
        0xff000000.toInt() or ((data.get(p + 2).toInt() and 255) shl 16) or
            ((data.get(p + 1).toInt() and 255) shl 8) or (data.get(p).toInt() and 255)
    }
    fun byteAt(i: Int) = data.get(i).toInt() and 255
    val pixels = IntArray(width * height)
    var hasAlpha = false
    for (y in 0 until height) {
        val row = if (doubledHeight > 0) height - 1 - y else y
        val line = start + row * stride
        for (x in 0 until width) {
            val color = when (bpp) {
                1 -> palette.getOrNull((byteAt(line + x / 8) shr (7 - x % 8)) and 1)
                4 -> palette.getOrNull((byteAt(line + x / 2) shr (if (x % 2 == 0) 4 else 0)) and 15)
                8 -> palette.getOrNull(byteAt(line + x))
                else -> {
                    val p = line + x * (bpp / 8)
                    val a = if (bpp == 32) byteAt(p + 3) else 255
                    if (bpp == 32 && a != 0) hasAlpha = true
                    (a shl 24) or (byteAt(p + 2) shl 16) or (byteAt(p + 1) shl 8) or byteAt(p)
                }
            } ?: return null
            pixels[y * width + x] = color
        }
    }
    for (y in 0 until height) for (x in 0 until width) {
        val i = y * width + x
        val row = if (doubledHeight > 0) height - 1 - y else y
        val transparent = hasMask && ((byteAt(maskStart + row * maskStride + x / 8) shr (7 - x % 8)) and 1) != 0
        if (transparent) pixels[i] = pixels[i] and 0x00ffffff
        else if (bpp == 32 && !hasAlpha) pixels[i] = pixels[i] or 0xff000000.toInt()
    }
    IconPixels(width, height, pixels)
}.getOrNull()

internal fun decodeSourceIcon(bytes: ByteArray): Bitmap? {
    if (bytes.isEmpty()) return null
    fun raster(offset: Int, length: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, offset, length, bounds)
        if (bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 192) inSampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, offset, length, options) ?: return null
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= 96) return bitmap
        val scale = 96f / largest
        val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
    val frames = iconFrames(bytes)
    if (frames.isEmpty()) return raster(0, bytes.size)
    for (frame in frames.sortedBy { abs(maxOf(it.width, it.height) - 64) }) {
        raster(frame.offset, frame.length)?.let { return it }
        val dib = decodeIconDib(bytes, frame) ?: continue
        return Bitmap.createBitmap(dib.pixels, dib.width, dib.height, Bitmap.Config.ARGB_8888)
    }
    return null
}
