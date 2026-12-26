// Adapted from Kotatsu-Redo, GPL-3.0, b9fbfc46ab34c1927804f79e22fd76f6eae81d63.
package dev.fuyu.app.reader

import android.util.LongSparseArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import kotlin.math.abs

private const val PAGES_TRIM_THRESHOLD = 120

/**
 * Where to go for a saved position in [pages]: the page itself or, if it has since been hidden, the next
 * one still there, or else the last one before it. Null if the chapter is not in the list at all.
 *
 * Goes by the pages' own numbers and not by where they are in the list: right-to-left readers hand over the
 * list back to front, where the first page numbered at least [page] is the last page of the chapter.
 */
internal fun List<ReaderPage>.indexOfPosition(chapterId: Long, page: Int): Int? {
	var next: Int? = null
	var previous: Int? = null
	for (i in indices) {
		val item = this[i]
		if (item.chapterId != chapterId) {
			continue
		}
		when {
			item.index == page -> return i
			item.index > page -> if (next == null || item.index < this[next].index) next = i
			else -> if (previous == null || item.index > this[previous].index) previous = i
		}
	}
	return next ?: previous
}

class ChaptersLoader(
	private val sources: MangaLoaderContext,
) {

	private val chapters = LongSparseArray<MangaChapter>()
	private val chapterPages = ChapterPages()
	private val mutex = Mutex()

	val size: Int
		get() = chapters.size()

	suspend fun init(manga: Manga) = mutex.withLock {
		chapters.clear()
		manga.chapters.orEmpty().forEach {
			chapters.put(it.id, it)
		}
	}

	/**
	 * Adds the chapter after or before [currentId], dropping the one at the far end once there are many pages.
	 *
	 * The chapter at the far end is kept while it is [readingChapterId] or right next to it. Inside a chapter of a page or two
	 * both ends are in reach at once: loading the one before dropped the one just left, which was then loaded again, dropping
	 * the one before, for as long as the reader kept scrolling - neither end could ever be reached.
	 */
	suspend fun loadPrevNextChapter(
		manga: Manga,
		currentId: Long,
		isNext: Boolean,
		readingChapterId: Long? = null,
	): Boolean {
		val chapters = manga.chapters.orEmpty()
		val predicate: (MangaChapter) -> Boolean = { it.id == currentId }
		val index = if (isNext) chapters.indexOfFirst(predicate) else chapters.indexOfLast(predicate)
		if (index == -1) return false
		val newChapter = chapters.getOrNull(if (isNext) index + 1 else index - 1) ?: return false
		val newPages = loadChapter(newChapter.id)
		mutex.withLock {
			if (chapterPages.chaptersSize > 1 && chapterPages.size > PAGES_TRIM_THRESHOLD) {
				val farChapterId = if (isNext) chapterPages.first().chapterId else chapterPages.last().chapterId
				if (!isNextToReading(chapters, farChapterId, readingChapterId)) {
					if (isNext) {
						chapterPages.removeFirst()
					} else {
						chapterPages.removeLast()
					}
				}
			}
			if (isNext) {
				chapterPages.addLast(newChapter.id, newPages)
			} else {
				chapterPages.addFirst(newChapter.id, newPages)
			}
		}
		return true
	}
	suspend fun loadSingleChapter(chapterId: Long): Boolean {
		val pages = loadChapter(chapterId)
		return mutex.withLock {
			chapterPages.clear()
			chapterPages.addLast(chapterId, pages)
			pages.isNotEmpty()
		}
	}

	fun peekChapter(chapterId: Long): MangaChapter? = chapters[chapterId]

	fun hasPages(chapterId: Long): Boolean {
		return chapterId in chapterPages
	}

	fun getPages(chapterId: Long): List<MangaPage> = synchronized(chapterPages) {
		return chapterPages.subList(chapterId).map { it.toMangaPage() }
	}

	fun getPagesCount(chapterId: Long): Int {
		return chapterPages.size(chapterId)
	}

	fun last() = chapterPages.last()

	fun first() = chapterPages.first()

	/** The page right before or after another, hidden or not, as long as it is in the same chapter. */
	fun findNeighbour(pageId: Long, isBefore: Boolean): ReaderPage? {
		val pages = chapterPages.toList()
		val index = pages.indexOfFirst { it.id == pageId }
		if (index < 0) {
			return null
		}
		return pages.getOrNull(if (isBefore) index - 1 else index + 1)?.takeIf { it.chapterId == pages[index].chapterId }
	}

	private fun isNextToReading(chapters: List<MangaChapter>, chapterId: Long, readingChapterId: Long?): Boolean {
		if (readingChapterId == null) {
			return false
		}
		val index = chapters.indexOfFirst { it.id == chapterId }
		val readingIndex = chapters.indexOfFirst { it.id == readingChapterId }
		return index >= 0 && readingIndex >= 0 && abs(index - readingIndex) <= 1
	}

	private suspend fun loadChapter(chapterId: Long): List<ReaderPage> = withContext(Dispatchers.IO) {
		val chapter = checkNotNull(chapters[chapterId]) { "Requested chapter not found" }
		val source = requireNotNull(sources.parsers.findSource(chapter.source.name))
		val pages = sources.newParserInstance(source).getPages(chapter)
		pages.mapIndexed { index, page -> ReaderPage(page, index, chapterId) }
	}

	suspend fun snapshot(): List<ReaderPage> = mutex.withLock { chapterPages.toList() }
}
