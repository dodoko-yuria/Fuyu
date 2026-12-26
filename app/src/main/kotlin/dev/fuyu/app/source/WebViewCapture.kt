package dev.fuyu.app.source

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.webview.InterceptedRequest
import org.koitharu.kotatsu.parsers.webview.InterceptionConfig

/** Adapted from Kotatsu-Redo's WebView request capture, GPL-3.0, b9fbfc46ab34c1927804f79e22fd76f6eae81d63. */
@SuppressLint("SetJavaScriptEnabled")
internal suspend fun captureRequests(
    context: Context, url: String, config: InterceptionConfig, userAgent: String,
): List<InterceptedRequest> = withContext(Dispatchers.Main.immediate) {
    require(Uri.parse(url).scheme in setOf("http", "https")) { "Unsupported URL" }
    if (config.maxRequests <= 0 || config.timeoutMs <= 0) return@withContext emptyList()
    coroutineScope {
        val requests = Channel<InterceptedRequest>(1000)
        val captured = mutableListOf<InterceptedRequest>()
        val webView = WebView(context.applicationContext)
        try {
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                userAgentString = userAgent
            }
            val metrics = context.resources.displayMetrics
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
            )
            webView.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
            var pageReady = false
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val address = request.url.toString()
                    if (request.url.scheme in setOf("http", "https") &&
                        (config.urlPattern == null || config.urlPattern!!.containsMatchIn(address))) {
                        requests.trySend(InterceptedRequest(address, request.method, request.requestHeaders, System.currentTimeMillis()))
                    }
                    return null
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url.scheme !in setOf("http", "https")

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    pageReady = false
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    pageReady = true
                    config.pageScript?.takeIf { it.isNotBlank() }?.let { view.evaluateJavascript(it, null) }
                }
            }
            val polling = launch {
                val script = config.pageScript?.takeIf { it.isNotBlank() } ?: return@launch
                while (isActive) {
                    if (pageReady) webView.evaluateJavascript(script, null)
                    delay(250)
                }
            }
            webView.loadUrl(url)
            try {
                withTimeoutOrNull(config.timeoutMs) {
                    while (captured.size < config.maxRequests) {
                        val request = requests.receive()
                        val filter = config.filterScript?.takeIf { it.isNotBlank() }
                        val matches = if (filter == null) true else {
                            val script = "(function(url, method, headers) {" + filter + "})(" +
                                JSONObject.quote(request.url) + "," + JSONObject.quote(request.method) + "," +
                                JSONObject(request.headers).toString() + ")"
                            suspendCancellableCoroutine<Boolean> { continuation ->
                                webView.evaluateJavascript(script) { result ->
                                    if (continuation.isActive) continuation.resumeWith(Result.success(result == "true"))
                                }
                            }
                        }
                        if (matches) captured.add(request)
                    }
                }
            } finally {
                polling.cancel()
            }
            captured.toList()
        } finally {
            requests.close()
            webView.stopLoading()
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
    }
}
