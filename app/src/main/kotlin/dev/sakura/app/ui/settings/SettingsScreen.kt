package dev.sakura.app.ui.settings

import androidx.compose.foundation.layout.height

import dev.sakura.app.uiText

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.sakura.app.R
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.Provider
import dev.sakura.app.data.TranslationPrefs
import dev.sakura.plugin.AppLog
import org.koin.androidx.compose.koinViewModel

/** Данные для подписей на главной странице настроек. */
class SettingsHubViewModel(
    val translation: TranslationPrefs,
    val categories: CategoryRepository,
    val downloads: ChapterDownloads,
) : ViewModel()

/** Вкладка «Настройки»: список разделов с подписями. Каждый раздел открывается отдельной страницей. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onOpen: (route: String) -> Unit, vm: SettingsHubViewModel = koinViewModel()) {
    val tr by vm.translation.state.collectAsStateWithLifecycle()
    val cats by vm.categories.state.collectAsStateWithLifecycle()
    val downloaded by vm.downloads.state.collectAsStateWithLifecycle()
    val logsOn by AppLog.enabledFlow.collectAsStateWithLifecycle()

    Scaffold(topBar = { TopAppBar(title = { Text(uiText(R.string.ui_192)) }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle(uiText(R.string.ui_395))
            HubItem(Icons.Default.Palette, uiText(R.string.ui_381), uiText(R.string.ui_396)) { onOpen("settings/appearance") }
            HubItem(Icons.AutoMirrored.Filled.Label, uiText(R.string.ui_207), uiText(R.string.ui_397, cats.categories.count { !it.system })) { onOpen("settings/library") }
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))

            SectionTitle(uiText(R.string.ui_392))
            HubItem(Icons.Default.TextFields, uiText(R.string.ui_365), uiText(R.string.ui_393)) { onOpen("settings/reader") }
            HubItem(Icons.Default.Translate, uiText(R.string.ui_004), uiText(R.string.ui_394, Provider.byId(tr.provider).title, dev.sakura.app.data.Languages.title(tr.target))) { onOpen("settings/translation") }
            HubItem(Icons.Default.Update, uiText(R.string.feed_updates), uiText(R.string.update_settings_summary)) { onOpen("settings/updates") }
            HubItem(Icons.Default.Recommend, uiText(R.string.feed_recommendations), uiText(R.string.recommend_settings_summary)) { onOpen("settings/recommendations") }
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))

            SectionTitle(uiText(R.string.ui_398))
            HubItem(Icons.Default.Wifi, uiText(R.string.network_title), uiText(R.string.network_summary)) { onOpen("settings/network") }
            HubItem(Icons.Default.Storage, stringResource(R.string.storage_title), uiText(R.string.ui_007, downloaded.size)) { onOpen("settings/storage") }
            HubItem(Icons.Default.Download, stringResource(R.string.queue_title), stringResource(R.string.queue_subtitle)) { onOpen("settings/downloads") }
            HubItem(Icons.Default.BarChart, stringResource(R.string.stats_title), stringResource(R.string.stats_subtitle)) { onOpen("settings/statistics") }
            HubItem(Icons.Default.Backup, uiText(R.string.ui_323), uiText(R.string.ui_399)) { onOpen("settings/backup") }
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))

            SectionTitle(uiText(R.string.ui_400))
            HubItem(Icons.Default.BugReport, uiText(R.string.ui_382), if (logsOn) uiText(R.string.ui_401) else uiText(R.string.ui_402)) { onOpen("settings/logs") }
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))

            HubItem(Icons.Default.Info, uiText(R.string.ui_403), uiText(R.string.ui_404)) { onOpen("settings/about") }
        }
    }
}

@Composable
private fun HubItem(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        leadingContent = { SettingsIcon(icon) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
        color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}


