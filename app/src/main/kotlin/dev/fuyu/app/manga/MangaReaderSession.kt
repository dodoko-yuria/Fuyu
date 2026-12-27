// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage

internal class MangaReaderSession(
    val manga: Manga,
    val chapter: MangaChapter,
    val pages: List<MangaPage>,
    private val cache: MangaPageCache,
    private val allowPreload: () -> Boolean = { true },
) {
    private val slots = DownloadSlots()
    private var visible = emptySet<Long>()

    suspend fun load(index: Int): CachedMangaPage = cache.load(chapter, pages[index], slots)
    suspend fun retry(index: Int) { cache.invalidate(chapter, pages[index]) }

    @Synchronized
    fun setVisible(indices: Collection<Int>) {
        val next = indices.mapNotNull { pages.getOrNull(it)?.id }.toSet()
        (visible - next).forEach { slots.setOnScreen(it, false) }
        (next - visible).forEach { slots.setOnScreen(it, true) }
        visible = next
    }

    /** Fetch the nearest following pages and one preceding page; viewport downloads take priority. */
    suspend fun preload(index: Int) = supervisorScope {
        if (!allowPreload()) return@supervisorScope
        readAheadIndices(index, pages.size).forEach { pageIndex ->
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
