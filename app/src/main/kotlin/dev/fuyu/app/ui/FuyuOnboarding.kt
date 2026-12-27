// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaReaderMode
import dev.fuyu.app.manga.modeLabel
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText

/** Optional setup. Existing installations can open it from Settings. */
internal fun shouldShowOnboarding(context: Context): Boolean {
    val prefs = context.getSharedPreferences("fuyu_onboarding", Context.MODE_PRIVATE)
    if (prefs.getBoolean("finished", false)) return false
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() ?: return false
    return info.firstInstallTime == info.lastUpdateTime
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuOnboarding(vm: MangaViewModel, onFinish: () -> Unit) {
    val context = LocalContext.current
    val pinnedPrefs = remember(context) { context.getSharedPreferences("fuyu_sources", Context.MODE_PRIVATE) }
    val reader by vm.state.collectAsStateWithLifecycle()
    val updates by vm.readerPreferences.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var pinned by remember { mutableStateOf(pinnedPrefs.getStringSet("pinned", emptySet()).orEmpty().toSet()) }
    var mode by remember { mutableStateOf(reader.mode) }
    var schedule by remember { mutableStateOf(updates.updateHours != 0) }
    var scheduleChanged by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun finish() {
        pinnedPrefs.edit().putStringSet("pinned", pinned).apply()
        vm.setMode(mode)
        if (scheduleChanged) vm.setReaderPreferences(updates.copy(updateHours = if (schedule) 24 else 0))
        onFinish()
    }
    BackHandler { if (step > 0) step-- else onFinish() }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.onboarding_title)) }, navigationIcon = {
            IconButton(onClick = { if (step > 0) step-- else onFinish() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back))
            }
        }, actions = { TextButton(onClick = onFinish) { Text(uiText(R.string.onboarding_skip)) } })
    }, bottomBar = {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = { if (step < 2) step++ else finish() }) {
                Text(uiText(if (step < 2) R.string.onboarding_next else R.string.action_apply))
            }
        }
    }) { pad ->
        when (step) {
            0 -> Column(Modifier.padding(pad).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(uiText(R.string.onboarding_welcome), style = MaterialTheme.typography.headlineMedium)
                Text(uiText(R.string.onboarding_description), style = MaterialTheme.typography.bodyLarge)
            }
            1 -> Column(Modifier.padding(pad).padding(horizontal = 16.dp)) {
                Text(uiText(R.string.onboarding_sources), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(query, { query = it }, label = { Text(uiText(R.string.action_search)) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                LazyColumn {
                    vm.sources.filter { it.title.contains(query.trim(), true) || it.name in pinned }
                        .sortedWith(compareByDescending<org.koitharu.kotatsu.parsers.model.ParserMangaSource> { it.name in pinned }
                            .thenBy { sourceRank(it.locale) }.thenBy { it.title.lowercase() })
                        .let { choices ->
                            items(choices, key = { it.name }) { source ->
                                FuyuCheckRow(source.title, source.name in pinned, supporting = sourceLanguage(source.locale)) { checked ->
                                    pinned = if (checked) pinned + source.name else pinned - source.name
                                }
                            }
                        }
                }
            }
            else -> Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(uiText(R.string.fuyu_reader_mode), style = MaterialTheme.typography.titleLarge)
                MangaReaderMode.entries.forEach { option ->
                    SettingsRadioRow(modeLabel(option), mode == option) { mode = option }
                }
                FuyuCheckRow(uiText(R.string.onboarding_updates), schedule) { checked ->
                    schedule = checked
                    scheduleChanged = true
                    if (checked && updates.updateNotifications && Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
}
