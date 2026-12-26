package dev.sakura.app.data

import dev.sakura.app.ui.novel.pickTranslator
import dev.sakura.app.ui.novel.translatorsOf
import dev.sakura.app.ui.novel.visibleChapters
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.ChapterItem
import dev.sakura.plugin.NovelDetails
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Загрузка полной страницы романа вне экрана романа: для массовых действий в библиотеке и проверки новых глав.
 * Сохраняет результат в кэш и обновляет счётчик глав в библиотеке, как это делает экран романа.
 */
class NovelLoader(
    private val repo: PluginRepository,
    private val cache: NovelCache,
    private val library: LibraryRepository,
    private val novelPrefs: NovelPrefs,
    private val updatePrefs: UpdatePrefs,
    private val journal: UpdateJournal,
    private val notifier: Notifier,
    private val categories: CategoryRepository,
    private val overrides: OverridesRepository,
) {
    private val updateLock = Mutex()
    /** Идёт на сайт, собирает все страницы глав, обновляет кэш и библиотеку. */
    suspend fun fetch(pluginId: String, path: String, updateMetadata: Boolean = true): NovelDetails =
        cache.withRefresh(pluginId, path) { fetchLocked(pluginId, path, updateMetadata) }

    private suspend fun fetchLocked(
        pluginId: String, path: String, updateMetadata: Boolean,
        beforeSave: (NovelDetails, NovelDetails?) -> Unit = { _, _ -> },
    ): NovelDetails {
        val previous = cache.get(pluginId, path)
        val plugin = repo.novelSource(pluginId)
        var novel = plugin.loadChapterPages(path, previous = previous?.novel, preferredScanlator = novelPrefs.translator(pluginId, path),
            onIdentified = { cache.identify(pluginId, path, it, previous?.novel) })
        ContentGuard.novel(novel, previous?.novel)
        if (novel.chapters.isEmpty() && library.state.value.items.any { it.pluginId == pluginId && it.path == path && it.chapterCount > 0 })
            throw java.io.IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.invalid_source_response))
        if (!updateMetadata && previous != null) novel = previous.novel.copy(chapters = novel.chapters, totalPages = novel.totalPages)
        beforeSave(novel, previous?.novel)
        cache.put(pluginId, path, novel, (if (!updateMetadata) previous?.imageHeaders else null) ?: plugin.meta.imageHeaders)
        library.updateMeta(pluginId, path, if (updateMetadata) novel.cover else null, visible(pluginId, path, novel.chapters).size,
            if (updateMetadata) novel.name else null, if (updateMetadata) plugin.meta.imageHeaders else null,
            if (updateMetadata || previous == null) novel.status else previous.novel.status)
        return novel
    }

    /** Главы романа с учётом выбранного переводчика: из кэша, а если его нет, с сайта. */
    suspend fun visibleChapters(pluginId: String, path: String): List<ChapterItem> {
        val chapters = cache.get(pluginId, path)?.novel?.chapters ?: cache.catalog.get(pluginId, path)?.chapters ?: fetch(pluginId, path).chapters
        return visible(pluginId, path, chapters)
    }

    data class UpdateResult(val added: Int, val failed: Int, val checked: Int)

    /**
     * Проверяет новые главы у романов.
     * Новые главы сами появляются как непрочитанные: счётчик в библиотеке считается по числу глав.
     */
    suspend fun checkUpdates(items: List<LibraryItem>, allowNetwork: () -> Boolean, automatic: Boolean = false,
        onProgress: (done: Int, total: Int) -> Unit): UpdateResult = withContext(Dispatchers.IO) {
        updateLock.withLock {
        var added = 0
        var failed = 0
        var checked = 0
        items.forEachIndexed { i, item ->
            onProgress(i, items.size)
            if (item.pluginId == dev.sakura.plugin.LocalNovelSource.ID) return@forEachIndexed
            val current = library.state.value.items.firstOrNull { it.pluginId == item.pluginId && it.path == item.path } ?: return@forEachIndexed
            val old = cache.get(item.pluginId, item.path)?.novel
            if (automatic) {
                val options = updatePrefs.state.value
                val key = libraryKey(item.pluginId, item.path)
                val status = overrides.get(item.pluginId, item.path)?.status?.let { dev.sakura.plugin.NovelStatus.parse(it) } ?: old?.status?.takeUnless { it == dev.sakura.plugin.NovelStatus.Unknown } ?: current.status
                if (item.pluginId in options.excludedSources ||
                    !categories.state.value.tracks(key, options.excludedCategories) ||
                    options.skipCompleted && status in setOf(dev.sakura.plugin.NovelStatus.Completed, dev.sakura.plugin.NovelStatus.PublishingFinished))
                    return@forEachIndexed
            }
            if (!allowNetwork()) throw java.io.IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.network_updates_wait))
            try {
                cache.withRefresh(item.pluginId, item.path) {
                    fetchLocked(item.pluginId, item.path, updatePrefs.state.value.metadata) { novel, previous ->
                        val oldPaths = previous?.let { visible(item.pluginId, item.path, it.chapters).mapTo(HashSet()) { ch -> ch.path } }
                        val chapters = visible(item.pluginId, item.path, novel.chapters)
                        val count = if (oldPaths != null) chapters.map { it.path }.distinct().count { it !in oldPaths }
                            else (chapters.size - current.chapterCount).coerceAtLeast(0)
                        if (count > 0 && library.state.value.items.any { it.pluginId == item.pluginId && it.path == item.path }) {
                            journal.record(current, count)
                            added += count
                        }
                    }
                }
                checked++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed++
                AppLog.e("update", "Failed to check ${item.pluginId}|${item.path}", e)
            }
            delay(300)
        }
        onProgress(items.size, items.size)
        if (automatic && added > 0 && updatePrefs.state.value.notifications) notifier.libraryUpdated(added)
        UpdateResult(added, failed, checked)
        }
    }

    private fun visible(pluginId: String, path: String, chapters: List<ChapterItem>): List<ChapterItem> {
        val tr = translatorsOf(chapters)
        return visibleChapters(chapters, tr, pickTranslator(tr, novelPrefs.translator(pluginId, path)))
    }
}
