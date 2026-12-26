package dev.fuyu.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.ui.FuyuHome
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val theme: AppThemePrefs by inject()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FuyuTheme(theme) { FuyuHome(theme) } }
    }
}
