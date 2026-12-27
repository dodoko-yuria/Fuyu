// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter

internal data class MangaBookmark(val entry: ShelfEntry, val chapterId: Long, val chapterTitle: String) {
    val key: String get() = mangaKey(entry.source, entry.id, chapterId)
}

internal class MangaBookmarks(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_bookmarks", Context.MODE_PRIVATE)
    private fun load(): List<MangaBookmark> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        (0 until array.length()).mapNotNull { i ->
            runCatching {
                val item = array.getJSONObject(i)
                MangaBookmark(ShelfEntry.from(item.getJSONObject("entry")), item.getLong("chapterId"), item.getString("chapterTitle"))
            }.getOrNull()
        }.distinctBy { it.key }
    }.getOrDefault(emptyList())
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()

    @Synchronized fun reload() { _entries.value = load() }

    @Synchronized fun toggle(manga: Manga, chapter: MangaChapter) {
        val mark = MangaBookmark(ShelfEntry.from(manga, false, 0), chapter.id, chapter.title.orEmpty())
        if (_entries.value.any { it.key == mark.key }) remove(mark.key)
        else save(listOf(mark) + _entries.value)
    }

    @Synchronized fun remove(key: String) = save(_entries.value.filterNot { it.key == key })

    @Synchronized fun copyTo(to: Manga, marks: List<MangaBookmark>, mapping: Map<Long, MangaChapter>, removeOriginal: Boolean) {
        val originalKeys = marks.mapTo(hashSetOf()) { it.key }
        val copied = marks.mapNotNull { mark -> mapping[mark.chapterId]?.let { chapter ->
            MangaBookmark(ShelfEntry.from(to, false, 0), chapter.id, chapter.title.orEmpty())
        } }
        val next = (copied + _entries.value.filterNot { removeOriginal && it.key in originalKeys }).distinctBy { it.key }
        val array = JSONArray().apply {
            next.forEach { put(JSONObject().put("entry", it.entry.json()).put("chapterId", it.chapterId).put("chapterTitle", it.chapterTitle)) }
        }
        check(prefs.edit().putString("entries", array.toString()).commit()) { "Could not save bookmarks" }
        _entries.value = next
    }

    private fun save(entries: List<MangaBookmark>) {
        val array = JSONArray().apply {
            entries.forEach { put(JSONObject().put("entry", it.entry.json()).put("chapterId", it.chapterId).put("chapterTitle", it.chapterTitle)) }
        }
        prefs.edit().putString("entries", array.toString()).apply()
        _entries.value = entries
    }
}
