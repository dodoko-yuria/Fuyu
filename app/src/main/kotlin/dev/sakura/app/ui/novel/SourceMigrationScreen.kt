package dev.sakura.app.ui.novel

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.coverModel
import dev.sakura.app.ui.NovelTitle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.BookmarkRepository
import dev.sakura.app.data.CachedNovel
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.data.LibraryItem
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.NovelPrefs
import dev.sakura.app.data.libraryKey
import dev.sakura.app.data.loadChapterPages
import dev.sakura.app.uiText
import dev.sakura.plugin.ChapterItem
import dev.sakura.plugin.PluginIndexEntry
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.util.Locale

private data class ChapterMatch(val original: ChapterItem, val target: ChapterItem, val byNumber: Boolean)

/** Only unique chapter identities in both branches may be matched. Never use list position. */
private fun matchChapters(original: List<ChapterItem>, target: List<ChapterItem>, numbers: Boolean): Map<String, ChapterMatch> {
    fun normalized(name: String) = name.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    val oldNames = original.groupBy { normalized(it.name) }
    val newNames = target.groupBy { normalized(it.name) }
    val oldNumbers = original.filter { it.chapterNumber != null }.groupBy { it.chapterNumber }
    val newNumbers = target.filter { it.chapterNumber != null }.groupBy { it.chapterNumber }
    val oldPaths = original.groupingBy { it.path }.eachCount()
    val newPaths = target.groupingBy { it.path }.eachCount()
    val result = linkedMapOf<String, ChapterMatch>()
    val used = hashSetOf<String>()
    for (chapter in original) {
        val name = normalized(chapter.name)
        val candidate = newNames[name]?.singleOrNull()
        if (name.isNotBlank() && oldNames[name]?.size == 1 && candidate != null &&
            (chapter.chapterNumber == null || candidate.chapterNumber == null || chapter.chapterNumber == candidate.chapterNumber) &&
            oldPaths[chapter.path] == 1 && newPaths[candidate.path] == 1 && used.add(candidate.path)) {
            result[chapter.path] = ChapterMatch(chapter, candidate, false)
        }
    }
    if (numbers) for (chapter in original) {
        val number = chapter.chapterNumber ?: continue
        if (chapter.path in result || oldNumbers[number]?.size != 1 || oldPaths[chapter.path] != 1) continue
        val candidate = newNumbers[number]?.singleOrNull() ?: continue
        if (newPaths[candidate.path] == 1 && used.add(candidate.path)) {
            result[chapter.path] = ChapterMatch(chapter, candidate, true)
        }
    }
    return result
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceMigrationScreen(fromId: String, fromPath: String, onBack: () -> Unit, onDone: (String, String) -> Unit) {
    val repo: PluginRepository = koinInject()
    val cache: NovelCache = koinInject()
    val library: LibraryRepository = koinInject()
    val bookmarks: BookmarkRepository = koinInject()
    val categories: CategoryRepository = koinInject()
    val prefs: NovelPrefs = koinInject()
    val lib by library.state.collectAsStateWithLifecycle()
    val marked by bookmarks.state.collectAsStateWithLifecycle()
    val fromKey = libraryKey(fromId, fromPath)
    val originalItem = lib.items.firstOrNull { libraryKey(it.pluginId, it.path) == fromKey }
    val scope = rememberCoroutineScope()
    val searchController = remember(repo, scope) { dev.sakura.app.ui.search.MultiSourceSearch(repo, scope) }
    val searchState by searchController.state.collectAsStateWithLifecycle()
    var sourceNovel by remember { mutableStateOf<CachedNovel?>(null) }
    var source by remember { mutableStateOf<PluginIndexEntry?>(null) }
    var query by remember { mutableStateOf(originalItem?.name.orEmpty()) }
    var target by remember { mutableStateOf<CachedNovel?>(null) }
    var targetPath by remember { mutableStateOf("") }
    var targetTranslator by remember { mutableStateOf<String?>(null) }
    var numbers by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(0) }

    suspend fun loadNovel(id: String, path: String): CachedNovel {
        return cache.withRefresh(id, path) {
            cache.get(id, path)?.let { cached -> if (cached.novel.chapters.isNotEmpty()) return@withRefresh cached }
            val plugin = repo.novelSource(id)
            val details = plugin.loadChapterPages(path, preferredScanlator = prefs.translator(id, path),
                onIdentified = { cache.identify(id, path, it) })
            cache.put(id, path, details, plugin.meta.imageHeaders)
            CachedNovel(details, plugin.meta.imageHeaders, System.currentTimeMillis())
        }
    }

    LaunchedEffect(fromId, fromPath) {
        try {
            sourceNovel = loadNovel(fromId, fromPath)
            if (query.isBlank()) query = sourceNovel?.novel?.name.orEmpty()
            if (query.isNotBlank()) searchController.submit(query, fromId)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = true }
        finally { busy = false }
    }

    fun selectTarget(selected: PluginIndexEntry, path: String) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try {
                val candidate = loadNovel(selected.id, path)
                source = selected
                targetPath = path
                targetTranslator = pickTranslator(translatorsOf(candidate.novel.chapters), prefs.translator(selected.id, path))
                target = candidate
                numbers = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = true }
            finally { busy = false }
        }
    }

    val oldAll = sourceNovel?.novel?.chapters.orEmpty()
    val oldTranslators = remember(oldAll) { translatorsOf(oldAll) }
    val oldChapters = remember(oldAll, oldTranslators) {
        visibleChapters(oldAll, oldTranslators, pickTranslator(oldTranslators, prefs.translator(fromId, fromPath)))
    }
    val targetAll = target?.novel?.chapters.orEmpty()
    val targetTranslators = remember(targetAll) { translatorsOf(targetAll) }
    val targetChapters = remember(targetAll, targetTranslators, targetTranslator) { visibleChapters(targetAll, targetTranslators, targetTranslator) }
    val matches = remember(oldChapters, targetChapters, numbers) { matchChapters(oldChapters, targetChapters, numbers) }
    val read = lib.read[fromKey].orEmpty()
    val resume = lib.progress[fromKey]
    val bookmarkPrefix = "$fromKey|"
    val sourceBookmarks = remember(marked, bookmarkPrefix) { marked.filter { it.startsWith(bookmarkPrefix) }.map { it.removePrefix(bookmarkPrefix) } }
    val canMove = originalItem != null && target != null && matches.isNotEmpty() && read.all { it in matches } &&
        sourceBookmarks.all { it in matches } && (resume == null || resume.chapterPath in matches)

    Scaffold(topBar = { TopAppBar(title = { Text(uiText(R.string.migration_title)) }, navigationIcon = {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) }
    }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CoverImage(coverModel(null, originalItem?.cover ?: sourceNovel?.novel?.cover, originalItem?.imageHeaders ?: sourceNovel?.imageHeaders.orEmpty()), Modifier.width(60.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                    Text(uiText(R.string.migration_source_label, originalItem?.name ?: sourceNovel?.novel?.name ?: fromPath), style = MaterialTheme.typography.titleMedium)
                }
                if (error) Text(uiText(R.string.migration_error), color = MaterialTheme.colorScheme.error)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (target == null) {
                item {
                    OutlinedTextField(value = query, onValueChange = { query = it.take(500) }, singleLine = true, label = { Text(uiText(R.string.migration_target_search)) }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                    Button(enabled = !busy && query.isNotBlank() && sourceNovel != null, onClick = { searchController.submit(query, fromId) }) { Text(uiText(R.string.global_search)) }
                    Text(uiText(R.string.migration_target_select), style = MaterialTheme.typography.bodySmall)
                    if (searchState.listing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (searchState.failed) TextButton(onClick = { searchController.submit(query, fromId) }) { Text(uiText(R.string.global_search_retry)) }
                    if (!searchState.listing && !searchState.failed && searchState.query.isNotBlank() && searchState.groups.isEmpty()) Text(uiText(R.string.migration_source_empty))
                }
                searchState.groups.forEach { group ->
                    item(key = "source:" + group.source.id) {
                        Text(group.source.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        if (group.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    items(group.items, key = { group.source.id + "|" + it.path }) { item ->
                        ListItem(headlineContent = { NovelTitle(item.name) }, leadingContent = {
                            CoverImage(coverModel(null, item.cover, group.headers), Modifier.width(48.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                        }, modifier = Modifier.clickable(enabled = !busy) { selectTarget(group.source, item.path) })
                    }
                    if (!group.loading) item {
                        when {
                            group.failed -> TextButton(onClick = { searchController.more(group.source.id) }) { Text(uiText(R.string.global_search_retry)) }
                            group.items.isEmpty() -> Text(uiText(R.string.migration_no_results), style = MaterialTheme.typography.bodySmall)
                            !group.end -> TextButton(onClick = { searchController.more(group.source.id) }) { Text(uiText(R.string.migration_more)) }
                        }
                    }
                }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CoverImage(coverModel(null, target?.novel?.cover, target?.imageHeaders.orEmpty()), Modifier.width(60.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                        Text(uiText(R.string.migration_target_label, target?.novel?.name.orEmpty()), style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(enabled = !busy, onClick = { target = null }) { Text(uiText(R.string.migration_other_target)) }
                    if (targetTranslators.size >= 2) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        targetTranslators.forEach { branch ->
                            FilterChip(selected = branch.name == targetTranslator, onClick = { targetTranslator = branch.name }, label = { Text(translatorLabel(branch.name)) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(uiText(R.string.migration_numbers), modifier = Modifier.weight(1f))
                        Switch(numbers, { numbers = it })
                    }
                    if (numbers) Text(uiText(R.string.migration_numbers_hint), style = MaterialTheme.typography.bodySmall)
                    Text(uiText(R.string.migration_match_read, read.count { it in matches }, read.size))
                    Text(uiText(R.string.migration_match_bookmarks, sourceBookmarks.count { it in matches }, sourceBookmarks.size))
                    Text(uiText(if (resume == null) R.string.migration_resume_none else if (resume.chapterPath in matches) R.string.migration_resume_yes else R.string.migration_resume_no))
                    Text(uiText(R.string.migration_safety), style = MaterialTheme.typography.bodySmall)
                    Text(uiText(R.string.migration_keep_target), style = MaterialTheme.typography.bodySmall)
                    if (!canMove) Text(uiText(R.string.migration_move_blocked), color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy && originalItem != null, onClick = { confirm = 1 }, modifier = Modifier.weight(1f)) { Text(uiText(R.string.migration_copy)) }
                        SakuraTonalButton(enabled = !busy && canMove, onClick = { confirm = 2 }, modifier = Modifier.weight(1f)) { Text(uiText(R.string.migration_move)) }
                    }
                    Text(uiText(R.string.migration_match_preview), style = MaterialTheme.typography.titleMedium)
                }
                items(matches.values.toList(), key = { it.original.path }) { match ->
                    ListItem(headlineContent = { Text(match.original.name) }, supportingContent = {
                        Text(match.target.name + " · " + uiText(if (match.byNumber) R.string.migration_number_match else R.string.migration_title_match))
                    })
                }
            }
        }
    }
    if (confirm != 0) SakuraAlertDialog(onDismissRequest = { confirm = 0 }, title = { Text(uiText(R.string.migration_confirm)) },
        text = { Text(uiText(if (confirm == 2) R.string.migration_move else R.string.migration_copy) + "\n\n" + uiText(R.string.migration_safety)) },
        confirmButton = { TextButton(enabled = !busy && (confirm == 1 || canMove), onClick = {
            val remove = confirm == 2
            confirm = 0
            val chosenSource = source ?: return@TextButton
            val novel = target ?: return@TextButton
            val sourceItem = originalItem ?: return@TextButton
            try {
                val targetKey = libraryKey(chosenSource.id, targetPath)
                val currentBookmarks = bookmarks.state.value.filter { it.startsWith(bookmarkPrefix) }.map { it.removePrefix(bookmarkPrefix) }
                if (remove) require(currentBookmarks.all { it in matches })
                val item = LibraryItem(chosenSource.id, targetPath, novel.novel.name, novel.novel.cover, novel.imageHeaders, targetChapters.size, if (remove) sourceItem.addedAt else System.currentTimeMillis(), novel.novel.status)
                library.migrate(fromId, fromPath, item, matches.mapValues { it.value.target }, remove)
                categories.addToCategories(listOf(targetKey), categories.state.value.assign[fromKey].orEmpty())
                bookmarks.add(currentBookmarks.mapNotNull { matches[it]?.target?.path?.let { path -> BookmarkRepository.key(chosenSource.id, targetPath, path) } })
                targetTranslator?.let { prefs.setTranslator(chosenSource.id, targetPath, it) }
                onDone(chosenSource.id, targetPath)
            } catch (e: Exception) { error = true }
        }) { Text(uiText(R.string.ui_162)) } },
        dismissButton = { TextButton(onClick = { confirm = 0 }) { Text(uiText(R.string.ui_103)) } })
}
