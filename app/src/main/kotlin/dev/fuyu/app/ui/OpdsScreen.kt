// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.opds.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OpdsScreen(vm: MangaViewModel, onBack: () -> Unit) {
    val catalogs by vm.opds.catalogues.collectAsStateWithLifecycle()
    val stack = remember { mutableStateListOf<String>() }
    val url = stack.lastOrNull()
    var feed by remember(url) { mutableStateOf<OpdsFeed?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    var loading by remember(url) { mutableStateOf(false) }
    var retry by remember(url) { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<OpdsCatalogue?>(null) }
    var editOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<OpdsCatalogue?>(null) }
    var download by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var failedDownload by remember { mutableStateOf<Pair<OpdsAcquisition, String>?>(null) }
    var downloadError by remember { mutableStateOf(false) }
    var complete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun back() {
        if (download != null) { download?.cancel(); return }
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else onBack()
    }
    BackHandler { back() }
    LaunchedEffect(url, retry) {
        if (url == null) return@LaunchedEffect
        loading = true; failed = false
        try { feed = vm.opds.feed(url) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    fun acquire(link: OpdsAcquisition, title: String) {
        if (download != null) return
        downloadError = false; complete = false; progress = 0L to (link.length ?: -1L)
        download = scope.launch {
            try {
                vm.acquireOpds(link, title) { done, total -> progress = done to total }
                complete = true; failedDownload = null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { downloadError = true; failedDownload = link to title }
            finally { progress = null; download = null }
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(feed?.title ?: "OPDS") }, navigationIcon = {
            IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = {
            if (url == null) IconButton(onClick = { editing = null; editOpen = true }) { Icon(Icons.Default.Add, uiText(R.string.opds_add)) }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            progress?.let { (done, total) ->
                if (total > 0) LinearProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("${done / 1024} KiB" + if (total > 0) " / ${total / 1024} KiB" else "", Modifier.weight(1f))
                    TextButton(onClick = { download?.cancel() }) { Text(uiText(R.string.action_cancel)) }
                }
            }
            if (downloadError) Row(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(uiText(R.string.fuyu_operation_failed), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                failedDownload?.let { (link, title) -> TextButton(onClick = { acquire(link, title) }) { Text(uiText(R.string.manga_retry)) } }
            }
            if (complete) Text(uiText(R.string.kt_imported), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.primary)
            when {
                url == null -> LazyColumn {
                    items(catalogs, key = { it.id }) { cat ->
                        ListItem(headlineContent = { Text(cat.name) }, supportingContent = { Text(cat.url) },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { editing = cat; editOpen = true }) { Icon(Icons.Default.Edit, uiText(R.string.edit_manga)) }
                                    IconButton(onClick = { deleting = cat }) { Icon(Icons.Default.Delete, uiText(R.string.action_delete)) }
                                }
                            }, modifier = Modifier.clickable { stack += cat.url })
                    }
                }
                failed -> TextButton(onClick = { retry++ }) { Text(uiText(R.string.manga_retry)) }
                else -> feed?.let { data ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(data.entries) { entry ->
                            Column {
                                ListItem(headlineContent = { Text(entry.title) },
                                    supportingContent = { Text(entry.authors.joinToString(", ")) },
                                    modifier = Modifier.clickable(enabled = entry.navigationUrl != null && download == null) {
                                        entry.navigationUrl?.let { stack += it }
                                    })
                                if (entry.isBook) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    entry.sortedAcquisitions.filter { it.format.isSupported }.distinctBy { it.format }.forEach { link ->
                                        OutlinedButton(onClick = { acquire(link, entry.title) }, enabled = download == null) {
                                            Text(link.format.extension.uppercase())
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
                                data.nextUrl?.let { next ->
                                    TextButton(onClick = { stack += next }, enabled = download == null) { Text(uiText(R.string.reader_tap_next)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (editOpen) {
        var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
        var address by remember(editing) { mutableStateOf(editing?.url.orEmpty()) }
        AlertDialog(onDismissRequest = { editOpen = false }, title = { Text(uiText(R.string.opds_add)) },
            text = { Column {
                OutlinedTextField(name, { name = it }, label = { Text(uiText(R.string.opds_name)) }, singleLine = true)
                OutlinedTextField(address, { address = it }, label = { Text("URL") }, singleLine = true)
            } }, confirmButton = {
                TextButton(onClick = { vm.opds.save(editing?.id, name, address); editOpen = false },
                    enabled = name.isNotBlank() && opdsUrl(address) != null) { Text(uiText(R.string.action_apply)) }
            }, dismissButton = { TextButton(onClick = { editOpen = false }) { Text(uiText(R.string.action_cancel)) } })
    }
    deleting?.let { cat ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(cat.name) }, confirmButton = {
            TextButton(onClick = { vm.opds.remove(cat.id); deleting = null }) { Text(uiText(R.string.action_delete)) }
        }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(uiText(R.string.action_cancel)) } })
    }
}
