package dev.sakura.plugin

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Imported files are application-owned local content, not an installed LNReader plugin. */
class LocalNovelSource(context: Context) : NovelSource {
    private val root = root(context)
    override val meta = PluginMeta(ID, "Local", null, ORIGIN, "1", null, false)
    private fun novelDir(id: String): File {
        require(id.matches(Regex("[a-f0-9-]{36}"))) { "Invalid local novel ID" }
        return File(root, id)
    }
    override suspend fun parseNovel(path: String): NovelDetails = withContext(Dispatchers.IO) {
        val dir = novelDir(path)
        val data = JSONObject(File(dir, "novel.json").readText())
        val chapters = data.getJSONArray("chapters")
        val ids = chapterIds(data)
        val cover = data.optString("cover").takeIf { it.matches(Regex("img-[0-9]+\\.[a-z0-9]+")) }?.let { File(dir, it).toURI().toString() }
        NovelDetails(data.getString("title"), path, cover, data.optString("summary").ifBlank { null }, data.optString("author").ifBlank { null }, null, emptyList(), NovelStatus.Unknown, null,
            List(chapters.length()) { i -> ChapterItem(chapters.getString(i), "$path/${ids[i]}", null, (i + 1).toDouble()) })
    }
    override suspend fun parsePage(novelPath: String, page: String): List<ChapterItem> = emptyList()
    override suspend fun parseChapter(path: String): String = withContext(Dispatchers.IO) {
        val id = path.substringBefore('/')
        val index = path.substringAfter('/', "").toIntOrNull()?.takeIf { it > 0 } ?: throw IOException("Invalid local chapter")
        val dir = novelDir(id)
        val metadata = JSONObject(File(dir, "novel.json").readText())
        if (index !in chapterIds(metadata)) throw IOException("Local chapter is no longer available")
        File(dir, "chapter-$index.html").readText()
    }
    override suspend fun resolveUrl(path: String, isNovel: Boolean): String = throw IOException("Local novel has no website")
    override fun localImage(url: String): File? {
        if (!url.startsWith(ORIGIN)) return null
        val relative = url.removePrefix(ORIGIN)
        val id = relative.substringBefore('/')
        val name = relative.substringAfter('/', "")
        if (!id.matches(Regex("[a-f0-9-]{36}")) || !name.matches(Regex("img-[0-9]+\\.[a-z0-9]+"))) return null
        return File(novelDir(id), name).takeIf { it.isFile }
    }
    companion object {
        const val ID = "sakura-local-novels"
        const val ORIGIN = "https://sakura-local.invalid/"
        /** Legacy books use positional IDs; revised books explicitly store their chapter order. */
        fun chapterIds(metadata: JSONObject): List<Int> {
            val count = metadata.getJSONArray("chapters").length()
            require(count in 1..20_000)
            val ids = metadata.optJSONArray("chapterIds")
            if (!metadata.has("chapterIds")) return List(count) { it + 1 }
            require(ids != null && ids.length() == count)
            val result = List(count) { i ->
                val value = ids.get(i)
                require(value is Int && value > 0)
                value
            }
            require(result.toSet().size == count)
            return result
        }
        fun root(context: Context) = File(context.filesDir, "local_novels")
    }
}
