// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.allowHardware
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.model.Manga

private data class CoverChoice(val manga: Manga? = null, val uri: Uri? = null, val current: Boolean = false) {
    val url get() = manga?.largeCoverUrl ?: manga?.coverUrl
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlternativeCovers(original: Manga, current: Manga, vm: MangaViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val enabled by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    val choices = remember(original) { mutableStateListOf(CoverChoice(current, current = true)) }
    val hashes = remember(original) { mutableListOf<Long>() }
    val urls = remember(original) { mutableSetOf<String>() }
    var selected by remember { mutableStateOf<CoverChoice?>(null) }
    var busy by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(true) }
    var failed by remember { mutableIntStateOf(0) }
    var applyError by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) selected = CoverChoice(uri = uri)
    }
    suspend fun add(manga: Manga) {
        val url = (manga.largeCoverUrl ?: manga.coverUrl)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (!urls.add(url)) return
        val request = ImageRequest.Builder(context).data(url).size(128, 192).allowHardware(false)
            .httpHeaders(NetworkHeaders.Builder().set(MANGA_SOURCE_HEADER, manga.source.name).build()).build()
        val hash = try {
            val image = (vm.coverLoader.execute(request) as? SuccessResult)?.image ?: return
            withContext(Dispatchers.Default) { coverHash(image.toBitmap()) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (hash != null && hashes.any { similarCovers(it, hash) }) return
        if (hash != null) hashes += hash
        if (!choices.any { it.url == url }) choices += CoverChoice(manga)
    }
    LaunchedEffect(original, enabled, attempt) {
        searching = true
        failed = 0
        try {
            // Reserve the current cover before results arrive.
            val url = current.largeCoverUrl ?: current.coverUrl
            if (url != null && url !in urls) {
                val request = mangaCoverRequest(context, current, true).newBuilder().size(128, 192).allowHardware(false).build()
                val image = (vm.coverLoader.execute(request) as? SuccessResult)?.image
                if (image != null) hashes += withContext(Dispatchers.Default) { coverHash(image.toBitmap()) }
                urls += url
            }
            val names = (original.altTitles + original.title).mapTo(hashSetOf(), ::searchIdentity)
            val limit = Semaphore(4)
            kotlinx.coroutines.coroutineScope {
                vm.sources.filter { it.name in enabled && it != original.source }.forEach { source ->
                    launch {
                        limit.withPermit {
                            try {
                                vm.searchSource(source, original.title).filter { candidate ->
                                    (candidate.altTitles + candidate.title).any { searchIdentity(it) in names }
                                }.take(12).forEach { add(it) }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failed++ }
                        }
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed++ }
        finally { searching = false }
    }
    fun apply(choice: CoverChoice) {
        if (choice.current) { onClose(); return }
        busy = true; applyError = false
        scope.launch {
            try {
                when {
                    choice.uri != null -> vm.applyCoverFile(original, choice.uri)
                    choice.manga != null -> vm.applyAlternativeCover(original, choice.manga)
                }
                onClose()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { applyError = true }
            finally { busy = false }
        }
    }
    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(topBar = {
            TopAppBar(title = { Text(uiText(R.string.cover_choices)) }, navigationIcon = {
                IconButton(onClick = onClose, enabled = !busy) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
            }, actions = {
                TextButton(onClick = { file.launch(arrayOf("image/*")) }, enabled = !busy) { Text(uiText(R.string.edit_choose_cover)) }
                TextButton(onClick = {
                    try { vm.resetCover(original); onClose() } catch (_: Exception) { applyError = true }
                }, enabled = !busy) { Text(uiText(R.string.edit_default_cover)) }
            })
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                if (searching || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed > 0) TextButton(onClick = { attempt++ }) { Text(uiText(R.string.manga_retry)) }
                if (applyError) Text(uiText(R.string.fuyu_operation_failed), color = MaterialTheme.colorScheme.error)
                LazyVerticalGrid(columns = GridCells.Adaptive(110.dp), contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(choices) { choice ->
                        Column(Modifier.clickable { selected = choice; applyError = false }) {
                            val m = choice.manga
                            if (m != null) MangaCover(m, vm.coverLoader, Modifier.fillMaxWidth().aspectRatio(2f / 3f), large = true)
                            Text(if (choice.current) uiText(R.string.cover_current) else m?.source?.name.orEmpty(),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        selected?.let { choice ->
            AlertDialog(onDismissRequest = { if (!busy) selected = null },
                text = {
                    val request = remember(choice) {
                        if (choice.uri != null) ImageRequest.Builder(context).data(choice.uri).build()
                        else mangaCoverRequest(context, requireNotNull(choice.manga), true)
                    }
                    AsyncImage(model = request, contentDescription = null, modifier = Modifier.fillMaxWidth().height(360.dp),
                        imageLoader = vm.coverLoader, contentScale = ContentScale.Fit)
                }, confirmButton = { TextButton(onClick = { apply(choice) }, enabled = !busy) { Text(uiText(R.string.action_apply)) } },
                dismissButton = { TextButton(onClick = { selected = null }, enabled = !busy) { Text(uiText(R.string.action_cancel)) } })
        }
    }
}
