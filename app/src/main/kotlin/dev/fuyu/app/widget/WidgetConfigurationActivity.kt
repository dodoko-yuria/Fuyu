// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.AccessSession
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.lock.AppLockStore
import dev.fuyu.app.lock.LockScreen
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.uiText
import dev.fuyu.app.R
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class WidgetConfigurationActivity : ComponentActivity() {
    private val theme: AppThemePrefs by inject()
    private val repo: MangaRepository by inject()
    private val access: AccessSession by viewModels()
    private val store by lazy { AppLockStore(this) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
        val recent = when (info?.provider?.className) {
            RecentWidgetProvider::class.java.name -> true
            LibraryWidgetProvider::class.java.name -> false
            else -> { finish(); return }
        }
        if (!store.enabled) access.unlock()
        setContent {
            FuyuTheme(theme) {
                if (!access.unlocked) {
                    val generation = access.generation
                    LockScreen(store, { access.unlockIfCurrent(generation) }, null)
                }
                else {
                    val categories by repo.categories.state.collectAsStateWithLifecycle()
                    WidgetConfigScreen(WidgetPreferences(this).get(id), recent, categories) { config ->
                        WidgetPreferences(this).save(id, config)
                        WidgetUpdater.scope.launch { WidgetUpdater.update(applicationContext, intArrayOf(id), recent) }
                        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                        finish()
                    }
                }
            }
        }
    }
    override fun onStop() {
        if (!isChangingConfigurations && store.enabled) access.lock()
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WidgetConfigScreen(initial: WidgetConfig, recent: Boolean, categories: CategoryState, save: (WidgetConfig) -> Unit) {
    var config by remember { mutableStateOf(initial) }
    Scaffold(topBar = { TopAppBar(title = { Text(uiText(if (recent) R.string.fuyu_widget_recent else R.string.fuyu_widget_library)) },
        actions = { TextButton(onClick = { save(config) }) { Text(uiText(R.string.network_save)) } }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Text(uiText(R.string.fuyu_widget_count, config.count), Modifier.padding(16.dp))
                Slider(config.count.toFloat(), { config = config.copy(count = it.toInt().coerceIn(1, 6)) },
                    valueRange = 1f..6f, steps = 4, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (!recent) items(categories.categories, key = { it.id }) { category ->
                ListItem(headlineContent = { Text(if (category.system) uiText(R.string.category_uncategorized) else category.name) },
                    leadingContent = { RadioButton(config.category == category.id, null) },
                    modifier = Modifier.clickable { config = config.copy(category = category.id) })
            }
        }
    }
}
