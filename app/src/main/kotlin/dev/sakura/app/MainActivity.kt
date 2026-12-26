package dev.sakura.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.fuyu.app.ui.MangaApp
import dev.sakura.app.data.AppThemePrefs
import dev.sakura.app.ui.SakuraTheme
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    internal var readerVolumeScroll: ((Int) -> Boolean)? = null
    private val consumedVolumeKeys = mutableSetOf<Int>()

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val direction = when (keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> -1
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> 1
            else -> return super.onKeyDown(keyCode, event)
        }
        if (readerVolumeScroll?.invoke(direction) == true) {
            consumedVolumeKeys.add(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (consumedVolumeKeys.remove(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }

    private val theme: AppThemePrefs by inject()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        setContent { SakuraTheme(theme) { MangaApp(theme) } }
    }
}
