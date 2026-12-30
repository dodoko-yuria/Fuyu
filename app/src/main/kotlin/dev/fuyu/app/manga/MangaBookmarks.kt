// SPDX-License-Identifier: GPL-3.0-only
// Page identity and backup fields adapted from Kotatsu-Redo Bookmark and BookmarkBackup.
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter

internal data class MangaBookmark(
    val entry: ShelfEntry, val chapterId: Long, val chapterTitle: String,
    val pageId: Long? = null, val pageIndex: Int? = null,
    val offset: Float = 0f, val createdAt: Long = 0,
) {
    // Indices are zero-based. Chapter-only records keep their original key.
    val key: String get() = if (pageIndex == null) mangaKey(entry.source, entry.id, chapterId)
        else mangaKey(entry.source, entry.id, chapterId, "page", pageId ?: "index:$pageIndex")

    fun json(forBackup: Boolean = false) = JSONObject().put("entry", (if (forBackup) bookmarkBackupEntry(entry) else entry).json()).put("chapterId", chapterId)
        .put("chapterTitle", chapterTitle).put("pageIndex", pageIndex).put("pageId", pageId)
        .put("offset", offset.toDouble()).put("createdAt", createdAt)

    companion object {
        fun from(item: JSONObject): MangaBookmark {
            val index = if (item.isNull("pageIndex")) null else item.getInt("pageIndex").also { require(it >= 0) }
            val id = if (item.isNull("pageId") || index == null) null else item.getLong("pageId")
            val offset = item.optDouble("offset", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            return MangaBookmark(ShelfEntry.from(item.getJSONObject("entry")), item.getLong("chapterId"),
                item.getString("chapterTitle"), id, index, offset, item.optLong("createdAt", 0))
        }
    }
}

/** A stable page ID takes precedence. An index is used only for records without one. */
internal fun bookmarkPageIndex(mark: MangaBookmark, pageIds: List<Long>): Int? {
    if (mark.pageIndex == null) return if (pageIds.isEmpty()) null else 0
    return if (mark.pageId != null) pageIds.indexOf(mark.pageId).takeIf { it >= 0 }
        else mark.pageIndex.takeIf { it in pageIds.indices }
}

internal fun mergeBookmarks(existing: List<MangaBookmark>, incoming: List<MangaBookmark>) =
    (existing + incoming).distinctBy { it.key }

internal fun transferBookmark(mark: MangaBookmark, destination: ShelfEntry, chapterId: Long, chapterTitle: String) =
    mark.copy(entry = destination, chapterId = chapterId, chapterTitle = chapterTitle, pageId = null)

/** Covers can be temporary authenticated URLs and are unnecessary for restoring a bookmark. */
internal fun bookmarkBackupEntry(entry: ShelfEntry) = entry.copy(cover = null, largeCover = null)

internal class MangaBookmarks(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_bookmarks", Context.MODE_PRIVATE)
    private fun load(): List<MangaBookmark> = runCatching { parse(prefs.getString("entries", "[]") ?: "[]") }
        .getOrDefault(emptyList())
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Synchronized fun reload() { _entries.value = load() }

    @Synchronized fun toggle(manga: Manga, chapter: MangaChapter) =
        toggle(MangaBookmark(ShelfEntry.from(manga, false, 0), chapter.id, chapter.title.orEmpty(),
            createdAt = System.currentTimeMillis()))

    @Synchronized fun togglePage(manga: Manga, page: ReaderPageRef, offset: Float) =
        toggle(MangaBookmark(ShelfEntry.from(manga, false, 0), page.chapter.id, page.chapter.title.orEmpty(),
            page.page.id, page.chapterIndex, offset.coerceIn(0f, 1f), System.currentTimeMillis()))

    private fun toggle(mark: MangaBookmark) {
        val existing = _entries.value.find { it.key == mark.key ||
            (mark.pageIndex != null && it.entry.key == mark.entry.key && it.chapterId == mark.chapterId &&
                it.pageIndex == mark.pageIndex && (it.pageId == null || mark.pageId == null)) }
        if (existing != null) remove(existing.key) else save(listOf(mark) + _entries.value)
    }

    @Synchronized fun remove(key: String) = save(_entries.value.filterNot { it.key == key })

    @Synchronized fun copyTo(to: Manga, marks: List<MangaBookmark>, mapping: Map<Long, MangaChapter>, removeOriginal: Boolean) {
        val copied = marks.mapNotNull { mark -> mapping[mark.chapterId]?.let { chapter ->
            // Page IDs belong to the source. Keep the index and original if correspondence is unknown.
            transferBookmark(mark, ShelfEntry.from(to, false, 0), chapter.id, chapter.title.orEmpty())
        } }
        val removable = if (removeOriginal) marks.filter { it.pageIndex == null && it.chapterId in mapping }.mapTo(hashSetOf()) { it.key }
            else emptySet()
        save(mergeBookmarks(_entries.value.filterNot { it.key in removable }, copied))
    }

    private fun save(entries: List<MangaBookmark>) {
        val array = JSONArray().apply { entries.forEach { put(it.json()) } }
        check(prefs.edit().putString("entries", array.toString()).commit()) { "Could not save bookmarks" }
        _entries.value = entries
    }

    companion object {
        fun parse(raw: String): List<MangaBookmark> {
            val array = JSONArray(raw)
            return (0 until array.length()).mapNotNull { runCatching { MangaBookmark.from(array.getJSONObject(it)) }.getOrNull() }
                .distinctBy { it.key }
        }
        fun serialize(marks: List<MangaBookmark>) = JSONArray().apply { marks.forEach { put(it.json()) } }.toString()
        fun backup(marks: List<MangaBookmark>) = JSONArray().apply { marks.forEach { put(it.json(forBackup = true)) } }.toString()
    }
}
