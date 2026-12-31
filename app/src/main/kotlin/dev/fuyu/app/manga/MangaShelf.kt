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
    val addedAt: Long = 0,
    val chapterCount: Int = 0,
    val completedChapters: Set<Long> = emptySet(),
    val publicationState: String? = null,
    val contentRating: String? = null,
) {
    val progress: Float get() = if (chapterCount > 0) (completedChapters.size.toFloat() / chapterCount).coerceIn(0f, 1f) else 0f
    val key: String get() = mangaKey(source, id)

    fun toManga(source: org.koitharu.kotatsu.parsers.model.MangaSource): Manga = Manga(
        id = id, title = title, altTitles = emptySet(), url = url, publicUrl = publicUrl,
        rating = -1f, contentRating = org.koitharu.kotatsu.parsers.model.ContentRating.entries.find { it.name == contentRating },
        coverUrl = cover, tags = emptySet(), state = org.koitharu.kotatsu.parsers.model.MangaState.entries.find { it.name == publicationState },
        authors = authors, largeCoverUrl = largeCover, source = source,
    )

    fun json(): JSONObject = JSONObject()
        .put("source", source).put("id", id).put("url", url).put("publicUrl", publicUrl)
        .put("title", title).put("cover", cover).put("largeCover", largeCover)
        .put("authors", JSONArray(authors.toList())).put("favorite", favorite).put("lastRead", lastRead)
        .put("publicationState", publicationState).put("contentRating", contentRating).put("addedAt", addedAt).put("chapterCount", chapterCount).put("completedChapters", JSONArray(completedChapters.toList()))

    companion object {
        fun from(manga: Manga, favorite: Boolean, lastRead: Long) = ShelfEntry(
            manga.source.name, manga.id, manga.url, manga.publicUrl, manga.title, manga.coverUrl,
            manga.largeCoverUrl, manga.authors, favorite, lastRead,
            chapterCount = manga.chapters?.distinctBy { it.id }?.size ?: 0, publicationState = manga.state?.name,
            contentRating = manga.contentRating?.name,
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
                json.optLong("addedAt", 0), json.optInt("chapterCount"),
                (0 until (json.optJSONArray("completedChapters")?.length() ?: 0))
                    .mapNotNull { json.optJSONArray("completedChapters")?.optLong(it) }.toSet(),
                json.optString("publicationState").takeIf { name -> org.koitharu.kotatsu.parsers.model.MangaState.entries.any { it.name == name } },
                json.optString("contentRating").takeIf { name -> org.koitharu.kotatsu.parsers.model.ContentRating.entries.any { it.name == name } },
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

    @Synchronized fun reload() { _entries.value = load() }

    @Synchronized
    fun toggleFavorite(manga: Manga): Boolean {
        val previous = _entries.value.find { it.source == manga.source.name && it.id == manga.id }
        val favorite = previous?.favorite != true
        update(manga, previous, favorite = favorite,
            lastRead = previous?.lastRead ?: 0,
            addedAt = if (favorite) System.currentTimeMillis() else previous.addedAt)
        return favorite
    }

    @Synchronized
    fun removeFavorite(key: String) {
        val previous = _entries.value.find { it.key == key && it.favorite } ?: return
        val next = _entries.value.map { if (it.key == key) previous.copy(favorite = false) else it }
        prefs.edit().putString("entries", JSONArray().apply { next.forEach { put(it.json()) } }.toString()).apply()
        _entries.value = next
    }

    @Synchronized
    fun markRead(manga: Manga, chapterId: Long? = null, completed: Boolean = false) {
        val previous = _entries.value.find { it.source == manga.source.name && it.id == manga.id }
        val read = previous?.completedChapters.orEmpty() + if (completed && chapterId != null) setOf(chapterId) else emptySet()
        update(manga, previous, favorite = previous?.favorite == true,
            lastRead = System.currentTimeMillis(), addedAt = previous?.addedAt ?: 0, completedChapters = read)
    }

    /** Change chapter state without moving the reading position or adding a history entry. */
    @Synchronized
    fun setChapterRead(manga: Manga, ids: Set<Long>, read: Boolean) {
        val previous = _entries.value.find { it.source == manga.source.name && it.id == manga.id }
        val completed = previous?.completedChapters.orEmpty().let { if (read) it + ids else it - ids }
        update(manga, previous, previous?.favorite == true, previous?.lastRead ?: 0,
            previous?.addedAt ?: 0, completed)
    }

    @Synchronized fun restoreFavorites(entries: List<ShelfEntry>) {
        val byKey = entries.associateBy { it.key }
        val next = _entries.value.map { current ->
            byKey[current.key]?.let { current.copy(favorite = true, addedAt = it.addedAt) } ?: current
        } + entries.filter { old -> _entries.value.none { it.key == old.key } }
        persistMigration(next)
    }

    @Synchronized fun restoreHistory(entries: List<ShelfEntry>) {
        val byKey = entries.associateBy { it.key }
        val next = _entries.value.map { current ->
            byKey[current.key]?.let { current.copy(lastRead = maxOf(current.lastRead, it.lastRead)) } ?: current
        } + entries.filter { old -> _entries.value.none { it.key == old.key } }
        persistMigration(next)
    }

    /** Remove history while retaining library metadata and chapter progress. */
    @Synchronized
    fun removeHistory(keys: Set<String>) {
        val next = _entries.value.mapNotNull { entry ->
            if (entry.key !in keys) entry
            else if (entry.favorite || entry.completedChapters.isNotEmpty()) entry.copy(lastRead = 0)
            else null
        }
        prefs.edit().putString("entries", JSONArray().apply { next.forEach { put(it.json()) } }.toString()).apply()
        _entries.value = next
    }

    @Synchronized
    fun refresh(manga: Manga) {
        val previous = _entries.value.find { it.source == manga.source.name && it.id == manga.id } ?: return
        update(manga, previous, previous.favorite, previous.lastRead, previous.addedAt)
    }

    /** Merge migrated progress without losing existing destination data. */
    @Synchronized fun merge(manga: Manga, original: ShelfEntry, read: Set<Long>) {
        val key = mangaKey(manga.source.name, manga.id)
        val previous = _entries.value.find { it.key == key }
        val entry = ShelfEntry.from(manga, true, maxOf(original.lastRead, previous?.lastRead ?: 0)).copy(
            addedAt = previous?.addedAt?.takeIf { it > 0 } ?: original.addedAt,
            chapterCount = manga.chapters.orEmpty().distinctBy { it.id }.size,
            completedChapters = previous?.completedChapters.orEmpty() + read,
        )
        persistMigration(_entries.value.filterNot { it.key == key } + entry)
    }

    @Synchronized fun updateCount(key: String, count: Int, publicationState: String?) {
        val next = _entries.value.map { if (it.key == key) it.copy(chapterCount = count.coerceAtLeast(0), publicationState = publicationState) else it }
        persistMigration(next)
    }

    @Synchronized fun removeMigrated(key: String) = persistMigration(_entries.value.filterNot { it.key == key })

    private fun persistMigration(next: List<ShelfEntry>) {
        val json = JSONArray().apply { next.forEach { put(it.json()) } }.toString()
        check(prefs.edit().putString("entries", json).commit()) { "Could not save library" }
        _entries.value = next
    }

    private fun update(
        manga: Manga, previous: ShelfEntry?, favorite: Boolean, lastRead: Long, addedAt: Long,
        completedChapters: Set<Long> = previous?.completedChapters.orEmpty(),
    ) {
        val chapters = manga.chapters?.mapTo(hashSetOf()) { it.id }
        val entry = ShelfEntry.from(manga, favorite, lastRead).copy(
            addedAt = addedAt,
            publicationState = manga.state?.name ?: previous?.publicationState,
            contentRating = manga.contentRating?.name ?: previous?.contentRating,
            chapterCount = chapters?.size ?: previous?.chapterCount ?: 0,
            completedChapters = if (chapters == null) completedChapters else completedChapters.intersect(chapters),
        )
        val next = _entries.value.filterNot { it.key == entry.key } + entry
        val serialized = JSONArray().apply { next.forEach { put(it.json()) } }.toString()
        prefs.edit().putString("entries", serialized).apply()
        _entries.value = next
    }
}
