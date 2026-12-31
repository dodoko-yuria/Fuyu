// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.*
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchMigrationScreen(source: ParserMangaSource, vm: MangaViewModel, onBack: () -> Unit) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val enabled by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    val originals = entries.filter { it.favorite && it.source == source.name }.sortedBy { searchIdentity(it.title) }
    val sites = vm.sources.filter { it.name != source.name && it.name in enabled && !it.isBroken }.sortedBy { it.title }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var destinations by remember { mutableStateOf(emptySet<String>()) }
    var stage by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("") }
    var task by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf(false) }
    var comparisons by remember { mutableStateOf(emptyList<SourceComparison>()) }
    val rows = remember { mutableStateListOf<BatchRow>() }
    val results = remember { mutableStateMapOf<String, String>() }
    var edit by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val busy = task != null
    fun runWork(block: suspend () -> Unit) {
        if (task != null) return
        error = false
        task = scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { task = null }
        }
    }
    fun back() {
        if (busy) task?.cancel()
        else if (stage == 4) onBack()
        else if (stage > 0) { stage--; filter = ""; error = false }
        else onBack()
    }
    BackHandler { back() }
    Scaffold(topBar = {
        TopAppBar(title = { WinterBarTitle(uiText(R.string.batch_migration)) }, navigationIcon = {
            IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = {
            if (stage == 0) IconButton(onClick = {
                val all = originals.mapTo(hashSetOf()) { it.key }
                selected = if (selected.containsAll(all)) emptySet() else all
            }) { Icon(Icons.Default.SelectAll, uiText(R.string.batch_select_all)) }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(source.title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(onClick = { task?.cancel() }, modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(uiText(R.string.action_cancel))
                }
            }
            if (error) Text(uiText(R.string.fuyu_operation_failed), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            when (stage) {
                0 -> {
                    if (originals.isEmpty()) Text(uiText(R.string.library_no_results), Modifier.padding(16.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(originals, key = { it.key }) { entry ->
                            FuyuCheckRow(entry.title, entry.key in selected) {
                                selected = if (it) selected + entry.key else selected - entry.key
                            }
                        }
                    }
                    Button(onClick = { stage = 1 }, enabled = selected.isNotEmpty(), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(uiText(R.string.batch_choose_sources))
                    }
                }
                1 -> {
                    OutlinedTextField(filter, { filter = it }, singleLine = true, label = { Text(uiText(R.string.action_search)) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(sites.filter { it.title.contains(filter, true) || it.locale.contains(filter, true) }, key = { it.name }) { site ->
                            FuyuCheckRow(site.title + " · " + sourceLanguage(site.locale), site.name in destinations) {
                                destinations = if (it) destinations + site.name else destinations - site.name
                            }
                        }
                    }
                    Button(onClick = {
                        runWork {
                            val result = withContext(Dispatchers.IO) {
                                vm.batchPlanner.compare(originals.filter { it.key in selected }, sites.filter { it.name in destinations })
                            }
                            comparisons = result; destinations = emptySet(); stage = 2
                        }
                    }, enabled = destinations.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(uiText(R.string.batch_compare))
                    }
                }
                2 -> {
                    Text(uiText(R.string.batch_sample, comparisonSample(originals.filter { it.key in selected }).size),
                        Modifier.padding(16.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(comparisons, key = { it.source.name }) { result ->
                            val detail = "${result.matches}/${result.sample} · " +
                                (result.failures.entries.joinToString { "${failureName(it.key)}: ${it.value}" })
                            ListItem(headlineContent = { Text(result.source.title) }, supportingContent = { Text(detail) },
                                leadingContent = { Checkbox(result.source.name in destinations, null) },
                                modifier = Modifier.clickable {
                                    destinations = if (result.source.name in destinations) destinations - result.source.name
                                        else destinations + result.source.name
                                })
                        }
                    }
                    Button(onClick = {
                        runWork {
                            val plan = withContext(Dispatchers.IO) {
                                vm.batchPlanner.prepare(originals.filter { it.key in selected }, sites.filter { it.name in destinations })
                            }
                            rows.clear(); rows.addAll(plan); stage = 3
                        }
                    }, enabled = destinations.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(uiText(R.string.batch_prepare))
                    }
                }
                3 -> {
                    Text(uiText(R.string.batch_preserve_hint), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f)) {
                        items(rows, key = { it.entry.key }) { row ->
                            val index = rows.indexOfFirst { it.entry.key == row.entry.key }
                            val target = row.target
                            val ready = target?.chapters?.isNotEmpty() == true && !row.needsGroups
                            val info = if (target == null) failureName(row.failure) else
                                target.source.name + " · " + uiText(R.string.batch_chapters, row.matches.size,
                                    row.original?.chapters.orEmpty().size) +
                                    if (row.matches.any { it.byNumber }) " · " + uiText(R.string.batch_uncertain) else ""
                            ListItem(headlineContent = { Text(row.entry.title + (target?.let { " → " + it.title } ?: "")) },
                                supportingContent = { Text(info) },
                                leadingContent = { Checkbox(row.confirmed, enabled = ready && !busy, onCheckedChange = {
                                    if (index >= 0) rows[index] = row.copy(confirmed = it)
                                }) }, modifier = Modifier.clickable(enabled = row.candidates.isNotEmpty() && !busy) { edit = row.entry.key })
                        }
                    }
                    Button(onClick = { confirm = true }, enabled = rows.any { it.confirmed } && !busy,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(uiText(R.string.batch_apply)) }
                }
                4 -> {
                    LazyColumn(Modifier.weight(1f)) {
                        items(rows, key = { it.entry.key }) { row ->
                            ListItem(headlineContent = { Text(row.entry.title) },
                                supportingContent = { Text(resultName(results[row.entry.key])) })
                        }
                    }
                    val retry = rows.any { it.confirmed && results[it.entry.key] in setOf(null, "error") }
                    if (retry) Button(onClick = {
                        runWork {
                            for (row in rows.filter { it.confirmed && results[it.entry.key] in setOf(null, "error") }) {
                                currentCoroutineContext().ensureActive()
                                results[row.entry.key] = try { vm.applyBatch(row) }
                                    catch (e: CancellationException) { throw e } catch (_: Exception) { "error" }
                            }
                        }
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(uiText(R.string.catalog_retry)) }
                    Button(onClick = onBack, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(uiText(R.string.action_close))
                    }
                }
                else -> Unit
            }
        }
    }
    edit?.let { key ->
        val index = rows.indexOfFirst { it.entry.key == key }
        if (index >= 0) BatchRowDialog(rows[index], { edit = null }) { updated -> rows[index] = updated; edit = null }
    }
    if (confirm) FuyuAlertDialog(onDismissRequest = { confirm = false }, title = { Text(uiText(R.string.migration_confirm)) },
        text = { Text(uiText(R.string.batch_preserve_hint)) }, confirmButton = {
            TextButton(onClick = {
                confirm = false; stage = 4
                runWork {
                    val chosen = rows.filter { it.confirmed }
                    for (row in chosen) {
                        currentCoroutineContext().ensureActive()
                        results[row.entry.key] = try { vm.applyBatch(row) }
                            catch (e: CancellationException) { throw e } catch (_: Exception) { "error" }
                    }
                }
            }) { Text(uiText(R.string.batch_apply)) }
        }, dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.action_cancel)) } })
}

private fun failureName(failure: MatchFailure): String = when (failure) {
    MatchFailure.NONE, MatchFailure.NO_MATCH -> uiText(R.string.batch_no_match)
    MatchFailure.TIMEOUT -> uiText(R.string.batch_timeout)
    MatchFailure.AUTH -> uiText(R.string.batch_auth)
    MatchFailure.ERROR -> uiText(R.string.fuyu_operation_failed)
}

private fun resultName(result: String?): String = uiText(when (result) {
    "moved" -> R.string.batch_moved
    "copied" -> R.string.batch_copied
    "error" -> R.string.fuyu_operation_failed
    else -> R.string.batch_skipped
})

@Composable
private fun BatchRowDialog(row: BatchRow, dismiss: () -> Unit, save: (BatchRow) -> Unit) {
    var draft by remember(row.entry.key) { mutableStateOf(row.copy(confirmed = false)) }
    val fromGroups = chapterGroups(draft.original?.chapters.orEmpty())
    val toGroups = chapterGroups(draft.target?.chapters.orEmpty())
    fun groupName(group: ChapterGroup) = listOfNotNull(group.branch, group.translator.takeIf { it.isNotBlank() })
        .joinToString(" · ").ifBlank { "—" }
    FuyuAlertDialog(onDismissRequest = dismiss, title = { Text(row.entry.title) }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(draft.candidates.size) { i ->
                val candidate = draft.candidates[i]
                ListItem(headlineContent = { Text(candidate.manga.title) },
                    supportingContent = { Text(candidate.manga.source.name + " · " + candidate.manga.authors.joinToString()) },
                    leadingContent = { RadioButton(draft.choice == i, null) },
                    modifier = Modifier.clickable {
                        draft = draft.copy(choice = i, toGroup = chapterGroups(candidate.manga.chapters.orEmpty()).singleOrNull(),
                            numbers = false)
                    })
            }
            if (fromGroups.size > 1) {
                item { Text(uiText(R.string.migration_original), style = MaterialTheme.typography.titleSmall) }
                items(fromGroups) { group ->
                    FilterChip(selected = draft.fromGroup == group, onClick = { draft = draft.copy(fromGroup = group) },
                        label = { Text(groupName(group)) })
                }
            }
            if (toGroups.size > 1) {
                item { Text(uiText(R.string.migration_destination), style = MaterialTheme.typography.titleSmall) }
                items(toGroups) { group ->
                    FilterChip(selected = draft.toGroup == group, onClick = { draft = draft.copy(toGroup = group) },
                        label = { Text(groupName(group)) })
                }
            }
            item { FuyuCheckRow(uiText(R.string.batch_numbers), draft.numbers) { draft = draft.copy(numbers = it) } }
            item { Text(uiText(R.string.batch_chapters, draft.matches.size, draft.original?.chapters.orEmpty().size)) }
        }
    }, confirmButton = {
        TextButton(onClick = { save(draft) }, enabled = draft.target != null && !draft.needsGroups) { Text(uiText(R.string.action_apply)) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(uiText(R.string.action_cancel)) } })
}
