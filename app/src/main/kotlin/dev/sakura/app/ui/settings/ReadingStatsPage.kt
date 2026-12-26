package dev.sakura.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import dev.sakura.app.data.LibraryItem
import dev.sakura.app.data.HistoryItem
import dev.sakura.app.ui.ToolbarSearch
import dev.sakura.app.ui.NovelTitle
import dev.sakura.plugin.LocalNovelSource
import dev.sakura.plugin.PluginRepository
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import kotlinx.coroutines.launch
import dev.sakura.app.data.HistoryRepository
import androidx.compose.runtime.saveable.rememberSaveable
import dev.sakura.app.ui.SakuraAlertDialog
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import java.time.LocalDate
import java.time.YearMonth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.coverModel
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.data.libraryKey
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.ReadingStats
import org.koin.compose.koinInject

@Composable
fun ReadingStatsPage(onBack: () -> Unit, stats: ReadingStats = koinInject()) {
    val entries by stats.entries.collectAsStateWithLifecycle()
    val library: LibraryRepository = koinInject()
    val cache: NovelCache = koinInject()
    val history: HistoryRepository = koinInject()
    val recent by history.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val overrides: OverridesRepository = koinInject()
    val lib by library.state.collectAsStateWithLifecycle()
    val custom by overrides.state.collectAsStateWithLifecycle()
    val items = remember(lib.items) { lib.items.associateBy { libraryKey(it.pluginId, it.path) } }
    val days = remember(entries) { entries.values.flatMap { it.days.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() } }
    val today = LocalDate.now()
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var pendingAction by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var mergeFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var mergeTo by rememberSaveable { mutableStateOf<String?>(null) }
    var merging by remember { mutableStateOf(false) }
    var mergeError by remember { mutableStateOf(false) }
    val recentByKey = remember(recent) { recent.associateBy { libraryKey(it.pluginId, it.path) } }
    val titles = remember(entries, items, recentByKey, custom) {
        (entries.keys + items.keys + recentByKey.keys).associateWith { novelKey ->
            custom[novelKey]?.title ?: items[novelKey]?.name ?: recentByKey[novelKey]?.name ?: entries[novelKey]?.title ?: novelKey
        }
    }
    fun minutesSince(date: LocalDate): Long = days.entries.filter { it.key >= date.toString() && it.key <= today.toString() }.sumOf { it.value } / 60_000L
    val overviewState = rememberSaveableStateHolder()
    fun closePicker() {
        if (!merging) {
            mergeFrom = null
            mergeTo = null
        }
    }
    BackHandler(enabled = mergeFrom != null) {
        if (!merging) {
            if (mergeTo != null) mergeTo = null else closePicker()
        }
    }
    // A restored selection may refer to a book which was removed while this screen was absent.
    LaunchedEffect(mergeFrom, entries, merging) {
        if (!merging && mergeFrom?.let { it !in entries } == true) closePicker()
    }
    val sourceKey = mergeFrom
    if (sourceKey != null) {
        key(sourceKey) {
            StatisticsMergePicker(
                from = sourceKey, titles = titles, entries = entries, libraryItems = items,
                recent = recentByKey, cache = cache, customCovers = custom.mapValues { it.value.coverFile },
                enabled = !merging && mergeTo == null && sourceKey in entries,
                onBack = ::closePicker,
                onSelect = { target ->
                    if (!merging && mergeTo == null && mergeFrom == sourceKey) mergeTo = target
                },
            )
        }
    } else overviewState.SaveableStateProvider("overview") {
        SettingsScaffold(stringResource(R.string.stats_title), onBack) {
            val total = entries.values.sumOf { it.millis } / 60_000L
            SectionTitle(stringResource(R.string.stats_total))
            Text(stringResource(R.string.stats_duration, total / 60, total % 60), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
            ListItem(headlineContent = { Text(stringResource(R.string.stats_read_count)) }, trailingContent = { Text(entries.entries.sumOf { (key, entry) -> entry.completedChapters?.size?.toLong() ?: lib.read[key].orEmpty().size.toLong() }.toString()) })
            SectionTitle(stringResource(R.string.stats_activity))
            val todayMinutes = minutesSince(today)
            ListItem(headlineContent = { Text(stringResource(R.string.stats_today)) }, trailingContent = { Text(stringResource(R.string.stats_minutes, todayMinutes)) })
            ListItem(headlineContent = { Text(stringResource(R.string.stats_week)) }, trailingContent = { Text(stringResource(R.string.stats_minutes, minutesSince(today.minusDays(6)))) })
            ListItem(headlineContent = { Text(stringResource(R.string.stats_month)) }, trailingContent = { Text(stringResource(R.string.stats_minutes, minutesSince(today.minusDays(29)))) })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { month = month.minusMonths(1) }) { Text("‹") }
                Text(month.toString())
                TextButton(onClick = { month = month.plusMonths(1) }, enabled = month < YearMonth.from(today)) { Text("›") }
            }
            val offset = month.atDay(1).dayOfWeek.value - 1
            val cells = List(offset) { 0 } + (1..month.lengthOfMonth()).toList()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        (week + List(7 - week.size) { 0 }).forEach { day ->
                            val active = day > 0 && (days[month.atDay(day).toString()] ?: 0L) > 0L
                            val color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            Text(if (day > 0) day.toString() else "", modifier = Modifier.weight(1f).padding(2.dp).background(color, RoundedCornerShape(6.dp)).padding(vertical = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
            Text(stringResource(R.string.stats_activity_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
            SectionTitle(stringResource(R.string.stats_per_novel))
            if (entries.isEmpty()) Text(stringResource(R.string.stats_empty), modifier = Modifier.padding(16.dp))
            entries.entries.sortedByDescending { it.value.millis }.forEach { (novelKey, entry) ->
                key(novelKey) {
                    StatisticsNovelRow(novelKey, custom[novelKey]?.title ?: entry.title, entry.millis,
                        items[novelKey], recentByKey[novelKey], custom[novelKey]?.coverFile, cache,
                        enabled = !merging, onClick = { pendingAction = novelKey })
                }
            }
    }
    }
    pendingAction?.takeIf { it in entries }?.let { novelKey ->
        StatisticsActionDialog(
            novelTitle = titles[novelKey].orEmpty(),
            onDismiss = { pendingAction = null },
            onMerge = { pendingAction = null; mergeFrom = novelKey; mergeTo = null },
            onDelete = { pendingAction = null; pendingDelete = novelKey },
        )
    }
    mergeFrom?.let { from ->
        if (mergeTo != null) {
            val to = mergeTo ?: return@let
            SakuraAlertDialog(
                onDismissRequest = { if (!merging) mergeTo = null },
                title = { Text(stringResource(R.string.stats_merge_confirm)) },
                text = {
                    Column {
                        Text(stringResource(R.string.stats_merge_description, titles[from].orEmpty(), titles[to].orEmpty()))
                        if (merging) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                },
                dismissButton = { TextButton(enabled = !merging, onClick = { mergeTo = null }) { Text(stringResource(R.string.ui_103)) } },
                confirmButton = {
                    TextButton(enabled = !merging && from in entries && to in titles, onClick = {
                        if (merging || mergeFrom != from || mergeTo != to) return@TextButton
                        merging = true
                        scope.launch {
                            try {
                                if (!stats.mergeNovel(from, to, titles[to].orEmpty(), library, history)) mergeError = true
                                else stats.flush()
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { mergeError = true }
                            finally { merging = false; mergeFrom = null; mergeTo = null }
                        }
                    }) { Text(stringResource(R.string.stats_merge)) }
                },
            )
        }
    }
    if (mergeError) SakuraAlertDialog(
        onDismissRequest = { mergeError = false },
        title = { Text(stringResource(R.string.stats_merge_error)) },
        text = { Text(stringResource(R.string.stats_merge_error_description)) },
        confirmButton = { TextButton(onClick = { mergeError = false }) { Text(stringResource(R.string.library_action_ok)) } },
    )
    pendingDelete?.takeIf { it in entries }?.let { novelKey ->
        SakuraAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.stats_delete_title)) },
            text = { Text(stringResource(R.string.stats_delete_description)) },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.ui_103)) } },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    stats.forgetNovel(novelKey)
                }) { Text(stringResource(R.string.ui_213)) }
            },
        )
    }
}

/** Shared cover/title/time row for statistics and the full-screen destination picker. */
@Composable
private fun StatisticsNovelRow(
    novelKey: String,
    title: String,
    millis: Long,
    item: LibraryItem?,
    recent: HistoryItem?,
    customCover: String?,
    cache: NovelCache,
    enabled: Boolean,
    detail: String? = null,
    onClick: () -> Unit,
) {
    val cached by produceState<dev.sakura.app.data.CachedNovel?>(null, novelKey, item, recent, customCover) {
        value = null
        if (item?.cover == null && recent?.cover == null) {
            val parts = novelKey.split('|', limit = 2)
            if (parts.size == 2) value = cache.get(parts[0], parts[1])
        }
    }
    val cover = item?.cover ?: recent?.cover ?: cached?.novel?.cover
    val headers = when {
        item?.cover != null -> item.imageHeaders
        recent?.cover != null -> recent.imageHeaders
        else -> cached?.imageHeaders.orEmpty()
    }
    val minutes = millis / 60_000L
    ListItem(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { NovelTitle(title) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.stats_duration, minutes / 60, minutes % 60))
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        leadingContent = {
            CoverImage(coverModel(customCover, cover, headers), Modifier.size(48.dp, 72.dp).clip(RoundedCornerShape(6.dp)))
        },
    )
}

@Composable
internal fun StatisticsActionDialog(novelTitle: String, onDismiss: () -> Unit, onMerge: () -> Unit, onDelete: () -> Unit) {
    SakuraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stats_title), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(novelTitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                StatisticsActionRow(Icons.Default.MergeType, stringResource(R.string.stats_merge), onMerge)
                StatisticsActionRow(Icons.Default.DeleteOutline, stringResource(R.string.stats_delete_action), onDelete)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_103)) } },
    )
}

@Composable
private fun StatisticsActionRow(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatisticsMergePicker(
    from: String,
    titles: Map<String, String>,
    entries: Map<String, ReadingStats.Entry>,
    libraryItems: Map<String, LibraryItem>,
    recent: Map<String, HistoryItem>,
    cache: NovelCache,
    customCovers: Map<String, String?>,
    enabled: Boolean,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val sourceTitle = titles[from].orEmpty()
    val candidates = remember(titles, entries, from, query) {
        titles.entries.filter { it.key != from && it.value.contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareByDescending<Map.Entry<String, String>> { it.value.trim().equals(sourceTitle.trim(), ignoreCase = true) }
                .thenByDescending { entries[it.key]?.millis ?: 0L }
                .thenBy { it.value.lowercase(java.util.Locale.ROOT) }
                .thenBy { it.key })
    }
    val duplicates = remember(titles) {
        titles.entries.groupBy { it.value.trim().lowercase(java.util.Locale.ROOT) }
    }
    val plugins: PluginRepository = koinInject()
    val sourceNames by produceState<Map<String, String>>(emptyMap(), plugins) {
        value = try { plugins.installed().associate { it.id to it.name } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searchOpen) ToolbarSearch(query, { query = it }, stringResource(R.string.ui_104))
                    else Text(stringResource(R.string.stats_title))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.ui_092)) }
                },
                actions = {
                    if (searchOpen) IconButton(onClick = { searchOpen = false; query = ""; focus.clearFocus() }) {
                        Icon(Icons.Default.Close, stringResource(R.string.ui_103))
                    } else IconButton(onClick = { searchOpen = true }) {
                        Icon(Icons.Default.Search, stringResource(R.string.ui_104))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (candidates.isEmpty()) item {
                Text(stringResource(R.string.stats_merge_empty), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(candidates, key = { it.key }) { candidate ->
                val key = candidate.key
                val item = libraryItems[key]
                val history = recent[key]
                val sameTitle = duplicates[candidate.value.trim().lowercase(java.util.Locale.ROOT)].orEmpty()
                val detail = if (sameTitle.size > 1) {
                    val pid = key.substringBefore('|')
                    val count = item?.chapterCount ?: history?.chapterCount
                    val source = if (pid == LocalNovelSource.ID) stringResource(R.string.import_local_source) else sourceNames[pid] ?: pid
                    val sameEdition = sameTitle.count { other ->
                        other.key.substringBefore('|') == pid &&
                            (libraryItems[other.key]?.chapterCount ?: recent[other.key]?.chapterCount) == count &&
                            (entries[other.key]?.millis ?: 0L) / 60_000L == (entries[key]?.millis ?: 0L) / 60_000L
                    } > 1
                    listOfNotNull(source, count?.let { stringResource(R.string.stats_merge_chapters, it) },
                        if (sameEdition) key.substringAfter('|').takeLast(12) else null).joinToString(" · ")
                } else null
                StatisticsNovelRow(key, candidate.value, entries[key]?.millis ?: 0L, item, history, customCovers[key], cache,
                    enabled = enabled, detail = detail, onClick = { focus.clearFocus(); onSelect(key) })
            }
        }
    }
}
