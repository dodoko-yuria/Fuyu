package dev.fuyu.app.source

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.sakura.app.R
import dev.sakura.app.data.AppThemePrefs
import dev.sakura.app.ui.SakuraTheme
import dev.sakura.app.uiText
import org.koin.android.ext.android.inject

/** An explicit, in-app browser shares site cookies with the parser's CookieJar. */
class SourceBrowserActivity : ComponentActivity() {
    private lateinit var browser: WebView
    private val theme: AppThemePrefs by inject()

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val address = intent.getStringExtra("url").orEmpty()
        if (Uri.parse(address).scheme !in setOf("http", "https")) {
            finish()
            return
        }
        enableEdgeToEdge()
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            intent.getStringExtra("userAgent")?.let { settings.userAgentString = it }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url.scheme !in setOf("http", "https")
            }
            if (savedInstanceState == null || restoreState(savedInstanceState) == null) loadUrl(address)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (browser.canGoBack()) browser.goBack() else finish()
            }
        })
        setContent {
            SakuraTheme(theme) {
                Scaffold(topBar = {
                    TopAppBar(
                        title = { Text(Uri.parse(address).host.orEmpty(), maxLines = 1) },
                        navigationIcon = {
                            IconButton(onClick = { onBackPressedDispatcher.onBackPressed() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092))
                            }
                        },
                        actions = { TextButton(onClick = { finish() }) { Text(uiText(R.string.manga_browser_done)) } },
                    )
                }) { padding -> AndroidView(factory = { browser }, modifier = Modifier.fillMaxSize().padding(padding)) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::browser.isInitialized) browser.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onDestroy() {
        if (::browser.isInitialized) {
            browser.stopLoading()
            (browser.parent as? ViewGroup)?.removeView(browser)
            browser.destroy()
        }
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context, action: SourceBrowserRequired) =
            Intent(context, SourceBrowserActivity::class.java).putExtra("url", action.url).putExtra("userAgent", action.userAgent)
    }
}
