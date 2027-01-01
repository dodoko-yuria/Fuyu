// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.ui.FuyuHome
import org.koin.android.ext.android.inject

internal data class IncomingAction(val id: Long, val url: String? = null, val updates: Boolean = false,
    val widgetSource: String? = null, val widgetId: Long? = null, val resume: Boolean = false,
    val fileUri: String? = null, val recommendationId: String? = null)

internal class AccessSession(private val saved: SavedStateHandle) : ViewModel() {
    var incoming by mutableStateOf<IncomingAction?>(null)
        private set
    fun offer(action: IncomingAction) {
        if (saved.get<Long>("handled") == action.id) return
        incoming = action
    }
    fun handled(id: Long) {
        if (incoming?.id == id) {
            saved["handled"] = id
            incoming = null
        }
    }
}

class MainActivity : ComponentActivity() {
    private val theme: AppThemePrefs by inject()
    private val access: AccessSession by viewModels()
    internal var readerKeyHandler: ((android.view.KeyEvent) -> Boolean)? = null

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        if (readerKeyHandler?.invoke(event) == true) true else super.dispatchKeyEvent(event)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.wrap(newBase))
    }

    private fun receive(intent: Intent?, fresh: Boolean) {
        if (intent == null) return
        val id = if (!fresh) intent.getLongExtra(ACTION_ID, 0).takeIf { it != 0L } ?: System.nanoTime()
            else System.nanoTime()
        intent.putExtra(ACTION_ID, id)
        setIntent(intent)
        when (intent.action) {
            dev.fuyu.app.manga.RecommendationScheduler.ACTION -> {
                val token = intent.data?.takeIf { it.scheme == "fuyu-recommendation" && it.host == "offer" }?.lastPathSegment ?: return
                access.offer(IncomingAction(id, recommendationId = token))
                return
            }
            "dev.fuyu.app.OPEN_UPDATES" -> { access.offer(IncomingAction(id, updates = true)); return }
            "dev.fuyu.app.OPEN_WIDGET" -> {
                val source = intent.getStringExtra("source") ?: return
                if (!intent.hasExtra("mangaId")) return
                access.offer(IncomingAction(id, widgetSource = source, widgetId = intent.getLongExtra("mangaId", 0),
                    resume = intent.getBooleanExtra("resume", false)))
                return
            }
            Intent.ACTION_VIEW -> if (intent.data?.scheme == "content") {
                access.offer(IncomingAction(id, fileUri = intent.dataString)); return
            }
        }
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        val url = text?.take(8192)?.let { Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE).find(it)?.value }
            ?.trimEnd('.', ',', ')', ']', '"')?.takeIf { it.length <= 4096 }
        if (url != null) access.offer(IncomingAction(id, url))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent, fresh = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        receive(intent, fresh = savedInstanceState == null)
        enableEdgeToEdge()
        setContent {
            FuyuTheme(theme) {
                FuyuHome(theme, incoming = access.incoming, onHandled = access::handled)
            }
        }
    }

    companion object { private const val ACTION_ID = "dev.fuyu.app.action_id" }
}
