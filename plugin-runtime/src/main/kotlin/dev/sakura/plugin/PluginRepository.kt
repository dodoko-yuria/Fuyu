package dev.sakura.plugin

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class PluginSearchPage(val items: List<NovelItem>, val headers: Map<String, String>, val temporary: Boolean)

/** Publishes validated plugin generations and leases the engines used to run them. */
class PluginRepository(
    context: Context,
    private val http: HttpBridge,
    private val storage: PluginStorage,
    private val assets: JsAssets,
) {
    private val localSource = LocalNovelSource(context.applicationContext)
    private val dir = File(context.filesDir, "plugins").apply { mkdirs() }
    private val lock = Mutex()
    private val searchPermits = Semaphore(3)
    private class Runtime(val plugin: JsPlugin, var users: Int = 0, var retired: Boolean = false, var ephemeral: Boolean = false)
    private val initialization = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val generations = hashMapOf<String, Long>()
    private var epoch = 0L
    private fun invalidate(id: String) { generations[id] = (generations[id] ?: 0L) + 1 }
    private val loaded = LinkedHashMap<String, Runtime>(8, 0.75f, true)

    suspend fun novelSource(id: String): NovelSource = if (id == LocalNovelSource.ID) localSource else load(id)

    suspend fun fetchIndex(indexUrl: String): List<PluginIndexEntry> {
        val origin = http.diagnosticUrl(indexUrl)
        AppLog.i("repo", "Fetching index at $origin")
        return PluginIndexEntry.parseList(http.getString(indexUrl, 10 * 1024 * 1024))
            .also { AppLog.i("repo", "Index at $origin has ${it.size} sources") }
    }

    suspend fun install(entry: PluginIndexEntry) {
        val code = http.getString(entry.url, 5 * 1024 * 1024)
        validateCode(code, entry)
        publish(entry, code)
        AppLog.i("repo", "Installed ${entry.id} v${entry.version}")
    }

    suspend fun installLocal(code: String): PluginIndexEntry {
        val meta = validateCode(code)
        val entry = PluginIndexEntry(
            id = meta.id, name = meta.name, site = meta.site, lang = "Локальные",
            version = meta.version, url = "local:" + meta.id, iconUrl = null,
        )
        publish(entry, code)
        AppLog.i("repo", "Imported from file: ${entry.id} v${entry.version}")
        return entry
    }

    suspend fun validateCode(code: String, expected: PluginIndexEntry? = null): PluginMeta {
        require(code.isNotBlank() && !code.trimStart().startsWith("<")) { "Empty or non-JavaScript plugin response" }
        return JsPlugin.create("install-check", code, http, storage, assets, validate = true).use { it.meta }
            .also { meta ->
                require(meta.id != LocalNovelSource.ID && siteOrigin(meta.site) != null) { "Invalid source metadata" }
                if (expected != null) require(meta.id == expected.id && siteOrigin(meta.site) == siteOrigin(expected.site) &&
                    (expected.version.isBlank() || meta.version == expected.version)) { "Source metadata does not match the repository" }
            }
    }

    private suspend fun publish(entry: PluginIndexEntry, code: String) = lock.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            val current = entryFile(entry.id)?.let(::readEntry)
            if (current != null) {
                require(current.id == entry.id && current.url == entry.url && current.site == entry.site) {
                    "Source origin mismatch"
                }
            }
            val sourceDir = sourceDir(entry.id).apply { mkdirs() }
            val script = File(sourceDir, UUID.randomUUID().toString() + ".js")
            try {
                writeAtomic(script, code)
                val manifest = JSONObject(entry.toJson()).put("script", script.name)
                writeAtomic(File(sourceDir, MANIFEST), manifest.toString())
            } catch (e: Throwable) {
                script.delete()
                throw e
            }
            invalidate(entry.id)
            retire(loaded.remove(entry.id))
            sourceDir.listFiles { file -> file.extension == "js" && file != script }.orEmpty().forEach { it.delete() }
            deleteLegacy(entry.id)
        }
    }

    suspend fun uninstall(id: String) = lock.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            AppLog.i("repo", "Removing source $id")
            deleteLegacy(id)
            val folder = sourceDir(id)
            val manifest = File(folder, MANIFEST)
            if (manifest.exists() && !manifest.delete()) throw IOException("Cannot remove source")
            if (folder.exists()) folder.deleteRecursively()
            storage.clearWebSession(id)
            invalidate(id)
            retire(loaded.remove(id))
        }
    }

    suspend fun installed(): List<PluginIndexEntry> = withContext(Dispatchers.IO) {
        val files = dir.listFiles().orEmpty()
        val current = files.asSequence().filter(File::isDirectory).map { File(it, MANIFEST) }
        val legacy = files.asSequence().filter { it.isFile && it.extension == "json" }
        (current + legacy).mapNotNull { runCatching { readEntry(it) }.getOrNull() }
            .distinctBy { it.id }.sortedBy { it.name.lowercase() }.toList()
    }

    suspend fun installedEntry(id: String): PluginIndexEntry? = withContext(Dispatchers.IO) {
        entryFile(id)?.let { runCatching { readEntry(it) }.getOrNull() }?.takeIf { it.id == id }
    }

    private fun readEntry(file: File): PluginIndexEntry = PluginIndexEntry.fromJson(JSONObject(file.readText()))
    private fun sourceDir(id: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir, hash)
    }
    private fun legacyName(id: String) = id.replace(LEGACY_UNSAFE, "_")
    private fun legacyEntry(id: String): File? = File(dir, legacyName(id) + ".json").takeIf { file ->
        file.isFile && runCatching { readEntry(file).id == id }.getOrDefault(false)
    }
    private fun entryFile(id: String): File? =
        File(sourceDir(id), MANIFEST).takeIf(File::isFile) ?: legacyEntry(id)

    private fun deleteLegacy(id: String) {
        val entry = legacyEntry(id) ?: return
        if (entry.delete()) File(dir, legacyName(id) + ".js").delete()
    }
    private fun script(file: File, entry: JSONObject): File {
        if (file.name != MANIFEST || file.parentFile == dir) return File(dir, file.nameWithoutExtension + ".js")
        val name = entry.getString("script")
        require(SCRIPT_NAME.matches(name)) { "Invalid source script file" }
        return File(file.parentFile, name)
    }

    /** The handle never retains a disposed engine. Each operation leases the current generation. */
    inner class CatalogSource internal constructor(private val id: String, initialMeta: PluginMeta) : NovelSource {
        @Volatile override var meta = initialMeta
            private set
        fun defaultFilters(): JSONObject = JSONObject(meta.filters?.toString() ?: "{}")
        suspend fun popularNovels(page: Int, filters: JSONObject): List<NovelItem> =
            invoke { it.popularNovels(page, filters) }
        suspend fun searchNovels(query: String, page: Int): List<NovelItem> =
            invoke { it.searchNovels(query, page) }
        override suspend fun parseNovel(path: String): NovelDetails = invoke { it.parseNovel(path) }
        override suspend fun parsePage(novelPath: String, page: String): List<ChapterItem> =
            invoke { it.parsePage(novelPath, page) }
        override suspend fun parseChapter(path: String): String = invoke { it.parseChapter(path) }
        override suspend fun resolveUrl(path: String, isNovel: Boolean): String = invoke { it.resolveUrl(path, isNovel) }
        private suspend fun <T> invoke(action: suspend (JsPlugin) -> T): T = withRuntime(id) { plugin, _ ->
            try { action(plugin) } finally { meta = plugin.meta }
        }
    }

    suspend fun load(id: String): CatalogSource = withRuntime(id) { plugin, _ -> CatalogSource(id, plugin.meta) }

    private suspend fun acquire(id: String, temporary: Boolean): Runtime = initialization.getOrPut(id) { Mutex() }.withLock {
        while (true) {
            val cached = lock.withLock {
                loaded[id]?.also {
                    it.users++
                    if (!temporary && loaded.values.count { r -> !r.ephemeral } < MAX_CACHED) it.ephemeral = false
                }
            }
            if (cached != null) return@withLock cached
            val descriptor = lock.withLock {
                withContext(Dispatchers.IO) {
                    val file = entryFile(id) ?: throw IOException("Source is unavailable")
                    val entry = JSONObject(file.readText())
                    require(entry.getString("id") == id) { "Source ID mismatch" }
                    Triple(script(file, entry).readText(), entry.optString("site"), epoch to (generations[id] ?: 0L))
                }
            }
            // Only this source waits for initialization; independent sources can lease/create theirs.
            val plugin = JsPlugin.create(id, descriptor.first, http, storage, assets, webSessionSite = descriptor.second)
            var published = false
            try {
                val runtime = lock.withLock {
                    if (descriptor.third != (epoch to (generations[id] ?: 0L))) null
                    else {
                        if (!temporary && loaded.values.count { !it.ephemeral } >= MAX_CACHED) {
                            loaded.entries.firstOrNull { it.value.users == 0 }?.key?.let { retire(loaded.remove(it)) }
                        }
                        Runtime(plugin, users = 1, ephemeral = temporary || loaded.size >= MAX_CACHED).also {
                            loaded[id] = it
                            published = true
                        }
                    }
                }
                if (runtime != null) return@withLock runtime
            } finally {
                if (!published) withContext(NonCancellable) { plugin.shutdown() }
            }
        }
        @Suppress("UNREACHABLE_CODE") error("Unavailable source")
    }

    private suspend fun <T> withRuntime(
        id: String, temporary: Boolean = false, action: suspend (JsPlugin, Boolean) -> T,
    ): T {
        val runtime = acquire(id, temporary)
        try {
            runtime.plugin.refreshMetadata()
            return action(runtime.plugin, runtime.ephemeral)
        } finally {
            withContext(NonCancellable) {
                val dispose = lock.withLock {
                    runtime.users--
                    if (runtime.users == 0 && runtime.ephemeral && loaded[id] === runtime) {
                        loaded.remove(id)
                        runtime.retired = true
                    }
                    runtime.retired && runtime.users == 0
                }
                if (dispose) runtime.plugin.shutdown()
            }
        }
    }

    private suspend fun retire(runtime: Runtime?) {
        if (runtime == null) return
        runtime.retired = true
        if (runtime.users == 0) runtime.plugin.shutdown()
    }

    suspend fun searchPage(id: String, query: String, page: Int, replayPreview: Boolean = false): PluginSearchPage =
        searchPermits.withPermit {
            withRuntime(id, temporary = page == 1) { plugin, temporary ->
                if (page > 1 && (replayPreview || temporary)) plugin.searchNovels(query, 1)
                val items = plugin.searchNovels(query, page)
                PluginSearchPage(items, plugin.meta.imageHeaders, temporary)
            }
        }

    /** Recommendation operations lease the normal cached runtime, sharing the existing search limit. */
    suspend fun relatedNovels(id: String, path: String): List<NovelItem>? = searchPermits.withPermit {
        withRuntime(id) { plugin, _ -> plugin.relatedNovels(path) }
    }

    suspend fun recommendationSearch(id: String, query: String): List<NovelItem> = searchPermits.withPermit {
        withRuntime(id) { plugin, _ -> plugin.searchNovels(query, 1) }
    }

    suspend fun recommendationPopular(id: String): List<NovelItem> = searchPermits.withPermit {
        withRuntime(id) { plugin, _ -> plugin.popularNovels(1) }
    }

    suspend fun saveWebSession(id: String, site: String, raw: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            val file = entryFile(id) ?: throw IOException("Source is unavailable")
            val entry = readEntry(file)
            require(entry.id == id && sourceOrigin(entry.site) != null && sourceOrigin(entry.site) == sourceOrigin(site))
            storage.saveWebSession(id, entry.site, raw)
        }
    }

    suspend fun clearWebSessions() = lock.withLock {
        withContext(Dispatchers.IO) { storage.clearWebSessions() }
    }

    suspend fun pluginsWithSettings(): Set<String> = withContext(Dispatchers.IO) {
        installed().filter { entry ->
            runCatching {
                val file = checkNotNull(entryFile(entry.id))
                script(file, JSONObject(file.readText())).readText().contains("pluginSettings")
            }.getOrDefault(false)
        }.map { it.id }.toSet()
    }

    suspend fun settings(id: String): List<PluginSetting> = withRuntime(id) { plugin, _ -> plugin.meta.settings }

    fun settingValue(id: String, key: String): Any? =
        storage.get(id, key)?.let { runCatching { JSONObject(it).opt("v") }.getOrNull() }
            ?.takeIf { it != JSONObject.NULL }

    suspend fun saveSettings(id: String, values: Map<String, Any?>) = lock.withLock {
        values.forEach { (key, value) ->
            storage.set(id, key, if (value == null || value == "") null else JSONObject().put("v", value).toString())
        }
        AppLog.i("repo", "Source settings saved for $id")
        invalidate(id)
        retire(loaded.remove(id))
    }

    suspend fun close() = lock.withLock {
        epoch++
        for (runtime in loaded.values) retire(runtime)
        loaded.clear()
    }

    private fun siteOrigin(url: String): String? =
        url.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.let {
            it.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }

    private fun writeAtomic(target: File, text: String) {
        val file = AtomicFile(target)
        val output = file.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (e: Throwable) {
            file.failWrite(output)
            throw e
        }
    }

    private companion object {
        const val MANIFEST = "source.json"
        const val MAX_CACHED = 8
        val LEGACY_UNSAFE = Regex("[^A-Za-z0-9._-]")
        val SCRIPT_NAME = Regex("[0-9a-f-]{36}\\.js")
    }
}
