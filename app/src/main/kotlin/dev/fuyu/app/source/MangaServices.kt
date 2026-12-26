package dev.fuyu.app.source

import android.content.Context
import dev.sakura.app.data.HistoryItem
import dev.sakura.app.data.HistoryRepository
import dev.sakura.app.data.LibraryItem
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.PositionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/** Sakura's library, history and position stores are shared with the manga screens. */
class MangaServices private constructor(context: Context) {
    private val app = context.applicationContext
    val parsers = FuyuParserContext(app)
    val library: LibraryRepository = GlobalContext.get().get()
    val history: HistoryRepository = GlobalContext.get().get()
    val positions: PositionRepository = GlobalContext.get().get()
    private val metadata = app.getSharedPreferences("manga_metadata", Context.MODE_PRIVATE)
    private val cache = File(app.cacheDir, "manga_images").apply { mkdirs() }
    private val cacheWrites = AtomicInteger()

    fun source(name: String): ParserMangaSource? = parsers.parsers.findSource(name)
    fun key(manga: Manga) = manga.source.name + "|" + manga.url

    suspend fun catalog(sourceName: String, query: String, offset: Int): List<Manga> = withContext(Dispatchers.IO) {
        val parser = parsers.newParserInstance(requireNotNull(source(sourceName)))
        parser.getList(offset, parser.availableSortOrders.first(), MangaListFilter(query = query.ifBlank { null }))
    }

    suspend fun details(manga: Manga): Manga = withContext(Dispatchers.IO) {
        val parser = parsers.newParserInstance(requireNotNull(source(manga.source.name)))
        parser.getDetails(manga).also { save(it) }
    }

    fun inLibrary(manga: Manga): Boolean = library.state.value.items.any {
        it.pluginId == manga.source.name && it.path == manga.url
    }

    fun toggleLibrary(manga: Manga) {
        save(manga)
        if (inLibrary(manga)) library.remove(manga.source.name, manga.url)
        else library.add(LibraryItem(manga.source.name, manga.url, manga.title, manga.coverUrl,
            emptyMap(), manga.chapters.orEmpty().size, System.currentTimeMillis()))
    }

    fun opened(manga: Manga, chapter: MangaChapter) {
        save(manga)
        val name = chapter.title ?: chapter.numberString() ?: chapter.id.toString()
        library.markOpened(manga.source.name, manga.url, chapter.id.toString(), name)
        history.record(HistoryItem(manga.source.name, manga.url, manga.title, manga.coverUrl,
            emptyMap(), manga.chapters.orEmpty().size, chapter.id.toString(), name, System.currentTimeMillis()))
    }

    fun read(manga: Manga, chapter: MangaChapter) {
        library.setRead(manga.source.name, manga.url, listOf(chapter.id.toString()), true)
    }

    @Synchronized
    fun save(manga: Manga) {
        val previous = get(manga.source.name, manga.url)
        val chapters = manga.chapters ?: previous?.chapters
        val data = JSONObject()
            .put("id", manga.id).put("title", manga.title).put("url", manga.url)
            .put("publicUrl", manga.publicUrl).put("cover", manga.coverUrl)
            .put("largeCover", manga.largeCoverUrl).put("description", manga.description)
        if (chapters != null) data.put("chapters", JSONArray().also { array ->
            chapters.forEach { c ->
                array.put(JSONObject().put("id", c.id).put("title", c.title).put("number", c.number.toDouble())
                    .put("volume", c.volume).put("url", c.url).put("scanlator", c.scanlator)
                    .put("date", c.uploadDate).put("branch", c.branch))
            }
        })
        metadata.edit().putString(key(manga), data.toString()).apply()
    }

    fun get(sourceName: String, path: String): Manga? {
        val source = source(sourceName) ?: return null
        val raw = metadata.getString(sourceName + "|" + path, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            fun JSONObject.optional(name: String) = if (isNull(name)) null else optString(name)
            val array = obj.optJSONArray("chapters")
            val chapters = array?.let {
                (0 until it.length()).map { i ->
                    val c = it.getJSONObject(i)
                    MangaChapter(c.getLong("id"), c.optional("title"), c.optDouble("number").toFloat(),
                        c.optInt("volume"), c.getString("url"), c.optional("scanlator"),
                        c.optLong("date"), c.optional("branch"), source)
                }
            }
            Manga(id = obj.getLong("id"), title = obj.getString("title"), altTitles = emptySet(),
                url = obj.getString("url"), publicUrl = obj.optString("publicUrl"), rating = -1f,
                contentRating = null, coverUrl = obj.optional("cover"), tags = emptySet(), state = null,
                authors = emptySet(), largeCoverUrl = obj.optional("largeCover"),
                description = obj.optional("description"), chapters = chapters, source = source)
        }.getOrNull()
    }

    suspend fun pageFile(page: MangaPage): File = withContext(Dispatchers.IO) {
        val source = requireNotNull(source(page.source.name))
        val parser = parsers.newParserInstance(source)
        val url = parser.getPageUrl(page)
        imageFile(source.name, url)
    }

    suspend fun imageFile(sourceName: String, url: String): File = withContext(Dispatchers.IO) {
        val source = requireNotNull(source(sourceName))
        val parser = parsers.newParserInstance(source)
        val digest = MessageDigest.getInstance("SHA-256").digest((sourceName + "|" + url).toByteArray())
            .joinToString("") { "%02x".format(it) }
        val target = File(cache, digest)
        if (target.isFile && target.length() > 0) {
            target.setLastModified(System.currentTimeMillis())
            return@withContext target
        }
        val request = Request.Builder().url(url).headers(parser.getRequestHeaders()).build()
        val client = parsers.httpClient.newBuilder().addInterceptor(parser).build()
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    var temp: File? = null
                    try {
                        response.use {
                            if (it.code == 401 || it.code == 403) {
                                throw SourceBrowserRequired(url, parser.getRequestHeaders()["User-Agent"])
                            }
                            if (!it.isSuccessful) throw IOException("HTTP " + it.code)
                            val body = it.body ?: throw IOException("Empty response")
                            if (body.contentType()?.type == "text") throw IOException("Expected an image")
                            temp = File.createTempFile("image_", ".tmp", cache)
                            temp!!.outputStream().use { out -> body.byteStream().copyTo(out) }
                            if (temp!!.length() == 0L) throw IOException("Empty image")
                            if (!temp!!.renameTo(target) && !target.isFile) throw IOException("Cannot save image")
                            if (cacheWrites.incrementAndGet() % 32 == 0) trimCache(target)
                        }
                        if (continuation.isActive) continuation.resumeWith(Result.success(target))
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                    } finally {
                        temp?.delete()
                    }
                }
            })
        }
    }

    private fun trimCache(current: File) = synchronized(cache) {
        val files = cache.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".tmp") }
            .sortedBy { it.lastModified() }
        var size = files.sumOf { it.length() }
        for (file in files) {
            if (size <= 512L * 1024 * 1024) break
            if (file != current) {
                val length = file.length()
                if (file.delete()) size -= length
            }
        }
    }

    companion object {
        @Volatile private var instance: MangaServices? = null
        fun get(context: Context): MangaServices = instance ?: synchronized(this) {
            instance ?: MangaServices(context).also { instance = it }
        }
    }
}
