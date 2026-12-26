package dev.sakura.app.ui.feed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.*
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.HeartBadge
import dev.sakura.app.ui.coverModel
import dev.sakura.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal data class FeedNovel(val item: LibraryItem, val title: String, val cover: String?, val unread: Int)
internal data class FeedEvent(val event: LibraryUpdate, val novel: FeedNovel)
internal data class RecommendationSections(val all: List<CatalogNovel> = emptyList(),
    val personal: List<CatalogNovel> = emptyList(), val genres: List<String> = emptyList(),
    val catalogs: Set<String> = emptySet(), val adult: Boolean = false)

internal class FeedViewModel(
    private val loader: NovelLoader,
    private val downloads: ChapterDownloads,
    private val library: LibraryRepository,
    private val history: HistoryRepository,
    private val cache: NovelCache,
    private val overrides: OverridesRepository,
    journal: UpdateJournal,
    val updates: UpdatePrefs,
    val preferences: RecommendationPrefs,
    private val catalogs: RecommendationRepository,
    private val availabilityRepository: RecommendationAvailability,
    reading: ReadingCounts,
) : ViewModel() {
    val events = combine(journal.events, library.contents, overrides.state, reading.counts) { events, lib, ov, counts ->
        val books = lib.items.associateBy { libraryKey(it.pluginId, it.path) }
        events.mapNotNull { event ->
            val key = libraryKey(event.pluginId, event.path)
            val item = books[key] ?: return@mapNotNull null
            val custom = ov[key]
            FeedEvent(event, FeedNovel(item, custom?.title ?: item.name, custom?.coverFile,
                (counts[key] ?: ChapterProgress(item.chapterCount, lib.read[key].orEmpty().size)).unread))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    private var updateJob: Job? = null
    fun update() {
        if (updateJob?.isActive == true) return
        updateJob = viewModelScope.launch {
            _busy.value = uiText(R.string.ui_199)
            try {
                if (!downloads.allowUpdate()) {
                    _messages.emit(uiText(R.string.network_updates_wait))
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    loader.checkUpdates(library.state.value.items, { downloads.allowUpdate() }) { done, total ->
                        _busy.value = uiText(R.string.ui_200, done, total)
                    }
                }
                _messages.emit((if (result.added > 0) uiText(R.string.ui_201, result.added) else uiText(R.string.ui_202)) +
                    (if (result.failed > 0) uiText(R.string.ui_203, result.failed) else ""))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _messages.emit(uiText(R.string.feed_update_error)) }
            finally { _busy.value = null }
        }
    }

    private val _catalog = MutableStateFlow(CatalogSnapshot())
    val catalog = _catalog.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()
    private var recommendationJob: Job? = null
    private var generation = 0L

    fun recommend(force: Boolean = false) {
        val s = preferences.state.value
        val current = ++generation
        recommendationJob?.cancel()
        recommendationJob = viewModelScope.launch {
            _loading.value = true
            try {
                val seeds = if (s.personal && s.seedQueries) withContext(Dispatchers.IO) {
                    val recent = history.state.value.map { Triple(it.pluginId, it.path, it.name) }
                    val saved = library.state.value.items.sortedByDescending { it.addedAt }.map { Triple(it.pluginId, it.path, it.name) }
                    (recent + saved).distinctBy { it.first to it.second }.take(2).mapNotNull { (plugin, path, title) ->
                        val details = cache.get(plugin, path)?.novel
                        val custom = overrides.state.value[libraryKey(plugin, path)]
                        val name = custom?.title ?: details?.name ?: title
                        val aliases = SuggestionTitleResolver.candidates(name, custom?.summary ?: details?.summary, path, listOfNotNull(title, details?.name))
                        if (aliases.isEmpty()) null else SuggestionSeed(plugin, path, name, aliases,
                            custom?.author ?: details?.author, (custom?.genres ?: details?.genres.orEmpty()).take(12))
                    }
                } else emptyList()
                val snapshot = catalogs.load(s, force, seeds)
                if (current == generation && preferences.state.value.let { it.catalogs == s.catalogs && it.adult == s.adult && it.seedQueries == s.seedQueries && it.personal == s.personal })
                    _catalog.value = snapshot
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (current == generation) _catalog.value = CatalogSnapshot(failed = s.catalogs, catalogs = s.catalogs, adult = s.adult, personalized = s.personal && s.seedQueries)
            } finally { if (current == generation) _loading.value = false }
        }
    }

    // Local preference ranking augments the donor source weights; opt-in seed requests are handled by the repository.
    val suggestions = combine(catalog, preferences.state, combine(library.contents, reading.counts) { lib, counts -> lib to counts }, history.state, overrides.state) { snapshot, prefs, books, hist, ov ->
        val (lib, counts) = books
        if (snapshot.catalogs != prefs.catalogs || snapshot.adult != prefs.adult || snapshot.personalized != (prefs.personal && prefs.seedQueries)) return@combine RecommendationSections()
        val excluded = mutableListOf<Set<String>>()
        val excludedKeys = hashSetOf<String>()
        val libraryKeys = lib.items.mapTo(HashSet()) { libraryKey(it.pluginId, it.path) }
        suspend fun exclude(id: String, path: String, title: String) {
            val key = libraryKey(id, path)
            if (!excludedKeys.add(key)) return
            val details = cache.get(id, path)?.novel
            excluded += SuggestionTitleResolver.candidates(ov[key]?.title ?: title, details?.summary, path,
                listOfNotNull(title, details?.name)).map(::normalizedTitle).filter(String::isNotBlank).toSet()
        }
        for (item in lib.items) {
            val key = libraryKey(item.pluginId, item.path)
            val finished = (counts[key] ?: ChapterProgress(item.chapterCount, lib.read[key].orEmpty().size)).finished
            if (prefs.excludeLibrary || prefs.excludeRead && finished) {
                exclude(item.pluginId, item.path, item.name)
            }
        }
        if (prefs.excludeRead) for (item in hist) {
            val key = libraryKey(item.pluginId, item.path)
            if ((counts[key] ?: ChapterProgress(item.chapterCount, lib.read[key].orEmpty().size)).finished) {
                exclude(item.pluginId, item.path, item.name)
            }
        }
        val all = snapshot.items.filter { item ->
            val names = (item.aliases + item.title).map(::normalizedTitle).filter(String::isNotBlank).toSet()
            val exact = item.pluginId?.let { id -> item.path?.let { libraryKey(id, it) in excludedKeys } } == true
            item.key !in prefs.hidden && !exact && excluded.none { it.intersect(names).size >= 2 }
        }
        val weights = HashMap<String, Int>()
        if (prefs.personal) {
            val sources = (hist.map { it.pluginId to it.path } + lib.items.map { it.pluginId to it.path }).distinct().take(30)
            for ((id, path) in sources) {
                val genres = ov[libraryKey(id, path)]?.genres ?: cache.get(id, path)?.novel?.genres.orEmpty()
                genres.map(::canonicalGenre).distinct().forEach { g -> weights[g] = (weights[g] ?: 0) + if (libraryKey(id, path) in libraryKeys) 2 else 1 }
            }
            prefs.genres.forEach { weights[it] = (weights[it] ?: 0) + 10 }
        }
        val ranked = if (prefs.personal) {
            all.map { novel -> novel to (novel.relevance + novel.genres.sumOf { weights[it] ?: 0 }) }
                .sortedWith(compareByDescending<Pair<CatalogNovel, Double>> { it.second }.thenByDescending { it.first.sourceWeight }.thenByDescending { it.first.score })
                .map { it.first }
        } else emptyList()
        val genres = all.flatMap { it.genres }.distinct().filter { it in knownGenres }
            .sortedWith(compareByDescending<String> { weights[it] ?: 0 }.thenBy { it })
        RecommendationSections(all, ranked, genres, snapshot.catalogs, snapshot.adult)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecommendationSections())

    val availability = availabilityRepository.state
    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()
    private var availabilityJob: Job? = null
    fun checkAvailability(books: List<CatalogNovel>) {
        if (availabilityJob?.isActive == true) return
        val languages = preferences.state.value.languages
        availabilityJob = viewModelScope.launch {
            _checking.value = true
            try {
                availabilityRepository.check(books, languages)
            } catch (e: CancellationException) { throw e }
            catch (e: java.io.IOException) { _messages.emit(e.message ?: uiText(R.string.recommend_check_error)) }
            catch (_: Exception) { _messages.emit(uiText(R.string.recommend_check_error)) }
            finally { _checking.value = false }
        }
    }
    fun cancelAvailability() { availabilityJob?.cancel() }
    fun refreshAvailability() {
        availabilityJob?.cancel()
        viewModelScope.launch {
            try { availabilityRepository.refreshSources(preferences.state.value.languages) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }
    fun hide(item: CatalogNovel) = preferences.hide(item)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedScreen(
    onNovel: (String, String) -> Unit,
    onSearch: (String) -> Unit,
    onSettings: (String) -> Unit,
    vm: FeedViewModel = koinViewModel(),
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("all") }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val events by vm.events.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val prefs by vm.preferences.state.collectAsStateWithLifecycle()
    val raw by vm.catalog.collectAsStateWithLifecycle()
    val sections by vm.suggestions.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val available by vm.availability.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val results = if (available.languages == prefs.languages) available.results else emptyMap()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(tab, prefs.catalogs, prefs.adult, prefs.personal, prefs.seedQueries, prefs.genres, prefs.languages) {
        if (tab == 1) vm.recommend()
    }
    LaunchedEffect(tab, prefs.languages) { if (tab == 1) vm.refreshAvailability() else vm.cancelAvailability() }
    DisposableEffect(vm) { onDispose { vm.cancelAvailability() } }
    BackHandler(enabled = expanded != null) { expanded = null }
    val ready = raw.catalogs == prefs.catalogs && raw.adult == prefs.adult && raw.personalized == (prefs.personal && prefs.seedQueries) &&
        sections.catalogs == prefs.catalogs && sections.adult == prefs.adult
    fun switchTab(next: Int) { tab = next; expanded = null; filter = "all" }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(uiText(R.string.feed_title)) },
            navigationIcon = { if (expanded != null) IconButton(onClick = { expanded = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
            actions = {
                IconButton(enabled = if (tab == 0) busy == null else !loading, onClick = { if (tab == 0) vm.update() else vm.recommend(true) }) {
                    Icon(Icons.Default.Refresh, uiText(R.string.feed_refresh))
                }
                IconButton(onClick = { onSettings(if (tab == 0) "settings/updates" else "settings/recommendations") }) {
                    Icon(Icons.Default.Settings, uiText(R.string.ui_192))
                }
            })
    }, snackbarHost = { dev.sakura.app.ui.SakuraSnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab, divider = {}) {
                Tab(tab == 0, onClick = { switchTab(0) }, text = { Text(uiText(R.string.feed_updates)) })
                Tab(tab == 1, onClick = { switchTab(1) }, text = { Text(uiText(R.string.feed_recommendations)) })
            }
            if (tab == 0) {
                if (busy != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(busy.orEmpty(), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                }
                UpdatesList(events, expanded != null, { expanded = "updates" }, onNovel)
            } else {
                val all = if (ready) sections.all.filterNot { it.key in prefs.hidden } else emptyList()
                val personal = if (ready && prefs.personal) sections.personal.filterNot { it.key in prefs.hidden } else emptyList()
                val genres = if (ready) sections.genres else emptyList()
                val choices = listOf("all", "top") + genres
                val selected = filter.takeIf { it in choices } ?: "all"
                if (expanded == null) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(choices, key = { it }) { g ->
                        FilterChip(selected = selected == g, onClick = { filter = g },
                            label = { Text(if (g == "all") uiText(R.string.recommend_for_you) else if (g == "top") uiText(R.string.recommend_top) else genreTitle(g)) })
                    }
                }
                if (loading || checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                val ranked = remember(all) { all.sortedByDescending { it.score } }
                val fresh = remember(all) { all.sortedWith(compareByDescending<CatalogNovel> { it.year }.thenByDescending { it.score }) }
                val groups = when {
                    expanded == "personal" -> listOf("personal" to personal)
                    expanded == "top" -> listOf("top" to ranked)
                    expanded == "new" -> listOf("new" to fresh)
                    expanded != null -> listOf(expanded.orEmpty() to all.filter { expanded in it.genres })
                    selected == "top" -> listOf("top" to ranked)
                    selected != "all" -> listOf(selected to all.filter { selected in it.genres })
                    else -> buildList {
                        if (prefs.personal) add("personal" to personal)
                        add("top" to ranked)
                        genres.take(3).forEach { g -> add(g to all.filter { g in it.genres }) }
                        add("new" to fresh)
                    }
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (prefs.catalogs.isEmpty()) item {
                        Text(uiText(R.string.recommend_enable_catalog), Modifier.padding(16.dp))
                    }
                    if (ready && raw.failed.isNotEmpty()) item {
                        Text(uiText(R.string.recommend_catalog_error, raw.failed.joinToString(", ")), Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!loading && all.isEmpty() && prefs.catalogs.isNotEmpty()) item {
                        Text(uiText(R.string.recommend_empty), Modifier.padding(16.dp))
                    }
                    if (all.isNotEmpty()) item {
                        TextButton(onClick = { if (checking) vm.cancelAvailability() else vm.checkAvailability(groups.flatMap { it.second }.distinctBy { it.key }) },
                            enabled = checking || !loading, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(uiText(if (checking) R.string.operation_cancel else R.string.recommend_check_availability))
                        }
                        Text(uiText(R.string.recommend_check_hint), modifier = Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    groups.filter { it.second.isNotEmpty() }.forEach { (id, original) ->
                        val books = original.sortedBy { when (results[it.key]?.found) { true -> 0; null -> 1; false -> 2 } }
                        item(key = "header:$id") {
                            FeedHeader(when(id) {
                                "personal" -> uiText(R.string.recommend_for_you)
                                "top" -> uiText(R.string.recommend_top)
                                "new" -> uiText(R.string.recommend_new)
                                else -> genreTitle(id)
                            }, if (expanded == null) ({ expanded = id }) else null)
                        }
                        if (expanded == null) item(key = "shelf:$id") {
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(books.take(12), key = { it.key }) { b -> CatalogCard(b, Modifier.width(110.dp), onSearch, onNovel, vm::hide, results[b.key]) }
                            }
                        } else {
                            items(books.chunked(3), key = { "row:$id:" + it.first().key }) { row ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { b -> CatalogCard(b, Modifier.weight(1f), onSearch, onNovel, vm::hide, results[b.key]) }
                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedHeader(title: String, more: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (more != null) TextButton(onClick = more) { Text(uiText(R.string.global_search_all)) }
    }
}

@Composable
private fun UpdatesList(events: List<FeedEvent>, expanded: Boolean, onMore: () -> Unit, onNovel: (String, String) -> Unit) {
    val recent = remember(events) { events.distinctBy { libraryKey(it.event.pluginId, it.event.path) } }
    val days = remember(events) { events.groupBy { Instant.ofEpochMilli(it.event.time).atZone(ZoneId.systemDefault()).toLocalDate() } }
    val locale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
    val dateFormatter = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (events.isEmpty()) item { Text(uiText(R.string.feed_updates_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
        if (recent.isNotEmpty() && !expanded) {
            item { FeedHeader(uiText(R.string.feed_recent), onMore) }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recent.take(12), key = { libraryKey(it.event.pluginId, it.event.path) }) { e ->
                        UpdateCard(e.novel, Modifier.width(110.dp), onNovel)
                    }
                }
            }
        }
        if (expanded) {
            items(recent.chunked(3)) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { UpdateCard(it.novel, Modifier.weight(1f), onNovel) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else days.forEach { (day, rows) ->
            item(key = "day:$day") { FeedHeader(day.format(dateFormatter)) }
            items(rows) { e ->
                val n = e.novel
                ListItem(headlineContent = { Text(n.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(uiText(R.string.ui_201, e.event.count), color = MaterialTheme.colorScheme.primary) },
                    leadingContent = { CoverImage(coverModel(n.cover, n.item.cover, n.item.imageHeaders), Modifier.width(48.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) },
                    modifier = Modifier.clickable { onNovel(n.item.pluginId, n.item.path) })
            }
        }
    }
}

@Composable
private fun UpdateCard(n: FeedNovel, modifier: Modifier, onNovel: (String, String) -> Unit) {
    Column(modifier.clickable { onNovel(n.item.pluginId, n.item.path) }) {
        Box {
            CoverImage(coverModel(n.cover, n.item.cover, n.item.imageHeaders), Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
            HeartBadge(Modifier.align(Alignment.TopEnd).padding(4.dp))
            if (n.unread > 0) Surface(Modifier.align(Alignment.TopStart).padding(4.dp), shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.primary) {
                Text(n.unread.toString(), Modifier.padding(horizontal = 5.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Text(n.title, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CatalogCard(book: CatalogNovel, modifier: Modifier, onSearch: (String) -> Unit, onNovel: (String, String) -> Unit, onHide: (CatalogNovel) -> Unit, availability: Availability?) {
    Column(modifier.clickable {
        val resolved = availability?.takeIf { it.pluginId != null && it.path != null }
        val plugin = resolved?.pluginId ?: book.pluginId
        val path = resolved?.path ?: book.path
        if (plugin != null && path != null) onNovel(plugin, path) else onSearch(book.title)
    }) {
        Box {
            CoverImage(book.cover, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
            Surface(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), shape = CircleShape) {
                IconButton(onClick = { onHide(book) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ThumbDown, uiText(R.string.recommend_hide), Modifier.size(18.dp))
                }
            }
        }
        Text(book.title, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        Text(book.catalog, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(when (availability?.found) {
            true -> uiText(R.string.recommend_found, availability.language.orEmpty())
            false -> uiText(R.string.recommend_not_found, availability.checked)
            null -> uiText(R.string.recommend_not_checked)
        }, style = MaterialTheme.typography.labelSmall, color = if (availability?.found == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
