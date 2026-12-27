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
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuDownloads(vm: MangaViewModel, onBack: () -> Unit) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val history by vm.downloadHistory.collectAsStateWithLifecycle()
    var confirmation by remember { mutableStateOf("") }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.fuyu_download_queue_title)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(uiText(R.string.fuyu_download_queue, tasks.size)) }
                    if (tasks.isNotEmpty()) TextButton(onClick = { confirmation = "cancel" }) { Text(uiText(R.string.action_cancel)) }
                }
            }
            if (tasks.isEmpty()) item { Text(uiText(R.string.download_queue_empty), Modifier.padding(16.dp)) }
            items(tasks.values.toList(), key = { "task:${it.key}" }) { task ->
                Column {
                    ListItem(headlineContent = { Text(task.title) }, supportingContent = { Text(task.chapter) },
                        trailingContent = { IconButton(onClick = { vm.cancelDownload(task.key) }) { Icon(Icons.Default.Close, uiText(R.string.action_cancel)) } })
                    if (task.total > 0) LinearProgressIndicator(
                        progress = { (task.done.toFloat() / task.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (history.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SectionTitle(uiText(R.string.download_history)) }
                        TextButton(onClick = { confirmation = "clear" }) { Text(uiText(R.string.action_delete)) }
                    }
                }
                history.groupBy { it.status }.forEach { (status, records) ->
                    val label = when (status) {
                        "completed" -> R.string.download_completed
                        "cancelled" -> R.string.download_cancelled
                        "interrupted" -> R.string.download_interrupted
                        else -> R.string.download_failed
                    }
                    item(key = "status:$status") { SectionTitle(uiText(label)) }
                    items(records, key = { "history:${it.key}" }) { record ->
                        ListItem(headlineContent = { Text(record.entry.title) },
                            supportingContent = { Text(record.chapter) },
                            trailingContent = {
                                if (status != "completed" && record.key !in tasks) IconButton(onClick = { vm.retryDownload(record) }) {
                                    Icon(Icons.Default.Refresh, uiText(R.string.catalog_retry))
                                }
                            })
                    }
                }
            }
        }
    }
    if (confirmation.isNotEmpty()) FuyuAlertDialog(onDismissRequest = { confirmation = "" },
        title = { Text(uiText(if (confirmation == "cancel") R.string.download_cancel_all else R.string.download_clear_history)) },
        text = { if (confirmation == "clear") Text(uiText(R.string.download_clear_history_hint)) },
        confirmButton = { TextButton(onClick = {
            if (confirmation == "cancel") vm.cancelAllDownloads() else vm.clearDownloadHistory()
            confirmation = ""
        }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = { confirmation = "" }) { Text(uiText(R.string.action_cancel)) } })
}

/** Completed files are managed independently of the queue and its history. */
@Composable
internal fun DownloadInventory(vm: MangaViewModel) {
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var removing by remember { mutableStateOf<Set<String>>(emptySet()) }
    SectionTitle(uiText(R.string.fuyu_downloaded))
    if (downloads.isEmpty()) Text(uiText(R.string.fuyu_downloads_empty), Modifier.padding(16.dp))
    downloads.groupBy { it.entry.key }.forEach { (key, group) ->
        val entry = group.first().entry
        val open = key in expanded
        ListItem(
            headlineContent = { Text(entry.title) },
            supportingContent = {
                Text(uiText(R.string.fuyu_chapters_count, group.size) + " · " +
                    android.text.format.Formatter.formatFileSize(context, group.sumOf { it.bytes }))
            },
            leadingContent = { ShelfCover(entry, vm, Modifier.size(40.dp, 56.dp)) },
            trailingContent = {
                IconButton(onClick = { removing = group.mapTo(hashSetOf()) { it.key } }) {
                    Icon(Icons.Default.Delete, uiText(R.string.title_remove_downloads))
                }
            },
            modifier = Modifier.clickable { expanded = ArrayList(if (open) expanded - key else expanded + key) },
        )
        if (open) {
            ListItem(headlineContent = { Text(uiText(R.string.ui_205)) },
                leadingContent = { Icon(Icons.Default.OpenInNew, null) },
                modifier = Modifier.clickable { vm.openSaved(entry) })
            group.forEach { item ->
                ListItem(headlineContent = { Text(item.chapterTitle.ifBlank { item.chapterId.toString() }) },
                    supportingContent = { Text("${item.pages} · " + android.text.format.Formatter.formatFileSize(context, item.bytes)) },
                    trailingContent = { IconButton(onClick = { removing = setOf(item.key) }) {
                        Icon(Icons.Default.Delete, uiText(R.string.action_delete))
                    } }, modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
    if (removing.isNotEmpty()) FuyuAlertDialog(onDismissRequest = { removing = emptySet() },
        title = { Text(uiText(R.string.fuyu_remove_download)) },
        text = { Text(uiText(R.string.fuyu_chapters_count, removing.size)) },
        confirmButton = { TextButton(onClick = { removing.forEach(vm::removeDownload); removing = emptySet() }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { removing = emptySet() }) { Text(uiText(R.string.action_cancel)) } })
}
