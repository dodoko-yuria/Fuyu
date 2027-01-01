// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage

internal data class ReaderChapterPages(val chapter: MangaChapter, val pages: List<MangaPage>)

internal data class ReaderPageRef(
    val chapter: MangaChapter,
    val page: MangaPage,
    val chapterIndex: Int,
)

internal data class MangaReaderContent(
    val chapters: List<ReaderChapterPages>,
    val pages: List<ReaderPageRef>,
) {
    companion object {
        fun create(chapters: List<ReaderChapterPages>) = MangaReaderContent(
            chapters = chapters.toList(),
            pages = chapters.flatMap { entry ->
                entry.pages.mapIndexed { index, page -> ReaderPageRef(entry.chapter, page, index) }
            },
        )
    }
}

internal class MangaReaderSession(
    val manga: Manga,
    val chapter: MangaChapter,
    pages: List<MangaPage>,
    private val cache: MangaPageCache,
    private val allowPreload: () -> Boolean = { true },
) {
    private val slots = DownloadSlots()
    private val slotIds = mutableMapOf<Pair<Long, Long>, Long>()
    private var nextSlotId = 0L
    private val _ready = MutableStateFlow<Map<Pair<Long, Long>, CachedMangaPage>>(emptyMap())
    val ready = _ready.asStateFlow()

    fun readyPage(index: Int): CachedMangaPage? = pageAt(index)?.let { ref ->
        _ready.value[ref.chapter.id to ref.page.id]?.takeIf { it.file.isFile && it.file.length() > 0 }
    }
    private var visible = emptySet<Pair<Long, Long>>()
    private val _visiblePages = MutableStateFlow(emptySet<Pair<Long, Long>>())
    val visiblePages = _visiblePages.asStateFlow()
    private val _content = MutableStateFlow(MangaReaderContent.create(listOf(ReaderChapterPages(chapter, pages))))
    val content = _content.asStateFlow()
    val pages: List<MangaPage> get() = _content.value.pages.map { it.page }
    val pageCount: Int get() = _content.value.pages.size

    fun pageAt(index: Int): ReaderPageRef? = _content.value.pages.getOrNull(index)
    fun pageIndex(chapterId: Long, chapterIndex: Int): Int? =
        _content.value.pages.indexOfFirst { it.chapter.id == chapterId && it.chapterIndex == chapterIndex }
            .takeIf { it >= 0 }
    fun chapterPageCount(chapterId: Long): Int =
        _content.value.chapters.firstOrNull { it.chapter.id == chapterId }?.pages?.size ?: 0
    fun hasChapter(chapterId: Long): Boolean = _content.value.chapters.any { it.chapter.id == chapterId }
    fun canPreload(): Boolean = allowPreload()
    fun pageKey(index: Int): String? = pageAt(index)?.let { mangaKey(it.chapter.id, it.page.id) }

    suspend fun load(index: Int): CachedMangaPage {
        val ref = requireNotNull(pageAt(index))
        val page = cache.load(ref.chapter, ref.page, slots, slotId(ref.chapter.id, ref.page.id))
        synchronized(this) {
            val next = LinkedHashMap(_ready.value)
            val key = ref.chapter.id to ref.page.id
            next.remove(key)
            next[key] = page
            while (next.size > 64) next.remove(next.keys.first())
            _ready.value = next
        }
        return page
    }

    suspend fun retry(index: Int) {
        val ref = requireNotNull(pageAt(index))
        synchronized(this) { _ready.value = _ready.value - (ref.chapter.id to ref.page.id) }
        cache.invalidate(ref.chapter, ref.page)
    }

    @Synchronized
    fun append(chapter: MangaChapter, pages: List<MangaPage>): Boolean =
        include(ReaderChapterPages(chapter, pages), atStart = false)

    @Synchronized
    fun prepend(chapter: MangaChapter, pages: List<MangaPage>): Boolean =
        include(ReaderChapterPages(chapter, pages), atStart = true)

    private fun include(entry: ReaderChapterPages, atStart: Boolean): Boolean {
        val current = _content.value.chapters
        if (current.any { it.chapter.id == entry.chapter.id }) return false
        val next = if (atStart) listOf(entry) + current else current + entry
        _content.value = MangaReaderContent.create(next)
        return true
    }

    @Synchronized
    fun setVisible(indices: Collection<Int>) {
        val next = indices.mapNotNull { pageAt(it)?.let { page ->
            val key = page.chapter.id to page.page.id
            key to slotId(key.first, key.second)
        } }.toMap()
        val oldSlotIds = visible.mapTo(HashSet()) { slotId(it.first, it.second) }
        val nextSlotIds = next.values.toSet()
        (oldSlotIds - nextSlotIds).forEach { slots.setOnScreen(it, false) }
        (nextSlotIds - oldSlotIds).forEach { slots.setOnScreen(it, true) }
        visible = next.keys
        _visiblePages.value = visible
    }

    @Synchronized
    private fun slotId(chapterId: Long, pageId: Long): Long =
        slotIds.getOrPut(chapterId to pageId) { ++nextSlotId }

    /** Fetch the nearest following pages and one preceding page; viewport downloads take priority. */
    suspend fun preload(index: Int) = supervisorScope {
        if (!allowPreload()) return@supervisorScope
        readAheadIndices(index, pageCount).forEach { pageIndex ->
            launch {
                try { load(pageIndex) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* A foreground request will retry and report the error. */ }
            }
        }
    }
}

internal fun readAheadIndices(index: Int, count: Int): List<Int> =
    if (count <= 0 || index !in 0 until count) emptyList()
    else listOf(index + 1, index + 2, index + 3, index - 1).filter { it in 0 until count }
