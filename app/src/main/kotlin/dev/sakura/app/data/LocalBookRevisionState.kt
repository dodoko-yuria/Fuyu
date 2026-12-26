package dev.sakura.app.data

import dev.sakura.plugin.LocalNovelSource
import dev.sakura.plugin.NovelDetails

/** Reconcile the repositories after an atomic local content publication. All changes are retry-safe. */
class LocalBookRevisionState(
    private val library: LibraryRepository,
    private val history: HistoryRepository,
    private val bookmarks: BookmarkRepository,
    private val positions: PositionRepository,
    private val stats: ReadingStats,
    private val downloads: ChapterDownloads,
    private val translations: TranslationCache,
    private val operations: OperationHistory,
    private val queue: TranslationQueue? = null,
    private val translator: ChapterTranslator? = null,
) {
    internal fun requireIdle(key: String) {
        check(!downloads.maintenance.value && downloads.busy.value.none { it.startsWith("$key|") } &&
            queue?.busy?.value?.none { it.startsWith("$key|") } != false &&
            translator?.hasActiveNovel(key) != true) { "Local book is in use" }
    }

    internal suspend fun append(path: String, novel: NovelDetails) {
        library.updateMeta(LocalNovelSource.ID, path, novel.cover, novel.chapters.size)
        history.updateLocalCount(path, novel.chapters.size)
        library.flush()
        history.flush()
    }

    internal suspend fun apply(path: String, novel: NovelDetails, matches: Map<String, String>, obsolete: Set<String>) {
        val plugin = LocalNovelSource.ID
        val key = libraryKey(plugin, path)
        val active = novel.chapters.mapTo(hashSetOf()) { it.path }
        val removed = obsolete.mapTo(hashSetOf()) { BookmarkRepository.key(plugin, path, it) }

        // Materialize legacy statistics before changing the read flags and persist them first.
        stats.reviseLocal(key, novel.name, library.state.value.read[key].orEmpty(), matches)
        stats.flush()
        synchronized(RepositorySnapshot.monitor) {
            library.reviseLocal(path, novel, matches)
            history.reviseLocal(path, novel, matches)
            bookmarks.reviseLocal(path, active, matches)
            positions.reviseLocal(path, active)
            operations.forgetChapters(removed)
        }
        library.flush(); history.flush(); bookmarks.flush(); positions.flush(); operations.flush()
        translations.removeLocalRevisionChapters(removed)
        downloads.removeLocalRevisionChapters(removed)
    }
}
