// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.DownloadHistoryRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
    private val prefs = context.roomPreferences("fuyu_download_history")
    private val scope = AppPreferences.preferenceScope(context)
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(context.applicationContext).downloadHistory()

    private fun legacy(raw: String): Pair<List<DownloadResult>, Boolean> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList<DownloadResult>() to false
        var complete = true
        val entries = (0 until array.length()).mapNotNull { index ->
            runCatching { DownloadResult.from(array.getJSONObject(index)) }.getOrElse {
                complete = false
                null
            }
        }
        return entries.distinctBy { it.key } to complete
    }

    private fun DownloadResult.toRow(bucket: String, position: Int) = DownloadHistoryRow(
        scope = scope,
        bucket = bucket,
        recordKey = key,
        sourceName = entry.source,
        mangaId = entry.id,
        chapterId = chapterId,
        chapter = chapter,
        status = status,
        time = time,
        sortOrder = position,
        entryJson = entry.json().toString(),
    )

    private fun fromRow(row: DownloadHistoryRow) = DownloadResult(
        entry = ShelfEntry.from(JSONObject(row.entryJson)),
        chapterId = row.chapterId,
        chapter = row.chapter,
        status = row.status,
        time = row.time,
    )

    private fun migrateLegacy() {
        if (migrations.getBoolean("download_history_relational_v1", false)) return
        val pendingRaw = prefs.getString("pending", "[]") ?: "[]"
        val resultsRaw = prefs.getString("results", "[]") ?: "[]"
        val (pending, pendingComplete) = legacy(pendingRaw)
        val (results, resultsComplete) = legacy(resultsRaw)
        check(AppPreferences.commitDatabaseWrite {
            dao.replace(scope, "pending", pending.mapIndexed { index, item -> item.toRow("pending", index) })
            dao.replace(scope, "results", results.mapIndexed { index, item -> item.toRow("results", index) })
        }) { "Could not migrate download history to Room" }
        check(migrations.edit().putBoolean("download_history_relational_v1", true).commit()) {
            "Could not mark download-history migration complete"
        }
        val edit = prefs.edit()
        if (pendingComplete) edit.remove("pending")
        if (resultsComplete) edit.remove("results")
        check(edit.commit()) { "Could not retire the old download history" }
    }

    init { migrateLegacy() }

    private fun load(bucket: String) = runBlocking(Dispatchers.IO) {
        check(AppPreferences.awaitWrites()) { "Could not wait for download-history writes" }
        dao.all(scope, bucket).map(::fromRow)
    }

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
        val bucket = key
        val rows = list.distinctBy { it.key }.mapIndexed { index, item -> item.toRow(bucket, index) }
        AppPreferences.enqueueDatabaseWrite { dao.replace(scope, bucket, rows) }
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
