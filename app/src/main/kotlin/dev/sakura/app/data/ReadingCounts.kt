package dev.sakura.app.data

import dev.sakura.app.ui.novel.pickTranslator
import dev.sakura.app.ui.novel.translatorsOf
import dev.sakura.app.ui.novel.visibleChapters
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class ChapterProgress(val total: Int, val read: Int) {
    val unread: Int get() = (total - read).coerceAtLeast(0)
    val finished: Boolean get() = total > 0 && unread == 0
}

/** Every list uses the same selected-branch intersection, rather than subtracting all read branches. */
class ReadingCounts(library: LibraryRepository, history: HistoryRepository, cache: NovelCache, prefs: NovelPrefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val counts: StateFlow<Map<String, ChapterProgress>> = combine(library.contents, history.state, cache.catalog.books, prefs.selections) { lib, hist, catalog, selections ->
        val totals = hist.associate { libraryKey(it.pluginId, it.path) to it.chapterCount } +
            lib.items.associate { libraryKey(it.pluginId, it.path) to it.chapterCount }
        totals.mapValues { (key, fallback) ->
            val read = lib.read[key].orEmpty()
            val book = catalog[key]
            if (book == null) ChapterProgress(fallback, read.size.coerceAtMost(fallback))
            else {
                val branches = translatorsOf(book.chapters)
                val chapters = visibleChapters(book.chapters, branches, pickTranslator(branches, selections[key]))
                ChapterProgress(chapters.size, chapters.count { it.path in read })
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
}
