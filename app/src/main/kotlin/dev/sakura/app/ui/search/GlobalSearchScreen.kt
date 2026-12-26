package dev.sakura.app.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.NorthWest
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.*
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.HeartBadge
import dev.sakura.app.ui.FinishedBadge
import dev.sakura.app.ui.coverModel
import dev.sakura.app.uiText
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import dev.sakura.plugin.PluginIndexEntry
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import org.koin.androidx.compose.koinViewModel

internal data class SearchCard(val pid: String, val path: String, val title: String, val cover: String?,
    val headers: Map<String, String>, val custom: String? = null, val favorite: Boolean = false,
    val unread: Int = 0, val finished: Boolean = false)
internal data class LocalSearchResults(val query: String = "", val history: List<SearchCard> = emptyList(), val library: List<SearchCard> = emptyList())

internal data class LinkSearchState(
    val term: String = "",
    val busy: Boolean = false,
    val installed: List<PluginIndexEntry> = emptyList(),
    val available: List<PluginIndexEntry> = emptyList(),
    val error: String? = null,
    val result: LinkMatch? = null,
    val navigate: Boolean = false,
)

internal class GlobalSearchViewModel(
    private val handle: androidx.lifecycle.SavedStateHandle,
    repo: PluginRepository, history: HistoryRepository, library: LibraryRepository,
    overrides: OverridesRepository, private val queries: SearchHistory,
    private val linkResolver: NovelLinkResolver, sourcePrefs: SourcePrefs, reading: dev.sakura.app.data.ReadingCounts,
) : ViewModel() {
    val search = MultiSourceSearch(repo, viewModelScope, pinnedIds = { sourcePrefs.pinned.value }, pageLoaded = { id, page ->
        val pages = handle.get<android.os.Bundle>("sourcePages")?.let { android.os.Bundle(it) } ?: android.os.Bundle()
        pages.putInt(id, page)
        handle["sourcePages"] = pages
    })
    val state = search.state
    val recent = queries.queries
    private val draft = MutableStateFlow<String?>(null)
    fun setDraft(value: String?) { draft.value = value?.trim()?.take(500) }
    private val localQuery = combine(state.map { it.query }.distinctUntilChanged(), draft) { submitted, typed ->
        typed ?: submitted
    }.distinctUntilChanged()
    val local = combine(localQuery, history.state, library.contents, overrides.state, reading.counts) { term, h, lib, ov, counts ->
        if (term.isBlank() || term.startsWith("http://", true) || term.startsWith("https://", true)) LocalSearchResults(query = term) else {
            val relevance = SearchRelevance(term)
            val favorites = lib.items.mapTo(HashSet()) { libraryKey(it.pluginId, it.path) }
            fun card(pid: String, path: String, name: String, cover: String?, headers: Map<String, String>, count: Int): SearchCard {
                val key = libraryKey(pid, path)
                val custom = ov[key]
                val progress = counts[key] ?: dev.sakura.app.data.ChapterProgress(count, lib.read[key].orEmpty().size)
                val unread = progress.unread
                return SearchCard(pid, path, custom?.title ?: name, cover, headers, custom?.coverFile, key in favorites, unread, progress.finished)
            }
            LocalSearchResults(
                term,
                h.asSequence().filter { relevance.matches(it.name) || ov[libraryKey(it.pluginId, it.path)]?.title?.let(relevance::matches) == true || it.chapterName.contains(term, true) }
                    .map { card(it.pluginId, it.path, it.name, it.cover, it.imageHeaders, it.chapterCount) }
                    .distinctBy { libraryKey(it.pid, it.path) }.map { it to relevance.score(it.title) }
                    .sortedBy { it.second }.map { it.first }.toList(),
                lib.items.asSequence().filter { relevance.matches(it.name) || ov[libraryKey(it.pluginId, it.path)]?.title?.let(relevance::matches) == true }
                    .map { card(it.pluginId, it.path, it.name, it.cover, it.imageHeaders, it.chapterCount) }
                    .distinctBy { libraryKey(it.pid, it.path) }.map { it to relevance.score(it.title) }
                    .sortedBy { it.second }.map { it.first }.toList(),
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocalSearchResults())

    private val _link = MutableStateFlow(LinkSearchState())
    val link = _link.asStateFlow()
    private var linkJob: Job? = null
    fun clearLink() {
        linkJob?.cancel()
        _link.value = LinkSearchState()
    }
    fun submit(term: String, automaticNavigation: Boolean = true) {
        val savedPages = if (!automaticNavigation) handle.get<android.os.Bundle>("sourcePages")?.let { pages ->
            pages.keySet().associateWith { pages.getInt(it).coerceIn(1, 500) }
        }.orEmpty() else emptyMap()
        if (automaticNavigation) handle.remove<android.os.Bundle>("sourcePages")
        handle["submittedQuery"] = term
        clearLink()
        setDraft(null)
        if (!term.startsWith("http://", true) && !term.startsWith("https://", true)) {
            queries.record(term.take(500))
            search.submit(term.take(500), restorePages = savedPages)
            return
        }
        search.clear()
        _link.value = LinkSearchState(term = term, busy = true)
        val url = NovelLinkResolver.parse(term)
        if (url == null) {
            _link.value = LinkSearchState(term = term, error = uiText(R.string.link_invalid))
            return
        }
        linkJob = viewModelScope.launch {
            try {
                val matches = linkResolver.sources(url)
                ensureActive()
                val installed = matches.installed
                _link.value = LinkSearchState(term = term, installed = installed, available = matches.available)
                if (installed.size == 1) resolveSource(installed.single(), false, automaticNavigation)
                else if (installed.isEmpty() && matches.available.isEmpty()) {
                    _link.value = LinkSearchState(term = term, error = uiText(if (matches.failedIndexes) R.string.link_index_failed else R.string.link_no_source))
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _link.value = LinkSearchState(term = term, error = uiText(R.string.link_failed)) }
        }
    }

    fun resolveSource(entry: PluginIndexEntry, install: Boolean, automaticNavigation: Boolean = true) {
        val before = _link.value
        val url = NovelLinkResolver.parse(before.term) ?: return
        if (entry !in (if (install) before.available else before.installed)) return
        linkJob?.cancel()
        _link.value = before.copy(busy = true, error = null, result = null, navigate = false)
        linkJob = viewModelScope.launch {
            try {
                if (install) linkResolver.install(entry, url)
                val result = linkResolver.resolve(entry, url)
                ensureActive()
                _link.value = before.copy(busy = false, result = result, navigate = result != null && automaticNavigation,
                    error = if (result == null) uiText(R.string.link_failed) else null)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _link.value = before.copy(busy = false, error = uiText(R.string.link_failed)) }
        }
    }
    fun consumeLinkNavigation() { _link.value = _link.value.copy(navigate = false) }
    fun beginEditing() {
        linkJob?.cancel()
        _link.value = _link.value.copy(busy = false, navigate = false)
    }
    fun clearHistory() = queries.clear()

    init {
        handle.get<String>("submittedQuery")?.takeIf { it.isNotBlank() }?.let { submit(it, automaticNavigation = false) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlobalSearchScreen(onBack: () -> Unit, onNovel: (String, String) -> Unit, initialQuery: String = "", vm: GlobalSearchViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    var installSource by remember { mutableStateOf<PluginIndexEntry?>(null) }
    val localSnapshot by vm.local.collectAsStateWithLifecycle()
    val local = localSnapshot.takeIf { it.query == state.query } ?: LocalSearchResults()
    var input by rememberSaveable { mutableStateOf(link.term.ifBlank { state.query }) }
    var editing by rememberSaveable { mutableStateOf(state.query.isBlank() && link.term.isBlank()) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(editing, input) { vm.setDraft(if (editing) input else null) }
    fun submit(value: String) {
        val term = value.trim().take(2048)
        if (term.isBlank()) return
        input = term
        editing = false
        expanded = null
        focusManager.clearFocus()
        vm.submit(term)
    }
    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && state.query.isBlank() && link.term.isBlank()) submit(initialQuery)
    }
    LaunchedEffect(link.navigate, link.result) {
        if (!editing && link.navigate) link.result?.let { result ->
            vm.consumeLinkNavigation()
            onNovel(result.pluginId, result.path)
        }
    }
    fun back() {
        if (expanded != null) expanded = null
        else if (editing && (state.query.isNotBlank() || link.term.isNotBlank())) { editing = false; input = link.term.ifBlank { state.query } }
        else { vm.clearLink(); onBack() }
    }
    BackHandler(enabled = expanded != null || link.busy || (editing && (state.query.isNotBlank() || link.term.isNotBlank()))) { back() }
    Scaffold(topBar = {
        TopAppBar(
            title = {
                if (editing) TextField(
                    value = input, onValueChange = { input = it.take(2048) }, singleLine = true,
                    placeholder = { Text(uiText(R.string.link_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit(input) }),
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                ) else Column(Modifier.clickable { vm.beginEditing(); editing = true }) {
                    Text(expanded?.let { id -> state.groups.firstOrNull { it.source.id == id }?.source?.name } ?: link.term.ifBlank { state.query }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(uiText(R.string.global_search_results), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
            actions = {
                if (editing) {
                    if (input.isNotBlank()) IconButton(onClick = { input = "" }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) }
                    IconButton(onClick = { submit(input) }, enabled = input.isNotBlank()) { Icon(Icons.Default.Search, uiText(R.string.global_search)) }
                } else IconButton(onClick = { vm.beginEditing(); editing = true }) { Icon(Icons.Default.Search, uiText(R.string.global_search)) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(uiText(R.string.global_search_clear)) }, enabled = recent.isNotEmpty(),
                            onClick = { vm.clearHistory(); menu = false })
                    }
                }
            },
        )
    }) { pad ->
        if (editing) {
            LaunchedEffect(Unit) { focus.requestFocus() }
            val typed = input.trim().take(500)
            val suggestions = localSnapshot.takeIf { it.query == typed && typed.isNotBlank() }
            val recentMatches = remember(typed, recent) {
                val relevance = SearchRelevance(typed)
                if (typed.isBlank()) recent else recent.filter(relevance::matches)
            }
            LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                suggestions?.let { matches ->
                    val cards = (matches.library + matches.history).distinctBy { libraryKey(it.pid, it.path) }.take(8)
                    if (cards.isNotEmpty()) item(key = "suggestion_header") {
                        Text(uiText(R.string.global_search_local_suggestions), Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall)
                    }
                    items(cards, key = { "suggestion:" + libraryKey(it.pid, it.path) }) { card ->
                        ListItem(
                            headlineContent = { Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(uiText(if (card.favorite) R.string.ui_205 else R.string.ui_109)) },
                            leadingContent = { CoverImage(coverModel(card.custom, card.cover, card.headers), Modifier.width(36.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp))) },
                            trailingContent = { IconButton(onClick = { input = card.title }) { Icon(Icons.Default.NorthWest, uiText(R.string.global_search_reuse)) } },
                            modifier = Modifier.clickable { onNovel(card.pid, card.path) }
                        )
                    }
                }
                items(recentMatches, key = { "recent:" + it }) { term ->
                    ListItem(headlineContent = { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Icon(Icons.Default.History, null) },
                        trailingContent = { IconButton(onClick = { input = term }) { Icon(Icons.Default.NorthWest, uiText(R.string.global_search_reuse)) } },
                        modifier = Modifier.clickable { submit(term) })
                }
            }
        } else if (link.term.isNotBlank()) {
            LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                if (link.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                link.error?.let { message -> item { Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                link.result?.let { result -> item { ListItem(headlineContent = { Text(result.name) }, modifier = Modifier.clickable { onNovel(result.pluginId, result.path) }) } }
                if (!link.busy && link.result == null) {
                    if (link.installed.isNotEmpty()) item { Text(uiText(R.string.link_choose_source), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) }
                    items(link.installed, key = { it.id }) { source -> ListItem(headlineContent = { Text(source.name) }, supportingContent = { Text(source.site) }, modifier = Modifier.clickable { vm.resolveSource(source, false) }) }
                    if (link.available.isNotEmpty()) item { Text(uiText(R.string.link_install_hint), Modifier.padding(16.dp)) }
                    items(link.available, key = { it.id }) { source -> ListItem(headlineContent = { Text(source.name) }, supportingContent = { Text(source.site) }, modifier = Modifier.clickable { installSource = source }) }
                    if (link.error != null) item { TextButton(onClick = { vm.submit(link.term) }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.global_search_retry)) } }
                }
            }
        } else if (state.restoring) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            val selected = expanded?.let { id -> state.groups.firstOrNull { it.source.id == id } }
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (selected == null) {
                    if (local.history.isNotEmpty()) item { SearchSection(uiText(R.string.ui_109), local.history, onNovel) }
                    if (local.library.isNotEmpty()) item { SearchSection(uiText(R.string.ui_205), local.library, onNovel) }
                    if (state.searching) item(key = "search_progress") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (state.listing) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else {
                                val progress = state.completedSources.toFloat() / state.groups.size.coerceAtLeast(1)
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                Text(uiText(R.string.global_search_progress, state.completedSources, state.groups.size),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (state.failed) item { TextButton(onClick = { vm.submit(state.query) }) { Text(uiText(R.string.global_search_retry)) } }
                    if (!state.searching && !state.failed && state.query.isNotBlank() && localSnapshot.query == state.query &&
                        local.history.isEmpty() && local.library.isEmpty() && state.groups.none { it.items.isNotEmpty() }) item {
                        val message = when {
                            state.groups.isEmpty() -> R.string.global_search_no_sources
                            state.groups.any { it.failed } -> R.string.global_search_incomplete
                            else -> R.string.migration_no_results
                        }
                        Text(uiText(message), Modifier.padding(16.dp))
                    }
                }
                val groups = if (selected == null) state.groups.filter { it.items.isNotEmpty() || it.failed } else listOf(selected)
                groups.forEach { group ->
                    item(key = "header:" + group.source.id) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(group.source.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (selected == null && group.items.isNotEmpty()) TextButton(onClick = { expanded = group.source.id }) { Text(uiText(R.string.global_search_all)) }
                        }
                    }
                    if (selected == null && group.items.isNotEmpty()) item(key = "preview:" + group.source.id) {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(group.items.take(12), key = { it.path }) { n ->
                                SearchCover(SearchCard(group.source.id, n.path, n.name, n.cover, group.headers), Modifier.width(110.dp), onNovel)
                            }
                        }
                    }
                    if (selected != null) {
                        items(group.items.chunked(3), key = { "row:" + it.first().path }) { row ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { n -> SearchCover(SearchCard(group.source.id, n.path, n.name, n.cover, group.headers), Modifier.weight(1f), onNovel) }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    if (group.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
                    else if (group.failed) item {
                        TextButton(onClick = { vm.search.more(group.source.id) }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.global_search_retry)) }
                    } else if (group.items.isEmpty()) item {
                        Text(uiText(R.string.migration_no_results), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (selected != null && !group.end) item {
                        TextButton(onClick = { vm.search.more(group.source.id) }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.migration_more)) }
                    }
                }
            }
        }
    }
    installSource?.let { source ->
        dev.sakura.app.ui.SakuraAlertDialog(
            onDismissRequest = { installSource = null },
            title = { Text(uiText(R.string.link_install_title, source.name)) },
            text = { Text(uiText(R.string.link_install_hint)) },
            confirmButton = { TextButton(onClick = { installSource = null; vm.resolveSource(source, true) }) { Text(uiText(R.string.link_install)) } },
            dismissButton = { TextButton(onClick = { installSource = null }) { Text(uiText(R.string.ui_103)) } },
        )
    }

}

@Composable
private fun SearchSection(title: String, cards: List<SearchCard>, onNovel: (String, String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { libraryKey(it.pid, it.path) }) { card -> SearchCover(card, Modifier.width(110.dp), onNovel) }
        }
    }
}

@Composable
private fun SearchCover(card: SearchCard, modifier: Modifier, onNovel: (String, String) -> Unit) {
    Column(modifier.clip(RoundedCornerShape(8.dp)).clickable { onNovel(card.pid, card.path) }) {
        Box {
            CoverImage(coverModel(card.custom, card.cover, card.headers), Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
            if (card.favorite) HeartBadge(Modifier.align(Alignment.TopEnd).padding(4.dp))
            if (card.finished) FinishedBadge(Modifier.align(Alignment.TopStart).padding(4.dp))
            else if (card.unread > 0) Surface(Modifier.align(Alignment.TopStart).padding(4.dp), shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.primary) {
                Text(card.unread.toString(), Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Text(card.title, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}
