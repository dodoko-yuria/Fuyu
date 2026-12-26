package dev.sakura.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.HistoryItem
import dev.sakura.app.data.HistoryRepository
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.data.libraryKey
import dev.sakura.app.data.*
import dev.sakura.app.ui.library.BatchDownloadMode
import dev.sakura.plugin.LocalNovelSource
import dev.sakura.app.R
import dev.sakura.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

data class HistoryEntry(
    val item: HistoryItem,
    /** Ключ записи (libraryKey) — по нему работает выделение. */
    val key: String,
    /** Название с учётом правки пользователя. */
    val title: String,
    val customCover: String?,
    /** Сколько глав осталось непрочитанными. */
    val unread: Int,
    /** Роман добавлен в библиотеку (значок ♥ на карточке). */
    val inLibrary: Boolean,
    /** Прочитаны все главы (есть хотя бы одна). */
    val finished: Boolean,
    val downloaded: Boolean = false,
    val completed: Boolean = false,
)

class HistoryViewModel(
    private val history: HistoryRepository,
    private val library: LibraryRepository,
    overrides: OverridesRepository,
    reading: dev.sakura.app.data.ReadingCounts,
    private val loader: NovelLoader,
    private val downloads: ChapterDownloads,
    private val categories: CategoryRepository,
    private val cache: NovelCache,
) : ViewModel() {
    val entries: StateFlow<List<HistoryEntry>> = combine(history.state, library.contents, overrides.state, reading.counts, downloads.state) { h, lib, ov, counts, saved ->
        val downloadedNovels = saved.mapTo(hashSetOf()) { it.split('|', limit = 3).take(2).joinToString("|") }
        val statuses = lib.items.associateBy { libraryKey(it.pluginId, it.path) }
        val libraryItems = lib.items.mapTo(HashSet()) { it.pluginId to it.path }
        h.map { i ->
            val k = libraryKey(i.pluginId, i.path)
            val progress = counts[k] ?: dev.sakura.app.data.ChapterProgress(i.chapterCount, lib.read[k].orEmpty().size)
            val unread = progress.unread
            HistoryEntry(
                item = i.copy(chapterCount = progress.total),
                key = k,
                title = ov[k]?.title ?: i.name,
                customCover = ov[k]?.coverFile,
                unread = unread,
                finished = progress.finished,
                inLibrary = (i.pluginId to i.path) in libraryItems,
                downloaded = i.pluginId == LocalNovelSource.ID || k in downloadedNovels,
                completed = (ov[k]?.status?.let { dev.sakura.plugin.NovelStatus.parse(it) } ?: statuses[k]?.status?.takeUnless { it == dev.sakura.plugin.NovelStatus.Unknown } ?: cache.get(i.pluginId, i.path)?.novel?.status) in setOf(dev.sakura.plugin.NovelStatus.Completed, dev.sakura.plugin.NovelStatus.PublishingFinished),
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categoryState = categories.state
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private var action: Job? = null
    private fun runAction(block: suspend () -> Unit) {
        if (action?.isActive == true) { messages.tryEmit(uiText(R.string.ui_193)); return }
        action = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { messages.emit(uiText(R.string.ui_158, e.message ?: e)) }
        }
    }

    private fun items(keys: Set<String>) = history.state.value.filter { libraryKey(it.pluginId, it.path) in keys }

    fun applyCategories(keys: Set<String>, changes: Map<String, Boolean>) {
        if (changes.isEmpty()) return
        val records = items(keys)
        records.forEach { i ->
            if (changes.values.any { it } && !LocalBookDeletion.blocked(libraryKey(i.pluginId, i.path))) {
                library.add(LibraryItem(i.pluginId, i.path, i.name, i.cover, i.imageHeaders, i.chapterCount, System.currentTimeMillis()))
            }
        }
        categories.applyMembership(records.map { libraryKey(it.pluginId, it.path) }.filter { key ->
            library.state.value.items.any { libraryKey(it.pluginId, it.path) == key }
        }, changes)
    }

    fun markRead(keys: Set<String>) = runAction {
        for (i in items(keys)) {
            if (LocalBookDeletion.blocked(libraryKey(i.pluginId, i.path))) continue
            val chapters = loader.visibleChapters(i.pluginId, i.path)
            if (!LocalBookDeletion.blocked(libraryKey(i.pluginId, i.path))) {
                library.setRead(i.pluginId, i.path, chapters.map { it.path }, true)
            }
        }
    }

    fun download(keys: Set<String>, mode: BatchDownloadMode, count: Int?) = runAction {
        var total = 0
        for (i in items(keys)) {
            if (i.pluginId == LocalNovelSource.ID) continue
            val key = libraryKey(i.pluginId, i.path)
            val read = library.state.value.read[key].orEmpty()
            val already = downloads.state.value + downloads.busy.value
            val available = loader.visibleChapters(i.pluginId, i.path).map { it.path }.distinct().filter {
                BookmarkRepository.key(i.pluginId, i.path, it) !in already &&
                    (mode != BatchDownloadMode.Unread || it !in read)
            }
            val paths = if (mode == BatchDownloadMode.Custom) available.take(count ?: 0) else available
            downloads.download(i.pluginId, i.path, paths)
            total += paths.size
        }
        messages.emit(uiText(R.string.ui_197, total))
    }

    /** Убирает выбранные записи из истории (библиотека и отметки прочитанного не затрагиваются). */
    fun delete(keys: Set<String>) = history.removeAll(keys)
}
