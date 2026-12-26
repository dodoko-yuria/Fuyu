package dev.sakura.app.ui.history

import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.NovelTitle
import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.FinishedBadge
import dev.sakura.app.ui.HeartBadge
import dev.sakura.app.ui.coverModel
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    onNovel: (pluginId: String, path: String) -> Unit,
    onContinue: (pluginId: String, novelPath: String, chapterPath: String) -> Unit,
    onSources: () -> Unit,
    onGlobalSearch: () -> Unit,
    vm: HistoryViewModel = koinViewModel(),
    onEdit: (String, String) -> Unit = { _, _ -> },
    onMigrate: (String, String) -> Unit = { _, _ -> },
) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val displayPrefs = remember(context) { context.getSharedPreferences("sakura_novel_prefs", android.content.Context.MODE_PRIVATE) }
    var columns by remember { mutableStateOf(displayPrefs.getInt("library_columns", 0)) }
    var listMode by remember { mutableStateOf(displayPrefs.getBoolean("library_list", false)) }
    var appearance by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sortDialog by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(displayPrefs.getInt("history_sort", 0)) }
    var membership by rememberSaveable { mutableStateOf(displayPrefs.getInt("history_membership", 0)) }
    var readFilter by rememberSaveable { mutableStateOf(displayPrefs.getInt("history_read_filter", 0)) }
    var completed by rememberSaveable { mutableStateOf(displayPrefs.getBoolean("history_completed", false)) }
    var downloaded by rememberSaveable { mutableStateOf(displayPrefs.getBoolean("history_downloaded", false)) }
    var actionsOpen by remember { mutableStateOf(false) }
    var assignOpen by remember { mutableStateOf(false) }
    var downloadOpen by remember { mutableStateOf(false) }
    var readOpen by remember { mutableStateOf(false) }
    val categories by vm.categoryState.collectAsStateWithLifecycle()
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    androidx.compose.runtime.DisposableEffect(displayPrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "library_columns") columns = displayPrefs.getInt(key, 0)
            if (key == "library_list") listMode = displayPrefs.getBoolean(key, false)
        }
        displayPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { displayPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    /** Выделенные записи (ключи). Пусто — обычный режим. */
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val filtered = remember(entries, membership, readFilter, completed, downloaded) {
        entries.filter {
            (membership == 0 || it.inLibrary == (membership == 1)) &&
                (readFilter == 0 || (if (readFilter == 1) it.finished else it.unread > 0)) &&
                (!completed || it.completed) && (!downloaded || it.downloaded)
        }
    }
    val groups = remember(filtered, sort) {
        if (sort == 2) listOf(0L to filtered.sortedBy { it.title.lowercase(java.util.Locale.ROOT) })
        else filtered.groupBy { dayStart(it.item.time) }.toList().let { days ->
            if (sort == 1) days.asReversed().map { (day, list) -> day to list.asReversed() } else days
        }
    }
    LaunchedEffect(filtered) { selected = selected.intersect(filtered.mapTo(HashSet()) { it.key }) }
    val selecting = selected.isNotEmpty()

    // «Назад» в режиме выделения только снимает выделение.
    BackHandler(enabled = selecting) { selected = emptySet() }

    Scaffold(
        snackbarHost = { dev.sakura.app.ui.SakuraSnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text(selected.size.toString()) },
                    navigationIcon = {
                        IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) }
                    },
                    actions = {
                        IconButton(onClick = { vm.delete(selected); selected = emptySet() }) {
                            Icon(Icons.Default.Delete, uiText(R.string.ui_108))
                        }
                        val chosen = entries.filter { it.key in selected }
                        val single = chosen.singleOrNull()
                        Box {
                            IconButton(onClick = { actionsOpen = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                            DropdownMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.history_download_action)) }, leadingIcon = { Icon(Icons.Default.Download, null) },
                                    enabled = chosen.any { it.item.pluginId != dev.sakura.plugin.LocalNovelSource.ID },
                                    onClick = { actionsOpen = false; downloadOpen = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.ui_207)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                                    onClick = { actionsOpen = false; assignOpen = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.ui_236)) }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    enabled = single != null, onClick = { actionsOpen = false; single?.let { onEdit(it.item.pluginId, it.item.path) }; selected = emptySet() })
                                DropdownMenuItem(text = { Text(uiText(R.string.history_migrate_action)) }, leadingIcon = { Icon(Icons.Default.SwapHoriz, null) },
                                    enabled = single?.let { it.inLibrary && it.item.pluginId != dev.sakura.plugin.LocalNovelSource.ID } == true,
                                    onClick = { actionsOpen = false; single?.let { onMigrate(it.item.pluginId, it.item.path) }; selected = emptySet() })
                                DropdownMenuItem(text = { Text(uiText(R.string.history_mark_read)) }, leadingIcon = { Icon(Icons.Default.DoneAll, null) },
                                    enabled = chosen.any { it.unread > 0 }, onClick = { actionsOpen = false; readOpen = true })
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
            } else {
                TopAppBar(title = { Text(uiText(R.string.ui_109)) },
                    actions = {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_view)) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.global_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) }, onClick = { menu = false; onGlobalSearch() })
                                DropdownMenuItem(text = { Text(uiText(R.string.sort_filters)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) }, onClick = { menu = false; sortDialog = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_view)) }, leadingIcon = { Icon(Icons.Default.GridView, null) }, onClick = { menu = false; appearance = true })
                            }
                        }
                    })
            }
        },
        floatingActionButton = {
            val last = entries.firstOrNull()
            if (last != null && !selecting) {
                FloatingActionButton(onClick = { onContinue(last.item.pluginId, last.item.path, last.item.chapterPath) }) {
                    Icon(Icons.Default.PlayArrow, uiText(R.string.ui_110))
                }
            }
        },
    ) { pad ->
        if (entries.isEmpty()) {
            Column(
                modifier = Modifier.padding(pad).fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(uiText(R.string.ui_111), textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onSources) { Text(uiText(R.string.ui_112)) }
            }
        } else if (filtered.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text(uiText(R.string.ui_216)) }
        } else {
            LazyVerticalGrid(
                columns = if (listMode) GridCells.Fixed(1) else if (columns == 0) GridCells.Adaptive(110.dp) else GridCells.Fixed(columns.coerceIn(2, 6)),
                modifier = Modifier.padding(pad).fillMaxSize(),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 88.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                groups.forEach { (day, list) ->
                    if (sort != 2) item(key = "day$day", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            dayLabel(day),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                    items(list, key = { it.key }) { e ->
                        HistoryCard(
                            e = e,
                            listMode = listMode,
                            selected = e.key in selected,
                            onClick = {
                                // В режиме выделения нажатие отмечает/снимает запись, иначе открывает роман.
                                if (selecting) selected = if (e.key in selected) selected - e.key else selected + e.key
                                else onNovel(e.item.pluginId, e.item.path)
                            },
                            onLongClick = { selected = selected + e.key },
                        )
                    }
                }
            }
        }
    }
    if (sortDialog) {
        var order by rememberSaveable { mutableStateOf(sort) }
        var members by rememberSaveable { mutableStateOf(membership) }
        var read by rememberSaveable { mutableStateOf(readFilter) }
        var done by rememberSaveable { mutableStateOf(completed) }
        var saved by rememberSaveable { mutableStateOf(downloaded) }
        dev.sakura.app.ui.SortFilterDialog(onDismiss = { sortDialog = false }, onConfirm = {
            sort = order; membership = members; readFilter = read; completed = done; downloaded = saved
            displayPrefs.edit().putInt("history_sort", order).putInt("history_membership", members)
                .putInt("history_read_filter", read).putBoolean("history_completed", done)
                .putBoolean("history_downloaded", saved).apply()
            sortDialog = false
        }) {
            dev.sakura.app.ui.SortFilterRows(listOf(R.string.history_recent, R.string.history_sort_old, R.string.history_sort_title), order) { order = it }
            dev.sakura.app.ui.TriStateFilter(R.string.history_in_library, R.string.history_not_in_library, members) { members = it }
            dev.sakura.app.ui.TriStateFilter(R.string.chapter_read, R.string.library_unread, read) { read = it }
            dev.sakura.app.ui.SakuraCheckRow(uiText(R.string.history_completed), done) { done = it }
            dev.sakura.app.ui.SakuraCheckRow(uiText(R.string.library_downloaded), saved) { saved = it }
        }
    }
    if (assignOpen) dev.sakura.app.ui.library.BulkCategoryDialog(
        title = uiText(R.string.ui_207), keys = selected, state = categories,
        onSave = { vm.applyCategories(selected, it); assignOpen = false; selected = emptySet() },
        onDismiss = { assignOpen = false })
    if (downloadOpen) dev.sakura.app.ui.library.BatchDownloadDialog(
        onDismiss = { downloadOpen = false }, onConfirm = { mode, count ->
            vm.download(selected, mode, count); downloadOpen = false; selected = emptySet()
        })
    if (readOpen) SakuraAlertDialog(
        onDismissRequest = { readOpen = false },
        title = { Text(uiText(R.string.history_mark_read_confirm)) },
        text = { Text(uiText(R.string.history_mark_read_warning)) },
        confirmButton = { TextButton(onClick = { vm.markRead(selected); readOpen = false; selected = emptySet() }) { Text(uiText(R.string.library_action_ok)) } },
        dismissButton = { TextButton(onClick = { readOpen = false }) { Text(uiText(R.string.ui_103)) } })

    if (appearance) dev.sakura.app.ui.library.LibraryAppearanceDialog(columns, listMode,
        onColumns = { columns = it; displayPrefs.edit().putInt("library_columns", it).apply() },
        onList = { listMode = it; displayPrefs.edit().putBoolean("library_list", it).apply() },
        onDismiss = { appearance = false })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryCard(e: HistoryEntry, listMode: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    if (listMode) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                CoverImage(coverModel(e.customCover, e.item.cover, e.item.imageHeaders), Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                if (e.inLibrary) HeartBadge(Modifier.align(Alignment.TopEnd).padding(2.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                NovelTitle(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(e.item.chapterName, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (e.finished) FinishedBadge(Modifier.padding(4.dp)) else if (e.unread > 0) Text(e.unread.toString())
        }
        return
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .clip(shape)
            .then(
                if (selected) Modifier
                    .border(2.dp, MaterialTheme.colorScheme.primary, shape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp)
    ) {
        Box {
            CoverImage(
                model = coverModel(e.customCover, e.item.cover, e.item.imageHeaders),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            // Выделение видно по рамке и подсветке карточки, поэтому значки не прячем.
            // Слева сверху: сколько глав осталось или значок «книга завершена». Справа сверху: роман в библиотеке.
            if (e.unread > 0) {
                Text(
                    e.unread.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            } else if (e.finished) {
                FinishedBadge(Modifier.align(Alignment.TopStart).padding(4.dp))
            }
            if (e.inLibrary) HeartBadge(Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        NovelTitle(
            e.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Начало суток (мс) для группировки по датам. */
private fun dayStart(time: Long): Long = Calendar.getInstance().apply {
    timeInMillis = time
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayLabel(day: Long): String {
    val today = dayStart(System.currentTimeMillis())
    return when (day) {
        today -> uiText(R.string.ui_113)
        dayStart(today - 1) -> uiText(R.string.ui_114)
        else -> SimpleDateFormat("d MMMM", Locale.getDefault()).format(day)
    }
}
