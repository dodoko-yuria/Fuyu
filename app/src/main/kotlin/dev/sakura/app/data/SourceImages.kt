package dev.sakura.app.data

import dev.sakura.plugin.WebViewCookieJar
import dev.sakura.plugin.sourceOrigin
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Apply the same origin policy to downloaded, native and WebView illustrations. */
internal object SourceImages {
    private const val ORIGIN_HEADER = "X-Sakura-Image-Origin"
    private const val NO_ORIGIN = "-"
    private val browserCookies = WebViewCookieJar()
    private data class Origin(val value: String)
    private val publicHeaders = setOf(
        "accept", "accept-encoding", "accept-language", "cache-control", "connection", "host",
        "if-modified-since", "if-none-match", "pragma", "range", "referer", "user-agent",
    )

    fun unscoped(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { !it.equals(ORIGIN_HEADER, ignoreCase = true) }

    fun headers(site: String, headers: Map<String, String>): Map<String, String> =
        unscoped(headers) + (ORIGIN_HEADER to (sourceOrigin(site) ?: NO_ORIGIN))

    fun configure(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder
        .cookieJar(CookieJar.NO_COOKIES)
        .addInterceptor { chain ->
            val request = chain.request()
            val source = request.header(ORIGIN_HEADER)
            val next = if (source == null) request else request.newBuilder()
                .tag(Origin::class.java, Origin(source)).removeHeader(ORIGIN_HEADER).build()
            chain.proceed(next)
        }
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val source = request.tag(Origin::class.java)?.value
            val actualUrl = request.url
            if (source == null && actualUrl.isHttps) return@addNetworkInterceptor chain.proceed(request)
            val safe = request.newBuilder().removeHeader(ORIGIN_HEADER)
            if (actualUrl.isHttps && source != null && sourceOrigin(actualUrl.toString()) == source) {
                val cookies = browserCookies.loadForRequest(actualUrl).associate { it.name to it.value }.toMutableMap()
                request.header("Cookie")?.split(';')?.forEach { pair ->
                    val name = pair.substringBefore('=').trim()
                    if ('=' in pair && name.isNotEmpty()) cookies.putIfAbsent(name, pair.substringAfter('=').trim())
                }
                if (cookies.isEmpty()) safe.removeHeader("Cookie")
                else safe.header("Cookie", cookies.entries.joinToString("; ") { (name, value) -> "$name=$value" })
            } else {
                for (name in request.headers.names()) {
                    if (name.lowercase(java.util.Locale.ROOT) !in publicHeaders) safe.removeHeader(name)
                }
                val referer = request.header("Referer")?.toHttpUrlOrNull()
                if (referer == null) safe.removeHeader("Referer")
                else safe.header("Referer", referer.newBuilder().username("").password("")
                    .encodedPath("/").query(null).fragment(null).build().toString())
            }
            chain.proceed(safe.build())
        }
}
