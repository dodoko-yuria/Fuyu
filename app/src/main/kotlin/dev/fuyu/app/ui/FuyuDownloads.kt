// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch

/** Adapted from Sakura's batch download dialog. */
@Composable
internal fun BatchDownloadDialog(onDismiss: () -> Unit, onConfirm: (MangaDownloadMode, Int?) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(MangaDownloadMode.UNREAD) }
    var count by rememberSaveable { mutableStateOf("20") }
    val amount = count.toIntOrNull()?.takeIf { it > 0 }
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.library_download_title)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                for ((option, label) in listOf(
                    MangaDownloadMode.UNREAD to R.string.library_download_unread,
                    MangaDownloadMode.ALL to R.string.ui_220,
                    MangaDownloadMode.MISSING to R.string.library_download_missing,
                    MangaDownloadMode.CUSTOM to R.string.library_download_custom,
                )) SettingsRadioRow(uiText(label), selected = mode == option) { mode = option }
                if (mode == MangaDownloadMode.CUSTOM) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(count, { if (it.length <= 6 && it.all(Char::isDigit)) count = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(uiText(R.string.fuyu_download_count)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = amount == null)
                }
            }
        },
        confirmButton = { TextButton(enabled = mode != MangaDownloadMode.CUSTOM || amount != null,
            onClick = { onConfirm(mode, amount) }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.action_cancel)) } })
}

private data class QueueChapter(
    val key: String, val entry: ShelfEntry, val chapter: String, val status: String,
    val time: Long, val task: MangaDownloadTask? = null, val result: DownloadResult? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuDownloads(vm: MangaViewModel, onBack: () -> Unit) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val history by vm.downloadHistory.collectAsStateWithLifecycle()
    val unfinished by vm.unfinishedDownloads.collectAsStateWithLifecycle()
    val queuePaused by vm.downloadQueuePaused.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf("") }
    val rows = tasks.values.map { QueueChapter(it.key, it.entry, it.chapter, "active", 0, task = it) } +
        unfinished.filterNot { it.key in tasks }.map {
            QueueChapter(it.key, it.entry, it.chapter, if (it.status == "paused" || queuePaused) "paused" else "interrupted", it.time, result = it)
        } + history.filterNot { item -> item.key in tasks || unfinished.any { it.key == item.key } }
            .map { QueueChapter(it.key, it.entry, it.chapter, it.status, it.time, result = it) }
    val sections = listOf("active", "paused", "failed", "interrupted", "cancelled", "completed")
    Scaffold(topBar = {
        TopAppBar(title = { WinterBarTitle(uiText(R.string.fuyu_downloads)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.port_more)) }
                FuyuDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(uiText(if (queuePaused) R.string.download_resume_all else R.string.download_pause_all)) },
                        enabled = unfinished.isNotEmpty(), onClick = {
                            menu = false
                            if (queuePaused) vm.resumeDownloadQueue() else vm.pauseDownloadQueue()
                        })
                    DropdownMenuItem(text = { Text(uiText(R.string.port_clear_completed)) },
                        enabled = history.any { it.status == "completed" }, onClick = { menu = false; confirmation = "clear" })
                }
            }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().testTag("download-queue")) {
            if (rows.isEmpty()) item { Text(uiText(R.string.download_queue_empty), Modifier.padding(16.dp)) }
            sections.forEach { status ->
                val section = rows.filter { it.status == status }
                if (section.isNotEmpty()) {
                    item(key = "section:$status") {
                        SectionTitle(uiText(when (status) {
                            "active" -> R.string.port_active
                            "paused" -> R.string.download_paused
                            "failed" -> R.string.port_failed
                            "interrupted" -> R.string.download_interrupted
                            "cancelled" -> R.string.download_cancelled
                            else -> R.string.port_completed
                        }))
                    }
                    if (status == "active") item(key = "cancel-all") {
                        TextButton(onClick = { confirmation = "cancel" }, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(uiText(R.string.download_cancel_all))
                        }
                    }
                    section.groupBy { it.entry.key }.forEach { (entryKey, chapters) ->
                        item(key = "$status:$entryKey") {
                            var expanded by rememberSaveable(status, entryKey) { mutableStateOf(false) }
                            ListItem(
                                headlineContent = { Text(chapters.first().entry.title) },
                                supportingContent = { Column {
                                    Text(uiText(R.string.port_downloading) + " · " + uiText(R.string.port_chapter_count, chapters.size))
                                    if (status == "completed") Text(java.text.DateFormat.getDateTimeInstance()
                                        .format(java.util.Date(chapters.maxOf { it.time })), style = MaterialTheme.typography.bodySmall)
                                } },
                                leadingContent = { ShelfCover(chapters.first().entry, vm,
                                    Modifier.width(58.dp).aspectRatio(2f / 3f).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))) },
                                trailingContent = { Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
                                modifier = Modifier.fillMaxWidth().testTag("download-group:$status:$entryKey")
                                    .clickable { expanded = !expanded },
                            )
                            if (expanded) chapters.forEach { row ->
                                ListItem(headlineContent = { Text(row.chapter.ifBlank { uiText(R.string.port_downloading) }) },
                                    supportingContent = if (row.task?.waitingForNetwork == true)
                                        { { Text(uiText(R.string.port_waiting)) } }
                                    else if (row.status == "failed" || row.status == "interrupted")
                                        { { Text(uiText(if (row.status == "failed") R.string.download_failed else R.string.download_interrupted),
                                            color = MaterialTheme.colorScheme.error) } } else null,
                                    trailingContent = { when {
                                        row.task != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (row.task.waitingForNetwork) Unit
                                            else if (row.task.total > 0) CircularProgressIndicator(
                                                progress = { (row.task.done.toFloat() / row.task.total).coerceIn(0f, 1f) },
                                                modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                            else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                            IconButton(onClick = { vm.pauseDownload(row.key) }) {
                                                Text("Ⅱ", style = MaterialTheme.typography.titleLarge)
                                            }
                                            IconButton(onClick = { vm.cancelDownload(row.key) }) {
                                                Icon(Icons.Default.Close, uiText(R.string.action_cancel))
                                            }
                                        }
                                        row.status == "completed" -> Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                                        row.result != null -> Row {
                                            if (unfinished.any { it.key == row.key }) {
                                                IconButton(onClick = { vm.resumeDownload(row.key) }) {
                                                    Icon(Icons.Default.Refresh, uiText(R.string.download_resume))
                                                }
                                                IconButton(onClick = { vm.cancelDownload(row.key) }) {
                                                    Icon(Icons.Default.Close, uiText(R.string.action_cancel))
                                                }
                                            } else IconButton(onClick = { vm.retryDownload(row.result) }) {
                                                Icon(Icons.Default.Refresh, uiText(R.string.catalog_retry))
                                            }
                                        }
                                    } },
                                            modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmation.isNotEmpty()) FuyuAlertDialog(onDismissRequest = { confirmation = "" },
        title = { Text(uiText(if (confirmation == "cancel") R.string.download_cancel_all else R.string.port_clear_completed)) },
        text = { if (confirmation == "clear") Text(uiText(R.string.port_clear_completed_hint)) },
        confirmButton = { TextButton(onClick = {
            if (confirmation == "cancel") vm.cancelAllDownloads() else vm.clearCompletedDownloads()
            confirmation = ""
        }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = { confirmation = "" }) { Text(uiText(R.string.action_cancel)) } })
}

private data class DownloadRemovalPlan(val keys: Set<String>, val bytes: Long?, val readOnly: Boolean)

@Composable
internal fun DownloadInventory(vm: MangaViewModel) {
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val shelf by vm.entries.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var plan by remember { mutableStateOf<DownloadRemovalPlan?>(null) }
    var busy by remember { mutableStateOf(false) }
    val physical = downloads.distinctBy(::downloadLocation)
    LaunchedEffect(downloads) { selected = selected.intersect(physical.mapTo(hashSetOf()) { it.key }) }
    fun preview(title: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val candidates = vm.previewCleanup(title)
                plan = DownloadRemovalPlan(candidates.mapTo(hashSetOf()) { it.key }, knownDownloadBytes(candidates), true)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { android.widget.Toast.makeText(context, uiText(R.string.fuyu_operation_failed), android.widget.Toast.LENGTH_LONG).show() }
            finally { busy = false }
        }
    }
    fun sizeLabel(bytes: Long?) = bytes?.let { android.text.format.Formatter.formatFileSize(context, it) }
        ?: uiText(R.string.reading_storage_unknown)
    SectionTitle(uiText(R.string.fuyu_downloaded))
    TextButton(onClick = { preview(null) }, enabled = !busy, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(uiText(R.string.fuyu_clean_read_all))
    }
    if (physical.isEmpty()) Text(uiText(R.string.fuyu_downloads_empty), Modifier.padding(16.dp))
    if (selected.isNotEmpty()) {
        val chosen = physical.filter { it.key in selected }
        Text(uiText(R.string.fuyu_chapters_count, chosen.size) + " · " + sizeLabel(knownDownloadBytes(chosen)), Modifier.padding(16.dp))
        Row(Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = { plan = DownloadRemovalPlan(selected, knownDownloadBytes(chosen), false) }) {
                Text(uiText(R.string.action_delete))
            }
            TextButton(onClick = { selected = emptySet() }) { Text(uiText(R.string.action_cancel)) }
        }
    }
    physical.groupBy { it.entry.key }.forEach { (key, group) ->
        val entry = group.first().entry
        val open = key in expanded
        ListItem(headlineContent = { Text(entry.title) },
            supportingContent = { Text(uiText(R.string.fuyu_chapters_count, group.size) + " · " + sizeLabel(knownDownloadBytes(group))) },
            leadingContent = { ShelfCover(entry, vm, Modifier.size(40.dp, 56.dp)) },
            trailingContent = { Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
            modifier = Modifier.clickable { expanded = ArrayList(if (open) expanded - key else expanded + key) })
        if (open) {
            TextButton(onClick = { preview(key) }, enabled = !busy, modifier = Modifier.padding(start = 16.dp)) {
                Text(uiText(R.string.fuyu_clean_read))
            }
            ListItem(headlineContent = { Text(uiText(R.string.ui_205)) },
                leadingContent = { Icon(Icons.Default.OpenInNew, null) }, modifier = Modifier.clickable { vm.openSaved(entry) })
            val completed = shelf.find { it.key == key }?.completedChapters.orEmpty()
            group.forEach { item ->
                ListItem(headlineContent = { Text(item.chapterTitle.ifBlank { item.chapterId.toString() }) },
                    supportingContent = { Text(sizeLabel(item.bytes.takeIf { it > 0 }) + " · " +
                        uiText(if (item.chapterId in completed) R.string.fuyu_read_status else R.string.fuyu_unread_status)) },
                    leadingContent = { Checkbox(item.key in selected, onCheckedChange = null) },
                    modifier = Modifier.padding(start = 16.dp).clickable {
                        selected = if (item.key in selected) selected - item.key else selected + item.key
                    })
            }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    plan?.let { p ->
        FuyuAlertDialog(onDismissRequest = { plan = null }, title = { Text(uiText(R.string.fuyu_remove_download)) },
            text = { Text(uiText(R.string.fuyu_chapters_count, p.keys.size) + " · " + sizeLabel(p.bytes) +
                "\n" + uiText(R.string.fuyu_offline_warning)) },
            confirmButton = { TextButton(enabled = p.keys.isNotEmpty(), onClick = {
                plan = null; busy = true
                scope.launch {
                    try {
                        val result = if (p.readOnly) vm.cleanupRead(p.keys) else vm.removeDownloads(p.keys)
                        selected = emptySet()
                        android.widget.Toast.makeText(context, uiText(R.string.fuyu_cleanup_result, result.removed, result.failed, result.skipped),
                            android.widget.Toast.LENGTH_LONG).show()
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { android.widget.Toast.makeText(context, uiText(R.string.fuyu_operation_failed), android.widget.Toast.LENGTH_LONG).show() }
                    finally { busy = false }
                }
            }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { plan = null }) { Text(uiText(R.string.action_cancel)) } })
    }
}
