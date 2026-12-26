// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

internal data class ShelfEntry(
    val source: String,
    val id: Long,
    val url: String,
    val publicUrl: String,
    val title: String,
    val cover: String?,
    val largeCover: String?,
    val authors: Set<String>,
    val favorite: Boolean,
    val lastRead: Long,
) {
    val key: String get() = mangaKey(source, id)

    fun toManga(source: ParserMangaSource): Manga = Manga(
        id = id, title = title, altTitles = emptySet(), url = url, publicUrl = publicUrl,
        rating = -1f, contentRating = null, coverUrl = cover, tags = emptySet(), state = null,
        authors = authors, largeCoverUrl = largeCover, source = source,
    )

    fun json(): JSONObject = JSONObject()
        .put("source", source).put("id", id).put("url", url).put("publicUrl", publicUrl)
        .put("title", title).put("cover", cover).put("largeCover", largeCover)
        .put("authors", JSONArray(authors.toList())).put("favorite", favorite).put("lastRead", lastRead)

    companion object {
        fun from(manga: Manga, favorite: Boolean, lastRead: Long) = ShelfEntry(
            manga.source.name, manga.id, manga.url, manga.publicUrl, manga.title, manga.coverUrl,
            manga.largeCoverUrl, manga.authors, favorite, lastRead,
        )

        fun from(json: JSONObject): ShelfEntry {
            val authors = json.optJSONArray("authors")
            return ShelfEntry(
                json.getString("source"), json.getLong("id"), json.getString("url"),
                json.getString("publicUrl"), json.getString("title"),
                if (json.isNull("cover")) null else json.optString("cover"),
                if (json.isNull("largeCover")) null else json.optString("largeCover"),
                (0 until (authors?.length() ?: 0)).mapNotNull { authors?.optString(it) }.toSet(),
                json.optBoolean("favorite"), json.optLong("lastRead"),
            )
        }
    }
}

/** Stores manga metadata only. Page positions live in MangaPositions. */
internal class MangaShelf(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_shelf", Context.MODE_PRIVATE)
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()

    private fun load(): List<ShelfEntry> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        (0 until array.length()).mapNotNull { i ->
            runCatching { ShelfEntry.from(array.getJSONObject(i)) }.getOrNull()
        }.distinctBy { it.key }
    }.getOrDefault(emptyList())

    fun isFavorite(manga: Manga): Boolean = _entries.value.any {
        it.source == manga.source.name && it.id == manga.id && it.favorite
    }

    @Synchronized
    fun toggleFavorite(manga: Manga) {
        val previous = _entries.value.find { it.source == manga.source.name && it.id == manga.id }
        update(manga, favorite = previous?.favorite != true, lastRead = previous?.lastRead ?: 0)
    }

    @Synchronized
    fun markRead(manga: Manga) {
        val previous = _entries.value.find { it.source == manga.source.name && it.id == manga.id }
        update(manga, favorite = previous?.favorite == true, lastRead = System.currentTimeMillis())
    }

    private fun update(manga: Manga, favorite: Boolean, lastRead: Long) {
        val entry = ShelfEntry.from(manga, favorite, lastRead)
        val next = _entries.value.filterNot { it.key == entry.key } + entry
        val serialized = JSONArray().apply { next.forEach { put(it.json()) } }.toString()
        prefs.edit().putString("entries", serialized).apply()
        _entries.value = next
    }
}
