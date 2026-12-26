package dev.sakura.app.data

import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Relative paths under Sakura/downloads/novels; no broad storage permission. */
internal interface DownloadStorage {
    fun names(): List<String>
    fun inventory(): Map<String, Long> = names().associateWith { size(it) }
    fun exists(name: String): Boolean
    fun size(name: String): Long
    fun input(name: String): InputStream
    fun writeNew(name: String, writer: (OutputStream) -> Unit)
    fun delete(name: String)
    fun replace(name: String, writer: (OutputStream) -> Unit)
    fun localFile(name: String): File? = null
}

internal class PrivateDownloadStorage(private val dir: File) : DownloadStorage {
    override fun names() = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath }.toList()
    override fun exists(name: String) = File(dir, name).isFile
    override fun size(name: String) = File(dir, name).length()
    override fun input(name: String) = File(dir, name).inputStream()
    override fun localFile(name: String) = File(dir, name).takeIf { it.isFile }
    override fun writeNew(name: String, writer: (OutputStream) -> Unit) {
        val target = File(dir, name)
        target.parentFile!!.mkdirs()
        check(!target.exists()) { "File already exists: $name" }
        val temp = File.createTempFile("download-", ".tmp", target.parentFile!!)
        try {
            temp.outputStream().buffered().use(writer)
            if (!temp.renameTo(target)) throw IOException("Cannot save $name")
        } finally { temp.delete() }
    }
    override fun replace(name: String, writer: (OutputStream) -> Unit) {
        val target = File(dir, name)
        target.parentFile!!.mkdirs()
        val atomic = AtomicFile(target)
        val stream = atomic.startWrite()
        try { writer(stream); atomic.finishWrite(stream) } catch (e: Throwable) { atomic.failWrite(stream); throw e }
    }
    override fun delete(name: String) {
        val f = File(dir, name)
        if (f.exists() && !f.delete()) throw IOException("Cannot delete $name")
    }
}

internal class TreeDownloadStorage(private val context: Context, tree: Uri, section: String = "novels", private val cacheListings: Boolean = false) : DownloadStorage {
    private val resolver = context.contentResolver
    private val listings = HashMap<Uri, MutableMap<String, DocumentFile>>()
    private val parents = HashMap<Uri, Uri>()

    private fun child(parent: DocumentFile, name: String): DocumentFile? {
        if (!cacheListings) return parent.findFile(name)
        return listings.getOrPut(parent.uri) {
            parent.listFiles().mapNotNull { file ->
                file.name?.let { leaf ->
                    parents[file.uri] = parent.uri
                    leaf to file
                }
            }.toMap(LinkedHashMap())
        }[name]
    }

    private fun remember(parent: DocumentFile, file: DocumentFile, name: String) {
        if (!cacheListings) return
        listings[parent.uri]?.put(name, file)
        parents[file.uri] = parent.uri
    }
    private val root: DocumentFile = run {
        val picked = DocumentFile.fromTreeUri(context, tree) ?: throw IOException("Storage folder unavailable")
        val sakura = if (picked.name == "Sakura") picked else directory(picked, "Sakura", true)!!
        directory(directory(sakura, "downloads", true)!!, section, true)!!
    }
    private fun directory(parent: DocumentFile, name: String, create: Boolean): DocumentFile? {
        val child = child(parent, name) ?: if (create) parent.createDirectory(name)?.also { remember(parent, it, name) } else null
        if (child != null && (!child.isDirectory || child.name != name)) throw IOException("Invalid directory: $name")
        return child
    }
    private fun parent(name: String, create: Boolean): DocumentFile? {
        var current = root
        for (part in name.split('/').dropLast(1)) current = directory(current, part, create) ?: return null
        return current
    }
    private fun find(name: String): DocumentFile? {
        val directory = parent(name, false) ?: return null
        val leaf = name.substringAfterLast('/')
        return (child(directory, leaf) ?: child(directory, leaf + BACKUP_SUFFIX))?.takeIf { it.isFile }
    }
    override fun names(): List<String> {
        val result = mutableListOf<String>()
        fun visit(dir: DocumentFile, prefix: String) {
            for (file in dir.listFiles()) {
                val name = file.name ?: continue
                if (file.isDirectory) visit(file, "$prefix$name/")
                else if (file.isFile && !name.endsWith(STAGED_SUFFIX)) result += prefix + name.removeSuffix(BACKUP_SUFFIX)
            }
        }
        visit(root, "")
        return result.distinct()
    }
    override fun inventory(): Map<String, Long> {
        val result = linkedMapOf<String, Long>()
        fun visit(uri: Uri, prefix: String) {
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(uri, android.provider.DocumentsContract.getDocumentId(uri))
            val cols = arrayOf("document_id", "_display_name", "mime_type", "_size")
            resolver.query(children, cols, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val name = cursor.getString(1) ?: continue
                    if (cursor.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                        visit(android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, id), "$prefix$name/")
                    } else if (name.endsWith(BACKUP_SUFFIX)) {
                        result.putIfAbsent(prefix + name.removeSuffix(BACKUP_SUFFIX), cursor.getLong(3))
                    } else if (!name.endsWith(STAGED_SUFFIX)) result[prefix + name] = cursor.getLong(3)
                }
            } ?: throw IOException("Cannot list storage folder")
        }
        visit(root.uri, "")
        return result
    }
    override fun exists(name: String) = find(name) != null
    override fun size(name: String) = find(name)?.length() ?: 0L
    override fun input(name: String): InputStream = resolver.openInputStream(find(name)?.uri ?: throw IOException("Missing $name")) ?: throw IOException("Cannot read $name")
    override fun writeNew(name: String, writer: (OutputStream) -> Unit) {
        check(!exists(name)) { "File already exists: $name" }
        replace(name, writer)
    }
    override fun replace(name: String, writer: (OutputStream) -> Unit) {
        val directory = checkNotNull(parent(name, true))
        val leaf = name.substringAfterLast('/')
        val stagedLeaf = leaf + STAGED_SUFFIX
        val backupLeaf = leaf + BACKUP_SUFFIX
        deleteDocument(child(directory, stagedLeaf))
        val backup = child(directory, backupLeaf)
        val live = child(directory, leaf)
        val previous = when {
            live != null -> live.also { deleteDocument(backup) }
            backup != null -> backup.also { renameDocument(directory, it, leaf) }
            else -> null
        }
        val staged = directory.createFile("application/octet-stream", stagedLeaf) ?: throw IOException("Cannot stage download")
        remember(directory, staged, stagedLeaf)
        var committed = false
        try {
            if (staged.name != stagedLeaf) throw IOException("Storage provider changed file name")
            (resolver.openOutputStream(staged.uri, "wt") ?: throw IOException("Cannot stage download")).buffered().use(writer)
            if (previous != null) renameDocument(directory, previous, backupLeaf)
            renameDocument(directory, staged, leaf)
            committed = true
        } catch (e: Throwable) {
            if (child(directory, leaf) == null) {
                child(directory, backupLeaf)?.let { runCatching { renameDocument(directory, it, leaf) } }
            }
            throw e
        } finally {
            runCatching { deleteDocument(child(directory, if (committed) backupLeaf else stagedLeaf)) }
            if (staged.name != leaf && staged.name != stagedLeaf) staged.delete()
        }
    }

    private fun renameDocument(parent: DocumentFile, document: DocumentFile, name: String) {
        val oldName = document.name
        val oldUri = document.uri
        if (!document.renameTo(name) || document.name != name) {
            listings.remove(parent.uri)
            throw IOException("Storage provider cannot rename download")
        }
        listings[parent.uri]?.remove(oldName)
        parents.remove(oldUri)
        remember(parent, document, name)
    }

    private fun deleteDocument(document: DocumentFile?) {
        if (document == null) return
        val name = document.name
        if (!document.delete()) throw IOException("Cannot delete download")
        parents.remove(document.uri)?.let { listings[it]?.remove(name) }
    }

    override fun delete(name: String) {
        val directory = parent(name, false) ?: return
        val leaf = name.substringAfterLast('/')
        deleteDocument(child(directory, leaf + STAGED_SUFFIX))
        deleteDocument(child(directory, leaf + BACKUP_SUFFIX))
        deleteDocument(child(directory, leaf))
    }

    private companion object {
        const val BACKUP_SUFFIX = ".sakura-bak"
        const val STAGED_SUFFIX = ".sakura-tmp.bin"
    }
}

/** Both original and translated chapters use one directory registry and storage selection. */
class NovelDownloadStorage(context: Context, private val repo: PluginRepository, private val cache: NovelCache, private val library: LibraryRepository) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("sakura_download_storage", Context.MODE_PRIVATE)
    private val privateStorage = PrivateDownloadStorage(File(app.filesDir, "Sakura/downloads/novels"))
    private val registry = AtomicFile(File(app.filesDir, "download_paths_v2.json"))
    private val paths = readRegistry(registry)
    private val chapterRegistry = AtomicFile(File(app.filesDir, "chapter_names.json"))
    private val chapterNames = readRegistry(chapterRegistry)
    // Mutable index is accessed only under monitor; readers outside it receive a stable snapshot.
    private var inventoryCache: MutableMap<String, Long>? = null
    private var inventorySnapshot: Map<String, Long>? = null

    private fun readRegistry(file: AtomicFile): JSONObject {
        fun read(candidate: AtomicFile): JSONObject? = runCatching {
            JSONObject(candidate.readFully().toString(Charsets.UTF_8)).also { value ->
                require(value.keys().asSequence().all { value.get(it) is String })
            }
        }.getOrNull()
        val value = read(file) ?: read(AtomicFile(File(file.baseFile.path + ".recovery"))) ?: JSONObject()
        if (value.length() > 0) preserveRegistry(file, value)
        return value
    }

    private fun preserveRegistry(file: AtomicFile, value: JSONObject) {
        val copy = AtomicFile(File(file.baseFile.path + ".recovery"))
        val output = copy.startWrite()
        try {
            output.write(value.toString().toByteArray(Charsets.UTF_8))
            copy.finishWrite(output)
        } catch (e: Exception) {
            copy.failWrite(output)
            dev.sakura.plugin.AppLog.w("storage", "Cannot preserve download registry")
        }
    }

    private fun inventoryLocked(): MutableMap<String, Long> =
        inventoryCache ?: open(_folder.value).inventory().toMutableMap().also { inventoryCache = it }

    internal fun inventory(): Map<String, Long> = synchronized(monitor) {
        inventorySnapshot ?: inventoryLocked().toMap().also { inventorySnapshot = it }
    }

    internal fun inventorySize(name: String): Long = synchronized(monitor) {
        inventoryLocked()[name] ?: 0L
    }

    internal fun invalidateInventory() = synchronized(monitor) {
        inventoryCache = null
        inventorySnapshot = null
    }

    internal fun noteSize(name: String, bytes: Long?) = synchronized(monitor) {
        val index = inventoryCache ?: return@synchronized
        val previous = if (bytes == null) index.remove(name) else index.put(name, bytes)
        if (previous != bytes) inventorySnapshot = null
    }
    internal fun chapterStem(key: String): String = synchronized(monitor) {
        chapterNames.optString(key).ifEmpty { MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } }
    }
    internal fun registeredChapterKeys(): Set<String> = synchronized(monitor) {
        chapterNames.keys().asSequence().filter { paths.has(novelKey(it)) }.toSet()
    }
    internal suspend fun ensureChapterName(key: String) {
        ensure(key)
        val (pid, novel, chapter) = key.split('|', limit = 3)
        val cached = cache.get(pid, novel)?.novel
        val recorded = cache.catalog.get(pid, novel)
        val details = cached ?: recorded?.let { it.details() }
            ?: cache.withRefresh(pid, novel) {
                cache.get(pid, novel)?.let { return@withRefresh it.novel }
                val plugin = repo.novelSource(pid)
                val loaded = plugin.loadChapterPages(novel, onIdentified = { cache.identify(pid, novel, it) })
                cache.put(pid, novel, loaded, plugin.meta.imageHeaders)
                loaded
            }
        cache.catalog.offer(pid, novel, details, repo.installedEntry(pid)?.site.orEmpty())
        cache.catalog.flush(libraryKey(pid, novel))
        if (synchronized(monitor) { chapterNames.has(key) }) return
        val chapters = details.chapters
        val index = chapters.indexOfFirst { it.path == chapter }
        val title = chapters.getOrNull(index)?.name ?: chapter.substringAfterLast('/').ifBlank { "Chapter" }
        synchronized(monitor) {
            if (chapterNames.has(key)) return
            val old = chapterStem(key)
            val files = inventoryLocked()
            // Existing files retain their registered identity; new downloads get readable names.
            if (path(key) + "/$old.html" in files || path(key) + "/_translated/$old.chapter.json" in files) return
            val number = if (index >= 0) (index + 1).toString().padStart(3, '0') else "000"
            val base = "$number - ${safe(title)}"
            val conflict = chapterNames.keys().asSequence().any { novelKey(it) == novelKey(key) && chapterNames.getString(it).equals(base, true) }
            val stem = if (conflict) "$base [${digest(key)}]" else base
            chapterNames.put(key, stem)
            val out = chapterRegistry.startWrite()
            try { out.write(chapterNames.toString().toByteArray()); chapterRegistry.finishWrite(out); preserveRegistry(chapterRegistry, chapterNames) }
            catch (e: Throwable) { chapterRegistry.failWrite(out); chapterNames.remove(key); throw e }
        }
    }
    private val _folder = MutableStateFlow(prefs.getString("tree", null))
    val folder = _folder.asStateFlow()
    val folderName: String get() {
        val picked = _folder.value?.let { value ->
            val uri = Uri.parse(value)
            // Match the actual directory selection used by TreeDownloadStorage.
            runCatching { DocumentFile.fromTreeUri(app, uri)?.name }.getOrNull()
                ?: runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri).substringAfterLast('/').substringAfterLast(':') }.getOrNull()
        }
        return if (picked == "Sakura") "downloads/novels" else "Sakura/downloads/novels"
    }
    private val monitor = Any()
    private val mutation = kotlinx.coroutines.sync.Mutex()
    internal suspend fun <T> mutate(action: suspend () -> T): T = mutation.withLock { action() }
    private val recoveryLock = kotlinx.coroutines.sync.Mutex()
    private var recoveryChecked = false
    private fun originals(tree: String?, cacheListings: Boolean = false): DownloadStorage =
        tree?.let { TreeDownloadStorage(app, Uri.parse(it), "local_novel", cacheListings) }
            ?: PrivateDownloadStorage(File(app.filesDir, "Sakura/downloads/local_novel"))

    internal fun saveOriginal(file: File, title: String, extension: String, hash: String) = synchronized(monitor) {
        val storage = originals(_folder.value)
        val base = safe(title.substringBeforeLast('.').ifBlank { "Novel" })
        var name = "$base.$extension"
        if (storage.exists(name) && storage.input(name).sha256() != hash) name = "$base-$hash.$extension"
        if (!storage.exists(name)) {
            storage.writeNew(name) { out -> file.inputStream().use { it.copyTo(out) } }
        }
        check(storage.input(name).sha256() == hash) { "Original verification failed" }
        name
    }

    internal suspend fun <T> withOriginals(action: (DownloadStorage) -> T): T = mutate { synchronized(monitor) {
        action(originals(_folder.value))
    } }

    private fun open(tree: String?, cacheListings: Boolean = false): DownloadStorage = tree?.let { TreeDownloadStorage(app, Uri.parse(it), cacheListings = cacheListings) } ?: privateStorage
    internal fun <T> inspect(block: (DownloadStorage) -> T): T = synchronized(monitor) { block(open(_folder.value, cacheListings = true)) }
    internal fun <T> access(block: (DownloadStorage) -> T): T = synchronized(monitor) { block(open(_folder.value)) }
    // ChapterDownloads holds its fetchLock throughout writing, so its storage cannot move during a download.
    internal fun currentForDownload(): DownloadStorage = synchronized(monitor) { open(_folder.value) }
    internal fun registeredPaths(): Set<String> = synchronized(monitor) { paths.keys().asSequence().map { paths.getString(it) }.toSet() }
    private fun safe(value: String): String {
        val cleaned = value.map { c -> if (c.isISOControl() || c in "<>:\\|?*/\"") '_' else c }.joinToString("").trim().trimEnd('.')
        // Leave room for collision suffixes and respect common file systems' byte limits.
        val out = StringBuilder()
        var bytes = 0
        val iterator = cleaned.codePoints().iterator()
        while (iterator.hasNext()) {
            val part = String(Character.toChars(iterator.nextInt()))
            val size = part.toByteArray(Charsets.UTF_8).size
            if (bytes + size > 180) break
            out.append(part); bytes += size
        }
        return out.toString().trimEnd('.', ' ').ifBlank { "_" }
    }
    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)
    private fun novelKey(key: String) = key.split('|', limit = 3).take(2).joinToString("|")
    internal fun path(key: String): String = synchronized(monitor) {
        paths.optString(novelKey(key)).takeIf { it.isNotBlank() } ?: throw IOException("Download path is not registered")
    }
    private fun checkLocalAvailable(owner: String) {
        if (!owner.startsWith(dev.sakura.plugin.LocalNovelSource.ID + "|")) return
        check(!LocalBookDeletion.blocked(owner) &&
            File(dev.sakura.plugin.LocalNovelSource.root(app), owner.substringAfter('|')).isDirectory) { "Local book unavailable" }
    }

    suspend fun ensure(key: String) {
        val novelKey = novelKey(key)
        checkLocalAvailable(novelKey)
        if (synchronized(monitor) { paths.has(novelKey) }) return
        val (pluginId, novelPath) = novelKey.split('|', limit = 2)
        val source = if (pluginId == dev.sakura.plugin.LocalNovelSource.ID) "Local" else repo.installedEntry(pluginId)?.name ?: pluginId
        val title = cache.get(pluginId, novelPath)?.novel?.name
            ?: library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == novelPath }?.name
            ?: repo.novelSource(pluginId).parseNovel(novelPath).name
        synchronized(monitor) {
            checkLocalAvailable(novelKey)
            if (paths.has(novelKey)) return
            val existing = paths.keys().asSequence().toList()
            var sourceFolder = safe(source)
            val conflictingSource = existing.any { it.substringBefore('|') != pluginId && paths.getString(it).substringBefore('/').equals(sourceFolder, true) }
            if (conflictingSource) sourceFolder += " [${digest(pluginId)}]"
            // Keep the same source folder for subsequent titles, even if its display name changes.
            existing.firstOrNull { it.substringBefore('|') == pluginId }?.let { sourceFolder = paths.getString(it).substringBefore('/') }
            val base = "$sourceFolder/${safe(title)}"
            val path = if (existing.any { paths.getString(it).equals(base, true) }) "$base [${digest(novelKey)}]" else base
            paths.put(novelKey, path)
            val stream = registry.startWrite()
            try { stream.write(paths.toString().toByteArray()); registry.finishWrite(stream); preserveRegistry(registry, paths) }
            catch (e: Throwable) { registry.failWrite(stream); paths.remove(novelKey); throw e }
            val storage = open(_folder.value)
            val identity = JSONObject().put("novel", novelKey).toString().toByteArray(Charsets.UTF_8)
            storage.replace("$path/.sakura-storage.json") { it.write(identity) }
        }
    }
    /** Rebuild from self-describing files, then use legacy indexes/cache where an unambiguous match exists. */
    internal suspend fun recoverRegistries(force: Boolean = false): Int = recoveryLock.withLock {
        if (recoveryChecked && !force) return@withLock 0
        val known = linkedSetOf<String>()
        for (name in listOf("downloads_v2.json", "translations_v2.json")) {
            runCatching {
                val array = org.json.JSONArray(AtomicFile(File(app.filesDir, name)).readFully().toString(Charsets.UTF_8))
                for (i in 0 until array.length()) known.add(array.getString(i))
            }
        }
        val novelKeys = known.mapTo(linkedSetOf(), ::novelKey)
        library.state.value.items.forEach { novelKeys.add(libraryKey(it.pluginId, it.path)) }
        val cached = linkedMapOf<String, dev.sakura.plugin.NovelDetails>()
        for (key in novelKeys) {
            val parts = key.split('|', limit = 2)
            if (parts.size == 2) cache.get(parts[0], parts[1])?.novel?.let { cached[key] = it }
        }
        val recovered = synchronized(monitor) {
            val needsScan = force || paths.length() == 0 || chapterNames.length() == 0
            if (!needsScan) return@synchronized 0
            val storage = open(_folder.value, cacheListings = true)
            val names = storage.inventory().keys
            val nextPaths = JSONObject(paths.toString())
            val nextChapters = JSONObject(chapterNames.toString())
            fun register(key: String, name: String) {
                if (key.split('|', limit = 3).size != 3) return
                val translated = name.contains("/_translated/")
                val folder = if (translated) name.substringBeforeLast("/_translated/") else name.substringBeforeLast('/')
                if (folder.split('/').size != 2) return
                val owner = novelKey(key)
                if (nextPaths.has(owner) && nextPaths.getString(owner) != folder) return
                val otherOwner = nextPaths.keys().asSequence().any { it != owner && nextPaths.getString(it) == folder }
                if (otherOwner) return
                nextPaths.put(owner, folder)
                val stem = name.substringAfterLast('/').removeSuffix(if (translated) ".chapter.json" else ".html")
                nextChapters.put(key, stem)
            }
            for (name in names.filter { it.endsWith("/.sakura-storage.json") }) {
                runCatching {
                    val identity = JSONObject(storage.input(name).bufferedReader().use { it.readText() }).getString("novel")
                    val folder = name.substringBeforeLast('/')
                    if (!nextPaths.has(identity) && folder.split('/').size == 2 &&
                        nextPaths.keys().asSequence().none { nextPaths.getString(it) == folder }) nextPaths.put(identity, folder)
                }
            }
            fun header(name: String): String = storage.input(name).bufferedReader().use { reader ->
                val chars = CharArray(16 * 1024)
                var count = 0
                while (count < chars.size) {
                    val read = reader.read(chars, count, chars.size - count)
                    if (read < 0) break
                    count += read
                }
                String(chars, 0, count)
            }
            for (name in names.filter { it.endsWith(".chapter.json") || it.endsWith(".html") }) {
                runCatching {
                    val content = header(name)
                    val key = if (name.endsWith(".chapter.json")) {
                        val parser = org.json.JSONTokener(content)
                        if (parser.nextClean() == '{' && parser.nextValue() == "key" && parser.nextClean() == ':')
                            parser.nextValue() as? String ?: ""
                        else ""
                    } else {
                        val encoded = content.substringAfter("<!--sakura-key:", "").substringBefore("-->")
                        if (encoded.isEmpty()) "" else android.util.Base64.decode(encoded, android.util.Base64.DEFAULT).toString(Charsets.UTF_8)
                    }
                    if (key.isNotBlank()) register(key, name)
                }
            }
            for ((owner, novel) in cached) {
                val matches = names.map { if (it.contains("/_translated/")) it.substringBefore("/_translated/") else it.substringBeforeLast('/') }.toSet().filter { folder ->
                    val leaf = folder.substringAfterLast('/')
                    leaf == safe(novel.name) || leaf.startsWith(safe(novel.name) + " [")
                }
                val folder = nextPaths.optString(owner).ifBlank { matches.singleOrNull().orEmpty() }
                if (folder.isBlank()) continue
                novel.chapters.forEachIndexed { index, chapter ->
                    val key = "$owner|${chapter.path}"
                    val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
                    val readable = (index + 1).toString().padStart(3, '0') + " - " + safe(chapter.name)
                    val candidates = listOf("$folder/$hash.html", "$folder/_translated/$hash.chapter.json",
                        "$folder/$readable.html", "$folder/_translated/$readable.chapter.json").filter { it in names }
                    candidates.firstOrNull()?.let { register(key, it) }
                }
            }
            for (key in known) {
                val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
                val matches = names.filter { it.substringAfterLast('/') in setOf("$hash.html", "$hash.chapter.json") }
                matches.firstOrNull()?.let { register(key, it) }
            }
            val count = (nextPaths.length() - paths.length()) + (nextChapters.length() - chapterNames.length())
            if (nextPaths.toString() != paths.toString() || nextChapters.toString() != chapterNames.toString()) {
                writeAtomic(registry.baseFile, nextPaths.toString())
                writeAtomic(chapterRegistry.baseFile, nextChapters.toString())
                for (key in nextPaths.keys()) paths.put(key, nextPaths.getString(key))
                for (key in nextChapters.keys()) chapterNames.put(key, nextChapters.getString(key))
                preserveRegistry(registry, paths)
                preserveRegistry(chapterRegistry, chapterNames)
                invalidateInventory()
            }
            count
        }
        recoveryChecked = true
        recovered
    }

    /** Move only the current layout, never import legacy files. */
    /** Remove only registered book files/metadata. Never recursively delete an arbitrary external folder. */
    internal fun forgetLocalRegistry(owner: String) = synchronized(monitor) {
        require(owner.startsWith(dev.sakura.plugin.LocalNovelSource.ID + "|"))
        val folder = paths.optString(owner)
        if (folder.isBlank()) return@synchronized
        require(folder.split('/').size == 2 && folder.split('/').none { it.isBlank() || it == "." || it == ".." })
        require(paths.keys().asSequence().none { it != owner && paths.getString(it).equals(folder, true) })
        val storage = open(_folder.value)
        val meta = "$folder/.sakura-storage.json"
        if (storage.exists(meta)) {
            require(JSONObject(storage.input(meta).bufferedReader().use { it.readText() }).getString("novel") == owner)
            storage.delete(meta)
        }
        // Delete registered remnants even if a damaged translation was not in the index.
        val keys = chapterNames.keys().asSequence().filter { novelKey(it) == owner }.toList()
        for (key in keys) {
            val stem = chapterNames.getString(key)
            require('/' !in stem && '\\' !in stem && stem.isNotBlank())
            val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
            for (file in listOf("$folder/$stem.html", "$folder/$digest.images.json",
                "$folder/_translated/$stem.chapter.json", "$folder/_translated/$digest.images.json")) {
                storage.delete(file)
            }
        }
        // Image blobs are confined to this registered novel folder.
        storage.inventory().keys.filter { file ->
            file.substringBeforeLast('/') == "$folder/_images" &&
                file.substringAfterLast('/').matches(Regex("img-[a-f0-9]{64}\\.bin"))
        }.forEach(storage::delete)
        // Keep unknown files and directories untouched.
        val nextPaths = JSONObject(paths.toString()).also { it.remove(owner) }
        val nextChapters = JSONObject(chapterNames.toString())
        chapterNames.keys().asSequence().filter { novelKey(it) == owner }.toList().forEach { nextChapters.remove(it) }
        writeAtomic(registry.baseFile, nextPaths.toString())
        writeAtomic(chapterRegistry.baseFile, nextChapters.toString())
        paths.remove(owner)
        chapterNames.keys().asSequence().filter { novelKey(it) == owner }.toList().forEach { chapterNames.remove(it) }
        preserveRegistry(registry, paths)
        preserveRegistry(chapterRegistry, chapterNames)
        invalidateInventory()
    }

    internal fun moveTo(tree: Uri?) {
        val oldTree = _folder.value
        val next = tree?.toString()
        if (tree != null) app.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (oldTree == next) return
        val source = open(oldTree, cacheListings = true)
        val dest = open(next, cacheListings = true)
        val (owned, registeredFiles) = synchronized(monitor) {
            registeredPaths() to chapterNames.keys().asSequence().flatMap { key ->
                val stem = chapterNames.getString(key)
                sequenceOf("${path(key)}/$stem.html", "${path(key)}/_translated/$stem.chapter.json")
            }.toHashSet()
        }
        val managedLeaf = Regex("(?:[a-f0-9]{40}\\.(?:html|images\\.json|chapter\\.json)|img-[a-f0-9]{64}\\.bin)")
        val files = source.inventory().keys.filter { name ->
            val novelFolder = name.split('/', limit = 3).take(2).joinToString("/")
            novelFolder in owned && (name.endsWith("/.sakura-storage.json") || name in registeredFiles || managedLeaf.matches(name.substringAfterLast('/')))
        }
        val created = mutableListOf<String>()
        val createdOriginals = mutableListOf<Pair<DownloadStorage, String>>()
        var published = false
        try {
            for (name in files) {
                copyVerified(source, dest, name) { created += it }
            }
            val oldOriginals = originals(oldTree, cacheListings = true)
            val newOriginals = originals(next, cacheListings = true)
            for (name in oldOriginals.names().filter { '/' !in it && (it.endsWith(".epub") || it.endsWith(".fb2")) }) {
                if (!newOriginals.exists(name)) {
                    copyVerified(oldOriginals, newOriginals, name) { createdOriginals += newOriginals to it }
                    continue
                }
                val hash = oldOriginals.input(name).sha256()
                val target = if (newOriginals.exists(name) && newOriginals.input(name).sha256() != hash)
                    name.substringBeforeLast('.') + "-" + hash + "." + name.substringAfterLast('.') else name
                if (!newOriginals.exists(target)) {
                    newOriginals.writeNew(target) { out -> oldOriginals.input(name).use { it.copyTo(out) } }
                    createdOriginals += newOriginals to target
                }
                check(newOriginals.input(target).sha256() == hash) { "Original verification failed: $name" }
            }
            synchronized(monitor) {
                check(_folder.value == oldTree) { "Storage changed during copying" }
                check(prefs.edit().apply { if (next == null) remove("tree") else putString("tree", next) }.commit()) { "Cannot save folder preference" }
                published = true
                _folder.value = next
                invalidateInventory()
            }
        } catch (e: Throwable) {
            if (!published) {
                created.forEach { runCatching { dest.delete(it) } }
                createdOriginals.forEach { (store, name) -> runCatching { store.delete(name) } }
            }
            throw e
        }
        // Do not delete source if two SAF selections can refer to the same physical directory.
        // Old copies can be removed manually after verifying the new location.
    }
}

internal fun InputStream.sha256(): String = use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}
