// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import java.time.LocalDate

internal data class ReadingStat(val day: String, val key: String, val title: String, val millis: Long, val chapters: Int)

internal data class ReadingTitleStat(val key: String, val title: String, val millis: Long, val chapters: Long)

/** Day buckets use local dates. Older v0.3.1 buckets retain their original format. */
internal object ReadingStatsSummary {
    private fun add(a: Long, b: Long): Long = a + b.coerceIn(0, Long.MAX_VALUE - a.coerceAtLeast(0))
    fun days(entries: List<ReadingStat>): Map<LocalDate, Long> {
        val result = mutableMapOf<LocalDate, Long>()
        entries.forEach { entry ->
            val day = runCatching { LocalDate.parse(entry.day) }.getOrNull() ?: return@forEach
            result[day] = add(result[day] ?: 0, entry.millis)
        }
        return result
    }
    fun minutesInLastDays(days: Map<LocalDate, Long>, today: LocalDate, count: Long): Long {
        require(count > 0)
        val start = today.minusDays(count - 1)
        return days.entries.filter { !it.key.isBefore(start) && !it.key.isAfter(today) }
            .fold(0L) { total, entry -> add(total, entry.value) } / 60_000
    }
    fun titles(entries: List<ReadingStat>): List<ReadingTitleStat> = entries.groupBy { it.key }.map { (key, rows) ->
        ReadingTitleStat(key, rows.lastOrNull { it.title.isNotBlank() }?.title.orEmpty(),
            rows.fold(0L) { total, row -> add(total, row.millis) },
            rows.fold(0L) { total, row -> add(total, row.chapters.toLong()) })
    }.sortedWith(compareByDescending<ReadingTitleStat> { it.millis }.thenBy { it.title }.thenBy { it.key })

    /** Merge only time buckets. Chapter IDs from different sources are never equated. */
    fun merge(entries: List<ReadingStat>, from: String, to: String, title: String): List<ReadingStat>? {
        if (from == to || entries.none { it.key == from }) return null
        val source = entries.filter { it.key == from || it.key == to }
        val combined = source.groupBy { it.day }.map { (day, rows) ->
            ReadingStat(day, to, title.ifBlank { rows.last().title },
                rows.fold(0L) { total, row -> add(total, row.millis) },
                rows.fold(0L) { total, row -> add(total, row.chapters.toLong()) }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
        return entries.filterNot { it.key == from || it.key == to } + combined
    }
}

/** Time is recorded while the reader is visible. Entries are aggregated by local day and title. */
internal class MangaReadingStats(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_reading_stats", Context.MODE_PRIVATE)
    private fun load(): List<ReadingStat> = runCatching {
        val root = JSONObject(prefs.getString("entries", "{}") ?: "{}")
        root.keys().asSequence().mapNotNull { id ->
            runCatching {
                val v = root.getJSONObject(id)
                val day = v.getString("day").also { LocalDate.parse(it) }
                ReadingStat(day, v.getString("key"), v.getString("title"),
                    v.getLong("millis").coerceAtLeast(0), v.getInt("chapters").coerceAtLeast(0))
            }.getOrNull()
        }.toList()
    }.getOrDefault(emptyList())
    // Completion identities are separate from shelf read flags. Tokens retain their source key
    // when statistics are merged, so equal numeric chapter IDs from different sources stay distinct.
    private fun loadCompleted(): Map<String, Set<String>> = runCatching {
        val root = JSONObject(prefs.getString("completed", "{}") ?: "{}")
        root.keys().asSequence().associateWith { key ->
            val array = root.getJSONArray(key)
            (0 until array.length()).mapTo(linkedSetOf()) { array.getString(it) }
        }
    }.getOrDefault(emptyMap())
    private var completed = loadCompleted()
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Synchronized fun reload() { completed = loadCompleted(); _entries.value = load() }
    private fun save(list: List<ReadingStat>, identities: Map<String, Set<String>> = completed, durable: Boolean = false): Boolean {
        val json = JSONObject().apply {
            list.forEach { s ->
                put(s.day + ":" + s.key, JSONObject().put("day", s.day).put("key", s.key)
                    .put("title", s.title).put("millis", s.millis).put("chapters", s.chapters))
            }
        }
        val ids = JSONObject().apply {
            identities.forEach { (key, values) -> put(key, org.json.JSONArray(values.toList())) }
        }
        val edit = prefs.edit().putString("entries", json.toString()).putString("completed", ids.toString())
        if (durable) {
            if (!edit.commit()) return false
        } else edit.apply()
        completed = identities
        _entries.value = list
        return true
    }
    private fun increment(key: String, title: String, millis: Long, chapter: Boolean,
        identities: Map<String, Set<String>> = completed) {
        val day = LocalDate.now().toString()
        val old = _entries.value.find { it.day == day && it.key == key }
        val previous = old?.millis ?: 0
        val value = ReadingStat(day, key, title, previous + millis.coerceIn(0, 60_000).coerceAtMost(Long.MAX_VALUE - previous),
            ((old?.chapters ?: 0).toLong() + if (chapter) 1 else 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        save(_entries.value.filterNot { it.day == day && it.key == key } + value, identities)
    }
    @Synchronized fun record(manga: Manga, millis: Long) {
        if (millis > 0) increment(mangaKey(manga.source.name, manga.id), manga.title, millis, false)
    }
    /** Count a chapter once when the reader reaches its end. Manual read flags do not count. */
    @Synchronized fun recordCompleted(key: String, title: String, chapterId: Long, legacyRead: Set<Long>) {
        // v0.3.1 stored counts without chapter identities. Preserve known read IDs conservatively.
        val existing = completed[key] ?: if (_entries.value.any { it.key == key && it.chapters > 0 }) {
            legacyRead.mapTo(linkedSetOf()) { "$key:$it" }
        } else emptySet()
        val token = "$key:$chapterId"
        if (token in existing) {
            if (key !in completed) save(_entries.value, completed + (key to existing))
            return
        }
        increment(key, title, 0, true, completed + (key to (existing + token)))
    }
    @Synchronized fun forget(key: String): Boolean =
        if (_entries.value.none { it.key == key }) false
        else save(_entries.value.filterNot { it.key == key }, completed - key, durable = true)
    @Synchronized fun merge(from: String, to: String, title: String,
        legacyFrom: Set<Long> = emptySet(), legacyTo: Set<Long> = emptySet()): Boolean {
        val merged = ReadingStatsSummary.merge(_entries.value, from, to, title) ?: return false
        fun known(key: String, legacy: Set<Long>): Set<String> = completed[key]
            ?: if (_entries.value.any { it.key == key && it.chapters > 0 }) legacy.mapTo(linkedSetOf()) { "$key:$it" } else emptySet()
        val identities = (completed - from) + (to to (known(from, legacyFrom) + known(to, legacyTo)))
        return save(merged, identities, durable = true)
    }
    @Synchronized fun clear(): Boolean = save(emptyList(), emptyMap(), durable = true)
}
