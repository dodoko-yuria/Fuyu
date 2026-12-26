package dev.sakura.app.ui

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import dev.sakura.plugin.PluginRepository
import dev.sakura.plugin.sourceOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

/** Страница сайта внутри приложения («Открыть в веб-браузере»). Куки общие с плагинами. */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewScreen(pageUrl: String, onBack: () -> Unit, loginPluginId: String? = null) {
    val login = loginPluginId != null
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var currentHost by remember(pageUrl) { mutableStateOf(Uri.parse(pageUrl).host.orEmpty()) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val ctx = LocalContext.current
    val http: dev.sakura.plugin.HttpBridge = org.koin.compose.koinInject()
    val loginAgent = remember(pageUrl, login) { if (login) http.userAgentFor(pageUrl) else null }
    val repo: PluginRepository = org.koin.compose.koinInject()
    val scope = rememberCoroutineScope()
    val expectedOrigin = remember(pageUrl) { sourceOrigin(pageUrl) }
    val close by rememberUpdatedState(onBack)
    var saving by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf(false) }
    var currentOrigin by remember(pageUrl) { mutableStateOf<String?>(null) }

    fun finishLogin() {
        val view = web ?: return
        val id = loginPluginId ?: return
        val origin = expectedOrigin ?: return
        if (sourceOrigin(view.url.orEmpty()) != origin || saving) {
            loginError = true
            return
        }
        saving = true
        loginError = false
        // Read only this exact top-level HTTPS origin; no JS interface is exposed to the site.
        val script = """
            (function() {
                try {
                    if (location.origin !== ${JSONObject.quote(origin)}) return null;
                    let total = 0;
                    function copy(storage) {
                        const out = Object.create(null);
                        if (storage.length > 2048) throw new Error('storage limit');
                        for (let i = 0; i < storage.length; i++) {
                            const k = storage.key(i), v = storage.getItem(k);
                            if (typeof k !== 'string' || typeof v !== 'string') continue;
                            total += k.length + v.length;
                            if (total > 524288) throw new Error('storage limit');
                            out[k] = v;
                        }
                        return out;
                    }
                    return JSON.stringify({origin: location.origin,
                        local: copy(window.localStorage), session: copy(window.sessionStorage)});
                } catch (_) { return null; }
            })()
        """.trimIndent()
        view.evaluateJavascript(script) { value ->
            scope.launch {
                try {
                    val raw = JSONTokener(value.orEmpty()).nextValue() as? String
                        ?: throw IllegalStateException("Source storage unavailable")
                    if (sourceOrigin(view.url.orEmpty()) != origin) throw IllegalStateException("Source origin changed")
                    repo.saveWebSession(id, pageUrl, raw)
                    withContext(Dispatchers.IO) { CookieManager.getInstance().flush() }
                    close()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    loginError = true
                } finally {
                    saving = false
                }
            }
        }
    }

    // Do not leave or navigate the WebView while its explicit session capture is being saved.
    BackHandler(enabled = saving || canGoBack) { if (!saving) web?.goBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentHost, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack, enabled = !saving) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                actions = {
                    // Открыть текущую страницу в обычном браузере.
                    if (!login) IconButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web?.url ?: pageUrl))) }
                    }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, uiText(R.string.ui_170)) }
                    if (login) androidx.compose.material3.TextButton(
                        onClick = { finishLogin() },
                        enabled = !saving && web != null && expectedOrigin != null && currentOrigin == expectedOrigin && progress == 100,
                    ) { Text(uiText(R.string.source_login_done)) }
                    IconButton(onClick = { web?.reload() }, enabled = !saving) { Icon(Icons.Default.Refresh, uiText(R.string.ui_171)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (login) {
                Text(
                    uiText(if (loginError) R.string.source_login_storage_error else R.string.source_login_hint),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (loginError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (saving) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            else if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        loginAgent?.let { settings.userAgentString = it }
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                                saving || if (login) request.url.scheme != "https" else request.url.scheme !in setOf("http", "https")
                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                canGoBack = view.canGoBack()
                                currentHost = url?.let { Uri.parse(it).host }.orEmpty()
                                currentOrigin = url?.let(::sourceOrigin)
                            }


                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                        }
                        web = this
                        loadUrl(pageUrl)
                    }
                },
                onRelease = { CookieManager.getInstance().flush(); it.stopLoading(); it.destroy() },
            )
        }
    }
}
