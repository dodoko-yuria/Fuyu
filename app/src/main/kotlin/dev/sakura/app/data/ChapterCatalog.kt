package dev.sakura.app.data

import android.content.Context
import dev.sakura.plugin.ChapterItem
import dev.sakura.plugin.NovelDetails
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Minimal chapter identities/navigation survive page-cache eviction. No image credentials are stored. */
internal class ChapterCatalog(context: Context) {
    data class Book(val pluginId: String, val path: String, val name: String, val site: String, val chapters: List<ChapterItem>) {
        fun details() = NovelDetails(name, path, null, null, null, null, emptyList(), dev.sakura.plugin.NovelStatus.Unknown, null, chapters)
    }
    private val directory = File(context.filesDir, "chapter_catalog").apply { check(isDirectory || mkdirs()) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val io = Mutex()
    private val pending = linkedMapOf<String, Book>()
    private val _books = MutableStateFlow<Map<String, Book>>(emptyMap())
    val books = _books.asStateFlow()
    private val requests = Channel<Unit>(Channel.CONFLATED)
    init {
        scope.launch {
            directory.listFiles().orEmpty().filter { it.extension == "json" }.forEach { file ->
                io.withLock {
                    try {
                        val book = decode(JSONObject(file.readText()))
                        _books.update { map -> if (libraryKey(book.pluginId, book.path) in map) map else map + (libraryKey(book.pluginId, book.path) to book) }
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) { dev.sakura.plugin.AppLog.w("storage", "Unreadable chapter catalog", error) }
                }
            }
            for (signal in requests) {
                var retry = 1_000L
                while (true) {
                    val key = synchronized(pending) { pending.keys.firstOrNull() } ?: break
                    try { flush(key); retry = 1_000L }
                    catch (error: CancellationException) { throw error }
                    catch (error: Exception) {
                        dev.sakura.plugin.AppLog.e("storage", "Cannot save chapter catalog", error)
                        delay(retry); retry = (retry * 2).coerceAtMost(60_000L)
                    }
                }
            }
        }
    }
    fun offer(pluginId: String, path: String, novel: NovelDetails, site: String = "") {
        val key = libraryKey(pluginId, path)
        val book = Book(pluginId, path, novel.name, (dev.sakura.plugin.sourceOrigin(site) ?: _books.value[key]?.site).orEmpty(), novel.chapters)
        if (_books.value[key] == book) return
        synchronized(pending) { pending[key] = book; _books.update { it + (key to book) } }
        requests.trySend(Unit)
    }
    suspend fun get(pluginId: String, path: String): Book? {
        val key = libraryKey(pluginId, path)
        _books.value[key]?.let { return it }
        return withContext(Dispatchers.IO) { io.withLock {
            _books.value[key] ?: file(key).takeIf { it.isFile }?.let { source ->
                try {
                    decode(JSONObject(source.readText())).also { book ->
                        require(libraryKey(book.pluginId, book.path) == key)
                        _books.update { current -> if (key in current) current else current + (key to book) }
                    }.let { _books.value[key] ?: it }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    dev.sakura.plugin.AppLog.w("storage", "Unreadable chapter catalog", error)
                    null
                }
            }
        } }
    }
    suspend fun flush(key: String) = withContext(Dispatchers.IO) { io.withLock {
        val book = synchronized(pending) { pending[key] } ?: return@withLock
        writeAtomic(file(key), encode(book).toString())
        synchronized(pending) { if (pending[key] == book) pending.remove(key) }
    } }
    suspend fun forget(key: String) = withContext(Dispatchers.IO) { io.withLock {
        synchronized(pending) { pending.remove(key); _books.update { it - key } }
        val source = file(key)
        check(!source.exists() || source.delete())
    } }
    private fun file(key: String) = File(directory, promptHash(key) + ".json")
    companion object {
        fun encode(book: Book) = JSONObject().put("v", 1).put("pluginId", book.pluginId).put("path", book.path)
            .put("name", book.name).put("site", book.site).put("chapters", JSONArray().also { list ->
                book.chapters.forEach { chapter -> list.put(JSONObject().put("n", chapter.name).put("p", chapter.path)
                    .put("s", chapter.scanlator ?: JSONObject.NULL).put("t", chapter.releaseTime ?: JSONObject.NULL)
                    .put("x", chapter.chapterNumber ?: JSONObject.NULL)) }
            })
        fun decode(value: JSONObject): Book {
            require(value.getInt("v") == 1)
            val chapters = value.getJSONArray("chapters")
            return Book(value.getString("pluginId"), value.getString("path"), value.getString("name"), value.getString("site"),
                List(chapters.length()) { i -> chapters.getJSONObject(i).let { chapter ->
                    ChapterItem(chapter.getString("n"), chapter.getString("p"),
                        if (chapter.isNull("t")) null else chapter.getString("t"),
                        if (chapter.isNull("x")) null else chapter.getDouble("x").also { require(it.isFinite()) },
                        if (chapter.isNull("s")) null else chapter.getString("s"))
                } })
        }
    }
}
