// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ReadingPositionRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.koitharu.kotatsu.parsers.model.Manga
import java.security.MessageDigest

internal enum class MangaReaderMode { LTR, RTL, VERTICAL, WEBTOON, DOUBLE_LTR, DOUBLE_RTL }

internal data class MangaPosition(val chapterId: Long, val pageIndex: Int)

internal fun mangaKey(vararg parts: Any): String {
    val digest = MessageDigest.getInstance("SHA-256")
    parts.forEach { part ->
        val bytes = part.toString().toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** Progress is scoped by parser source, manga, and chapter, independently for each source and manga. */
internal class MangaPositions(context: Context) {
    private val app = context.applicationContext
    private val scope = AppPreferences.preferenceScope(context)
    private val prefs = context.roomPreferences("fuyu_manga_positions")
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(app).readingPositions()
    private val positionKey = Regex("(last|page|offset|progress):[0-9a-f]{64}")
    init { migrateLegacy() }

    private fun migrateLegacy() {
        if (migrations.getBoolean("positions_relational_v1", false)) return
        val values = prefs.all
        val rows = values.mapNotNull { (key, value) -> legacyRow(key, value) }
        check(AppPreferences.commitDatabaseWrite { dao.replace(scope, rows) }) {
            "Could not migrate reading positions to Room"
        }
        check(migrations.edit().putBoolean("positions_relational_v1", true).commit()) {
            "Could not mark reading-position migration complete"
        }
        val edit = prefs.edit()
        rows.map { it.recordKey }.forEach(edit::remove)
        check(edit.commit()) { "Could not retire the old reading-position records" }
    }

    private fun legacyRow(key: String, value: Any?): ReadingPositionRow? {
        if (!positionKey.matches(key)) return null
        return when {
            key.startsWith("last:") && value is Long ->
                ReadingPositionRow(scope, key, "last", longValue = value, intValue = null, floatValue = null)
            key.startsWith("page:") && value is Int ->
                ReadingPositionRow(scope, key, "page", longValue = null, intValue = value.coerceAtLeast(0), floatValue = null)
            (key.startsWith("offset:") || key.startsWith("progress:")) && value is Float ->
                ReadingPositionRow(scope, key, if (key.startsWith("offset:")) "offset" else "progress",
                    longValue = null, intValue = null, floatValue = value.coerceIn(0f, 1f))
            else -> null
        }
    }

    private fun readRecords(): MutableMap<String, ReadingPositionRow> {
        check(AppPreferences.awaitWrites()) { "Could not wait for reading-position writes" }
        return runBlocking(Dispatchers.IO) { dao.all(scope).associateBy { it.recordKey }.toMutableMap() }
    }

    private val records = readRecords()

    private fun record(key: String): ReadingPositionRow? = records[key]

    @Synchronized
    private fun writeRecords(rows: List<ReadingPositionRow>, removals: Set<String> = emptySet(), wait: Boolean = false) {
        val scope = this.scope
        val positionDao = dao
        val write: suspend () -> Unit = {
            removals.toList().chunked(500).forEach { keys -> positionDao.delete(scope, keys) }
            if (rows.isNotEmpty()) positionDao.put(rows)
        }
        if (wait) {
            check(AppPreferences.commitDatabaseWrite(write)) { "Could not save reading positions" }
        } else {
            AppPreferences.enqueueDatabaseWrite(write)
        }
        removals.forEach(records::remove)
        rows.forEach { records[it.recordKey] = it }
    }

    private fun ReadingPositionRow.legacyValue(): Any = when (kind) {
        "last" -> requireNotNull(longValue)
        "page" -> requireNotNull(intValue)
        "offset", "progress" -> requireNotNull(floatValue)
        else -> error("Unknown reading-position kind")
    }

    @Synchronized
    fun exportState(): Map<String, Any> = buildMap {
        prefs.all.forEach { (key, value) ->
            if (value != null && (!positionKey.matches(key) || key in records)) put(key, value)
        }
        records.values.forEach { put(it.recordKey, it.legacyValue()) }
    }

    @Synchronized
    fun restoreState(values: Map<String, Any>) {
        val positionRows = values.mapNotNull { (key, value) -> legacyRow(key, value) }
        val settings = values.filterKeys { !positionKey.matches(it) }
        check(AppPreferences.commitDatabaseWrite { dao.replace(scope, positionRows) }) {
            "Could not restore reading positions"
        }
        val edit = prefs.edit().clear()
        settings.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                else -> error("Unsupported reading-position setting")
            }
        }
        check(edit.commit()) { "Could not restore reader settings" }
        records.clear()
        positionRows.forEach { records[it.recordKey] = it }
    }

    @Synchronized
    fun get(source: String, mangaId: Long): MangaPosition? {
        val row = record("last:${mangaKey(source, mangaId)}") ?: return null
        val chapter = row.longValue ?: return null
        return MangaPosition(chapter, page(source, mangaId, chapter))
    }

    @Synchronized
    fun page(source: String, mangaId: Long, chapterId: Long): Int =
        record("page:${mangaKey(source, mangaId, chapterId)}")?.intValue?.coerceAtLeast(0) ?: 0

    @Synchronized
    fun offset(source: String, mangaId: Long, chapterId: Long, pageId: Long): Float =
        record("offset:${mangaKey(source, mangaId, chapterId, pageId)}")?.floatValue?.coerceIn(0f, 1f) ?: 0f

    @Synchronized
    fun saveOffset(source: String, mangaId: Long, chapterId: Long, pageId: Long, fraction: Float) {
        val value = fraction.coerceIn(0f, 1f)
        writeRecords(
            listOf(
                ReadingPositionRow(scope, "offset:${mangaKey(source, mangaId, chapterId, pageId)}", "offset", null, null, value),
                ReadingPositionRow(scope, "progress:${mangaKey(source, mangaId, chapterId)}", "progress", null, null, value),
            ),
        )
    }

    @Synchronized
    fun save(source: String, mangaId: Long, chapterId: Long, pageIndex: Int) {
        writeRecords(
            listOf(
                ReadingPositionRow(scope, "last:${mangaKey(source, mangaId)}", "last", chapterId, null, null),
                ReadingPositionRow(
                    scope,
                    "page:${mangaKey(source, mangaId, chapterId)}",
                    "page",
                    null,
                    pageIndex.coerceAtLeast(0),
                    null,
                ),
            ),
        )
    }

    @Synchronized
    fun hasPageProgress(source: String, mangaId: Long, chapterId: Long): Boolean =
        page(source, mangaId, chapterId) > 0 ||
            (record("progress:${mangaKey(source, mangaId, chapterId)}")?.floatValue ?: 0f) > 0f

    @Synchronized
    fun savedChapters(manga: Manga): Set<Long> = manga.chapters.orEmpty().filter {
        record("page:${mangaKey(manga.source.name, manga.id, it.id)}") != null
    }.mapTo(hashSetOf()) { it.id }

    @Synchronized
    fun copyPages(from: Manga, to: Manga, matches: List<ChapterMatch>) {
        val rows = mutableListOf<ReadingPositionRow>()
        for (match in matches) {
            val old = "page:${mangaKey(from.source.name, from.id, match.from.id)}"
            val new = "page:${mangaKey(to.source.name, to.id, match.to.id)}"
            val oldRow = record(old)
            if (oldRow != null && record(new) == null) {
                rows += ReadingPositionRow(scope, new, "page", null, oldRow.intValue ?: 0, null)
            }
        }
        val last = get(from.source.name, from.id)
        val mapped = matches.find { it.from.id == last?.chapterId }?.to
        val targetKey = "last:${mangaKey(to.source.name, to.id)}"
        if (mapped != null && record(targetKey) == null) {
            rows += ReadingPositionRow(scope, targetKey, "last", mapped.id, null, null)
        }
        writeRecords(rows, wait = true)
    }

    @Synchronized
    fun removePages(from: Manga, matches: List<ChapterMatch>) {
        val removals = buildSet {
            add("last:${mangaKey(from.source.name, from.id)}")
            matches.forEach { add("page:${mangaKey(from.source.name, from.id, it.from.id)}") }
        }
        writeRecords(emptyList(), removals, wait = true)
    }

    @get:Synchronized
    val hasMode: Boolean get() = prefs.contains("mode")

    @get:Synchronized
    @set:Synchronized
    var autoMode: Boolean
        get() = prefs.getBoolean("autoMode", true)
        set(value) { prefs.edit().putBoolean("autoMode", value).apply() }
    @Synchronized fun resetMode() { prefs.edit().remove("mode").putBoolean("autoMode", true).apply() }

    @get:Synchronized
    @set:Synchronized
    var mode: MangaReaderMode
        get() = prefs.getString("mode", null)?.let { value -> MangaReaderMode.entries.find { it.name == value } }
            ?: MangaReaderMode.LTR
        set(value) { prefs.edit().putString("mode", value.name).apply() }

    @get:Synchronized
    @set:Synchronized
    var crop: Boolean
        get() = prefs.getBoolean("crop", false)
        set(value) { prefs.edit().putBoolean("crop", value).apply() }
}
