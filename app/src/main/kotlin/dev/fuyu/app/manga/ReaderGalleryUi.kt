// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ReaderGalleryScreen(session: MangaReaderSession, chapterId: Long, current: Int,
    onOpen: (Int) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exports = remember(context) { ReaderImageExports(context) }
    val count = session.chapterPageCount(chapterId)
    var selection by remember(chapterId) { mutableStateOf(ReaderPageSelection()) }
    var selecting by remember(chapterId) { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var running by remember { mutableStateOf(false) }
    var total by remember { mutableIntStateOf(0) }
    var done by remember { mutableIntStateOf(0) }
    var succeeded by remember { mutableStateOf(emptySet<Int>()) }
    var failed by remember { mutableStateOf(emptySet<Int>()) }
    var report by remember { mutableStateOf(false) }
    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    fun save(indices: Collection<Int>, retry: Boolean = false) {
        if (running) return
        val already = if (retry) succeeded else emptySet()
        val todo = remainingExports(indices, already)
        if (todo.isEmpty()) return
        succeeded = already
        failed = emptySet()
        done = 0
        total = todo.size
        running = true
        report = false
        job = scope.launch {
            try {
                exports.export(session, chapterId, todo) { index, ok ->
                    done++
                    if (ok) succeeded = succeeded + index else failed = failed + index
                }
            } catch (e: CancellationException) {
                failed = failed + remainingExports(todo, succeeded)
                throw e
            } finally { running = false; report = true }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) save(selection.ordered(count))
        else toast(uiText(R.string.kt_save_failed))
    }
    fun requestSave() {
        if (android.os.Build.VERSION.SDK_INT <= 28 && androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else save(selection.ordered(count))
    }
    fun share() {
        if (running) return
        val indices = selection.ordered(count)
        running = true
        job = scope.launch {
            try {
                val intent = exports.shareIntent(session, chapterId, indices)
                context.startActivity(Intent.createChooser(intent, null))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { toast(uiText(R.string.fuyu_share_failed)) }
            finally { running = false }
        }
    }
    fun back() {
        if (selecting) { selecting = false; selection = ReaderPageSelection() } else onBack()
    }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Scaffold(topBar = {
            TopAppBar(title = { Text(if (selecting) uiText(R.string.fuyu_selected_pages, selection.indices.size)
                else uiText(R.string.fuyu_chapter_pages)) },
                navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
                actions = {
                    if (selecting) {
                        IconButton(onClick = { selection = selection.all(count) }) { Icon(Icons.Default.SelectAll, uiText(R.string.fuyu_select_all)) }
                        IconButton(onClick = ::requestSave, enabled = selection.indices.isNotEmpty() && !running) { Icon(Icons.Default.SaveAlt, uiText(R.string.kt_save_page)) }
                        IconButton(onClick = ::share, enabled = selection.indices.isNotEmpty() && !running) { Icon(Icons.Default.Share, uiText(R.string.fuyu_share_image)) }
                    } else IconButton(onClick = { selecting = true }) { Icon(Icons.Default.Checklist, uiText(R.string.fuyu_select_pages)) }
                })
        }) { pad ->
            LazyVerticalGrid(columns = GridCells.Adaptive(100.dp), modifier = Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items((0 until count).toList(), key = { it }) { index ->
                    val chosen = index in selection.indices
                    Box(Modifier.fillMaxWidth().aspectRatio(.70f)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(if (chosen || index == current) 3.dp else 0.dp,
                            if (chosen) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                        .combinedClickable(onClick = {
                            if (selecting) selection = selection.toggle(index) else onOpen(index)
                        }, onLongClick = { selecting = true; selection = selection.toggle(index) }),
                        contentAlignment = Alignment.Center) {
                        val thumbnail by produceState<java.io.File?>(null, session, chapterId, index) {
                            value = try {
                                session.pageIndex(chapterId, index)?.let { session.load(it).file }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                        }
                        val file = thumbnail
                        if (file != null) {
                            val request = remember(context, file) { ImageRequest.Builder(context).data(file).size(240, 340).build() }
                            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        } else Icon(Icons.Default.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text((index + 1).toString(), Modifier.align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = .7f)).padding(horizontal = 8.dp, vertical = 2.dp), color = Color.White)
                        if (chosen) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopEnd), tint = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }
    }
    if (running) AlertDialog(onDismissRequest = { job?.cancel() }, title = { Text(uiText(R.string.fuyu_processing_pages)) },
        text = { Column { LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f })
            if (total > 0) Text("$done / $total") } },
        dismissButton = { TextButton(onClick = { job?.cancel() }) { Text(uiText(R.string.action_cancel)) } },
        confirmButton = {})
    else if (report) AlertDialog(onDismissRequest = { report = false },
        title = { Text(uiText(R.string.fuyu_export_result, succeeded.size, failed.size)) },
        confirmButton = { TextButton(onClick = { report = false }) { Text(uiText(R.string.action_close)) } },
        dismissButton = { if (failed.isNotEmpty()) TextButton(onClick = { save(failed, retry = true) }) { Text(uiText(R.string.catalog_retry)) } })
}
