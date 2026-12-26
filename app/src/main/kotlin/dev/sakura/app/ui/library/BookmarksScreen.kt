package dev.sakura.app.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.BookmarkRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.uiText
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(onBack: () -> Unit, onOpen: (String, String, String) -> Unit) {
    val repo: BookmarkRepository = koinInject()
    val cache: NovelCache = koinInject()
    val library: LibraryRepository = koinInject()
    val keys by repo.state.collectAsStateWithLifecycle()
    val libraryState by library.state.collectAsStateWithLifecycle()
    val labels by produceState<Map<String, Pair<String, String>>>(emptyMap(), keys, libraryState.items) {
        val result = mutableMapOf<String, Pair<String, String>>()
        for ((novel, group) in keys.groupBy { it.split('|', limit = 3).take(2) }) {
            if (novel.size != 2) continue
            val details = cache.get(novel[0], novel[1])?.novel
            val name = libraryState.items.firstOrNull { it.pluginId == novel[0] && it.path == novel[1] }?.name ?: details?.name ?: novel[1]
            val chapters = details?.chapters.orEmpty().associateBy { it.path }
            for (key in group) {
                val chapter = key.split('|', limit = 3).getOrNull(2) ?: continue
                result[key] = name to (chapters[chapter]?.name ?: chapter)
            }
        }
        value = result
    }
    Scaffold(topBar = { TopAppBar(title = { Text(uiText(R.string.all_bookmarks)) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            if (keys.isEmpty()) item { Text(uiText(R.string.empty_bookmarks), Modifier.padding(16.dp)) }
            items(keys.sorted(), key = { it }) { key ->
                val parts = key.split('|', limit = 3)
                if (parts.size == 3) {
                    val label = labels[key] ?: (parts[1] to parts[2])
                    ListItem(headlineContent = { Text(label.second) }, supportingContent = { Text(label.first) },
                        modifier = Modifier.clickable { onOpen(parts[0], parts[1], parts[2]) },
                        trailingContent = { IconButton(onClick = { repo.remove(setOf(key)) }) { Icon(Icons.Default.Delete, uiText(R.string.ui_213)) } })
                }
            }
        }
    }
}
