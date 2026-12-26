package dev.sakura.app.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.plugin.NetworkLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** User completes the site's own verification. No automatic solving or request replay. */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChallengeScreen(onDone: () -> Unit) {
    val ch by NetworkLog.challenge.collectAsStateWithLifecycle()
    // Pin the original challenge; other source requests must not replace the displayed site.
    val current = remember { ch }
    if (current == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    var progress by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val expected = remember(current.url) { Uri.parse(current.url) }
    fun sameOrigin(url: String?): Boolean {
        val uri = url?.let(Uri::parse) ?: return false
        fun port(u: Uri) = if (u.port != -1) u.port else if (u.scheme == "https") 443 else 80
        return uri.scheme == expected.scheme && uri.host.equals(expected.host, ignoreCase = true) && port(uri) == port(expected)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(current.host, maxLines = 1) },
            navigationIcon = { IconButton(onClick = onDone, enabled = !saving) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
            actions = {
                TextButton(enabled = ready && progress == 100 && !saving, onClick = {
                    saving = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { CookieManager.getInstance().flush() }
                            NetworkLog.dismissChallenge(current)
                            onDone()
                        } finally { saving = false }
                    }
                }) { Text(uiText(R.string.ui_162)) }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(uiText(if (ready) R.string.challenge_ready else R.string.challenge_wait),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = current.userAgent
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            private var navigation = 0
                            private var failed = false
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                saving || request.url.scheme !in setOf("https", "http")
                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                navigation++
                                failed = false
                                ready = false
                            }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) { failed = true; ready = false }
                            }
                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (request.isForMainFrame && response.statusCode >= 400) { failed = true; ready = false }
                            }
                            override fun onPageFinished(view: WebView, url: String?) {
                                if (failed || !sameOrigin(url)) return
                                val generation = navigation
                                // Check only whether the browser still displays a recognizable verification page.
                                // Site verification itself remains entirely in the WebView.
                                view.evaluateJavascript("""
                                    (function(){
                                        var title = (document.title || '').toLowerCase();
                                        return document.readyState === 'complete' &&
                                            !title.includes('just a moment') &&
                                            !title.includes('checking your browser') &&
                                            !title.includes('access denied') &&
                                            !document.querySelector('#challenge-form,#cf-challenge-running,script[src*="/cdn-cgi/challenge-platform/"]');
                                    })()
                                """.trimIndent()) { result ->
                                    if (generation == navigation && !failed && sameOrigin(view.url)) ready = result == "true"
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                        }
                        loadUrl(current.url)
                    }
                },
                onRelease = { it.stopLoading(); CookieManager.getInstance().flush(); it.destroy() },
            )
        }
    }
}
