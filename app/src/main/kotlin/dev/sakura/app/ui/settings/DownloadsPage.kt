package dev.sakura.app.ui.settings

import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Cookie

import androidx.compose.foundation.layout.height

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.data.OperationHistory
import dev.sakura.app.data.OverridesRepository
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.coverModel
import dev.sakura.app.ui.NovelTitle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import dev.sakura.app.uiText

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.sakura.app.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.DownloadProgress
import dev.sakura.app.data.HistoryRepository
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.TranslationCache
import dev.sakura.app.data.TranslationQueue
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel

/** Скачанные главы одного романа. */
data class DownloadedNovel(val pluginId: String, val path: String, val title: String, val chapters: Int, val translated: Int, val textBytes: Long, val imageBytes: Long, val translationBytes: Long) {
    val bytes: Long get() = textBytes + imageBytes + translationBytes
}

/** Строка очереди: какая глава качается или не скачалась (message не null) и почему. */
data class QueueItem(val key: String, val novel: String, val chapter: String, val kind: String, val message: String? = null, val cover: String? = null, val headers: Map<String, String> = emptyMap(), val customCover: String? = null, val time: Long = 0)

class DownloadsViewModel(
    private val downloads: ChapterDownloads,
    private val library: LibraryRepository,
    private val history: HistoryRepository,
    private val cache: NovelCache,
    private val translations: TranslationCache,
    private val translationQueue: TranslationQueue,
    private val operations: OperationHistory,
    private val overrides: OverridesRepository,
) : ViewModel() {
    private val _items = MutableStateFlow<List<DownloadedNovel>?>(null)
    /** null, пока список считается (размеры берутся с диска). */
    val items: StateFlow<List<DownloadedNovel>?> = _items.asStateFlow()

    private val _active = MutableStateFlow<List<QueueItem>>(emptyList())
    /** Главы, которые скачиваются сейчас или стоят в очереди. */
    val active: StateFlow<List<QueueItem>> = _active.asStateFlow()

    private val _failed = MutableStateFlow<List<QueueItem>>(emptyList())
    /** Главы, которые не удалось скачать, с причиной. */
    val failed: StateFlow<List<QueueItem>> = _failed.asStateFlow()

    val progress: StateFlow<DownloadProgress> = downloads.progress
    val translationProgress = translationQueue.progress
    val wifiOnly = downloads.wifiOnly
    val waitingForWifi = downloads.waitingForWifi
    fun setWifiOnly(value: Boolean) = downloads.setWifiOnly(value)
    private val _completed = MutableStateFlow<List<QueueItem>>(emptyList())
    val completed = _completed.asStateFlow()
    fun clearCompleted() = operations.clear()
    private var watchingQueueHistory = false
    fun watchQueueHistory() {
        if (watchingQueueHistory) return
        watchingQueueHistory = true
        viewModelScope.launch {
            operations.entries.collect { entries ->
                _completed.value = withContext(Dispatchers.IO) {
                    entries.values.sortedByDescending { it.time }.map { entry ->
                        queueItem(entry.key, uiText(if (entry.translated) R.string.ui_121 else R.string.ui_337), null).copy(time = entry.time)
                    }
                }
            }
        }
    }
    fun cancelAll() { downloads.cancelAll(); translationQueue.cancelAll() }
    val folder = downloads.folder
    val folderName: String? get() = downloads.folderName
    val includeImages = downloads.includeImages
    val maintenance = downloads.maintenance
    val downloading = downloads.busy
    val storageRevision = downloads.revision
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError = _storageError.asStateFlow()
    private val _storageBusy = MutableStateFlow(false)
    val storageBusy = _storageBusy.asStateFlow()
    private val _storageMessage = MutableStateFlow<String?>(null)
    val storageMessage = _storageMessage.asStateFlow()
    fun setImages(value: Boolean) = downloads.setIncludeImages(value)
    fun clearPages() = storageAction { cache.clearPages(); downloads.refreshInventory() }
    fun refreshSizes() { viewModelScope.launch(Dispatchers.IO) { downloads.refreshInventory() } }
    data class ChapterSize(val name: String, val text: Long, val translated: Long)
    suspend fun chapterSizes(n: DownloadedNovel): List<ChapterSize> = withContext(Dispatchers.IO) {
        val prefix = "${n.pluginId}|${n.path}|"
        val originals = downloads.state.value.filter { it.startsWith(prefix) }
        val translated = translations.keys.value.filterTo(LinkedHashSet()) { it.startsWith(prefix) }
        val sizes = downloads.textSizes(originals)
        val chapters = cache.get(n.pluginId, n.path)?.novel?.chapters.orEmpty().associateBy { it.path }
        (originals + translated).distinct().map { key ->
            val path = key.split('|', limit = 3).last()
            ChapterSize(chapters[path]?.name ?: path.substringAfterLast('/'), sizes[key] ?: 0L, if (key in translated) translations.sizeOf(key) else 0L)
        }
    }
    fun repairStorage() = storageAction { downloads.repairStorage(); translations.repairIndex(); downloads.refreshInventory() }
    fun moveTo(uri: Uri?) = storageAction { downloads.moveTo(uri) }
    private fun storageAction(action: suspend () -> Unit) {
        if (_storageBusy.value) return
        _storageBusy.value = true
        _storageMessage.value = null
        viewModelScope.launch {
            _storageError.value = null
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { _storageError.value = uiText(R.string.ui_335) }
            finally { _storageBusy.value = false }
        }
    }

    private var watchingStorage = false
    fun watchStorage() {
        if (watchingStorage) return
        watchingStorage = true
        // Скачанные и переведённые главы собираются в один список по романам.
        viewModelScope.launch { combine(downloads.state, translations.keys, downloads.revision, translations.revision) { d, t, _, _ -> d to t }.collect { (d, t) ->
            try { refresh(d, t) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { _items.value = null; _storageError.value = uiText(R.string.ui_336) }
        } }
    }
    init {
        viewModelScope.launch { downloads.errors.collect { _storageError.value = it } }
        viewModelScope.launch {
            combine(downloads.busy, translationQueue.busy) { d, t -> d to t }.collect { (d, t) ->
                val phases = translationQueue.operations.value
                _active.value = d.sorted().map { queueItem(it, uiText(R.string.ui_337), null) } + t.sorted().map { queueItem(it, phases[it]?.description() ?: uiText(R.string.operation_waiting), null) }
            }
        }
        viewModelScope.launch {
            translationQueue.operations.collect { phases ->
                _active.update { list -> list.map { item -> phases[item.key]?.takeIf { it.phase.running }?.let { item.copy(kind = it.description()) } ?: item } }
            }
        }
        viewModelScope.launch {
            combine(downloads.failures, translationQueue.failures) { d, t -> d to t }.collect { (d, t) ->
                _failed.value = d.map { queueItem(it.key, uiText(R.string.ui_337), it.message) } + t.map { queueItem(it.key, uiText(R.string.ui_121), it.message) }
            }
        }
    }

    private suspend fun refresh(downloaded: Set<String>, translated: Set<String>) {
        val list = withContext(Dispatchers.IO) {
            val groups = (downloaded + translated).groupBy { k -> k.split('|', limit = 3).take(2).joinToString("|") }
            val sizesByNovel = downloads.sizesByNovel(groups)
            val libraryTitles = library.state.value.items.associate { "${it.pluginId}|${it.path}" to it.name }
            val historyTitles = history.state.value.associate { "${it.pluginId}|${it.path}" to it.name }
            groups.map { (novelKey, chapterKeys) ->
                val (pluginId, path) = novelKey.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                val sizes = sizesByNovel.getValue(novelKey)
                DownloadedNovel(
                    pluginId, path, libraryTitles[novelKey] ?: historyTitles[novelKey]
                        ?: cache.get(pluginId, path)?.novel?.name
                        ?: path.trimEnd('/').substringAfterLast('/').ifEmpty { path },
                    chapters = chapterKeys.count { it in downloaded },
                    translated = chapterKeys.count { it in translated },
                    textBytes = sizes.text, imageBytes = sizes.images,
                    translationBytes = chapterKeys.filter { it in translated }.sumOf { translations.sizeOf(it) },
                )
            }.sortedBy { it.title.lowercase() }
        }
        _items.value = list
    }

    /** Название романа и главы по ключу главы; если названия нет в кэше, показываем хвост пути. */
    private suspend fun queueItem(key: String, kind: String, message: String?): QueueItem = withContext(Dispatchers.IO) {
        val parts = key.split('|', limit = 3)
        val pluginId = parts[0]
        val novelPath = parts.getOrElse(1) { "" }
        val chapterPath = parts.getOrElse(2) { "" }
        val cached = cache.get(pluginId, novelPath)
        val chapterName = cached?.novel?.chapters?.firstOrNull { it.path == chapterPath }?.name
            ?: chapterPath.trimEnd('/').substringAfterLast('/').ifEmpty { chapterPath }
        val item = library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == novelPath }
        val recent = history.state.value.firstOrNull { it.pluginId == pluginId && it.path == novelPath }
        val custom = overrides.get(pluginId, novelPath)
        val title = custom?.title ?: item?.name ?: recent?.name ?: cached?.novel?.name
            ?: novelPath.trimEnd('/').substringAfterLast('/').ifEmpty { novelPath }
        QueueItem(key, title, chapterName, kind, message,
            item?.cover ?: recent?.cover ?: cached?.novel?.cover, item?.imageHeaders ?: recent?.imageHeaders ?: cached?.imageHeaders.orEmpty(), custom?.coverFile)
    }

    fun removeNovel(n: DownloadedNovel) = downloads.removeNovel(n.pluginId, n.path)

    fun removeNovelTranslations(n: DownloadedNovel) = translations.removeNovel(n.pluginId, n.path)

    fun removeAll() = downloads.remove(downloads.state.value)

    fun removeAllTranslations() = translations.remove(translations.keys.value)

    fun retryFailed() { downloads.retryFailed(); translationQueue.retryFailed() }

    fun clearFailures() { downloads.clearFailures(); translationQueue.clearFailures() }

    private fun deletionKeys(novel: DownloadedNovel?): Pair<Set<String>, Set<String>> {
        val prefix = novel?.let { "${it.pluginId}|${it.path}|" }
        return downloads.state.value.filterTo(HashSet()) { prefix == null || it.startsWith(prefix) } to
            translations.keys.value.filterTo(HashSet()) { prefix == null || it.startsWith(prefix) }
    }

    suspend fun deletionSpace(novel: DownloadedNovel?): ChapterDownloads.DeletionSpace {
        val (originals, translated) = deletionKeys(novel)
        return downloads.deletionSpace(originals, translated)
    }

    fun deleteData(novel: DownloadedNovel?, originals: Boolean, translated: Boolean) {
        if (downloads.busy.value.isNotEmpty() || translationQueue.busy.value.isNotEmpty()) return
        val keys = deletionKeys(novel)
        storageAction {
            val result = downloads.delete(if (originals) keys.first else emptySet()) +
                translations.delete(if (translated) keys.second else emptySet())
            _storageMessage.value = result.message()
        }
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> uiText(R.string.ui_338, bytes)
    bytes < 1024 * 1024 -> uiText(R.string.ui_339).format(bytes / 1024.0)
    bytes >= 1024L * 1024 * 1024 -> uiText(R.string.storage_gib).format(bytes / 1073741824.0)
    else -> uiText(R.string.ui_340).format(bytes / 1024.0 / 1024.0)
}

/** Скачанные главы по романам, очередь скачивания и ошибки. */
@Composable
fun DownloadsPage(onBack: () -> Unit, onNovel: (pluginId: String, path: String) -> Unit, vm: DownloadsViewModel = koinViewModel()) {
    androidx.compose.runtime.LaunchedEffect(vm) { vm.watchStorage() }
    val items by vm.items.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val storageRevision by vm.storageRevision.collectAsStateWithLifecycle()
    var confirmAll by remember { mutableStateOf(false) }
    val folder by vm.folder.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val displayPath by androidx.compose.runtime.produceState<String?>(null, folder) {
        value = folder?.let { raw -> withContext(Dispatchers.IO) { displayDownloadPath(Uri.parse(raw), vm.folderName.orEmpty(), context) } }
    }
    val includeImages by vm.includeImages.collectAsStateWithLifecycle()
    val maintenance by vm.maintenance.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val storageError by vm.storageError.collectAsStateWithLifecycle()
    val storageBusy by vm.storageBusy.collectAsStateWithLifecycle()
    val storageMessage by vm.storageMessage.collectAsStateWithLifecycle()
    val available = !maintenance && !storageBusy && downloading.isEmpty() && active.isEmpty()
    var moveRequested by remember { mutableStateOf(false) }
    var locationChoice by remember { mutableStateOf(false) }
    var deletionPage by remember { mutableStateOf(false) }
    var clearChoice by remember { mutableStateOf(0) }
    var clearingCookies by remember { mutableStateOf(false) }
    var clearingCookiesError by remember { mutableStateOf(false) }
    val sessionRepo: dev.sakura.plugin.PluginRepository = org.koin.compose.koinInject()
    val sessionScope = androidx.compose.runtime.rememberCoroutineScope()
    var destination by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { destination = uri; moveRequested = true }
    }
    var confirmOne by remember { mutableStateOf<DownloadedNovel?>(null) }
    var detail by remember { mutableStateOf<DownloadedNovel?>(null) }
    val chapterSizes by androidx.compose.runtime.produceState<List<DownloadsViewModel.ChapterSize>?>(null, detail) {
        value = null
        detail?.let { n ->
            try { value = vm.chapterSizes(n) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { value = emptyList() }
        }
    }

    androidx.activity.compose.BackHandler(enabled = deletionPage) { deletionPage = false }
    SettingsScaffold(stringResource(if (deletionPage) R.string.storage_delete_page else R.string.storage_title), if (deletionPage) ({ deletionPage = false }) else onBack) {
        if (!deletionPage) {
        SectionTitle(uiText(R.string.ui_341))
        ListItem(headlineContent = { Text(stringResource(R.string.storage_folder)) },
            leadingContent = { SettingsIcon(Icons.Default.Folder) },
            supportingContent = { Text(displayPath ?: if (folder == null) stringResource(R.string.storage_internal) else uiText(R.string.ui_347)) },
            modifier = Modifier.clickable(enabled = available) { locationChoice = true })
        ListItem(headlineContent = { Text(stringResource(R.string.storage_repair)) },
            leadingContent = { SettingsIcon(Icons.Default.Build) },
            modifier = Modifier.clickable(enabled = available) { vm.repairStorage() })
        ListItem(headlineContent = { Text(stringResource(R.string.storage_include_images)) },
            leadingContent = { SettingsIcon(Icons.Default.Image) },
            trailingContent = { Switch(checked = includeImages, onCheckedChange = vm::setImages, enabled = available) })
        if (maintenance || storageBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        storageError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        storageMessage?.let { Text(it, modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }

        StorageUsageSummary(items, folder, storageRevision)
        ListItem(headlineContent = { Text(stringResource(R.string.storage_delete_page)) }, leadingContent = { SettingsIcon(Icons.Default.Delete) },
            modifier = Modifier.clickable { deletionPage = true })
        } else {
        storageError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        storageMessage?.let { Text(it, modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        ListItem(headlineContent = { Text(stringResource(R.string.storage_clear_pages)) },
            leadingContent = { SettingsIcon(Icons.Default.CleaningServices) },
            supportingContent = { Text(stringResource(R.string.storage_clear_pages_hint)) },
            modifier = Modifier.clickable(enabled = available) { clearChoice = 1 })
        ListItem(headlineContent = { Text(stringResource(R.string.storage_clear_cookies)) },
            leadingContent = { SettingsIcon(Icons.Default.Cookie) },
            supportingContent = {
                Text(stringResource(if (clearingCookiesError) R.string.source_login_clear_error else R.string.storage_clear_cookies_hint))
            },
            modifier = Modifier.clickable(enabled = available && !clearingCookies) { clearChoice = 2 })
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        // --- скачанное ---
        val list = items
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { SectionTitle(uiText(R.string.ui_346)) }
            IconButton(onClick = vm::refreshSizes, enabled = available) { Icon(Icons.Default.Refresh, stringResource(R.string.storage_refresh_sizes)) }
        }
        when {
            list == null -> Text(uiText(R.string.ui_347), modifier = Modifier.padding(16.dp))
            list.isEmpty() -> Text(
                uiText(R.string.ui_348),
                modifier = Modifier.padding(16.dp),
            )
            else -> {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        uiText(R.string.ui_349, list.size, list.sumOf { it.chapters }, list.sumOf { it.translated }, formatBytes(list.sumOf { it.bytes })),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(uiText(R.string.ui_350, formatBytes(list.sumOf { it.textBytes }), formatBytes(list.sumOf { it.imageBytes }), formatBytes(list.sumOf { it.translationBytes })), style = MaterialTheme.typography.bodySmall)
                    SakuraTonalButton(onClick = { confirmAll = true }, enabled = available, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(stringResource(R.string.storage_delete_all))
                    }
                }
                list.forEach { n ->
                    ListItem(
                        headlineContent = { Text(n.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(uiText(R.string.ui_352, n.chapters, n.translated, formatBytes(n.bytes))) },
                        trailingContent = { IconButton(onClick = { confirmOne = n }, enabled = available) { Icon(Icons.Default.Delete, uiText(R.string.ui_213)) } },
                        modifier = Modifier.clickable { detail = n },
                    )
                }
            }
        }
    }
    }

    if (clearChoice != 0) SakuraAlertDialog(onDismissRequest = { clearChoice = 0 },
        title = { Text(stringResource(if (clearChoice == 1) R.string.storage_clear_pages else R.string.storage_clear_cookies)) },
        text = { Text(stringResource(if (clearChoice == 1) R.string.storage_clear_pages_hint else R.string.storage_clear_cookies_hint)) },
        confirmButton = { TextButton(enabled = available, onClick = {
            if (clearChoice == 1) vm.clearPages()
            else {
                clearingCookies = true
                clearingCookiesError = false
                sessionScope.launch {
                    try {
                        sessionRepo.clearWebSessions()
                        android.webkit.WebStorage.getInstance().deleteAllData()
                        android.webkit.CookieManager.getInstance().removeAllCookies {
                            android.webkit.CookieManager.getInstance().flush()
                            clearingCookies = false
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        clearingCookiesError = true
                        clearingCookies = false
                    }
                }
            }
            clearChoice = 0
        }) { Text(uiText(R.string.ui_213)) } },
        dismissButton = { TextButton(onClick = { clearChoice = 0 }) { Text(uiText(R.string.ui_103)) } })
    if (locationChoice) {
        SettingsOptionDialog(stringResource(R.string.storage_folder), onDismiss = { locationChoice = false }) {
            Column {
                Text(stringResource(R.string.storage_internal_warning))
                TextButton(
                    onClick = { locationChoice = false; destination = null; moveRequested = true },
                    enabled = folder != null && available,
                ) { Text(stringResource(R.string.storage_internal)) }
                TextButton(
                    onClick = { locationChoice = false; picker.launch(folder?.let { Uri.parse(it) }) },
                    enabled = available,
                ) { Text(stringResource(R.string.welcome_choose)) }
            }
        }
    }
    detail?.let { n ->
        SakuraAlertDialog(onDismissRequest = { detail = null }, title = { Text(n.title) }, text = {
            androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.fillMaxWidth().then(Modifier.heightIn(max = 420.dp))) {
                item { Text(stringResource(R.string.storage_shared_images, formatBytes(n.imageBytes)), modifier = Modifier.padding(bottom = 8.dp)) }
                val rows = chapterSizes
                if (rows == null) item { CircularProgressIndicator() }
                else items(rows.size) { i -> val row = rows[i]; ListItem(headlineContent = { Text(row.name) }, supportingContent = { Text(stringResource(R.string.storage_chapter_size, formatBytes(row.text), formatBytes(row.translated))) }, colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)) }
            }
        }, confirmButton = { TextButton(onClick = { detail = null; onNovel(n.pluginId, n.path) }) { Text(stringResource(R.string.storage_open_novel)) } }, dismissButton = { TextButton(onClick = { detail = null }) { Text(uiText(R.string.ui_103)) } })
    }
    if (moveRequested) {
        SakuraAlertDialog(onDismissRequest = { moveRequested = false }, title = { Text(stringResource(R.string.storage_move_title)) },
            text = { Text(stringResource(R.string.storage_move_warning)) },
            confirmButton = { TextButton(enabled = available, onClick = { moveRequested = false; vm.moveTo(destination) }) { Text(stringResource(R.string.storage_move)) } },
            dismissButton = { TextButton(onClick = { moveRequested = false }) { Text(uiText(R.string.ui_103)) } })
    }
    var deletionPreviewFailed by remember { mutableStateOf(false) }
    val deletionSpace by androidx.compose.runtime.produceState<ChapterDownloads.DeletionSpace?>(null, confirmAll, confirmOne, storageRevision) {
        value = null
        deletionPreviewFailed = false
        if (confirmAll || confirmOne != null) {
            try { value = vm.deletionSpace(confirmOne) }
            catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (_: Exception) { deletionPreviewFailed = true }
        }
    }
    if (confirmAll || confirmOne != null) {
        val target = confirmOne
        val space = deletionSpace
        dev.sakura.app.ui.DataDeleteDialog(
            title = if (target == null) stringResource(R.string.storage_delete_all) else uiText(R.string.ui_213),
            description = listOfNotNull(target?.title, if (deletionPreviewFailed) uiText(R.string.ui_025) else if (space == null) uiText(R.string.ui_328) else null).joinToString("\n").takeIf { it.isNotBlank() },
            originals = space?.originalCount ?: 0,
            translations = space?.translationCount ?: 0,
            originalSize = space?.originals?.let(::formatBytes) ?: stringResource(R.string.storage_unknown),
            translationSize = space?.translations?.let(::formatBytes) ?: stringResource(R.string.storage_unknown),
            sharedSize = space?.shared?.takeIf { it > 0 }?.let(::formatBytes),
            enabled = available && space != null,
            selectOriginals = false,
            onDismiss = { confirmAll = false; confirmOne = null },
            onConfirm = { originals, translated ->
                vm.deleteData(target, originals, translated)
                confirmAll = false; confirmOne = null
            },
        )
    }

}

@Composable
fun DownloadQueuePage(onBack: () -> Unit, vm: DownloadsViewModel = koinViewModel()) {
    val active by vm.active.collectAsStateWithLifecycle()
    val failed by vm.failed.collectAsStateWithLifecycle()
    val completed by vm.completed.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val translationProgress by vm.translationProgress.collectAsStateWithLifecycle()
    val waiting by vm.waitingForWifi.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(vm) { vm.watchQueueHistory() }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    SettingsScaffold(stringResource(R.string.queue_title), onBack, actions = {
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.queue_clear_completed)) }, enabled = completed.isNotEmpty(), onClick = { menu = false; confirm = true })
            }
        }
    }) {
        if (active.isEmpty() && failed.isEmpty() && completed.isEmpty()) Text(stringResource(R.string.queue_empty), modifier = Modifier.padding(16.dp))
        if (active.isNotEmpty()) {
            SectionTitle(uiText(R.string.ui_342))
            if (progress.total > 0 && progress.done + progress.failed < progress.total) Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(uiText(R.string.ui_005, progress.done + progress.failed, progress.total), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { ((progress.done + progress.failed).toFloat() / progress.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            if (translationProgress.total > 0 && translationProgress.done < translationProgress.total) {
                Text(stringResource(R.string.queue_translation_progress, translationProgress.done, translationProgress.total), modifier = Modifier.padding(horizontal = 16.dp))
                LinearProgressIndicator(progress = { (translationProgress.done.toFloat() / translationProgress.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
            TextButton(onClick = vm::cancelAll) { Text(stringResource(R.string.queue_cancel_all)) }
            OperationGroups(active, false, waiting)
        }
        if (failed.isNotEmpty()) {
            SectionTitle(uiText(R.string.ui_343, failed.size))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SakuraTonalButton(onClick = vm::retryFailed) { Text(uiText(R.string.ui_344)) }
                TextButton(onClick = vm::clearFailures) { Text(uiText(R.string.ui_345)) }
            }
            OperationGroups(failed, false)
        }
        if (completed.isNotEmpty()) {
            SectionTitle(stringResource(R.string.queue_completed))
            OperationGroups(completed, true)
        }
    }
    if (confirm) SakuraAlertDialog(onDismissRequest = { confirm = false }, title = { Text(stringResource(R.string.queue_clear_completed)) },
        text = { Text(stringResource(R.string.queue_clear_completed_desc)) },
        confirmButton = { TextButton(onClick = { vm.clearCompleted(); confirm = false }) { Text(uiText(R.string.ui_213)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.ui_103)) } })
}

@Composable
private fun OperationGroups(items: List<QueueItem>, completed: Boolean, waiting: Set<String> = emptySet()) {
    val groups = remember(items) { items.groupBy { it.key.split('|', limit = 3).take(2).joinToString("|") to it.kind } }
    groups.forEach { (group, rows) ->
        androidx.compose.runtime.key(group, completed) {
            var expanded by remember { mutableStateOf(false) }
            val first = rows.first()
            ListItem(headlineContent = { NovelTitle(first.novel) }, supportingContent = {
                Column {
                    Text(first.kind + " · " + stringResource(R.string.queue_group_count, rows.size))
                    if (!completed && rows.any { it.key in waiting }) Text(stringResource(R.string.queue_wait_wifi))
                    if (completed) Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(rows.maxOf { it.time })), style = MaterialTheme.typography.bodySmall)
                }
            }, leadingContent = { CoverImage(coverModel(first.customCover, first.cover, first.headers), Modifier.width(58.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp))) },
                trailingContent = { Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null) },
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded })
            if (expanded) rows.forEach { row ->
                ListItem(headlineContent = { Text(row.chapter) },
                    supportingContent = { row.message?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
                    trailingContent = {
                        if (completed) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                        else if (row.message == null && row.key !in waiting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    })
            }
        }
    }
}

private fun displayDownloadPath(uri: Uri, suffix: String, context: android.content.Context): String {
    val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    if (uri.authority == "com.android.externalstorage.documents" && id != null) {
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "").trim('/')
        return listOf(if (volume == "primary") "" else volume, path, suffix).filter { it.isNotBlank() }.joinToString("/")
    }
    // SAF providers can expose opaque IDs, not filesystem paths.
    val provider = uri.authority.orEmpty()
    val contextLabel = runCatching { androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull().orEmpty()
    return listOf(provider, contextLabel, suffix).filter { it.isNotBlank() }.joinToString("/")
}
