// SPDX-License-Identifier: GPL-3.0-only
// Based on Sakura WebViewScreen's browser toolbar and progress layout.
package dev.fuyu.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.SslErrorHandler
import android.net.http.SslError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.fuyu.app.R
import dev.fuyu.app.uiText

/** Opens source pages with the WebView cookies shared with Fuyu's parsers. */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourceBrowser(url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var web by remember(url) { mutableStateOf<WebView?>(null) }
    var progress by remember(url) { mutableIntStateOf(0) }
    var currentUrl by remember(url) { mutableStateOf(url) }
    var canGoBack by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    fun retry() {
        failed = false
        web?.let { view -> if (view.url.isNullOrBlank()) view.loadUrl(url) else view.reload() }
    }
    fun back() {
        val view = web
        if (view?.canGoBack() == true) view.goBack() else onClose()
    }
    BackHandler { back() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(Uri.parse(currentUrl).host.orEmpty(), maxLines = 1) },
            navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.web_back)) } },
            actions = {
                IconButton(onClick = {
                    val uri = Uri.parse(web?.url ?: currentUrl)
                    if (uri.scheme in setOf("http", "https")) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, uiText(R.string.action_open_browser)) }
                IconButton(onClick = { web?.reload() }, enabled = web != null) { Icon(Icons.Default.Refresh, uiText(R.string.ui_171)) }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            if (failed) {
                Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(uiText(R.string.fuyu_operation_failed))
                        TextButton(onClick = ::retry) { Text(uiText(R.string.catalog_retry)) }
                    }
                }
            }
            AndroidView(modifier = if (failed) Modifier.size(0.dp) else Modifier.fillMaxSize(), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    CookieManager.getInstance().setAcceptCookie(true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            request.url.scheme !in setOf("https", "http")
                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            failed = false
                            progress = 0
                        }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) { failed = true; progress = 100 }
                        }
                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            if (request.isForMainFrame && response.statusCode >= 400) { failed = true; progress = 100 }
                        }
                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                            handler.cancel()
                            failed = true
                            progress = 100
                        }
                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            canGoBack = view.canGoBack()
                            if (url != null && Uri.parse(url).scheme in setOf("http", "https")) currentUrl = url
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                    }
                    web = this
                    val uri = Uri.parse(url)
                    if (uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank()) loadUrl(url)
                }
            }, onRelease = {
                CookieManager.getInstance().flush()
                it.stopLoading()
                it.destroy()
                web = null
            })
        }
    }
}
