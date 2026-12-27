// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate

internal data class ReadingStat(val day: String, val key: String, val title: String, val millis: Long, val chapters: Int)

/** Time is recorded while the reader is visible. Entries are aggregated by local day and title. */
internal class MangaReadingStats(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_reading_stats", Context.MODE_PRIVATE)
    private fun load(): List<ReadingStat> = runCatching {
        val root = JSONObject(prefs.getString("entries", "{}") ?: "{}")
        root.keys().asSequence().mapNotNull { id ->
            runCatching {
                val v = root.getJSONObject(id)
                ReadingStat(v.getString("day"), v.getString("key"), v.getString("title"),
                    v.getLong("millis").coerceAtLeast(0), v.getInt("chapters").coerceAtLeast(0))
            }.getOrNull()
        }.toList()
    }.getOrDefault(emptyList())
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Synchronized fun reload() { _entries.value = load() }
    private fun save(list: List<ReadingStat>) {
        val json = JSONObject().apply {
            list.forEach { s ->
                put(s.day + ":" + s.key, JSONObject().put("day", s.day).put("key", s.key)
                    .put("title", s.title).put("millis", s.millis).put("chapters", s.chapters))
            }
        }
        prefs.edit().putString("entries", json.toString()).apply()
        _entries.value = list
    }
    @Synchronized fun record(manga: org.koitharu.kotatsu.parsers.model.Manga, millis: Long, chapter: Boolean = false) {
        if (millis <= 0 && !chapter) return
        val day = LocalDate.now(ZoneId.systemDefault()).toString()
        val key = mangaKey(manga.source.name, manga.id)
        val old = _entries.value.find { it.day == day && it.key == key }
        val value = ReadingStat(day, key, manga.title, (old?.millis ?: 0) + millis.coerceIn(0, 60_000),
            (old?.chapters ?: 0) + if (chapter) 1 else 0)
        save(_entries.value.filterNot { it.day == day && it.key == key } + value)
    }
    @Synchronized fun clear() { save(emptyList()) }
}
