package dev.sakura.app.data

import dev.sakura.plugin.ChapterIdentity
import dev.sakura.plugin.ChapterItem
import dev.sakura.plugin.NovelDetails
import dev.sakura.plugin.NovelSource

/** Combines the pages in source order, preserving separate scanlator branches. */
internal suspend fun NovelSource.loadChapterPages(
    path: String,
    firstPage: NovelDetails? = null,
    previous: NovelDetails? = null,
    preferredScanlator: String? = null,
    onIdentified: suspend (NovelDetails) -> NovelDetails = { it },
    onPartial: ((NovelDetails) -> Unit)? = null,
): NovelDetails {
    val first = firstPage ?: parseNovel(path)
    ContentGuard.novel(first)
    val seen = hashSetOf<Pair<String, String?>>()
    val chapters = ArrayList<ChapterItem>(first.chapters.size)
    fun append(page: List<ChapterItem>) {
        for (chapter in page) if (seen.add(chapter.path to chapter.scanlator)) chapters.add(chapter)
    }
    var identityPrevious = previous?.chapters.orEmpty()
    suspend fun normalized(): NovelDetails {
        val candidate = first.copy(chapters = ChapterIdentity.distinct(chapters, identityPrevious, preferredScanlator))
        val result = onIdentified(candidate)
        if (previous == null && identityPrevious.isEmpty()) identityPrevious = result.chapters
        return result
    }
    append(first.chapters)
    onPartial?.invoke(normalized())
    for (page in 2..first.totalPages) {
        val next = parsePage(path, page.toString())
        ContentGuard.page(next)
        val before = chapters.size
        append(next)
        if (page % 5 == 0 && chapters.size > before) onPartial?.invoke(normalized())
    }
    return normalized()
}
