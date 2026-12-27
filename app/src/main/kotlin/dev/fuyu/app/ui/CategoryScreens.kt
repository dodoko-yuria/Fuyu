// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.LibraryCategory
import dev.fuyu.app.manga.LibrarySort
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.ShelfEntry
import dev.fuyu.app.manga.sortLibrary
import dev.fuyu.app.uiText

@Composable
internal fun LibraryCategory.title(): String = if (system) uiText(R.string.category_uncategorized) else name

internal val LibrarySort.label: Int get() = when (this) {
    LibrarySort.RECENT -> R.string.sort_recent
    LibrarySort.TITLE -> R.string.sort_title
    LibrarySort.PROGRESS -> R.string.sort_progress
    LibrarySort.ADDED -> R.string.sort_added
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
            TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
                actions = actions)
        },
    ) { padding -> content(Modifier.fillMaxSize().padding(padding)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryManageScreen(vm: MangaViewModel, onBack: () -> Unit) {
    val state by vm.categories.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    CategoryPage(onBack, actions = {
        IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, uiText(R.string.category_add)) }
    }) { modifier ->
        CategoryOrderList(state.categories, vm::moveCategory, modifier) { category ->
            val members = entries.filter { it.favorite && category.id in state.membership(it.key) }
            val pins = state.pins[category.id].orEmpty().withIndex().associate { it.value to it.index }
            val preview = sortLibrary(members, category.sort).sortedBy { pins[it.key] ?: Int.MAX_VALUE }.take(3)
            CategoryCoverStack(preview, vm)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(category.title(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (category.visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (members.isEmpty()) uiText(R.string.category_empty) else uiText(R.string.category_count, members.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!category.visible && !category.system) Icon(Icons.Outlined.VisibilityOff, null, Modifier.padding(start = 4.dp).size(16.dp))
                    if (!category.system && category.tracking) Icon(Icons.Default.NotificationsNone, uiText(R.string.category_tracking),
                        Modifier.padding(start = 4.dp).size(16.dp))
                }
            }
            if (!category.system) IconButton(onClick = { editing = category.id }) { Icon(Icons.Outlined.Edit, uiText(R.string.category_edit)) }
            else IconButton(enabled = !category.visible || state.visible.size > 1, onClick = {
                vm.saveCategory(category.id, category.name, category.sort, !category.visible, category.tracking)
            }) { Icon(if (category.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                uiText(if (category.visible) R.string.category_hide else R.string.category_show)) }
        }
    }
    if (adding) CategoryEditDialog(null, onDismiss = { adding = false },
        onSave = { name, sort, visible, tracking -> vm.saveCategory(null, name, sort, visible, tracking); adding = false })
    state.categories.find { it.id == editing }?.let { category ->
        CategoryEditDialog(category, canHide = !category.visible || state.visible.size > 1, onDismiss = { editing = null },
            onSave = { name, sort, visible, tracking -> vm.saveCategory(category.id, name, sort, visible, tracking); editing = null },
            onDelete = if (category.system) null else { { editing = null; deleting = category.id } })
    }
    if (deleting != null) FuyuAlertDialog(
        onDismissRequest = { deleting = null },
        title = { Text(uiText(R.string.category_delete)) },
        text = { Text(uiText(R.string.category_delete_hint)) },
        confirmButton = { TextButton(onClick = { deleting?.let(vm::deleteCategory); deleting = null }) {
            Text(uiText(R.string.action_delete), color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(uiText(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryEditDialog(
    category: LibraryCategory?, canHide: Boolean = true, onDismiss: () -> Unit,
    onSave: (String, LibrarySort, Boolean, Boolean) -> Unit, onDelete: (() -> Unit)? = null,
) {
    var name by rememberSaveable { mutableStateOf(category?.name.orEmpty()) }
    var sort by rememberSaveable { mutableStateOf(category?.sort ?: LibrarySort.RECENT) }
    var visible by rememberSaveable { mutableStateOf(category?.visible ?: true) }
    var tracking by rememberSaveable { mutableStateOf(category?.tracking ?: true) }
    FuyuDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CategoryPage(onDismiss, title = uiText(if (category == null) R.string.category_add else R.string.category_edit), actions = {
                    TextButton(onClick = { onSave(name, sort, visible, tracking) }, enabled = category?.system == true || name.isNotBlank()) {
                        Text(uiText(R.string.action_save))
                    }
        }) { modifier ->
            Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                if (category?.system != true) OutlinedTextField(name, { name = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = { Text(uiText(R.string.category_name)) })
                Text(uiText(R.string.category_sort), Modifier.padding(top = 16.dp, bottom = 8.dp))
                SortChoices(sort) { sort = it }
                Spacer(Modifier.height(12.dp))
                if (category?.system != true) FuyuCheckRow(uiText(R.string.category_tracking), tracking) { tracking = it }
                FuyuCheckRow(uiText(R.string.category_visible), visible, enabled = canHide) { visible = it }
                if (onDelete != null) TextButton(onClick = onDelete) {
                    Text(uiText(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
internal fun SortChoices(selected: LibrarySort, onSelect: (LibrarySort) -> Unit) {
    LibrarySort.entries.forEach { option ->
        RadioChoice(uiText(option.label), selected == option) { onSelect(option) }
    }
}

@Composable
internal fun RadioChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 16.dp))
    }
}

@Composable
internal fun CategoryAssignDialog(key: String, vm: MangaViewModel, onDismiss: () -> Unit) {
    val state by vm.categories.collectAsStateWithLifecycle()
    var selected by rememberSaveable(key) { mutableStateOf(state.assignments[key].orEmpty()) }
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) {
        FuyuDialog(onDismissRequest = { managing = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            CategoryManageScreen(vm) { managing = false }
        }
        return
    }
    val entries by vm.entries.collectAsStateWithLifecycle()
    val entry = entries.find { it.key == key }
    FuyuAlertDialog(
        onDismissRequest = onDismiss, title = { Text(entry?.title ?: uiText(R.string.category_assign)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).heightIn(max = 400.dp)) {
                if (entry != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    ShelfCover(entry, vm, Modifier.width(72.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
                    Text(entry.title, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium,
                        maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                if (state.categories.none { !it.system }) Text(uiText(R.string.category_empty))
                state.categories.filterNot { it.system }.forEach { category ->
                    val checked = category.id in selected
                    Row(Modifier.fillMaxWidth().clickable {
                        selected = if (checked) selected - category.id else selected + category.id
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(category.name, Modifier.padding(start = 12.dp))
                    }
                }
                TextButton(onClick = { managing = true }) { Text(uiText(R.string.category_manage_title)) }
            }
        },
        confirmButton = { TextButton(onClick = { vm.assignCategories(key, selected); onDismiss() }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.action_cancel)) } },
    )
}

@Composable
private fun CategoryCoverStack(entries: List<ShelfEntry>, vm: MangaViewModel) {
    Box(Modifier.padding(start = 12.dp).size(68.dp, 88.dp)) {
        for (index in 2 downTo 0) {
            val modifier = Modifier.offset(x = (index * 9).dp, y = ((2 - index) * 7).dp)
                .size(48.dp, 70.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            val entry = entries.getOrNull(index)
            if (entry != null) ShelfCover(entry, vm, modifier)
            else Box(modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f * (3 - index))))
        }
    }
}
