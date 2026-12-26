package dev.sakura.app.ui.browse

import dev.sakura.app.ui.NovelTitle
import dev.sakura.app.ui.ToolbarSearch
import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.ErrorBox
import dev.sakura.app.ui.imageModel
import dev.sakura.plugin.NovelItem
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    onBack: () -> Unit,
    onNovel: (String) -> Unit,
    onChallenge: () -> Unit,
    vm: BrowseViewModel = koinViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var showFilters by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val info = grid.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, s.items.size) { if (nearEnd && s.items.isNotEmpty()) vm.loadMore() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s.title.ifEmpty { "…" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                actions = {
                    if (s.filters != null) IconButton(onClick = { showFilters = true }) { Icon(Icons.Default.FilterList, uiText(R.string.ui_096)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(uiText(R.string.ui_104)) },
                trailingIcon = { IconButton(onClick = { vm.search(text) }) { Icon(Icons.Default.Search, uiText(R.string.ui_105)) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(text) }),
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (s.restoring) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else LazyVerticalGrid(
                    columns = GridCells.Adaptive(110.dp),
                    state = grid,
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(s.items, key = { it.path }) { n -> NovelCard(n, s.imageHeaders) { onNovel(n.path) } }
                    if (s.loading) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
                val err = s.error
                if (err != null) {
                    ErrorBox(err, onRetry = { vm.loadMore() }, modifier = Modifier.align(Alignment.Center), onChallenge = onChallenge)
                } else if (!s.loading && s.items.isEmpty()) {
                    Text(uiText(R.string.ui_106), modifier = Modifier.align(Alignment.Center))
                }
            }
        }
    }

    val schema = s.filters
    if (showFilters && schema != null) {
        FiltersDialog(
            filters = schema,
            onApply = { f -> showFilters = false; text = ""; vm.applyFilters(f) },
            onReset = { showFilters = false; text = ""; vm.resetFilters() },
            onDismiss = { showFilters = false },
        )
    }
}

@Composable
private fun NovelCard(n: NovelItem, headers: Map<String, String>, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        CoverImage(
            model = imageModel(n.cover, headers),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        NovelTitle(
            n.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
