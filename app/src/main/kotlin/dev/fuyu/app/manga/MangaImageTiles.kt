// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

internal data class MangaTile(val top: Int, val bottom: Int) {
    val height get() = bottom - top
}
internal data class MangaTilePlan(val sample: Int, val tiles: List<MangaTile>)

/** Webtoon pages keep their measured ratio; only very wide images are bounded. */
internal fun mangaWebtoonFrameRatio(ratio: Float): Float {
    require(ratio.isFinite() && ratio > 0f)
    return ratio.coerceAtMost(8f)
}

/** Width of the image itself after fitting its real ratio inside the available frame. */
internal fun mangaFittedImageWidth(maxWidth: Float, maxHeight: Float, ratio: Float): Float {
    require(maxWidth >= 0f && maxHeight >= 0f && ratio.isFinite() && ratio > 0f)
    return minOf(maxWidth, maxHeight * ratio)
}

/** Keep each decoded texture within 2048 px. Paged mode also limits total bitmap memory. */
internal fun mangaTilePlan(width: Int, height: Int, continuous: Boolean): MangaTilePlan {
    require(width > 0 && height > 0)
    var sample = 1
    while ((width.toLong() + sample - 1) / sample > 2048 ||
        ((height.toLong() + sample - 1) / sample > 2048L * 256) ||
        (!continuous && ((width.toLong() + sample - 1) / sample) * ((height.toLong() + sample - 1) / sample) > 16_000_000L)) {
        sample *= 2
    }
    val step = (2048L * sample).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val tiles = buildList {
        var top = 0
        while (top < height) {
            val bottom = (top.toLong() + step).coerceAtMost(height.toLong()).toInt()
            add(MangaTile(top, bottom))
            top = bottom
        }
    }
    return MangaTilePlan(sample, tiles)
}

private val tileDecoders = Semaphore(2)

@Suppress("DEPRECATION")
private fun decodeTile(file: File, bounds: Rect, tile: MangaTile, sample: Int, economy: Boolean): ImageBitmap? {
    val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false) ?: return null
    return try {
        decoder.decodeRegion(Rect(bounds.left, bounds.top + tile.top, bounds.right, bounds.top + tile.bottom),
            BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = if (economy) android.graphics.Bitmap.Config.RGB_565 else android.graphics.Bitmap.Config.ARGB_8888 })
            ?.asImageBitmap()
    } finally { decoder.recycle() }
}

/** Determine a crop on a small preview, then map it back to the original image. */
internal fun tileBounds(page: CachedMangaPage, crop: Boolean): Rect? {
    val orientation = runCatching {
        android.media.ExifInterface(page.file.absolutePath).getAttributeInt(
            android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
    if (orientation != android.media.ExifInterface.ORIENTATION_NORMAL &&
        orientation != android.media.ExifInterface.ORIENTATION_UNDEFINED) return null
    if (!crop) return Rect(0, 0, page.width, page.height)
    var sample = 1
    while (page.width.toLong() / sample > 1024 || page.height.toLong() / sample > 4096) sample *= 2
    val preview = BitmapFactory.decodeFile(page.file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    return try {
        val trim = mangaTrimBounds(preview)
        Rect((trim.left.toLong() * page.width / preview.width).toInt(),
            (trim.top.toLong() * page.height / preview.height).toInt(),
            (trim.right.toLong() * page.width / preview.width).toInt(),
            (trim.bottom.toLong() * page.height / preview.height).toInt())
    } finally { preview.recycle() }
}

/** Decode visible regions only in Webtoon mode. Unsupported formats fall back to Coil. */
@Composable
internal fun MangaTiledImage(page: CachedMangaPage, continuous: Boolean, crop: Boolean, modifier: Modifier, description: String,
    onRatio: (Float) -> Unit, onFailure: () -> Unit, colorFilter: androidx.compose.ui.graphics.ColorFilter? = null, economy: Boolean = false) {
    val fail by rememberUpdatedState(onFailure)
    val ratioChanged by rememberUpdatedState(onRatio)
    val bounds by produceState<Rect?>(null, page.file, crop) {
        try {
            value = withContext(Dispatchers.IO) { tileBounds(page, crop) }
            val rect = value
            if (rect == null || rect.isEmpty) fail()
            else if (continuous) ratioChanged(rect.width().toFloat() / rect.height())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { fail() }
    }
    val area = bounds ?: return
    val plan = remember(area, continuous) { mangaTilePlan(area.width(), area.height(), continuous) }
    BoxWithConstraints(modifier.semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        val ratio = area.width().toFloat() / area.height()
        val width = mangaFittedImageWidth(maxWidth.value, maxHeight.value, ratio).dp
        val height = width / ratio
        Column(Modifier.width(width).height(height)) {
            plan.tiles.forEach { tile ->
                key(tile.top) {
                    var visible by remember(page.file, tile) { mutableStateOf(!continuous) }
                    var bitmap by remember(page.file, tile, plan.sample, economy) { mutableStateOf<ImageBitmap?>(null) }
                    val tileModifier = Modifier.fillMaxWidth().weight(tile.height.toFloat() / area.height())
                        .onGloballyPositioned { coordinates ->
                            if (continuous) {
                                val bounds = coordinates.boundsInWindow()
                                visible = !bounds.isEmpty
                            }
                        }
                    LaunchedEffect(page.file, tile, plan.sample, visible, economy) {
                        if (visible && bitmap == null) {
                            try {
                                bitmap = withContext(Dispatchers.IO) {
                                    tileDecoders.withPermit { decodeTile(page.file, area, tile, plan.sample, economy) }
                                }
                                if (bitmap == null) fail()
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { fail() }
                        } else if (!visible) bitmap = null
                    }
                    Box(tileModifier) {
                        bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = colorFilter) }
                    }
                }
            }
        }
    }
}
