// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState as PublicationState

/** Only successful checks update the record. Network failures leave the previous dates intact. */
internal class StaleTracks(context: Context) {
    private val prefs = context.roomPreferences("fuyu_stale_tracks")
    private data class Record(val state: String?, val last: Long, val log: Long, val checked: Long, val dates: List<Long>)
    private fun load(): MutableMap<String, Record> = runCatching {
        val root = JSONObject(prefs.getString("records", "{}") ?: "{}")
        root.keys().asSequence().associateWith { key ->
            val o = root.getJSONObject(key)
            val dates = o.optJSONArray("dates") ?: JSONArray()
            Record(o.optString("state").takeIf { it.isNotBlank() }, o.optLong("last"), o.optLong("log"),
                o.optLong("checked"), (0 until dates.length()).map { dates.getLong(it) })
        }.toMutableMap()
    }.getOrDefault(mutableMapOf())
    private val records = load()
    private fun track(record: Record) = StaleTrackPolicy.Track(0, PublicationState.entries.find { it.name == record.state },
        record.last, record.log, record.checked, record.dates)
    private fun staleKeys(now: Long) = records.filterValues { StaleTrackPolicy.isStale(track(it), now) }.keys.toSet()
    private val _stale = MutableStateFlow(staleKeys(System.currentTimeMillis()))
    val stale = _stale.asStateFlow()

    @Synchronized fun success(key: String, manga: Manga, added: Boolean, now: Long = System.currentTimeMillis()) {
        val old = records[key]
        val dates = manga.chapters.orEmpty().map { it.uploadDate }.filter { it > 0 }.distinctBy { it / DAY }
            .sortedDescending().take(8)
        val last = maxOf(old?.last ?: 0, dates.maxOrNull() ?: 0)
        val log = if (added) now else old?.log ?: 0
        records[key] = Record(manga.state?.name, last, log, now, dates.ifEmpty { old?.dates.orEmpty() })
        val current = staleKeys(now)
        val notified = prefs.getStringSet("notified", emptySet()).orEmpty().intersect(current)
        save()
        prefs.edit().putStringSet("notified", notified).apply()
        _stale.value = current
    }

    private fun save() {
        val json = JSONObject()
        records.forEach { (key, r) ->
            json.put(key, JSONObject().put("state", r.state).put("last", r.last).put("log", r.log)
                .put("checked", r.checked).put("dates", JSONArray(r.dates)))
        }
        prefs.edit().putString("records", json.toString()).apply()
    }

    @Synchronized fun pending(now: Long = System.currentTimeMillis()): Set<String> {
        val keys = staleKeys(now)
        _stale.value = keys
        if (!StaleTrackPolicy.canNotify(prefs.getLong("lastNotice", 0), now)) return emptySet()
        return keys - prefs.getStringSet("notified", emptySet()).orEmpty()
    }

    @Synchronized fun notified(keys: Set<String>, now: Long = System.currentTimeMillis()) {
        val all = prefs.getStringSet("notified", emptySet()).orEmpty() + keys
        prefs.edit().putStringSet("notified", all).putLong("lastNotice", now).apply()
    }

    companion object { private const val DAY = 86_400_000L }
}
