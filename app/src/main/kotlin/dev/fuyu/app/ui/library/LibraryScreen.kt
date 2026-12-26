package dev.fuyu.app.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.domain.library.CategoryId
import dev.fuyu.app.domain.library.CategoryRules
import dev.fuyu.app.domain.library.CategoryState
import dev.fuyu.app.domain.library.MangaCategory
import dev.fuyu.app.domain.navigation.LibraryLayout
import dev.fuyu.app.ui.model.LibraryViewModel
import dev.fuyu.app.ui.theme.ApplyFuyuDialogSystemBars

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(viewModel: LibraryViewModel) {
    val state by viewModel.categoryState.collectAsStateWithLifecycle()
    val loaded by viewModel.categoriesLoaded.collectAsStateWithLifecycle()
    val loadFailed by viewModel.categoriesLoadFailed.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val operationFailed by viewModel.operationFailed.collectAsStateWithLifecycle()
    val loadErrorMessage = stringResource(R.string.category_load_failed_description)
    val operationErrorMessage = stringResource(R.string.category_operation_failed)
    var selectedCategoryValue by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedCategory = selectedCategoryValue?.let(::CategoryId)
    val activeCategory = CategoryRules.resolveActiveCategory(selectedCategory, state.categories)
    var managerOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(selectedCategoryValue, activeCategory) {
        if (selectedCategoryValue != activeCategory?.value) {
            selectedCategoryValue = activeCategory?.value
        }
    }
    LaunchedEffect(loadFailed) {
        if (loadFailed) snackbar.showSnackbar(message = loadErrorMessage)
    }
    LaunchedEffect(operationFailed) {
        if (operationFailed) snackbar.showSnackbar(message = operationErrorMessage)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_title)) },
                actions = {
                    IconButton(
                        onClick = {
                            viewModel.setLayout(
                                if (layout == LibraryLayout.GRID) LibraryLayout.LIST else LibraryLayout.GRID,
                            )
                        },
                        enabled = loaded && !loadFailed,
                    ) {
                        Icon(
                            imageVector = if (layout == LibraryLayout.GRID) {
                                Icons.Default.ViewList
                            } else {
                                Icons.Default.GridView
                            },
                            contentDescription = stringResource(
                                if (layout == LibraryLayout.GRID) R.string.library_switch_to_list
                                else R.string.library_switch_to_grid,
                            ),
                        )
                    }
                    IconButton(
                        onClick = { managerOpen = true },
                        enabled = loaded && !loadFailed,
                    ) {
                        Icon(
                            Icons.Default.Label,
                            contentDescription = stringResource(R.string.category_manage),
                        )
                    }
                    IconButton(
                        onClick = { managerOpen = true },
                        enabled = loaded && !loadFailed,
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.category_add),
                        )
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = activeCategory == null,
                    onClick = { selectedCategoryValue = null },
                    label = { Text(stringResource(R.string.category_all)) },
                    enabled = loaded && !loadFailed,
                )
                state.categories.forEach { category ->
                    FilterChip(
                        selected = activeCategory == category.id,
                        onClick = { selectedCategoryValue = category.id.value },
                        label = { Text(category.name) },
                        enabled = loaded && !loadFailed,
                    )
                }
            }

            when {
                !loaded -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                loadFailed -> EmptyMessage(
                    title = stringResource(R.string.category_load_failed_title),
                    description = stringResource(R.string.category_load_failed_description),
                    layout = layout,
                )
                else -> EmptyMessage(
                    title = stringResource(R.string.library_empty_title),
                    description = if (activeCategory == null) {
                        stringResource(R.string.library_empty_description)
                    } else {
                        stringResource(R.string.category_empty_description)
                    },
                    layout = layout,
                )
            }
        }
    }

    if (managerOpen) {
        CategoryManagerDialog(
            state = state,
            onDismiss = { managerOpen = false },
            onCreate = viewModel::createCategory,
            onRename = viewModel::renameCategory,
            onMove = viewModel::moveCategory,
            onDelete = viewModel::deleteCategory,
        )
    }
}
@Composable
private fun EmptyMessage(
    title: String,
    description: String,
    layout: LibraryLayout,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .heightIn(min = 260.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            text = description,
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(
                if (layout == LibraryLayout.GRID) R.string.library_layout_grid
                else R.string.library_layout_list,
            ),
            modifier = Modifier.padding(top = 20.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun CategoryManagerDialog(
    state: CategoryState,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onRename: (CategoryId, String) -> Unit,
    onMove: (CategoryId, Int) -> Unit,
    onDelete: (CategoryId) -> Unit,
) {
    var newName by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingName by rememberSaveable { mutableStateOf("") }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }

    if (pendingDelete == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.category_manage)) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ApplyFuyuDialogSystemBars()
                    Text(
                        text = stringResource(R.string.category_manage_description),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.category_name_label)) },
                            singleLine = true,
                        )
                        IconButton(
                            enabled = CategoryRules.normalizedName(newName) != null,
                            onClick = {
                                onCreate(newName)
                                newName = ""
                            },
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = stringResource(R.string.category_add),
                            )
                        }
                    }

                    if (state.categories.isEmpty()) {
                        Text(
                            text = stringResource(R.string.category_none_yet),
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    state.categories.forEachIndexed { index, category ->
                        if (editingId == category.id.value) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = editingName,
                                    onValueChange = { editingName = it },
                                    modifier = Modifier.weight(1f),
                                    label = { Text(stringResource(R.string.category_name_label)) },
                                    singleLine = true,
                                )
                                IconButton(
                                    enabled = CategoryRules.normalizedName(editingName) != null,
                                    onClick = {
                                        onRename(category.id, editingName)
                                        editingId = null
                                    },
                                ) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = stringResource(
                                            R.string.category_save_named,
                                            category.name,
                                        ),
                                    )
                                }
                                IconButton(onClick = { editingId = null }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_cancel),
                                    )
                                }
                            }
                        } else {
                            ListItem(
                                headlineContent = { Text(category.name) },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            enabled = index > 0,
                                            onClick = { onMove(category.id, -1) },
                                        ) {
                                            Icon(
                                                Icons.Default.ArrowUpward,
                                                contentDescription = stringResource(
                                                    R.string.category_move_up_named,
                                                    category.name,
                                                ),
                                            )
                                        }
                                        IconButton(
                                            enabled = index < state.categories.lastIndex,
                                            onClick = { onMove(category.id, 1) },
                                        ) {
                                            Icon(
                                                Icons.Default.ArrowDownward,
                                                contentDescription = stringResource(
                                                    R.string.category_move_down_named,
                                                    category.name,
                                                ),
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                editingId = category.id.value
                                                editingName = category.name
                                            },
                                        ) {
                                            Icon(
                                                Icons.Default.Edit,
                                                contentDescription = stringResource(
                                                    R.string.category_rename_named,
                                                    category.name,
                                                ),
                                            )
                                        }
                                        IconButton(
                                            onClick = { pendingDelete = category.id.value },
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = stringResource(
                                                    R.string.category_delete_named,
                                                    category.name,
                                                ),
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    } else {
        val category = state.categories.firstOrNull { it.id.value == pendingDelete }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.category_delete_title)) },
            text = {
                Column {
                    ApplyFuyuDialogSystemBars()
                    Text(
                        text = stringResource(
                            R.string.category_delete_description,
                            category?.name.orEmpty(),
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete?.let { onDelete(CategoryId(it)) }
                        pendingDelete = null
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.category_delete_action))
                }
            },
        )
    }
}
