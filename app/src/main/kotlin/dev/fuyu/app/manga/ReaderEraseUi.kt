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
    val title: String, val stroke: SourceRegion)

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
    var busy by remember { mutableStateOf(false) }
    var repeat by remember { mutableStateOf(true) }
    val proposed by produceState<SourceRegion?>(null, request) {
        value = withContext(Dispatchers.IO) { runCatching {
            readerLuma(request.file, request.width, request.height)?.let { EraseProposer.propose(it, request.stroke, 1.8f).region }
                ?.clamped(request.width, request.height)
        }.getOrNull() ?: request.stroke.clamped(request.width, request.height) }
    }
    val initial = proposed
    var region by remember(initial) { mutableStateOf(initial) }
    val window = remember(initial) { initial?.let { r ->
        val dx = maxOf(r.width / 4, request.width / 10); val dy = maxOf(r.height / 2, request.width / 10)
        SourceRegion(r.left - dx, r.top - dy, r.right + dx, r.bottom + dy).clamped(request.width, request.height)
    } }
    val preview by produceState<android.graphics.Bitmap?>(null, request, window) {
        val area = window ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { decodeReaderRegion(request.file, area, 1024) }.getOrNull() }
        awaitDispose { value?.recycle(); value = null }
    }
    FuyuAlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(uiText(R.string.reader_erase_select)) },
        text = { Column {
            if (initial == null || window == null || region == null) CircularProgressIndicator()
            else {
                val image = preview
                Box(Modifier.fillMaxWidth().height(300.dp).pointerInput(window) {
                    var xEdge = 0; var yEdge = 0
                    detectDragGestures(onDragStart = { p ->
                        val r = region ?: return@detectDragGestures
                        fun x(v: Int) = (v - window.left).toFloat() / window.width * size.width
                        fun y(v: Int) = (v - window.top).toFloat() / window.height * size.height
                        val dl = abs(p.x - x(r.left)); val dr = abs(p.x - x(r.right))
                        val dt = abs(p.y - y(r.top)); val db = abs(p.y - y(r.bottom))
                        val threshold = 32.dp.toPx()
                        xEdge = if (minOf(dl, dr) > threshold) 0 else if (dl < dr) -1 else 1
                        yEdge = if (minOf(dt, db) > threshold) 0 else if (dt < db) -1 else 1
                    }, onDrag = { change, amount ->
                        change.consume()
                        val current = region ?: return@detectDragGestures
                        val dx = (amount.x / size.width * window.width).roundToInt()
                        val dy = (amount.y / size.height * window.height).roundToInt()
                        region = if (xEdge == 0 && yEdge == 0) {
                            val mx = dx.coerceIn(window.left - current.left, window.right - current.right)
                            val my = dy.coerceIn(window.top - current.top, window.bottom - current.bottom)
                            SourceRegion(current.left + mx, current.top + my, current.right + mx, current.bottom + my)
                        } else moveEraseEdge(current, window, dx, dy, xEdge, yEdge)
                    })
                }) {
                    image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                    val r = region!!
                    Canvas(Modifier.fillMaxSize()) {
                        val l = (r.left - window.left).toFloat() / window.width * size.width
                        val t = (r.top - window.top).toFloat() / window.height * size.height
                        val w = r.width.toFloat() / window.width * size.width
                        val h = r.height.toFloat() / window.height * size.height
                        drawRect(Color.Cyan.copy(alpha = .15f), Offset(l, t), Size(w, h))
                        drawRect(Color.Cyan, Offset(l, t), Size(w, h), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        for (x in listOf(l, l + w)) for (y in listOf(t, t + h)) drawCircle(Color.Cyan, 5.dp.toPx(), Offset(x, y))
                    }
                }
                Row { Checkbox(repeat, onCheckedChange = { repeat = it }); Text(uiText(R.string.reader_hide_repeat), Modifier.padding(12.dp)) }
            }
        } }, confirmButton = { TextButton(enabled = !busy && region != null, onClick = {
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
