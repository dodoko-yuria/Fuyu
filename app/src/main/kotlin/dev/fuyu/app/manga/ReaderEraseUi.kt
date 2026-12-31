// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import dev.fuyu.app.ui.FuyuAlertDialog
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.reader.erase.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class EraseRequest(val file: File, val width: Int, val height: Int, val key: String,
    val title: String, val window: SourceRegion)

/** Maps the fitted preview back to source pixels, including letterboxing. */
internal data class ErasePreview(val window: SourceRegion, val left: Float, val top: Float, val width: Float, val height: Float) {
    fun point(x: Float, y: Float): Pair<Int, Int>? {
        if (!x.isFinite() || !y.isFinite() || width <= 0f || height <= 0f) return null
        return (window.left + ((x - left) / width).coerceIn(0f, 1f) * window.width).roundToInt().coerceIn(window.left, window.right) to
            (window.top + ((y - top) / height).coerceIn(0f, 1f) * window.height).roundToInt().coerceIn(window.top, window.bottom)
    }
    fun x(value: Int) = left + (value - window.left).toFloat() / window.width * width
    fun y(value: Int) = top + (value - window.top).toFloat() / window.height * height
}

internal fun erasePreview(window: SourceRegion, width: Float, height: Float): ErasePreview? {
    if (window.width <= 0 || window.height <= 0 || width <= 0f || height <= 0f) return null
    val scale = minOf(width / window.width, height / window.height)
    val w = window.width * scale; val h = window.height * scale
    return ErasePreview(window, (width - w) / 2f, (height - h) / 2f, w, h)
}

internal fun initialEraseRegion(window: SourceRegion): SourceRegion {
    val dx = (window.width / 3).coerceAtLeast(1)
    val dy = (window.height / 3).coerceAtLeast(1)
    val l = window.left + (window.width - dx) / 2
    val t = window.top + (window.height - dy) / 2
    return SourceRegion(l, t, l + dx, t + dy)
}

internal fun moveEraseEdge(region: SourceRegion, window: SourceRegion, dx: Int, dy: Int, xEdge: Int, yEdge: Int): SourceRegion {
    val left = if (xEdge < 0) (region.left + dx).coerceIn(window.left, region.right - 1) else region.left
    val right = if (xEdge > 0) (region.right + dx).coerceIn(left + 1, window.right) else region.right
    val top = if (yEdge < 0) (region.top + dy).coerceIn(window.top, region.bottom - 1) else region.top
    val bottom = if (yEdge > 0) (region.bottom + dy).coerceIn(top + 1, window.bottom) else region.bottom
    return SourceRegion(left, top, right, bottom)
}

@Composable
internal fun EraseEditor(request: EraseRequest, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { HiddenImagesStore.get(context) }
    val scope = rememberCoroutineScope()
    val window = remember(request) { request.window.clamped(request.width, request.height) }
    var region by remember(window) { mutableStateOf(window?.let(::initialEraseRegion)) }
    var busy by remember { mutableStateOf(false) }
    var repeat by remember { mutableStateOf(true) }
    val preview by produceState<Pair<Boolean, android.graphics.Bitmap?>>(false to null, request, window) {
        val area = window
        val image = if (area == null) null else withContext(Dispatchers.IO) {
            runCatching { decodeReaderRegion(request.file, area, 1024) }.getOrNull()
        }
        value = true to image
        awaitDispose { image?.recycle(); value = false to null }
    }
    FuyuAlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(uiText(R.string.reader_erase_select)) },
        text = { Column {
            val image = preview.second
            if (!preview.first) CircularProgressIndicator()
            else if (window == null || image == null) Text(uiText(R.string.fuyu_operation_failed))
            else {
                Box(Modifier.fillMaxWidth().height(300.dp).pointerInput(window) {
                    var start: Pair<Int, Int>? = null
                    var original: SourceRegion? = null
                    var edgeX = 0; var edgeY = 0; var create = false
                    detectDragGestures(onDragStart = { p ->
                        val fit = erasePreview(window, size.width.toFloat(), size.height.toFloat())
                        start = fit?.point(p.x, p.y)
                        original = region
                        val r = original
                        if (fit != null && r != null) {
                            val dl = abs(p.x - fit.x(r.left)); val dr = abs(p.x - fit.x(r.right))
                            val dt = abs(p.y - fit.y(r.top)); val db = abs(p.y - fit.y(r.bottom))
                            val threshold = 24.dp.toPx()
                            edgeX = if (minOf(dl, dr) > threshold) 0 else if (dl < dr) -1 else 1
                            edgeY = if (minOf(dt, db) > threshold) 0 else if (dt < db) -1 else 1
                            create = edgeX == 0 && edgeY == 0 &&
                                (p.x < fit.x(r.left) || p.x > fit.x(r.right) || p.y < fit.y(r.top) || p.y > fit.y(r.bottom))
                        }
                    }, onDrag = { change, _ ->
                        change.consume()
                        val fit = erasePreview(window, size.width.toFloat(), size.height.toFloat())
                        val from = start
                        val r = original
                        val to = fit?.point(change.position.x, change.position.y)
                        if (from != null && r != null && to != null) {
                            val dx = to.first - from.first; val dy = to.second - from.second
                            region = if (create) {
                                val l = minOf(from.first, to.first).coerceIn(window.left, window.right - 1)
                                val t = minOf(from.second, to.second).coerceIn(window.top, window.bottom - 1)
                                SourceRegion(l, t, maxOf(from.first, to.first, l + 1).coerceAtMost(window.right),
                                    maxOf(from.second, to.second, t + 1).coerceAtMost(window.bottom))
                            } else if (edgeX == 0 && edgeY == 0) {
                                val mx = dx.coerceIn(window.left - r.left, window.right - r.right)
                                val my = dy.coerceIn(window.top - r.top, window.bottom - r.bottom)
                                SourceRegion(r.left + mx, r.top + my, r.right + mx, r.bottom + my)
                            } else moveEraseEdge(r, window, dx, dy, edgeX, edgeY)
                        }
                    })
                }) {
                    Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    val r = region
                    if (r != null) Canvas(Modifier.fillMaxSize()) {
                        val fit = erasePreview(window, size.width, size.height) ?: return@Canvas
                        val l = fit.x(r.left); val t = fit.y(r.top)
                        val w = fit.x(r.right) - l; val h = fit.y(r.bottom) - t
                        drawRect(Color.Cyan.copy(alpha = .15f), Offset(l, t), Size(w, h))
                        drawRect(Color.Cyan, Offset(l, t), Size(w, h), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        for (x in listOf(l, l + w)) for (y in listOf(t, t + h)) drawCircle(Color.Cyan, 5.dp.toPx(), Offset(x, y))
                    }
                }
                Row { Checkbox(repeat, onCheckedChange = { repeat = it }); Text(uiText(R.string.reader_hide_repeat), Modifier.padding(12.dp)) }
            }
        } }, confirmButton = { TextButton(enabled = !busy && preview.second != null && region != null, onClick = {
            val r = region ?: return@TextButton
            scope.launch {
                busy = true
                try {
                    val repeated = store.add(request.file, request.width, request.height, request.key, request.title, r, repeat)
                    if (!repeated && repeat) android.widget.Toast.makeText(context, uiText(R.string.reader_hide_local), android.widget.Toast.LENGTH_LONG).show()
                    onDismiss()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { android.widget.Toast.makeText(context, uiText(R.string.fuyu_operation_failed), android.widget.Toast.LENGTH_SHORT).show() }
                finally { busy = false }
            }
        }) { Text(uiText(R.string.reader_hide_forever)) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(uiText(R.string.action_cancel)) } })
}

@Composable
internal fun EraseTutorial(onDismiss: () -> Unit) {
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.reader_erase_gesture)) },
        text = { Text(uiText(R.string.reader_erase_hint)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.action_close)) } })
}

@Composable
internal fun HiddenImagesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { HiddenImagesStore.get(context) }
    val records by store.records.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var remove by remember { mutableStateOf<Long?>(null) }
    var tutorial by remember { mutableStateOf(false) }
    SettingsScaffold(uiText(R.string.reader_hidden_images), onBack) {
        TextButton(onClick = { tutorial = true }, modifier = Modifier.padding(16.dp)) { Text(uiText(R.string.reader_erase_tutorial)) }
        if (records.isEmpty()) Text(uiText(R.string.reader_hidden_empty), Modifier.padding(16.dp))
        records.asReversed().forEach { record ->
            ListItem(headlineContent = { Text(record.title) }, supportingContent = {
                Text(uiText(if (record.repeat == null) R.string.reader_hide_local else R.string.reader_hide_repeat))
            }, leadingContent = { AsyncImage(store.thumbnail(record.id), null, Modifier.size(56.dp), contentScale = ContentScale.Crop) },
                trailingContent = { IconButton(onClick = { remove = record.id }) { Icon(Icons.Default.Delete, uiText(R.string.reader_hide_remove)) } })
        }
    }
    remove?.let { id -> FuyuAlertDialog(onDismissRequest = { remove = null }, title = { Text(uiText(R.string.reader_hide_remove)) },
        confirmButton = { TextButton(onClick = { scope.launch { store.remove(id); remove = null } }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text(uiText(R.string.action_cancel)) } }) }
    if (tutorial) EraseTutorial { tutorial = false }
}
