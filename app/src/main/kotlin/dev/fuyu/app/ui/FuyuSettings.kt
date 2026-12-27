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

private enum class SettingsPage { HUB, APPEARANCE, LIBRARY, READER, UPDATES, RECOMMENDATIONS, NETWORK, STORAGE, DOWNLOADS, STATS, BACKUP, LOGS, APP_LOG, NETWORK_LOG, CRASH, ABOUT }

@Composable
internal fun FuyuSettings(theme: AppThemePrefs, vm: MangaViewModel, root: @Composable (content: @Composable () -> Unit) -> Unit,
    onShowOnboarding: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.HUB) }
    fun back() {
        page = when (page) {
            SettingsPage.APP_LOG, SettingsPage.NETWORK_LOG, SettingsPage.CRASH -> SettingsPage.LOGS
            else -> SettingsPage.HUB
        }
    }
    BackHandler(enabled = page != SettingsPage.HUB) { back() }
    when (page) {
        SettingsPage.HUB -> SettingsHub(root, vm, onShowOnboarding) { page = it }
        SettingsPage.LIBRARY -> CategoryManageScreen(vm) { back() }
        SettingsPage.APPEARANCE -> SettingsScaffold(uiText(R.string.settings_appearance), ::back) { AppearanceSection(theme) }
        SettingsPage.READER -> SettingsScaffold(uiText(R.string.reader_defaults), ::back) { ReaderSettings(vm) }
        SettingsPage.UPDATES -> UpdateSettingsPage(vm, ::back)
        SettingsPage.RECOMMENDATIONS -> RecommendationSettings(vm, ::back)
        SettingsPage.NETWORK -> SettingsScaffold(uiText(R.string.network_title), ::back) { FuyuNetworkSettings() }
        SettingsPage.DOWNLOADS -> FuyuDownloads(vm, ::back)
        SettingsPage.STORAGE -> SettingsScaffold(uiText(R.string.fuyu_storage), ::back) { StorageSettings(vm) }
        SettingsPage.STATS -> SettingsScaffold(uiText(R.string.fuyu_statistics), ::back) { StatisticsSettings(vm) }
        SettingsPage.BACKUP -> SettingsScaffold(uiText(R.string.fuyu_backup), ::back) { BackupSettings(vm) }
        SettingsPage.LOGS -> SettingsScaffold(uiText(R.string.ui_382), ::back) { LogSettings(vm) { page = it } }
        SettingsPage.APP_LOG -> LogPage(vm, false, ::back)
        SettingsPage.NETWORK_LOG -> LogPage(vm, true, ::back)
        SettingsPage.CRASH -> CrashPage(::back)
        SettingsPage.ABOUT -> SettingsScaffold(uiText(R.string.ui_403), ::back) { AboutSettings() }
    }
}

/** Adapted from Sakura's settings hub. */
@Composable
private fun SettingsHub(root: @Composable (content: @Composable () -> Unit) -> Unit, vm: MangaViewModel, onShowOnboarding: () -> Unit, open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val categories by vm.categories.collectAsStateWithLifecycle()
    val categoryCount = categories.categories.count { !it.system }
    val enabled = remember(context) { context.getSharedPreferences("fuyu_diagnostics", 0).getBoolean("enabled", true) }
    @OptIn(ExperimentalMaterial3Api::class)
    root {
    Scaffold(topBar = { TopAppBar(title = { Text(uiText(R.string.home_settings)) }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            HubItem(Icons.Default.Tune, uiText(R.string.onboarding_title), uiText(R.string.onboarding_summary), onShowOnboarding)
            SectionTitle(uiText(R.string.ui_395))
            HubItem(Icons.Default.Palette, uiText(R.string.settings_appearance), uiText(R.string.settings_appearance_summary)) { open(SettingsPage.APPEARANCE) }
            HubItem(Icons.AutoMirrored.Filled.Label, uiText(R.string.library_categories), uiText(R.string.settings_category_count, categoryCount)) { open(SettingsPage.LIBRARY) }
            Spacer(Modifier.height(8.dp))
            SectionTitle(uiText(R.string.ui_392))
            HubItem(Icons.AutoMirrored.Filled.MenuBook, uiText(R.string.reader_defaults), uiText(R.string.settings_reader_summary)) { open(SettingsPage.READER) }
            HubItem(Icons.Default.Update, uiText(R.string.update_settings), uiText(R.string.update_schedule)) { open(SettingsPage.UPDATES) }
            HubItem(Icons.Default.Newspaper, uiText(R.string.fuyu_recommendations), uiText(R.string.settings_recommendation_summary)) { open(SettingsPage.RECOMMENDATIONS) }
            Spacer(Modifier.height(8.dp))
            SectionTitle(uiText(R.string.ui_398))
            HubItem(Icons.Default.Wifi, uiText(R.string.network_title), uiText(R.string.settings_network_summary)) { open(SettingsPage.NETWORK) }
            HubItem(Icons.Default.Storage, uiText(R.string.fuyu_storage), uiText(R.string.fuyu_storage_summary)) { open(SettingsPage.STORAGE) }
            HubItem(Icons.Default.Download, uiText(R.string.fuyu_downloads), uiText(R.string.fuyu_downloads_summary)) { open(SettingsPage.DOWNLOADS) }
            HubItem(Icons.Default.BarChart, uiText(R.string.fuyu_statistics), uiText(R.string.fuyu_stats_summary)) { open(SettingsPage.STATS) }
            HubItem(Icons.Default.Backup, uiText(R.string.fuyu_backup), uiText(R.string.fuyu_backup_summary)) { open(SettingsPage.BACKUP) }
            Spacer(Modifier.height(8.dp))
            SectionTitle(uiText(R.string.ui_400))
            HubItem(Icons.Default.BugReport, uiText(R.string.ui_382), uiText(if (enabled) R.string.ui_401 else R.string.ui_402)) { open(SettingsPage.LOGS) }
            Spacer(Modifier.height(8.dp))
            HubItem(Icons.Default.Info, uiText(R.string.ui_403), uiText(R.string.ui_404)) { open(SettingsPage.ABOUT) }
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
private fun ReaderSettings(vm: MangaViewModel) {
    val reader by vm.state.collectAsStateWithLifecycle()
    var modes by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_reader_mode)) }, supportingContent = { Text(modeLabel(reader.mode)) },
        leadingContent = { SettingsIcon(Icons.AutoMirrored.Filled.MenuBook) }, modifier = Modifier.clickable { modes = true })
    SwitchRow(Icons.Default.Crop, uiText(R.string.manga_trim), null, reader.crop, true) { vm.toggleCrop() }
    ReaderOptionsSection(vm)
    if (modes) dev.fuyu.app.ui.settings.SettingsRadioDialog(uiText(R.string.fuyu_reader_mode),
        MangaReaderMode.entries.map(::modeLabel), MangaReaderMode.entries.indexOf(reader.mode),
        onDismiss = { modes = false }, onSelect = { vm.setMode(MangaReaderMode.entries[it]) })
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(title) }, leadingContent = { SettingsIcon(icon, enabled) },
        supportingContent = if (subtitle == null) null else { { Text(subtitle) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) })
}

@Composable
private fun StorageSettings(vm: MangaViewModel) {
    var refresh by remember { mutableIntStateOf(0) }
    val size by produceState<Long?>(null, refresh) { value = vm.cacheSize() }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val moving by vm.movingDownloads.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var tree by remember { mutableStateOf(vm.downloadStorage()) }
    var moveConfirm by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { vm.setDownloadStorage(uri) }
                tree = vm.downloadStorage()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { snackbar.showSnackbar(uiText(R.string.fuyu_operation_failed)) }
        }
    }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    ListItem(headlineContent = { Text(uiText(R.string.storage_location)) },
        supportingContent = { Text(tree?.let { runCatching { android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(it)) }.getOrNull() }
            ?: uiText(R.string.storage_internal)) },
        modifier = Modifier.clickable(enabled = !moving) { picker.launch(null) })
    if (tree != null) TextButton(onClick = {
        vm.setDownloadStorage(null); tree = null
    }, enabled = !moving, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.storage_internal)) }
    Text(uiText(R.string.storage_future_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { moveConfirm = true }, enabled = !moving && tasks.isEmpty() && downloads.isNotEmpty(),
        modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.storage_move)) }
    if (moving) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (moveConfirm) FuyuAlertDialog(onDismissRequest = { moveConfirm = false },
        title = { Text(uiText(R.string.storage_move)) }, text = { Text(uiText(R.string.storage_move_hint)) },
        confirmButton = { TextButton(onClick = { moveConfirm = false; vm.moveDownloads() }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = { moveConfirm = false }) { Text(uiText(R.string.action_cancel)) } })
    val downloadBytes = downloads.sumOf { it.bytes }
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_downloads)) },
        supportingContent = { Text(android.text.format.Formatter.formatFileSize(LocalContext.current, downloadBytes)) },
        leadingContent = { SettingsIcon(Icons.Default.Download) })
    DownloadInventory(vm)
    SectionTitle(uiText(R.string.fuyu_cache))
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_cache)) },
        supportingContent = { Text(size?.let { android.text.format.Formatter.formatFileSize(LocalContext.current, it) } ?: "…") },
        leadingContent = { SettingsIcon(Icons.Default.Storage) })
    TextButton(onClick = { confirm = true }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.fuyu_clear_cache)) }
    if (confirm) FuyuAlertDialog(onDismissRequest = { confirm = false }, title = { Text(uiText(R.string.fuyu_clear_cache)) },
        text = { Text(uiText(R.string.fuyu_cache_hint)) },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch {
                try { vm.clearCache(); refresh++ }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { snackbar.showSnackbar(uiText(R.string.fuyu_operation_failed)) }
            }
        }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.action_cancel)) } })
    SnackbarHost(snackbar)
}

@Composable
private fun StatisticsSettings(vm: MangaViewModel) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val stats by vm.readingStats.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableIntStateOf(1) }
    var clear by remember { mutableStateOf(false) }
    val today = java.time.LocalDate.now()
    val from = when (period) { 0 -> today; 1 -> today.minusDays(6); 2 -> today.minusDays(29); else -> java.time.LocalDate.MIN }
    val filtered = remember(stats, from) { stats.filter { runCatching { !java.time.LocalDate.parse(it.day).isBefore(from) }.getOrDefault(false) } }
    fun duration(ms: Long) = android.text.format.DateUtils.formatElapsedTime(ms / 1000)
    SectionTitle(uiText(R.string.fuyu_stats_total))
    StatRow(R.string.fuyu_stats_library, entries.count { it.favorite })
    StatRow(R.string.fuyu_stats_titles, entries.count { it.lastRead > 0 })
    StatRow(R.string.fuyu_stats_chapters, entries.sumOf { it.completedChapters.size })
    SectionTitle(uiText(R.string.stats_reading_time))
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(R.string.stats_today, R.string.stats_week, R.string.stats_month, R.string.stats_all).forEachIndexed { index, label ->
            FilterChip(selected = period == index, onClick = { period = index }, label = { Text(uiText(label)) })
        }
    }
    ListItem(headlineContent = { Text(uiText(R.string.stats_reading_time)) }, trailingContent = { Text(duration(filtered.sumOf { it.millis })) })
    StatRow(R.string.fuyu_stats_chapters, filtered.sumOf { it.chapters })
    val days = filtered.groupBy { it.day }.mapValues { it.value.sumOf { s -> s.millis } }.toSortedMap(reverseOrder())
    val max = days.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    SectionTitle(uiText(R.string.stats_calendar))
    days.forEach { (day, millis) ->
        Column {
            ListItem(headlineContent = { Text(day) }, trailingContent = { Text(duration(millis)) })
            LinearProgressIndicator(progress = { millis.toFloat() / max }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
    }
    SectionTitle(uiText(R.string.stats_by_title))
    filtered.groupBy { it.key }.values.sortedByDescending { group -> group.sumOf { it.millis } }.forEach { group ->
        ListItem(headlineContent = { Text(group.first().title) }, trailingContent = { Text(duration(group.sumOf { it.millis })) })
    }
    TextButton(onClick = { clear = true }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.stats_clear)) }
    if (clear) FuyuAlertDialog(onDismissRequest = { clear = false }, title = { Text(uiText(R.string.stats_clear)) },
        confirmButton = { TextButton(onClick = { vm.clearReadingStats(); clear = false }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text(uiText(R.string.action_cancel)) } })
}

@Composable
private fun StatRow(label: Int, count: Int) {
    ListItem(headlineContent = { Text(uiText(label)) }, trailingContent = { Text(count.toString()) })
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
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_backup_export)) }, supportingContent = { Text(uiText(R.string.fuyu_backup_summary)) },
        leadingContent = { SettingsIcon(Icons.Default.FileUpload) },
        modifier = Modifier.clickable(enabled = !working) { selection = BackupGroup.entries.toSet(); exporting = true })
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_backup_import)) }, leadingContent = { SettingsIcon(Icons.Default.FileDownload) },
        modifier = Modifier.clickable(enabled = !working && !checking) { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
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
    SwitchRow(Icons.Default.BugReport, uiText(R.string.ui_383), uiText(R.string.fuyu_log_hint), enabled, true, vm.diagnostics::setEnabled)
    SwitchRow(Icons.Default.Subject, uiText(R.string.ui_385), null, verbose, enabled, vm.diagnostics::setVerbose)
    HubItem(Icons.Default.Description, uiText(R.string.ui_389), uiText(R.string.fuyu_log_hint)) { open(SettingsPage.APP_LOG) }
    HubItem(Icons.Default.Wifi, uiText(R.string.fuyu_network_log), uiText(R.string.fuyu_network_log_hint)) { open(SettingsPage.NETWORK_LOG) }
    HubItem(Icons.Default.Warning, uiText(R.string.fuyu_crash_log), "") { open(SettingsPage.CRASH) }
}

@Composable
private fun LogPage(vm: MangaViewModel, network: Boolean, back: () -> Unit) {
    val entries by vm.diagnostics.entries.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val filtered = entries.filter { it.network == network }
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) {
                val text = filtered.joinToString("\n") { "${Date(it.time)} ${sanitizeDiagnostic(it.message)}" }
                runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } }
            }
        }
    }
    SettingsScaffold(uiText(if (network) R.string.fuyu_network_log else R.string.ui_389), back) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = {
                val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                manager.setPrimaryClip(android.content.ClipData.newPlainText("Fuyu", filtered.joinToString("\n") { "${Date(it.time)} ${sanitizeDiagnostic(it.message)}" }))
            }) { Text(uiText(R.string.ui_093)) }
            TextButton(onClick = { export.launch(if (network) "Fuyu-network.log" else "Fuyu-app.log") }) { Text(uiText(R.string.log_export)) }
            TextButton(onClick = { vm.diagnostics.clear(network) }) { Text(uiText(R.string.ui_094)) }
        }
        SelectionContainer {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (filtered.isEmpty()) Text(uiText(R.string.fuyu_log_empty))
                filtered.forEach { Text("${DateFormat.getDateTimeInstance().format(Date(it.time))} · ${it.message}", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun CrashPage(back: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_crash", 0) }
    var crash by remember { mutableStateOf(prefs.getString("last", null)) }
    SettingsScaffold(uiText(R.string.fuyu_crash_log), back) {
        if (crash == null) Text(uiText(R.string.fuyu_log_empty), Modifier.padding(16.dp))
        else {
            TextButton(onClick = { prefs.edit().remove("last").apply(); crash = null }) { Text(uiText(R.string.ui_094)) }
            SelectionContainer { Text(crash.orEmpty(), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun AboutSettings() {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    val icon = remember(context) { runCatching { context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap() }.getOrNull() }
    Column(Modifier.padding(16.dp)) {
        if (icon != null) Image(icon, "Fuyu", Modifier.size(72.dp))
        Text("Fuyu", style = MaterialTheme.typography.headlineMedium)
        Text(uiText(R.string.ui_452, version), style = MaterialTheme.typography.bodyMedium)
        Text(uiText(R.string.fuyu_about), Modifier.padding(top = 8.dp))
    }
    SectionTitle(uiText(R.string.ui_454))
    listOf("Sakura" to "https://github.com/dodoko-yuria/Sakura",
        "Kotatsu-Redo" to "https://github.com/Kotatsu-Redo/Kotatsu-Redo",
        "Jetpack Compose, Material 3, Koin, Coil, OkHttp, Jsoup" to "").forEach { (name, link) ->
        Column(Modifier.then(if (link.isNotEmpty()) Modifier.clickable { uri.openUri(link) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            if (link.isNotEmpty()) Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    SectionTitle(uiText(R.string.ui_455))
    Text(uiText(R.string.fuyu_about_notice), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
}
