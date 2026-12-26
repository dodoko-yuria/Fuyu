// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

internal enum class MangaStage { SOURCES, CATALOG, DETAILS, READER }

internal data class MangaState(
    val stage: MangaStage = MangaStage.SOURCES,
    val source: ParserMangaSource? = null,
    val query: String = "",
    val catalog: List<Manga> = emptyList(),
    val offset: Int = 0,
    val hasMore: Boolean = false,
    val manga: Manga? = null,
    val chapter: MangaChapter? = null,
    val session: MangaReaderSession? = null,
    val pageIndex: Int = 0,
    val mode: MangaReaderMode = MangaReaderMode.LTR,
    val crop: Boolean = false,
    val loading: Boolean = false,
    val error: Throwable? = null,
)

internal class MangaViewModel(private val repository: MangaRepository) : ViewModel() {
    val sources get() = repository.sources
    val revision get() = repository.revision
    val coverLoader get() = repository.coverLoader
    val entries = repository.shelf.entries
    private var openedFromShelf = false

    fun restore(entry: ShelfEntry): Manga? = repository.restore(entry)

    fun openSaved(entry: ShelfEntry): Boolean {
        val manga = repository.restore(entry) ?: return false
        openedFromShelf = true
        loadManga(manga)
        return true
    }

    fun toggleFavorite(manga: Manga) = repository.shelf.toggleFavorite(manga)
    fun isFavorite(manga: Manga): Boolean = repository.shelf.isFavorite(manga)
    private val _state = MutableStateFlow(MangaState(
        mode = repository.positions.mode,
        crop = repository.positions.crop,
    ))
    val state = _state.asStateFlow()
    private var request: Job? = null
    private var generation = 0L

    private fun cancelRequest() {
        generation++
        request?.cancel()
        request = null
    }

    private fun perform(block: suspend () -> Unit) {
        cancelRequest()
        val token = generation
        _state.update { it.copy(loading = true, error = null) }
        request = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == generation) _state.update { it.copy(error = e) }
            } finally {
                if (token == generation) _state.update { it.copy(loading = false) }
            }
        }
    }

    fun openSource(source: ParserMangaSource) {
        cancelRequest()
        _state.update { MangaState(stage = MangaStage.CATALOG, source = source, mode = it.mode, crop = it.crop) }
        fetchCatalog("", append = false)
    }

    fun search(query: String) = fetchCatalog(query.trim(), append = false)

    fun loadMore() {
        val s = _state.value
        if (!s.loading && s.hasMore) fetchCatalog(s.query, append = true)
    }

    private fun fetchCatalog(query: String, append: Boolean) {
        val old = _state.value
        val source = old.source ?: return
        val offset = if (append) old.offset else 0
        if (!append) _state.update { it.copy(query = query, catalog = emptyList(), offset = 0, hasMore = false) }
        perform {
            val result = repository.catalog(source, offset, query)
            currentCoroutineContext().ensureActive()
            val previous = if (append) old.catalog else emptyList()
            val merged = (previous + result).distinctBy { it.source.name to it.id }
            _state.update {
                it.copy(catalog = merged, offset = offset + result.size, hasMore = result.isNotEmpty() && merged.size > previous.size)
            }
        }
    }

    fun openManga(manga: Manga) {
        openedFromShelf = false
        loadManga(manga)
    }

    private fun loadManga(manga: Manga) {
        _state.update { it.copy(stage = MangaStage.DETAILS, manga = manga, chapter = null, session = null) }
        perform {
            val details = repository.details(manga)
            currentCoroutineContext().ensureActive()
            _state.update { it.copy(manga = details) }
        }
    }

    fun position(manga: Manga): MangaPosition? = repository.positions.get(manga.source.name, manga.id)

    fun resume(manga: Manga) {
        val last = position(manga)
        val chapters = manga.chapters.orEmpty()
        val chapter = chapters.firstOrNull { it.id == last?.chapterId } ?: chapters.firstOrNull() ?: return
        openChapter(chapter)
    }

    fun openChapter(chapter: MangaChapter) {
        val manga = _state.value.manga ?: return
        _state.value.session?.setVisible(emptyList())
        _state.update { it.copy(stage = MangaStage.READER, chapter = chapter, session = null, pageIndex = 0) }
        perform {
            val pages = repository.pages(chapter)
            currentCoroutineContext().ensureActive()
            val index = repository.positions.page(manga.source.name, manga.id, chapter.id).coerceIn(pages.indices)
            val session = MangaReaderSession(manga, chapter, pages, repository.pageCache)
            _state.update { it.copy(session = session, pageIndex = index) }
        }
    }

    fun selectPage(index: Int) {
        val state = _state.value
        val session = state.session ?: return
        if (index !in session.pages.indices) return
        if (index == state.pageIndex &&
            repository.positions.get(session.manga.source.name, session.manga.id) == MangaPosition(session.chapter.id, index)
        ) return
        repository.positions.save(session.manga.source.name, session.manga.id, session.chapter.id, index)
        repository.shelf.markRead(session.manga)
        _state.update { it.copy(pageIndex = index) }
    }

    fun adjacentChapter(delta: Int): MangaChapter? {
        val s = _state.value
        val chapter = s.chapter ?: return null
        // Branches are alternative chapter sequences, not pages to read twice.
        val chapters = s.manga?.chapters.orEmpty()
            .filter { it.branch == chapter.branch }
        val index = chapters.indexOfFirst { it.id == chapter.id }
        return if (index >= 0) chapters.getOrNull(index + delta) else null
    }

    fun setMode(mode: MangaReaderMode) {
        repository.positions.mode = mode
        _state.update { it.copy(mode = mode) }
    }

    fun toggleCrop() {
        val enabled = !_state.value.crop
        repository.positions.crop = enabled
        _state.update { it.copy(crop = enabled) }
    }

    fun retry() {
        val s = _state.value
        when (s.stage) {
            MangaStage.SOURCES -> Unit
            MangaStage.CATALOG -> fetchCatalog(s.query, append = s.catalog.isNotEmpty())
            MangaStage.DETAILS -> s.manga?.let(::openManga)
            MangaStage.READER -> s.chapter?.let(::openChapter)
        }
    }

    /** Returns false only at the source-list root, allowing the host navigator to go back. */
    fun back(): Boolean {
        val s = _state.value
        cancelRequest()
        s.session?.setVisible(emptyList())
        val stage = when (s.stage) {
            MangaStage.SOURCES -> return false
            MangaStage.CATALOG -> MangaStage.SOURCES
            MangaStage.DETAILS -> if (openedFromShelf) MangaStage.SOURCES else MangaStage.CATALOG
            MangaStage.READER -> MangaStage.DETAILS
        }
        _state.update { it.copy(stage = stage, session = null, chapter = null, loading = false, error = null) }
        return true
    }

    override fun onCleared() {
        _state.value.session?.setVisible(emptyList())
        super.onCleared()
    }
}
