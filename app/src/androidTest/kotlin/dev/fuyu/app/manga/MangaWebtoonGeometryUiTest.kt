// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** Renders real region-decoded tiles and checks image pixels at both physical window edges. */
@RunWith(AndroidJUnit4::class)
class MangaWebtoonGeometryUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var failed by mutableStateOf(false)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun writeFixture(file: File, width: Int, height: Int, cropBorder: Boolean = false) {
        val borderX = (width / 100).coerceAtLeast(2)
        val borderY = (height / 100).coerceAtLeast(2)
        fun row(cropTopOrBottom: Boolean): ByteArray {
            val result = ByteArray(1 + width * 3)
            for (x in 0 until width) {
                val (red, green, blue) = when {
                    cropBorder && (cropTopOrBottom || x < borderX || x >= width - borderX) ->
                        Triple(255, 255, 255)
                    cropBorder -> Triple(40, 200, 80)
                    x < borderX -> Triple(240, 30, 30)
                    x >= width - borderX -> Triple(30, 80, 240)
                    else -> Triple(40, 200, 80)
                }
                val offset = 1 + x * 3
                result[offset] = red.toByte()
                result[offset + 1] = green.toByte()
                result[offset + 2] = blue.toByte()
            }
            return result
        }
        val normalRow = row(cropTopOrBottom = false)
        val cropEdgeRow = if (cropBorder) row(cropTopOrBottom = true) else normalRow
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { deflater ->
            repeat(height) { y ->
                // PNG filter: None; repeated rows keep the 100,000 px fixture compact on disk.
                deflater.write(if (cropBorder && (y < borderY || y >= height - borderY)) cropEdgeRow else normalRow)
            }
        }

        DataOutputStream(file.outputStream().buffered()).use { output ->
            output.write(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
            val header = ByteArrayOutputStream().use { bytes ->
                DataOutputStream(bytes).use {
                    it.writeInt(width); it.writeInt(height)
                    it.write(byteArrayOf(8, 2, 0, 0, 0)) // 8-bit RGB, no interlace
                }
                bytes.toByteArray()
            }
            writeChunk(output, "IHDR", header)
            writeChunk(output, "IDAT", compressed.toByteArray())
            writeChunk(output, "IEND", byteArrayOf())
        }
    }

    private fun writeChunk(output: DataOutputStream, type: String, data: ByteArray) {
        val name = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(name); update(data) }
        output.writeInt(data.size)
        output.write(name)
        output.write(data)
        output.writeInt(crc.value.toInt())
    }

    private fun edgesMatch(color: EdgeColor): Boolean {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        return try {
            val center = bitmap.height / 2
            (center - 2..center + 2).all { y ->
                val left = bitmap.getPixel(0, y)
                val right = bitmap.getPixel(bitmap.width - 1, y)
                when (color) {
                    EdgeColor.RED_BLUE ->
                        Color.red(left) > 180 && Color.green(left) < 100 &&
                            Color.blue(right) > 160 && Color.red(right) < 100
                    EdgeColor.GREEN ->
                        Color.green(left) > 130 && Color.green(right) > 130 &&
                            Color.red(left) < 120 && Color.red(right) < 120
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun saveScreenshot(file: File) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            file.parentFile?.mkdirs()
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private enum class EdgeColor { RED_BLUE, GREEN }

    @Test fun regionDecodedImagesAndFragmentsFillTheirWidthAcrossMatrixAndCrop() {
        val dimensions = listOf(
            600 to 20_000,
            800 to 40_000,
            1080 to 100_000,
            1200 to 10_000,
            1440 to 65_535,
            240 to 12_000,
        )
        val files = File(context.cacheDir, "webtoon-geometry-fixtures").apply { mkdirs() }
        val evidence = File(context.getExternalFilesDir(null), "webtoon-geometry")
        var currentPage by mutableStateOf<CachedMangaPage?>(null)
        var frameRatio by mutableFloatStateOf(0.7f)
        var crop by mutableStateOf(false)
        val scroll = ScrollState(0)
        var moveScrollTo: ((Int) -> Unit)? = null

        compose.setContent {
            val scope = rememberCoroutineScope()
            SideEffect { moveScrollTo = { target -> scope.launch { scroll.scrollTo(target) } } }
            val page = currentPage
            Column(Modifier.fillMaxSize().background(ComposeColor.Black).verticalScroll(scroll)) {
                if (page != null) {
                    Box(
                        Modifier.fillMaxWidth()
                            .aspectRatio(mangaWebtoonFrameRatio(frameRatio))
                            .background(ComposeColor.Black),
                    ) {
                        MangaTiledImage(
                            page = page,
                            continuous = true,
                            crop = crop,
                            modifier = Modifier.fillMaxSize(),
                            description = "webtoon geometry fixture",
                            onRatio = { frameRatio = it },
                            onFailure = { failed = true },
                        )
                    }
                }
            }
        }

        dimensions.forEach { (width, height) ->
            val file = File(files, "$width-$height.png")
            writeFixture(file, width, height)
            assertBlueSourceEdge(file, width, height)
            compose.runOnIdle { moveScrollTo?.invoke(0) }
            compose.waitUntil(5_000) { scroll.value == 0 }
            compose.runOnIdle {
                failed = false
                crop = false
                currentPage = CachedMangaPage(file, width, height)
                frameRatio = width.toFloat() / height
            }
            waitForEdges(EdgeColor.RED_BLUE)
            saveScreenshot(File(evidence, "${width}x$height-top.png"))

            val rootBounds = compose.onRoot().getUnclippedBoundsInRoot()
            val density = compose.activity.resources.displayMetrics.density
            val rootWidthPx = rootBounds.width.value * density
            val rootHeightPx = rootBounds.height.value * density
            val plan = mangaTilePlan(width, height, continuous = true)
            plan.tiles.dropLast(1).forEach { tile ->
                val seamPx = tile.bottom.toFloat() * rootWidthPx / width
                val target = (seamPx - rootHeightPx / 2f).toInt().coerceIn(0, scroll.maxValue)
                compose.runOnIdle { moveScrollTo?.invoke(target) }
                compose.waitUntil(5_000) { scroll.value == target }
                waitForEdges(EdgeColor.RED_BLUE)
            }
            compose.runOnIdle { moveScrollTo?.invoke(scroll.maxValue) }
            compose.waitUntil(5_000) { scroll.value == scroll.maxValue }
            waitForEdges(EdgeColor.RED_BLUE)
            saveScreenshot(File(evidence, "${width}x$height-bottom.png"))
        }

        val cropWidth = 240
        val cropHeight = 12_000
        val cropFile = File(files, "$cropWidth-$cropHeight-crop.png")
        writeFixture(cropFile, cropWidth, cropHeight, cropBorder = true)
        val cropBounds = requireNotNull(tileBounds(CachedMangaPage(cropFile, cropWidth, cropHeight), crop = true))
        assertTrue("The crop fixture must trim its white borders",
            cropBounds.left > 0 && cropBounds.top > 0 &&
                cropBounds.right < cropWidth && cropBounds.bottom < cropHeight)
        val cropRatio = cropBounds.width().toFloat() / cropBounds.height()
        compose.runOnIdle { moveScrollTo?.invoke(0) }
        compose.waitUntil(5_000) { scroll.value == 0 }
        compose.runOnIdle {
            failed = false
            crop = true
            currentPage = CachedMangaPage(cropFile, cropWidth, cropHeight)
            frameRatio = cropWidth.toFloat() / cropHeight
        }
        compose.waitUntil(5_000) { frameRatio == cropRatio }
        waitForEdges(EdgeColor.GREEN)
        saveScreenshot(File(evidence, "crop-trimmed-image-edges.png"))
        assertTrue("The crop fixture must retain the full measured image width", edgesMatch(EdgeColor.GREEN))
    }

    @Suppress("DEPRECATION")
    private fun assertBlueSourceEdge(file: File, width: Int, height: Int) {
        val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false)
        try {
            val bitmap = decoder.decodeRegion(
                Rect(width - 16, height / 2 - 2, width, height / 2 + 3),
                BitmapFactory.Options(),
            ) ?: error("Could not decode fixture edge")
            try {
                val color = bitmap.getPixel(bitmap.width - 1, bitmap.height / 2)
                assertTrue(
                    "Fixture source's right edge is not blue: " +
                        "(${Color.red(color)},${Color.green(color)},${Color.blue(color)})",
                    Color.blue(color) > 160 && Color.red(color) < 100,
                )
            } finally {
                bitmap.recycle()
            }
        } finally {
            decoder.recycle()
        }
    }

    private fun waitForEdges(expected: EdgeColor) {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!failed && edgesMatch(expected)) return
            SystemClock.sleep(120)
        }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val bitmapSize = "${bitmap.width}x${bitmap.height}"
        val pixels = try {
            val center = bitmap.height / 2
            (center - 2..center + 2).joinToString { y ->
                val left = bitmap.getPixel(0, y)
                val right = bitmap.getPixel(bitmap.width - 1, y)
                "(${Color.red(left)},${Color.green(left)},${Color.blue(left)})/" +
                    "(${Color.red(right)},${Color.green(right)},${Color.blue(right)})"
            }
        } finally {
            bitmap.recycle()
        }
        val strip = compose.onRoot().captureToImage().asAndroidBitmap()
        val rightStrip = try {
            val center = strip.height / 2
            (maxOf(0, strip.width - 16) until strip.width).joinToString { x ->
                val color = strip.getPixel(x, center)
                "$x:${Color.red(color)},${Color.green(color)},${Color.blue(color)}"
            }
        } finally {
            strip.recycle()
        }
        val bluePixels = compose.onRoot().captureToImage().asAndroidBitmap().let { image ->
            try {
                val center = image.height / 2
                (0 until image.width).filter { x ->
                    val color = image.getPixel(x, center)
                    Color.blue(color) > 160 && Color.red(color) < 100
                }
            } finally {
                image.recycle()
            }
        }
        assertTrue("Rendered tile pixels did not reach both screen edges: $expected; " +
            "failed=$failed, bitmap=$bitmapSize, edge RGB pairs=$pixels, right strip=$rightStrip, " +
            "blue pixels on center row=$bluePixels", false)
    }
}
