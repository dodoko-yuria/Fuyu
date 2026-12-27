package dev.fuyu.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.ui.FuyuHome
import org.koin.android.ext.android.inject

internal data class IncomingAction(val id: Long, val url: String? = null, val updates: Boolean = false)

class MainActivity : ComponentActivity() {
    private val theme: AppThemePrefs by inject()
    private val mangaRepository: dev.fuyu.app.manga.MangaRepository by inject()
    internal var readerKeyHandler: ((android.view.KeyEvent) -> Boolean)? = null
    private var incoming by mutableStateOf<IncomingAction?>(null)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        if (readerKeyHandler?.invoke(event) == true) true else super.dispatchKeyEvent(event)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.wrap(newBase))
    }

    private fun receive(intent: Intent?) {
        if (intent == null) return
        if (intent.data?.scheme == "fuyu" && intent.data?.host == "shikimori") {
            intent.data?.let(mangaRepository.tracker::callback)
            return
        }
        val id = System.nanoTime()
        if (intent.action == "dev.fuyu.app.OPEN_UPDATES") {
            incoming = IncomingAction(id, updates = true)
            return
        }
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        val url = text?.take(8192)?.let { Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE).find(it)?.value }
            ?.trimEnd('.', ',', ')', ']', '"')?.takeIf { it.length <= 4096 }
        if (url != null) incoming = IncomingAction(id, url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null || intent?.data?.scheme == "fuyu") receive(intent)
        enableEdgeToEdge()
        setContent {
            FuyuTheme(theme) {
                FuyuHome(theme, incoming = incoming, onHandled = { id -> if (incoming?.id == id) incoming = null })
            }
        }
    }
}
