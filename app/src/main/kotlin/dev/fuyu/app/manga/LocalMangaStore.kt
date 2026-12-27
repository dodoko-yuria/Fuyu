// SPDX-License-Identifier: GPL-3.0-only
// Local archive support follows Kotatsu-Redo's local and CbzFetcher behaviour.
package dev.fuyu.app.manga

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipFile

internal object LocalMangaSource : MangaSource { override val name = "LOCAL_CBZ" }

internal fun naturalPageOrder(a: String, b: String): Int {
    val aa = Regex("[0-9]+|[^0-9]+").findAll(a.lowercase()).map { it.value }.toList()
    val bb = Regex("[0-9]+|[^0-9]+").findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(aa.size, bb.size)) {
        val x = aa[i]; val y = bb[i]
        val result = if (x.first().isDigit() && y.first().isDigit()) {
            val xx = x.trimStart('0').ifEmpty { "0" }; val yy = y.trimStart('0').ifEmpty { "0" }
            if (xx.length != yy.length) xx.length.compareTo(yy.length) else xx.compareTo(yy)
        } else x.compareTo(y)
        if (result != 0) return result
    }
    return if (aa.size != bb.size) aa.size.compareTo(bb.size) else a.compareTo(b)
}

internal class LocalMangaStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "local_manga")
    private val cache = File(app.cacheDir, "local_manga_pages")
    private val extensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif")
    private fun folder(id: Long) = File(root, id.toString())
    private fun index(id: Long): JSONObject = JSONObject(File(folder(id), "index.json").readText())

    private fun chapter(id: Long, title: String) = MangaChapter(id, title, 1f, 0,
        "local://$id/chapter", null, 0, null, LocalMangaSource)

    fun restore(entry: ShelfEntry): Manga? = runCatching {
        val data = index(entry.id)
        val cover = File(folder(entry.id), "cover.img")
        entry.toManga(LocalMangaSource).copy(coverUrl = cover.absolutePath, largeCoverUrl = cover.absolutePath,
            chapters = listOf(chapter(entry.id, data.getString("title"))))
    }.getOrNull()

    fun pages(chapter: MangaChapter): List<MangaPage> {
        val pages = index(chapter.id).getJSONArray("pages")
        return (0 until pages.length()).map { i ->
            MangaPage(i.toLong(), "local://${chapter.id}/$i", null, LocalMangaSource)
        }
    }

    private fun extract(archive: File, entryName: String, target: File) {
        ZipFile(archive).use { zip ->
            val entry = zip.getEntry(entryName) ?: throw IOException("Missing archive page")
            require(!entry.isDirectory && entry.size in 1..MAX_PAGE)
            val crc = CRC32()
            zip.getInputStream(entry).use { input ->
                target.outputStream().use { out ->
                    val checked = java.util.zip.CheckedInputStream(input, crc)
                    copyLimited(checked, out, MAX_PAGE) { true }
                }
            }
            require(entry.crc == -1L || entry.crc == crc.value)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        require(bounds.outWidth in 1..100_000 && bounds.outHeight in 1..100_000) { "Invalid image" }
    }

    @Synchronized fun page(chapterId: Long, pageIndex: Int): File? {
        val data = runCatching { index(chapterId).getJSONArray("pages") }.getOrNull() ?: return null
        if (pageIndex !in 0 until data.length()) return null
        check(cache.exists() || cache.mkdirs())
        val target = File(cache, "$chapterId-$pageIndex.img")
        if (target.isFile && target.length() > 0) return target
        val temp = File.createTempFile("page-", ".part", cache)
        try {
            extract(File(folder(chapterId), "archive.cbz"), data.getString(pageIndex), temp)
            check(temp.renameTo(target))
            return target
        } finally { temp.delete() }
    }

    suspend fun import(uri: Uri): Manga = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val title = app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringBeforeLast('.')?.take(200).orEmpty()
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open archive")
        input.use { importStream(it, title) }
    }

    internal suspend fun importStream(input: java.io.InputStream, displayName: String): Manga = withContext(Dispatchers.IO) {
        check(root.exists() || root.mkdirs())
        val staging = File(root, ".import-${UUID.randomUUID()}")
        check(staging.mkdir())
        try {
            val archive = File(staging, "archive.cbz")
            val digest = MessageDigest.getInstance("SHA-256")
            val job = currentCoroutineContext()[kotlinx.coroutines.Job]
            input.use { raw -> java.security.DigestInputStream(raw, digest).use { source ->
                archive.outputStream().use { copyLimited(source, it, MAX_ARCHIVE) { job?.isActive != false } }
            } }
            currentCoroutineContext().ensureActive()
            val hash = digest.digest()
            val id = java.nio.ByteBuffer.wrap(hash).long and Long.MAX_VALUE
            require(id != 0L)
            val dest = folder(id)
            if (dest.exists()) {
                require(File(dest, "archive.cbz").length() == archive.length()) { "Archive ID collision" }
            } else {
                val names = ZipFile(archive).use { zip ->
                    val entries = zip.entries().asSequence().take(20001).toList()
                    require(entries.size <= 20000)
                    var total = 0L
                    entries.filter { e ->
                        val name = e.name
                        require(!name.startsWith("/") && !name.contains('\\') && name.split('/').none { it == ".." })
                        if (e.isDirectory || name.startsWith("__MACOSX/") || name.substringAfterLast('/').startsWith(".")) false
                        else if (name.substringAfterLast('.', "").lowercase() in extensions) {
                            require(e.size in 1..MAX_PAGE && e.compressedSize > 0 && e.size / e.compressedSize <= 200)
                            total += e.size; require(total <= MAX_EXPANDED); true
                        } else false
                    }.map { it.name }.sortedWith(::naturalPageOrder)
                }
                require(names.size in 1..5000) { "Archive has no supported pages or too many pages" }
                extract(archive, names.first(), File(staging, "cover.img"))
                val title = displayName.take(200).takeIf { it.isNotBlank() } ?: "CBZ $id"
                File(staging, "index.json").writeText(JSONObject().put("title", title).put("pages", JSONArray(names)).toString())
                check(staging.renameTo(dest))
            }
            val title = index(id).getString("title")
            val entry = ShelfEntry(LocalMangaSource.name, id, "local://$id", "", title,
                File(dest, "cover.img").absolutePath, File(dest, "cover.img").absolutePath, emptySet(), true, 0)
            requireNotNull(restore(entry))
        } finally { staging.deleteRecursively() }
    }

    companion object {
        private const val MAX_ARCHIVE = 512L * 1024 * 1024
        private const val MAX_EXPANDED = 1024L * 1024 * 1024
        private const val MAX_PAGE = 100L * 1024 * 1024
    }
}
