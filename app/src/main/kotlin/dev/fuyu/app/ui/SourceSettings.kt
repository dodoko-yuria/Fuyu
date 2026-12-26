package dev.fuyu.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.fuyu.app.source.MangaServices
import dev.fuyu.app.source.SourceBrowserRequired
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import dev.sakura.app.R
import dev.sakura.app.uiText
import org.koitharu.kotatsu.parsers.config.ConfigKey

@Composable
fun SourceSettings(services: MangaServices, sourceName: String, back: () -> Unit) {
    val context = LocalContext.current
    val source = remember(sourceName) { services.source(sourceName) }
    val keys = remember(sourceName) {
        if (source == null) emptyList() else runCatching {
            val parser = services.parsers.newParserInstance(source)
            val keys = mutableListOf<ConfigKey<*>>(parser.configKeyDomain)
            parser.onCreateConfig(keys)
            keys.distinctBy { it.key }
        }.getOrDefault(emptyList())
    }
    val prefs = remember(sourceName) { context.getSharedPreferences("manga_source_" + sourceName, Context.MODE_PRIVATE) }
    var revision by remember { mutableIntStateOf(0) }
    val browserAction = remember(sourceName, revision) {
        source?.let {
            runCatching {
                val parser = services.parsers.newParserInstance(it)
                val domain = parser.domain
                val url = (if (domain.startsWith("http://") || domain.startsWith("https://")) domain else "https://" + domain)
                    .toHttpUrlOrNull() ?: return@runCatching null
                SourceBrowserRequired(url.toString(), parser.getRequestHeaders()["User-Agent"])
            }.getOrNull()
        }
    }
    var editing by remember { mutableStateOf<ConfigKey<*>?>(null) }
    PageScaffold(source?.title ?: uiText(R.string.manga_source_settings), back) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (browserAction != null) item {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SourceBrowserButton(browserAction) { revision++ }
                }
            }
            items(keys, key = { it.key }) { key ->
                val label = when (key) {
                    is ConfigKey.Domain -> uiText(R.string.manga_domain)
                    is ConfigKey.UserAgent -> "User-Agent"
                    is ConfigKey.ShowSuspiciousContent -> uiText(R.string.manga_suspicious)
                    is ConfigKey.SplitByTranslations -> uiText(R.string.manga_split)
                    is ConfigKey.PreferredImageServer -> uiText(R.string.manga_image_server)
                    is ConfigKey.DisableUpdateChecking -> uiText(R.string.manga_disable_updates)
                    is ConfigKey.InterceptCloudflare -> uiText(R.string.manga_cloudflare)
                }
                val current = remember(key, revision) { services.parsers.getConfig(source!!)[key] }
                if (key.defaultValue is Boolean) {
                    val checked = current as Boolean
                    ListItem(headlineContent = { Text(label) }, trailingContent = { Switch(checked, null) },
                        modifier = Modifier.clickable {
                            prefs.edit().putBoolean(key.key, !checked).apply()
                            revision++
                        })
                } else {
                    ListItem(headlineContent = { Text(label) }, supportingContent = { Text(current?.toString().orEmpty()) },
                        modifier = Modifier.clickable { editing = key })
                }
            }
        }
    }
    val key = editing
    if (key != null) {
        var value by remember(key) { mutableStateOf(services.parsers.getConfig(source!!)[key]?.toString().orEmpty()) }
        AlertDialog(onDismissRequest = { editing = null }, title = {
            Text(if (key is ConfigKey.Domain) uiText(R.string.manga_domain) else key.key)
        }, text = {
            Column {
                OutlinedTextField(value, { value = it }, singleLine = true)
                if (key is ConfigKey.Domain) key.presetValues.forEach { domain ->
                    Text(domain, Modifier.fillMaxWidth().clickable { value = domain }.padding(8.dp))
                }
            }
        }, confirmButton = {
            TextButton(onClick = {
                prefs.edit().putString(key.key, value.trim()).apply()
                revision++
                editing = null
            }) { Text(uiText(R.string.manga_save)) }
        }, dismissButton = { TextButton(onClick = { editing = null }) { Text(uiText(R.string.manga_cancel)) } })
    }
}
