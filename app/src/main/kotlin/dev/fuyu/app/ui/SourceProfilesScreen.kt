// SPDX-License-Identifier: GPL-3.0-only
// Source preset editing follows Kotatsu-Redo SourcePresetsRepository.
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.SourceProfile
import dev.fuyu.app.uiText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourceProfilesScreen(vm: MangaViewModel, onBack: () -> Unit) {
    val selection = vm.sourceSelection
    val profiles by selection.profiles.collectAsStateWithLifecycle()
    val active by selection.activeProfile.collectAsStateWithLifecycle()
    val enabled by selection.enabled.collectAsStateWithLifecycle()
    val languages by selection.languages.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SourceProfile?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    val draft = editing
    if (draft != null) {
        BackHandler { editing = null }
        SourceProfileEditor(vm, draft, onBack = { editing = null }, onSave = {
            selection.saveProfile(it.id.takeUnless { id -> id == "new" }, it.name, it.languages, it.sources)
            editing = null
        })
        return
    }
    Scaffold(topBar = {
        TopAppBar(title = { WinterBarTitle(uiText(R.string.fuyu_source_profiles)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        })
    }, floatingActionButton = {
        FloatingActionButton(onClick = { editing = SourceProfile("new", "", languages, enabled) }) {
            Icon(Icons.Default.Add, uiText(R.string.fuyu_create_profile))
        }
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            items(profiles, key = { it.id }) { profile ->
                ListItem(headlineContent = { Text(profile.name) },
                    supportingContent = { Text(uiText(R.string.fuyu_profile_counts, profile.languages.size, profile.sources.size)) },
                    leadingContent = { if (active == profile.id) Icon(Icons.Default.Check, null) },
                    trailingContent = { Row {
                        IconButton(onClick = { editing = profile }) { Icon(Icons.Default.Edit, uiText(R.string.fuyu_edit_profile)) }
                        IconButton(onClick = { removing = profile.id }) { Icon(Icons.Default.Delete, uiText(R.string.action_delete)) }
                    } }, modifier = Modifier.clickable { selection.applyProfile(profile.id) })
            }
        }
    }
    removing?.let { id ->
        FuyuAlertDialog(onDismissRequest = { removing = null }, title = { Text(uiText(R.string.action_delete)) },
            text = { Text(uiText(R.string.fuyu_delete_profile_hint)) },
            confirmButton = { TextButton(onClick = { selection.deleteProfile(id); removing = null }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(uiText(R.string.action_cancel)) } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceProfileEditor(vm: MangaViewModel, initial: SourceProfile, onBack: () -> Unit, onSave: (SourceProfile) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var languages by remember(initial) { mutableStateOf(initial.languages) }
    var sources by remember(initial) { mutableStateOf(initial.sources) }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val known = remember(vm.sources) { vm.sources.associateBy { it.name } }
    val langs = remember(vm.sources, languages) { (vm.sources.map { it.locale }.toSet() + languages).sorted() }
    val ids = remember(known, sources, query) {
        (known.keys + sources).filter { id -> query.isBlank() || id.contains(query, true) ||
            known[id]?.title?.contains(query, true) == true }.sortedBy { known[it]?.title ?: it }
    }
    Scaffold(topBar = {
        TopAppBar(title = { WinterBarTitle(uiText(R.string.fuyu_edit_profile)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = { TextButton(onClick = { onSave(initial.copy(name = name, languages = languages, sources = sources)) },
            enabled = name.isNotBlank()) { Text(uiText(R.string.network_save)) } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(name, { name = it.take(100) }, label = { Text(uiText(R.string.fuyu_profile_name)) },
                modifier = Modifier.fillMaxWidth().padding(16.dp), singleLine = true)
            TabRow(selectedTabIndex = tab) {
                Tab(tab == 0, onClick = { tab = 0 }, text = { Text(uiText(R.string.ui_296)) })
                Tab(tab == 1, onClick = { tab = 1 }, text = { Text(uiText(R.string.home_sources)) })
            }
            if (tab == 1) OutlinedTextField(query, { query = it.take(100) }, singleLine = true,
                label = { Text(uiText(R.string.ui_297)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            LazyColumn {
                if (tab == 0) items(langs) { lang ->
                    ListItem(headlineContent = { Text(sourceLanguage(lang)) }, leadingContent = {
                        Checkbox(lang in languages, null)
                    }, modifier = Modifier.clickable { languages = if (lang in languages) languages - lang else languages + lang })
                } else items(ids) { id ->
                    ListItem(headlineContent = { Text(known[id]?.title ?: id) }, leadingContent = {
                        Checkbox(id in sources, null)
                    }, modifier = Modifier.clickable { sources = if (id in sources) sources - id else sources + id })
                }
            }
        }
    }
}
