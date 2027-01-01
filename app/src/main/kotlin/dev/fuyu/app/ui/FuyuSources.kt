// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.util.Locale

internal fun sourceLanguage(code: String): String {
    if (code.isBlank() || code == "all") return "🌐"
    val locale = Locale.forLanguageTag(code.replace('_', '-'))
    return locale.getDisplayLanguage(locale).ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
}

internal fun sourceRank(code: String): Int = when (code.substringBefore('-').lowercase()) {
    "ru" -> 0
    "en" -> 1
    "" -> 2
    else -> 3
}

@Composable
internal fun SourceIcon(source: ParserMangaSource?, vm: MangaViewModel, modifier: Modifier = Modifier.size(40.dp)) {
    val enabled by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    val bitmap by produceState<android.graphics.Bitmap?>(null, source?.name, enabled) {
        value = null
        if (source != null) {
            try { value = vm.sourceIcon(source) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { value = null }
        }
    }
    Box(modifier.clip(RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            val model = remember(image) { image.asImageBitmap() }
            Image(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else Icon(Icons.Default.Public, null, Modifier.fillMaxSize().padding(3.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuSources(vm: MangaViewModel, root: @Composable (content: @Composable () -> Unit) -> Unit,
    onGlobalSearch: () -> Unit, onOpenWeb: (String) -> Unit = {},
    onOpenSourceWeb: (ParserMangaSource, String) -> Unit = { _, url -> onOpenWeb(url) }) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_sources", 0) }
    val enabled by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    val pending by vm.sourceSelection.pending.collectAsStateWithLifecycle()
    val ranked by vm.sourceSelection.rankLocally.collectAsStateWithLifecycle()
    var autoMirrors by remember { mutableStateOf(prefs.getBoolean("autoMirrors", true)) }
    var optionsMenu by remember { mutableStateOf(false) }
    val health by vm.sourceSelection.health.collectAsStateWithLifecycle()
    val publicScores by vm.publicSourceScores.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.refreshSourceScores() }
    val hot = remember(publicScores, vm.sources) {
        val locales = vm.sources.associate { it.name to it.locale }
        popularSources(publicScores.first, Locale.getDefault().language) { locales[it] }
    }
    val visibleLanguages by vm.sourceSelection.languages.collectAsStateWithLifecycle()
    var profiles by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var languages by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf<String?>(null) }
    var batchSource by rememberSaveable { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val searchList = rememberLazyListState()
    val q = query.trim()
    val domains by produceState<Map<String, String>>(emptyMap(), q) {
        value = if (q.contains('.')) withContext(Dispatchers.IO) {
            vm.sources.mapNotNull { source ->
                runCatching { source.name to vm.sourceDomain(source) }.getOrNull()
            }.toMap()
        } else emptyMap()
    }
    val sorted = remember(vm.sources, ranked, health, publicScores) {
        vm.sources.sortedWith(compareByDescending<ParserMangaSource> {
            val observation = health[it.name]
            if (ranked) sourceComposite(publicScores.first[it.name], localSourceScore(observation), publicScores.second,
                observations = observation?.let { it.successes + it.failures } ?: 0) else .5
        }
            .thenBy { it.title.lowercase(Locale.ROOT) })
    }
    val shown = remember(sorted, enabled, visibleLanguages, q, domains) {
        sorted.filter { source ->
            (source.name in enabled || source.locale in visibleLanguages) &&
                (q.isEmpty() || listOf(source.title, source.name, source.locale, sourceLanguage(source.locale), domains[source.name].orEmpty())
                    .any { it.contains(q, true) })
        }
    }
    val active = shown.filter { it.name in enabled }
    val groups = shown.filterNot { it.name in enabled }.groupBy { it.locale }.entries
        .sortedWith(compareBy({ sourceRank(it.key) }, { sourceLanguage(it.key) }))
    fun closeSearch() {
        focusManager.clearFocus()
        keyboard?.hide()
        searching = false
        query = ""
    }
    BackHandler(enabled = searching && settings == null && !languages) { closeSearch() }
    val settingSource = remember(settings) { vm.sources.find { it.name == settings } }
    batchSource?.let { name ->
        vm.sources.find { it.name == name }?.let { source ->
            BatchMigrationScreen(source, vm) { batchSource = null }
            return
        }
    }
    if (settingSource != null) {
        BackHandler { settings = null }
        SourceSettingsPage(settingSource, vm, { settings = null }, { onOpenSourceWeb(settingSource, it) })
        return
    }
    if (profiles) {
        BackHandler { profiles = false }
        SourceProfilesScreen(vm) { profiles = false }
        return
    }
    if (languages) {
        val closeLanguages = { languages = false }
        BackHandler(onBack = closeLanguages)
        var draft by remember { mutableStateOf(visibleLanguages) }
        Scaffold(topBar = {
            TopAppBar(title = { AppBarTitle(uiText(R.string.ui_296)) },
                navigationIcon = { IconButton(onClick = closeLanguages) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
                actions = { TextButton(onClick = { vm.sourceSelection.setLanguages(draft); languages = false }) { Text(uiText(R.string.ui_162)) } })
        }) { pad ->
            LazyColumn(Modifier.padding(pad)) {
                items(vm.sources.groupBy { it.locale }.entries.sortedBy { sourceRank(it.key) }, key = { it.key }) { (lang, sources) ->
                    Row(Modifier.fillMaxWidth().clickable { draft = if (lang in draft) draft - lang else draft + lang }
                        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(lang in draft, null)
                        Text("${sourceLanguage(lang)} (${sources.size})", Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
        return
    }
    root {
        Scaffold(topBar = {
            TopAppBar(
                title = { if (searching) ToolbarSearch(query, { query = it.take(128) }, uiText(R.string.ui_297)) else AppBarTitle(uiText(R.string.home_sources)) },
                navigationIcon = { if (searching) IconButton(onClick = ::closeSearch) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
                actions = {
                    if (searching) {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) }
                    } else {
                        IconButton(onClick = { searching = true }, modifier = Modifier.testTag("sources-search")) { Icon(Icons.Default.Search, uiText(R.string.ui_297)) }
                        IconButton(onClick = { languages = true }) { Icon(Icons.Default.FilterList, uiText(R.string.ui_296)) }
                        Box {
                            IconButton(onClick = { optionsMenu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.home_settings)) }
                            FuyuDropdownMenu(expanded = optionsMenu, onDismissRequest = { optionsMenu = false }) {
                                val suggest by vm.newSources.enabled.collectAsStateWithLifecycle()
                                DropdownMenuItem(text = { Text(uiText(R.string.new_sources_suggest)) },
                                    trailingIcon = { Switch(suggest, onCheckedChange = null) },
                                    onClick = { vm.newSources.setEnabled(!suggest); optionsMenu = false })
                                DropdownMenuItem(text = { Text(uiText(R.string.fuyu_source_profiles)) },
                                    onClick = { profiles = true; optionsMenu = false })
                                DropdownMenuItem(text = { Text(uiText(R.string.kt_rank_sources)) },
                                    trailingIcon = { Switch(ranked, null) },
                                    onClick = { vm.sourceSelection.setRankLocally(!ranked); optionsMenu = false })
                                DropdownMenuItem(text = { Text(uiText(R.string.kt_auto_mirrors)) },
                                    trailingIcon = { Switch(autoMirrors, null) },
                                    onClick = {
                                        autoMirrors = !autoMirrors
                                        prefs.edit().putBoolean("autoMirrors", autoMirrors).apply()
                                        optionsMenu = false
                                    })
                            }
                        }
                    }
                },
            )
        }) { pad ->
            LazyColumn(state = if (searching) searchList else list, modifier = Modifier.padding(pad).fillMaxSize()) {
                if (pending.isNotEmpty() && !searching) item {
                    Column(Modifier.padding(16.dp)) {
                        Text(uiText(R.string.kt_pending_sources, pending.size))
                        Row {
                            TextButton(onClick = { vm.sourceSelection.resolvePinned(true) }) { Text(uiText(R.string.action_apply)) }
                            TextButton(onClick = { vm.sourceSelection.resolvePinned(false) }) { Text(uiText(R.string.action_cancel)) }
                        }
                    }
                }
                item { SectionTitle(uiText(R.string.kt_enabled_sources, active.size)) }
                items(active, key = { "enabled:" + it.name }) { source ->
                    SourceRow(source, vm, true, { vm.openSource(source) }, { settings = source.name }, { batchSource = source.name },
                        publicScores.first[source.name], source.name in hot)
                }
                item { SectionTitle(uiText(R.string.source_language_groups, groups.sumOf { it.value.size })) }
                groups.forEach { (lang, sources) ->
                    val open = q.isNotEmpty() || lang in expanded
                    item(key = "lang:$lang") {
                        ListItem(headlineContent = { Text(sourceLanguage(lang)) },
                            supportingContent = { Text(uiText(R.string.ui_306, sources.size)) },
                            trailingContent = { Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
                            modifier = Modifier.clickable { expanded = ArrayList(if (lang in expanded) expanded - lang else expanded + lang) })
                    }
                    if (open) items(sources, key = { "source:" + it.name }) { source ->
                        SourceRow(source, vm, false, { settings = source.name }, { settings = source.name }, { batchSource = source.name },
                            publicScores.first[source.name], source.name in hot)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(source: ParserMangaSource, vm: MangaViewModel, enabled: Boolean, onOpen: () -> Unit,
    onSettings: () -> Unit, onMigrate: () -> Unit, score: SourceScore?, hot: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    ListItem(headlineContent = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(source.title, Modifier.weight(1f, fill = false))
            if (hot) Icon(Icons.Default.LocalFireDepartment, uiText(R.string.source_popular), Modifier.padding(start = 4.dp).size(18.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
    }, supportingContent = {
        val stability = score?.takeIf { it.proven }?.let { (it.stability * 100).toInt() }
        Text(sourceLanguage(source.locale) + if (stability != null) " · " + uiText(R.string.source_stability, stability) else "")
    },
        leadingContent = { SourceIcon(source, vm) }, trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = enabled, onCheckedChange = { vm.enableSource(source.name, it) })
                IconButton(onClick = onSettings, modifier = Modifier.testTag("source-settings:${source.name}")) { Icon(Icons.Default.Settings, uiText(R.string.home_settings)) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                    FuyuDropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(uiText(R.string.pin_shortcut)) }, onClick = {
                            menu = false
                            scope.launch { shortcutFeedback(context, vm.pinSource(source)) }
                        })
                        DropdownMenuItem(text = { Text(uiText(R.string.batch_migration)) }, onClick = { menu = false; onMigrate() })
                    }
                }
            }
        }, modifier = Modifier.clickable(onClick = onOpen))
}
