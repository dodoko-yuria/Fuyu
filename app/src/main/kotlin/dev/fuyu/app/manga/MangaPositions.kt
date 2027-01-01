// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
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
    private val prefs = context.getSharedPreferences("fuyu_manga_positions", Context.MODE_PRIVATE)

    fun get(source: String, mangaId: Long): MangaPosition? {
        val key = mangaKey(source, mangaId)
        if (!prefs.contains("last:$key")) return null
        val chapter = prefs.getLong("last:$key", 0)
        return MangaPosition(chapter, page(source, mangaId, chapter))
    }

    fun page(source: String, mangaId: Long, chapterId: Long): Int =
        prefs.getInt("page:${mangaKey(source, mangaId, chapterId)}", 0).coerceAtLeast(0)

    fun offset(source: String, mangaId: Long, chapterId: Long, pageId: Long): Float =
        prefs.getFloat("offset:" + mangaKey(source, mangaId, chapterId, pageId), 0f).coerceIn(0f, 1f)

    fun saveOffset(source: String, mangaId: Long, chapterId: Long, pageId: Long, fraction: Float) {
        val value = fraction.coerceIn(0f, 1f)
        prefs.edit().putFloat("offset:" + mangaKey(source, mangaId, chapterId, pageId), value)
            .putFloat("progress:" + mangaKey(source, mangaId, chapterId), value).apply()
    }

    fun save(source: String, mangaId: Long, chapterId: Long, pageIndex: Int) {
        val key = mangaKey(source, mangaId)
        prefs.edit()
            .putLong("last:$key", chapterId)
            .putInt("page:${mangaKey(source, mangaId, chapterId)}", pageIndex.coerceAtLeast(0))
            .apply()
    }

    fun hasPageProgress(source: String, mangaId: Long, chapterId: Long): Boolean =
        page(source, mangaId, chapterId) > 0 ||
            prefs.getFloat("progress:" + mangaKey(source, mangaId, chapterId), 0f) > 0f

    fun savedChapters(manga: Manga): Set<Long> = manga.chapters.orEmpty().filter {
        prefs.contains("page:" + mangaKey(manga.source.name, manga.id, it.id))
    }.mapTo(hashSetOf()) { it.id }

    fun copyPages(from: Manga, to: Manga, matches: List<ChapterMatch>) {
        val edit = prefs.edit()
        for (match in matches) {
            val old = "page:" + mangaKey(from.source.name, from.id, match.from.id)
            val new = "page:" + mangaKey(to.source.name, to.id, match.to.id)
            if (prefs.contains(old) && !prefs.contains(new)) edit.putInt(new, prefs.getInt(old, 0))
        }
        val last = get(from.source.name, from.id)
        val targetKey = "last:" + mangaKey(to.source.name, to.id)
        val mapped = matches.find { it.from.id == last?.chapterId }?.to
        if (mapped != null && !prefs.contains(targetKey)) edit.putLong(targetKey, mapped.id)
        check(edit.commit()) { "Could not save reading positions" }
    }

    fun removePages(from: Manga, matches: List<ChapterMatch>) {
        val edit = prefs.edit().remove("last:" + mangaKey(from.source.name, from.id))
        matches.forEach { edit.remove("page:" + mangaKey(from.source.name, from.id, it.from.id)) }
        check(edit.commit()) { "Could not remove reading positions" }
    }

    val hasMode: Boolean get() = prefs.contains("mode")
    var autoMode: Boolean
        get() = prefs.getBoolean("autoMode", true)
        set(value) { prefs.edit().putBoolean("autoMode", value).apply() }
    fun resetMode() { prefs.edit().remove("mode").putBoolean("autoMode", true).apply() }

    var mode: MangaReaderMode
        get() = prefs.getString("mode", null)?.let { value -> MangaReaderMode.entries.find { it.name == value } }
            ?: MangaReaderMode.LTR
        set(value) { prefs.edit().putString("mode", value.name).apply() }

    var crop: Boolean
        get() = prefs.getBoolean("crop", false)
        set(value) { prefs.edit().putBoolean("crop", value).apply() }
}
