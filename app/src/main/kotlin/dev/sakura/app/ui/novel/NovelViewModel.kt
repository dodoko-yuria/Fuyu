package dev.sakura.app.ui.novel

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.BookmarkRepository
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.TranslationCache
import dev.sakura.app.data.TranslationQueue
import dev.sakura.app.data.LibraryItem
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.NovelOverride
import dev.sakura.app.data.NovelPrefs
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.data.ReadingProgress
import dev.sakura.app.data.ReadingStats
import dev.sakura.app.data.RepositorySnapshot
import dev.sakura.app.data.LocalBookDeletion
import dev.sakura.app.data.libraryKey
import dev.sakura.app.data.loadChapterPages
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.NovelDetails
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NovelState(
    val novel: NovelDetails? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val reversed: Boolean = false,
    val imageHeaders: Map<String, String> = emptyMap(),
    /** Additional chapter-list pages are loading. */
    val pagesLoading: Boolean = false,
    val warning: String? = null,
    val inLibrary: Boolean = false,
    /** Read chapter paths for this novel. */
    val read: Set<String> = emptySet(),
    /** Saved chapter for the Continue action. */
    val resume: ReadingProgress? = null,
    /** Cached details are visible during a refresh. */
    val refreshing: Boolean = false,
    /** Last successful fetch timestamp; zero means unknown. */
    val fetchedAt: Long = 0,
    /** Source name and icon from the plugin index. */
    val sourceName: String = "",
    val sourceIcon: String? = null,
    /** User-defined title and cover overrides. */
    val custom: NovelOverride? = null,
    /** Bookmarked chapter paths. */
    val bookmarks: Set<String> = emptySet(),
    /** Saved translator selection; null selects the largest branch. */
    val translator: String? = null,
    /** Downloaded and active chapter paths. */
    val downloaded: Set<String> = emptySet(),
    val downloading: Set<String> = emptySet(),
    /** Translated and active translation chapter paths. */
    val translated: Set<String> = emptySet(),
    val completeTranslations: Set<String> = emptySet(),
    val translating: Set<String> = emptySet(),
    val deletingLocal: Boolean = false,
    val deletingChapters: Boolean = false,
)

class NovelViewModel(
    private val handle: SavedStateHandle,
    private val repo: PluginRepository,
    private val cache: NovelCache,
    private val library: LibraryRepository,
    private val overrides: OverridesRepository,
    private val bookmarks: BookmarkRepository,
    private val novelPrefs: NovelPrefs,
    private val downloads: ChapterDownloads,
    private val translationCache: TranslationCache,
    private val translationQueue: TranslationQueue,
    private val categories: CategoryRepository,
    private val localDeletion: LocalBookDeletion,
    private val readingStats: ReadingStats,
) : ViewModel() {
    private val pluginId: String = checkNotNull(handle["pluginId"])
    val isLocal: Boolean get() = pluginId == dev.sakura.plugin.LocalNovelSource.ID
    private val path: String = checkNotNull(handle["path"])
    internal val localImportTarget: String? get() = path.takeIf { isLocal }

    private val _state = MutableStateFlow(NovelState(reversed = handle["reversed"] ?: false))
    val state: StateFlow<NovelState> = _state.asStateFlow()

    private var job: Job? = null
    private val _undo = kotlinx.coroutines.flow.MutableSharedFlow<dev.sakura.app.data.UndoAction>(extraBufferCapacity = 8)
    internal val undoActions = _undo

    /** Library categories and assignments. */
    val categoriesState = categories.state
    fun setCategories(ids: Set<String>) = categories.setForNovel(pluginId, path, ids)
    val novelKey: String get() = libraryKey(pluginId, path)

    /** Download errors displayed by the screen. */
    val downloadErrors = downloads.errors

    /** Results of selected-chapter translation operations. */
    private val operationMessages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    val translateMessages = kotlinx.coroutines.flow.merge(translationQueue.messages, operationMessages)

    init {
        _state.update { it.copy(translator = novelPrefs.translator(pluginId, path)) }
        load()
        // Register once per novel destination, including cached and offline details.
        // Refreshes and unrelated state updates must not recreate manually deleted statistics.
        viewModelScope.launch {
            val novel = state.first { !it.loading && it.novel?.name?.isNotBlank() == true }.novel ?: return@launch
            synchronized(RepositorySnapshot.monitor) {
                if (!isLocal || (!LocalBookDeletion.blocked(novelKey) &&
                        library.state.value.items.any { it.pluginId == pluginId && it.path == path })) {
                    readingStats.ensureNovel(novelKey, novel.name)
                }
            }
        }
        viewModelScope.launch {
            val prefix = "$pluginId|$path|"
            bookmarks.state.collect { all ->
                _state.update { st ->
                    st.copy(bookmarks = all.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet())
                }
            }
        }
        viewModelScope.launch {
            val prefix = "$pluginId|$path|"
            downloads.state.collect { all ->
                _state.update { st -> st.copy(downloaded = all.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()) }
            }
        }
        viewModelScope.launch {
            val prefix = "$pluginId|$path|"
            downloads.busy.collect { all ->
                _state.update { st -> st.copy(downloading = all.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()) }
            }
        }
        viewModelScope.launch {
            val prefix = "$pluginId|$path|"
            translationCache.keys.collect { all ->
                _state.update { st -> st.copy(translated = all.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()) }
            }
        }
        viewModelScope.launch {
            val prefix = "$pluginId|$path|"
            translationCache.completeKeys.collect { all ->
                _state.update { st -> st.copy(completeTranslations = all.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()) }
            }
        }
        viewModelScope.launch {
            val prefix = "$pluginId|$path|"
            translationQueue.busy.collect { all ->
                _state.update { st -> st.copy(translating = all.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()) }
            }
        }
        viewModelScope.launch {
            if (isLocal) _state.update { it.copy(sourceName = uiText(R.string.import_local_source)) }
            else repo.installedEntry(pluginId)?.let { entry ->
                _state.update { it.copy(sourceName = entry.name, sourceIcon = entry.iconUrl) }
            }
        }
        viewModelScope.launch {
            overrides.state.collect { m -> _state.update { it.copy(custom = m[libraryKey(pluginId, path)]) } }
        }
        viewModelScope.launch {
            library.state.collect { st ->
                val k = libraryKey(pluginId, path)
                _state.update {
                    it.copy(
                        inLibrary = st.items.any { i -> i.pluginId == pluginId && i.path == path },
                        read = st.read[k].orEmpty(),
                        resume = st.progress[k],
                    )
                }
            }
        }
    }

    /** Open cached details without contacting the source when available. */
    fun load() = fetch(force = false)

    /** Refresh source details while retaining the visible cached copy. */
    fun refresh() {
        if (!isLocal && !downloads.allowUpdate()) {
            _state.update { it.copy(warning = uiText(R.string.network_updates_wait)) }
            return
        }
        fetch(force = true)
    }

    private fun fetch(force: Boolean) {
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(error = null, warning = null, pagesLoading = false, refreshing = false) }

            val cached = cache.get(pluginId, path)
            val firstPage = cache.takeFirstPage(pluginId, path).takeUnless { force || cached != null }
            AppLog.d("cache", "novel $pluginId|$path: " + if (cached != null) "cache hit" else "cache miss")
            if (cached != null) {
                _state.update {
                    it.copy(novel = cached.novel, imageHeaders = cached.imageHeaders, fetchedAt = cached.fetchedAt, loading = false)
                }
                if (!force) return@launch // The page cache has no TTL.
            }

            if (cached == null && firstPage == null) {
                cache.catalog.get(pluginId, path)?.let { offline ->
                    val item = library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == path }
                    val minimal = offline.details().copy(name = item?.name ?: offline.name, cover = item?.cover,
                        status = item?.status ?: offline.details().status)
                    _state.update { it.copy(novel = minimal, imageHeaders = item?.imageHeaders.orEmpty(), loading = false) }
                }
            }

            // Keep visible cached details and the chapter list during refresh.
            val shown = _state.value.novel != null
            _state.update { it.copy(loading = !shown, refreshing = shown) }
            try {
                cache.withRefresh(pluginId, path) {
                    val previous = cache.get(pluginId, path)
                    if (!force && previous != null) {
                        _state.update {
                            it.copy(novel = previous.novel, imageHeaders = previous.imageHeaders,
                                fetchedAt = previous.fetchedAt, loading = false, refreshing = false)
                        }
                        return@withRefresh
                    }
                    val plugin = repo.novelSource(pluginId)
                    val headers = firstPage?.imageHeaders ?: plugin.meta.imageHeaders
                    val novel = plugin.loadChapterPages(path, firstPage?.novel, previous?.novel, novelPrefs.translator(pluginId, path),
                        onIdentified = { cache.identify(pluginId, path, it, previous?.novel) }) { partial ->
                        _state.update {
                            if (shown) it.copy(pagesLoading = partial.totalPages > 1)
                            else it.copy(novel = partial, loading = false, imageHeaders = headers,
                                pagesLoading = partial.totalPages > 1)
                        }
                    }
                    dev.sakura.app.data.ContentGuard.novel(novel, previous?.novel)
                    if (novel.chapters.isEmpty() && library.state.value.items.any { it.pluginId == pluginId && it.path == path && it.chapterCount > 0 })
                        throw java.io.IOException(uiText(R.string.invalid_source_response))
                    cache.put(pluginId, path, novel, headers)
                    library.updateMeta(pluginId, path, novel.cover, visibleCount(novel), status = novel.status)
                    AppLog.i("novel", "Novel $pluginId|$path updated: ${novel.chapters.size} chapters")
                    _state.update {
                        it.copy(novel = novel, imageHeaders = headers, fetchedAt = System.currentTimeMillis(),
                            refreshing = false, loading = false, pagesLoading = false)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = e.message ?: e.toString()
                AppLog.e("novel", "Failed to load novel $pluginId|$path", e)
                _state.update {
                    if (it.novel != null) {
                        // Keep existing details visible after a failed refresh.
                        it.copy(loading = false, refreshing = false, pagesLoading = false, warning = uiText(if (it.pagesLoading && !shown) R.string.ui_287 else R.string.ui_288, msg))
                    } else {
                        it.copy(loading = false, refreshing = false, error = msg)
                    }
                }
            }
        }
    }

    fun deleteLocal(onDeleted: () -> Unit, onError: (String) -> Unit) {
        if (!isLocal || _state.value.deletingLocal) return
        _state.update { it.copy(deletingLocal = true) }
        viewModelScope.launch {
            try {
                localDeletion.delete(path)
                onDeleted()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onError(uiText(R.string.ui_158, e.message ?: e)) }
            finally { _state.update { it.copy(deletingLocal = false) } }
        }
    }

    /** Toggle library membership. */
    fun toggleLibrary() {
        val s = _state.value
        val n = s.novel ?: return
        val existing = library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == path }
        if (existing != null) {
            if (isLocal) return // physical removal requires the same confirmation as library selection
            library.removeWithUndo(pluginId, path)?.let { undo ->
                _undo.tryEmit(dev.sakura.app.data.UndoAction(uiText(R.string.undo_library_removed), undo))
            }
        } else synchronized(RepositorySnapshot.monitor) {
            library.add(LibraryItem(pluginId, path, n.name, n.cover, s.imageHeaders, n.chapters.size, System.currentTimeMillis(), n.status))
            categories.setForNovel(pluginId, path, categories.state.value.defaultCategory())
        }
    }

    /** Persist translator selection and update the library chapter count. */
    fun setTranslator(name: String) {
        novelPrefs.setTranslator(pluginId, path, name)
        _state.update { it.copy(translator = name) }
        _state.value.novel?.let { library.updateMeta(pluginId, path, it.cover, visibleCount(it)) }
    }

    /** Remove all selected bookmarks if present, or bookmark every selected chapter. */
    fun toggleBookmarks(paths: Set<String>) {
        if (paths.isEmpty()) return
        val keys = paths.map { BookmarkRepository.key(pluginId, path, it) }
        if (paths.all { it in _state.value.bookmarks }) bookmarks.remove(keys) else bookmarks.add(keys)
    }

    /** Remove selected downloads if all exist, otherwise download missing chapters. */
    fun toggleDownloads(paths: Set<String>) {
        if (isLocal || paths.isEmpty()) return
        val st = _state.value
        if (paths.all { it in st.downloaded }) {
            downloads.remove(paths.map { BookmarkRepository.key(pluginId, path, it) })
        } else {
            downloads.download(pluginId, path, paths.filter { it !in st.downloaded })
        }
    }

    /** Download selected chapters that are not already saved. */
    fun downloadChapters(paths: Set<String>) {
        if (isLocal) return
        val todo = paths.filter { it !in _state.value.downloaded }
        if (todo.isNotEmpty()) downloads.download(pluginId, path, todo)
    }

    /** Remove only existing selected original downloads. */
    fun deleteDownloads(paths: Set<String>) {
        deleteChapters(paths, originals = true, translations = false)
    }

    /** Queue selected chapters for translation. */
    fun translateChapters(paths: Set<String>) {
        if (paths.isNotEmpty()) translationQueue.translate(pluginId, path, paths)
    }

    /** Delete selected translations without removing original downloads. */
    fun deleteTranslations(paths: Set<String>) {
        deleteChapters(paths, originals = false, translations = true)
    }

    suspend fun deletionSpace(paths: Set<String>): Pair<Int, Int> {
        val before = _state.value
        return downloads.availableCounts(
            paths.intersect(before.downloaded).mapTo(HashSet()) { BookmarkRepository.key(pluginId, path, it) },
            paths.intersect(before.translated).mapTo(HashSet()) { BookmarkRepository.key(pluginId, path, it) },
        )
    }

    fun deleteChapters(paths: Set<String>, originals: Boolean, translations: Boolean) {
        val before = _state.value
        if (before.deletingChapters || paths.any { it in before.downloading || it in before.translating }) return
        val originalKeys = if (originals) paths.intersect(before.downloaded).map { BookmarkRepository.key(pluginId, path, it) } else emptyList()
        val translatedKeys = if (translations) paths.intersect(before.translated).map { BookmarkRepository.key(pluginId, path, it) } else emptyList()
        _state.update { it.copy(deletingChapters = true) }
        viewModelScope.launch {
            try {
                val result = downloads.delete(originalKeys) + translationCache.delete(translatedKeys)
                operationMessages.emit(result.message())
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { operationMessages.emit(uiText(R.string.ui_025)) }
            finally { _state.update { it.copy(deletingChapters = false) } }
        }
    }

    fun setRead(paths: Set<String>, read: Boolean) {
        library.setRead(pluginId, path, paths, read)
    }

    /** Count chapters in the selected translator branch. */
    private fun visibleCount(novel: NovelDetails): Int {
        val tr = translatorsOf(novel.chapters)
        return visibleChapters(novel.chapters, tr, pickTranslator(tr, _state.value.translator)).size
    }

    fun setReversed(reversed: Boolean) { handle["reversed"] = reversed; _state.update { it.copy(reversed = reversed) } }

    /** Resolve the novel website URL through its source. */
    fun openInBrowser(onUrl: (String) -> Unit) {
        viewModelScope.launch {
            try {
                onUrl(repo.novelSource(pluginId).resolveUrl(path, true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(warning = uiText(R.string.ui_289, e.message)) }
            }
        }
    }
}
