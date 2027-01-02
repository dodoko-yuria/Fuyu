// SPDX-License-Identifier: GPL-3.0-only
// Page identity and backup fields adapted from Kotatsu-Redo Bookmark and BookmarkBackup.
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.MangaBookmarkRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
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
    private val app = context.applicationContext
    private val scope = AppPreferences.preferenceScope(context)
    private val prefs = context.roomPreferences("fuyu_bookmarks")
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(app).bookmarks()

    private fun parseLegacy(raw: String): Pair<List<MangaBookmark>, Boolean> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList<MangaBookmark>() to false
        var complete = true
        val entries = (0 until array.length()).mapNotNull { index ->
            runCatching { MangaBookmark.from(array.getJSONObject(index)) }.getOrElse {
                complete = false
                null
            }
        }
        return entries.distinctBy { it.key } to complete
    }

    private fun load(): List<MangaBookmark> {
        if (!migrations.getBoolean("bookmarks_relational_v1", false)) {
            val raw = prefs.getString("entries", "[]") ?: "[]"
            val (parsed, fullyParsed) = parseLegacy(raw)
            check(AppPreferences.commitDatabaseWrite { dao.replace(scope, parsed.mapIndexed { index, mark -> mark.toRow(index) }) }) {
                "Could not migrate bookmarks to Room"
            }
            check(migrations.edit().putBoolean("bookmarks_relational_v1", true).commit()) {
                "Could not mark bookmark migration complete"
            }
            if (fullyParsed) {
                check(prefs.edit().remove("entries").commit()) { "Could not retire the old bookmark snapshot" }
            }
        }
        return readBookmarks()
    }

    private fun readBookmarks(): List<MangaBookmark> {
        check(AppPreferences.awaitWrites()) { "Could not wait for bookmark writes" }
        return runBlocking(Dispatchers.IO) { dao.all(scope).map(::fromRow) }
    }

    private fun MangaBookmark.toRow(position: Int) = MangaBookmarkRow(
        scope = scope,
        bookmarkKey = key,
        sourceName = entry.source,
        mangaId = entry.id,
        chapterId = chapterId,
        chapterTitle = chapterTitle,
        pageId = pageId,
        pageIndex = pageIndex,
        offset = offset,
        createdAt = createdAt,
        sortOrder = position,
        entryJson = entry.json().toString(),
    )

    private fun fromRow(row: MangaBookmarkRow) = MangaBookmark(
        entry = ShelfEntry.from(JSONObject(row.entryJson)),
        chapterId = row.chapterId,
        chapterTitle = row.chapterTitle,
        pageId = row.pageId,
        pageIndex = row.pageIndex,
        offset = row.offset,
        createdAt = row.createdAt,
    )

    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Synchronized fun reload() { _entries.value = readBookmarks() }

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
        val unique = entries.distinctBy { it.key }
        val rows = unique.mapIndexed { index, mark -> mark.toRow(index) }
        check(AppPreferences.commitDatabaseWrite { dao.replace(scope, rows) }) { "Could not save bookmarks" }
        _entries.value = unique
    }

    @Synchronized
    fun restore(entries: List<MangaBookmark>) = save(entries)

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
