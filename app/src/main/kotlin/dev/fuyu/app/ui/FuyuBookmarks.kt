// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuBookmarks(vm: MangaViewModel, onBack: () -> Unit) {
    val keys by vm.bookmarks.collectAsStateWithLifecycle()
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val missing = uiText(R.string.saved_source_missing)
    Scaffold(snackbarHost = { FuyuSnackbarHost(snackbar) }, topBar = {
        TopAppBar(title = { WinterBarTitle(uiText(R.string.fuyu_bookmarks)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            if (keys.isEmpty()) item { Text(uiText(R.string.fuyu_bookmarks_empty), Modifier.padding(16.dp)) }
            items(keys, key = { it.key }) { mark ->
                val context = LocalContext.current
                val thumbnail by produceState<java.io.File?>(null, mark.key, mark.createdAt) {
                    value = vm.bookmarkThumbnail(mark)
                }
                val chapter = mark.chapterTitle.ifBlank { uiText(R.string.manga_chapter, mark.chapterId.toString()) }
                val page = mark.pageIndex?.let { uiText(R.string.manga_page_number, it + 1) }
                val date = mark.createdAt.takeIf { it > 0 }?.let {
                    java.text.DateFormat.getDateInstance().format(java.util.Date(it))
                }
                ListItem(headlineContent = { Text(chapter) },
                    supportingContent = { Column {
                        Text(overrides[mark.entry.key]?.title ?: mark.entry.title)
                        listOfNotNull(page, date).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · ")) }
                    } }, leadingContent = {
                        val file = thumbnail
                        if (file != null) {
                            val request = remember(context, file) { ImageRequest.Builder(context).data(file).size(160, 240).build() }
                            AsyncImage(request, null, Modifier.size(56.dp, 80.dp), contentScale = ContentScale.Crop)
                        } else Icon(if (mark.pageIndex == null) Icons.Default.Bookmark else Icons.Default.Image, null, Modifier.size(40.dp))
                    }, modifier = Modifier.clickable { if (!vm.openBookmark(mark)) scope.launch { snackbar.showSnackbar(missing) } },
                    trailingContent = { IconButton(onClick = { removing = mark.key }) { Icon(Icons.Default.Delete, uiText(R.string.action_delete)) } })
            }
        }
    }
    removing?.let { key ->
        FuyuAlertDialog(onDismissRequest = { removing = null }, title = { Text(uiText(R.string.action_delete)) },
            confirmButton = { TextButton(onClick = { vm.removeBookmark(key); removing = null }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(uiText(R.string.action_cancel)) } })
    }
}
