// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SourceIconDecoderTest {
    private fun icon(): ByteArray {
        val bytes = ByteBuffer.allocate(22 + 64).order(ByteOrder.LITTLE_ENDIAN)
        bytes.putShort(0).putShort(1).putShort(1)
        bytes.put(2).put(2).put(0).put(0).putShort(1).putShort(32).putInt(64).putInt(22)
        bytes.putInt(40).putInt(2).putInt(4).putShort(1).putShort(32)
        bytes.putInt(0).putInt(16).putInt(0).putInt(0).putInt(0).putInt(0)
        // Bottom row, then top row. Zero alpha uses the ICO transparency mask.
        bytes.putInt(0x000000ff).putInt(0x00ffffff)
        bytes.putInt(0x00ff0000).putInt(0x0000ff00)
        bytes.put(0x80.toByte()).put(0).put(0).put(0)
        bytes.putInt(0)
        return bytes.array()
    }

    @Test fun decodesBottomUpIconAndTransparencyMask() {
        val bytes = icon()
        val frame = iconFrames(bytes).single()
        val decoded = decodeIconDib(bytes, frame)!!
        assertEquals(2, decoded.width)
        assertEquals(2, decoded.height)
        assertArrayEquals(intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt(), 0x000000ff, 0xffffffff.toInt()), decoded.pixels)
    }

    @Test fun rejectsTruncatedAndInvalidFrames() {
        val bytes = icon()
        assertTrue(iconFrames(bytes.copyOf(20)).isEmpty())
        assertNull(decodeIconDib(bytes, IconFrame(22, 39, 2, 2)))
        assertNull(decodeIconDib(bytes, IconFrame(22, 64, 256, 256)))
    }

    @Test fun preservesAlphaWhenPresent() {
        val bytes = icon()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(22 + 40 + 8, 0x80ff0000.toInt())
        val decoded = decodeIconDib(bytes, iconFrames(bytes).single())!!
        assertEquals(0x80ff0000.toInt(), decoded.pixels[0])
        assertEquals(0x0000ff00, decoded.pixels[1])
    }
}
