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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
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
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.fuyu_downloads)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            if (tasks.isNotEmpty()) item { SectionTitle(uiText(R.string.fuyu_download_queue, tasks.size)) }
            items(tasks.values.toList(), key = { "task:${it.key}" }) { task ->
                Column {
                    ListItem(headlineContent = { Text(task.title) }, supportingContent = { Text(task.chapter) },
                        trailingContent = { IconButton(onClick = { vm.cancelDownload(task.key) }) { Icon(Icons.Default.Close, uiText(R.string.action_cancel)) } })
                    if (task.total > 0) LinearProgressIndicator(progress = { task.done.toFloat() / task.total }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            item { SectionTitle(uiText(R.string.fuyu_downloaded)) }
            if (downloads.isEmpty()) item { Text(uiText(R.string.fuyu_downloads_empty), Modifier.padding(16.dp)) }
            val groups = downloads.groupBy { it.entry.key }
            groups.forEach { (key, group) ->
                item(key = "group:$key") {
                    ListItem(headlineContent = { Text(overrides[group.first().entry.key]?.title ?: group.first().entry.title) },
                        supportingContent = { Text(uiText(R.string.fuyu_chapters_count, group.size)) },
                        leadingContent = { ShelfCover(group.first().entry, vm, Modifier.size(40.dp, 56.dp)) },
                        modifier = Modifier.clickable { expanded = ArrayList(if (key in expanded) expanded - key else expanded + key) })
                }
                if (key in expanded) items(group, key = { it.key }) { item ->
                    ListItem(headlineContent = { Text(item.chapterTitle.ifBlank { item.chapterId.toString() }) },
                        trailingContent = { IconButton(onClick = { removing = item.key }) { Icon(Icons.Default.Delete, uiText(R.string.action_delete)) } })
                }
            }
        }
    }
    removing?.let { key ->
        FuyuAlertDialog(onDismissRequest = { removing = null }, title = { Text(uiText(R.string.fuyu_remove_download)) },
            confirmButton = { TextButton(onClick = { vm.removeDownload(key); removing = null }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(uiText(R.string.action_cancel)) } })
    }
}
