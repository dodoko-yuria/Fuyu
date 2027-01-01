// SPDX-License-Identifier: GPL-3.0-only
// Scheduling follows Kotatsu-Redo DownloadSlots/PageLoader: visible pages take priority over read-ahead.
package dev.fuyu.app.manga

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class CachedMangaPage(val file: File, val width: Int, val height: Int) {
    val aspectRatio: Float get() = width.toFloat() / height.coerceAtLeast(1)
}

/** A file cache instead of keeping decoded chapter bitmaps in the heap. */
internal class MangaPageCache(context: Context, private val host: MangaParserContext, private val downloads: MangaDownloads,
    private val local: LocalMangaStore) {
    private val directory = File(context.cacheDir, "fuyu_manga_pages")
    // Stable striped locks bound memory usage and serialize visible/prefetch access to the same file.
    private val locks = Array(32) { Mutex() }
    private val pruneLock = Any()

    suspend fun load(
        chapter: MangaChapter,
        page: MangaPage,
        slots: DownloadSlots,
        slotId: Long = page.id,
    ): CachedMangaPage =
        withContext(Dispatchers.IO) {
            if (chapter.source == LocalMangaSource) {
                val file = local.page(chapter.id, page.id.toInt()) ?: throw IOException("Local page unavailable")
                return@withContext readInfo(file) ?: throw IOException("Invalid local page")
            }
            downloads.pageFile(chapter, page)?.let { readInfo(it) }?.let { return@withContext it }
            val name = mangaKey(chapter.source.name, chapter.id, page.id, page.url)
            val lock = locks[(name.hashCode() and Int.MAX_VALUE) % locks.size]
            lock.withLock {
                val destination = File(directory, "$name.img")
                readInfo(destination)?.let {
                    destination.setLastModified(System.currentTimeMillis())
                    return@withLock it
                }
                destination.delete()
                slots.withSlot(slotId) {
                    if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
                        throw IOException("Could not create manga cache")
                    }
                    if (!host.sourceAllowed(page.source)) throw SourceDisabled(page.source.name)
                    val url = host.parser(page.source).getPageUrl(page)
                    val temporary = File.createTempFile("page-", ".part", directory)
                    try {
                        if (url.startsWith("data:image/")) {
                            val data = url.substringAfter(',', "")
                            require(url.substringBefore(',').endsWith(";base64") && data.isNotBlank())
                            if (data.length.toLong() > MAX_PAGE_BYTES * 4 / 3 + 16) throw IOException("Image too large")
                            val bytes = Base64.decode(data, Base64.DEFAULT)
                            if (bytes.size.toLong() > MAX_PAGE_BYTES) throw IOException("Image too large")
                            temporary.writeBytes(bytes)
                        } else {
                            val request = Request.Builder()
                                .url(url)
                                .header("Accept", "image/webp,image/png;q=0.9,image/jpeg,*/*;q=0.8")
                                .tag(MangaSource::class.java, page.source)
                                .build()
                            download(request, temporary)
                        }
                        val info = readInfo(temporary) ?: throw IOException("Received an unsupported or invalid image")
                        if (!temporary.renameTo(destination)) throw IOException("Could not save manga page")
                        destination.setLastModified(System.currentTimeMillis())
                        trim(destination)
                        info.copy(file = destination)
                    } finally {
                        temporary.delete()
                    }
                }
            }
        }

    /** Fetch a fresh page through the source session without altering any saved page. */
    suspend fun probe(page: MangaPage) = withContext(Dispatchers.IO) {
        val url = host.parser(page.source).getPageUrl(page)
        if (url.startsWith("data:image/")) {
            val encoded = url.substringAfter(',', "")
            require(encoded.isNotEmpty() && encoded.length.toLong() <= MAX_PAGE_BYTES * 4 / 3 + 16)
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
        } else {
            check(directory.exists() || directory.mkdirs())
            val temporary = File.createTempFile("probe-", ".part", directory)
            try {
                val request = Request.Builder().url(url).header("Accept", "image/*,*/*;q=0.8")
                    .tag(MangaSource::class.java, page.source).build()
                download(request, temporary)
                requireNotNull(readInfo(temporary)) { "Invalid page image" }
            } finally { temporary.delete() }
        }
        Unit
    }

    suspend fun invalidate(chapter: MangaChapter, page: MangaPage) = withContext(Dispatchers.IO) {
        val name = mangaKey(chapter.source.name, chapter.id, page.id, page.url)
        locks[(name.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            File(directory, "$name.img").delete()
        }
    }

    private fun readInfo(file: File): CachedMangaPage? {
        if (!file.isFile || file.length() !in 1..MAX_PAGE_BYTES) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) {
            CachedMangaPage(file, options.outWidth, options.outHeight)
        } else null
    }

    /** OkHttp call cancellation also aborts the response body when a queued/read-ahead page is abandoned. */
    private suspend fun download(request: Request, file: File) = suspendCancellableCoroutine<Unit> { continuation ->
        val call = host.httpClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { r ->
                        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                        val body = requireNotNull(r.body)
                        if (body.contentLength() > MAX_PAGE_BYTES) throw IOException("Image too large")
                        body.byteStream().use { input ->
                            file.outputStream().use { output ->
                                copyLimited(input, output, MAX_PAGE_BYTES) { continuation.isActive }
                            }
                        }
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                } finally {
                    // When a cancelled continuation resumes before the network callback has unwound,
                    // the caller may already have removed the temp file; clean it again here.
                    if (!continuation.isActive && call.isCanceled()) file.delete()
                }
            }
        })
    }

    private fun trim(keep: File) = synchronized(pruneLock) {
        val all = directory.listFiles().orEmpty().filter { it.extension == "img" }.sortedBy { it.lastModified() }
        var bytes = all.sumOf { it.length() }
        var count = all.size
        for (file in all) {
            if (bytes <= MAX_CACHE_BYTES && count <= MAX_CACHE_FILES) break
            if (file != keep) {
                val size = file.length()
                if (file.delete()) { bytes -= size; count-- }
            }
        }
    }

    suspend fun size(): Long = withContext(Dispatchers.IO) { directory.listFiles().orEmpty().sumOf { it.length() } }

    suspend fun clear() = withContext(Dispatchers.IO) {
        val acquired = mutableListOf<Mutex>()
        try {
            for (lock in locks) { lock.lock(); acquired.add(lock) }
            directory.listFiles().orEmpty().forEach { it.delete() }
        } finally { acquired.asReversed().forEach { it.unlock() } }
    }

    companion object {
        private const val MAX_PAGE_BYTES = 64L * 1024 * 1024
        private const val MAX_CACHE_BYTES = 256L * 1024 * 1024
        private const val MAX_CACHE_FILES = 400
    }
}

internal fun copyLimited(
    input: InputStream,
    output: java.io.OutputStream,
    limit: Long,
    isActive: () -> Boolean,
) {
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        if (!isActive()) throw CancellationException("Page cancelled")
        val n = input.read(buffer)
        if (n < 0) return
        total += n
        if (total > limit) throw IOException("Image too large")
        output.write(buffer, 0, n)
    }
}
