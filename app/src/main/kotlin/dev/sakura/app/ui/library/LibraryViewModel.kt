package dev.sakura.app.ui.library

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.CategoriesState
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.LibraryItem
import dev.sakura.app.data.LocalBookDeletion
import dev.sakura.plugin.LocalNovelSource
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelLoader
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.data.ReadingProgress
import dev.sakura.app.data.libraryKey
import dev.sakura.plugin.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryEntry(
    val item: LibraryItem,
    val unread: Int,
    val progress: ReadingProgress?,
    /** Название с учётом правки пользователя. */
    val title: String,
    /** Путь к выбранной пользователем обложке (null — обложка с сайта). */
    val customCover: String?,
    /** Прочитаны все главы (есть хотя бы одна). */
    val finished: Boolean,
) {
    val key: String = libraryKey(item.pluginId, item.path)
}

data class LibraryScreenState(
    val categories: CategoriesState,
    val activeCategory: String?,
    val total: Int,
    val entries: List<LibraryEntry>,
    val loading: Boolean = false,
    val hasUnassigned: Boolean = false,
)

class LibraryViewModel(
    private val handle: androidx.lifecycle.SavedStateHandle,
    private val library: LibraryRepository,
    overrides: OverridesRepository,
    private val categories: CategoryRepository,
    private val loader: NovelLoader,
    private val downloads: ChapterDownloads,
    private val localDeletion: LocalBookDeletion,
    reading: dev.sakura.app.data.ReadingCounts,
) : ViewModel() {
    private val selected = handle.getMutableStateFlow<String?>("selectedCategory", null)
    val downloadedKeys = downloads.state

    init {
        // Keep the fallback once an explicitly selected tab is hidden or deleted.
        viewModelScope.launch {
            categories.state.map { it.visible }.distinctUntilChanged().collect { visible ->
                selected.update { id -> id?.takeIf { it in visible } }
            }
        }
    }

    fun selectCategory(id: String) {
        if (id in categories.state.value.visible) {
            selected.value = id
        }
    }

    fun clearCategory() { selected.value = null }

    private val baseEntries = combine(library.state, overrides.state, reading.counts) { st, ov, counts ->
        st.items.map { item ->
            val key = libraryKey(item.pluginId, item.path)
            val progress = counts[key] ?: dev.sakura.app.data.ChapterProgress(item.chapterCount, st.read[key].orEmpty().size)
            val unread = progress.unread
            LibraryEntry(
                item = item.copy(chapterCount = progress.total),
                unread = unread,
                finished = progress.finished,
                progress = st.progress[key],
                title = ov[key]?.title ?: item.name,
                customCover = ov[key]?.coverFile,
            )
        }.sortedByDescending { it.progress?.time ?: it.item.addedAt }
    }.flowOn(Dispatchers.Default)

    private val initialCategories = categories.state.value
    val screen: StateFlow<LibraryScreenState> = combine(baseEntries, categories.state, selected) { entries, state, selection ->
        val visibleIds = state.visible
        val hasUnassigned = entries.any { state.assign[it.key].isNullOrEmpty() }
        val active = selection?.takeIf { it in visibleIds }
            ?: visibleIds.firstOrNull()
        val visible = entries.filter { entry ->
            active != null && active in state.membership(entry.key)
        }
        LibraryScreenState(state, active, entries.size, visible, hasUnassigned = hasUnassigned)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryScreenState(
            initialCategories, null, library.state.value.items.size, emptyList(), loading = true,
        ))

    // ---------- действия над выделенными романами ----------

    private val _busy = MutableStateFlow<String?>(null)
    /** Что сейчас делается (для строки состояния под шапкой); null — ничего. */
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var job: Job? = null
    private val _undo = MutableSharedFlow<dev.sakura.app.data.UndoAction>(extraBufferCapacity = 8)
    internal val undoActions = _undo

    private fun itemsOf(keys: Set<String>): List<LibraryItem> =
        library.state.value.items.filter { libraryKey(it.pluginId, it.path) in keys }

    /** Запускает длинное действие; пока оно идёт, второе не стартует. */
    private fun runAction(label: String, block: suspend () -> Unit) {
        if (job?.isActive == true) {
            _messages.tryEmit(uiText(R.string.ui_193))
            return
        }
        job = viewModelScope.launch {
            _busy.value = label
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("library", "Library action failed", e)
                _messages.tryEmit(uiText(R.string.ui_158, e.message ?: e))
            } finally {
                _busy.value = null
            }
        }
    }

    /** «Добавить в категорию»: к уже имеющимся категориям добавляются выбранные. */
    fun addToCategories(keys: Set<String>, ids: Set<String>) = categories.addToCategories(keys, ids)
    fun applyCategories(keys: Set<String>, changes: Map<String, Boolean>) =
        categories.applyMembership(itemsOf(keys).map { libraryKey(it.pluginId, it.path) }, changes)
    fun setCategorySort(id: String?, sort: Int) { if (id != null) categories.setSort(id, sort) }
    fun removeFromCategory(id: String, keys: Set<String>) {
        val members = itemsOf(keys).map { libraryKey(it.pluginId, it.path) }.filter { id in categories.state.value.assign[it].orEmpty() }
        if (members.isEmpty()) return
        categories.removeFromCategory(id, members)
        _undo.tryEmit(dev.sakura.app.data.UndoAction(uiText(R.string.category_removed)) {
            categories.addToCategories(members.filter { member -> library.state.value.items.any { libraryKey(it.pluginId, it.path) == member } }, setOf(id))
        })
    }

    /** «Закрепить в начале категории»: работает в открытой вкладке категории; повторное нажатие открепляет. */
    fun togglePin(category: String?, keys: List<String>) {
        if (category == null) {
            _messages.tryEmit(uiText(R.string.ui_194))
            return
        }
        val state = categories.state.value
        if (category !in state.visible) return
        val ordered = keys.filter { category in state.membership(it) }
        if (ordered.isNotEmpty()) categories.togglePin(category, ordered)
    }

    fun markRead(keys: Set<String>, read: Boolean) = runAction(uiText(R.string.ui_195)) {
        for (item in itemsOf(keys)) {
            val chapters = loader.visibleChapters(item.pluginId, item.path)
            library.setRead(item.pluginId, item.path, chapters.map { it.path }, read)
        }
    }

    fun hasLocal(keys: Set<String>): Boolean = itemsOf(keys).any { it.pluginId == LocalNovelSource.ID }

    /** Ставит главы выбранных романов в очередь скачивания. Локальный оригинал уже доступен офлайн. */
    fun download(keys: Set<String>, mode: BatchDownloadMode, count: Int?) = runAction(uiText(R.string.ui_196)) {
        var total = 0
        for (item in itemsOf(keys)) {
            if (item.pluginId == LocalNovelSource.ID) continue
            val key = libraryKey(item.pluginId, item.path)
            val read = library.state.value.read[key].orEmpty()
            val already = downloads.state.value + downloads.busy.value
            val chapters = loader.visibleChapters(item.pluginId, item.path)
            val available = chapters.map { it.path }.distinct().filter {
                "$key|$it" !in already && (mode != BatchDownloadMode.Unread || it !in read)
            }
            val paths = if (mode == BatchDownloadMode.Custom) available.take(count ?: 0) else available
            downloads.download(item.pluginId, item.path, paths)
            total += paths.size
        }
        _messages.tryEmit(uiText(R.string.ui_197, total))
    }

    fun delete(keys: Set<String>, fromLibrary: Boolean, downloaded: Boolean) = runAction(uiText(R.string.ui_213)) {
        val reversible = mutableListOf<() -> Unit>()
        var firstError: Throwable? = null
        for (item in itemsOf(keys)) {
            try {
                if (fromLibrary && item.pluginId == LocalNovelSource.ID) {
                    localDeletion.delete(item.path)
                } else {
                    if (downloaded) downloads.removeNovelNow(item.pluginId, item.path)
                    if (fromLibrary) {
                        library.removeWithUndo(item.pluginId, item.path)?.let { reversible.add(it) }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (firstError == null) firstError = e
                AppLog.e("library", "Cannot remove selected novel", e)
            }
        }
        if (reversible.isNotEmpty()) _undo.tryEmit(dev.sakura.app.data.UndoAction(uiText(R.string.undo_library_removed)) { reversible.forEach { it() } })
        if (firstError != null) throw firstError
    }

    /** Проверка новых глав у всех романов библиотеки (у новых глав появляется счётчик непрочитанных). */
    fun checkUpdates() {
        val items = library.state.value.items
        if (items.isEmpty()) return
        runAction(uiText(R.string.ui_199)) {
            if (!downloads.allowUpdate()) {
                _messages.emit(uiText(R.string.network_updates_wait))
                return@runAction
            }
            val (added, failed) = loader.checkUpdates(items, { downloads.allowUpdate() }) { done, total -> _busy.value = uiText(R.string.ui_200, done, total) }
            _messages.tryEmit(
                (if (added > 0) uiText(R.string.ui_201, added) else uiText(R.string.ui_202)) + (if (failed > 0) uiText(R.string.ui_203, failed) else ""),
            )
        }
    }
}
