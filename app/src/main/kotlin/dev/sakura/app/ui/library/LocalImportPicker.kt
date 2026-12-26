package dev.sakura.app.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import dev.sakura.app.data.LocalImportCandidate
import dev.sakura.app.data.LocalNovelImporter
import dev.sakura.app.data.LocalUpdateChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal data class LocalImportPicker(val importing: Boolean, val open: () -> Unit)

/** Both library imports and targeted book updates share the same picker and confirmation flow. */
@Composable
internal fun rememberLocalImportPicker(
    targetId: String? = null,
    onImported: (String) -> Unit,
    onError: suspend () -> Unit,
): LocalImportPicker {
    val importer: LocalNovelImporter = koinInject()
    val scope = rememberCoroutineScope()
    val result by rememberUpdatedState(onImported)
    val error by rememberUpdatedState(onError)
    var importing by remember { mutableStateOf(false) }
    var choice by remember {
        mutableStateOf<Pair<List<LocalImportCandidate>, CompletableDeferred<LocalUpdateChoice?>>?>(null)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) scope.launch {
            importing = true
            try {
                val id = importer.import(uri, targetId = targetId) { candidates ->
                    withContext(Dispatchers.Main) {
                        val pending = CompletableDeferred<LocalUpdateChoice?>()
                        choice = candidates to pending
                        try { pending.await() } finally { choice = null }
                    }
                }
                result(id)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                dev.sakura.plugin.AppLog.w("local-import", "Local import failed", e)
                error()
            } finally { importing = false }
        }
    }
    choice?.let { (candidates, pending) ->
        LocalBookUpdateDialog(candidates, onDismiss = { pending.cancel() }, onConfirm = { pending.complete(it) })
    }
    return LocalImportPicker(importing) { if (!importing) picker.launch(arrayOf("*/*")) }
}
