// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import org.koitharu.kotatsu.parsers.model.ContentType

@Composable
internal fun NewSourcesPrompt(vm: MangaViewModel) {
    val enabled by vm.newSources.enabled.collectAsState()
    val pending by vm.newSources.pending.collectAsState()
    val languages by vm.sourceSelection.languages.collectAsState()
    val options by vm.recommendationOptions.collectAsState()
    val sources = vm.sources.filter { it.name in pending && it.locale in languages &&
        (options.adult || it.contentType != ContentType.HENTAI) && !it.isBroken }.sortedBy { it.title }
    if (!enabled || sources.isEmpty()) return
    val names = sources.mapTo(hashSetOf()) { it.name }
    var selected by remember(names) { mutableStateOf(emptySet<String>()) }
    FuyuAlertDialog(onDismissRequest = { vm.newSources.dismiss(names) },
        title = { Text(uiText(R.string.new_sources_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(sources, key = { it.name }) { source ->
                    FuyuCheckRow(source.title + " · " + sourceLanguage(source.locale), source.name in selected) {
                        selected = if (it) selected + source.name else selected - source.name
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = selected.isNotEmpty(), onClick = {
            vm.sourceSelection.enableInCurrentProfile(selected); vm.newSources.dismiss(names)
        }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = { vm.newSources.dismiss(names) }) { Text(uiText(R.string.action_skip)) } })
}
