// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.util.UUID

internal enum class MangaDownloadMode { UNREAD, ALL, MISSING, CUSTOM }

internal data class MangaDownloadTask(val key: String, val title: String, val chapter: String, val done: Int, val total: Int)

internal data class MangaDownload(
    val entry: ShelfEntry, val chapterId: Long, val chapterUrl: String,
    val chapterTitle: String, val pages: Int, val bytes: Long, val time: Long,
) {
    val key: String get() = mangaKey(entry.source, entry.id, chapterId)
    fun json() = JSONObject().put("entry", entry.json()).put("chapterId", chapterId)
        .put("chapterUrl", chapterUrl).put("chapterTitle", chapterTitle)
        .put("pages", pages).put("bytes", bytes).put("time", time)
    companion object {
        fun from(json: JSONObject) = MangaDownload(
            ShelfEntry.from(json.getJSONObject("entry")), json.getLong("chapterId"),
            json.getString("chapterUrl"), json.getString("chapterTitle"), json.getInt("pages"),
            json.getLong("bytes"), json.getLong("time"),
        )
    }
}

/** Completed chapters live in filesDir and survive cache clearing. Incomplete downloads are temporary. */
internal class MangaDownloads(context: Context) {
    private val directory = File(context.filesDir, "fuyu_downloads")
    private val prefs = context.getSharedPreferences("fuyu_downloads", Context.MODE_PRIVATE)
    private fun load(): List<MangaDownload> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        (0 until array.length()).mapNotNull { i ->
            runCatching { MangaDownload.from(array.getJSONObject(i)) }.getOrNull()
        }.filter { File(directory, "${it.key}/manifest.json").isFile }.distinctBy { it.key }
    }.getOrDefault(emptyList())
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Volatile private var chapterIndex = index(_entries.value)
    private fun index(entries: List<MangaDownload>) = entries.associateBy {
        Triple(it.entry.source, it.chapterId, it.chapterUrl)
    }

    private fun save(list: List<MangaDownload>) {
        prefs.edit().putString("entries", JSONArray().apply { list.forEach { put(it.json()) } }.toString()).apply()
        chapterIndex = index(list)
        _entries.value = list
    }

    private fun find(chapter: MangaChapter) = chapterIndex[Triple(chapter.source.name, chapter.id, chapter.url)]

    fun pageFile(chapter: MangaChapter, page: MangaPage): File? =
        find(chapter)?.let { File(directory, "${it.key}/${page.id}.img") }?.takeIf { it.isFile }

    fun pages(chapter: MangaChapter): List<MangaPage>? {
        val item = find(chapter) ?: return null
        return runCatching {
            val pages = JSONObject(File(directory, "${item.key}/manifest.json").readText()).getJSONArray("pages")
            (0 until pages.length()).map { i ->
                val p = pages.getJSONObject(i)
                MangaPage(p.getLong("id"), p.getString("url"), p.optString("preview").takeUnless { p.isNull("preview") }, chapter.source)
            }.takeIf { it.isNotEmpty() && it.all { p -> pageFile(chapter, p)?.length()?.let { n -> n > 0 } == true } }
        }.getOrNull()
    }

    fun details(manga: Manga): Manga? {
        val item = _entries.value.find { it.entry.source == manga.source.name && it.entry.id == manga.id } ?: return null
        return runCatching {
            val manifest = JSONObject(File(directory, "${item.key}/manifest.json").readText())
            val chapters = manifest.getJSONArray("chapters")
            val list = (0 until chapters.length()).map { i ->
                val c = chapters.getJSONObject(i)
                MangaChapter(c.getLong("id"), if (c.isNull("title")) null else c.getString("title"),
                    c.getDouble("number").toFloat(), c.getInt("volume"), c.getString("url"),
                    if (c.isNull("scanlator")) null else c.getString("scanlator"), c.getLong("date"),
                    if (c.isNull("branch")) null else c.getString("branch"), manga.source)
            }
            manga.copy(description = manifest.optString("description").takeIf { it.isNotBlank() }, chapters = list)
        }.getOrNull()
    }

    suspend fun download(manga: Manga, chapter: MangaChapter, pages: List<MangaPage>, cache: MangaPageCache, progress: (Int, Int) -> Unit) =
        withContext(Dispatchers.IO) {
            require(pages.isNotEmpty())
            val key = mangaKey(manga.source.name, manga.id, chapter.id)
            if (_entries.value.any { it.key == key }) return@withContext
            check(directory.exists() || directory.mkdirs())
            val staging = File(directory, ".$key-${UUID.randomUUID()}")
            check(staging.mkdir())
            try {
                val slots = DownloadSlots()
                var bytes = 0L
                val pageData = JSONArray()
                pages.forEachIndexed { index, page ->
                    val cached = cache.load(chapter, page, slots)
                    val target = File(staging, "${page.id}.img")
                    if (!target.exists()) { cached.file.copyTo(target); bytes += target.length() }
                    pageData.put(JSONObject().put("id", page.id).put("url", page.url).put("preview", page.preview))
                    progress(index + 1, pages.size)
                }
                val chapters = JSONArray().apply {
                    manga.chapters.orEmpty().forEach { c ->
                        put(JSONObject().put("id", c.id).put("title", c.title ?: JSONObject.NULL)
                            .put("number", c.number.takeIf { it.isFinite() }?.toDouble() ?: -1.0)
                            .put("volume", c.volume).put("url", c.url).put("scanlator", c.scanlator ?: JSONObject.NULL)
                            .put("date", c.uploadDate).put("branch", c.branch ?: JSONObject.NULL))
                    }
                }
                val entry = MangaDownload(ShelfEntry.from(manga, false, 0), chapter.id, chapter.url,
                    chapter.title?.takeIf { it.isNotBlank() } ?: chapter.numberString().orEmpty(), pages.size, bytes, System.currentTimeMillis())
                val manifest = JSONObject().put("chapters", chapters).put("pages", pageData).put("description", manga.description.orEmpty())
                File(staging, "manifest.json").writeText(manifest.toString())
                val dest = File(directory, key)
                synchronized(this@MangaDownloads) {
                    check(!dest.exists() && staging.renameTo(dest)) { "Could not save chapter" }
                    save(listOf(entry) + _entries.value.filterNot { it.key == key })
                }
            } finally { staging.deleteRecursively() }
        }

    suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        synchronized(this@MangaDownloads) {
            val item = _entries.value.find { it.key == key } ?: return@synchronized
            val folder = File(directory, item.key)
            check(!folder.exists() || folder.deleteRecursively()) { "Could not remove chapter" }
            save(_entries.value.filterNot { it.key == key })
        }
    }
}
