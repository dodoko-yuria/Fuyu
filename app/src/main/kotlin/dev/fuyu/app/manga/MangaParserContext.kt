// SPDX-License-Identifier: GPL-3.0-only
// Adapted from Kotatsu-Redo MangaLoaderContextImpl, CommonHeadersInterceptor and BitmapWrapper.
// Modified 2026-12-27: Fuyu uses its existing network preferences and built-in parsers only.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.fuyu.app.network.SourceNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import org.koitharu.kotatsu.parsers.DirectParsersAccess
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.bitmap.Bitmap
import org.koitharu.kotatsu.parsers.bitmap.Rect
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.core.ParsersBundleImpl
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.IOException
import java.net.IDN
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.Rect as AndroidRect

internal const val MANGA_SOURCE_HEADER = "X-Fuyu-Manga-Source"

internal class MangaBrowserActionRequired(val url: String) : IOException("Browser action required")

/** One parser context for catalog, cover and page requests. No downloaded dex/plugin execution. */
internal class MangaParserContext(context: Context, private val diagnostics: MangaDiagnostics,
    private val isolatedDomain: Pair<String, String>? = null,
    private val boundSource: ParserMangaSource? = null) : MangaLoaderContext() {
    val sourcePreferences = MangaSourcePreferences(context)
    @Volatile var sourceAllowed: (MangaSource) -> Boolean = { true }
    private val app = context.applicationContext
    private val parsersByName = mutableMapOf<String, MangaParser>()
    private val webMutex = Mutex()

    @OptIn(DirectParsersAccess::class)
    override val parsers: ParsersBundle = ParsersBundleImpl

    private val sessions = SourceSessionStore(app)
    override val cookieJar: CookieJar = if (isolatedDomain == null && boundSource != null)
        sessions.jar(boundSource.name) else CookieJar.NO_COOKIES

    private val userAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(app) }.getOrNull()
            ?: "Mozilla/5.0 (Android; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0"
    }

    private val network = SourceNetwork(app)
    private var networkSettings = network.prefs.all
    private var currentClient = createClient()

    private fun createClient(): OkHttpClient = network.client(
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .addInterceptor { chain -> dispatchSourceRequest(chain) }
            .apply {
                addNetworkInterceptor { chain ->
                    val request = chain.request()
                    val source = request.tag(MangaSource::class.java) as? ParserMangaSource
                    if (source != null && !sourceAllowed(source)) throw SourceDisabled(source.name)
                    val domain = source?.let { runCatching { IDN.toASCII(parser(it).domain).lowercase() }.getOrNull() }
                    val sameSite = domain != null && (request.url.host == domain || request.url.host.endsWith(".$domain"))
                    if (isolatedDomain != null || (source != null && !sameSite)) {
                        chain.proceed(request.newBuilder().removeHeader("Authorization")
                            .removeHeader("Cookie").removeHeader("Proxy-Authorization").build())
                    } else if (source != null) {
                        val cookies = sessions.load(source.name, request.url)
                        val scoped = if (cookies.isEmpty()) request else request.newBuilder()
                            .header("Cookie", cookies.joinToString("; ") { "${it.name}=${it.value}" }).build()
                        chain.proceed(scoped).also { response ->
                            runCatching { sessions.save(source.name, request.url, okhttp3.Cookie.parseAll(request.url, response.headers)) }
                            if (response.code == 401 && domain != null) runCatching { sessions.clear(source.name, domain) }
                        }
                    } else chain.proceed(request)
                }
            }
    )

    override val httpClient: OkHttpClient
        get() = synchronized(network) {
            val settings = network.prefs.all
            if (settings != networkSettings) {
                currentClient = createClient()
                networkSettings = settings
            }
            currentClient
        }

    fun parser(source: MangaSource): MangaParser = synchronized(parsersByName) {
        parsersByName.getOrPut(source.name) {
            val actual = requireNotNull(parsers.findSource(source.name)) { "Unknown manga source: ${source.name}" }
            if (boundSource != null) {
                require(boundSource.name == actual.name)
                newParserInstance(actual)
            } else {
                MangaParserContext(app, diagnostics, isolatedDomain, actual).apply {
                    sourceAllowed = { this@MangaParserContext.sourceAllowed(it) }
                }.parser(actual)
            }
        }
    }

    // Parser network requests and downloaded image requests carry the same source tag.
    // Apply parser headers and parser interceptor (essential for image descrambling and source-specific URLs).
    private fun dispatchSourceRequest(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val source = request.tag(MangaSource::class.java)
            ?: request.header(MANGA_SOURCE_HEADER)?.let(parsers::findSource)
        if (source != null && !sourceAllowed(source)) throw SourceDisabled(source.name)
        val parser = (source as? ParserMangaSource)?.let(::parser)
        val headers = request.headers.newBuilder().removeAll(MANGA_SOURCE_HEADER)
        parser?.getRequestHeaders()?.let { extra ->
            for (name in extra.names()) {
                if (headers[name] == null) extra.values(name).forEach { headers.add(name, it) }
            }
        }
        if (headers["User-Agent"] == null) headers.set("User-Agent", getDefaultUserAgent())
        if (headers["Referer"] == null && parser != null) {
            runCatching { IDN.toASCII(parser.domain) }.getOrNull()?.let { headers.set("Referer", "https://$it/") }
        }
        val tagged = request.newBuilder()
            .headers(headers.build())
            .tag(MangaSource::class.java, source)
            .build()
        return try {
            val response = if (parser == null) chain.proceed(tagged) else parser.intercept(object : Interceptor.Chain by chain {
                override fun request(): Request = tagged
            })
            diagnostics.record(source?.name.orEmpty() + " · HTTP " + response.code, network = true,
                level = if (response.isSuccessful) DiagnosticLevel.DEBUG else DiagnosticLevel.WARN, subsystem = "HTTP")
            response
        } catch (e: Exception) {
            diagnostics.record(source?.name.orEmpty() + " · Request failed", network = true,
                level = DiagnosticLevel.ERROR, subsystem = "HTTP", error = e)
            if (e is IOException) throw e
            throw IOException("Manga source request failed", e)
        }
    }

    override fun getDefaultUserAgent(): String = userAgent

    override fun getConfig(source: MangaSource): MangaSourceConfig {
        val base = sourcePreferences.config(source)
        val mirror = isolatedDomain?.takeIf { it.first == source.name } ?: return base
        return object : MangaSourceConfig {
            @Suppress("UNCHECKED_CAST")
            override fun <T> get(key: ConfigKey<T>): T =
                if (key is ConfigKey.Domain) mirror.second as T else base.get(key)
        }
    }

    private val mirrorLocks = Array(32) { Mutex() }

    /** Test at most three declared mirrors with an isolated, credential-free parser. */
    suspend fun <T : Any> withMirror(source: ParserMangaSource, online: Boolean,
        valid: (T) -> Boolean = { true }, operation: suspend (MangaParser) -> T): T {
        val current = parser(source)
        try { return operation(current) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (original: Exception) {
            val enabled = app.roomPreferences("fuyu_sources").getBoolean("autoMirrors", true)
            if (!online || !enabled || !canTryMirror(original) ||
                sourcePreferences.hasExplicitDomain(source, current.configKeyDomain)) throw original
            val url = ("https://" + current.domain + "/").toHttpUrlOrNull()
            if (url == null || sessions.load(source.name, url).isNotEmpty()) throw original
            return mirrorLocks[(source.name.hashCode() and Int.MAX_VALUE) % mirrorLocks.size].withLock {
                val latest = parser(source)
                if (latest.domain != current.domain) return@withLock operation(latest)
                val candidates = current.configKeyDomain.presetValues.mapNotNull(::normalizeSourceDomain)
                    .distinct().filter { it != current.domain }.take(3)
                for (domain in candidates) {
                    try {
                        val isolated = MangaParserContext(app, diagnostics, source.name to domain)
                        val result = operation(isolated.parser(source))
                        if (!valid(result)) continue
                        sourcePreferences.setAutomaticDomain(source, domain)
                        invalidateParser(source)
                        return@withLock result
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { /* Try only the next declared mirror. */ }
                }
                throw original
            }
        }
    }

    fun configKeys(source: MangaSource): List<ConfigKey<*>> = synchronized(parsersByName) {
        val keys = mutableListOf<ConfigKey<*>>()
        parser(source).onCreateConfig(keys)
        keys.distinctBy { it.key }.filter { it.defaultValue is Boolean || it.defaultValue is String }
    }

    fun invalidateParser(source: MangaSource) = synchronized(parsersByName) {
        parsersByName.remove(source.name)
        Unit
    }

    /** Bind cached details to the effective domain, configuration and current WebView session. */
    fun sessionFingerprint(manga: org.koitharu.kotatsu.parsers.model.Manga): String {
        val domain = parser(manga.source).domain
        val urls = listOf("https://$domain/", manga.publicUrl, manga.url)
            .mapNotNull { it.toHttpUrlOrNull() }.distinct()
        val cookies = urls.map { url ->
            sessions.load(manga.source.name, url).sortedWith(compareBy({ it.name }, { it.path }))
                .joinToString("\u0000") { "${it.name}=${it.value}" }
        }
        return digest((listOf(manga.source.name, domain, sourcePreferences.signature(manga.source)) + cookies)
            .joinToString("\u0001"))
    }

    override fun requestBrowserAction(parser: MangaParser, url: String): Nothing =
        throw MangaBrowserActionRequired(url)

    @Deprecated("Provide a base url")
    override suspend fun evaluateJs(script: String): String? = evaluateJs("", script, 10_000)

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun evaluateJs(baseUrl: String, script: String, timeout: Long): String? =
        webMutex.withLock {
            if (isolatedDomain != null) throw IOException("Mirror requires an interactive session")
            withContext(Dispatchers.Main.immediate) {
                val view = WebView(app)
                val handler = Handler(Looper.getMainLooper())
                val budget = timeout.coerceIn(1_000L, 60_000L)
                try {
                    view.settings.javaScriptEnabled = true
                    view.settings.domStorageEnabled = true
                    view.settings.allowFileAccess = false
                    view.settings.allowContentAccess = false
                    view.settings.userAgentString = userAgent
                    val origin = android.net.Uri.parse(baseUrl).host
                    withTimeoutOrNull(budget) {
                        suspendCancellableCoroutine<String?> { continuation ->
                            var evaluating = false
                            lateinit var poll: Runnable
                            fun evaluate() {
                                if (evaluating || !continuation.isActive) return
                                evaluating = true
                                view.evaluateJavascript(script) { result ->
                                    evaluating = false
                                    if (!continuation.isActive) return@evaluateJavascript
                                    if (!result.isNullOrBlank() && result != "null" && result != "undefined") {
                                        continuation.resume(result)
                                    } else {
                                        handler.postDelayed(poll, 750)
                                    }
                                }
                            }
                            poll = Runnable { evaluate() }
                            view.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                                    val uri = request.url
                                    return uri.scheme !in listOf("https", "http") ||
                                        (origin != null && uri.host != origin && uri.host?.endsWith(".$origin") != true)
                                }
                                override fun onPageFinished(v: WebView, url: String) {
                                    if (url != "about:blank" || baseUrl.isBlank()) evaluate()
                                }
                            }
                            if (baseUrl.isBlank()) {
                                view.loadDataWithBaseURL(null, "<html></html>", "text/html", "UTF-8", null)
                            } else {
                                val uri = android.net.Uri.parse(baseUrl)
                                require(uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank())
                                view.loadUrl(baseUrl)
                            }
                            handler.postDelayed(poll, 1_000)
                        }
                    }
                } finally {
                    handler.removeCallbacksAndMessages(null)
                    view.stopLoading()
                    view.webViewClient = WebViewClient()
                    view.destroy()
                }
            }
        }

    override fun createBitmap(width: Int, height: Int): Bitmap =
        MangaBitmap(AndroidBitmap.createBitmap(width, height, AndroidBitmap.Config.ARGB_8888))

    override fun redrawImageResponse(response: Response, redraw: (image: Bitmap) -> Bitmap): Response {
        val body = requireNotNull(response.body)
        val original = body.use { BitmapFactory.decodeStream(it.byteStream(), null, BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = AndroidBitmap.Config.ARGB_8888
        }) } ?: throw IOException("Could not decode manga image")
        val wrapped = MangaBitmap(original)
        var output: MangaBitmap? = null
        try {
            val result = (redraw(wrapped) as MangaBitmap).also { output = it }
            val buffer = Buffer()
            if (!result.bitmap.compress(AndroidBitmap.CompressFormat.PNG, 100, buffer.outputStream())) {
                throw IOException("Could not encode manga image")
            }
            return response.newBuilder()
                .removeHeader("Content-Length")
                .removeHeader("Content-Encoding")
                .header("Content-Type", "image/png")
                .body(buffer.asResponseBody("image/png".toMediaType()))
                .build()
        } finally {
            if (output !== wrapped) output?.bitmap?.recycle()
            original.recycle()
        }
    }

    private class MangaBitmap(val bitmap: AndroidBitmap) : Bitmap {
        private val canvas by lazy { Canvas(bitmap) }
        override val width: Int get() = bitmap.width
        override val height: Int get() = bitmap.height
        override fun drawBitmap(sourceBitmap: Bitmap, src: Rect, dst: Rect) {
            canvas.drawBitmap(
                (sourceBitmap as MangaBitmap).bitmap,
                AndroidRect(src.left, src.top, src.right, src.bottom),
                AndroidRect(dst.left, dst.top, dst.right, dst.bottom),
                null,
            )
        }
    }
}
