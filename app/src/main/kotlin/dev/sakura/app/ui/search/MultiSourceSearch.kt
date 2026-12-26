package dev.sakura.app.ui.search

import dev.sakura.plugin.NovelItem
import dev.sakura.plugin.PluginIndexEntry
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import java.util.Locale
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class SourceSearchGroup(
    val source: PluginIndexEntry,
    val items: List<NovelItem> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val nextPage: Int = 1,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val end: Boolean = false,
    val temporaryPreview: Boolean = false,
)

internal data class MultiSearchState(
    val query: String = "",
    val listing: Boolean = false,
    val failed: Boolean = false,
    val groups: List<SourceSearchGroup> = emptyList(),
    val restoring: Boolean = false,
) {
    val completedSources: Int get() = groups.count { !it.loading || it.nextPage > 1 }
    val searching: Boolean get() = listing || completedSources < groups.size
}

/** Shared bounded search; all public methods run on the owner's Main scope. */
internal class MultiSourceSearch(
    private val repo: PluginRepository,
    private val scope: CoroutineScope,
    private val pinnedIds: () -> Set<String> = { emptySet() },
    private val pageLoaded: (String, Int) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(MultiSearchState())
    val state = _state.asStateFlow()
    private val permits = Semaphore(3)
    private val jobs = mutableMapOf<String, Job>()
    private var listingJob: Job? = null
    private var retiringJob: Job? = null
    private var generation = 0L
    private var restoreTargets = emptyMap<String, Int>()

    fun clear() {
        generation++
        val previous = listOfNotNull(listingJob) + jobs.values.toList()
        previous.forEach { it.cancel() }
        listingJob = null
        jobs.clear()
        if (previous.isNotEmpty()) {
            val earlier = retiringJob
            retiringJob = scope.launch {
                earlier?.join()
                previous.joinAll()
            }
        }
        _state.value = MultiSearchState()
    }

    fun submit(query: String, excludeId: String? = null, restorePages: Map<String, Int> = emptyMap()) {
        val term = query.trim().take(500)
        clear()
        if (term.isBlank()) return
        val current = generation
        restoreTargets = restorePages
        val retiring = retiringJob
        val pinned = pinnedIds().toSet()
        val language = Locale.getDefault().language
        _state.value = MultiSearchState(query = term, listing = true, restoring = restorePages.isNotEmpty())
        listingJob = scope.launch {
            try {
                retiring?.join()
                ensureActive()
                val sources = repo.installed().filter { it.id != excludeId }.sortedWith(
                    compareByDescending<PluginIndexEntry> { it.id in pinned }
                        .thenByDescending { it.lang.substringBefore('-').substringBefore('_').equals(language, true) }
                        .thenBy { it.name.lowercase(Locale.ROOT) }
                        .thenBy { it.id }
                )
                ensureActive()
                if (current != generation) return@launch
                _state.value = MultiSearchState(query = term, groups = sources.map { SourceSearchGroup(it) }, restoring = restorePages.isNotEmpty() && sources.isNotEmpty())
                sources.forEach { load(it.id, current) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current == generation) _state.update { it.copy(listing = false, failed = true, restoring = false) }
            }
        }
    }

    fun more(id: String) {
        val group = _state.value.groups.firstOrNull { it.source.id == id } ?: return
        if (!group.loading && !group.end) load(id, generation)
    }

    private fun patch(id: String, current: Long, transform: (SourceSearchGroup) -> SourceSearchGroup) {
        if (generation == current) _state.update { s -> s.copy(groups = s.groups.map { if (it.source.id == id) transform(it) else it }) }
    }

    private fun load(id: String, current: Long) {
        if (jobs[id]?.isActive == true) return
        val group = _state.value.groups.firstOrNull { it.source.id == id } ?: return
        val query = _state.value.query
        if (!group.loading || group.failed) patch(id, current) { it.copy(loading = true, failed = false) }
        jobs[id] = scope.launch {
            try {
                permits.withPermit {
                    val page = withContext(Dispatchers.Default) { repo.searchPage(id, query, group.nextPage, group.temporaryPreview) }
                    val found = page.items
                    ensureActive()
                    val (sorted, hasFresh) = withContext(Dispatchers.Default) {
                        val known = group.items.mapTo(HashSet()) { it.path }
                        val fresh = found.filter { known.add(it.path) }
                        if (fresh.isEmpty()) return@withContext group.items to false
                        val relevance = SearchRelevance(query)
                        val ranked = (group.items + fresh).map { it to relevance.score(it.name) }
                            .sortedBy { it.second }.map { it.first }
                        ranked to true
                    }
                    ensureActive()
                    patch(id, current) {
                        it.copy(items = sorted, headers = page.headers,
                            nextPage = group.nextPage + 1, loading = false, end = !hasFresh, temporaryPreview = page.temporary)
                    }
                    if (current == generation) pageLoaded(id, group.nextPage)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                patch(id, current) { it.copy(loading = false, failed = true) }
            } finally {
                if (current == generation) {
                    jobs.remove(id)
                    val latest = _state.value.groups.firstOrNull { it.source.id == id }
                    if (latest != null && !latest.failed && !latest.end && latest.nextPage <= (restoreTargets[id] ?: 0)) load(id, current)
                    _state.update { state -> state.copy(restoring = state.groups.any {
                        !it.failed && !it.end && it.nextPage <= (restoreTargets[it.source.id] ?: 0)
                    }) }
                }
            }
        }
    }
}
