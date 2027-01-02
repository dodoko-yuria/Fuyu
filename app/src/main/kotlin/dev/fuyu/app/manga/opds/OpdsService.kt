// SPDX-License-Identifier: GPL-3.0-only
// Feed parsing adapted from Kotatsu-Redo. See NOTICE.
package dev.fuyu.app.manga.opds

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import dev.fuyu.app.manga.LocalKind
import dev.fuyu.app.manga.LocalMangaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class OpdsCatalogue(val id: String, val name: String, val url: String)

internal fun opdsUrl(value: String): String? = value.trim().toHttpUrlOrNull()
    ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()

internal fun validateCatalogues(raw: String): String {
    val array = JSONArray(raw)
    require(array.length() <= 200)
    val result = JSONArray()
    val ids = hashSetOf<String>()
    for (i in 0 until array.length()) {
        val item = array.getJSONObject(i)
        val id = item.getString("id")
        require(runCatching { UUID.fromString(id) }.isSuccess && ids.add(id))
        val name = item.getString("name").trim().take(100)
        require(name.isNotEmpty())
        val url = requireNotNull(opdsUrl(item.getString("url")))
        result.put(JSONObject().put("id", id).put("name", name).put("url", url))
    }
    return result.toString()
}

internal class OpdsService(context: Context, private val local: LocalMangaStore) {
    private val app = context.applicationContext
    private val prefs = app.roomPreferences("fuyu_opds")
    private fun load(): List<OpdsCatalogue> = runCatching {
        val a = JSONArray(prefs.getString("catalogues", "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val url = opdsUrl(o.getString("url")) ?: return@mapNotNull null
            OpdsCatalogue(o.getString("id"), o.getString("name"), url)
        }
    }.getOrDefault(emptyList())
    private val _catalogues = MutableStateFlow(load())
    val catalogues = _catalogues.asStateFlow()
    @Synchronized fun reload() { _catalogues.value = load() }
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).followSslRedirects(false).build()

    @Synchronized fun save(id: String?, name: String, url: String) {
        val address = requireNotNull(opdsUrl(url))
        require(name.isNotBlank())
        val item = OpdsCatalogue(id ?: UUID.randomUUID().toString(), name.trim().take(100), address)
        persist(_catalogues.value.filterNot { it.id == item.id } + item)
    }
    @Synchronized fun remove(id: String) = persist(_catalogues.value.filterNot { it.id == id })
    private fun persist(items: List<OpdsCatalogue>) {
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        check(prefs.edit().putString("catalogues", array.toString()).commit())
        _catalogues.value = items
    }

    private suspend fun <T> request(url: String, read: (Response, () -> Boolean) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val address = opdsUrl(url) ?: return@suspendCancellableCoroutine continuation.resumeWithException(IOException("Invalid catalogue URL"))
            val call = client.newCall(Request.Builder().url(address).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val value = response.use {
                            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                            read(it) { continuation.isActive }
                        }
                        if (continuation.isActive) continuation.resume(value)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }

    suspend fun feed(url: String): OpdsFeed {
        val xml = request(url) { response, active ->
            val body = response.body ?: throw IOException("Empty feed")
            require(body.contentLength() <= 8L * 1024 * 1024)
            val out = java.io.ByteArrayOutputStream()
            dev.fuyu.app.manga.copyLimited(body.byteStream(), out, 8L * 1024 * 1024, active)
            out.toString(Charsets.UTF_8.name()) to response.request.url.toString()
        }
        return when (val parsed = OpdsFeedParser.parseFeed(xml.first, xml.second)) {
            is OpdsParseResult.Success -> parsed.feed
            is OpdsParseResult.Failure -> throw IOException("Invalid OPDS feed")
        }
    }

    suspend fun acquire(link: OpdsAcquisition, title: String, progress: (Long, Long) -> Unit): Manga =
        withContext(Dispatchers.IO) {
            require(link.format.isSupported)
            val temp = File.createTempFile("opds-", ".part", app.cacheDir)
            try {
                request(link.url) { response, active ->
                    val body = response.body ?: throw IOException("Empty download")
                    val length = body.contentLength().takeIf { it > 0 } ?: link.length ?: -1
                    require(length <= MAX_BYTES)
                    val buffer = ByteArray(32 * 1024)
                    var done = 0L
                    body.byteStream().use { input -> temp.outputStream().use { output ->
                        while (active()) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            done += n
                            require(done <= MAX_BYTES)
                            output.write(buffer, 0, n)
                            progress(done, length)
                        }
                    } }
                    if (!active()) throw CancellationException("Download cancelled")
                }
                currentCoroutineContext().ensureActive()
                require(validFormat(temp, link.format)) { "Unexpected file format" }
                temp.inputStream().use { local.importStream(it, title) }
            } finally { temp.delete() }
        }

    companion object { private const val MAX_BYTES = 512L * 1024 * 1024 }
}

internal fun validFormat(file: File, format: OpdsFormat): Boolean = runCatching {
    val header = file.inputStream().use { input -> ByteArray(5).also { require(input.read(it) == it.size) } }
    when (format) {
        OpdsFormat.PDF -> header.toString(Charsets.US_ASCII) == "%PDF-"
        OpdsFormat.EPUB -> ZipFile(file).use { it.getEntry("META-INF/container.xml") != null }
        OpdsFormat.CBZ -> ZipFile(file).use { zip ->
            zip.getEntry("META-INF/container.xml") == null && zip.entries().asSequence().take(20001).any {
                !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp")
            }
        }
        OpdsFormat.OTHER -> false
    }
}.getOrDefault(false)
