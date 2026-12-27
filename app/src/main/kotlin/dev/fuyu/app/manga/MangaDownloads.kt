// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.util.UUID

internal enum class MangaDownloadMode { UNREAD, ALL, MISSING, CUSTOM }

internal data class MangaDownloadTask(val key: String, val entry: ShelfEntry, val chapter: String, val done: Int, val total: Int,
    val chapterId: Long, val waitingForNetwork: Boolean = false)

internal data class MangaDownload(
    val entry: ShelfEntry, val chapterId: Long, val chapterUrl: String,
    val chapterTitle: String, val pages: Int, val bytes: Long, val time: Long, val externalFolder: String? = null,
) {
    val key: String get() = mangaKey(entry.source, entry.id, chapterId)
    fun json() = JSONObject().put("entry", entry.json()).put("chapterId", chapterId)
        .put("chapterUrl", chapterUrl).put("chapterTitle", chapterTitle)
        .put("pages", pages).put("bytes", bytes).put("time", time).put("externalFolder", externalFolder)
    companion object {
        fun from(json: JSONObject) = MangaDownload(
            ShelfEntry.from(json.getJSONObject("entry")), json.getLong("chapterId"),
            json.getString("chapterUrl"), json.getString("chapterTitle"), json.getInt("pages"),
            json.getLong("bytes"), json.getLong("time"), if (json.isNull("externalFolder")) null else json.getString("externalFolder"),
        )
    }
}

/** Completed chapters live in filesDir and survive cache clearing. Incomplete downloads are temporary. */
internal class MangaDownloads(context: Context) {
    private val directory = File(context.filesDir, "fuyu_downloads")
    val external = MangaExternalStorage(context)
    private val prefs = context.getSharedPreferences("fuyu_downloads", Context.MODE_PRIVATE)
    private fun load(): List<MangaDownload> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        (0 until array.length()).mapNotNull { i ->
            runCatching { MangaDownload.from(array.getJSONObject(i)) }.getOrNull()
        }.distinctBy { it.key }
    }.getOrDefault(emptyList())
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Volatile private var chapterIndex = index(_entries.value)
    private fun index(entries: List<MangaDownload>) = entries.associateBy {
        Triple(it.entry.source, it.chapterId, it.chapterUrl)
    }

    private fun save(list: List<MangaDownload>) {
        check(prefs.edit().putString("entries", JSONArray().apply { list.forEach { put(it.json()) } }.toString()).commit()) {
            "Could not save download index"
        }
        chapterIndex = index(list)
        _entries.value = list
    }

    private fun find(chapter: MangaChapter) = chapterIndex[Triple(chapter.source.name, chapter.id, chapter.url)]

    private fun file(item: MangaDownload, name: String): File? =
        if (item.externalFolder != null) external.materialize(item.externalFolder, name)
        else File(directory, "${item.key}/$name").takeIf { it.isFile }

    fun pageFile(chapter: MangaChapter, page: MangaPage): File? =
        find(chapter)?.let { file(it, "${page.id}.img") }

    fun pages(chapter: MangaChapter): List<MangaPage>? {
        val item = find(chapter) ?: return null
        return runCatching {
            val pages = JSONObject(requireNotNull(file(item, "manifest.json")).readText()).getJSONArray("pages")
            (0 until pages.length()).map { i ->
                val p = pages.getJSONObject(i)
                MangaPage(p.getLong("id"), p.getString("url"), p.optString("preview").takeUnless { p.isNull("preview") }, chapter.source)
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun details(manga: Manga, session: String): Manga? {
        val item = _entries.value.find { it.entry.source == manga.source.name && it.entry.id == manga.id } ?: return null
        return runCatching {
            val manifest = JSONObject(requireNotNull(file(item, "manifest.json")).readText())
            // Older downloads remain on disk, but cannot prove which account created them.
            require(session.isNotEmpty() && manifest.optString("sourceSession") == session)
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

    suspend fun download(manga: Manga, chapter: MangaChapter, pages: List<MangaPage>, cache: MangaPageCache,
        session: String, progress: (Int, Int) -> Unit) =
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
                val manifest = JSONObject().put("download", entry.json()).put("chapters", chapters).put("pages", pageData)
                    .put("description", manga.description.orEmpty()).put("sourceSession", session)
                File(staging, "manifest.json").writeText(manifest.toString())
                val tree = external.tree
                val folder = if (tree != null) external.copyFrom(staging, tree, key) else null
                val dest = File(directory, key)
                synchronized(this@MangaDownloads) {
                    if (folder == null) check(!dest.exists() && staging.renameTo(dest)) { "Could not save chapter" }
                    save(listOf(entry.copy(externalFolder = folder)) + _entries.value.filterNot { it.key == key })
                }
            } finally { staging.deleteRecursively() }
        }

    /** Copy and verify before changing the index. The old copy is removed only after the index is durable. */
    suspend fun moveStorage(tree: String?, progress: (Int, Int) -> Unit): Int = withContext(Dispatchers.IO) {
        val items = _entries.value.toList()
        var failed = 0
        items.forEachIndexed { index, item ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            var staging: File? = null
            try {
                val alreadyThere = if (tree == null) item.externalFolder == null else
                    item.externalFolder?.let { android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(it)) ==
                        android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(tree)) &&
                        android.net.Uri.parse(it).authority == android.net.Uri.parse(tree).authority } == true
                if (!alreadyThere) {
                    check(directory.exists() || directory.mkdirs())
                    val work = File(directory, ".move-${UUID.randomUUID()}")
                    staging = work
                    check(work.mkdir())
                    val manifest = requireNotNull(file(item, "manifest.json"))
                    manifest.copyTo(File(work, "manifest.json"))
                    val pages = JSONObject(manifest.readText()).getJSONArray("pages")
                    for (i in 0 until pages.length()) {
                        val name = "${pages.getJSONObject(i).getLong("id")}.img"
                        requireNotNull(file(item, name)).copyTo(File(work, name), overwrite = false)
                    }
                    val targetFolder = if (tree != null) external.copyFrom(work, tree, item.key) else null
                    synchronized(this@MangaDownloads) {
                        if (targetFolder == null) {
                            val dest = File(directory, item.key)
                            check(!dest.exists() && work.renameTo(dest)) { "Cannot move chapter" }
                        }
                        save(_entries.value.map { if (it.key == item.key) it.copy(externalFolder = targetFolder) else it })
                    }
                    // Failure to remove the old copy is harmless and preserves the verified data.
                    if (item.externalFolder != null) runCatching { external.delete(item.externalFolder) }
                    else runCatching { File(directory, item.key).deleteRecursively() }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed++ }
            finally { staging?.deleteRecursively(); progress(index + 1, items.size) }
        }
        failed
    }


    /** Count only chapters whose manifest and page files are currently accessible. */
    suspend fun availableCount(items: List<MangaDownload>): Int = withContext(Dispatchers.IO) {
        var count = 0
        for (item in items) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val available = runCatching {
                val input = if (item.externalFolder == null)
                    File(directory, item.key + "/manifest.json").inputStream()
                else external.open(item.externalFolder, "manifest.json") ?: return@runCatching false
                val out = java.io.ByteArrayOutputStream()
                input.use { copyLimited(it, out, 4L * 1024 * 1024) { true } }
                val pages = JSONObject(out.toString("UTF-8")).getJSONArray("pages")
                if (pages.length() != item.pages || pages.length() !in 1..20000) return@runCatching false
                val names = item.externalFolder?.let(external::names)
                (0 until pages.length()).all { i ->
                    val name = pages.getJSONObject(i).getLong("id").toString() + ".img"
                    if (names != null) name in names || names.any { it.startsWith(name + ".") }
                    else File(directory, item.key + "/" + name).let { it.isFile && it.length() > 0 }
                }
            }.getOrDefault(false)
            if (available) count++
        }
        count
    }

    data class Verification(val available: Int, val unavailable: Int, val restored: Int, val folderUnavailable: Boolean)

    /**
     * Verify indexed chapters and recover only self-describing manifests. Old orphan
     * folders have no title or source identity and are deliberately left untouched.
     */
    suspend fun verifyIndex(): Verification = withContext(Dispatchers.IO) {
        fun openLocal(folder: File, name: String) = File(folder, name).takeIf { it.isFile }?.inputStream()
        fun inspect(open: (String) -> java.io.InputStream?): JSONObject? {
            val bytes = java.io.ByteArrayOutputStream()
            val manifest = open("manifest.json") ?: return null
            manifest.use { copyLimited(it, bytes, 4L * 1024 * 1024) { true } }
            val json = JSONObject(bytes.toString("UTF-8"))
            val pages = json.getJSONArray("pages")
            if (pages.length() !in 1..20000) return null
            for (i in 0 until pages.length()) {
                val name = "${pages.getJSONObject(i).getLong("id")}.img"
                if (open(name)?.use { it.read() >= 0 } != true) return null
            }
            return json
        }
        var available = 0
        var unavailable = 0
        val snapshot = _entries.value.toList()
        for (item in snapshot) {
            val valid = runCatching {
                val json = if (item.externalFolder != null) inspect { external.open(item.externalFolder, it) }
                    else inspect { openLocal(File(directory, item.key), it) }
                json != null && json.getJSONArray("pages").length() == item.pages
            }.getOrDefault(false)
            if (valid) available++ else unavailable++
        }
        val candidates = mutableListOf<MangaDownload>()
        fun recover(folder: String?, local: File?) {
            val manifest = if (folder != null) inspect { external.open(folder, it) }
                else inspect { openLocal(requireNotNull(local), it) }
            val entry = manifest?.optJSONObject("download")?.let { MangaDownload.from(it) } ?: return
            if (entry.pages != manifest.getJSONArray("pages").length()) return
            if (local != null && local.name != entry.key) return
            candidates += entry.copy(externalFolder = folder)
        }
        directory.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.forEach {
            runCatching { recover(null, it) }
        }
        var folderUnavailable = false
        external.tree?.let { tree ->
            val folders = try { external.chapterFolders(tree) } catch (_: Exception) { folderUnavailable = true; emptyList() }
            folders.forEach { runCatching { recover(it, null) } }
        }
        val restored = synchronized(this@MangaDownloads) {
            val current = _entries.value
            val additions = candidates.distinctBy { it.key }.filter { candidate -> current.none { it.key == candidate.key } }
            if (additions.isNotEmpty()) save(current + additions)
            additions.size
        }
        Verification(available + restored, unavailable, restored, folderUnavailable)
    }

    suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        synchronized(this@MangaDownloads) {
            val item = _entries.value.find { it.key == key } ?: return@synchronized
            if (item.externalFolder != null) external.delete(item.externalFolder)
            else {
                val folder = File(directory, item.key)
                check(!folder.exists() || folder.deleteRecursively()) { "Could not remove chapter" }
            }
            save(_entries.value.filterNot { it.key == key })
        }
    }
}
