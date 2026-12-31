// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import dev.fuyu.app.reader.erase.*
import dev.fuyu.app.uiText
import dev.fuyu.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

internal fun readerPageIdentity(session: MangaReaderSession, index: Int): String? = session.pageAt(index)?.let {
    mangaKey(session.manga.source.name, session.manga.id, it.chapter.id, it.page.id)
}

/** Each tile contains only rows still visible in the original file. */
internal fun maskedTiles(mask: PageMask, bounds: SourceRegion): List<SourceRegion> {
    val top = mask.toVisible(bounds.top); val bottom = mask.toVisible(bounds.bottom)
    if (bottom <= top) return emptyList()
    return mask.slices(top, bottom).flatMap { rows ->
        val result = ArrayList<SourceRegion>()
        var y = rows.first
        while (y <= rows.last) {
            val end = minOf(rows.last.toLong() + 1, y.toLong() + 2048).toInt()
            result += SourceRegion(bounds.left, y, bounds.right, end)
            y = end
        }
        result
    }
}

private val maskedDecoders = Semaphore(2)
@Composable
internal fun MangaMaskedImage(file: File, width: Int, height: Int, mask: PageMask, crop: Boolean,
    modifier: Modifier, continuous: Boolean, colorFilter: ColorFilter?, onRatio: (Float) -> Unit, onFailure: () -> Unit) {
    val bounds by produceState<SourceRegion?>(null, file, mask, crop) {
        value = withContext(Dispatchers.IO) { runCatching { tileBounds(CachedMangaPage(file, width, height), crop) }.getOrNull() }
            ?.let { SourceRegion(it.left, it.top, it.right, it.bottom) }
        if (value == null) onFailure()
    }
    val area = bounds ?: return
    val tiles = remember(mask, area) { maskedTiles(mask, area) }
    val visibleHeight = tiles.sumOf { it.height.toLong() }
    LaunchedEffect(visibleHeight, area) {
        if (continuous) onRatio(if (visibleHeight > 0) area.width.toFloat() / visibleHeight else 8f)
    }
    if (visibleHeight == 0L) {
        Box(modifier, contentAlignment = Alignment.Center) { Text(uiText(R.string.reader_hidden_images)) }
        return
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val ratio = area.width.toFloat() / visibleHeight
        val imageWidth = mangaFittedImageWidth(maxWidth.value, maxHeight.value, ratio).dp
        Column(Modifier.width(imageWidth).height(imageWidth / ratio)) {
            tiles.forEach { tile ->
                key(tile) {
                    var visible by remember(file, tile) { mutableStateOf(!continuous) }
                    var bitmap by remember(file, tile) { mutableStateOf<ImageBitmap?>(null) }
                    LaunchedEffect(file, tile, visible) {
                        if (!visible) bitmap = null
                        else if (bitmap == null) {
                            try {
                                bitmap = withContext(Dispatchers.IO) { maskedDecoders.withPermit {
                                    decodeReaderRegion(file, tile, 2048)?.asImageBitmap()
                                } }
                                if (bitmap == null) onFailure()
                            } catch (e: CancellationException) { throw e } catch (_: Exception) { onFailure() }
                        }
                    }
                    Box(Modifier.fillMaxWidth().weight(tile.height.toFloat() / visibleHeight.toFloat())
                        .onGloballyPositioned { if (continuous) visible = !it.boundsInWindow().isEmpty }) {
                        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = colorFilter) }
                        Canvas(Modifier.fillMaxSize()) {
                            for (patch in mask.patches) {
                                val l = maxOf(tile.left, patch.left); val r = minOf(tile.right, patch.right)
                                val t = maxOf(tile.top, patch.top); val b = minOf(tile.bottom, patch.bottom)
                                if (r <= l || b <= t) continue
                                val sx = size.width / tile.width; val sy = size.height / tile.height
                                drawRect(Color.Black, Offset((l - tile.left) * sx, (t - tile.top) * sy), Size((r - l) * sx, (b - t) * sy))
                            }
                        }
                    }
                }
            }
        }
    }
}
