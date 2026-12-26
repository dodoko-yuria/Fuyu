package dev.sakura.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import org.koin.android.ext.android.inject
import dev.sakura.app.data.AppThemePrefs
import dev.sakura.app.ui.SakuraNav
import dev.sakura.app.ui.SakuraTheme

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

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.wrap(newBase))
    }

    private val themePrefs: AppThemePrefs by inject()
    private val downloads: dev.sakura.app.data.ChapterDownloads by inject()

    // Android 13+ требует разрешения на уведомления. Спрашиваем один раз при первом запуске.
    private val askNotifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        val misc = getSharedPreferences("sakura_misc", MODE_PRIVATE)
        setContent { SakuraTheme(themePrefs) {
            dev.sakura.app.ui.settings.WelcomeGate(themePrefs, downloads) {
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    if (android.os.Build.VERSION.SDK_INT >= 33 && !misc.getBoolean("askedNotifications", false)) {
                        misc.edit().putBoolean("askedNotifications", true).apply()
                        askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    if (savedInstanceState == null) org.koin.core.context.GlobalContext.get().get<dev.sakura.app.data.UpdatePrefs>().schedule(true)
                }
                SakuraNav()
            }
        } }
    }
}
