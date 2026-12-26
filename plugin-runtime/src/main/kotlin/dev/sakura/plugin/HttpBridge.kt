package dev.sakura.plugin

import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Native implementation of `@libs/fetch`. The JS bootstrap calls execute(url, initJson) and receives JSON:
 * {status, statusText, url, headers{lowercase}, body | bodyB64}. Requests are recorded in [NetworkLog].
 */
class HttpBridge(private val client: OkHttpClient) {
    private val acquisitionClient by lazy {
        client.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).followSslRedirects(false).build()
    }
    // Keep only a small, in-memory set of recently used user agents for source login.
    private val userAgents = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 64
    }

    private fun origin(url: HttpUrl) = "${url.scheme}://${url.host}:${url.port}"

    /** Browser cookies are shared only with the declared source origin. Related APIs may keep their own cookies. */
    internal fun clientForSource(site: String?): OkHttpClient {
        val source = site?.let(::sourceOrigin)
        val browser = client.cookieJar
        val isolated = object : CookieJar {
            private val cookies = mutableListOf<Cookie>()

            @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (!url.isHttps) return
                if (source != null && sourceOrigin(url.toString()) == source) {
                    browser.saveFromResponse(url, cookies)
                    return
                }
                val now = System.currentTimeMillis()
                for (cookie in cookies) {
                    this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                    if (cookie.expiresAt > now) this.cookies.add(cookie)
                }
                this.cookies.removeAll { it.expiresAt <= now }
                if (this.cookies.size > 200) this.cookies.subList(0, this.cookies.size - 200).clear()
            }

            @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
                if (!url.isHttps) return emptyList()
                if (source != null && sourceOrigin(url.toString()) == source) return browser.loadForRequest(url)
                val now = System.currentTimeMillis()
                cookies.removeAll { it.expiresAt <= now }
                return cookies.filter { it.matches(url) }
            }
        }
        return client.newBuilder().cookieJar(isolated).build()
    }

    fun userAgentFor(url: String): String {
        val key = runCatching { origin(url.toHttpUrl()) }.getOrNull() ?: return DEFAULT_UA
        return synchronized(userAgents) { userAgents[key] } ?: DEFAULT_UA
    }

    private fun mergeCookies(shared: String?, explicit: String): String {
        val stored = shared.orEmpty().split(';').map { it.trim() }.filter { it.substringBefore('=').isNotBlank() && '=' in it }
        val names = stored.mapTo(HashSet()) { it.substringBefore('=').trim() }
        val additional = explicit.split(';').map { it.trim() }.filter {
            '=' in it && it.substringBefore('=').trim().let { name -> name.isNotEmpty() && names.add(name) }
        }
        return (stored + additional).joinToString("; ")
    }


    suspend fun execute(url: String, initJson: String, transport: OkHttpClient = client): String {
        val t0 = SystemClock.elapsedRealtime()
        var method = "GET"
        try {
            val init = JSONObject(initJson)
            method = init.optString("method", "GET").uppercase()

            val headers = Headers.Builder()
            var contentType: String? = null
            var explicitCookie: String? = null
            init.optJSONObject("headers")?.let { h ->
                for (k in h.keys()) {
                    val v = h.getString(k)
                    when (k.lowercase()) {
                        // An explicit Accept-Encoding header disables OkHttp's transparent gzip decoding.
                        "accept-encoding" -> Unit
                        "content-type" -> contentType = v
                        "cookie" -> explicitCookie = v
                        else -> headers.addUnsafeNonAscii(k, v)
                    }
                }
            }
            if (headers["User-Agent"] == null) headers.add("User-Agent", DEFAULT_UA)

            val httpUrl = url.toHttpUrl()
            synchronized(userAgents) { userAgents[origin(httpUrl)] = headers["User-Agent"] ?: DEFAULT_UA }
            val cookie = explicitCookie?.takeIf { it.isNotBlank() }
            val manual = init.optString("redirect") == "manual"
            require(httpUrl.isHttps || (cookie == null && headers["Authorization"] == null &&
                headers["X-API-Key"] == null && headers["X-Auth-Token"] == null &&
                httpUrl.username.isEmpty() && httpUrl.password.isEmpty())) { "HTTPS required for authenticated source requests" }
            val c = if (cookie == null && !manual && !httpUrl.isHttps) transport else transport.newBuilder().apply {
                if (httpUrl.isHttps) followSslRedirects(false)
                if (manual) followRedirects(false)
                if (cookie != null) {
                    // BridgeInterceptor loads/saves CookieJar on every response, including redirects.
                    // Add explicit cookies only for the original origin, never to another site.
                    addNetworkInterceptor { chain ->
                        val req = chain.request()
                        if (origin(req.url) != origin(httpUrl)) chain.proceed(req)
                        else {
                            val merged = mergeCookies(req.header("Cookie"), cookie)
                            val next = req.newBuilder()
                            if (merged.isEmpty()) next.removeHeader("Cookie") else next.header("Cookie", merged)
                            chain.proceed(next.build())
                        }
                    }
                }
            }.build()

            val canHaveBody = method != "GET" && method != "HEAD"
            var body: RequestBody? = if (canHaveBody) init.optJSONObject("body")?.let { b ->
                val ct = (contentType ?: "text/plain; charset=utf-8").toMediaTypeOrNull()
                when (b.getString("type")) {
                    "text" -> b.getString("value").toRequestBody(ct)
                    "bytes" -> Base64.decode(b.getString("b64"), Base64.DEFAULT).toRequestBody(ct)
                    "form" -> MultipartBody.Builder().setType(MultipartBody.FORM).also { mb ->
                        val parts = b.getJSONArray("parts")
                        for (i in 0 until parts.length()) parts.getJSONArray(i).let { mb.addFormDataPart(it.getString(0), it.getString(1)) }
                    }.build()
                    else -> null
                }
            } else null
            if (body == null && method in BODY_REQUIRED) body = ByteArray(0).toRequestBody()

            val builtHeaders = headers.build()
            val ua = builtHeaders["User-Agent"].orEmpty()
            val request = Request.Builder().url(httpUrl).headers(builtHeaders).method(method, body).build()
            val response = c.newCall(request).await()

            return response.use { r ->
                withContext(Dispatchers.IO) {
                    val ct = r.header("Content-Type")?.lowercase().orEmpty()
                    val textual = ct.isEmpty() || TEXTUAL.any { it in ct }
                    val text: String? = if (textual) r.body?.let { body ->
                        boundedBody(body, MAX_TEXT_BYTES).toResponseBody(body.contentType()).string()
                    }.orEmpty() else null
                    val raw: ByteArray? = if (!textual) (r.body?.let { boundedBody(it, MAX_BINARY_BYTES) } ?: ByteArray(0)) else null
                    val code = r.code

                    val responseUrl = r.request.url
                    val responseOrigin = responseUrl.newBuilder().encodedPath("/").query(null).fragment(null).username("").password("").build()
                    if (isChallenge(code, r.headers, text)) {
                        NetworkLog.setChallenge(Challenge(responseOrigin.toString(), r.request.header("User-Agent") ?: ua, responseUrl.host))
                        AppLog.w("net", "Browser verification required: ${responseUrl.host}")
                    } else if (code == 429 || (code == 503 && r.header("Retry-After") != null)) {
                        // Rate limiting is not a browser challenge. Do not retry automatically.
                        val retry = r.header("Retry-After")?.take(100)?.filter { it.isLetterOrDigit() || it in " ,:-" }
                        AppLog.w("net", "Source rate limited: ${responseUrl.host}, HTTP $code" + (retry?.let { ", Retry-After: $it" } ?: ""))
                    }
                    NetworkLog.add(
                        NetEntry(
                            time = System.currentTimeMillis(), method = method, url = diagnosticUrl(r.request.url.toString()),
                            status = code, contentType = ct.ifEmpty { null }, bytes = text?.length ?: raw?.size ?: 0,
                            ms = SystemClock.elapsedRealtime() - t0, error = null,
                            snippet = null,
                        )
                    )

                    AppLog.d("net", "$method ${diagnosticUrl(r.request.url.toString())} -> $code, ${SystemClock.elapsedRealtime() - t0} ms, ${text?.length ?: raw?.size ?: 0} B")
                    val hs = JSONObject()
                    for ((k, v) in r.headers) {
                        val key = k.lowercase()
                        hs.put(key, if (hs.has(key)) hs.getString(key) + ", " + v else v)
                    }
                    JSONObject().put("status", code).put("statusText", r.message)
                        .put("url", r.request.url.toString()).put("headers", hs)
                        .apply {
                            if (text != null) put("body", text)
                            else put("bodyB64", Base64.encodeToString(raw ?: ByteArray(0), Base64.NO_WRAP))
                        }.toString()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.w("net", "$method ${diagnosticUrl(url)}: ${e.javaClass.simpleName}")
            NetworkLog.add(
                NetEntry(System.currentTimeMillis(), method, diagnosticUrl(url), null, null, 0,
                    SystemClock.elapsedRealtime() - t0, e.javaClass.simpleName, null)
            )
            throw e
        }
    }

    internal fun diagnosticUrl(url: String): String = runCatching {
        val parsed = url.toHttpUrl()
        "${parsed.scheme}://${parsed.host}"
    }.getOrDefault("<invalid URL>")

    /** GET request for plugin indexes and JavaScript files. */
    suspend fun getString(url: String, maxBytes: Int): String {
        val target = url.toHttpUrl()
        require(target.isHttps && target.username.isEmpty() && target.password.isEmpty()) { "An HTTPS URL is required" }
        val response = acquisitionClient.newCall(Request.Builder().url(target).build()).await()
        return response.use { r ->
            withContext(Dispatchers.IO) {
                if (!r.isSuccessful) throw IOException("HTTP ${r.code} for ${diagnosticUrl(url)}")
                r.body?.let { body -> boundedBody(body, maxBytes).toResponseBody(body.contentType()).string() }.orEmpty()
            }
        }
    }

    private fun boundedBody(body: ResponseBody, limit: Int): ByteArray {
        if (body.contentLength() > limit) throw IOException("Response exceeds the size limit")
        val source = body.source()
        if (source.request(limit.toLong() + 1L)) throw IOException("Response exceeds the size limit")
        return source.readByteArray()
    }

    private fun isChallenge(code: Int, headers: Headers, body: String?): Boolean {
        if (headers["cf-mitigated"]?.equals("challenge", ignoreCase = true) == true) return true
        if (code !in setOf(403, 429, 503)) return false
        val s = body.orEmpty().take(32_768).lowercase()
        // A CDN Server header alone says nothing about whether a challenge was served.
        val cloudflare = "/cdn-cgi/challenge-platform/" in s || "cf-chl-" in s ||
            ("just a moment" in s && "cloudflare" in s)
        val ddosGuard = ("ddos-guard" in s || "__ddg" in s) &&
            ("checking your browser" in s || "checking your connection" in s || "browser verification" in s)
        return cloudflare || ddosGuard
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, value, _ -> value.close() }
            }
        })
    }

    companion object {
        private const val MAX_TEXT_BYTES = 16 * 1024 * 1024
        private const val MAX_BINARY_BYTES = 8 * 1024 * 1024
        const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        private val BODY_REQUIRED = setOf("POST", "PUT", "PATCH")
        private val TEXTUAL = listOf("text/", "json", "xml", "javascript", "html", "x-www-form-urlencoded")
        private val WS = Regex("\\s+")
    }
}
