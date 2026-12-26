package dev.sakura.app.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import dev.sakura.app.R
import dev.sakura.app.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class BackupGroup(val id: String, val label: Int) {
    Library("library", R.string.backup_group_library),
    History("history", R.string.backup_group_history),
    Bookmarks("bookmarks", R.string.backup_group_bookmarks),
    Settings("settings", R.string.backup_group_settings),
    Sources("sources", R.string.backup_group_sources),
    Statistics("statistics", R.string.backup_group_statistics),
}

data class BackupPreview(val created: Long?, val counts: Map<BackupGroup, Int>, val files: Int, val invalid: Map<BackupGroup, String> = emptyMap())
internal class PreparedBackup(val directory: File, val preview: BackupPreview)

/** Selective backups keep the existing allowlist. Format 2 adds section information and
 * permits library.json to contain just items or just reading flags/progress.
 * Format 1 remains importable. No downloads, web sessions or translation credentials are added. */
class BackupManager(private val context: Context, private val plugins: dev.sakura.plugin.PluginRepository? = null) {
    private val lock = Mutex()
    private val jsonFiles = linkedMapOf(
        "history.json" to BackupGroup.History, "positions.json" to BackupGroup.History,
        "bookmarks.json" to BackupGroup.Bookmarks, "overrides.json" to BackupGroup.Library,
        "categories.json" to BackupGroup.Library, "reading_stats.json" to BackupGroup.Statistics,
        "operation_history.json" to BackupGroup.History, "library_updates.json" to BackupGroup.Library,
    )
    private val dirs = linkedMapOf(
        "covers" to BackupGroup.Library, "fonts" to BackupGroup.Settings,
        "plugins" to BackupGroup.Sources, "local_novels" to BackupGroup.Library,
        "reader_notes" to BackupGroup.Bookmarks, "chapter_identities" to BackupGroup.History,
        "chapter_catalog" to BackupGroup.History,
    )
    private val prefNames = listOf(
        "sakura_library_updates", "sakura_recommendations", "sakura_translate_profiles", "sakura_translation_options",
        "sakura_ui_language", "sakura_theme", "sakura_novel_prefs", "sakura_reader",
        "sakura_sources", "sakura_repos", "sakura_plugin_storage", "sakura_network",
    ).associateWith {
        if (it in setOf("sakura_sources", "sakura_repos", "sakura_plugin_storage")) BackupGroup.Sources else BackupGroup.Settings
    }
    private val prefsDir get() = File(context.applicationInfo.dataDir, "shared_prefs")
    private val pending get() = File(context.noBackupFilesDir, "pending_restore")
    private val resultFile get() = AtomicFile(File(context.noBackupFilesDir, "restore_result"))

    private fun group(name: String): BackupGroup? {
        if (name.startsWith("prefs/")) {
            val file = name.removePrefix("prefs/")
            return if (file.endsWith(".xml")) prefNames[file.removeSuffix(".xml")] else null
        }
        if (!name.startsWith("files/")) return null
        val rest = name.removePrefix("files/")
        return if ('/' in rest) dirs[rest.substringBefore('/')] else jsonFiles[rest]
    }

    private fun libraryPart(source: JSONObject, selected: Set<BackupGroup>): JSONObject = JSONObject().also { out ->
        if (BackupGroup.Library in selected && source.has("items")) out.put("items", source.getJSONArray("items"))
        if (BackupGroup.History in selected) {
            if (source.has("read")) out.put("read", source.getJSONObject("read"))
            if (source.has("progress")) out.put("progress", source.getJSONObject("progress"))
        }
    }

    suspend fun export(uri: Uri, selected: Set<BackupGroup>): Int =
        if (BackupGroup.Library in selected) localBooksLock(context).withLock { exportLocked(uri, selected) }
        else exportLocked(uri, selected)

    private suspend fun exportLocked(uri: Uri, selected: Set<BackupGroup>): Int = withContext(Dispatchers.IO) {
        lock.withLock {
            require(selected.isNotEmpty())
            var count = 0
            val publication = BackupPublication(context)
            val archive = File.createTempFile("backup-", ".zip", context.cacheDir)
            val reservation = try { publication.reserve(uri) } catch (error: Throwable) {
                archive.delete()
                throw error
            }
            try {
                val snapshots = RepositorySnapshot.snapshotFiles {
                    fun snapshot(file: File): ByteArray {
                        if (file.length() > 32L * 1024 * 1024) throw IOException(uiText(R.string.backup_too_large))
                        return file.readBytes()
                    }
                    buildMap<String, ByteArray> {
                        if (BackupGroup.Library in selected || BackupGroup.History in selected) {
                            File(context.filesDir, "library.json").takeIf { it.isFile }?.let { put("library.json", snapshot(it)) }
                        }
                        for ((name, group) in jsonFiles) if (group in selected) {
                            File(context.filesDir, name).takeIf { it.isFile }?.let { put(name, snapshot(it)) }
                        }
                    }
                }
                val resources = linkedMapOf<String, File>()
                for ((d, g) in dirs) if (g in selected) {
                    val root = File(context.filesDir, d)
                    val roots = if (d == "local_novels") root.listFiles().orEmpty()
                        .filter { it.isDirectory && !it.name.startsWith(".") }
                        .onEach { BackupContents.validateBook(it) } else listOf(root)
                    roots.forEach { directory ->
                        directory.walkTopDown().onEnter { !it.name.startsWith(".") }.filter {
                            it.isFile && !it.name.endsWith(".tmp") && !it.name.endsWith(".new") && !it.name.endsWith(".bak")
                        }.forEach {
                            resources["files/$d/" + it.relativeTo(root).invariantSeparatorsPath] = it
                            if (resources.size + snapshots.size + 1 > MAX_ENTRIES) throw IOException(uiText(R.string.backup_too_large))
                        }
                    }
                }
                val preferenceBytes = linkedMapOf<String, ByteArray>()
                for ((n, g) in prefNames) if (g in selected && n != "sakura_plugin_storage") {
                    if (!context.getSharedPreferences(n, Context.MODE_PRIVATE).edit().commit())
                        throw IOException(uiText(R.string.backup_invalid))
                    val values = context.getSharedPreferences(n, Context.MODE_PRIVATE).all
                    val portable = when (n) {
                        "sakura_network" -> values.filterKeys { it in PreferenceXml.networkKeys }
                        "sakura_reader" -> PreferenceXml.portableReader(values)
                        "sakura_translate_profiles", "sakura_translation_options" -> PreferenceXml.translationOptions(values, n == "sakura_translate_profiles")
                        else -> values
                    }
                    if (portable.isNotEmpty()) preferenceBytes["prefs/$n.xml"] = PreferenceXml.encode(portable).toByteArray(Charsets.UTF_8)
                }
                // Preflight before compression. Streaming checks below also cover growing resources.
                var preflightBytes = snapshots.values.sumOf { it.size.toLong() } + preferenceBytes.values.sumOf { it.size.toLong() }
                if (resources.size + snapshots.size + preferenceBytes.size + 1 > MAX_ENTRIES) throw IOException(uiText(R.string.backup_too_large))
                resources.forEach { (name, file) ->
                    ensureActive()
                    val size = file.length()
                    if (size > entryLimit(name)) throw IOException(uiText(R.string.backup_too_large))
                    preflightBytes += size
                }
                if (preferenceBytes.any { (name, bytes) -> bytes.size.toLong() > entryLimit(name) }) throw IOException(uiText(R.string.backup_too_large))
                if (preflightBytes > MAX_TOTAL) throw IOException(uiText(R.string.backup_too_large))
                var exportedBytes = 0L
                var exportedEntries = 0
                fun beginEntry() {
                    if (++exportedEntries > MAX_ENTRIES) throw IOException(uiText(R.string.backup_too_large))
                }
                fun account(name: String, size: Long, delta: Int) {
                    exportedBytes += delta
                    if (size > entryLimit(name) || exportedBytes > MAX_TOTAL) throw IOException(uiText(R.string.backup_too_large))
                }
                ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                    fun bytes(name: String, data: ByteArray, counted: Boolean = true) {
                        beginEntry()
                        account(name, data.size.toLong(), data.size)
                        zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
                        if (counted) count++
                    }
                    fun put(name: String, file: File) {
                        beginEntry()
                        zip.putNextEntry(ZipEntry(name))
                        file.inputStream().buffered().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var size = 0L
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                size += n
                                account(name, size, n)
                                zip.write(buffer, 0, n)
                            }
                        }
                        zip.closeEntry()
                        count++
                    }
                    bytes(MANIFEST, JSONObject().put("format", 2).put("created", System.currentTimeMillis())
                        .put("sections", JSONArray(selected.map { it.id })).toString().toByteArray(Charsets.UTF_8), false)
                    snapshots["library.json"]?.let { library ->
                        val part = libraryPart(JSONObject(library.toString(Charsets.UTF_8)), selected)
                        part.optJSONArray("items")?.let { removePrivateHeaders(it, "headers") }
                        if (part.length() > 0) bytes(LIBRARY, part.toString().toByteArray(Charsets.UTF_8))
                    }
                    for ((n, g) in jsonFiles) if (g in selected) {
                        ensureActive()
                        snapshots[n]?.let { contents ->
                            if (n == "history.json") {
                                val history = JSONArray(contents.toString(Charsets.UTF_8))
                                removePrivateHeaders(history, "h")
                                bytes("files/$n", history.toString().toByteArray(Charsets.UTF_8))
                            } else bytes("files/$n", contents)
                        }
                    }
                    for ((name, data) in preferenceBytes) bytes(name, data)
                    for ((name, file) in resources) {
                        ensureActive()
                        put(name, file)
                    }
                }
                ensureActive()
                if (count == 0) throw IOException(uiText(R.string.backup_empty))
                publication.publish(reservation, archive)
            } finally {
                archive.delete()
                withContext(kotlinx.coroutines.NonCancellable) {
                    runCatching { publication.release(reservation) }
                }
            }
            count
        }
    }

    private fun removePrivateHeaders(entries: JSONArray, key: String) {
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val headers = entry.optJSONObject(key) ?: continue
            for (name in headers.keys().asSequence().toList()) {
                if (!name.equals("Accept", true) && !name.equals("Accept-Language", true) &&
                    !name.equals("User-Agent", true)) headers.remove(name)
            }
        }
    }

    internal suspend fun pendingExports(): List<BackupPublication.Pending> = withContext(Dispatchers.IO) {
        BackupPublication(context).pending()
    }
    internal suspend fun retryExport(id: String, uri: Uri) { BackupPublication(context).retry(id, uri) }

    data class RecoveryCandidate(val id: String, val component: String, val time: Long)

    suspend fun recoveryCandidates(): List<RecoveryCandidate> = withContext(Dispatchers.IO) {
        val known = jsonFiles.keys + "library.json"
        val archived = File(context.filesDir, "corrupt_snapshots").listFiles().orEmpty().filter { it.isFile }
            .mapNotNull { file ->
                known.firstOrNull { file.name.startsWith("$it-") }?.let {
                    RecoveryCandidate(file.name, it, file.lastModified())
                }
            }
        val active = known.mapNotNull { name ->
            val file = File(context.filesDir, name)
            if (!file.isFile) return@mapNotNull null
            val valid = runCatching { BackupValidation.json(name, file.readText()) }.isSuccess
            if (valid) null else RecoveryCandidate(name, name, file.lastModified())
        }
        (archived + active).sortedByDescending { it.time }
    }

    internal suspend fun prepareRecovery(id: String): PreparedBackup = withContext(Dispatchers.IO) {
        lock.withLock {
            val candidate = recoveryCandidates().firstOrNull { it.id == id } ?: error("Recovery file is unavailable")
            val source = if (id == candidate.component) File(context.filesDir, id)
                else File(context.filesDir, "corrupt_snapshots/$id")
            val recovered = JsonRecovery.recover(candidate.component, source.readText())
            val current = runCatching {
                val file = File(context.filesDir, candidate.component)
                BackupValidation.json(candidate.component, file.readText())
            }.getOrNull()
            val merged = if (current == null) recovered else JsonRecovery.mergeFor(candidate.component, recovered, current)
            BackupValidation.json(candidate.component, merged.toString())
            val forensics = File(context.filesDir, "corrupt_snapshots").apply { mkdirs() }
            if (source.parentFile != forensics) source.copyTo(File(forensics, source.name + "-" + UUID.randomUUID()))
            val root = File(context.noBackupFilesDir, "restore-preview-" + UUID.randomUUID()).apply { check(mkdirs()) }
            try {
                val target = File(root, "files/" + candidate.component)
                target.parentFile!!.mkdirs()
                writeAtomic(target, merged.toString())
                val groups = if (candidate.component == "library.json") {
                    val library = merged as JSONObject
                    buildMap {
                        if (library.has("items")) put(BackupGroup.Library, 1)
                        if (library.has("read") || library.has("progress")) put(BackupGroup.History, 1)
                    }
                } else mapOf(checkNotNull(jsonFiles[candidate.component]) to 1)
                require(groups.isNotEmpty())
                File(root, MANIFEST).writeText(JSONObject().put("format", 2)
                    .put("sections", JSONArray(groups.keys.map { it.id })).toString())
                PreparedBackup(root, BackupPreview(candidate.time, groups, 1))
            } catch (e: Throwable) {
                root.deleteRecursively()
                throw e
            }
        }
    }

    /** Preview the exact extracted archive, not a second read of a mutable external URI. */
    internal suspend fun prepare(uri: Uri): PreparedBackup = withContext(Dispatchers.IO) {
        lock.withLock {
            val root = File(context.noBackupFilesDir, "restore-preview-" + UUID.randomUUID())
            check(root.mkdirs())
            try {
                var manifest: JSONObject? = null
                var manifestVersion = 0
                val seen = HashSet<String>()
                val counts = linkedMapOf<BackupGroup, Int>()
                val entries = mutableListOf<String>()
                var total = 0L
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException(uiText(R.string.ui_019))
                input.use { raw ->
                    ZipInputStream(raw.buffered()).use { zip ->
                        val buffer = ByteArray(64 * 1024)
                        var number = 0
                        while (true) {
                            ensureActive()
                            val e = zip.nextEntry ?: break
                            val name = e.name
                            if (++number > MAX_ENTRIES || !safeName(name, e.isDirectory)) throw IOException(uiText(R.string.ui_020))
                            if (!seen.add(name)) throw IOException(uiText(R.string.backup_invalid))
                            val isManifest = name == MANIFEST || name == LEGACY_MANIFEST
                            val allowed = !e.isDirectory && (isManifest || name == LIBRARY || group(name) != null)
                            val target = if (allowed) File(root, name).canonicalFile else null
                            if (target != null && !target.path.startsWith(root.canonicalPath + File.separator))
                                throw IOException(uiText(R.string.ui_020))
                            target?.parentFile?.mkdirs()
                            val limit = if (e.isDirectory) 0L else entryLimit(name)
                            var size = 0L
                            val output = target?.outputStream()
                            try {
                                while (true) {
                                    ensureActive()
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    size += n; total += n
                                    if (size > limit || total > MAX_TOTAL) throw IOException(uiText(R.string.backup_too_large))
                                    output?.write(buffer, 0, n)
                                }
                            } finally { output?.close() }
                            zip.closeEntry()
                            if (!e.isDirectory && isManifest) {
                                if (manifest != null) throw IOException(uiText(R.string.backup_invalid))
                                manifest = JSONObject(checkNotNull(target).readText())
                                manifestVersion = if (name == MANIFEST) 2 else 1
                            } else if (target != null) entries += name
                        }
                    }
                }
                val meta = manifest ?: throw IOException(uiText(R.string.ui_021))
                val version = meta.optInt("format", -1)
                if (version != manifestVersion) throw IOException(uiText(R.string.backup_invalid))
                val declared = if (version == 2) {
                    val array = meta.optJSONArray("sections") ?: throw IOException(uiText(R.string.backup_invalid))
                    (0 until array.length()).map { array.getString(it) }.toSet()
                } else BackupGroup.entries.map { it.id }.toSet()
                val invalid = linkedMapOf<BackupGroup, String>()
                fun inspect(group: BackupGroup, validate: () -> Unit) {
                    if (group.id !in declared) throw IOException(uiText(R.string.backup_invalid))
                    try { validate(); counts[group] = (counts[group] ?: 0) + 1 }
                    catch (error: kotlinx.coroutines.CancellationException) { throw error }
                    catch (error: Exception) { invalid[group] = uiText(R.string.backup_section_invalid) }
                }
                for (name in entries) {
                    ensureActive()
                    if (name == LIBRARY) {
                        val data = runCatching { JSONObject(File(root, name).readText()) }.getOrNull()
                        val groups = if (data == null) listOf(BackupGroup.Library, BackupGroup.History).filter { it.id in declared }
                            else listOfNotNull(BackupGroup.Library.takeIf { data.has("items") }, BackupGroup.History.takeIf { data.has("read") || data.has("progress") })
                        for (group in groups) inspect(group) {
                            requireNotNull(data)
                            BackupValidation.json("library.json", libraryPart(data, setOf(group)).toString())
                        }
                    } else group(name)?.let { group -> inspect(group) {
                        if (name.removePrefix("files/") in jsonFiles.keys) BackupValidation.json(name.removePrefix("files/"), File(root, name).readText())
                        if (name.startsWith("prefs/")) BackupValidation.preferences(File(root, name))
                    } }
                }
                for (group in counts.keys.toList()) {
                    try { BackupContents.validate(root, plugins, setOf(group)) }
                    catch (error: kotlinx.coroutines.CancellationException) { throw error }
                    catch (error: Exception) { invalid[group] = uiText(R.string.backup_section_invalid) }
                }
                invalid.keys.forEach { counts.remove(it) }
                if (counts.isEmpty() && invalid.isEmpty()) throw IOException(uiText(R.string.backup_empty))
                PreparedBackup(root, BackupPreview(meta.optLong("created").takeIf { it > 0 }, counts.toMap(), entries.size, invalid))
            } catch (e: Throwable) {
                root.deleteRecursively()
                throw e
            }
        }
    }

    /** Stage a confirmed restore. Actual replacement occurs before repositories are initialized
     * on the next launch, so old in-memory writers cannot overwrite restored data. */
    internal suspend fun scheduleRestore(prepared: PreparedBackup, selected: Set<BackupGroup>) = withContext(Dispatchers.IO) {
        lock.withLock {
            require(selected.isNotEmpty() && prepared.preview.counts.keys.containsAll(selected))
            check(prepared.directory.parentFile == context.noBackupFilesDir && prepared.directory.name.startsWith("restore-preview-"))
            if (pending.exists()) throw IOException(uiText(R.string.backup_pending))
            writeAtomic(File(prepared.directory, SELECTION), JSONArray(selected.map { it.id }).toString())
            if (!prepared.directory.renameTo(pending)) throw IOException(uiText(R.string.backup_invalid))
            Unit
        }
    }

    internal fun discard(prepared: PreparedBackup?): kotlinx.coroutines.Job? {
        val directory = prepared?.directory ?: return null
        if (directory.parentFile != context.noBackupFilesDir || !directory.name.startsWith("restore-preview-") || !directory.exists()) return null
        val retired = File(context.noBackupFilesDir, "restore-retired-" + UUID.randomUUID())
        if (!directory.renameTo(retired)) {
            dev.sakura.plugin.AppLog.w("backup", "Cannot retire preview directory")
            return null
        }
        return cleanupScope.launch { cleanDirectory(retired) }
    }

    internal suspend fun awaitCleanup() {
        cleanupScope.coroutineContext[kotlinx.coroutines.Job]?.children?.toList()?.forEach { it.join() }
    }

    private suspend fun cleanDirectory(directory: File) = cleanupLock.withLock {
        try {
            // Do not follow links, and tolerate already-removed entries without FileTreeWalk assertions.
            java.nio.file.Files.walkFileTree(directory.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                override fun visitFile(file: java.nio.file.Path, attributes: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                    java.nio.file.Files.deleteIfExists(file)
                    return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: java.nio.file.Path, error: IOException): java.nio.file.FileVisitResult {
                    if (error !is java.nio.file.NoSuchFileException) throw error
                    return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: java.nio.file.Path, error: IOException?): java.nio.file.FileVisitResult {
                    if (error != null && error !is java.nio.file.NoSuchFileException) throw error
                    java.nio.file.Files.deleteIfExists(dir)
                    return java.nio.file.FileVisitResult.CONTINUE
                }
            })
            Unit
        } catch (error: Exception) { dev.sakura.plugin.AppLog.w("backup", "Cannot clean retired backup data", error) }
    }

    /** Retire the entire directory atomically before deleting the rollback copies. */
    private fun retirePending() {
        val retired = File(context.noBackupFilesDir, "restore-retired-" + UUID.randomUUID())
        if (!pending.renameTo(retired)) throw IOException("Cannot retire restore transaction")
        cleanupScope.launch { cleanDirectory(retired) }
    }

    internal fun cleanOldStaging() {
        cleanupScope.launch {
            val publication = BackupPublication(context)
            publication.recoverReservations()
            for (entry in publication.pending()) {
                runCatching { publication.retry(entry.id) }
                    .onFailure { dev.sakura.plugin.AppLog.w("backup", "Backup publication awaits a writable destination") }
            }
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            context.noBackupFilesDir.listFiles().orEmpty().filter {
                it.isDirectory && (it.name.startsWith("restore-retired-") ||
                    it.name.startsWith("restore-preview-") && it.lastModified() < cutoff)
            }.forEach { cleanDirectory(it) }
        }
    }

    /**
     * Called in Application.attachBaseContext, before AndroidX Startup/Koin. Restore uses rename
     * within private storage, with a durable plan and old copies for recovery if interrupted.
     * No ZIP extraction or network on startup.
     */
    internal fun applyPending() {
        if (!pending.isDirectory) return
        val plan = File(pending, PLAN)
        try {
            if (File(pending, DONE).isFile) {
                writeResult(true)
                retirePending()
                return
            }
            if (plan.isFile || File(plan.path + ".bak").isFile) {
                rollback(readPlan(plan))
                writeResult(false)
                retirePending()
                return
            }
            val array = JSONArray(File(pending, SELECTION).readText())
            val selected = (0 until array.length()).mapNotNull { i -> BackupGroup.entries.firstOrNull { it.id == array.getString(i) } }.toSet()
            check(selected.isNotEmpty())
            val overrideFile = File(pending, "files/overrides.json")
            if (BackupGroup.Library in selected && overrideFile.isFile) {
                val value = JSONObject(overrideFile.readText())
                value.keys().forEach { key -> value.getJSONObject(key).let { record ->
                    if (!record.isNull("c")) record.put("c", PreferenceXml.portable(record.getString("c"), "covers"))
                } }
                writeAtomic(overrideFile, value.toString())
            }
            val readerFile = File(pending, "prefs/sakura_reader.xml")
            if (BackupGroup.Settings in selected && readerFile.isFile) writeAtomic(readerFile, PreferenceXml.encode(PreferenceXml.portableReader(PreferenceXml.read(readerFile))))
            val networkFile = File(pending, "prefs/sakura_network.xml")
            if (BackupGroup.Settings in selected && networkFile.isFile) {
                val current = File(prefsDir, "sakura_network.xml").takeIf { it.isFile }?.let(PreferenceXml::read).orEmpty()
                val incoming = PreferenceXml.read(networkFile).filterKeys { it in PreferenceXml.networkKeys }
                writeAtomic(networkFile, PreferenceXml.encode(current + incoming))
            }
            val paths = mutableListOf<String>()
            val lib = File(pending, LIBRARY)
            if (lib.isFile && (BackupGroup.Library in selected || BackupGroup.History in selected)) {
                val incoming = libraryPart(JSONObject(lib.readText()), selected)
                if (incoming.length() > 0) {
                    val dst = File(context.filesDir, "library.json")
                    val current = if (dst.isFile) runCatching {
                        BackupValidation.json("library.json", dst.readText()) as JSONObject
                    }.getOrElse {
                        val forensic = File(context.filesDir, "corrupt_snapshots").apply {
                            check(isDirectory || mkdirs())
                        }
                        dst.copyTo(File(forensic, "library.json-" + UUID.randomUUID()))
                        JSONObject()
                    } else JSONObject()
                    incoming.keys().forEach { key -> current.put(key, incoming.get(key)) }
                    lib.writeText(current.toString())
                    paths += LIBRARY
                }
            }
            for ((n,g) in jsonFiles) if (g in selected && File(pending, "files/$n").isFile) paths += "files/$n"
            for ((n,g) in dirs) if (g in selected && File(pending, "files/$n").isDirectory) paths += "files/$n"
            for ((n,g) in prefNames) if (g in selected && File(pending, "prefs/$n.xml").isFile) paths += "prefs/$n.xml"
            check(paths.isNotEmpty())
            val changes = paths.map { path -> RestoreEntry(path, destination(path).exists()) }
            val journal = JSONArray(changes.map { JSONObject().put("path", it.path).put("had", it.had) })
            val atomic = AtomicFile(plan)
            val out = atomic.startWrite()
            try { out.write(journal.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
            catch (e: Throwable) { atomic.failWrite(out); throw e }

            try {
                for (entry in changes) {
                    val target = destination(entry.path)
                    val source = File(pending, entry.path)
                    val old = File(pending, "rollback/" + entry.path)
                    target.parentFile?.mkdirs()
                    old.parentFile?.mkdirs()
                    if (entry.had && !target.renameTo(old)) throw IOException("Cannot preserve previous data")
                    if (!source.renameTo(target)) throw IOException("Cannot install restored data")
                }
                // A completed marker distinguishes a committed restore from an interrupted one.
                val marker = AtomicFile(File(pending, DONE))
                val stream = marker.startWrite()
                try { stream.write(1); marker.finishWrite(stream) }
                catch (e: Throwable) { marker.failWrite(stream); throw e }
            } catch (e: Throwable) {
                rollback(changes)
                writeResult(false)
                retirePending()
                return
            }
            writeResult(true)
            retirePending()
        } catch (_: Throwable) {
            // If rollback itself failed, retain the journal and old copies for another launch.
            if (!plan.isFile && !File(plan.path + ".bak").isFile) runCatching { retirePending() }
            writeResult(File(pending, DONE).isFile)
        }
    }

    private data class RestoreEntry(val path: String, val had: Boolean)
    private fun readPlan(file: File): List<RestoreEntry> {
        val a = JSONArray(String(AtomicFile(file).readFully(), Charsets.UTF_8))
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val path = o.getString("path")
            destination(path) // validate allowlist
            RestoreEntry(path, o.getBoolean("had"))
        }
    }

    private fun rollback(entries: List<RestoreEntry>) {
        if (File(pending, DONE).isFile) return
        for (entry in entries.asReversed()) {
            val target = destination(entry.path)
            val old = File(pending, "rollback/" + entry.path)
            val source = File(pending, entry.path)
            if (old.exists()) {
                if (target.exists()) moveDiscarded(target, entry.path)
                if (!old.renameTo(target)) throw IOException("Cannot restore previous data")
            } else if (!entry.had && !source.exists() && target.exists()) {
                moveDiscarded(target, entry.path)
            }
        }
    }

    private fun moveDiscarded(target: File, path: String) {
        val discarded = File(pending, "discarded/" + path)
        discarded.parentFile?.mkdirs()
        if (!target.renameTo(discarded)) throw IOException("Cannot roll back restored data")
    }

    private fun destination(path: String): File {
        if (path == LIBRARY) return File(context.filesDir, "library.json")
        if (path.startsWith("files/")) {
            val name = path.removePrefix("files/")
            require(name in jsonFiles || name in dirs)
            return File(context.filesDir, name)
        }
        require(path.startsWith("prefs/") && path.endsWith(".xml"))
        val name = path.removePrefix("prefs/")
        require(name.removeSuffix(".xml") in prefNames)
        return File(prefsDir, name)
    }

    private fun writeResult(ok: Boolean) {
        runCatching {
            val out = resultFile.startWrite()
            try { out.write(if (ok) '1'.code else '0'.code); resultFile.finishWrite(out) }
            catch (e: Throwable) { resultFile.failWrite(out); throw e }
        }
    }

    internal suspend fun consumeResult(): Boolean? = withContext(Dispatchers.IO) {
        val result = runCatching { String(resultFile.readFully(), Charsets.UTF_8) }.getOrNull()
        if (result != null) resultFile.delete()
        when (result) { "1" -> true; "0" -> false; else -> null }
    }

    private fun safeName(name: String, directory: Boolean): Boolean {
        val clean = if (directory) name.trimEnd('/') else name
        return clean.isNotBlank() && clean.length <= 2048 && '\\' !in clean && '\u0000' !in clean &&
            clean.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }

    private fun entryLimit(name: String): Long = when {
        name == MANIFEST || name == LEGACY_MANIFEST -> 64 * 1024L
        name == LIBRARY || name.removePrefix("files/") in jsonFiles.keys -> 32L * 1024 * 1024
        name.startsWith("prefs/") -> 8L * 1024 * 1024
        else -> MAX_ENTRY
    }

    private companion object {
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val cleanupLock = Mutex()
        const val MANIFEST = "sakura-backup-v2.json"
        const val LEGACY_MANIFEST = "sakura-backup.json"
        const val LIBRARY = "files/library.json"
        const val SELECTION = "restore-selection.json"
        const val PLAN = "restore-plan.json"
        const val DONE = "restore-complete"
        const val MAX_ENTRIES = 50_000
        const val MAX_ENTRY = 256L * 1024 * 1024
        const val MAX_TOTAL = 2L * 1024 * 1024 * 1024
    }
}
