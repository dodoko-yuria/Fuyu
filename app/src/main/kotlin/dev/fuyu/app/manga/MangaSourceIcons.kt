// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs

/** Source-provided favicons, cached independently of manga covers and pages. */
internal class MangaSourceIcons(context: Context, private val host: MangaParserContext) {
    private val directory = File(context.cacheDir, "fuyu_source_icons")
    private val memory = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val locks = Array(32) { Mutex() }
    private val slots = Semaphore(3)
    private val client get() = host.httpClient.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()

    fun invalidate(source: ParserMangaSource) {
        val key = mangaKey(source.name)
        memory.remove(key)
        File(directory, "$key.png").delete()
        File(directory, "$key.miss").delete()
    }

    suspend fun load(source: ParserMangaSource, allowNetwork: Boolean = true): Bitmap? = withContext(Dispatchers.IO) {
        val key = mangaKey(source.name)
        memory.get(key)?.let { return@withContext it }
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            memory.get(key)?.let { return@withLock it }
            val file = File(directory, key + ".png")
            val missing = File(directory, key + ".miss")
            if (file.isFile) {
                val bitmap = BitmapFactory.decodeFile(file.path)
                if (bitmap != null) {
                    memory.put(key, bitmap)
                    return@withLock bitmap
                }
                file.delete()
            }
            if (missing.isFile && System.currentTimeMillis() - missing.lastModified() in 0 until MISS_AGE) {
                return@withLock null
            }
            if (!allowNetwork) return@withLock null
            val bitmap = slots.withPermit {
                try { withTimeoutOrNull(25_000) { fetch(source) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            if (bitmap != null) {
                memory.put(key, bitmap)
                runCatching {
                    if (directory.exists() || directory.mkdirs()) {
                        val temp = File.createTempFile("icon-", ".part", directory)
                        try {
                            temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            if (temp.renameTo(file)) missing.delete()
                        } finally { temp.delete() }
                    }
                }
            } else {
                // Avoid contacting an unavailable source every time its row is recomposed.
                runCatching {
                    if (directory.exists() || directory.mkdirs()) missing.writeText("")
                }
            }
            bitmap
        }
    }

    private suspend fun fetch(source: ParserMangaSource): Bitmap? {
        val parser = host.parser(source)
        val base = (parser.domain.toHttpUrlOrNull() ?: ("https://" + parser.domain + "/").toHttpUrlOrNull())
        val icons = try { parser.getFavicons() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        val candidates = icons.orEmpty().filter { it.type.lowercase() != "svg" }
            .sortedWith(compareBy({ iconTypeRank(it.type) }, { abs(it.size.coerceIn(0, 4096) - 64) }))
            .map { it.url } + listOfNotNull(base?.resolve("/favicon.ico")?.toString())
        val referer = icons?.referer?.toHttpUrlOrNull()?.let { it.newBuilder().encodedPath("/").query(null).fragment(null).build() }
        for (url in candidates.distinct().take(4)) {
            val target = url.toHttpUrlOrNull() ?: continue
            val builder = Request.Builder().url(target).header("Accept", "image/*,*/*;q=0.5")
            if (base != null && target.host == base.host && target.scheme == base.scheme) {
                val headers = parser.getRequestHeaders()
                for (name in headers.names()) {
                    if (name.lowercase() in setOf("user-agent", "accept-language")) {
                        headers.values(name).forEach { builder.addHeader(name, it) }
                    }
                }
            }
            if (referer != null && builder.build().header("Referer") == null) builder.header("Referer", referer.toString())
            val bytes = try { download(builder.build()) }
            catch (e: CancellationException) { throw e }
            catch (_: IOException) { null }
            if (bytes != null) {
                val bitmap = runCatching { decodeSourceIcon(bytes) }.getOrNull()
                if (bitmap != null) return bitmap
            }
        }
        return null
    }

    private suspend fun download(request: Request): ByteArray? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(null)
            }
            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    response.use { r ->
                        val body = r.body
                        if (!r.isSuccessful || body.contentLength() > MAX_BYTES) null
                        else ByteArrayOutputStream().use { output ->
                            body.byteStream().use { copyLimited(it, output, MAX_BYTES) { continuation.isActive } }
                            output.toByteArray()
                        }
                    }
                } catch (_: Exception) { null }
                if (continuation.isActive) continuation.resume(bytes)
            }
        })
    }

    suspend fun size(): Long = withContext(Dispatchers.IO) { directory.listFiles().orEmpty().sumOf { it.length() } }

    suspend fun clear() = withContext(Dispatchers.IO) {
        val acquired = mutableListOf<Mutex>()
        try {
            for (lock in locks) { lock.lock(); acquired.add(lock) }
            memory.evictAll()
            directory.deleteRecursively()
        } finally { acquired.asReversed().forEach { it.unlock() } }
    }

    private fun iconTypeRank(type: String) = when (type.lowercase()) {
        "png", "webp" -> 0
        "jpg", "jpeg" -> 1
        "ico" -> 2
        else -> 3
    }

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        const val MISS_AGE = 60L * 60 * 1000
    }
}
