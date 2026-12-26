package dev.sakura.app.data

import dev.sakura.plugin.AppLog
import kotlinx.coroutines.channels.Channel

import android.content.Context
import dev.sakura.plugin.ChapterItem
import dev.sakura.plugin.NovelDetails
import dev.sakura.plugin.NovelStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Страница романа из кэша: данные, заголовки для картинок и время, когда её скачали с сайта. */
data class CachedNovel(val novel: NovelDetails, val imageHeaders: Map<String, String>, val fetchedAt: Long)

internal data class NovelFirstPage(val novel: NovelDetails, val imageHeaders: Map<String, String>)

/**
 * Двухуровневый кэш страниц романов: память (LRU) + диск (filesDir/novel_cache, по файлу на роман).
 * Переживает перезапуск приложения. Запись на диск идёт в фоне, по временному файлу + rename.
 * Решение «пора ли обновлять» принимает вызывающий по [CachedNovel.fetchedAt].
 */
class NovelCache(private val context: Context) {
    internal val catalog = ChapterCatalog(context)
    private val identities = ChapterIdentityStore(context)
    internal suspend fun identify(pluginId: String, path: String, novel: NovelDetails, previous: NovelDetails? = null): NovelDetails =
        identities.identify(pluginId, path, novel, previous ?: catalog.get(pluginId, path)?.let { it.details() })

    private val dir = File(context.filesDir, "novel_cache").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ioLock = Mutex()
    private val mem = object : LinkedHashMap<String, CachedNovel>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedNovel>?): Boolean = size > MEM_MAX
    }

    private val pending = LinkedHashMap<String, CachedNovel>()
    // One in-memory handoff from link resolution to the novel screen. Never persist an incomplete chapter list.
    private var stagedFirstPage: Pair<String, NovelFirstPage>? = null
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val refreshLocks = Array(32) { Mutex() }
    internal suspend fun <T> withRefresh(pluginId: String, path: String, action: suspend () -> T): T {
        val lock = refreshLocks[Math.floorMod(key(pluginId, path).hashCode(), refreshLocks.size)]
        return lock.withLock { action() }
    }

    private data class DiskEntry(val modified: Long, val bytes: Long)

    // All disk index access is serialized by ioLock.
    private val diskFiles by lazy {
        dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .associate { it.name to DiskEntry(it.lastModified(), it.length()) }.toMutableMap()
    }

    init {
        scope.launch {
            ioLock.withLock { preserveKnownCatalogs(); trim() }
            for (signal in requests) {
                var interval = 1_000L
                while (true) {
                    val wrote = ioLock.withLock {
                        val next = synchronized(mem) {
                            pending.entries.firstOrNull()?.let { (k, v) -> (k to v).also { pending.remove(k) } }
                        } ?: return@withLock null
                        try {
                            val target = fileFor(next.first)
                            writeFile(target, next.second)
                            diskFiles[target.name] = DiskEntry(target.lastModified(), target.length())
                            trim()
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            synchronized(mem) { pending.putIfAbsent(next.first, next.second) }
                            AppLog.e("cache", "Cannot save cached page", e)
                            false
                        }
                    } ?: break
                    if (wrote) {
                        interval = 1_000L
                        kotlinx.coroutines.yield()
                    } else {
                        delay(interval)
                        interval = (interval * 2).coerceAtMost(60_000L)
                    }
                }
            }
        }
    }

    /** Память, затем диск. Возвращает null, если романа в кэше нет или файл повреждён. */
    suspend fun get(pluginId: String, path: String): CachedNovel? {
        val key = key(pluginId, path)
        synchronized(mem) { pending[key] ?: mem[key] }?.let { return it }
        return withContext(Dispatchers.IO) {
            ioLock.withLock {
                synchronized(mem) { pending[key] ?: mem[key] }?.let { return@withLock it }
                val fromDisk = readFile(fileFor(key))?.let { saved ->
                    val novel = identify(pluginId, path, saved.novel, saved.novel)
                    catalog.offer(pluginId, path, novel)
                    if (novel == saved.novel) saved else saved.copy(novel = novel).also { upgraded ->
                        synchronized(mem) { pending.putIfAbsent(key, upgraded) }
                        requests.trySend(Unit)
                    }
                }
                synchronized(mem) { pending[key] ?: mem[key] ?: fromDisk?.also { mem[key] = it } }
            }
        }
    }

    /** В память сразу, на диск — в фоне. Время скачивания = сейчас. */
    fun put(pluginId: String, path: String, novel: NovelDetails, imageHeaders: Map<String, String>) {
        store(pluginId, path, novel, imageHeaders, revision = false)
    }

    /** Only the importer can refresh the catalog before releasing its exclusive update guard. */
    internal fun putLocalRevision(path: String, novel: NovelDetails) {
        store(dev.sakura.plugin.LocalNovelSource.ID, path, novel, emptyMap(), revision = true)
    }

    private fun store(pluginId: String, path: String, novel: NovelDetails, imageHeaders: Map<String, String>, revision: Boolean) {
        val key = key(pluginId, path)
        if ((LocalBookDeletion.blocked(key) && !(revision && LocalBookDeletion.canPublishRevision(key))) || (pluginId == dev.sakura.plugin.LocalNovelSource.ID &&
            !File(dev.sakura.plugin.LocalNovelSource.root(context), path).isDirectory)) return
        catalog.offer(pluginId, path, novel)
        val entry = CachedNovel(novel, imageHeaders, System.currentTimeMillis())
        synchronized(mem) {
            if (stagedFirstPage?.first == key) stagedFirstPage = null
            mem[key] = entry
            pending[key] = entry
        }
        requests.trySend(Unit)
    }

    internal fun stageFirstPage(pluginId: String, path: String, novel: NovelDetails, imageHeaders: Map<String, String>) {
        synchronized(mem) {
            stagedFirstPage = key(pluginId, path) to NovelFirstPage(novel, imageHeaders)
        }
    }

    internal fun takeFirstPage(pluginId: String, path: String): NovelFirstPage? = synchronized(mem) {
        val staged = stagedFirstPage?.takeIf { it.first == key(pluginId, path) } ?: return@synchronized null
        stagedFirstPage = null
        staged.second
    }

    internal suspend fun forgetNovel(pluginId: String, path: String): Unit = withContext(Dispatchers.IO) {
        ioLock.withLock {
            val key = key(pluginId, path)
            synchronized(mem) {
                mem.remove(key)
                pending.remove(key)
                if (stagedFirstPage?.first == key) stagedFirstPage = null
            }
            val file = fileFor(key)
            if (file.exists() && !file.delete()) throw IOException("Cannot delete cached novel")
            diskFiles.remove(file.name)
            catalog.forget(key)
        }
    }

    suspend fun clearPages() = withContext(Dispatchers.IO) {
        ioLock.withLock {
            preserveKnownCatalogs()
            synchronized(mem) {
                mem.clear()
                pending.clear()
                stagedFirstPage = null
            }
            dir.listFiles()?.filter { it.isFile && (it.extension == "json" || it.extension == "tmp") }?.forEach {
                if (!it.delete() && it.exists()) throw IOException("Cannot clear cached page")
                diskFiles.remove(it.name)
            }
        }
    }

    private suspend fun preserveKnownCatalogs() {
        val known = synchronized(mem) { (mem.keys + pending.keys).toMutableSet() }
        fun collect(name: String, array: Boolean = false) {
            try {
                val file = File(context.filesDir, name)
                if (!file.isFile) return
                val text = android.util.AtomicFile(file).readFully().toString(Charsets.UTF_8)
                if (name == "download_paths_v2.json") known.addAll(JSONObject(text).keys().asSequence().toList())
                else {
                    val entries = if (array) JSONArray(text) else JSONObject(text).optJSONArray("items") ?: JSONArray()
                    for (i in 0 until entries.length()) entries.getJSONObject(i).let {
                        known.add(libraryKey(it.getString(if (array) "pid" else "pluginId"), it.getString("path")))
                    }
                }
            } catch (error: Exception) { AppLog.w("storage", "Cannot read catalog upgrade references", error) }
        }
        collect("library.json"); collect("history.json", true); collect("download_paths_v2.json")
        for (key in known) {
            val cached = synchronized(mem) { pending[key] ?: mem[key] } ?: readFile(fileFor(key)) ?: continue
            val (pluginId, path) = key.split('|', limit = 2)
            catalog.offer(pluginId, path, cached.novel)
            catalog.flush(key)
        }
    }

    private fun key(pluginId: String, path: String) = "$pluginId|$path"

    private fun fileFor(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, hash.take(40) + ".json")
    }

    private fun readFile(f: File): CachedNovel? {
        if (!f.exists()) return null
        return try {
            val o = JSONObject(f.readText())
            if (o.optInt("v") != VERSION) {
                if (f.delete() || !f.exists()) diskFiles.remove(f.name)
                null
            } else {
                val h = o.optJSONObject("h")
                CachedNovel(
                    novel = novelFromJson(o.getJSONObject("novel")),
                    imageHeaders = h?.keys()?.asSequence()?.associateWith { k -> h.optString(k) }.orEmpty(),
                    fetchedAt = o.getLong("t"),
                )
            }
        } catch (e: Exception) {
            if (f.delete() || !f.exists()) diskFiles.remove(f.name)
            null
        }
    }

    private fun writeFile(target: File, e: CachedNovel) {
        val json = JSONObject()
            .put("v", VERSION).put("t", e.fetchedAt)
            .put("h", JSONObject().also { h -> e.imageHeaders.forEach { (k, v) -> h.put(k, v) } })
            .put("novel", novelToJson(e.novel))
        writeAtomic(target, json.toString(), durable = false)
    }

    /** Не даём кэшу расти бесконечно: лишние самые старые файлы удаляем. */
    private fun trim() {
        var bytes = diskFiles.values.sumOf { it.bytes }
        if (diskFiles.size <= DISK_MAX && bytes <= DISK_MAX_BYTES) return
        for ((name, entry) in diskFiles.entries.sortedBy { it.value.modified }) {
            if (diskFiles.size <= DISK_MAX && bytes <= DISK_MAX_BYTES) break
            val file = File(dir, name)
            if (file.delete() || !file.exists()) {
                diskFiles.remove(name)
                bytes -= entry.bytes
            }
        }
    }

    private fun novelToJson(n: NovelDetails): JSONObject = JSONObject().apply {
        put("name", n.name)
        put("path", n.path)
        n.cover?.let { put("cover", it) }
        n.summary?.let { put("summary", it) }
        n.author?.let { put("author", it) }
        n.artist?.let { put("artist", it) }
        put("genres", JSONArray(n.genres))
        put("status", n.status.name)
        n.rating?.let { put("rating", it) }
        put("totalPages", n.totalPages)
        put("chapters", JSONArray().also { a ->
            n.chapters.forEach { c ->
                a.put(JSONObject().apply {
                    put("n", c.name)
                    put("p", c.path)
                    c.releaseTime?.let { put("t", it) }
                    c.chapterNumber?.let { put("x", it) }
                    c.scanlator?.let { put("s", it) }
                })
            }
        })
    }

    private fun novelFromJson(o: JSONObject): NovelDetails {
        val g = o.optJSONArray("genres")
        val ch = o.optJSONArray("chapters")
        return NovelDetails(
            name = o.optString("name"),
            path = o.optString("path"),
            cover = o.optStr("cover"),
            summary = o.optStr("summary"),
            author = o.optStr("author"),
            artist = o.optStr("artist"),
            genres = if (g == null) emptyList() else List(g.length()) { g.getString(it) },
            status = NovelStatus.parse(o.optString("status")),
            rating = if (o.has("rating")) o.optDouble("rating") else null,
            chapters = if (ch == null) emptyList() else List(ch.length()) { i ->
                val c = ch.getJSONObject(i)
                ChapterItem(c.optString("n"), c.getString("p"), c.optStr("t"), if (c.has("x")) c.optDouble("x") else null, c.optStr("s"))
            },
            totalPages = o.optInt("totalPages", 1),
        )
    }

    private fun JSONObject.optStr(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

    private companion object {
        const val VERSION = 1
        const val MEM_MAX = 64
        const val DISK_MAX = 300
        const val DISK_MAX_BYTES = 128L * 1024 * 1024
    }
}
