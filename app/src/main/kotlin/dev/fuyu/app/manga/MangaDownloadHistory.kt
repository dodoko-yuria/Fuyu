// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow

internal data class DownloadResult(val entry: ShelfEntry, val chapterId: Long, val chapter: String,
    val status: String, val time: Long) {
    val key get() = mangaKey(entry.source, entry.id, chapterId)
    fun json() = JSONObject().put("entry", entry.json()).put("chapterId", chapterId)
        .put("chapter", chapter).put("status", status).put("time", time)
    companion object {
        fun from(o: JSONObject) = DownloadResult(ShelfEntry.from(o.getJSONObject("entry")), o.getLong("chapterId"),
            o.optString("chapter"), o.getString("status"), o.getLong("time"))
    }
}

/** A durable record also identifies interrupted work so it can be offered for retry. */
internal class MangaDownloadHistory(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_download_history", Context.MODE_PRIVATE)
    private fun load(key: String) = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        (0 until array.length()).mapNotNull { runCatching { DownloadResult.from(array.getJSONObject(it)) }.getOrNull() }
    }.getOrDefault(emptyList())
    private var pending = load("pending")
    private val _unfinished = MutableStateFlow(pending)
    val unfinished = _unfinished.asStateFlow()
    private val _queuePaused = MutableStateFlow(prefs.getBoolean("queuePaused", false))
    val queuePaused = _queuePaused.asStateFlow()
    @Synchronized fun setQueuePaused(value: Boolean) {
        check(prefs.edit().putBoolean("queuePaused", value).commit())
        _queuePaused.value = value
    }
    private val _results = kotlinx.coroutines.flow.MutableStateFlow(load("results"))
    val results = _results.asStateFlow()
    fun interrupted(): List<DownloadResult> = synchronized(this) { pending.toList() }
    private fun write(key: String, list: List<DownloadResult>) {
        prefs.edit().putString(key, JSONArray(list.map { it.json() }).toString()).apply()
    }
    @Synchronized fun start(item: DownloadResult) {
        pending = pending.filterNot { it.key == item.key } + item
        write("pending", pending)
        _unfinished.value = pending
    }
    @Synchronized fun finish(item: DownloadResult) {
        pending = pending.filterNot { it.key == item.key }
        write("pending", pending)
        _unfinished.value = pending
        val next = (listOf(item) + _results.value.filterNot { it.key == item.key }).take(300)
        write("results", next); _results.value = next
    }
    @Synchronized fun clearCompleted() {
        val remaining = _results.value.filterNot { it.status == "completed" }
        write("results", remaining)
        _results.value = remaining
    }
}
