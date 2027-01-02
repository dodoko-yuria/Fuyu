// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.MangaDownloadRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.runBlocking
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

internal enum class DownloadFormat { FOLDER, CBZ }

internal enum class MangaDownloadMode { UNREAD, ALL, MISSING, CUSTOM }

internal data class MangaDownloadTask(val key: String, val entry: ShelfEntry, val chapter: String, val done: Int, val total: Int,
    val chapterId: Long, val waitingForNetwork: Boolean = false)

internal data class MangaDownload(
    val entry: ShelfEntry, val chapterId: Long, val chapterUrl: String,
    val chapterTitle: String, val pages: Int, val bytes: Long, val time: Long, val externalFolder: String? = null, val format: DownloadFormat = DownloadFormat.FOLDER,
) {
    val key: String get() = mangaKey(entry.source, entry.id, chapterId)
    fun json() = JSONObject().put("entry", entry.json()).put("chapterId", chapterId)
        .put("chapterUrl", chapterUrl).put("chapterTitle", chapterTitle)
        .put("pages", pages).put("bytes", bytes).put("time", time).put("externalFolder", externalFolder).put("format", format.name)
    companion object {
        fun from(json: JSONObject) = MangaDownload(
            ShelfEntry.from(json.getJSONObject("entry")), json.getLong("chapterId"),
            json.getString("chapterUrl"), json.getString("chapterTitle"), json.getInt("pages"),
            json.getLong("bytes"), json.getLong("time"), if (json.isNull("externalFolder")) null else json.getString("externalFolder"),
            DownloadFormat.entries.find { it.name == json.optString("format") } ?: DownloadFormat.FOLDER,
        )
    }
}

/** Completed chapters live in filesDir and survive cache clearing. Incomplete downloads are temporary. */
internal class MangaDownloads(context: Context) {
    private val directory = File(context.filesDir, "fuyu_downloads")
    private val archiveCache = File(context.cacheDir, "fuyu_download_archive")
    private val app = context.applicationContext
    private val scope = AppPreferences.preferenceScope(context)
    private val formatPrefs = context.roomPreferences("fuyu_download_format")
    var format: DownloadFormat
        get() = if (formatPrefs.getString("format", null) == "CBZ") DownloadFormat.CBZ else DownloadFormat.FOLDER
        set(value) { formatPrefs.edit().putString("format", value.name).apply() }
    private val active = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val inFlight: Set<String> get() = active.toSet()
    @Volatile var movingStorage: Boolean = false
        private set
    private val pageNames = java.util.concurrent.ConcurrentHashMap<String, Map<Long, String>>()
    val external = MangaExternalStorage(context)
    private val prefs = context.roomPreferences("fuyu_downloads")
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(app).mangaDownloads()
    private fun legacy(raw: String): Pair<List<MangaDownload>, Boolean> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList<MangaDownload>() to false
        var complete = true
        val entries = (0 until array.length()).mapNotNull { index ->
            runCatching { MangaDownload.from(array.getJSONObject(index)) }.getOrElse {
                complete = false
                null
            }
        }
        return entries.distinctBy { it.key } to complete
    }

    private fun load(): List<MangaDownload> {
        if (!migrations.getBoolean("downloads_relational_v1", false)) {
            val raw = prefs.getString("entries", "[]") ?: "[]"
            val (old, fullyParsed) = legacy(raw)
            check(AppPreferences.commitDatabaseWrite {
                dao.replace(scope, old.mapIndexed { index, item -> item.toRow(index) })
            }) { "Could not migrate download metadata to Room" }
            check(migrations.edit().putBoolean("downloads_relational_v1", true).commit()) {
                "Could not mark download migration complete"
            }
            if (fullyParsed) {
                check(prefs.edit().remove("entries").commit()) { "Could not retire the old download index" }
            }
        }
        check(AppPreferences.awaitWrites()) { "Could not wait for download-index writes" }
        return runBlocking(kotlinx.coroutines.Dispatchers.IO) { dao.all(scope).map(::fromRow) }
    }

    private fun MangaDownload.toRow(position: Int) = MangaDownloadRow(
        scope = scope,
        downloadKey = key,
        sourceName = entry.source,
        mangaId = entry.id,
        chapterId = chapterId,
        chapterUrl = chapterUrl,
        chapterTitle = chapterTitle,
        pages = pages,
        bytes = bytes,
        time = time,
        externalFolder = externalFolder,
        format = format.name,
        sortOrder = position,
        entryJson = entry.json().toString(),
    )

    private fun fromRow(row: MangaDownloadRow) = MangaDownload(
        entry = ShelfEntry.from(JSONObject(row.entryJson)),
        chapterId = row.chapterId,
        chapterUrl = row.chapterUrl,
        chapterTitle = row.chapterTitle,
        pages = row.pages,
        bytes = row.bytes,
        time = row.time,
        externalFolder = row.externalFolder,
        format = DownloadFormat.entries.find { it.name == row.format } ?: DownloadFormat.FOLDER,
    )
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    @Volatile private var chapterIndex = index(_entries.value)
    private fun index(entries: List<MangaDownload>) = entries.associateBy {
        Triple(it.entry.source, it.chapterId, it.chapterUrl)
    }

    private fun save(list: List<MangaDownload>) {
        val unique = list.distinctBy { it.key }
        val rows = unique.mapIndexed { index, item -> item.toRow(index) }
        check(AppPreferences.commitDatabaseWrite { dao.replace(scope, rows) }) {
            "Could not save download index"
        }
        chapterIndex = index(unique)
        _entries.value = unique
    }

    @Synchronized
    fun replaceEntries(entries: List<MangaDownload>) = save(entries)

    private fun find(chapter: MangaChapter) = chapterIndex[Triple(chapter.source.name, chapter.id, chapter.url)]

    private fun file(item: MangaDownload, name: String): File? =
        if (item.externalFolder != null) external.materialize(item.externalFolder, name)
        else File(directory, "${item.key}/$name").takeIf { it.isFile }

    private fun pageName(p: JSONObject): String = p.optString("file").ifBlank { "${p.getLong("id")}.img" }.also {
        require(it.matches(Regex("-?[0-9]+\\.(img|jpg|png|webp|gif|avif|bmp)")))
    }
    private fun names(item: MangaDownload): Map<Long, String> = pageNames.getOrPut(item.key) {
        runCatching {
            val pages = JSONObject(requireNotNull(file(item, "manifest.json")).readText()).getJSONArray("pages")
            (0 until pages.length()).associate { i -> pages.getJSONObject(i).let { it.getLong("id") to pageName(it) } }
        }.getOrDefault(emptyMap())
    }
    fun pageFile(chapter: MangaChapter, page: MangaPage): File? {
        val item = find(chapter) ?: return null
        val name = names(item)[page.id] ?: return null
        if (item.format == DownloadFormat.FOLDER) return file(item, name)
        val archive = file(item, "chapter.cbz") ?: return null
        check(archiveCache.exists() || archiveCache.mkdirs())
        val target = File(archiveCache, mangaKey(item.key, name) + ".img")
        if (target.isFile && target.length() > 0) return target
        val temp = File.createTempFile("page-", ".part", archiveCache)
        return try {
            java.util.zip.ZipFile(archive).use { zip ->
                val entry = zip.getEntry(name) ?: return null
                require(entry.size in 1..100L * 1024 * 1024)
                val crc = java.util.zip.CRC32()
                zip.getInputStream(entry).use { input -> temp.outputStream().use { out ->
                    copyLimited(java.util.zip.CheckedInputStream(input, crc), out, 100L * 1024 * 1024) { true }
                } }
                require(entry.crc < 0 || entry.crc == crc.value)
            }
            check(temp.renameTo(target))
            target
        } finally { temp.delete() }
    }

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
            synchronized(this@MangaDownloads) {
                if (movingStorage || _entries.value.any { it.key == key } || !active.add(key)) return@withContext
            }
            try {
            check(directory.exists() || directory.mkdirs())
            val outputFormat = format
            val staging = File(directory, ".$key.partial")
            val identity = downloadIdentity(manga.source.name, manga.id, chapter.id, chapter.url,
                outputFormat, session, emptyList())
            val partial = DownloadPartial(staging, identity)
            val slots = DownloadSlots()
            var bytes = 0L
            val pageData = JSONArray()
            val files = ArrayList<Pair<File, String>>()
            pages.forEachIndexed { index, page ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val pageKey = downloadPageIdentity(page.id, page.url)
                val target = partial.verified(pageKey) ?: run {
                    val cached = cache.load(chapter, page, slots)
                    partial.add(pageKey, cached.file, imageExtension(cached.file))
                }
                val name = "%05d.%s".format(java.util.Locale.ROOT, index + 1, target.extension)
                files += target to name
                bytes += target.length()
                pageData.put(JSONObject().put("id", page.id).put("url", page.url).put("preview", page.preview).put("file", name))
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
                chapter.title?.takeIf { it.isNotBlank() } ?: chapter.numberString().orEmpty(), pages.size, bytes, System.currentTimeMillis(),
                format = outputFormat)
            val manifest = JSONObject().put("download", entry.json()).put("chapters", chapters).put("pages", pageData)
                .put("description", manga.description.orEmpty()).put("sourceSession", session)
            // Publish from a separate directory. A failed SAF copy or archive leaves verified pages intact.
            val publish = File(directory, ".publish-$key-${UUID.randomUUID()}")
            check(publish.mkdir())
            try {
                File(publish, "manifest.json").writeText(manifest.toString())
                if (outputFormat == DownloadFormat.CBZ) {
                    val archive = File(publish, "chapter.cbz")
                    java.util.zip.ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                        files.forEach { (image, name) ->
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            zip.putNextEntry(java.util.zip.ZipEntry(name))
                            image.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                    java.util.zip.ZipFile(archive).use { zip ->
                        require(files.all { (image, name) -> zip.getEntry(name)?.size == image.length() })
                    }
                } else {
                    files.forEach { (image, name) ->
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        image.copyTo(File(publish, name))
                    }
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val tree = external.tree
                val folder = if (tree != null) external.copyFrom(publish, tree, key) else null
                val dest = File(directory, key)
                synchronized(this@MangaDownloads) {
                    if (folder == null) check(!dest.exists() && publish.renameTo(dest)) { "Could not save chapter" }
                    save(listOf(entry.copy(externalFolder = folder)) + _entries.value.filterNot { it.key == key })
                }
                staging.deleteRecursively()
            } finally { publish.deleteRecursively() }
            } finally { active.remove(key) }
        }

    fun discardPartial(key: String) {
        synchronized(this) {
            if (key !in active && key.matches(Regex("[a-f0-9]{64}"))) File(directory, ".$key.partial").deleteRecursively()
        }
    }

    /** Copy and verify before changing the index. The old copy is removed only after the index is durable. */
    suspend fun moveStorage(tree: String?, progress: (Int, Int) -> Unit): Int = withContext(Dispatchers.IO) {
        synchronized(this@MangaDownloads) {
            check(!movingStorage && active.isEmpty()) { "Storage is busy" }
            movingStorage = true
        }
        try {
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
                    val files = if (item.format == DownloadFormat.CBZ) listOf("chapter.cbz")
                        else (0 until pages.length()).map { pageName(pages.getJSONObject(it)) }
                    for (name in files) requireNotNull(file(item, name)).copyTo(File(work, name), overwrite = false)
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
        } finally { movingStorage = false }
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
                if (item.format == DownloadFormat.CBZ) {
                    val archive = file(item, "chapter.cbz") ?: return@runCatching false
                    java.util.zip.ZipFile(archive).use { zip ->
                        (0 until pages.length()).all { zip.getEntry(pageName(pages.getJSONObject(it)))?.size?.let { size -> size > 0 } == true }
                    }
                } else {
                    val names = item.externalFolder?.let(external::names)
                    (0 until pages.length()).all { i ->
                        val name = pageName(pages.getJSONObject(i))
                        if (names != null) name in names || names.any { it.startsWith(name + ".") }
                        else File(directory, item.key + "/" + name).let { it.isFile && it.length() > 0 }
                    }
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
            val format = json.optJSONObject("download")?.optString("format")
            if (format == DownloadFormat.CBZ.name) {
                val expected = (0 until pages.length()).mapTo(hashSetOf()) { pageName(pages.getJSONObject(it)) }
                val archive = open("chapter.cbz") ?: return null
                val found = hashSetOf<String>()
                archive.use { input -> java.util.zip.ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.name in expected && zip.read() >= 0) found.add(entry.name)
                    }
                } }
                if (found != expected) return null
            } else for (i in 0 until pages.length()) {
                val name = pageName(pages.getJSONObject(i))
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

    private data class Ownership(val names: Set<String>, val fingerprint: String)

    /** A recorded partial deletion may resume while its original manifest is still present. */
    private fun ownership(item: MangaDownload): Ownership? = runCatching {
        if (item.entry.source == LocalMangaSource.name || item.key != mangaKey(item.entry.source, item.entry.id, item.chapterId))
            return@runCatching null
        val folder = item.externalFolder
        if (folder != null && !external.isOwnedFolder(folder, item.key)) return@runCatching null
        val input = if (folder == null) File(directory, "${item.key}/manifest.json").inputStream()
            else external.open(folder, "manifest.json") ?: return@runCatching null
        val bytes = java.io.ByteArrayOutputStream()
        input.use { copyLimited(it, bytes, 4L * 1024 * 1024) { true } }
        val manifest = JSONObject(bytes.toString("UTF-8"))
        val owner = MangaDownload.from(manifest.getJSONObject("download"))
        if (owner.key != item.key || owner.chapterUrl != item.chapterUrl || owner.pages != item.pages ||
            owner.format != item.format) return@runCatching null
        val pages = manifest.getJSONArray("pages")
        if (pages.length() != item.pages || pages.length() !in 1..20000) return@runCatching null
        val expected = if (item.format == DownloadFormat.CBZ) setOf("manifest.json", "chapter.cbz")
            else (0 until pages.length()).mapTo(hashSetOf("manifest.json")) { pageName(pages.getJSONObject(it)) }
        val actual = if (folder != null) external.names(folder) else {
            val files = File(directory, item.key).listFiles() ?: return@runCatching null
            if (files.any { !it.isFile || java.nio.file.Files.isSymbolicLink(it.toPath()) }) return@runCatching null
            files.mapTo(hashSetOf()) { it.name }
        }
        val fingerprint = mangaKey(item.key, folder.orEmpty(), bytes.toString("UTF-8"))
        val resuming = prefs.getString("deleting:${item.key}", null) == fingerprint
        val owned = ownedFileSet(expected, actual, resuming) ?: return@runCatching null
        Ownership(owned, fingerprint)
    }.getOrNull()

    fun isOwned(item: MangaDownload): Boolean = ownership(item) != null

    /** Recheck both ownership and eligibility immediately before touching files. */
    suspend fun removeOwned(key: String, allowed: () -> Boolean): Boolean = withContext(Dispatchers.IO) {
        synchronized(this@MangaDownloads) {
            val item = _entries.value.find { it.key == key } ?: return@synchronized false
            if (movingStorage || key in active) return@synchronized false
            if (_entries.value.count { downloadLocation(it) == downloadLocation(item) } != 1) return@synchronized false
            val owned = ownership(item) ?: throw java.io.IOException("Chapter ownership or access cannot be verified")
            if (!allowed()) return@synchronized false
            check(prefs.edit().putString("deleting:$key", owned.fingerprint).commit())
            if (item.externalFolder != null) external.deleteOwned(item.externalFolder, owned.names)
            else {
                val folder = File(directory, item.key)
                check(folder.listFiles()?.map { it.name }?.toSet() == owned.names)
                deletionOrder(owned.names).forEach { name -> check(File(folder, name).delete()) { "Could not remove chapter file" } }
                check(folder.delete()) { "Could not remove chapter folder" }
            }
            save(_entries.value.filterNot { it.key == key })
            prefs.edit().remove("deleting:$key").apply()
            true
        }
    }

    suspend fun remove(key: String) { removeOwned(key) { true } }

}

private fun imageExtension(file: File): String {
    val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(file.path, options)
    return when (options.outMimeType?.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/avif" -> "avif"
        "image/bmp" -> "bmp"
        else -> throw java.io.IOException("Unsupported image format")
    }
}
