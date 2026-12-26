package dev.sakura.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import dev.sakura.plugin.LocalNovelSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Document
import org.jsoup.safety.Cleaner
import org.jsoup.parser.Parser
import org.jsoup.safety.Safelist
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class LocalImportCandidate(
    val id: String, val title: String, val oldCount: Int, val newCount: Int,
    val preferred: Boolean = true,
    val matchedUuid: Boolean = true,
    val appendedCount: Int = (newCount - oldCount).coerceAtLeast(0),
)

data class LocalUpdateChoice(val id: String, val overwrite: Boolean = false)

class LocalNovelImporter(
    private val context: Context, private val library: LibraryRepository, private val cache: NovelCache,
    private val layout: NovelDownloadStorage, private val revisions: LocalBookRevisionState,
) {
    private data class KnownBook(
        val item: LibraryItem,
        val uuid: String?,
        val hasUuid: Boolean,
        val hash: String?,
        val updatedInPlace: Boolean,
        val chapterCount: Int,
        val identityComplete: Boolean,
    )

    private val resolver = context.contentResolver
    private val source = LocalNovelSource(context)
    private val importLock = localBooksLock(context)
    private val journalDirectory = File(context.noBackupFilesDir, "local_imports").apply { check(isDirectory || mkdirs()) }

    suspend fun recoverImports() = importLock.withLock { withContext(Dispatchers.IO) { recoverLocked() } }

    private suspend fun registerBook(id: String, revision: Boolean = false) {
        val novel = source.parseNovel(id)
        if (revision) cache.putLocalRevision(id, novel) else cache.put(LocalNovelSource.ID, id, novel, emptyMap())
        cache.catalog.flush(libraryKey(LocalNovelSource.ID, id))
        library.add(LibraryItem(LocalNovelSource.ID, id, novel.name, novel.cover, emptyMap(), novel.chapters.size, System.currentTimeMillis()))
        library.updateMeta(LocalNovelSource.ID, id, novel.cover, novel.chapters.size, novel.name)
        library.flush()
    }

    /** Complete a confirmed revision while preventing new chapter operations for this book. */
    private suspend fun finishReplacement(id: String, staging: File, plan: JSONObject) {
        val key = libraryKey(LocalNovelSource.ID, id)
        check(LocalBookDeletion.blocked(key)) { "Revision requires exclusive mutation" }
        val destination = File(LocalNovelSource.root(context), id)
        cache.withRefresh(LocalNovelSource.ID, id) {
            LocalBookReplacement.publish(destination, staging, plan)
            cache.forgetNovel(LocalNovelSource.ID, id)
        }
        val novel = source.parseNovel(id)
        if (plan.optBoolean("overwrite", true)) revisions.apply(id, novel, LocalBookReplacement.mapping(plan), LocalBookReplacement.obsolete(plan))
        else revisions.append(id, novel)
        LocalBookReplacement.cleanup(destination, plan)
        cache.withRefresh(LocalNovelSource.ID, id) { registerBook(id, revision = true) }
    }

    private suspend fun recoverLocked() {
        for (journal in journalDirectory.listFiles().orEmpty().filter { it.extension == "json" }) {
            var replacing = false
            try {
                val record = JSONObject(journal.readText())
                require(record.getInt("v") == 1)
                replacing = record.getString("phase") == "replace"
                val id = record.getString("id").also { require(UUID.fromString(it).toString() == it) }
                val stageName = record.getString("staging").also { require(it.startsWith(".") && UUID.fromString(it.drop(1)).toString() == it.drop(1)) }
                val tempName = record.getString("temporary").also { require(it.matches(Regex("novel-[A-Za-z0-9-]+\\.import"))) }
                val root = LocalNovelSource.root(context)
                val staging = File(root, stageName)
                val destination = File(root, id)
                when (record.getString("phase")) {
                    "copying", "parsing" -> check(!staging.exists() || staging.deleteRecursively())
                    "ready" -> {
                        if (!destination.exists()) {
                            BackupContents.validateBook(staging, expectedId = id)
                            check(staging.renameTo(destination)) { "Cannot recover imported novel" }
                        }
                        BackupContents.validateBook(destination)
                        registerBook(id)
                    }
                    "replace" -> {
                        val key = libraryKey(LocalNovelSource.ID, id)
                        check(LocalBookDeletion.beginUpdate(key, recovering = true))
                        try {
                            revisions.requireIdle(key)
                            finishReplacement(id, staging, record.getJSONObject("replacement"))
                        } finally { LocalBookDeletion.endUpdate(key) }
                        check(!staging.exists() || staging.deleteRecursively())
                    }
                    "append" -> {
                        val incoming = record.getString("incomingId").also { require(UUID.fromString(it).toString() == it) }
                        // A crash after publication but before staging cleanup is safe to retry.
                        val metadata = JSONObject(File(destination, "novel.json").readText())
                        if (metadata.optString("importHash") != record.getString("importHash")) {
                            BackupContents.validateBook(staging, expectedId = incoming)
                            LocalBookUpdate.publish(destination, staging, incoming)
                        }
                        BackupContents.validateBook(destination)
                        cache.forgetNovel(LocalNovelSource.ID, id)
                        registerBook(id)
                        check(!staging.exists() || staging.deleteRecursively())
                    }
                    else -> error("Invalid import phase")
                }
                File(context.cacheDir, tempName).delete()
                check(journal.delete())
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) {
                dev.sakura.plugin.AppLog.e("storage", "Cannot recover local import", error)
                if (replacing) throw IOException("Cannot finish pending local book revision", error)
            }
        }
    }
    suspend fun import(
        uri: Uri,
        targetId: String? = null,
        chooseUpdate: suspend (List<LocalImportCandidate>) -> LocalUpdateChoice? = { null },
    ): String = importLock.withLock { withContext(Dispatchers.IO) {
        recoverLocked()
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty()
        val root = LocalNovelSource.root(context).apply { check(isDirectory || mkdirs()) }
        val temp = File(context.cacheDir, "novel-" + UUID.randomUUID() + ".import")
        val staging = File(root, "." + UUID.randomUUID())
        val journal = File(journalDirectory, UUID.randomUUID().toString() + ".json")
        val record = JSONObject().put("v", 1).put("id", UUID.randomUUID().toString()).put("staging", staging.name)
            .put("temporary", temp.name).put("phase", "copying")
        writeAtomic(journal, record.toString())
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open novel")
            input.use { stream -> temp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 256L * 1024 * 1024) { "Novel file is too large" }
                    digest.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                }
            } }
            val epub = temp.inputStream().use { it.read() == 0x50 && it.read() == 0x4b }
            val bytes = digest.digest()
            val importHash = bytes.joinToString("") { "%02x".format(it) }
            val fileId = if (epub) UUID.nameUUIDFromBytes(bytes).toString() else UUID.randomUUID().toString()
            val known = library.state.value.items.filter { item ->
                item.pluginId == LocalNovelSource.ID &&
                    runCatching { UUID.fromString(item.path).toString() == item.path }.getOrDefault(false)
            }
            val importContext = coroutineContext
            val registered = known.mapNotNull { item ->
                importContext.ensureActive()
                if (LocalBookDeletion.blocked(libraryKey(LocalNovelSource.ID, item.path))) return@mapNotNull null
                val directory = File(root, item.path)
                val meta = runCatching { JSONObject(File(directory, "novel.json").readText()) }.getOrNull()
                    ?: return@mapNotNull null
                val count = meta.optJSONArray("chapters")?.length() ?: return@mapNotNull null
                KnownBook(item, LocalBookIdentity.canonical(meta.optString("bookUuid")), meta.has("bookUuid"),
                    meta.optString("importHash").takeIf { meta.has("importHash") }, meta.optBoolean("updatedInPlace"), count,
                    meta.optJSONArray("chapterSources")?.length() == count &&
                        (LocalBookIdentity.canonical(meta.optString("bookUuid")) != null || meta.optBoolean("identityScannedNoUuid")))
            }
            val exact = registered.filter { book ->
                book.hash == importHash || (epub && book.item.path == fileId && book.hash == null && !book.updatedInPlace)
            }.maxByOrNull { if (it.updatedInPlace) 1 else 0 }

            // Modern identical imports already have their identity metadata; skip archive parsing.
            if (targetId == null && exact != null && exact.hash == importHash && exact.identityComplete) {
                val directory = File(root, exact.item.path)
                BackupContents.validateBook(directory)
                if (!LocalBookDeletion.blocked(libraryKey(LocalNovelSource.ID, exact.item.path))) {
                    registerBook(exact.item.path)
                    return@withContext exact.item.path
                }
            }

            // An updated book keeps its old UUID; importing an older revision must not silently open the new one.
            val id = if (File(root, fileId).exists()) UUID.randomUUID().toString() else fileId
            val finalDir = File(root, id)
            check(!File(context.noBackupFilesDir, "local_deleted/$id").exists()) { "Previous local book removal is incomplete" }
            record.put("id", id).put("phase", "parsing")
            writeAtomic(journal, record.toString())
            check(staging.mkdir())
            val writer = Writer(staging, id, name.substringBeforeLast('.').ifBlank { "Novel" }) { coroutineContext.ensureActive() }
            temp.inputStream().buffered().use { stream -> if (epub) readEpub(stream, writer) else readFb2(stream, writer) }
            writer.finish()
            val stagedMetadata = File(staging, "novel.json")
            writeAtomic(stagedMetadata, JSONObject(stagedMetadata.readText()).put("importHash", importHash).toString())
            BackupContents.validateBook(staging, expectedId = id)
            // Identical archives are reopened; record missing UUID/spine metadata for older imports.
            if (targetId == null && exact != null && File(root, exact.item.path).isDirectory &&
                !LocalBookDeletion.blocked(libraryKey(LocalNovelSource.ID, exact.item.path))) {
                val directory = File(root, exact.item.path)
                BackupContents.validateBook(directory)
                val metadata = File(directory, "novel.json")
                val previous = JSONObject(metadata.readText())
                var changed = false
                if (writer.bookUuid != null && !previous.has("bookUuid")) {
                    previous.put("bookUuid", writer.bookUuid)
                    changed = true
                }
                val previousSources = previous.optJSONArray("chapterSources")
                val missingSources = previousSources == null || (0 until previousSources.length()).all { previousSources.optString(it).isBlank() }
                if (!previous.optBoolean("updatedInPlace") && missingSources &&
                    writer.chapterSources.any { it.isNotBlank() } &&
                    previous.getJSONArray("chapters").length() == writer.chapters.size) {
                    previous.put("chapterSources", JSONArray(writer.chapterSources))
                    changed = true
                }
                if (writer.bookUuid == null && !previous.has("bookUuid") && !previous.optBoolean("identityScannedNoUuid")) {
                    previous.put("identityScannedNoUuid", true)
                    changed = true
                }
                if (changed) writeAtomic(metadata, previous.toString())
                registerBook(exact.item.path)
                return@withContext exact.item.path
            }

            // Ordinary imports only consider the embedded UUID. Manual imports are pinned to one book.
            val eligible = if (targetId != null) {
                listOf(registered.singleOrNull { it.item.path == targetId }
                    ?: throw IOException("Selected local book is unavailable"))
            } else registered.filter { writer.bookUuid != null && it.uuid == writer.bookUuid }
            val inspections = linkedMapOf<String, LocalBookReplacement.Comparison>()
            val candidates = eligible.map { book ->
                importContext.ensureActive()
                val matched = writer.bookUuid != null && book.uuid == writer.bookUuid
                val inspection = LocalBookReplacement.inspect(File(root, book.item.path), staging, id) {
                    importContext.ensureActive()
                }
                if (inspections.size < 3) inspections[book.item.path] = inspection
                val additions = LocalBookReplacement.appendedCount(inspection)
                LocalImportCandidate(book.item.path, book.item.name, book.chapterCount, writer.chapters.size,
                    preferred = true, matchedUuid = matched, appendedCount = additions)
            }.sortedWith(compareBy<LocalImportCandidate> { it.title.lowercase(java.util.Locale.ROOT) }.thenBy { it.id })
            val choice = if (candidates.isEmpty()) null else chooseUpdate(candidates)
            if (choice != null) {
                val selected = choice.id
                val candidate = candidates.single { it.id == selected }
                check(library.state.value.items.any { it.pluginId == LocalNovelSource.ID && it.path == selected } &&
                    !LocalBookDeletion.blocked(libraryKey(LocalNovelSource.ID, selected)))
                if (!choice.overwrite && candidate.appendedCount == 0) return@withContext selected
                val key = libraryKey(LocalNovelSource.ID, selected)
                check(LocalBookDeletion.beginUpdate(key, recovering = false)) { "Local book is in use" }
                try {
                    revisions.requireIdle(key)
                    val destination = File(root, selected)
                    val previous = JSONObject(File(destination, "novel.json").readText())
                    // Preserve ownership of identifiable legacy archive copies. Never guess or delete an ambiguous archive.
                    if (retainsOriginal(previous) && !previous.has("originalHash")) {
                        try { layout.withOriginals { resolveOriginal(it, destination) } }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) {
                            dev.sakura.plugin.AppLog.w("local-import", "Unresolved legacy archive retained outside active revision")
                        }
                    }
                    val plan = LocalBookReplacement.prepare(destination, staging, id, journal.nameWithoutExtension, overwrite = choice.overwrite, inspection = inspections[selected]) {
                        importContext.ensureActive()
                    }
                    record.put("id", selected).put("incomingId", id).put("importHash", importHash)
                        .put("replacement", plan).put("phase", "replace")
                    writeAtomic(journal, record.toString())
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        finishReplacement(selected, staging, plan)
                        check(staging.deleteRecursively())
                        check(journal.delete())
                    }
                    return@withContext selected
                } finally { LocalBookDeletion.endUpdate(key) }
            }
            record.put("phase", "ready")
            writeAtomic(journal, record.toString())
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                check(staging.renameTo(finalDir)) { "Cannot commit imported novel" }
                registerBook(id)
                check(journal.delete())
            }
            id
        } finally {
            temp.delete()
            if (record.getString("phase") !in setOf("ready", "append", "replace")) {
                staging.deleteRecursively()
                journal.delete()
            }
        }
    } }

    private fun rememberOriginal(dir: File, name: String, hash: String) {
        val file = File(dir, "novel.json")
        writeAtomic(file, JSONObject(file.readText()).put("originalName", name).put("originalHash", hash).toString())
    }

    private fun originalNames(st: DownloadStorage) = st.names().filter {
        '/' !in it && '\\' !in it && (it.endsWith(".epub") || it.endsWith(".fb2"))
    }

    private fun locateRecorded(st: DownloadStorage, data: JSONObject): String? {
        val hash = data.optString("originalHash")
        val name = data.optString("originalName")
        require(hash.matches(Regex("[a-f0-9]{64}")) && '/' !in name && '\\' !in name &&
            (name.endsWith(".epub") || name.endsWith(".fb2"))) { "Invalid local original metadata" }
        if (st.exists(name) && st.input(name).sha256() == hash) return name
        val moved = name.substringBeforeLast('.') + "-$hash." + name.substringAfterLast('.')
        if (st.exists(moved) && st.input(moved).sha256() == hash) return moved
        val matching = originalNames(st).filter { st.input(it).sha256() == hash }
        if (matching.size > 1) throw IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.local_delete_ambiguous))
        return matching.singleOrNull()
    }

    /** Legacy FB2 IDs were random: require the complete imported representation to match.
     * If an older importer produced different markup, do not guess from the title. */
    private fun matchesFb2(st: DownloadStorage, name: String, dir: File): Boolean {
        if (st.size(name) > 256L * 1024 * 1024) return false
        val staging = File(context.cacheDir, "local-match-" + UUID.randomUUID()).apply { check(mkdirs()) }
        try {
            val writer = Writer(staging, dir.name, name.substringBeforeLast('.'))
            st.input(name).buffered().use { readFb2(it, writer) }
            writer.finish()
            val old = JSONObject(File(dir, "novel.json").readText())
            val next = JSONObject(File(staging, "novel.json").readText())
            if (old.getJSONArray("chapters").toString() != next.getJSONArray("chapters").toString()) return false
            if (listOf("title", "author", "summary", "cover").any { old.optString(it) != next.optString(it) }) return false
            val files = staging.listFiles()?.filter { it.isFile && it.name != "novel.json" }.orEmpty()
            val oldFiles = dir.listFiles()?.filter { it.isFile && (it.name.startsWith("chapter-") || it.name.startsWith("img-")) }.orEmpty()
            return files.map { it.name }.toSet() == oldFiles.map { it.name }.toSet() &&
                files.all { file -> file.inputStream().sha256() == File(dir, file.name).inputStream().sha256() }
        } finally { staging.deleteRecursively() }
    }

    /** Explicitly distinguish new self-contained imports from legacy untracked archives. */
    private fun retainsOriginal(data: JSONObject): Boolean = data.opt("originalRetained") != false

    private fun resolveOriginal(st: DownloadStorage, dir: File): String? {
        val data = JSONObject(File(dir, "novel.json").readText())
        if (!retainsOriginal(data)) return null
        if (data.has("originalHash")) return locateRecorded(st, data)
        val names = originalNames(st)
        val matches = names.filter { name ->
            if (name.endsWith(".epub")) {
                val hash = st.input(name).sha256()
                val bytes = hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                UUID.nameUUIDFromBytes(bytes).toString() == dir.name
            } else {
                try { matchesFb2(st, name, dir) } catch (_: Exception) { false }
            }
        }
        if (matches.size != 1) {
            if (names.isEmpty()) return null
            throw IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.local_delete_ambiguous))
        }
        return matches.single().also { rememberOriginal(dir, it, st.input(it).sha256()) }
    }

    internal fun pendingDeletions(): List<String> =
        File(context.noBackupFilesDir, "local_deleted").listFiles().orEmpty().filter {
            it.isDirectory && runCatching { UUID.fromString(it.name).toString() == it.name }.getOrDefault(false)
        }.map { it.name }

    internal suspend fun deleteBook(id: String, removeRelated: suspend () -> Unit, forgetRecords: suspend () -> Unit = {}) = importLock.withLock {
        withContext(Dispatchers.IO) {
            recoverLocked()
            require(UUID.fromString(id).toString() == id)
            val root = LocalNovelSource.root(context)
            val dir = File(root, id)
            val removed = File(context.noBackupFilesDir, "local_deleted/$id")
            check(removed.parentFile!!.isDirectory || removed.parentFile!!.mkdirs())
            // If interrupted after hiding the book, a retry completes repository cleanup.
            if (removed.isDirectory && !dir.exists()) {
                removeRelated()
                forgetRecords()
                check(removed.deleteRecursively()) { "Cannot clean removed local novel" }
                return@withContext
            }
            if (!dir.isDirectory || removed.exists()) throw IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.local_delete_ambiguous))
            val retainsArchive = retainsOriginal(JSONObject(File(dir, "novel.json").readText()))
            if (retainsArchive) layout.withOriginals { resolveOriginal(it, dir) }
            removeRelated()
            if (retainsArchive) layout.withOriginals { st ->
                val name = resolveOriginal(st, dir)
                if (name != null) {
                    val hash = st.input(name).sha256()
                    val shared = root.listFiles().orEmpty().filter {
                        it != dir && it.isDirectory && !it.name.startsWith(".") && File(it, "novel.json").isFile
                    }.any { other ->
                        val meta = JSONObject(File(other, "novel.json").readText())
                        if (!retainsOriginal(meta)) false
                        else if (meta.has("originalHash")) {
                            meta.optString("originalHash") == hash && locateRecorded(st, meta) == name
                        } else if (name.endsWith(".fb2")) {
                            try { matchesFb2(st, name, other) } catch (_: Exception) { true }
                        } else false
                    }
                    if (!shared) st.delete(name)
                }
                check(dir.renameTo(removed)) { "Cannot remove imported novel" }
            } else {
                check(dir.renameTo(removed)) { "Cannot remove imported novel" }
            }
            forgetRecords()
            check(removed.deleteRecursively()) { "Cannot clean removed local novel" }
        }
    }

    private class Writer(val dir: File, val id: String, var title: String, val checkActive: () -> Unit = {}) {
        var author = ""
        var summary = ""
        var cover: String? = null
        var bookUuid: String? = null
        val chapters = mutableListOf<String>()
        val chapterSources = mutableListOf<String>()
        private val images = linkedMapOf<String, String>()
        fun image(key: String, bytes: ByteArray, mime: String): String? {
            images[key]?.let { return it }
            // No SVG or executable content; only raster images.
            val extension = when {
                bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "png"
                bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() -> "jpg"
                bytes.size >= 6 && String(bytes, 0, 3, Charsets.US_ASCII) == "GIF" -> "gif"
                bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
                else -> return null
            }
            val name = "img-${images.size + 1}.$extension"
            File(dir, name).writeBytes(bytes); images[key] = name
            return name
        }
        fun url(name: String) = "${LocalNovelSource.ORIGIN}$id/$name"
        fun chapter(name: String, html: String) {
            checkActive()
            chapter(name, Jsoup.parseBodyFragment(html, LocalNovelSource.ORIGIN))
        }
        fun chapter(name: String, document: Document, source: String = "") {
            checkActive()
            require(chapters.size < 20_000) { "Too many chapters" }
            val cleaned = Cleaner(Safelist.relaxed().addTags("section", "article", "figure", "figcaption", "sup", "sub", "ruby", "rt", "rp", "del", "s").removeAttributes("a", "href")).clean(document)
            if (cleaned.body().text().isBlank() && cleaned.selectFirst("img") == null) return
            chapters += name.ifBlank { "${chapters.size + 1}" }
            chapterSources += if (source.isBlank()) "" else MessageDigest.getInstance("SHA-256")
                .digest(source.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
            File(dir, "chapter-${chapters.size}.html").writeText(cleaned.body().html())
        }
        fun finish() {
            require(chapters.isNotEmpty()) { "No readable chapters" }
            // Only processed content is committed; the archive exists solely in the import cache.
            val metadata = JSONObject().put("title", title).put("author", author).put("summary", summary)
                .put("cover", cover ?: "").put("chapters", JSONArray(chapters)).put("originalRetained", false)
                .put("chapterSources", JSONArray(chapterSources))
            bookUuid?.let { metadata.put("bookUuid", it) } ?: metadata.put("identityScannedNoUuid", true)
            File(dir, "novel.json").writeText(metadata.toString())
        }
    }

    private fun readBounded(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n; require(total <= max) { "Novel file is too large" }; out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
    private fun resolve(base: String, href: String): String? = runCatching {
        val uri = java.net.URI(null, null, "/" + base, null).resolve(href.replace(" ", "%20")).normalize()
        if (uri.isAbsolute || uri.rawAuthority != null || uri.path.startsWith("/../")) null else uri.path.trimStart('/')
    }.getOrNull()
    private fun readEpub(input: InputStream, writer: Writer) {
        val entries = linkedMapOf<String, File>()
        val extracted = File(writer.dir, "_import").apply { mkdirs() }
        var total = 0L
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    writer.checkActive()
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory) {
                        require(entries.size < 10_000) { "Too many EPUB entries" }
                        val name = e.name.replace('\\', '/')
                        require(name.split('/').none { it == ".." } && !name.startsWith('/') && name !in entries) { "Invalid EPUB entry" }
                        val f = File(extracted, entries.size.toString())
                        f.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var size = 0L
                            while (true) {
                                writer.checkActive()
                                val count = zip.read(buffer)
                                if (count < 0) break
                                size += count; total += count
                                require(size <= 32L * 1024 * 1024 && total <= 256L * 1024 * 1024) { "EPUB is too large" }
                                out.write(buffer, 0, count)
                            }
                        }
                        entries[name] = f
                    } else {
                        require(readBounded(zip, 1024).isEmpty()) { "Invalid EPUB directory entry" }
                    }
                    zip.closeEntry()
                }
            }
            fun xml(path: String): Document {
                val file = entries[path] ?: throw IOException("Missing EPUB entry")
                require(file.length() <= 4L * 1024 * 1024) { "EPUB metadata is too large" }
                return file.inputStream().use { Jsoup.parse(it, null, "", Parser.xmlParser()) }
            }
            fun imageBytes(file: File): ByteArray {
                require(file.length() <= 20L * 1024 * 1024) { "EPUB illustration is too large" }
                writer.checkActive()
                return file.readBytes()
            }
            val opf = xml("META-INF/container.xml").getElementsByTag("rootfile").first()?.attr("full-path") ?: throw IOException("Missing EPUB package")
            val packageDoc = xml(opf)
            writer.bookUuid = LocalBookIdentity.fromEpub(packageDoc)
            fun field(tag: String) = packageDoc.getElementsByTag(tag).first()?.text().orEmpty()
            writer.title = field("dc:title").ifBlank { field("title") }.ifBlank { writer.title }
            writer.author = field("dc:creator").ifBlank { field("creator") }
            writer.summary = field("dc:description")
            val manifest = packageDoc.getElementsByTag("item").associateBy { it.attr("id") }
            val coverId = packageDoc.getElementsByTag("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")
            val coverItem = manifest.values.firstOrNull { "cover-image" in it.attr("properties").split(' ') } ?: manifest[coverId]
            coverItem?.let { item -> resolve(opf, item.attr("href"))?.let { path -> entries[path]?.let { writer.cover = writer.image(path, imageBytes(it), item.attr("media-type")) } } }
            for (ref in packageDoc.getElementsByTag("itemref")) {
                writer.checkActive()
                if (ref.attr("linear") == "no") continue
                val item = manifest[ref.attr("idref")] ?: continue
                if (item.attr("media-type") !in setOf("application/xhtml+xml", "text/html")) continue
                val path = resolve(opf, item.attr("href")) ?: continue
                val file = entries[path] ?: continue
                val markupBudget = (Runtime.getRuntime().maxMemory() / 24).coerceIn(1024L * 1024, 8L * 1024 * 1024)
                if (file.length() > markupBudget) throw IOException(dev.sakura.app.uiText(dev.sakura.app.R.string.epub_chapter_too_large))
                val doc = file.inputStream().use { Jsoup.parse(it, null, "") }
                doc.select("script,iframe,object,embed,link,style").remove()
                for (img in doc.select("img, image")) {
                    val src = img.attr("src").ifBlank { img.attr("xlink:href").ifBlank { img.attr("href") } }
                    val imagePath = resolve(path, src)
                    val stored = imagePath?.let { ip -> entries[ip]?.let { writer.image(ip, imageBytes(it), "") } }
                    if (stored == null) img.remove() else {
                        if (writer.cover == null && doc.body().text().isBlank()) writer.cover = stored
                        if (img.tagName() != "img") img.tagName("img")
                        img.attr("src", writer.url(stored))
                    }
                }
                val heading = doc.selectFirst("h1,h2,h3")?.text().orEmpty().ifBlank { doc.title() }
                writer.chapter(heading, doc, path)
            }
        } finally { extracted.deleteRecursively() }
    }
    private fun readFb2(input: InputStream, writer: Writer) {
        val metadata = Fb2Reader.readWithSources(
            input, writer.dir,
            image = { id, bytes -> writer.image(id, bytes, "") },
            imageUrl = writer::url,
            chapter = { title, html, source -> writer.chapter(title, Jsoup.parseBodyFragment(html, LocalNovelSource.ORIGIN), source) },
        )
        writer.title = metadata.title.ifBlank { writer.title }
        writer.author = metadata.author
        writer.summary = metadata.summary
        writer.cover = metadata.cover
        writer.bookUuid = metadata.bookUuid
    }
}

// Import, explicit local-book deletion and backup export share one publication boundary.
private val localBookLocks = Array(32) { Mutex() }
internal fun localBooksLock(context: Context): Mutex = localBookLocks[Math.floorMod(context.filesDir.canonicalPath.hashCode(), localBookLocks.size)]
