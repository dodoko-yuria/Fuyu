// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.parsers.model.Manga

private fun openExternalSite(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@Composable
internal fun ShikimoriSettings(vm: MangaViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val tracker = vm.tracker
    val account by tracker.account.collectAsStateWithLifecycle()
    val notice by tracker.notice.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf(tracker.clientId) }
    var disconnect by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    SettingsScaffold("Shikimori", onBack) {
        Text(uiText(R.string.kt_shiki_hint), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        if (account == null) {
            OutlinedTextField(id, { id = it.trim().take(128) }, label = { Text("Client ID") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Text(uiText(R.string.kt_shiki_redirect, ShikimoriTracker.REDIRECT), Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { openExternalSite(context, "https://shikimori.io/oauth/applications") },
                modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.kt_register_app)) }
            Button(enabled = id.matches(Regex("[A-Za-z0-9_-]{1,128}")), onClick = {
                try { openExternalSite(context, tracker.authorize(id).toString()) } catch (_: Exception) { failed = true }
            }, modifier = Modifier.padding(16.dp)) { Text(uiText(R.string.kt_sign_in)) }
        } else {
            Text(account!!.name, Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = tracker::retryPending, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(uiText(R.string.kt_sync_pending))
            }
            TextButton(onClick = { disconnect = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(uiText(R.string.kt_disconnect))
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed || notice == "auth_failed" || notice == "revoke_failed") {
            Text(uiText(if (notice == "revoke_failed") R.string.kt_revoke_failed else R.string.fuyu_operation_failed),
                Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
    }
    if (disconnect) FuyuAlertDialog(onDismissRequest = { disconnect = false },
        title = { Text(uiText(R.string.kt_disconnect)) }, text = { Text(uiText(R.string.kt_disconnect_hint)) },
        confirmButton = { TextButton(onClick = {
            disconnect = false
            scope.launch { busy = true; tracker.disconnect(); busy = false }
        }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = { disconnect = false }) { Text(uiText(R.string.action_cancel)) } })
}

@Composable
internal fun ShikimoriLinkDialog(manga: Manga, vm: MangaViewModel, onDismiss: () -> Unit) {
    val tracker = vm.tracker
    val account by tracker.account.collectAsStateWithLifecycle()
    val revision by tracker.linksChanged.collectAsStateWithLifecycle()
    val existing = remember(manga, revision) { tracker.link(manga) }
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(manga.title) }
    var results by remember { mutableStateOf<List<TrackerTitle>>(emptyList()) }
    var selected by remember { mutableStateOf<TrackerTitle?>(null) }
    var status by remember { mutableStateOf<TrackerStatus?>(null) }
    var remote by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val options = remember(manga) { vm.titlePreferences(manga) }
    val chapters = manga.chapters.orEmpty()
    val branch = options.branch ?: chapters.firstOrNull()?.let(::chapterBranch).orEmpty()
    val inBranch = chapters.filter { chapterBranch(it) == branch }
    val translator = options.translator ?: translatorCounts(inBranch).firstOrNull()?.first.orEmpty()
    LaunchedEffect(selected?.id) {
        ready = false; remote = null
        val title = selected ?: return@LaunchedEffect
        try { remote = tracker.remoteStatus(title.id); ready = true }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text("Shikimori") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (account == null) Text(uiText(R.string.kt_shiki_connect_first))
            else {
                if (existing != null && selected == null) {
                    Text(uiText(R.string.kt_linked_id, existing.target))
                    if (existing.conflict) Text(uiText(R.string.kt_status_conflict), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { tracker.unlink(manga) }) { Text(uiText(R.string.kt_unlink)) }
                }
                OutlinedTextField(query, { query = it.take(200) }, singleLine = true,
                    label = { Text(uiText(R.string.action_search)) }, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = query.isNotBlank() && !busy, onClick = {
                    scope.launch {
                        busy = true; failed = false; selected = null
                        try { results = tracker.search(query) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }) { Text(uiText(R.string.action_search)) }
                results.forEach { title ->
                    SettingsRadioRow("$title · #${title.id}", selected == title) { selected = title; status = null; failed = false }
                }
                if (selected != null && ready) {
                    Text(uiText(R.string.kt_remote_status, remote ?: "—"), style = MaterialTheme.typography.bodySmall)
                    SettingsRadioRow(uiText(R.string.kt_keep_status), status == null) { status = null }
                    TrackerStatus.entries.forEach { value ->
                        SettingsRadioRow(uiText(statusLabel(value)), status == value) { status = value }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text(uiText(R.string.fuyu_operation_failed), color = MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = {
        TextButton(enabled = account != null && selected != null && ready && !busy, onClick = {
            try {
                tracker.bind(manga, selected!!.id, branch, translator, status, remote)
                onDismiss()
            } catch (_: Exception) { failed = true }
        }) { Text(uiText(R.string.action_apply)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.action_cancel)) } })
}

private fun statusLabel(status: TrackerStatus): Int = when (status) {
    TrackerStatus.PLANNED -> R.string.kt_status_planned
    TrackerStatus.READING -> R.string.kt_status_reading
    TrackerStatus.RE_READING -> R.string.kt_status_rereading
    TrackerStatus.COMPLETED -> R.string.kt_status_completed
    TrackerStatus.ON_HOLD -> R.string.kt_status_hold
    TrackerStatus.DROPPED -> R.string.kt_status_dropped
}
