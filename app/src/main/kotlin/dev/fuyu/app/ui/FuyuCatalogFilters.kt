// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.CatalogPreferences
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.clickable
import dev.fuyu.app.manga.catalogSortLabel

@Composable
internal fun CatalogFiltersDialog(source: ParserMangaSource, vm: MangaViewModel, initial: CatalogPreferences, orders: List<SortOrder>,
    onDismiss: () -> Unit, onApply: (CatalogPreferences) -> Unit) {
    var draft by remember(source) { mutableStateOf(initial) }
    var options by remember(source) { mutableStateOf<Pair<MangaListFilterOptions, MangaListFilterCapabilities>?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var attempt by remember(source) { mutableIntStateOf(0) }
    LaunchedEffect(source, attempt) {
        failed = false
        try { options = vm.catalogFilterOptions(source) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    fun toggle(set: Set<String>, key: String) = if (key in set) set - key else set + key
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.library_sort_filter)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (orders.size > 1) {
                Text(uiText(R.string.library_sort), style = MaterialTheme.typography.titleSmall)
                orders.forEach { order ->
                    SettingsRadioRow(catalogSortLabel(order), draft.order == order.name) { draft = draft.copy(order = order.name) }
                }
            }
            val current = options
            when {
                failed -> TextButton(onClick = { attempt++ }) { Text(uiText(R.string.catalog_retry)) }
                current == null -> CircularProgressIndicator()
                else -> {
                    val (available, caps) = current
                    if (!caps.isSearchWithFiltersSupported) Text(uiText(R.string.catalog_search_filter_hint), style = MaterialTheme.typography.bodySmall)
                    if (available.availableTags.isNotEmpty()) {
                        Text(uiText(R.string.catalog_tags), style = MaterialTheme.typography.titleSmall)
                        available.availableTags.sortedBy { it.title }.forEach { tag ->
                            val key = tag.key
                            val included = key in draft.tags
                            val excluded = key in draft.excludedTags
                            Row(Modifier.fillMaxWidth().clickable {
                                draft = when {
                                    included && caps.isTagsExclusionSupported -> draft.copy(tags = draft.tags - key, excludedTags = draft.excludedTags + key)
                                    excluded -> draft.copy(excludedTags = draft.excludedTags - key)
                                    else -> draft.copy(tags = toggle(draft.tags, key), excludedTags = draft.excludedTags - key)
                                }
                            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                when {
                                    included && caps.isTagsExclusionSupported -> Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                                    excluded -> Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.error)
                                    caps.isTagsExclusionSupported -> Checkbox(checked = false, onCheckedChange = null)
                                    else -> Checkbox(checked = included, onCheckedChange = null)
                                }
                                Text(tag.title, Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                    val groups = listOf(
                        R.string.catalog_status to available.availableStates.map { it.name },
                        R.string.catalog_content_rating to available.availableContentRating.map { it.name },
                        R.string.catalog_type to available.availableContentTypes.map { it.name },
                        R.string.catalog_demographic to available.availableDemographics.map { it.name },
                    )
                    groups.forEachIndexed { index, (label, items) ->
                        if (items.isNotEmpty()) {
                            Text(uiText(label), style = MaterialTheme.typography.titleSmall)
                            val chosen = when (index) { 0 -> draft.states; 1 -> draft.ratings; 2 -> draft.types; else -> draft.demographics }
                            items.sorted().forEach { value ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = value in chosen, onCheckedChange = {
                                        val next = toggle(chosen, value)
                                        draft = when (index) {
                                            0 -> draft.copy(states = next)
                                            1 -> draft.copy(ratings = next)
                                            2 -> draft.copy(types = next)
                                            else -> draft.copy(demographics = next)
                                        }
                                    })
                                    Text(value.lowercase().replace('_', ' ').replaceFirstChar { it.titlecase() })
                                }
                            }
                        }
                    }
                    if (available.availableLocales.isNotEmpty()) {
                        Text(uiText(R.string.language_title), style = MaterialTheme.typography.titleSmall)
                        SettingsRadioRow(uiText(R.string.filter_all), draft.locale == null) { draft = draft.copy(locale = null) }
                        available.availableLocales.sortedBy { it.toLanguageTag() }.forEach { locale ->
                            SettingsRadioRow(locale.getDisplayName(locale), draft.locale == locale.toLanguageTag()) {
                                draft = draft.copy(locale = locale.toLanguageTag())
                            }
                        }
                    }
                    if (caps.isYearSupported) OutlinedTextField(
                        value = draft.year.takeIf { it > 0 }?.toString().orEmpty(),
                        onValueChange = { value -> if (value.length <= 4 && value.all(Char::isDigit)) draft = draft.copy(year = value.toIntOrNull() ?: 0) },
                        label = { Text(uiText(R.string.catalog_year)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    if (caps.isAuthorSearchSupported) OutlinedTextField(draft.author, { draft = draft.copy(author = it.take(200)) },
                        label = { Text(uiText(R.string.catalog_author)) })
                }
            }
            TextButton(onClick = { draft = CatalogPreferences(order = initial.order) }) { Text(uiText(R.string.settings_reset)) }
        }
    }, confirmButton = { TextButton(enabled = options != null, onClick = { onApply(draft) }) { Text(uiText(R.string.network_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.action_cancel)) } })
}
