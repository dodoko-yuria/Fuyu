package dev.sakura.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.UiLanguage
import dev.sakura.app.data.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
fun WelcomeGate(theme: AppThemePrefs, downloads: ChapterDownloads, content: @Composable () -> Unit) {
    val folder by downloads.folder.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val onboarding = remember(ctx) { ctx.getSharedPreferences("sakura_theme", android.content.Context.MODE_PRIVATE) }
    var completed by remember { mutableStateOf(onboarding.getBoolean("welcomeCompleted", false)) }
    LaunchedEffect(folder) {
        if (folder != null) { onboarding.edit().putBoolean("welcomeCompleted", true).apply(); completed = true }
    }
    if (folder != null || completed) { content(); return }
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            working = true; failed = false
            try { downloads.moveTo(uri) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failed = true }
            finally { working = false }
        }
    }
    val mode by theme.mode.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.welcome_optional_description))
            Text(stringResource(R.string.welcome_language), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = UiLanguage.selected(ctx) == "ru", onClick = { UiLanguage.select(ctx, "ru") }, label = { Text("Русский") })
                FilterChip(selected = UiLanguage.selected(ctx) == "en", onClick = { UiLanguage.select(ctx, "en") }, label = { Text("English") })
            }
            Text(stringResource(R.string.welcome_theme), style = MaterialTheme.typography.titleMedium)
            listOf(THEME_SYSTEM to R.string.welcome_system, THEME_LIGHT to R.string.welcome_light, THEME_DARK to R.string.welcome_dark, THEME_AMOLED to R.string.welcome_amoled).forEach { (id, label) ->
                FilterChip(selected = mode == id, onClick = { theme.setMode(id) }, label = { Text(stringResource(label)) })
            }
            Text(stringResource(R.string.storage_internal_warning))
            Button(onClick = { onboarding.edit().putBoolean("welcomeCompleted", true).apply(); completed = true }, enabled = !working) { Text(stringResource(R.string.storage_internal)) }
            Button(onClick = { picker.launch(null) }, enabled = !working) { Text(stringResource(R.string.welcome_choose)) }
            if (working) CircularProgressIndicator()
            if (failed) Text(stringResource(R.string.welcome_error), color = MaterialTheme.colorScheme.error)
        }
    }
}
