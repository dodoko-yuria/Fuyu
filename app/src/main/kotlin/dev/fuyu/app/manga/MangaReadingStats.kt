// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ReadingCompletionRow
import dev.fuyu.app.data.ReadingStatRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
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
    private val app = context.applicationContext
    private val scope = AppPreferences.preferenceScope(context)
    private val prefs = context.roomPreferences("fuyu_reading_stats")
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(app).readingStats()

    private fun parseStats(raw: String): Pair<List<ReadingStat>, Boolean> {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList<ReadingStat>() to false
        var complete = true
        val entries = root.keys().asSequence().mapNotNull { id ->
            runCatching {
                val value = root.getJSONObject(id)
                val day = value.getString("day").also { LocalDate.parse(it) }
                val key = value.getString("key").also { require(it.matches(Regex("[0-9a-f]{64}"))) }
                ReadingStat(day, key, value.getString("title"),
                    value.getLong("millis").coerceAtLeast(0), value.getInt("chapters").coerceAtLeast(0))
            }.getOrElse {
                complete = false
                null
            }
        }.toList()
        return entries to complete
    }
    // Completion identities are separate from shelf read flags. Tokens retain their source key
    // when statistics are merged, so equal numeric chapter IDs from different sources stay distinct.
    private fun parseCompleted(raw: String): Pair<Map<String, Set<String>>, Boolean> {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap<String, Set<String>>() to false
        var complete = true
        val identities = linkedMapOf<String, Set<String>>()
        root.keys().forEach { key ->
            if (!key.matches(Regex("[0-9a-f]{64}"))) {
                complete = false
                return@forEach
            }
            val array = runCatching { root.getJSONArray(key) }.getOrElse {
                complete = false
                return@forEach
            }
            val tokens = linkedSetOf<String>()
            for (index in 0 until array.length()) {
                val token = try {
                    array.getString(index)
                } catch (_: Exception) {
                    complete = false
                    continue
                }
                val chapterId = token.substringAfterLast(':', "")
                if (token.substringBeforeLast(':', "") != key || chapterId.toLongOrNull() == null) {
                    complete = false
                } else {
                    tokens += token
                }
            }
            identities[key] = tokens
        }
        return identities to complete
    }

    private fun migrateLegacy() {
        if (migrations.getBoolean("reading_stats_relational_v1", false)) return
        val entriesRaw = prefs.getString("entries", "{}") ?: "{}"
        val completedRaw = prefs.getString("completed", "{}") ?: "{}"
        val (stats, statsComplete) = parseStats(entriesRaw)
        val (identities, identitiesComplete) = parseCompleted(completedRaw)
        check(AppPreferences.commitDatabaseWrite {
            dao.replace(scope, stats.map { it.toRow() }, identities.toRows())
        }) { "Could not migrate reading statistics to Room" }
        check(migrations.edit().putBoolean("reading_stats_relational_v1", true).commit()) {
            "Could not mark reading statistics migration complete"
        }
        val edit = prefs.edit()
        if (statsComplete) edit.remove("entries")
        if (identitiesComplete) edit.remove("completed")
        check(edit.commit()) { "Could not retire the old reading statistics snapshot" }
    }

    private fun ReadingStat.toRow() = ReadingStatRow(scope, day, key, title, millis, chapters)

    private fun Map<String, Set<String>>.toRows() = flatMap { (key, tokens) ->
        tokens.mapNotNull { token ->
            token.substringAfterLast(':').toLongOrNull()?.let { chapterId ->
                ReadingCompletionRow(scope, key, chapterId)
            }
        }
    }

    private suspend fun readStats(): List<ReadingStat> =
        dao.stats(scope).map { ReadingStat(it.day, it.titleKey, it.title, it.millis, it.chapters) }

    private suspend fun readCompleted(): Map<String, Set<String>> =
        dao.completions(scope).groupBy({ it.titleKey }, { "${it.titleKey}:${it.chapterId}" })
            .mapValues { (_, tokens) -> tokens.toSet() }

    private fun serializeStats(list: List<ReadingStat>) = JSONObject().apply {
        list.forEach { stat ->
            put(stat.day + ":" + stat.key, JSONObject().put("day", stat.day).put("key", stat.key)
                .put("title", stat.title).put("millis", stat.millis).put("chapters", stat.chapters))
        }
    }.toString()

    private fun serializeCompleted(identities: Map<String, Set<String>>) = JSONObject().apply {
        identities.forEach { (key, values) -> put(key, org.json.JSONArray(values.toList())) }
    }.toString()

    init { migrateLegacy() }
    private var completed = runBlocking(Dispatchers.IO) { readCompleted() }
    private val _entries = MutableStateFlow(runBlocking(Dispatchers.IO) { readStats() })
    val entries = _entries.asStateFlow()
    @Synchronized fun reload() {
        check(AppPreferences.awaitWrites()) { "Could not wait for reading-stat writes" }
        runBlocking(Dispatchers.IO) {
            completed = readCompleted()
            _entries.value = readStats()
        }
    }
    private fun save(list: List<ReadingStat>, identities: Map<String, Set<String>> = completed, durable: Boolean = false): Boolean {
        val statRows = list.map { it.toRow() }
        val completionRows = identities.toRows()
        val write: suspend () -> Unit = { dao.replace(scope, statRows, completionRows) }
        if (durable) {
            if (!AppPreferences.commitDatabaseWrite(write)) return false
        } else AppPreferences.enqueueDatabaseWrite(write)
        completed = identities
        _entries.value = list
        return true
    }

    @Synchronized
    fun backupValues(): Map<String, Any> = mapOf(
        "entries" to serializeStats(_entries.value),
        "completed" to serializeCompleted(completed),
    )

    @Synchronized
    fun restoreValues(values: Map<String, Any>): Boolean {
        val entriesRaw = values["entries"] as? String ?: return false
        val identitiesRaw = values["completed"] as? String ?: "{}"
        return save(parseStats(entriesRaw).first, parseCompleted(identitiesRaw).first, durable = true)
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
