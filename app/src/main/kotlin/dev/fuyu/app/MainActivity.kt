package dev.fuyu.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.ui.FuyuRoot
import dev.fuyu.app.ui.theme.FuyuTheme
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val themePrefs: AppThemePrefs by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FuyuTheme(themePrefs) { FuyuRoot() }
        }
    }
}
