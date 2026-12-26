package dev.sakura.app.data

import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class Availability(val found: Boolean, val checked: Int, val language: String?, val source: String?, val at: Long,
    val pluginId: String? = null, val path: String? = null)
internal data class AvailabilitySnapshot(val languages: Set<String> = emptySet(), val signature: String = "", val results: Map<String, Availability> = emptyMap())

/** Explicit cancellable checks across the selected installed sources, using first-page exact title/alias matches. */
internal class RecommendationAvailability(private val repo: PluginRepository, private val sourcePrefs: SourcePrefs) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(AvailabilitySnapshot())
    val state = _state.asStateFlow()
    suspend fun check(books: List<CatalogNovel>, languages: Set<String>) = withContext(Dispatchers.IO) {
        lock.withLock {
            val installed = repo.installed().filter { languages.isEmpty() || it.lang in languages }
            val sources = installed.sortedWith(compareBy({ it.id !in sourcePrefs.pinned.value }, { it.name.lowercase() }))
            val signature = sources.map { "${it.id}:${it.version}:${it.lang}" }.sorted().joinToString("|")
            val now = android.os.SystemClock.elapsedRealtime()
            val old = _state.value.takeIf { it.languages == languages && it.signature == signature }?.results.orEmpty()
                .filterValues { now - it.at < 30 * 60_000L }
            _state.value = AvailabilitySnapshot(languages, signature, old)
            if (sources.isEmpty()) throw java.io.IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.recommend_no_sources))
            for (book in books.distinctBy { it.key }.filterNot { it.key in old }) {
                val aliases = (book.aliases + book.title).map(::normalizedTitle).filter { it.isNotBlank() }.toSet()
                var checked = 0
                var match: Availability? = null
                for (source in sources) {
                    try {
                        val query = if (source.lang.startsWith("ru", true))
                            (book.aliases + book.title).firstOrNull { it.any { c -> Character.UnicodeScript.of(c.code) == Character.UnicodeScript.CYRILLIC } } ?: book.title
                        else book.aliases.firstOrNull { it.any { c -> c in 'A'..'Z' || c in 'a'..'z' } } ?: book.title
                        val result = withTimeoutOrNull(12_000L) { repo.searchPage(source.id, query, 1, false) }
                        if (result == null) { delay(350); continue }
                        checked++
                        val matches = result.items.filter { normalizedTitle(it.name) in aliases }.distinctBy { it.path }
                        if (matches.isNotEmpty()) {
                            match = Availability(true, checked, source.lang, source.name, android.os.SystemClock.elapsedRealtime(),
                                source.id, matches.singleOrNull()?.path)
                            break
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* A failed request does not count as a checked source. */ }
                    delay(350)
                }
                if (match != null || checked == sources.size) {
                    val result = match ?: Availability(false, checked, null, null, android.os.SystemClock.elapsedRealtime())
                    val next = (_state.value.results + (book.key to result)).entries.sortedByDescending { it.value.at }.take(200).associate { it.key to it.value }
                    _state.value = AvailabilitySnapshot(languages, signature, next)
                }
            }
        }
    }

    suspend fun refreshSources(languages: Set<String>) = withContext(Dispatchers.IO) {
        lock.withLock {
            val signature = repo.installed().filter { languages.isEmpty() || it.lang in languages }
                .map { "${it.id}:${it.version}:${it.lang}" }.sorted().joinToString("|")
            val now = android.os.SystemClock.elapsedRealtime()
            val previous = _state.value
            _state.value = AvailabilitySnapshot(languages, signature, if (previous.languages == languages && previous.signature == signature)
                previous.results.filterValues { now - it.at < 30 * 60_000L } else emptyMap())
        }
    }
}
