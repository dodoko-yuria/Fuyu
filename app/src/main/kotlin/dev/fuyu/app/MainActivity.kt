// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.lock.AppLockStore
import dev.fuyu.app.lock.DeferredActionSlot
import dev.fuyu.app.lock.LockScreen
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.ui.FuyuHome
import org.koin.android.ext.android.inject

internal data class IncomingAction(val id: Long, val url: String? = null, val updates: Boolean = false,
    val widgetSource: String? = null, val widgetId: Long? = null, val resume: Boolean = false,
    val fileUri: String? = null, val shortcutId: String? = null, val recommendationId: String? = null)

internal class AccessSession(private val saved: SavedStateHandle) : ViewModel() {
    private val deferred = DeferredActionSlot<IncomingAction>()
    var generation by mutableLongStateOf(0L)
        private set
    var unlocked by mutableStateOf(false)
        private set
    var everUnlocked by mutableStateOf(false)
        private set
    var incoming by mutableStateOf<IncomingAction?>(null)
        private set
    fun unlock() { unlocked = true; everUnlocked = true }
    fun unlockIfCurrent(expectedGeneration: Long) {
        if (generation == expectedGeneration) unlock()
    }
    fun lock() { generation++; unlocked = false }
    fun offer(action: IncomingAction) {
        if (saved.get<Long>("handled") == action.id) return
        deferred.offer(action.id, action)
        incoming = deferred.peek()
    }
    fun handled(id: Long) {
        if (deferred.take(id, unlocked) != null) {
            saved["handled"] = id
            incoming = null
        }
    }
}

class MainActivity : ComponentActivity() {
    private val theme: AppThemePrefs by inject()
    private val access: AccessSession by viewModels()
    private val lockStore by lazy { AppLockStore(this) }
    private var biometricSignal: CancellationSignal? = null
    private var biometricTried = false
    internal var readerKeyHandler: ((android.view.KeyEvent) -> Boolean)? = null

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        if (access.unlocked && readerKeyHandler?.invoke(event) == true) true else super.dispatchKeyEvent(event)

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
            dev.fuyu.app.manga.FuyuShortcuts.ACTION -> {
                val shortcut = intent.data?.takeIf { it.scheme == "fuyu-shortcut" && it.host == "open" }?.lastPathSegment ?: return
                access.offer(IncomingAction(id, shortcutId = shortcut))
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
        if (!lockStore.enabled) access.unlock()
        receive(intent, fresh = savedInstanceState == null)
        enableEdgeToEdge()
        setContent {
            FuyuTheme(theme) {
                Box(Modifier.fillMaxSize()) {
                    if (access.everUnlocked) {
                        val content = if (access.unlocked) Modifier.fillMaxSize() else
                            Modifier.fillMaxSize().alpha(0f).clearAndSetSemantics { }
                        Box(content) {
                            FuyuHome(theme, incoming = access.incoming.takeIf { access.unlocked },
                                decorationVisible = access.unlocked, onHandled = access::handled)
                        }
                    }
                    if (!access.unlocked) {
                        val generation = access.generation
                        LockScreen(lockStore, onUnlocked = { access.unlockIfCurrent(generation) },
                            onBiometric = { authenticateBiometric() })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!access.unlocked && lockStore.biometric && !biometricTried) authenticateBiometric()
    }

    override fun onStop() {
        if (!isChangingConfigurations && lockStore.enabled) {
            biometricSignal?.cancel()
            biometricSignal = null
            biometricTried = false
            access.lock()
        }
        super.onStop()
    }

    @Suppress("DEPRECATION")
    private fun authenticateBiometric() {
        if (Build.VERSION.SDK_INT < 28 || !lockStore.biometric || access.unlocked || biometricSignal != null) return
        biometricTried = true
        if (Build.VERSION.SDK_INT >= 29) {
            val manager = getSystemService(android.hardware.biometrics.BiometricManager::class.java)
            if (manager?.canAuthenticate() != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) return
        }
        val signal = CancellationSignal()
        biometricSignal = signal
        try {
            android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle(getString(R.string.fuyu_biometric))
                .setNegativeButton(getString(R.string.fuyu_use_pin), mainExecutor) { _, _ -> biometricSignal = null }
                .build().authenticate(signal, mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                        if (biometricSignal === signal && !signal.isCanceled) access.unlock()
                        biometricSignal = null
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { biometricSignal = null }
                })
        } catch (_: Exception) { biometricSignal = null }
    }

    companion object { private const val ACTION_ID = "dev.fuyu.app.action_id" }
}
