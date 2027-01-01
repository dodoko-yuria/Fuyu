// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.AppearanceSection
import dev.fuyu.app.ui.settings.SettingsIcon
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText
import dev.fuyu.app.data.AppThemePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date

internal enum class SettingsPage { HUB, SEARCH, HIDDEN, APPEARANCE, LOCK, LIBRARY, READER, UPDATES, RECOMMENDATIONS, SHORTCUTS, NETWORK, STORAGE, DELETE_DATA, DOWNLOADS, STATS, BACKUP, LOGS, APP_LOG, NETWORK_LOG, CRASH, ABOUT }

@Composable
internal fun FuyuSettings(theme: AppThemePrefs, vm: MangaViewModel, root: @Composable (content: @Composable () -> Unit) -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.HUB) }
    var query by rememberSaveable { mutableStateOf("") }
    val searchList = androidx.compose.foundation.lazy.rememberLazyListState()
    var target by rememberSaveable { mutableStateOf<Int?>(null) }
    var fromSearch by rememberSaveable { mutableStateOf(false) }
    fun back() {
        page = when {
            fromSearch && page != SettingsPage.SEARCH -> {
                fromSearch = false
                target = null
                SettingsPage.SEARCH
            }
            else -> when (page) {
                SettingsPage.APP_LOG, SettingsPage.NETWORK_LOG, SettingsPage.CRASH -> SettingsPage.LOGS
                SettingsPage.DELETE_DATA -> SettingsPage.STORAGE
                SettingsPage.HIDDEN -> SettingsPage.READER
                else -> SettingsPage.HUB
            }
        }
        if (page == SettingsPage.HUB) { query = ""; target = null }
    }
    BackHandler(enabled = page != SettingsPage.HUB) { back() }
    CompositionLocalProvider(LocalSettingsTarget provides target) {
    when (page) {
        SettingsPage.HUB -> SettingsHub(root, vm) { page = it }
        SettingsPage.SEARCH -> SettingsSearchScreen(query, { query = it }, searchList, ::back) {
            target = it.label
            fromSearch = true
            page = it.page
        }
        SettingsPage.HIDDEN -> dev.fuyu.app.manga.HiddenImagesScreen(::back)
        SettingsPage.LOCK -> SettingsScaffold(uiText(R.string.fuyu_app_lock), ::back) { dev.fuyu.app.lock.AppLockSettings() }
        SettingsPage.LIBRARY -> CategoryManageScreen(vm) { back() }
        SettingsPage.APPEARANCE -> SettingsScaffold(uiText(R.string.settings_appearance), ::back) { AppearanceSection(theme) }
        SettingsPage.READER -> SettingsScaffold(uiText(R.string.reader_defaults), ::back) { ReaderSettings(vm) { page = SettingsPage.HIDDEN } }
        SettingsPage.UPDATES -> UpdateSettingsPage(vm, ::back)
        SettingsPage.RECOMMENDATIONS -> RecommendationSettings(vm, ::back)
        SettingsPage.SHORTCUTS -> ShortcutSettings(::back)
        SettingsPage.NETWORK -> SettingsScaffold(uiText(R.string.network_title), ::back) { FuyuNetworkSettings(vm, vm::invalidateDetails) }
        SettingsPage.DOWNLOADS -> FuyuDownloads(vm, ::back)
        SettingsPage.STORAGE -> SettingsScaffold(uiText(R.string.fuyu_storage), ::back) { StorageSettings(vm) { page = SettingsPage.DELETE_DATA } }
        SettingsPage.DELETE_DATA -> SettingsScaffold(uiText(R.string.port_delete_data), ::back) { DeleteDataSettings(vm) }
        SettingsPage.STATS -> dev.fuyu.app.ui.settings.ReadingStatsPage(vm, ::back)
        SettingsPage.BACKUP -> SettingsScaffold(uiText(R.string.fuyu_backup), ::back) { BackupSettings(vm) }
        SettingsPage.LOGS -> SettingsScaffold(uiText(R.string.ui_382), ::back) { LogSettings(vm) { page = it } }
        SettingsPage.APP_LOG -> LogPage(vm, false, ::back)
        SettingsPage.NETWORK_LOG -> LogPage(vm, true, ::back)
        SettingsPage.CRASH -> CrashPage(::back)
        SettingsPage.ABOUT -> SettingsScaffold(uiText(R.string.ui_403), ::back) { AboutSettings(theme) }
    }
    }
}

/** Adapted from Sakura's settings hub. */
@Composable
private fun SettingsHub(root: @Composable (content: @Composable () -> Unit) -> Unit, vm: MangaViewModel, open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val categories by vm.categories.collectAsStateWithLifecycle()
    val categoryCount = categories.categories.count { !it.system }
    val enabled by vm.diagnostics.enabled.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val available by produceState<Int?>(null, downloads) { value = vm.availableDownloadCount(downloads) }
    @OptIn(ExperimentalMaterial3Api::class)
    root {
    Scaffold(topBar = { TopAppBar(title = { AppBarTitle(uiText(R.string.home_settings)) }, actions = {
        IconButton(onClick = { open(SettingsPage.SEARCH) }) { Icon(Icons.Default.Search, uiText(R.string.settings_search)) }
    }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle(uiText(R.string.ui_395))
            HubItem(Icons.Default.Palette, uiText(R.string.settings_appearance), uiText(R.string.port_appearance_hint)) { open(SettingsPage.APPEARANCE) }
            HubItem(Icons.AutoMirrored.Filled.Label, uiText(R.string.library_categories), uiText(R.string.settings_category_count, categoryCount)) { open(SettingsPage.LIBRARY) }
            Spacer(Modifier.height(8.dp))
            SectionTitle(uiText(R.string.ui_392))
            HubItem(Icons.AutoMirrored.Filled.MenuBook, uiText(R.string.reader_defaults), uiText(R.string.port_reader_hint)) { open(SettingsPage.READER) }
            HubItem(Icons.Default.Update, uiText(R.string.port_updates), uiText(R.string.port_updates_hint)) { open(SettingsPage.UPDATES) }
            HubItem(Icons.Default.Recommend, uiText(R.string.fuyu_recommendations), uiText(R.string.port_recommend_hint)) { open(SettingsPage.RECOMMENDATIONS) }
            HubItem(Icons.Default.AddToHomeScreen, uiText(R.string.shortcuts_title), uiText(R.string.shortcuts_hint)) { open(SettingsPage.SHORTCUTS) }
            Spacer(Modifier.height(8.dp))
            SectionTitle(uiText(R.string.ui_398))
            HubItem(Icons.Default.Wifi, uiText(R.string.network_title), uiText(R.string.port_network_hint)) { open(SettingsPage.NETWORK) }
            HubItem(Icons.Default.Storage, uiText(R.string.fuyu_storage), available?.let { uiText(R.string.port_downloaded_count, it) } ?: uiText(R.string.reading_storage_unknown)) { open(SettingsPage.STORAGE) }
            HubItem(Icons.Default.Download, uiText(R.string.fuyu_downloads), uiText(R.string.port_download_hint)) { open(SettingsPage.DOWNLOADS) }
            HubItem(Icons.Default.BarChart, uiText(R.string.port_stats), uiText(R.string.port_stats_hint)) { open(SettingsPage.STATS) }
            HubItem(Icons.Default.Backup, uiText(R.string.fuyu_backup), uiText(R.string.port_backup_hint)) { open(SettingsPage.BACKUP) }
            Spacer(Modifier.height(8.dp))
            SectionTitle(uiText(R.string.ui_400))
            HubItem(Icons.Default.Lock, uiText(R.string.fuyu_app_lock), uiText(R.string.fuyu_lock_hint)) { open(SettingsPage.LOCK) }
            HubItem(Icons.Default.BugReport, uiText(R.string.ui_382), uiText(if (enabled) R.string.ui_401 else R.string.ui_402)) { open(SettingsPage.LOGS) }
            Spacer(Modifier.height(8.dp))
            HubItem(Icons.Default.Info, uiText(R.string.ui_403), uiText(R.string.port_about_hint)) { open(SettingsPage.ABOUT) }
        }
    }
    }
}

@Composable
private fun HubItem(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(summary) },
        leadingContent = { SettingsIcon(icon) }, modifier = Modifier.clickable(onClick = onClick))
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))
}

@Composable
private fun ReaderSettings(vm: MangaViewModel, onHidden: () -> Unit) {
    val reader by vm.state.collectAsStateWithLifecycle()
    var modes by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_reader_mode)) }, supportingContent = { Text(modeLabel(reader.mode)) },
        leadingContent = { SettingsIcon(Icons.AutoMirrored.Filled.MenuBook) }, modifier = Modifier.settingsAnchor(R.string.fuyu_reader_mode).clickable { modes = true })
    SwitchRow(Icons.Default.Crop, uiText(R.string.manga_trim), null, reader.crop, true) { vm.toggleCrop() }
    ReaderOptionsSection(vm, onHidden)
    if (modes) dev.fuyu.app.ui.settings.SettingsRadioDialog(uiText(R.string.fuyu_reader_mode),
        listOf(uiText(R.string.kt_auto_mode)) + MangaReaderMode.entries.map(::modeLabel),
        if (vm.readerAutoMode()) 0 else MangaReaderMode.entries.indexOf(reader.mode) + 1,
        onDismiss = { modes = false }, onSelect = {
            if (it == 0) vm.setGlobalReaderAutoMode() else vm.setMode(MangaReaderMode.entries[it - 1])
        })
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(title) }, leadingContent = { SettingsIcon(icon, enabled) },
        supportingContent = if (subtitle == null) null else { { Text(subtitle) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier.settingsAnchor(title).clickable(enabled = enabled) { onChange(!checked) })
}

@Composable
private fun backupGroupLabel(group: BackupGroup): String = uiText(when (group) {
    BackupGroup.LIBRARY -> R.string.fuyu_backup_library
    BackupGroup.READING -> R.string.fuyu_backup_reading
    BackupGroup.EDITS -> R.string.fuyu_backup_edits
    BackupGroup.COVERS -> R.string.fuyu_backup_covers
    BackupGroup.SETTINGS -> R.string.fuyu_backup_settings
})

@Composable
private fun BackupSettings(vm: MangaViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var prepared by remember { mutableStateOf<Map<String, Map<String, Any>>?>(null) }
    var working by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(BackupGroup.entries.toSet()) }
    val checking by vm.checking.collectAsStateWithLifecycle()
    fun failure() { scope.launch { snackbar.showSnackbar(uiText(R.string.fuyu_operation_failed)) } }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            working = true
            try {
                withContext(Dispatchers.IO) {
                    val bytes = vm.backup.export(selection).toByteArray(Charsets.UTF_8)
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                snackbar.showSnackbar(uiText(R.string.fuyu_backup_saved))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure() }
            finally { working = false }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            working = true
            try {
                prepared = withContext(Dispatchers.IO) {
                    val output = ByteArrayOutputStream()
                    val coroutine = currentCoroutineContext()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use {
                        copyLimited(it, output, 64L * 1024 * 1024) { coroutine.isActive }
                    }
                    vm.backup.validate(output.toString("UTF-8"))
                }
                selection = prepared?.let { vm.backup.groups(it) }.orEmpty()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure() }
            finally { working = false }
        }
    }
    Text(uiText(R.string.port_backup_contents), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_backup_export)) }, supportingContent = { Text(uiText(R.string.port_backup_hint)) },
        leadingContent = { SettingsIcon(Icons.Default.FileUpload) },
        modifier = Modifier.clickable(enabled = !working) { selection = BackupGroup.entries.toSet(); exporting = true })
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_backup_import)) }, leadingContent = { SettingsIcon(Icons.Default.FileDownload) },
        modifier = Modifier.clickable(enabled = !working && !checking) { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
    PeriodicBackupSection(vm)
    if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
    SnackbarHost(snackbar)
    val data = prepared
    if (exporting || data != null) {
        val available = data?.let { vm.backup.groups(it) } ?: BackupGroup.entries.toSet()
        fun dismiss() { exporting = false; prepared = null }
        FuyuAlertDialog(onDismissRequest = { dismiss() },
            title = { Text(uiText(if (exporting) R.string.fuyu_backup_export else R.string.fuyu_backup_import)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!exporting) Text(uiText(R.string.fuyu_backup_replace), Modifier.padding(bottom = 8.dp))
                    available.forEach { group ->
                        val label = backupGroupLabel(group)
                        Row(Modifier.fillMaxWidth().clickable {
                            selection = if (group in selection) selection - group else selection + group
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = group in selection, onCheckedChange = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(enabled = selection.isNotEmpty(), onClick = {
                if (exporting) {
                    exporting = false
                    create.launch("Fuyu-backup.json")
                } else if (data != null) {
                    val filtered = data.filterKeys { key -> selection.any { group ->
                        vm.backup.groups(mapOf(key to data.getValue(key))).contains(group)
                    } }
                    prepared = null
                    scope.launch {
                        working = true
                        try {
                            withContext(Dispatchers.IO) { vm.backup.restore(filtered) }
                            vm.reloadReaderPreferences()
                            snackbar.showSnackbar(uiText(R.string.fuyu_backup_restored))
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failure() }
                        finally { working = false }
                    }
                }
            }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text(uiText(R.string.action_cancel)) } })
    }
}

@Composable
private fun LogSettings(vm: MangaViewModel, open: (SettingsPage) -> Unit) {
    val enabled by vm.diagnostics.enabled.collectAsStateWithLifecycle()
    val verbose by vm.diagnostics.verbose.collectAsStateWithLifecycle()
    val file by vm.diagnostics.fileEnabled.collectAsStateWithLifecycle()
    SettingsToggle(Icons.Default.BugReport, uiText(R.string.ui_383), uiText(R.string.port_log_enabled_hint), enabled,
        change = vm.diagnostics::setEnabled)
    SettingsToggle(Icons.Default.Subject, uiText(R.string.ui_385), uiText(R.string.port_verbose_hint), verbose, enabled,
        vm.diagnostics::setVerbose)
    SettingsToggle(Icons.Default.Save, uiText(R.string.port_file_logging), uiText(R.string.port_file_logging_hint), file, enabled,
        vm.diagnostics::setFileEnabled)
    HubItem(Icons.Default.Description, uiText(R.string.ui_389), uiText(R.string.fuyu_log_hint)) { open(SettingsPage.APP_LOG) }
    HubItem(Icons.Default.Wifi, uiText(R.string.fuyu_network_log), uiText(R.string.fuyu_network_log_hint)) { open(SettingsPage.NETWORK_LOG) }
    HubItem(Icons.Default.Warning, uiText(R.string.fuyu_crash_log), uiText(R.string.port_crash_hint)) { open(SettingsPage.CRASH) }
}

@Composable
private fun AboutSettings(theme: AppThemePrefs) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    Column(Modifier.padding(16.dp)) {
        val icon = remember(context) { runCatching { context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap() }.getOrNull() }
        val palette by theme.palette.collectAsStateWithLifecycle()
        if (palette == dev.fuyu.app.data.ThemePalette.DYNAMIC && android.os.Build.VERSION.SDK_INT >= 31) {
            Box(Modifier.padding(bottom = 8.dp).size(72.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.fuyu_monochrome), "Fuyu",
                    Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        } else if (icon != null) Image(icon, "Fuyu", Modifier.padding(bottom = 8.dp).size(72.dp))
        Text("Fuyu", style = MaterialTheme.typography.headlineMedium)
        Text(uiText(R.string.ui_452, version), style = MaterialTheme.typography.bodyMedium)
        Text(uiText(R.string.fuyu_about), Modifier.padding(top = 8.dp))
    }
    SectionTitle(uiText(R.string.ui_454))
    val credits = listOf(
        Triple("Kotatsu", R.string.port_credit_original_kotatsu, "https://github.com/KotatsuApp/Kotatsu"),
        Triple("Kotatsu-Redo", R.string.port_credit_kotatsu, "https://github.com/Kotatsu-Redo/Kotatsu-Redo"),
        Triple("kotatsu-parsers-redo", R.string.port_credit_kotatsu, "https://github.com/Kotatsu-Redo/kotatsu-parsers-redo"),
        Triple("Jetpack Compose, Material 3", R.string.port_credit_compose, "https://developer.android.com/compose"),
        Triple("Koin", R.string.port_credit_koin, "https://github.com/InsertKoinIO/koin"),
        Triple("Coil", R.string.port_credit_coil, "https://github.com/coil-kt/coil"),
        Triple("OkHttp", R.string.port_credit_okhttp, "https://github.com/square/okhttp"),
        Triple("Jsoup", R.string.port_credit_jsoup, "https://github.com/jhy/jsoup"),
    )
    credits.forEach { (name, description, link) ->
        Column(Modifier.clickable { runCatching { uri.openUri(link) } }.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(uiText(description), style = MaterialTheme.typography.bodySmall)
            Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    SectionTitle(uiText(R.string.ui_455))
    Text(uiText(R.string.fuyu_about_notice), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
}
