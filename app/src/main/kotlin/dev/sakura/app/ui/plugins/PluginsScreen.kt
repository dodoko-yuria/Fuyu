package dev.sakura.app.ui.plugins

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Login
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.sakura.plugin.PluginIndexEntry
import org.koin.androidx.compose.koinViewModel
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.SakuraDialog

/** «Источники»: установленные сверху, остальные по языкам (раскрываются по нажатию), языки можно скрыть. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PluginsScreen(
    onOpen: (String) -> Unit,
    onLogin: (String, String) -> Unit,
    onManga: (() -> Unit)? = null,
    vm: PluginsViewModel = koinViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val hidden by vm.hiddenLangs.collectAsStateWithLifecycle()
    val pinned by vm.pinned.collectAsStateWithLifecycle()
    val installedOrder = remember(s.installed, pinned) { s.installed.sortedBy { it.id !in pinned } }
    val withSettings by vm.withSettings.collectAsStateWithLifecycle()
    val settingsDialog by vm.settingsDialog.collectAsStateWithLifecycle()
    LaunchedEffect(s.installed) { vm.refreshSettingsFlags() }
    val q = s.query.trim()
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var showLangs by remember { mutableStateOf(false) }
    var showRepos by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<dev.sakura.plugin.PluginIndexEntry?>(null) }
    val repositories by vm.repositories.collectAsStateWithLifecycle()
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFile(uri)
    }

    val installedIds = remember(s.installed) { s.installed.map { it.id }.toSet() }
    /** Все языки каталога с числом источников — для диалога скрытия. */
    val allLangs = remember(s.available) {
        s.available.groupBy { it.langName() }.map { it.key to it.value.size }
            .sortedWith(compareBy({ langRank(it.first) }, { it.first.lowercase() }))
    }
    val groups = remember(s.available, installedIds, hidden, q) {
        s.available
            .filter {
                it.id !in installedIds && it.langName() !in hidden &&
                    (q.isEmpty() || it.name.contains(q, true) || it.langName().contains(q, true))
            }
            .groupBy { it.langName() }
            .toList()
            .sortedWith(compareBy({ langRank(it.first) }, { it.first.lowercase() }))
    }
    val shownCount = groups.sumOf { it.second.size }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiText(R.string.ui_292)) },
                actions = {
                    Box {
                        IconButton(onClick = { addMenu = true }) { Icon(Icons.Default.Add, uiText(R.string.ui_293)) }
                        DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.ui_294)) },
                                onClick = { addMenu = false; showRepos = true },
                            )
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.ui_295)) },
                                onClick = { addMenu = false; filePicker.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                    IconButton(onClick = { showLangs = true }) { Icon(Icons.Default.FilterList, uiText(R.string.ui_296)) }
                    IconButton(onClick = { vm.refresh() }) { Icon(Icons.Default.Refresh, uiText(R.string.ui_171)) }
                },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                OutlinedTextField(
                    value = s.query,
                    onValueChange = vm::setQuery,
                    label = { Text(uiText(R.string.ui_297)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
            if (onManga != null) item {
                ListItem(
                    headlineContent = { Text(uiText(R.string.manga_sources)) },
                    supportingContent = { Text(uiText(R.string.manga_sources_description)) },
                    modifier = Modifier.clickable(onClick = onManga),
                )
            }
            if (s.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            s.error?.let { e ->
                item { Text(e, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(uiText(R.string.ui_298, s.installed.size)) }
                    if (s.updates.isNotEmpty()) TextButton(onClick = vm::updateAll, enabled = s.installing.isEmpty() && !s.loading) { Text(uiText(R.string.source_update_all)) }
                }
            }
            if (s.installed.isEmpty()) {
                item {
                    if (repositories.isEmpty()) {
                        // Источников «из коробки» нет: сначала подключаем репозиторий или файл плагина.
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            Text(uiText(R.string.ui_299))
                            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { showRepos = true }) { Text(uiText(R.string.ui_300)) }
                                SakuraTonalButton(onClick = { filePicker.launch(arrayOf("*/*")) }) { Text(uiText(R.string.ui_301)) }
                            }
                        }
                    } else {
                        Text(uiText(R.string.ui_302), modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
            items(installedOrder, key = { "i:" + it.id }) { e ->
                var menu by remember { mutableStateOf(false) }
                val update = s.updates[e.id]
                ListItem(
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(e.name, Modifier.weight(1f, fill = false))
                            if (e.id in pinned) Icon(Icons.Default.PushPin, uiText(R.string.source_unpin), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    },
                    supportingContent = { Text("${displayLang(e.langName())} · v${e.version}" + (update?.let { " → v${it.version}" } ?: "")) },
                    leadingContent = { SourceIcon(e) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (e.id in s.installing) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            else Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(leadingIcon = { Icon(Icons.Default.PushPin, null) }, text = { Text(uiText(if (e.id in pinned) R.string.source_unpin else R.string.source_pin)) }, onClick = { menu = false; vm.togglePin(e.id) })
                                    if (update != null) DropdownMenuItem(leadingIcon = { Icon(Icons.Default.Refresh, null) }, text = { Text(uiText(R.string.source_update)) }, enabled = s.installing.isEmpty() && !s.loading, onClick = { menu = false; vm.install(update) })
                                    if (e.site.startsWith("https://")) DropdownMenuItem(leadingIcon = { Icon(Icons.Default.Login, null) }, text = { Text(uiText(R.string.source_login)) }, onClick = { menu = false; onLogin(e.id, e.site) })
                                    if (e.id in withSettings) DropdownMenuItem(leadingIcon = { Icon(Icons.Default.Settings, null) }, text = { Text(uiText(R.string.ui_303)) }, onClick = { menu = false; vm.openSettings(e) })
                                    DropdownMenuItem(leadingIcon = { Icon(Icons.Default.Delete, null) }, text = { Text(uiText(R.string.ui_213)) }, enabled = s.installing.isEmpty() && !s.loading, onClick = { menu = false; removing = e })
                                }
                            }
                        }
                    },
                    modifier = Modifier.combinedClickable(onClick = { onOpen(e.id) }, onLongClick = { vm.togglePin(e.id) }),
                )
            }

            item { SectionTitle(uiText(R.string.ui_304, shownCount)) }
            if (hidden.isNotEmpty()) {
                item {
                    Text(
                        uiText(R.string.ui_305, hidden.size),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            groups.forEach { (lang, list) ->
                // Во время поиска языки раскрыты сами, чтобы найденное было видно.
                val open = q.isNotEmpty() || lang in expanded
                item(key = "lang:$lang") {
                    ListItem(
                        headlineContent = { Text(displayLang(lang), style = MaterialTheme.typography.titleMedium) },
                        supportingContent = { Text(uiText(R.string.ui_306, list.size)) },
                        trailingContent = { Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
                        modifier = Modifier.clickable { expanded = if (lang in expanded) expanded - lang else expanded + lang },
                    )
                }
                if (open) {
                    items(list, key = { "a:" + it.id }) { e ->
                        ListItem(
                            headlineContent = { Text(e.name) },
                            supportingContent = { Text("v${e.version}") },
                            leadingContent = { SourceIcon(e) },
                            trailingContent = {
                                if (e.id in s.installing) {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                } else {
                                    IconButton(onClick = { vm.install(e) }) { Icon(Icons.Default.Add, uiText(R.string.ui_307)) }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    removing?.let { source ->
        SakuraAlertDialog(onDismissRequest = { removing = null }, title = { Text(uiText(R.string.ui_213)) },
            text = { Text(uiText(R.string.source_delete_confirm, source.name)) },
            confirmButton = { TextButton(enabled = s.installing.isEmpty() && !s.loading, onClick = { removing = null; vm.uninstall(source.id) }) { Text(uiText(R.string.library_action_ok)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(uiText(R.string.ui_103)) } })
    }

    settingsDialog?.let { d ->
        // Значения правятся локально и сохраняются кнопкой: после сохранения плагин перезапускается.
        val edited = remember(d) { mutableStateMapOf<String, Any?>().apply { d.items.forEach { put(it.setting.key, it.value) } } }
        SakuraAlertDialog(
            onDismissRequest = vm::closeSettings,
            title = { Text(uiText(R.string.ui_308, d.pluginName)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    d.items.forEach { item ->
                        val st = item.setting
                        when (st.type) {
                            "Text" -> OutlinedTextField(
                                value = edited[st.key] as? String ?: "",
                                onValueChange = { edited[st.key] = it },
                                label = { Text(st.label, maxLines = 3) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            "Select" -> Column {
                                Text(st.label, style = MaterialTheme.typography.bodyMedium)
                                val current = edited[st.key] as? String ?: st.defaultValue
                                st.options.forEach { (label, value) ->
                                    dev.sakura.app.ui.settings.SettingsRadioRow(label, selected = current == value) {
                                        edited[st.key] = value
                                    }
                                }
                            }
                            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(st.label, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = edited[st.key] as? Boolean ?: false,
                                    onCheckedChange = { edited[st.key] = it },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.saveSettings(edited.toMap()) }) { Text(uiText(R.string.ui_233)) } },
            dismissButton = { TextButton(onClick = vm::closeSettings) { Text(uiText(R.string.ui_103)) } },
        )
    }

    if (showRepos) {
        var url by remember { mutableStateOf("") }
        SakuraAlertDialog(
            onDismissRequest = { showRepos = false },
            title = { Text(uiText(R.string.ui_309)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (repositories.isEmpty()) Text(uiText(R.string.ui_310), style = MaterialTheme.typography.bodyMedium)
                    repositories.forEach { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { vm.removeRepo(r) }) { Icon(Icons.Default.Delete, uiText(R.string.ui_311)) }
                        }
                    }
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text(uiText(R.string.ui_312)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                    Button(
                        onClick = { vm.addRepo(url); url = "" },
                        enabled = url.isNotBlank(),
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(uiText(R.string.ui_232)) }
                }
            },
            confirmButton = { TextButton(onClick = { showRepos = false }) { Text(uiText(R.string.ui_162)) } },
        )
    }

    if (showLangs) {
        // Полноэкранное окно: в списке много языков, в маленьком диалоге они не помещались.
        SakuraDialog(
            onDismissRequest = { showLangs = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(uiText(R.string.ui_296)) },
                            navigationIcon = { IconButton(onClick = { showLangs = false }) { Icon(Icons.Default.Close, uiText(R.string.ui_131)) } },
                            actions = { TextButton(onClick = { showLangs = false }) { Text(uiText(R.string.ui_162)) } },
                        )
                    },
                ) { pad ->
                    Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
                        allLangs.forEach { (lang, count) ->
                            val visible = lang !in hidden
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.setLangHidden(lang, hidden = visible) }
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = visible, onCheckedChange = null)
                                Text("${displayLang(lang)} ($count)", modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 14.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceIcon(e: PluginIndexEntry) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (e.iconUrl != null) {
            AsyncImage(model = e.iconUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
        } else {
            Text(e.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}
