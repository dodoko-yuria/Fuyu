// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import java.util.Locale

internal data class SettingsSearchEntry(val label: Int, val page: SettingsPage, val section: Int,
    val keywords: String = "", val hint: Int? = null)

private val entries = listOf(
    SettingsSearchEntry(R.string.language_title, SettingsPage.APPEARANCE, R.string.settings_appearance, "язык локализация language locale"),
    SettingsSearchEntry(R.string.startup_title, SettingsPage.APPEARANCE, R.string.settings_appearance, "запуск startup"),
    SettingsSearchEntry(R.string.ui_405, SettingsPage.APPEARANCE, R.string.settings_appearance, "тема светлая тёмная amoled theme dark light"),
    SettingsSearchEntry(R.string.palette_title, SettingsPage.APPEARANCE, R.string.settings_appearance,
        "цвет палитра тема color palette scheme material you winter зима снег"),
    SettingsSearchEntry(R.string.main_tabs_order, SettingsPage.APPEARANCE, R.string.settings_appearance, "вкладки порядок tabs order"),
    SettingsSearchEntry(R.string.theme_schedule, SettingsPage.APPEARANCE, R.string.settings_appearance, "расписание день ночь schedule"),
    SettingsSearchEntry(R.string.fuyu_reader_mode, SettingsPage.READER, R.string.reader_defaults, "режим чтения webtoon pages"),
    SettingsSearchEntry(R.string.manga_trim, SettingsPage.READER, R.string.reader_defaults, "обрезка полей crop"),
    SettingsSearchEntry(R.string.reader_volume_keys, SettingsPage.READER, R.string.reader_defaults, "громкость клавиши volume"),
    SettingsSearchEntry(R.string.fuyu_invert_volume, SettingsPage.READER, R.string.reader_defaults, "громкость volume"),
    SettingsSearchEntry(R.string.reader_keep_awake, SettingsPage.READER, R.string.reader_defaults, "экран сон awake sleep"),
    SettingsSearchEntry(R.string.reader_lock_orientation, SettingsPage.READER, R.string.reader_defaults, "поворот экран portrait landscape orientation"),
    SettingsSearchEntry(R.string.reader_hidden_images, SettingsPage.READER, R.string.reader_defaults, "скрытие баннер реклама hidden images ads restore"),
    SettingsSearchEntry(R.string.reader_adaptive_pace, SettingsPage.READER, R.string.reader_defaults, "автопрокрутка темп autoscroll pace"),
    SettingsSearchEntry(R.string.reader_custom_brightness, SettingsPage.READER, R.string.reader_defaults, "яркость brightness"),
    SettingsSearchEntry(R.string.reader_custom_zones, SettingsPage.READER, R.string.reader_defaults, "нажатия зоны tap zones"),
    SettingsSearchEntry(R.string.download_network_policy, SettingsPage.NETWORK, R.string.network_title, "загрузка сеть wifi download"),
    SettingsSearchEntry(R.string.port_preload_hint, SettingsPage.NETWORK, R.string.network_title, "предзагрузка сеть preload"),
    SettingsSearchEntry(R.string.network_proxy, SettingsPage.NETWORK, R.string.network_title, "прокси proxy"),
    SettingsSearchEntry(R.string.network_dns, SettingsPage.NETWORK, R.string.network_title, "днс dns"),
    SettingsSearchEntry(R.string.network_clear_cookies, SettingsPage.NETWORK, R.string.network_title, "куки cookies очистка"),
    SettingsSearchEntry(R.string.fuyu_auto_cleanup, SettingsPage.STORAGE, R.string.fuyu_storage, "автоочистка загрузок cleanup"),
    SettingsSearchEntry(R.string.port_storage_folder, SettingsPage.STORAGE, R.string.fuyu_storage, "папка каталог загрузки storage folder"),
    SettingsSearchEntry(R.string.kt_download_format, SettingsPage.STORAGE, R.string.fuyu_storage, "cbz архив формат download"),
    SettingsSearchEntry(R.string.port_verify, SettingsPage.STORAGE, R.string.fuyu_storage, "проверка файлов verify"),
    SettingsSearchEntry(R.string.fuyu_page_export_folder, SettingsPage.STORAGE, R.string.fuyu_storage, "галерея экспорт folder export"),
    SettingsSearchEntry(R.string.port_page_cache, SettingsPage.STORAGE, R.string.fuyu_storage, "кэш кеш страницы cache pages"),
    SettingsSearchEntry(R.string.port_other_cache, SettingsPage.STORAGE, R.string.fuyu_storage, "кэш кеш cache"),
    SettingsSearchEntry(R.string.port_delete_data, SettingsPage.STORAGE, R.string.fuyu_storage, "кэш кеш очистка cache", R.string.port_delete_hint),
    SettingsSearchEntry(R.string.port_interval, SettingsPage.UPDATES, R.string.port_updates, "расписание interval"),
    SettingsSearchEntry(R.string.port_constraints, SettingsPage.UPDATES, R.string.port_updates, "сеть wifi условия"),
    SettingsSearchEntry(R.string.update_metadata, SettingsPage.UPDATES, R.string.port_updates, "метаданные metadata", R.string.port_metadata_hint),
    SettingsSearchEntry(R.string.update_notifications, SettingsPage.UPDATES, R.string.port_updates, "уведомления notifications", R.string.port_notifications_hint),
    SettingsSearchEntry(R.string.kt_auto_download, SettingsPage.UPDATES, R.string.port_updates, "автоматические загрузки auto download", R.string.kt_auto_download_hint),
    SettingsSearchEntry(R.string.port_skip_completed, SettingsPage.UPDATES, R.string.port_updates, "прочитано completed", R.string.port_skip_completed_hint),
    SettingsSearchEntry(R.string.update_skip_read, SettingsPage.UPDATES, R.string.port_updates, "прочитано read", R.string.port_skip_read_hint),
    SettingsSearchEntry(R.string.recommend_personal, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "рекомендации персональные personal"),
    SettingsSearchEntry(R.string.recommend_exclude_read, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "прочитанные read"),
    SettingsSearchEntry(R.string.recommend_exclude_library, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "библиотека library"),
    SettingsSearchEntry(R.string.recommend_adult, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "взрослые 18 adult"),
    SettingsSearchEntry(R.string.recommend_wifi, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "сеть wifi"),
    SettingsSearchEntry(R.string.recommend_notifications, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "уведомления notifications"),
    SettingsSearchEntry(R.string.recommend_share, SettingsPage.RECOMMENDATIONS, R.string.fuyu_recommendations, "передача приватность privacy", R.string.port_recommend_share_hint),
    SettingsSearchEntry(R.string.fuyu_clear_cache, SettingsPage.DELETE_DATA, R.string.port_delete_data, "кэш кеш очистить cache clear"),
)

internal fun settingsSearchMatches(query: String, title: String, section: String, keywords: String): Boolean {
    fun normalize(s: String) = s.lowercase(Locale.ROOT).replace('ё', 'е')
    val words = normalize(query).trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    val haystack = normalize("$title $section $keywords")
    return words.all { it in haystack }
}

internal val LocalSettingsTarget = compositionLocalOf<Int?> { null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.settingsAnchor(label: Int): Modifier = settingsAnchor(uiText(label))

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.settingsAnchor(label: String): Modifier {
    val target = LocalSettingsTarget.current
    if (target == null || uiText(target) != label) return this
    val requester = remember(target) { BringIntoViewRequester() }
    LaunchedEffect(requester) {
        withFrameNanos { }
        requester.bringIntoView()
    }
    return this.bringIntoViewRequester(requester)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSearchScreen(query: String, change: (String) -> Unit, list: LazyListState,
    onBack: () -> Unit, open: (SettingsSearchEntry) -> Unit) {
    val results = entries.filter { settingsSearchMatches(query, uiText(it.label), uiText(it.section),
        it.keywords + " " + (it.hint?.let { hint -> uiText(hint) } ?: "")) }
    SuppressWinterDecoration()
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.settings_search)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(query, change, singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) },
                label = { Text(uiText(R.string.settings_search)) }, modifier = Modifier.fillMaxWidth().padding(16.dp))
            LazyColumn(state = list) {
                items(results, key = { "${it.page}:${it.label}" }) { entry ->
                    ListItem(headlineContent = { Text(uiText(entry.label)) }, supportingContent = { Text(uiText(entry.section)) },
                        modifier = Modifier.clickable { open(entry) })
                }
            }
        }
    }
}
