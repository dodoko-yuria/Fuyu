// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.model.Manga

/** Search, preview and confirm a source change using Sakura's migration flow. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuMigrationScreen(original: Manga, vm: MangaViewModel, onBack: () -> Unit, alternatives: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabledSources by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(if (alternatives) enabledSources - original.source.name else vm.sourceSelection.searchNames()) }

    var chooser by remember { mutableStateOf(false) }
    var query by remember(original.id) {
        mutableStateOf(vm.overrides.value[mangaKey(original.source.name, original.id)]?.title ?: original.title)
    }
    var searchQuery by remember { mutableStateOf("") }
    var searchSources by remember { mutableStateOf(emptySet<String>()) }
    var run by remember { mutableIntStateOf(0) }
    val results = remember { mutableStateMapOf<String, List<Manga>>() }
    var searching by remember { mutableStateOf(false) }
    var failures by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Manga?>(null) }
    var validation by remember { mutableStateOf<MatchFailure?>(null) }
    var failedCandidate by remember { mutableStateOf<Manga?>(null) }
    var numbers by remember { mutableStateOf(false) }
    var confirm by remember { mutableIntStateOf(0) }
    var committing by remember { mutableStateOf(false) }
    val sourceBranches = remember(original) { original.chapters.orEmpty().map { it.branch }.distinct() }
    val targetBranches = remember(target) { target?.chapters.orEmpty().map { it.branch }.distinct() }
    var sourceBranch by remember(original) { mutableStateOf(sourceBranches.firstOrNull()) }
    var targetBranch by remember(target) { mutableStateOf(targetBranches.firstOrNull()) }
    val sourceChapters = remember(original, sourceBranch) { original.chapters.orEmpty().filter { it.branch == sourceBranch } }
    val targetChapters = remember(target, targetBranch) { target?.chapters.orEmpty().filter { it.branch == targetBranch } }
    val sourceTranslators = remember(sourceChapters) { translatorCounts(sourceChapters) }
    val targetTranslators = remember(targetChapters) { translatorCounts(targetChapters) }
    var sourceTranslator by remember(original, sourceBranch) { mutableStateOf(sourceTranslators.firstOrNull()?.first.orEmpty()) }
    var targetTranslator by remember(target, targetBranch) { mutableStateOf(targetTranslators.firstOrNull()?.first.orEmpty()) }
    val matches = remember(target, numbers, sourceChapters, targetChapters, sourceTranslator, targetTranslator) {
        target?.let {
            matchChapters(sourceChapters.filter { c -> sourceTranslators.size < 2 || chapterTranslator(c) == sourceTranslator },
                targetChapters.filter { c -> targetTranslators.size < 2 || chapterTranslator(c) == targetTranslator }, numbers)
        }.orEmpty()
    }
    val status = target?.let { vm.migrationStatus(original, it, matches) }
    fun back() {
        if (committing || busy) return
        if (target != null) { target = null; numbers = false; error = false }
        else onBack()
    }
    BackHandler(enabled = true) { back() }
    fun search() {
        if (query.isBlank() || selected.isEmpty()) return
        searchQuery = query.trim()
        searchSources = selected.toSet()
        run++
    }
    LaunchedEffect(Unit) { if (alternatives && selected.isNotEmpty() && run == 0) search() }
    LaunchedEffect(run) {
        if (run == 0) return@LaunchedEffect
        results.clear(); failures = 0; searching = true
        val semaphore = Semaphore(4)
        try {
            kotlinx.coroutines.coroutineScope {
                vm.sources.filter { it.name in searchSources && it.name in enabledSources }.forEach { source ->
                    launch {
                        semaphore.withPermit {
                            try { results[source.name] = vm.searchSource(source, searchQuery) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failures++ }
                        }
                    }
                }
            }
        } finally { searching = false }
    }
    fun choose(manga: Manga) {
        if (busy) return
        busy = true; error = false; validation = null; failedCandidate = null
        scope.launch {
            try {
                val check = vm.validateAlternative(manga)
                validation = check.failure
                if (check.failure == MatchFailure.NONE) target = check.manga
                else failedCandidate = manga
                numbers = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { AppBarTitle(uiText(if (alternatives) R.string.kt_find_alternatives else R.string.migration_title)) }, navigationIcon = {
            IconButton(onClick = ::back, enabled = !busy && !committing) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back))
            }
        }, actions = {
            if (target == null) IconButton(onClick = { chooser = true }, enabled = !busy) {
                Icon(Icons.Default.FilterList, uiText(R.string.home_sources))
            }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                MigrationHeading(original, vm, uiText(R.string.migration_original))
                if (busy || committing || searching && target == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error) Text(uiText(R.string.fuyu_operation_failed), color = MaterialTheme.colorScheme.error)
                validation?.let { result ->
                    Text(uiText(when (result) {
                        MatchFailure.NONE -> R.string.alternative_verified
                        MatchFailure.NO_MATCH -> R.string.alternative_empty
                        MatchFailure.TIMEOUT -> R.string.alternative_timeout
                        MatchFailure.AUTH -> R.string.alternative_auth
                        MatchFailure.ERROR -> R.string.fuyu_operation_failed
                    }), color = if (result == MatchFailure.NONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    failedCandidate?.let { candidate ->
                        TextButton(onClick = { choose(candidate) }, enabled = !busy) { Text(uiText(R.string.manga_retry)) }
                    }
                }
            }
            if (target == null) {
                item {
                    OutlinedTextField(query, { query = it.take(500) }, singleLine = true,
                        label = { Text(uiText(R.string.action_search)) },
                        trailingIcon = { IconButton(onClick = ::search, enabled = !busy && selected.isNotEmpty()) {
                            Icon(Icons.Default.Search, uiText(R.string.action_search))
                        } }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { chooser = true }) { Text(uiText(R.string.home_sources)) }
                }
                if (failures > 0) item { Text(uiText(R.string.fuyu_partial_failure, failures)) }
                val groups = vm.sources.filter { it.name in searchSources && results[it.name].orEmpty().isNotEmpty() }
                groups.forEach { source ->
                    item(key = "header:" + source.name) {
                        Text(source.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    items(results[source.name].orEmpty().filter {
                        it.source.name != original.source.name || it.id != original.id
                    }, key = { source.name + ":" + it.id }) { manga ->
                        MigrationHeading(manga, vm, null, Modifier.clickable(enabled = !busy) { choose(manga) })
                    }
                }
                if (run > 0 && !searching && groups.isEmpty()) item { Text(uiText(R.string.library_no_results)) }
            } else {
                val destination = target!!
                item {
                    MigrationHeading(destination, vm, uiText(R.string.migration_destination))
                    if (alternatives) Button(onClick = { vm.openAlternative(destination) }, modifier = Modifier.fillMaxWidth()) {
                        Text(uiText(R.string.kt_open_title))
                    }
                    TextButton(onClick = { target = null; numbers = false; error = false }, enabled = !committing) {
                        Text(uiText(R.string.migration_other))
                    }
                    if (sourceBranches.size > 1) MigrationBranches(
                        uiText(R.string.migration_original), sourceBranches, sourceBranch, !committing
                    ) { sourceBranch = it }
                    if (targetBranches.size > 1) MigrationBranches(
                        uiText(R.string.migration_destination), targetBranches, targetBranch, !committing
                    ) { targetBranch = it }
                    if (sourceTranslators.size > 1) MigrationTranslators(
                        uiText(R.string.migration_original), sourceTranslators, sourceTranslator, !committing
                    ) { sourceTranslator = it }
                    if (targetTranslators.size > 1) MigrationTranslators(
                        uiText(R.string.migration_destination), targetTranslators, targetTranslator, !committing
                    ) { targetTranslator = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(uiText(R.string.migration_numbers), Modifier.weight(1f))
                        Switch(numbers, { numbers = it }, enabled = !committing)
                    }
                    Text(uiText(R.string.migration_summary, matches.size, status?.required ?: 0))
                    Text(uiText(R.string.alternative_unmatched, sourceChapters.size - matches.size, targetChapters.size - matches.size),
                        style = MaterialTheme.typography.bodySmall)
                    Text(uiText(R.string.migration_notice), style = MaterialTheme.typography.bodySmall)
                    if (status?.uncertain == true) Text(uiText(R.string.alternative_position_warning), color = MaterialTheme.colorScheme.primary)
                    else if (status?.canMove != true) Text(uiText(R.string.migration_blocked), color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { confirm = 1 }, enabled = !committing, modifier = Modifier.weight(1f)) {
                            Text(uiText(R.string.migration_copy))
                        }
                        FuyuTonalButton(onClick = { confirm = 2 }, enabled = !committing && status?.canMove == true,
                            modifier = Modifier.weight(1f)) { Text(uiText(R.string.migration_move)) }
                    }
                    Text(uiText(R.string.migration_preview), style = MaterialTheme.typography.titleMedium)
                }
                items(matches, key = { it.from.id }) { match ->
                    ListItem(headlineContent = { Text(chapterLabel(match.from)) }, supportingContent = {
                        Text(chapterLabel(match.to) + " · " + uiText(if (match.byNumber) R.string.migration_by_number else R.string.migration_by_title))
                    })
                }
            }
        }
    }
    if (confirm != 0 && target != null) {
        FuyuAlertDialog(onDismissRequest = { confirm = 0 }, title = { Text(uiText(R.string.migration_confirm)) },
            text = { Text(uiText(R.string.migration_notice)) },
            confirmButton = { TextButton(onClick = {
                val destination = target ?: return@TextButton
                val move = confirm == 2
                confirm = 0; committing = true; error = false
                scope.launch {
                    try {
                        vm.migrate(original, destination, matches, move)
                        vm.finishMigration(destination)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = true }
                    finally { committing = false }
                }
            }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { confirm = 0 }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (chooser) {
        var draft by remember { mutableStateOf(selected.toSet()) }
        var filter by remember { mutableStateOf("") }
        FuyuDialog(onDismissRequest = { chooser = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Scaffold(topBar = {
                TopAppBar(title = { AppBarTitle(uiText(R.string.home_sources)) }, navigationIcon = {
                    IconButton(onClick = { chooser = false }) { Icon(Icons.Default.Close, uiText(R.string.action_close)) }
                }, actions = {
                    TextButton(onClick = { selected = draft; chooser = false }) { Text(uiText(R.string.action_apply)) }
                })
            }) { pad ->
                LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                    item { OutlinedTextField(filter, { filter = it }, label = { Text(uiText(R.string.action_search)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth().padding(12.dp)) }
                    vm.sources.filter { it.name in enabledSources && it.title.contains(filter.trim(), true) }.groupBy { it.locale }
                        .entries.sortedBy { sourceRank(it.key) }.forEach { (lang, sources) ->
                            item { SectionTitle(sourceLanguage(lang)) }
                            items(sources, key = { it.name }) { source ->
                                FuyuCheckRow(source.title, source.name in draft) { checked ->
                                    draft = if (checked) draft + source.name else draft - source.name
                                }
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun MigrationHeading(manga: Manga, vm: MangaViewModel, label: String?, modifier: Modifier = Modifier) {
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val display = remember(manga, overrides) { vm.displayManga(manga, overrides) }
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MangaCover(display, vm.coverLoader, Modifier.width(56.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            ItemTitle(display.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            Text(manga.source.name, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MigrationBranches(label: String, branches: List<String?>, selected: String?, enabled: Boolean, onSelect: (String?) -> Unit) {
    Text(label + " · " + uiText(R.string.fuyu_branches), style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        branches.forEach { branch ->
            FilterChip(selected = branch == selected, onClick = { onSelect(branch) }, enabled = enabled,
                label = { Text(branch ?: uiText(R.string.fuyu_default_branch)) })
        }
    }
}

@Composable
private fun MigrationTranslators(label: String, translators: List<Pair<String, Int>>, selected: String, enabled: Boolean, onSelect: (String) -> Unit) {
    Text(label + " · " + uiText(R.string.title_translator), style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        translators.forEach { (name, count) ->
            FilterChip(selected = name == selected, onClick = { onSelect(name) }, enabled = enabled,
                label = { Text("${name.ifBlank { uiText(R.string.title_unknown_translator) }} – $count") })
        }
    }
}
