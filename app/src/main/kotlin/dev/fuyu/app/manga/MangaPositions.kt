// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import java.security.MessageDigest

internal enum class MangaReaderMode { LTR, RTL, VERTICAL, WEBTOON }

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

    fun save(source: String, mangaId: Long, chapterId: Long, pageIndex: Int) {
        val key = mangaKey(source, mangaId)
        prefs.edit()
            .putLong("last:$key", chapterId)
            .putInt("page:${mangaKey(source, mangaId, chapterId)}", pageIndex.coerceAtLeast(0))
            .apply()
    }

    var mode: MangaReaderMode
        get() = prefs.getString("mode", null)?.let { value -> MangaReaderMode.entries.find { it.name == value } }
            ?: MangaReaderMode.LTR
        set(value) { prefs.edit().putString("mode", value.name).apply() }

    var crop: Boolean
        get() = prefs.getBoolean("crop", false)
        set(value) { prefs.edit().putBoolean("crop", value).apply() }
}
