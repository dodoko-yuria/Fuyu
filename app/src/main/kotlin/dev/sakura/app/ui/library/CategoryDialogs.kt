package dev.sakura.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.state.ToggleableState
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.foundation.layout.*
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.coverModel
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.data.libraryKey
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.Category
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.uiText
import org.koin.compose.koinInject
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.SakuraDialog

@Composable
fun CategoryAssignDialog(
    title: String,
    header: (@Composable () -> Unit)? = null,
    categories: List<Category>,
    initial: Set<String>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val assignable = categories.filterNot { it.system }
    var chosen by rememberSaveable { mutableStateOf<List<String>>(initial.filter { id -> assignable.any { it.id == id } }) }
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) {
        SakuraDialog(onDismissRequest = { managing = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            CategoryManageScreen(onDismiss = { managing = false })
        }
        return
    }
    SakuraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                if (header != null) item { header() }
                if (assignable.isEmpty()) item { Text(uiText(R.string.ui_225)) }
                items(assignable, key = { it.id }) { category ->
                    val checked = category.id in chosen
                    dev.sakura.app.ui.SakuraCheckRow(category.name, checked) { next ->
                        chosen = ArrayList(if (next) chosen + category.id else chosen - category.id)
                    }
                }
                item { TextButton(onClick = { managing = true }) { Text(uiText(R.string.ui_226)) } }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(chosen.toSet().intersect(assignable.map { it.id }.toSet())) }) { Text(uiText(R.string.library_action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } },
    )
}

@Composable
fun CategoryManageScreen(onDismiss: () -> Unit) {
    val repository: CategoryRepository = koinInject()
    val state by repository.state.collectAsStateWithLifecycle()
    val library: LibraryRepository = koinInject()
    val overrides: OverridesRepository = koinInject()
    val books by library.state.collectAsStateWithLifecycle()
    val custom by overrides.state.collectAsStateWithLifecycle()
    val reading: dev.sakura.app.data.ReadingCounts = koinInject()
    val counts by reading.counts.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val fallbackSort = remember(context) { context.getSharedPreferences("sakura_novel_prefs", android.content.Context.MODE_PRIVATE).getInt("library_sort", 0).coerceIn(0, 3) }
    val bookSnapshot = books
    val customSnapshot = custom
    val categorySnapshot = state
    val countSnapshot = counts
    val previews by produceState<Map<String, Pair<Int, List<dev.sakura.app.data.LibraryItem>>>>(emptyMap(), bookSnapshot, customSnapshot, categorySnapshot, fallbackSort, countSnapshot) {
        value = withContext(Dispatchers.Default) {
            val grouped = mutableMapOf<String, MutableList<dev.sakura.app.data.LibraryItem>>()
            for (book in bookSnapshot.items) for (category in categorySnapshot.membership(libraryKey(book.pluginId, book.path))) {
                grouped.getOrPut(category) { mutableListOf() }.add(book)
            }
            categorySnapshot.categories.associate { category ->
                val members = grouped[category.id].orEmpty()
                val sorted = when (category.sort ?: fallbackSort) {
                    1 -> members.sortedBy { (customSnapshot[libraryKey(it.pluginId, it.path)]?.title ?: it.name).lowercase(java.util.Locale.ROOT) }
                    2 -> members.sortedByDescending {
                        val key = libraryKey(it.pluginId, it.path)
                        val progress = countSnapshot[key] ?: dev.sakura.app.data.ChapterProgress(it.chapterCount, bookSnapshot.read[key].orEmpty().size)
                        if (progress.total > 0) (progress.total - progress.unread).toFloat() / progress.total else 0f
                    }
                    3 -> members.sortedByDescending { it.addedAt }
                    else -> members.sortedByDescending { bookSnapshot.progress[libraryKey(it.pluginId, it.path)]?.time ?: it.addedAt }
                }
                val pinned = categorySnapshot.pins[category.id].orEmpty().withIndex().associate { it.value to it.index }
                val covers = sorted.sortedBy { pinned[libraryKey(it.pluginId, it.path)] ?: Int.MAX_VALUE }.take(3)
                category.id to (members.size to covers)
            }
        }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    CategoryPage(
        onBack = onDismiss,
        actions = {
            IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, uiText(R.string.ui_232)) }
        },
    ) { modifier ->
        Column(modifier) {
            if (state.categories.isEmpty()) {
                Text(uiText(R.string.ui_225), Modifier.padding(16.dp))
            } else {
                CategoryOrderList(
                    categories = state.categories,
                    onMove = repository::move,
                    modifier = Modifier.weight(1f),
                ) { category ->
                    val hidden = category.id in state.hidden
                    val preview = previews[category.id] ?: (0 to emptyList())
                    CategoryCoverStack(preview.second.map { item ->
                        coverModel(custom[libraryKey(item.pluginId, item.path)]?.coverFile, item.cover, item.imageHeaders)
                    })
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(category.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (preview.first == 0) uiText(R.string.category_empty) else uiText(R.string.category_count, preview.first),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (hidden && !category.system) Icon(Icons.Outlined.VisibilityOff, uiText(R.string.category_visible), Modifier.padding(start = 4.dp).size(16.dp))
                            if (!category.system && category.tracking) Icon(Icons.Default.NotificationsNone,
                                uiText(R.string.category_tracking), Modifier.padding(start = 4.dp).size(16.dp))
                        }
                    }
                    if (!category.system) IconButton(onClick = { editingId = category.id }) {
                        Icon(Icons.Outlined.Edit, uiText(R.string.ui_230))
                    } else CategoryVisibility(hidden) { repository.setHidden(category.id, !hidden) }
                }
            }
        }
    }

    if (adding) CategoryEditDialog(
        category = null, initialSort = fallbackSort, visible = true, onDismiss = { adding = false },
        onSave = { name, sort, tracking, visible -> repository.add(name, sort, tracking, visible); adding = false },
    )
    state.categories.firstOrNull { it.id == editingId && !it.system }?.let { category ->
        CategoryEditDialog(category, category.sort ?: fallbackSort, category.id !in state.hidden,
            onDismiss = { editingId = null },
            onSave = { name, sort, tracking, visible -> repository.edit(category.id, name, sort, tracking, visible); editingId = null },
            onDelete = { editingId = null; deletingId = category.id })
    }
    state.categories.firstOrNull { it.id == deletingId }?.let { category ->
        SakuraAlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text(uiText(R.string.ui_234)) },
            text = { Text(uiText(R.string.ui_235, category.name)) },
            confirmButton = {
                TextButton(onClick = { repository.delete(category.id); deletingId = null }) {
                    Text(uiText(R.string.ui_213))
                }
            },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text(uiText(R.string.ui_103)) } },
        )
    }
}

@Composable
private fun CategoryVisibility(hidden: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            uiText(if (hidden) R.string.category_visible else R.string.category_hide),
        )
    }
}

@Composable
private fun CategoryCoverStack(models: List<Any?>) {
    Box(Modifier.padding(start = 12.dp).size(68.dp, 88.dp)) {
        for (index in 2 downTo 0) {
            val shape = RoundedCornerShape(5.dp)
            val modifier = Modifier.offset(x = (index * 9).dp, y = ((2 - index) * 7).dp)
                .size(48.dp, 70.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
            val model = models.getOrNull(index)
            if (model != null) CoverImage(model, modifier)
            else Box(modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f * (3 - index))))
        }
    }
}

@Composable
private fun CategoryEditDialog(category: Category?, initialSort: Int, visible: Boolean,
    onDismiss: () -> Unit, onSave: (String, Int, Boolean, Boolean) -> Unit, onDelete: (() -> Unit)? = null) {
    var name by rememberSaveable { mutableStateOf(category?.name.orEmpty()) }
    var sort by rememberSaveable { mutableStateOf(initialSort.coerceIn(0, 3)) }
    var tracking by rememberSaveable { mutableStateOf(category?.tracking ?: true) }
    var shown by rememberSaveable { mutableStateOf(visible) }
    SakuraDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CategoryPage(onBack = onDismiss,
            title = uiText(if (category == null) R.string.ui_232 else R.string.ui_230),
            actions = {
                TextButton(onClick = { onSave(name.trim(), sort, tracking, shown) }, enabled = name.isNotBlank()) { Text(uiText(R.string.ui_233)) }
            }) { modifier ->
            Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text(uiText(R.string.ui_231)) }, singleLine = true)
                Text(uiText(R.string.category_sort), Modifier.padding(top = 16.dp, bottom = 8.dp))
                dev.sakura.app.ui.SortFilterRows(listOf(R.string.library_recent, R.string.library_title_sort,
                    R.string.library_progress_sort, R.string.library_added_sort), sort) { sort = it }
                Spacer(Modifier.height(12.dp))
                dev.sakura.app.ui.SakuraCheckRow(uiText(R.string.category_tracking), tracking) { tracking = it }
                dev.sakura.app.ui.SakuraCheckRow(uiText(R.string.category_show_in_library), shown) { shown = it }
                if (onDelete != null) TextButton(onClick = onDelete) {
                    Text(uiText(R.string.ui_234), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** Only explicit changes are committed, including changes to mixed selections. */
@Composable
internal fun BulkCategoryDialog(title: String, keys: Set<String>, state: dev.sakura.app.data.CategoriesState,
    onSave: (Map<String, Boolean>) -> Unit, onDismiss: () -> Unit) {
    var included by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var excluded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) {
        SakuraDialog(onDismissRequest = { managing = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            CategoryManageScreen(onDismiss = { managing = false })
        }
        return
    }
    SakuraAlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 400.dp)) {
            items(state.categories.filterNot { it.system }, key = { it.id }) { category ->
                val count = keys.count { category.id in state.assign[it].orEmpty() }
                val checked = when {
                    category.id in included -> ToggleableState.On
                    category.id in excluded -> ToggleableState.Off
                    count == 0 -> ToggleableState.Off
                    count == keys.size -> ToggleableState.On
                    else -> ToggleableState.Indeterminate
                }
                Row(Modifier.fillMaxWidth().triStateToggleable(state = checked, role = Role.Checkbox, onClick = {
                    val enable = checked != ToggleableState.On
                    included = ArrayList(if (enable) included + category.id else included - category.id)
                    excluded = ArrayList(if (enable) excluded - category.id else excluded + category.id)
                }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    TriStateCheckbox(checked, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
                    Text(category.name, Modifier.weight(1f))
                }
            }
            item { TextButton(onClick = { managing = true }) { Text(uiText(R.string.ui_226)) } }
        }
    }, confirmButton = { TextButton(onClick = { onSave(included.associateWith { true } + excluded.associateWith { false }) }) { Text(uiText(R.string.library_action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryPage(
    onBack: () -> Unit,
    title: String = uiText(R.string.category_manage_title),
    actions: @Composable RowScope.() -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) }
                },
                actions = actions,
            )
        },
    ) { padding -> content(Modifier.fillMaxSize().padding(padding)) }
}
