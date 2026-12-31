// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState

/** Sakura's edit form adapted to the fields available from manga sources. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FuyuEditManga(manga: Manga, vm: MangaViewModel, onBack: () -> Unit) {
    SuppressWinterDecoration()
    val key = mangaKey(manga.source.name, manga.id)
    val existing = remember(key) { vm.overrides.value[key] }
    val originalTitle = manga.title
    val originalAuthors = manga.authors.joinToString(", ")
    val originalDescription = manga.description.orEmpty()
    val originalTags = manga.tags.joinToString(", ") { it.title }
    var title by remember(key) { mutableStateOf(existing?.title ?: originalTitle) }
    var authors by remember(key) { mutableStateOf(existing?.authors?.joinToString(", ") ?: originalAuthors) }
    var description by remember(key) { mutableStateOf(existing?.description ?: originalDescription) }
    var tags by remember(key) { mutableStateOf(existing?.tags?.joinToString(", ") ?: originalTags) }
    var state by remember(key) { mutableStateOf(existing?.state ?: manga.state?.name ?: "UNKNOWN") }
    val originalState = manga.state?.name ?: "UNKNOWN"
    var cover by remember(key) { mutableStateOf(existing?.coverFile) }
    val pending = remember(key) { mutableSetOf<String>() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(key) {
        onDispose { pending.forEach(vm::discardCover) }
    }
    fun resetCover() {
        pending.toList().forEach(vm::discardCover)
        pending.clear()
        cover = null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !busy) {
            busy = true
            error = false
            scope.launch {
                try {
                    val file = vm.importCover(uri)
                    pending.add(file)
                    cover = file
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = true }
                finally { busy = false }
            }
        }
    }
    fun split(value: String) = value.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }.distinct()
    fun save() {
        val value = MangaOverride(
            title = title.trim().takeIf { it.isNotBlank() && it != originalTitle },
            authors = split(authors).takeIf { it.isNotEmpty() && it != split(originalAuthors) },
            description = description.trim().takeIf { it.isNotBlank() && it != originalDescription.trim() },
            state = state.takeIf { it != originalState },
            tags = split(tags).takeIf { it.isNotEmpty() && it != split(originalTags) },
            coverFile = cover,
        )
        try {
            vm.saveOverride(manga, value)
            cover?.let { pending.remove(it) }
            onBack()
        } catch (_: Exception) { error = true }
    }
    val changed = cover != null || title != originalTitle || authors != originalAuthors ||
        description != originalDescription || tags != originalTags || state != originalState
    Scaffold(topBar = {
        TopAppBar(title = { WinterBarTitle(uiText(R.string.edit_manga)) }, navigationIcon = {
            IconButton(onClick = onBack, enabled = !busy) { Icon(Icons.Default.Close, uiText(R.string.action_close)) }
        }, actions = {
            Button(onClick = ::save, enabled = !busy && title.isNotBlank(), modifier = Modifier.padding(end = 8.dp)) {
                Text(uiText(R.string.edit_save))
            }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error) Text(uiText(R.string.fuyu_operation_failed), color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val preview = vm.displayManga(manga, mapOf(key to MangaOverride(coverFile = cover)))
                MangaCover(preview, vm.coverLoader, Modifier.width(120.dp).height(180.dp)
                    .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), large = true)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(uiText(R.string.edit_cover), style = MaterialTheme.typography.titleSmall)
                    EditAction(Icons.Default.Add, uiText(R.string.edit_choose_cover), !busy) { picker.launch("image/*") }
                    EditAction(Icons.Default.Refresh, uiText(R.string.edit_default_cover), cover != null && !busy, ::resetCover)
                }
            }
            EditField(title, { title = it }, R.string.edit_title, title != originalTitle, !busy) { title = originalTitle }
            EditField(authors, { authors = it }, R.string.edit_authors, authors != originalAuthors, !busy) { authors = originalAuthors }
            EditField(description, { description = it }, R.string.edit_description, description != originalDescription, !busy,
                multiline = true) { description = originalDescription }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(uiText(R.string.edit_status), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { state = originalState }, enabled = state != originalState && !busy) {
                        Icon(Icons.Default.Refresh, uiText(R.string.edit_reset))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf("UNKNOWN") + MangaState.entries.map { it.name }).forEach { option ->
                        FilterChip(selected = state == option, onClick = { state = option }, enabled = !busy,
                            label = { Text(uiText(mangaStatusLabel(option))) })
                    }
                }
            }
            EditField(tags, { tags = it }, R.string.edit_tags, tags != originalTags, !busy, multiline = true) { tags = originalTags }
            FuyuTonalButton(onClick = {
                resetCover()
                title = originalTitle; authors = originalAuthors; description = originalDescription
                tags = originalTags; state = originalState
            }, enabled = changed && !busy, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.edit_reset_all)) }
            Text(uiText(R.string.edit_hint), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal fun mangaStatusLabel(name: String): Int = when (name) {
    "ONGOING" -> R.string.edit_ongoing
    "FINISHED" -> R.string.edit_finished
    "ABANDONED" -> R.string.edit_abandoned
    "PAUSED" -> R.string.edit_paused
    "UPCOMING" -> R.string.edit_upcoming
    "RESTRICTED" -> R.string.edit_restricted
    else -> R.string.edit_unknown
}

@Composable
private fun EditAction(icon: ImageVector, text: String, enabled: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, onClick = action)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun EditField(value: String, change: (String) -> Unit, label: Int, changed: Boolean, enabled: Boolean,
    multiline: Boolean = false, reset: () -> Unit) {
    OutlinedTextField(value = value, onValueChange = change, enabled = enabled, label = { Text(uiText(label)) },
        singleLine = !multiline, minLines = if (multiline) 3 else 1, maxLines = if (multiline) 10 else 1,
        trailingIcon = { IconButton(onClick = reset, enabled = changed && enabled) {
            Icon(Icons.Default.Refresh, uiText(R.string.edit_reset))
        } }, modifier = Modifier.fillMaxWidth())
}
