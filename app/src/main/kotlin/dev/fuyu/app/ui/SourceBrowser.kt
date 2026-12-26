package dev.fuyu.app.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import dev.fuyu.app.R
import dev.fuyu.app.uiText

/** Opens a source's sign-in or verification page with the same WebView cookies used by parsers. */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourceBrowser(url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val web = remember(url) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url.scheme !in setOf("https", "http")
            }
            val uri = Uri.parse(url)
            if (uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank()) loadUrl(url)
        }
    }
    DisposableEffect(web) {
        onDispose {
            CookieManager.getInstance().flush()
            web.stopLoading()
            web.destroy()
        }
    }
    fun back() {
        if (web.canGoBack()) web.goBack() else onClose()
    }
    BackHandler { back() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(Uri.parse(url).host.orEmpty()) },
            navigationIcon = { IconButton(onClick = { back() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.web_back))
            } },
        )
    }) { padding ->
        AndroidView(factory = { web }, modifier = Modifier.fillMaxSize().padding(padding))
    }
}
