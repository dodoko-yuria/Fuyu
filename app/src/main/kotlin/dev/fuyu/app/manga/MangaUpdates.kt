// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.MangaUpdateRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

internal data class MangaUpdate(val key: String, val count: Int, val time: Long)

/** A local journal of successful library update checks. */
internal class MangaUpdates(context: Context) {
    private val prefs = context.roomPreferences("fuyu_updates")
    private val scope = AppPreferences.preferenceScope(context)
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(context.applicationContext).mangaUpdates()

    private fun parse(raw: String): Pair<List<MangaUpdate>, Boolean> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList<MangaUpdate>() to false
        var complete = true
        val entries = (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                MangaUpdate(item.getString("key"), item.getInt("count"), item.getLong("time"))
            }.getOrElse {
                complete = false
                null
            }
        }
        return entries.distinctBy { it.key } to complete
    }

    private fun migrateLegacy() {
        if (migrations.getBoolean("updates_relational_v1", false)) return
        val raw = prefs.getString("events", "[]") ?: "[]"
        val (events, fullyParsed) = parse(raw)
        check(AppPreferences.commitDatabaseWrite {
            dao.replace(scope, events.mapIndexed { index, event ->
                MangaUpdateRow(scope, event.key, event.count, event.time, index)
            })
        }) { "Could not migrate update history to Room" }
        check(migrations.edit().putBoolean("updates_relational_v1", true).commit()) {
            "Could not mark update-history migration complete"
        }
        if (fullyParsed) {
            check(prefs.edit().remove("events").commit()) { "Could not retire the old update history" }
        }
    }

    init { migrateLegacy() }

    private fun load(): List<MangaUpdate> = runBlocking(Dispatchers.IO) {
        check(AppPreferences.awaitWrites()) { "Could not wait for update-history writes" }
        dao.all(scope).map { MangaUpdate(it.titleKey, it.count, it.time) }
    }

    private val _events = MutableStateFlow(load())
    @Synchronized fun reload() { _events.value = load() }
    val events = _events.asStateFlow()

    @Synchronized
    fun add(key: String, count: Int) {
        val previous = _events.value.find { it.key == key }
        val event = MangaUpdate(key, count + (previous?.count ?: 0), System.currentTimeMillis())
        save((listOf(event) + _events.value.filterNot { it.key == key }).take(500))
    }

    @Synchronized fun clear() = save(emptyList())

    @Synchronized fun copyIfAbsent(from: String, to: String) {
        val old = _events.value.find { it.key == from } ?: return
        if (_events.value.none { it.key == to }) save((listOf(old.copy(key = to)) + _events.value).take(500))
    }

    @Synchronized
    fun backupEvents(): String = JSONArray().apply {
        _events.value.forEach { put(JSONObject().put("key", it.key).put("count", it.count).put("time", it.time)) }
    }.toString()

    @Synchronized
    fun restoreEvents(raw: String) = save(parse(raw).first)

    private fun save(events: List<MangaUpdate>) {
        val unique = events.distinctBy { it.key }
        val rows = unique.mapIndexed { index, event -> MangaUpdateRow(scope, event.key, event.count, event.time, index) }
        AppPreferences.enqueueDatabaseWrite { dao.replace(scope, rows) }
        _events.value = unique
    }
}
