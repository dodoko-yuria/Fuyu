// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class MangaUpdate(val key: String, val count: Int, val time: Long)

/** A local journal of successful library update checks. */
internal class MangaUpdates(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_updates", Context.MODE_PRIVATE)
    private fun load(): List<MangaUpdate> = runCatching {
        val array = JSONArray(prefs.getString("events", "[]"))
        (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            MangaUpdate(item.getString("key"), item.getInt("count"), item.getLong("time"))
        }
    }.getOrDefault(emptyList())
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

    private fun save(events: List<MangaUpdate>) {
        val json = JSONArray().apply {
            events.forEach { put(JSONObject().put("key", it.key).put("count", it.count).put("time", it.time)) }
        }
        prefs.edit().putString("events", json.toString()).apply()
        _events.value = events
    }
}
