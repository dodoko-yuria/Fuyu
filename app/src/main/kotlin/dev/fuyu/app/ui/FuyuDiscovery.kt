// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import dev.fuyu.app.data.roomPreferences

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

/** Keeps discovery results while the user visits a manga and returns. */
internal class DiscoveryCache {
    var recommendations by mutableStateOf<List<Manga>>(emptyList())
    var recommendationFailures by mutableIntStateOf(0)
    var recommendationTags by mutableStateOf<Set<String>>(emptySet())
    var recommendationEvidence by mutableStateOf<List<ReadingEvidence>>(emptyList())
    var externalRecommendations by mutableStateOf<List<ExternalManga>>(emptyList())
    val sourceFilters = mutableStateMapOf<String, CatalogPreferences>()
    val searchResults = mutableStateMapOf<String, List<Manga>>()
    val searchOffsets = mutableStateMapOf<String, Int>()
    val searchErrors = mutableStateMapOf<String, Boolean>()
    val searchLoading = mutableStateMapOf<String, Boolean>()
    var searchDone by mutableIntStateOf(0)
    var searchFailed by mutableIntStateOf(0)
    var searchKey: Pair<String, List<String>>? = null
    var searchComplete = false
    var searchGeneration = 0

    fun clearSearch() {
        searchGeneration++
        searchResults.clear(); searchOffsets.clear(); searchErrors.clear(); searchLoading.clear(); searchDone = 0; searchFailed = 0; searchKey = null; searchComplete = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuFeed(vm: MangaViewModel, cache: DiscoveryCache, root: @Composable (content: @Composable () -> Unit) -> Unit,
    updateRequest: Int = 0, onSearch: () -> Unit, onSearchTitle: (String) -> Unit) {
    val events by vm.updates.collectAsStateWithLifecycle()
    val staleKeys by vm.staleTracks.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val busy by vm.checking.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var updateSettings by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var handledUpdate by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(updateRequest) {
        if (updateRequest > handledUpdate) { tab = 0; expanded = null; handledUpdate = updateRequest }
    }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(1) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var recommendationSettings by rememberSaveable { mutableStateOf(false) }
    if (recommendationSettings) {
        RecommendationSettings(vm) { recommendationSettings = false; reload++ }
        return
    }
    if (updateSettings) { UpdateSettingsPage(vm) { updateSettings = false }; return }
    BackHandler(enabled = expanded != null) { expanded = null }
    fun switchTab(next: Int) { tab = next; expanded = null }
    root {
    Scaffold(topBar = {
        TopAppBar(title = { AppBarTitle(uiText(R.string.fuyu_feed)) }, navigationIcon = {
            if (expanded != null) IconButton(onClick = { expanded = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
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
    }, snackbarHost = { FuyuSnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab, divider = {}) {
                Tab(tab == 0, onClick = { switchTab(0) }, text = { Text(uiText(R.string.fuyu_updates)) })
                Tab(tab == 1, onClick = { switchTab(1) }, text = { Text(uiText(R.string.fuyu_recommendations)) })
            }
            if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (tab == 0) {
                val visible = events.mapNotNull { event -> entries.find { it.key == event.key }?.let { event to it } }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val stale = entries.filter { it.favorite && it.key in staleKeys }
                    if (stale.isNotEmpty()) {
                        item { FeedHeader(uiText(R.string.stale_title)) }
                        items(stale, key = { "stale:" + it.key }) { entry ->
                            ListItem(headlineContent = { Text(entry.title) },
                                supportingContent = { Text(uiText(R.string.stale_hint)) },
                                leadingContent = { ShelfCover(entry, vm, Modifier.width(48.dp).height(72.dp)) },
                                trailingContent = { TextButton(onClick = { vm.openStaleAlternative(entry) }) { Text(uiText(R.string.kt_find_alternatives)) } })
                        }
                    }
                    if (visible.isEmpty() && stale.isEmpty()) item {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(uiText(R.string.fuyu_updates_empty))
                            FuyuTonalButton(onClick = vm::checkUpdates, enabled = !busy) { Text(uiText(R.string.ui_206)) }
                        }
                    }
                    if (visible.isNotEmpty()) {
                        item { FeedHeader(uiText(R.string.fuyu_recent_updates), if (expanded == null) ({ expanded = "updates" }) else null) }
                        if (expanded == null) item {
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
                        if (expanded == null) {
                            val days = visible.groupBy { eventDay(it.first.time) }
                            days.forEach { (day, rows) ->
                                item(key = "day:$day") { FeedHeader(day) }
                                items(rows, key = { "event:" + it.first.key }) { (event, entry) ->
                                    ListItem(headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = { Text(uiText(R.string.fuyu_chapters_count, event.count),
                                            color = MaterialTheme.colorScheme.primary) },
                                        leadingContent = { ShelfCover(entry, vm, Modifier.width(48.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) },
                                        modifier = Modifier.clickable { vm.openSaved(entry) })
                                }
                            }
                        } else item {
                            TextButton(onClick = vm::clearUpdates, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.action_delete)) }
                        }
                    }
                }
            } else {
                RecommendationContent(vm, cache, reload, expanded, { expanded = it }, { loading = it }, onSearchTitle)
            }
        }
    }
    }

}

private fun eventDay(time: Long): String {
    val locale = java.util.Locale.getDefault()
    return java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, locale).format(java.util.Date(time))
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

private fun LazyListScope.localSearchSection(id: String, title: String, entries: List<ShelfEntry>, vm: MangaViewModel,
    expanded: Boolean, onExpand: () -> Unit) {
    if (!expanded) {
        item(key = "heading:$id") { FeedHeader(title, onExpand) }
        item(key = "cards:$id") {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(entries.take(12), key = { it.key }) { FeedShelfCard(it, vm, Modifier.width(110.dp)) }
            }
        }
    } else {
        item(key = "heading:$id") { FeedHeader(title) }
        items(entries.chunked(3), key = { "row:$id:" + it.first().key }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { FeedShelfCard(it, vm, Modifier.weight(1f)) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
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

/** The draft stays separate from the submitted query and its cached results. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuGlobalSearch(vm: MangaViewModel, cache: DiscoveryCache, initialQuery: String? = null, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.roomPreferences("fuyu_search") }
    val enabledSources by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf(ArrayList(vm.sourceSelection.searchNames())) }
    val historyStore = remember(context) { SearchHistory(context) }
    var history by remember { mutableStateOf(historyStore.list(null)) }
    var deleteQuery by remember { mutableStateOf<String?>(null) }
    var clearHistory by remember { mutableStateOf(false) }
    var genreSource by rememberSaveable { mutableStateOf<String?>(null) }
    var input by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var submittedAuthor by rememberSaveable { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var filterSource by rememberSaveable { mutableStateOf<String?>(null) }
    var submitted by rememberSaveable { mutableStateOf("") }
    var linkTerm by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(true) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var run by rememberSaveable { mutableIntStateOf(0) }
    var chooser by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var linkError by remember { mutableStateOf(false) }
    var linkBusy by remember { mutableStateOf(false) }
    var linkJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val entries by vm.entries.collectAsStateWithLifecycle()
    fun beginEditing() {
        linkJob?.cancel()
        linkBusy = false
        editing = true
    }
    fun submit(value: String = input, record: Boolean = true) {
        val term = value.trim().take(2048)
        if (term.isBlank() && author.isBlank()) return
        linkJob?.cancel()
        input = term
        genreSource = null
        editing = false
        expanded = null
        focusManager.clearFocus()
        if (record && term.isNotBlank()) {
            historyStore.record(null, term)
            history = historyStore.list(null)
        }
        submittedAuthor = author.trim()
        if (submittedAuthor.isEmpty() && (term.startsWith("https://", true) || term.startsWith("http://", true))) {
            linkTerm = term
            linkBusy = true
            linkJob = scope.launch {
                try {
                    val manga = vm.resolveLink(term)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (manga != null) vm.openExternal(manga) else linkError = true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { linkError = true }
                finally { linkBusy = false }
            }
        } else {
            linkTerm = ""
            submitted = term
            run++
        }
    }
    fun back() {
        when {
            expanded != null -> expanded = null
            editing && (submitted.isNotBlank() || linkTerm.isNotBlank()) -> {
                editing = false
                input = linkTerm.ifBlank { submitted }
                focusManager.clearFocus()
            }
            else -> { linkJob?.cancel(); onBack() }
        }
    }
    BackHandler(enabled = expanded != null || (editing && (submitted.isNotBlank() || linkTerm.isNotBlank()))) { back() }
    LaunchedEffect(initialQuery) {
        if (!initialQuery.isNullOrBlank() && submitted.isBlank() && linkTerm.isBlank()) submit(initialQuery, record = false)
    }
    val sources = remember(run, selected, enabledSources, submittedAuthor, submitted, genreSource) {
        vm.sources.filter { it.name in selected && it.name in enabledSources && (genreSource == null || it.name == genreSource) &&
            (submittedAuthor.isBlank() || vm.supportsAuthor(it, submitted.isNotBlank())) }
    }
    suspend fun load(source: ParserMangaSource, append: Boolean, term: String, generation: Int) {
        val id = source.name
        if (generation != cache.searchGeneration || cache.searchLoading[id] == true) return
        cache.searchLoading[id] = true
        cache.searchErrors.remove(id)
        val offset = if (append) cache.searchOffsets[id] ?: 0 else 0
        try {
            val filters = (cache.sourceFilters[id] ?: CatalogPreferences()).let {
                if (submittedAuthor.isNotBlank()) it.copy(author = submittedAuthor) else it
            }
            val page = vm.searchPage(source, term, offset, filters)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (generation != cache.searchGeneration) return
            val old = if (append) cache.searchResults[id].orEmpty() else emptyList()
            val normalized = term.lowercase(java.util.Locale.ROOT)
            val result = (old + page).distinctBy { it.id }.sortedWith(
                compareBy<Manga> { when {
                    it.title.equals(normalized, true) -> 0
                    it.title.startsWith(normalized, true) -> 1
                    it.title.contains(normalized, true) -> 2
                    else -> 3
                } }.thenBy { it.title.lowercase(java.util.Locale.ROOT) })
            cache.searchResults[id] = result
            cache.searchOffsets[id] = if (result.size == old.size) -1 else offset + page.size
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (generation == cache.searchGeneration) { cache.searchErrors[id] = true; cache.searchOffsets[id] = offset }
        } finally {
            if (generation == cache.searchGeneration) cache.searchLoading.remove(id)
        }
    }
    LaunchedEffect(run) {
        if (run == 0 || (submitted.isBlank() && submittedAuthor.isBlank() && genreSource == null)) return@LaunchedEffect
        val term = submitted
        val key = (term + "\u0000" + submittedAuthor + "\u0000" + cache.sourceFilters.toSortedMap().toString()) to sources.map { it.name }
        if (cache.searchKey == key && cache.searchComplete) return@LaunchedEffect
        if (cache.searchKey != key) {
            cache.clearSearch()
            cache.searchKey = key
        }
        val generation = cache.searchGeneration
        val completed = cache.searchOffsets.keys + cache.searchErrors.keys
        cache.searchDone = sources.count { it.name in completed }
        val semaphore = Semaphore(4)
        coroutineScope {
            sources.filterNot { it.name in completed }.forEach { source -> launch {
                semaphore.withPermit {
                    load(source, false, term, generation)
                    if (generation == cache.searchGeneration) cache.searchDone++
                }
            } }
        }
        if (generation == cache.searchGeneration) cache.searchComplete = true
    }
    Scaffold(topBar = {
        TopAppBar(
            title = {
                if (editing) TextField(
                    value = input, onValueChange = { input = it.take(2048) }, singleLine = true,
                    placeholder = { Text(uiText(R.string.search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                ) else Column(Modifier.clickable { beginEditing() }) {
                    Text(when (expanded) {
                        "local:history" -> uiText(R.string.ui_109)
                        "local:library" -> uiText(R.string.ui_205)
                        else -> expanded?.let { id -> sources.find { it.name == id }?.title } ?: linkTerm.ifBlank { submitted.ifBlank { submittedAuthor } }
                    },
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(uiText(R.string.search_results), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
            actions = {
                if (editing) {
                    if (input.isNotBlank()) IconButton(onClick = { input = "" }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) }
                    IconButton(onClick = { submit() }, enabled = input.isNotBlank() || author.isNotBlank()) { Icon(Icons.Default.Search, uiText(R.string.action_search)) }
                } else IconButton(onClick = { beginEditing() }) { Icon(Icons.Default.Search, uiText(R.string.action_search)) }
                IconButton(onClick = { chooser = true }) { Icon(Icons.Default.FilterList, uiText(R.string.home_sources)) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                    FuyuDropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(uiText(R.string.kt_search_filters)) }, onClick = { menu = false; advanced = true })
                        DropdownMenuItem(text = { Text(uiText(R.string.search_clear_history)) }, enabled = history.isNotEmpty(),
                            onClick = { clearHistory = true; menu = false })
                    }
                }
            },
        )
    }) { pad ->
        if (editing) {
            LaunchedEffect(Unit) { focus.requestFocus() }
            val term = input.trim().take(500)
            val suggestions = remember(entries, term) {
                if (term.isBlank()) emptyList() else entries.filter { it.title.contains(term, true) }
                    .sortedWith(compareByDescending<ShelfEntry> { it.favorite }.thenByDescending { it.lastRead }).take(8)
            }
            val recent = remember(history, term) { history.filter { term.isBlank() || searchIdentity(it).contains(searchIdentity(term)) } }
            val authors = remember(entries, term) {
                if (term.isBlank()) emptyList() else entries.flatMap { it.authors }.filter { it.contains(term, true) }
                    .distinctBy(::searchIdentity).take(6)
            }
            val genres = remember(cache.searchResults.toMap(), term) {
                if (term.isBlank()) emptyList() else cache.searchResults.toMap().flatMap { (source, manga) ->
                    manga.flatMap { it.tags }.filter { it.title.contains(term, true) }.map { Triple(source, it.key, it.title) }
                }.distinct().take(6)
            }
            LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                if (suggestions.isNotEmpty()) item { SectionTitle(uiText(R.string.search_local_suggestions)) }
                items(suggestions, key = { "local:" + it.key }) { entry ->
                    ListItem(
                        headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(uiText(if (entry.favorite) R.string.ui_205 else R.string.ui_109)) },
                        leadingContent = { ShelfCover(entry, vm, Modifier.width(36.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp))) },
                        trailingContent = { IconButton(onClick = { input = entry.title }) { Icon(Icons.Default.NorthWest, uiText(R.string.search_reuse)) } },
                        modifier = Modifier.clickable { if (!vm.openSaved(entry)) linkError = true },
                    )
                }
                if (authors.isNotEmpty()) item { SectionTitle(uiText(R.string.catalog_author)) }
                items(authors, key = { "author:$it" }) { name ->
                    ListItem(headlineContent = { Text(name) }, supportingContent = { Text(uiText(R.string.catalog_author)) },
                        leadingContent = { Icon(Icons.Default.Person, null) }, modifier = Modifier.clickable {
                            author = name; input = ""; submit("", record = false)
                        })
                }
                if (genres.isNotEmpty()) item { SectionTitle(uiText(R.string.catalog_tags)) }
                items(genres, key = { "genre:${it.first}:${it.second}" }) { (source, key, title) ->
                    ListItem(headlineContent = { Text(title) }, supportingContent = {
                        Text(vm.sources.find { it.name == source }?.title ?: source)
                    }, leadingContent = { Icon(Icons.Default.Category, null) }, modifier = Modifier.clickable {
                        if (source in enabledSources && source in selected) {
                            cache.sourceFilters[source] = (cache.sourceFilters[source] ?: CatalogPreferences()).copy(tags = setOf(key))
                            genreSource = source; submitted = ""; submittedAuthor = ""; author = ""; input = ""
                            editing = false; expanded = source; focusManager.clearFocus(); run++
                        }
                    })
                }
                items(recent, key = { "recent:" + it }) { term ->
                    ListItem(headlineContent = { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Icon(Icons.Default.History, null) },
                        trailingContent = { IconButton(onClick = { deleteQuery = term }) { Icon(Icons.Default.Close, uiText(R.string.action_delete)) } },
                        modifier = Modifier.clickable { submit(term) })
                }
            }
        } else if (linkTerm.isNotBlank()) {
            Column(Modifier.padding(pad).fillMaxSize().padding(16.dp)) {
                if (linkBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (linkError) TextButton(onClick = { submit(linkTerm) }) { Text(uiText(R.string.catalog_retry)) }
            }
        } else {
            val selectedSource = expanded?.let { id -> sources.find { it.name == id } }
            val matches = remember(entries, submitted) {
                if (submitted.isBlank()) emptyList() else entries.filter { it.title.contains(submitted, true) }
            }
            val localHistory = matches.filter { it.lastRead > 0 }.sortedByDescending { it.lastRead }
            val localLibrary = matches.filter { it.favorite }.sortedByDescending { it.addedAt }
            val localExpanded = expanded == "local:history" || expanded == "local:library"
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if ((expanded == null || expanded == "local:history") && localHistory.isNotEmpty()) {
                    localSearchSection("history", uiText(R.string.ui_109), localHistory, vm, expanded != null) { expanded = "local:history" }
                }
                if ((expanded == null || expanded == "local:library") && localLibrary.isNotEmpty()) {
                    localSearchSection("library", uiText(R.string.ui_205), localLibrary, vm, expanded != null) { expanded = "local:library" }
                }
                if (localExpanded) return@LazyColumn
                if (cache.searchDone < sources.size) item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val progress = cache.searchDone.toFloat() / sources.size.coerceAtLeast(1)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${cache.searchDone} / ${sources.size}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                val groups = if (selectedSource == null) sources.filter {
                    cache.searchResults[it.name].orEmpty().isNotEmpty() || cache.searchErrors[it.name] == true ||
                        cache.searchLoading[it.name] == true
                } else listOf(selectedSource)
                groups.forEach { source ->
                    val results = cache.searchResults[source.name].orEmpty()
                    val failed = cache.searchErrors[source.name] == true
                    val loading = cache.searchLoading[source.name] == true
                    item(key = "h:${source.name}") {
                        FeedHeader(source.title, if (selectedSource == null && results.isNotEmpty()) ({ expanded = source.name }) else null)
                    }
                    if (selectedSource == null && results.isNotEmpty()) item(key = "r:${source.name}") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(results.take(12), key = { it.id }) { manga -> DiscoveryCard(manga, vm, Modifier.width(110.dp)) }
                        }
                    }
                    if (selectedSource != null) items(results.chunked(3), key = { "row:" + it.first().id }) { row ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { manga -> DiscoveryCard(manga, vm, Modifier.weight(1f)) }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (loading) item(key = "p:${source.name}") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
                    else if (failed || (selectedSource != null && (cache.searchOffsets[source.name] ?: -1) >= 0)) item(key = "m:${source.name}") {
                        TextButton(onClick = { scope.launch { load(source, results.isNotEmpty(), submitted, cache.searchGeneration) } },
                            modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(uiText(if (failed) R.string.catalog_retry else R.string.search_more))
                        }
                    }
                }
                if (localHistory.isEmpty() && localLibrary.isEmpty() && cache.searchDone == sources.size &&
                    cache.searchResults.values.all { it.isEmpty() } && cache.searchErrors.isEmpty())
                    item { Text(uiText(R.string.library_no_results), Modifier.padding(16.dp)) }
            }
        }
    }
    if (deleteQuery != null || clearHistory) FuyuAlertDialog(
        onDismissRequest = { deleteQuery = null; clearHistory = false },
        title = { Text(uiText(if (clearHistory) R.string.search_clear_history else R.string.action_delete)) },
        text = { Text(deleteQuery ?: uiText(R.string.search_global_history)) },
        confirmButton = { TextButton(onClick = {
            if (clearHistory) historyStore.clear(null) else deleteQuery?.let { historyStore.remove(null, it) }
            history = historyStore.list(null); deleteQuery = null; clearHistory = false
        }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { deleteQuery = null; clearHistory = false }) { Text(uiText(R.string.action_cancel)) } })
    if (linkError) FuyuAlertDialog(onDismissRequest = { linkError = false }, title = { Text(uiText(R.string.link_unresolved)) },
        confirmButton = { TextButton(onClick = { linkError = false }) { Text(uiText(R.string.action_close)) } })
    if (advanced) {
        val authorSources = remember(selected, enabledSources) {
            vm.sources.filter { it.name in selected && it.name in enabledSources && vm.supportsAuthor(it, false) }
        }
        FuyuAlertDialog(onDismissRequest = { advanced = false }, title = { Text(uiText(R.string.kt_search_filters)) },
            text = { Column {
                if (authorSources.isNotEmpty()) OutlinedTextField(author, { author = it.take(200) },
                    label = { Text(uiText(R.string.catalog_author)) }, singleLine = true)
                TextButton(onClick = { advanced = false; filterSource = "choose" }) { Text(uiText(R.string.kt_source_filters)) }
            } }, confirmButton = { TextButton(onClick = { advanced = false; submit(input) }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { advanced = false }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (filterSource == "choose") {
        FuyuAlertDialog(onDismissRequest = { filterSource = null }, title = { Text(uiText(R.string.home_sources)) },
            text = { androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(vm.sources.filter { it.name in selected && it.name in enabledSources }, key = { it.name }) { source ->
                    TextButton(onClick = { filterSource = source.name }) { Text(source.title) }
                }
            } }, confirmButton = { TextButton(onClick = { filterSource = null }) { Text(uiText(R.string.action_close)) } })
    } else filterSource?.let { name ->
        val source = vm.sources.find { it.name == name }
        if (source != null) CatalogFiltersDialog(source, vm, cache.sourceFilters[name] ?: CatalogPreferences(), emptyList(),
            { filterSource = null }) { filters ->
            cache.sourceFilters[name] = filters
            filterSource = null
            if (submitted.isNotBlank() || submittedAuthor.isNotBlank()) { expanded = null; run++ }
        }
    }
    if (chooser) {
        var draft by remember { mutableStateOf(selected.toSet()) }
        FuyuDialog(onDismissRequest = { chooser = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Scaffold(topBar = {
                TopAppBar(title = { AppBarTitle(uiText(R.string.home_sources)) }, navigationIcon = {
                    IconButton(onClick = { chooser = false }) { Icon(Icons.Default.Close, uiText(R.string.action_close)) }
                }, actions = { TextButton(onClick = {
                    if (selected.toSet() != draft) {
                        selected = ArrayList(draft)
                        prefs.edit().putStringSet("sources", draft).apply()
                        if (submitted.isNotBlank() || submittedAuthor.isNotBlank()) { expanded = null; run++ }
                    }
                    chooser = false
                }) { Text(uiText(R.string.action_apply)) } })
            }) { pad ->
                LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                    vm.sources.filter { it.name in enabledSources }.groupBy { it.locale }.entries.sortedBy { sourceRank(it.key) }.forEach { (lang, list) ->
                        item { SectionTitle(sourceLanguage(lang)) }
                        items(list, key = { it.name }) { source ->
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
