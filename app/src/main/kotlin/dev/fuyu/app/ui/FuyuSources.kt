// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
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
    val bitmap by produceState<android.graphics.Bitmap?>(null, source?.name, vm) {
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
            Image(model, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.fillMaxSize().padding(3.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun FuyuSources(vm: MangaViewModel, bottomBar: @Composable () -> Unit, onGlobalSearch: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_sources", 0) }
    var pinned by remember { mutableStateOf(prefs.getStringSet("pinned", emptySet()).orEmpty().toSet()) }
    var hidden by remember { mutableStateOf(prefs.getStringSet("hidden", emptySet()).orEmpty().toSet()) }
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var languages by rememberSaveable { mutableStateOf(false) }
    fun pin(source: ParserMangaSource) {
        pinned = if (source.name in pinned) pinned - source.name else pinned + source.name
        prefs.edit().putStringSet("pinned", pinned).apply()
    }
    val allLangs = remember(vm.sources) {
        vm.sources.groupBy { it.locale }.entries.sortedWith(compareBy({ sourceRank(it.key) }, { sourceLanguage(it.key) }))
    }
    val q = query.trim()
    val shown = remember(vm.sources, pinned, hidden, q) {
        vm.sources.filter { (it.name in pinned || it.locale !in hidden) &&
            (q.isEmpty() || it.title.contains(q, true) || it.name.contains(q, true) || sourceLanguage(it.locale).contains(q, true)) }
    }
    val favorites = shown.filter { it.name in pinned }.sortedBy { it.title.lowercase(Locale.ROOT) }
    val groups = shown.filterNot { it.name in pinned }.groupBy { it.locale }.entries
        .sortedWith(compareBy({ sourceRank(it.key) }, { sourceLanguage(it.key) }))
    fun open(source: ParserMangaSource) = vm.openSource(source)
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.home_sources)) }, actions = {
            IconButton(onClick = onGlobalSearch) { Icon(Icons.Default.Search, uiText(R.string.fuyu_global_search)) }
            IconButton(onClick = { languages = true }) { Icon(Icons.Default.FilterList, uiText(R.string.ui_296)) }
        })
    }, bottomBar = bottomBar) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                OutlinedTextField(query, { query = it }, singleLine = true,
                    label = { Text(uiText(R.string.ui_297)) }, modifier = Modifier.fillMaxWidth().padding(12.dp))
            }
            if (favorites.isNotEmpty()) item { SectionTitle(uiText(R.string.fuyu_pinned_sources, favorites.size)) }
            items(favorites, key = { "p:${it.name}" }) { source -> SourceRow(source, vm, true, { open(source) }, { pin(source) }) }
            item { SectionTitle(uiText(R.string.ui_304, groups.sumOf { it.value.size })) }
            if (hidden.isNotEmpty()) item {
                Text(uiText(R.string.ui_305, hidden.size), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
            }
            groups.forEach { (lang, list) ->
                val isOpen = q.isNotEmpty() || lang in expanded
                item(key = "lang:$lang") {
                    ListItem(headlineContent = { Text(sourceLanguage(lang), style = MaterialTheme.typography.titleMedium) },
                        supportingContent = { Text(uiText(R.string.ui_306, list.size)) },
                        trailingContent = { Icon(if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
                        modifier = Modifier.clickable {
                            expanded = ArrayList(if (lang in expanded) expanded - lang else expanded + lang)
                        })
                }
                if (isOpen) items(list, key = { "s:${it.name}" }) { source -> SourceRow(source, vm, false, { open(source) }, { pin(source) }) }
            }
        }
    }
    if (languages) {
        var draft by remember { mutableStateOf(hidden) }
        FuyuDialog(onDismissRequest = { languages = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Scaffold(topBar = {
                TopAppBar(title = { Text(uiText(R.string.ui_296)) },
                    navigationIcon = { IconButton(onClick = { languages = false }) { Icon(Icons.Default.Close, uiText(R.string.action_close)) } },
                    actions = { TextButton(onClick = {
                        hidden = draft; prefs.edit().putStringSet("hidden", hidden).apply(); languages = false
                    }) { Text(uiText(R.string.ui_162)) } })
            }) { pad ->
                LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                    items(allLangs, key = { it.key }) { (lang, sources) ->
                        Row(Modifier.fillMaxWidth().clickable { draft = if (lang in draft) draft - lang else draft + lang }
                            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = lang !in draft, onCheckedChange = null)
                            Text("${sourceLanguage(lang)} (${sources.size})", Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceRow(source: ParserMangaSource, vm: MangaViewModel, pinned: Boolean, onOpen: () -> Unit, onPin: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    val hasSettings = remember(source) { runCatching { vm.sourceConfigKeys(source).isNotEmpty() }.getOrDefault(false) }
    if (settings) SourceSettingsDialog(source, vm) { settings = false }
    ListItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(source.title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pinned) Icon(Icons.Default.PushPin, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            }
        },
        supportingContent = { Text(sourceLanguage(source.locale)) },
        leadingContent = { SourceIcon(source, vm) },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                DropdownMenu(menu, { menu = false }) {
                    if (hasSettings) DropdownMenuItem(
                        text = { Text(uiText(R.string.home_settings)) },
                        leadingIcon = { Icon(Icons.Default.Settings, null) },
                        onClick = { menu = false; settings = true },
                    )
                    DropdownMenuItem(text = { Text(uiText(if (pinned) R.string.category_unpin else R.string.category_pin)) },
                        leadingIcon = { Icon(Icons.Default.PushPin, null) }, onClick = { menu = false; onPin() })
                }
            }
        }, modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = onPin),
    )
}
