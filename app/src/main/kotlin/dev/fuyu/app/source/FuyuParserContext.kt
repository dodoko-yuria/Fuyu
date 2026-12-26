package dev.fuyu.app.source

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect as AndroidRect
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.koitharu.kotatsu.parsers.DirectParsersAccess
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.bitmap.Bitmap
import org.koitharu.kotatsu.parsers.bitmap.Rect
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.core.ParsersBundleImpl
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.webview.InterceptedRequest
import org.koitharu.kotatsu.parsers.webview.InterceptionConfig
import java.io.IOException
import java.io.ByteArrayOutputStream

/** Android host for the Kotatsu-Redo parsers. */
@OptIn(DirectParsersAccess::class)
class FuyuParserContext(context: Context) : MangaLoaderContext() {
    private val app = context.applicationContext
    override val parsers: ParsersBundle = ParsersBundleImpl
    override val cookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val manager = CookieManager.getInstance()
            cookies.forEach { manager.setCookie(url.toString(), it.toString()) }
            manager.flush()
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            CookieManager.getInstance().getCookie(url.toString()).orEmpty()
                .split(';').mapNotNull { Cookie.parse(url, it.trim()) }
    }
    override val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .build()

    override fun getDefaultUserAgent(): String =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    override fun getConfig(source: MangaSource): MangaSourceConfig {
        val prefs = app.getSharedPreferences("manga_source_" + source.name, Context.MODE_PRIVATE)
        return object : MangaSourceConfig {
            @Suppress("UNCHECKED_CAST")
            override fun <T> get(key: ConfigKey<T>): T {
                val default = key.defaultValue
                val value: Any? = when (default) {
                    is Boolean -> prefs.getBoolean(key.key, default)
                    is String -> prefs.getString(key.key, default)
                    null -> prefs.getString(key.key, null)
                    else -> default
                }
                return value as T
            }
        }
    }

    @Deprecated("Provide a base url")
    override suspend fun evaluateJs(script: String): String? = evaluateJs("", script, 10_000L)

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun evaluateJs(baseUrl: String, script: String, timeout: Long): String? =
        withContext(Dispatchers.Main.immediate) {
            withTimeout(timeout) {
                val webView = WebView(app)
                try {
                    webView.settings.javaScriptEnabled = true
                    webView.settings.allowFileAccess = false
                    webView.settings.allowContentAccess = false
                    val ready = CompletableDeferred<Unit>()
                    webView.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            ready.complete(Unit)
                        }
                    }
                    val origin = baseUrl.takeIf { it.toHttpUrlOrNull() != null }
                    webView.loadDataWithBaseURL(origin, "<html><body></body></html>", "text/html", "UTF-8", null)
                    ready.await()
                    val result = CompletableDeferred<String?>()
                    webView.evaluateJavascript(script) { result.complete(it) }
                    result.await()
                } finally {
                    webView.stopLoading()
                    webView.destroy()
                }
            }
        }

    override fun requestBrowserAction(parser: MangaParser, url: String): Nothing {
        val address = requireNotNull(url.toHttpUrlOrNull()) { "Unsupported URL" }
        throw SourceBrowserRequired(address.toString(), parser.getRequestHeaders()["User-Agent"])
    }

    override fun requestCloudflareVerification(parser: MangaParser, url: String): Nothing =
        requestBrowserAction(parser, url)

    override suspend fun interceptWebViewRequests(url: String, interceptorScript: String, timeout: Long): List<InterceptedRequest> =
        interceptWebViewRequests(url, InterceptionConfig(timeoutMs = timeout, filterScript = interceptorScript))

    override suspend fun interceptWebViewRequests(url: String, config: InterceptionConfig): List<InterceptedRequest> =
        captureRequests(app, url, config, getDefaultUserAgent())

    override suspend fun captureWebViewUrls(pageUrl: String, urlPattern: Regex, timeout: Long): List<String> =
        captureRequests(app, pageUrl, InterceptionConfig(timeoutMs = timeout, urlPattern = urlPattern), getDefaultUserAgent())
            .map { it.url }.distinct()

    override fun createBitmap(width: Int, height: Int): Bitmap = AndroidBitmap.create(width, height)

    override fun redrawImageResponse(response: Response, redraw: (Bitmap) -> Bitmap): Response {
        val input = response.use {
            val body = requireNotNull(it.body)
            BitmapFactory.decodeStream(body.byteStream()) ?: error("Unable to decode image")
        }
        val original = AndroidBitmap(input)
        val result = try {
            redraw(original) as AndroidBitmap
        } catch (e: Throwable) {
            original.close()
            throw e
        }
        val bytes = try {
            ByteArrayOutputStream().use { output ->
                result.compress(output)
                output.toByteArray()
            }
        } finally {
            if (result !== original) result.close()
            original.close()
        }
        return response.newBuilder()
            .removeHeader("Content-Length")
            .header("Content-Type", "image/png")
            .body(bytes.toResponseBody("image/png".toMediaType()))
            .build()
    }
}

/** Adapted from Kotatsu-Redo BitmapWrapper, GPL-3.0, b9fbfc46ab34c1927804f79e22fd76f6eae81d63. */
private class AndroidBitmap(private val bitmap: android.graphics.Bitmap) : Bitmap, AutoCloseable {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
    private val canvas by lazy { Canvas(bitmap) }

    override fun drawBitmap(sourceBitmap: Bitmap, src: Rect, dst: Rect) {
        canvas.drawBitmap((sourceBitmap as AndroidBitmap).bitmap, src.androidRect(), dst.androidRect(), null)
    }

    fun compress(output: ByteArrayOutputStream) {
        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
    }

    override fun close() = bitmap.recycle()

    private fun Rect.androidRect() = AndroidRect(left, top, right, bottom)

    companion object {
        fun create(width: Int, height: Int) =
            AndroidBitmap(android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888))
    }
}

class SourceBrowserRequired(val url: String, val userAgent: String?) : IOException("Interactive site action required")
