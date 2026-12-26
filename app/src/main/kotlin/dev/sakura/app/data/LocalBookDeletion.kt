package dev.sakura.app.data

import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.plugin.LocalNovelSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Local books own their imported content. Network novel removal is still reversible. */
class LocalBookDeletion(
    private val importer: LocalNovelImporter,
    private val library: LibraryRepository,
    private val downloads: ChapterDownloads,
    private val translations: TranslationCache,
    private val queue: TranslationQueue,
    private val translator: ChapterTranslator,
    private val cache: NovelCache,
    private val history: HistoryRepository,
    private val bookmarks: BookmarkRepository,
    private val positions: PositionRepository,
    private val categories: CategoryRepository,
    private val overrides: OverridesRepository,
    private val prefs: NovelPrefs,
    private val translationPrefs: TranslationPrefs,
    private val operations: OperationHistory,
    private val stats: ReadingStats,
) {
    init {
        // Only unfinished, already confirmed deletions are resumed; never infer ownership from a title.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (id in importer.pendingDeletions()) {
                try { delete(id) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { dev.sakura.plugin.AppLog.w("library", "Cannot finish local book removal", e) }
            }
        }
    }

    internal suspend fun delete(path: String) {
        val plugin = LocalNovelSource.ID
        val key = libraryKey(plugin, path)
        check(synchronized(deleting) { key !in updating && deleting.add(key) }) { uiText(R.string.local_delete_busy) }
        try {
            check(!downloads.maintenance.value && downloads.busy.value.none { it.startsWith("$key|") } &&
                queue.busy.value.none { it.startsWith("$key|") } && !translator.hasActiveNovel(key)) {
                uiText(R.string.local_delete_busy)
            }
            withContext(NonCancellable + Dispatchers.IO) {
                importer.deleteBook(path, removeRelated = {
                    downloads.removeNovelNow(plugin, path)
                    translations.removeNovelNow(plugin, path)
                    downloads.forgetLocalStorage(plugin, path)
                    cache.forgetNovel(plugin, path)
                }, forgetRecords = {
                    history.remove(plugin, path)
                    bookmarks.remove(bookmarks.state.value.filter { it.startsWith("$key|") })
                    positions.forgetNovel(plugin, path)
                    categories.forgetNovel(key)
                    overrides.forgetLocalNovel(plugin, path)
                    prefs.forgetNovel(plugin, path)
                    translationPrefs.forgetNovel(key)
                    operations.forgetNovel(key)
                    stats.forgetNovel(key)
                    queue.forgetNovel(key)
                    history.flush(); bookmarks.flush(); positions.flush()
                    categories.flush(); overrides.flush(); operations.flush(); stats.flush()
                    // Publish the library removal last, so failures retain a retry entry.
                    library.forgetLocal(plugin, path)
                    library.flush()
                })
            }
        } finally { deleting.remove(key) }
    }

    companion object {
        private val deleting = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val updating = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        internal fun blocked(key: String): Boolean = key in deleting || key in updating
        internal fun canPublishRevision(key: String): Boolean = key in updating && key !in deleting
        internal fun beginUpdate(key: String, recovering: Boolean): Boolean = synchronized(deleting) {
            (recovering || key !in deleting) && updating.add(key)
        }
        internal fun endUpdate(key: String) { updating.remove(key) }
    }
}
