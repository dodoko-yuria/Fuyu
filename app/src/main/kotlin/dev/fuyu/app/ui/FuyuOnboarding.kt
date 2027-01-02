// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.*
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun shouldShowOnboarding(context: Context): Boolean {
    if (context.roomPreferences("fuyu_onboarding").getBoolean("finished", false)) return false
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() ?: return false
    return info.firstInstallTime == info.lastUpdateTime
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FuyuOnboarding(theme: AppThemePrefs, vm: MangaViewModel, onFinish: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by theme.mode.collectAsStateWithLifecycle()
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            working = true
            failed = false
            try {
                withContext(Dispatchers.IO) { vm.setDownloadStorage(uri) }
                onFinish()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { working = false }
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(uiText(R.string.onboarding_welcome), style = MaterialTheme.typography.headlineMedium)
            Text(uiText(R.string.onboarding_description))
            Text(uiText(R.string.language_title), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("system" to uiText(R.string.language_system), "ru" to "Русский", "en" to "English").forEach { (id, label) ->
                    FilterChip(selected = UiLanguage.selected(context) == id,
                        onClick = { UiLanguage.select(context, id) }, label = { Text(label) })
                }
            }
            Text(uiText(R.string.ui_405), style = MaterialTheme.typography.titleMedium)
            listOf(THEME_SYSTEM to R.string.ui_406, THEME_LIGHT to R.string.ui_407,
                THEME_DARK to R.string.ui_408, THEME_AMOLED to R.string.ui_409).forEach { (id, label) ->
                FilterChip(selected = mode == id, onClick = { theme.setMode(id) }, label = { Text(uiText(label)) })
            }
            Text(uiText(R.string.onboarding_storage_hint))
            Button(enabled = !working, onClick = {
                try { vm.setDownloadStorage(null); onFinish() }
                catch (_: Exception) { failed = true }
            }) { Text(uiText(R.string.storage_internal)) }
            Button(enabled = !working, onClick = { picker.launch(null) }) { Text(uiText(R.string.onboarding_choose_folder)) }
            if (working) CircularProgressIndicator()
            if (failed) Text(uiText(R.string.onboarding_storage_error), color = MaterialTheme.colorScheme.error)
        }
    }
}
