// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

/** Keeps discovery results while the user visits a manga and returns. */
internal class DiscoveryCache {
    var recommendations by mutableStateOf<List<Manga>>(emptyList())
    var recommendationFailures by mutableIntStateOf(0)
    var recommendationTags by mutableStateOf<Set<String>>(emptySet())
    var externalRecommendations by mutableStateOf<List<ExternalManga>>(emptyList())
    val searchResults = mutableStateMapOf<String, List<Manga>>()
    val searchOffsets = mutableStateMapOf<String, Int>()
    val searchErrors = mutableStateMapOf<String, Boolean>()
    val searchLoading = mutableStateMapOf<String, Boolean>()
    var searchDone by mutableIntStateOf(0)
    var searchFailed by mutableIntStateOf(0)
    var searchKey: Pair<String, List<String>>? = null
    var searchComplete = false

    fun clearSearch() {
        searchResults.clear(); searchOffsets.clear(); searchErrors.clear(); searchLoading.clear(); searchDone = 0; searchFailed = 0; searchKey = null; searchComplete = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuFeed(vm: MangaViewModel, cache: DiscoveryCache, bottomBar: @Composable () -> Unit,
    updateRequest: Int = 0, onSearch: () -> Unit, onSearchTitle: (String) -> Unit) {
    val events by vm.updates.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val busy by vm.checking.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var updateSettings by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var handledUpdate by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(updateRequest) {
        if (updateRequest > handledUpdate) { tab = 0; expanded = false; handledUpdate = updateRequest }
    }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var recommendationSettings by rememberSaveable { mutableStateOf(false) }
    if (recommendationSettings) {
        RecommendationSettings(vm) { recommendationSettings = false; reload++ }
        return
    }
    if (updateSettings) { UpdateSettingsPage(vm) { updateSettings = false }; return }
    BackHandler(enabled = expanded) { expanded = false }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.fuyu_feed)) }, navigationIcon = {
            if (expanded) IconButton(onClick = { expanded = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = {
            IconButton(onClick = { if (tab == 0) vm.checkUpdates() else reload++ }, enabled = !busy && !loading) {
                Icon(Icons.Default.Refresh, uiText(R.string.ui_171))
            }
            if (tab == 0) IconButton(onClick = { updateSettings = true }) {
                Icon(Icons.Default.Settings, uiText(R.string.update_settings))
            }
            if (tab == 1) {
                IconButton(onClick = { recommendationSettings = true }) { Icon(Icons.Default.Settings, uiText(R.string.settings_appearance)) }
                IconButton(onClick = onSearch) { Icon(Icons.Default.Search, uiText(R.string.fuyu_global_search)) }
            }
        })
    }, bottomBar = bottomBar, snackbarHost = { FuyuSnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!expanded) TabRow(selectedTabIndex = tab) {
                Tab(tab == 0, onClick = { tab = 0 }, text = { Text(uiText(R.string.fuyu_updates)) })
                Tab(tab == 1, onClick = { tab = 1 }, text = { Text(uiText(R.string.fuyu_recommendations)) })
            }
            if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (tab == 0) {
                val visible = events.mapNotNull { event -> entries.find { it.key == event.key }?.let { event to it } }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (visible.isEmpty()) item {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(uiText(R.string.fuyu_updates_empty))
                            FuyuTonalButton(onClick = vm::checkUpdates, enabled = !busy) { Text(uiText(R.string.ui_206)) }
                        }
                    }
                    if (visible.isNotEmpty()) {
                        item { FeedHeader(uiText(R.string.fuyu_recent_updates), if (!expanded) ({ expanded = true }) else null) }
                        if (!expanded) item {
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(visible.take(12), key = { it.first.key }) { (_, entry) ->
                                    FeedShelfCard(entry, vm, Modifier.width(110.dp))
                                }
                            }
                        } else items(visible.chunked(3)) { row ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { (_, entry) -> FeedShelfCard(entry, vm, Modifier.weight(1f)) }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        if (expanded) item {
                            TextButton(onClick = vm::clearUpdates, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.action_delete)) }
                        }
                    }
                }
            } else {
                RecommendationContent(vm, cache, reload, expanded, { expanded = true }, { loading = it }, onSearchTitle)
            }
        }
    }
}

@Composable
internal fun FeedHeader(title: String, more: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (more != null) TextButton(onClick = more) { Text(uiText(R.string.fuyu_all)) }
    }
}

@Composable
private fun FeedShelfCard(entry: ShelfEntry, vm: MangaViewModel, modifier: Modifier) {
    Column(modifier.clickable { vm.openSaved(entry) }) {
        ShelfCover(entry, vm, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
        ItemTitle(entry.title, Modifier.padding(top = 4.dp), MaterialTheme.typography.bodySmall, 2, TextOverflow.Ellipsis)
    }
}

@Composable
internal fun DiscoveryCard(manga: Manga, vm: MangaViewModel, modifier: Modifier) {
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val display = remember(manga, overrides) { vm.displayManga(manga, overrides) }
    Column(modifier.clickable { vm.openExternal(manga) }) {
        MangaCover(display, vm.coverLoader, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant))
        ItemTitle(display.title, Modifier.padding(top = 4.dp), MaterialTheme.typography.bodySmall, 2, TextOverflow.Ellipsis)
    }
}

/** Search runs only after submission, with bounded parallel requests and cancellation on leaving. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuGlobalSearch(vm: MangaViewModel, cache: DiscoveryCache, initialQuery: String? = null, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_search", 0) }
    val pinned = remember(context) { context.getSharedPreferences("fuyu_sources", 0).getStringSet("pinned", emptySet()).orEmpty().toSet() }
    var selected by rememberSaveable { mutableStateOf(ArrayList(
        prefs.getStringSet("sources", null)?.toList() ?: vm.sources.filter { it.name in pinned }.map { it.name }.ifEmpty {
            vm.sources.filter { sourceRank(it.locale) == 1 }.take(3).map { it.name }
        })) }
    var history by remember { mutableStateOf(prefs.getString("history", "").orEmpty().split('\n').filter { it.isNotBlank() }) }
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var run by rememberSaveable { mutableIntStateOf(0) }
    var chooser by rememberSaveable { mutableStateOf(false) }
    var linkError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit(value: String = query) {
        val term = value.trim().take(500)
        if (term.isBlank()) return
        query = term
        history = (listOf(term) + history.filterNot { it.equals(term, true) }).take(30)
        prefs.edit().putString("history", history.joinToString("\n")).apply()
        if (term.startsWith("https://", true) || term.startsWith("http://", true)) {
            scope.launch {
                try { val manga = vm.resolveLink(term); if (manga != null) vm.openExternal(manga) else linkError = true }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { linkError = true }
            }
        } else if (selected.isNotEmpty()) { submitted = term; run++ }
    }
    LaunchedEffect(initialQuery) { initialQuery?.let { submit(it) } }
    val currentSources = remember(run) { vm.sources.filter { it.name in selected } }
    suspend fun load(source: org.koitharu.kotatsu.parsers.model.ParserMangaSource, append: Boolean) {
        val id = source.name
        if (cache.searchLoading[id] == true) return
        cache.searchLoading[id] = true
        cache.searchErrors.remove(id)
        val offset = if (append) cache.searchOffsets[id] ?: 0 else 0
        try {
            val page = vm.searchPage(source, submitted, offset)
            val old = if (append) cache.searchResults[id].orEmpty() else emptyList()
            val normalized = submitted.lowercase(java.util.Locale.ROOT)
            cache.searchResults[id] = (old + page).distinctBy { it.id }.sortedWith(
                compareBy<Manga> { when {
                    it.title.equals(normalized, true) -> 0
                    it.title.startsWith(normalized, true) -> 1
                    it.title.contains(normalized, true) -> 2
                    else -> 3
                } }.thenBy { it.title.lowercase(java.util.Locale.ROOT) })
            cache.searchOffsets[id] = if (cache.searchResults[id].orEmpty().size == old.size) -1 else offset + page.size
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { cache.searchErrors[id] = true; cache.searchOffsets[id] = offset }
        finally { cache.searchLoading.remove(id) }
    }
    LaunchedEffect(run) {
        if (run == 0 || submitted.isBlank()) return@LaunchedEffect
        val key = submitted to currentSources.map { it.name }
        if (cache.searchKey == key && cache.searchComplete) return@LaunchedEffect
        cache.clearSearch()
        cache.searchKey = key
        val semaphore = Semaphore(4)
        coroutineScope {
            currentSources.forEach { source -> launch {
                semaphore.withPermit { load(source, false); cache.searchDone++ }
            } }
        }
        cache.searchComplete = true
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.fuyu_global_search)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = { IconButton(onClick = { chooser = true }) { Icon(Icons.Default.FilterList, uiText(R.string.home_sources)) } })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text(uiText(R.string.action_search)) },
                    trailingIcon = { IconButton(onClick = { submit() }) { Icon(Icons.Default.Search, uiText(R.string.action_search)) } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { submit() }))
            }
            if (run == 0 && history.isNotEmpty()) {
                item { FeedHeader(uiText(R.string.search_recent)) }
                items(history) { term -> ListItem(headlineContent = { Text(term) }, modifier = Modifier.clickable { submit(term) }) }
                item { TextButton(onClick = { history = emptyList(); prefs.edit().remove("history").apply() }) {
                    Text(uiText(R.string.search_clear_history)) } }
            }
            if (run > 0 && cache.searchDone < currentSources.size) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (run > 0) currentSources.forEach { source ->
                val results = cache.searchResults[source.name].orEmpty()
                val failed = cache.searchErrors[source.name] == true
                val loading = cache.searchLoading[source.name] == true
                if (results.isNotEmpty() || failed || loading) {
                    item(key = "h:${source.name}") {
                        FeedHeader(source.title, if (!loading && (failed || (cache.searchOffsets[source.name] ?: -1) >= 0))
                            ({ scope.launch { load(source, !failed && results.isNotEmpty()) }; Unit }) else null)
                    }
                    if (results.isNotEmpty()) item(key = "r:${source.name}") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(results, key = { it.id }) { manga -> DiscoveryCard(manga, vm, Modifier.width(110.dp)) }
                        }
                    }
                    item(key = "more:${source.name}") {
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (failed || (cache.searchOffsets[source.name] ?: -1) >= 0)
                            TextButton(onClick = { scope.launch { load(source, results.isNotEmpty()) } }) {
                                Text(uiText(if (failed) R.string.catalog_retry else R.string.search_more))
                            }
                    }
                }
            }
            if (run > 0 && cache.searchDone == currentSources.size && cache.searchResults.values.all { it.isEmpty() } && cache.searchErrors.isEmpty())
                item { Text(uiText(R.string.library_no_results), Modifier.padding(16.dp)) }
        }
    }
    if (linkError) FuyuAlertDialog(onDismissRequest = { linkError = false }, title = { Text(uiText(R.string.link_unresolved)) },
        confirmButton = { TextButton(onClick = { linkError = false }) { Text(uiText(R.string.action_close)) } })
    if (chooser) {
        var draft by remember { mutableStateOf(selected.toSet()) }
        FuyuDialog(onDismissRequest = { chooser = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Scaffold(topBar = {
                TopAppBar(title = { Text(uiText(R.string.home_sources)) }, navigationIcon = {
                    IconButton(onClick = { chooser = false }) { Icon(Icons.Default.Close, uiText(R.string.action_close)) }
                }, actions = { TextButton(onClick = {
                    selected = ArrayList(draft); prefs.edit().putStringSet("sources", draft).apply(); chooser = false
                }) { Text(uiText(R.string.action_apply)) } })
            }) { pad ->
                LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                    vm.sources.groupBy { it.locale }.entries.sortedBy { sourceRank(it.key) }.forEach { (lang, sources) ->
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
