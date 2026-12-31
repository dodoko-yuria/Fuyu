// SPDX-License-Identifier: GPL-3.0-only
// UI structure adapted from Sakura ui/settings/ReadingStatsPage.kt at 708ecdff.
package dev.fuyu.app.ui.settings

import dev.fuyu.app.ui.FuyuDropdownMenu

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import dev.fuyu.app.R
import dev.fuyu.app.manga.CoverImage
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.ReadingStatsSummary
import dev.fuyu.app.manga.ShelfEntry
import dev.fuyu.app.ui.FuyuAlertDialog
import dev.fuyu.app.ui.SectionTitle
import dev.fuyu.app.ui.ToolbarSearch
import dev.fuyu.app.uiText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

private data class StatsTitle(val key: String, val title: String, val millis: Long, val shelf: ShelfEntry?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadingStatsPage(vm: MangaViewModel, onBack: () -> Unit) {
    val entries by vm.readingStats.collectAsStateWithLifecycle()
    val shelf by vm.entries.collectAsStateWithLifecycle()
    val days = remember(entries) { ReadingStatsSummary.days(entries) }
    val totals = remember(entries) { ReadingStatsSummary.titles(entries) }
    val shelfByKey = remember(shelf) { shelf.associateBy { it.key } }
    val titles = remember(totals, shelfByKey) {
        val totalsByKey = totals.associateBy { it.key }
        (totalsByKey.keys + shelfByKey.keys).associateWith { key ->
            val total = totalsByKey[key]
            StatsTitle(key, shelfByKey[key]?.title ?: total?.title.orEmpty(), total?.millis ?: 0L, shelfByKey[key])
        }
    }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now()
            today = now.toLocalDate()
            val midnight = today.plusDays(1).atStartOfDay(now.zone)
            delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1))
        }
    }
    var monthText by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    val month = runCatching { YearMonth.parse(monthText) }.getOrDefault(YearMonth.from(today))
        .coerceAtMost(YearMonth.from(today))
    var action by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var mergingFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var mergingTo by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val overview = rememberSaveableStateHolder()

    BackHandler(enabled = mergingFrom != null) {
        if (!busy) { if (mergingTo != null) mergingTo = null else mergingFrom = null }
    }
    LaunchedEffect(mergingFrom, totals, busy) {
        if (!busy && mergingFrom != null && totals.none { it.key == mergingFrom }) {
            mergingFrom = null
            mergingTo = null
        }
    }
    val from = mergingFrom
    if (from != null) {
        key(from) {
            StatisticsMergePicker(from, titles, vm.coverLoader, !busy && mergingTo == null,
                onBack = { if (!busy) mergingFrom = null },
                onSelect = { mergingTo = it })
        }
    } else overview.SaveableStateProvider("overview") {
        SettingsScaffold(uiText(R.string.reading_stats_title), onBack, actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.reading_stats_menu)) }
                FuyuDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(uiText(R.string.stats_clear)) }, onClick = { menu = false; clear = true })
                }
            }
        }) {
            val totalMinutes = totals.fold(0L) { total, row -> total + row.millis.coerceAtMost(Long.MAX_VALUE - total) } / 60_000
            SectionTitle(uiText(R.string.reading_stats_total))
            Text(uiText(R.string.reading_stats_duration, totalMinutes / 60, totalMinutes % 60),
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
            ListItem(headlineContent = { Text(uiText(R.string.fuyu_stats_chapters)) },
                trailingContent = { Text(totals.fold(0L) { n, row -> n + row.chapters.coerceAtMost(Long.MAX_VALUE - n) }.toString()) })
            SectionTitle(uiText(R.string.reading_stats_activity))
            listOf(R.string.reading_stats_today to 1L, R.string.reading_stats_week to 7L,
                R.string.reading_stats_month to 30L).forEach { (label, count) ->
                ListItem(headlineContent = { Text(uiText(label)) },
                    trailingContent = { Text(uiText(R.string.reading_stats_minutes, ReadingStatsSummary.minutesInLastDays(days, today, count))) })
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { monthText = month.minusMonths(1).toString() }) { Text("‹") }
                Text(month.toString())
                TextButton(onClick = { monthText = month.plusMonths(1).toString() }, enabled = month < YearMonth.from(today)) { Text("›") }
            }
            val offset = month.atDay(1).dayOfWeek.value - 1
            val cells = List(offset) { 0 } + (1..month.lengthOfMonth()).toList()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("reading-stats-calendar")) {
                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        (week + List(7 - week.size) { 0 }).forEach { day ->
                            val active = day > 0 && (days[month.atDay(day)] ?: 0L) > 0L
                            val color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            Text(if (day > 0) day.toString() else "",
                                modifier = Modifier.weight(1f).padding(2.dp).background(color, RoundedCornerShape(6.dp)).padding(vertical = 8.dp),
                                textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            SectionTitle(uiText(R.string.reading_stats_per_title))
            if (totals.isEmpty()) Text(uiText(R.string.reading_stats_empty), modifier = Modifier.padding(16.dp))
            totals.forEach { row ->
                key(row.key) {
                    StatisticsTitleRow(titles.getValue(row.key), vm.coverLoader, enabled = !busy, onClick = { action = row.key })
                }
            }
        }
    }
    action?.takeIf { it in titles }?.let { key ->
        StatisticsActionDialog(titles[key]?.title.orEmpty(), onDismiss = { action = null },
            onMerge = { action = null; mergingFrom = key; mergingTo = null },
            onDelete = { action = null; deleting = key })
    }
    val target = mergingTo
    if (from != null && target != null) dev.fuyu.app.ui.FuyuAlertDialog(
        onDismissRequest = { if (!busy) mergingTo = null },
        title = { Text(uiText(R.string.reading_stats_merge_confirm)) },
        text = {
            Column {
                Text(uiText(R.string.reading_stats_merge_description, titles[from]?.title.orEmpty(), titles[target]?.title.orEmpty()))
                if (busy) { Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { mergingTo = null }) { Text(uiText(R.string.ui_103)) } },
        confirmButton = {
            TextButton(enabled = !busy && target != from && target in titles, onClick = {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            if (!vm.mergeReadingStats(from, target, titles[target]?.title.orEmpty())) error = true
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { error = true }
                        finally { busy = false; mergingTo = null; mergingFrom = null }
                    }
                }
            }) { Text(uiText(R.string.reading_stats_merge)) }
        },
    )
    deleting?.let { key ->
        dev.fuyu.app.ui.FuyuAlertDialog(onDismissRequest = { if (!busy) deleting = null },
            title = { Text(uiText(R.string.reading_stats_delete_title)) },
            text = { Text(uiText(R.string.reading_stats_delete_description)) },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleting = null }) { Text(uiText(R.string.ui_103)) } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try { if (!vm.forgetReadingStats(key)) error = true }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { error = true }
                        finally { busy = false; deleting = null }
                    }
                }) { Text(uiText(R.string.action_delete)) }
            })
    }
    if (clear) dev.fuyu.app.ui.FuyuAlertDialog(onDismissRequest = { if (!busy) clear = false }, title = { Text(uiText(R.string.stats_clear)) },
        text = { Text(uiText(R.string.reading_stats_clear_description)) },
        dismissButton = { TextButton(enabled = !busy, onClick = { clear = false }) { Text(uiText(R.string.ui_103)) } },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { if (!vm.clearReadingStats()) error = true }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { error = true }
                finally { busy = false; clear = false }
            }
        }) { Text(uiText(R.string.action_delete)) } })
    if (error) FuyuAlertDialog(onDismissRequest = { error = false },
        title = { Text(uiText(R.string.reading_stats_error)) },
        confirmButton = { TextButton(onClick = { error = false }) { Text(uiText(R.string.library_action_ok)) } })
}

/** Cover, title and duration follow Sakura's StatisticsNovelRow. */
@Composable
private fun StatisticsTitleRow(item: StatsTitle, loader: ImageLoader, enabled: Boolean, detail: String? = null, onClick: () -> Unit) {
    val context = LocalContext.current
    val cover = item.shelf?.cover
    val model = remember(context, cover, item.shelf?.source) {
        if (cover.isNullOrBlank()) null else if (cover.startsWith("/")) File(cover) else {
            ImageRequest.Builder(context).data(cover).httpHeaders(NetworkHeaders.Builder()
                .set(dev.fuyu.app.manga.MANGA_SOURCE_HEADER, item.shelf?.source.orEmpty()).build()).build()
        }
    }
    val minutes = item.millis / 60_000
    ListItem(modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(item.title) },
        supportingContent = {
            Column {
                Text(uiText(R.string.reading_stats_duration, minutes / 60, minutes % 60))
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        leadingContent = {
            CoverImage(model, loader, Modifier.size(48.dp, 72.dp).clip(RoundedCornerShape(6.dp)))
        })
}

@Composable
private fun StatisticsActionDialog(title: String, onDismiss: () -> Unit, onMerge: () -> Unit, onDelete: () -> Unit) {
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.reading_stats_title), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                StatisticsActionRow(Icons.Default.MergeType, uiText(R.string.reading_stats_merge), onMerge)
                StatisticsActionRow(Icons.Default.DeleteOutline, uiText(R.string.reading_stats_delete), onDelete)
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } })
}

@Composable
private fun StatisticsActionRow(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatisticsMergePicker(from: String, titles: Map<String, StatsTitle>, loader: ImageLoader, enabled: Boolean,
    onBack: () -> Unit, onSelect: (String) -> Unit) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val sourceTitle = titles[from]?.title.orEmpty()
    val candidates = remember(titles, from, query) {
        titles.values.filter { it.key != from && it.title.contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareByDescending<StatsTitle> { it.title.trim().equals(sourceTitle.trim(), ignoreCase = true) }
                .thenByDescending { it.millis }.thenBy { it.title.lowercase(java.util.Locale.ROOT) }.thenBy { it.key })
    }
    val duplicates = remember(titles) { titles.values.groupBy { it.title.trim().lowercase(java.util.Locale.ROOT) } }
    Scaffold(topBar = {
        TopAppBar(title = {
            if (searchOpen) ToolbarSearch(query, { query = it }, uiText(R.string.reading_stats_search))
            else dev.fuyu.app.ui.WinterBarTitle(uiText(R.string.reading_stats_merge_target))
        }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
            actions = {
                if (searchOpen) IconButton(onClick = { searchOpen = false; query = ""; focus.clearFocus() }) {
                    Icon(Icons.Default.Close, uiText(R.string.ui_103))
                } else IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, uiText(R.string.reading_stats_search)) }
            })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (candidates.isEmpty()) item {
                Text(uiText(R.string.reading_stats_merge_empty), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(candidates, key = { it.key }) { candidate ->
                val detail = if (duplicates[candidate.title.trim().lowercase(java.util.Locale.ROOT)].orEmpty().size > 1)
                    listOfNotNull(candidate.shelf?.source, candidate.key.takeLast(12)).joinToString(" · ") else null
                StatisticsTitleRow(candidate, loader, enabled, detail) { focus.clearFocus(); onSelect(candidate.key) }
            }
        }
    }
}
