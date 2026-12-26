package dev.sakura.app.ui.feed

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import dev.sakura.app.ui.settings.SettingsIcon
import androidx.compose.ui.graphics.vector.ImageVector

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.*
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.settings.SettingsRadioDialog
import dev.sakura.app.ui.settings.SettingsScaffold
import dev.sakura.app.ui.settings.SectionTitle
import dev.sakura.app.uiText
import org.koin.compose.koinInject

private val intervals = listOf(0, -1, 6, 12, 24, 48, 72, 168)
private fun intervalTitle(hours: Int) = when (hours) {
    0 -> uiText(R.string.feed_off)
    -1 -> uiText(R.string.update_startup)
    24 -> uiText(R.string.update_daily)
    168 -> uiText(R.string.update_weekly)
    48, 72 -> uiText(R.string.update_days, hours / 24)
    else -> uiText(R.string.update_hours, hours)
}

@Composable
internal fun UpdateSettingsPage(onBack: () -> Unit) {
    val prefs: UpdatePrefs = koinInject()
    val s by prefs.state.collectAsStateWithLifecycle()
    var intervalOpen by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }
    var restrictions by remember { mutableStateOf(false) }
    var categoryOpen by remember { mutableStateOf(false) }
    var sourcesOpen by remember { mutableStateOf(false) }
    val categoryRepo: CategoryRepository = koinInject()
    val categories by categoryRepo.state.collectAsStateWithLifecycle()
    val repo: dev.sakura.plugin.PluginRepository = koinInject()
    var installed by remember { mutableStateOf(emptyList<dev.sakura.plugin.PluginIndexEntry>()) }
    LaunchedEffect(repo) {
        try { installed = repo.installed() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }
    SettingsScaffold(uiText(R.string.feed_updates), onBack) {
        SectionTitle(uiText(R.string.update_auto))
        ListItem(headlineContent = { Text(uiText(R.string.update_interval)) },
            leadingContent = { SettingsIcon(Icons.Default.Schedule) },
            supportingContent = { Text(intervalTitle(s.hours)) }, modifier = Modifier.clickable { intervalOpen = true })
        val summary = listOfNotNull(
            if (s.wifi) uiText(R.string.update_wifi) else null,
            if (s.unmetered) uiText(R.string.update_unmetered) else null,
            if (s.charging) uiText(R.string.update_charging) else null)
        ListItem(headlineContent = { Text(uiText(R.string.update_constraints)) },
            leadingContent = { SettingsIcon(Icons.Default.Tune) },
            supportingContent = { Text(summary.joinToString(", ").ifBlank { uiText(R.string.update_no_constraints) }) },
            modifier = Modifier.clickable { restrictions = true })
        FeedSwitch(Icons.Default.Description, uiText(R.string.update_metadata), uiText(R.string.update_metadata_hint), s.metadata) { v -> prefs.update { it.copy(metadata = v) } }
        FeedSwitch(Icons.Default.Notifications, uiText(R.string.update_notifications), uiText(R.string.update_notifications_hint), s.notifications) { v -> prefs.update { it.copy(notifications = v) } }
        SectionTitle(uiText(R.string.update_filters))
        FeedSwitch(Icons.Default.CheckCircle, uiText(R.string.update_skip_completed), uiText(R.string.update_skip_completed_hint), s.skipCompleted) { v -> prefs.update { it.copy(skipCompleted = v) } }
        ListItem(headlineContent = { Text(uiText(R.string.update_excluded_categories)) },
            leadingContent = { SettingsIcon(Icons.Default.Label) },
            supportingContent = { Text((categories.categories.filter { !it.system && it.id in s.excludedCategories }.map { it.displayName } +
                listOfNotNull(uiText(R.string.update_uncategorized_novels).takeIf { dev.sakura.app.data.UNCATEGORIZED_ID in s.excludedCategories })).joinToString(", ").ifBlank { uiText(R.string.update_no_constraints) }) },
            modifier = Modifier.clickable { categoryOpen = true })
        ListItem(headlineContent = { Text(uiText(R.string.update_excluded_sources)) },
            leadingContent = { SettingsIcon(Icons.Default.Extension) },
            supportingContent = { Text(installed.filter { it.id in s.excludedSources }.joinToString(", ") { it.name }.ifBlank { uiText(R.string.update_no_constraints) }) },
            modifier = Modifier.clickable { sourcesOpen = true })
        Text(uiText(R.string.update_schedule_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
    }
    if (categoryOpen) ChoiceSetDialog(uiText(R.string.update_excluded_categories), categories.categories.filterNot { it.system }.map { it.id to it.displayName } + (dev.sakura.app.data.UNCATEGORIZED_ID to uiText(R.string.update_uncategorized_novels)),
        s.excludedCategories, { categoryOpen = false }) { chosen -> prefs.update { it.copy(excludedCategories = chosen) } }
    if (sourcesOpen) ChoiceSetDialog(uiText(R.string.update_excluded_sources), installed.map { it.id to it.name },
        s.excludedSources, { sourcesOpen = false }) { chosen -> prefs.update { it.copy(excludedSources = chosen) } }
    if (intervalOpen) SettingsRadioDialog(
        title = uiText(R.string.update_auto),
        choices = intervals.map(::intervalTitle) + uiText(R.string.update_custom),
        selected = intervals.indexOf(s.hours).let { if (it < 0) intervals.size else it },
        onDismiss = { intervalOpen = false },
        onSelect = { i -> if (i == intervals.size) customOpen = true else prefs.update { it.copy(hours = intervals[i]) } },
    )
    if (customOpen) {
        var input by remember { mutableStateOf(s.hours.takeIf { it > 0 }?.toString() ?: "24") }
        val value = input.toIntOrNull()?.takeIf { it in 1..720 }
        SakuraAlertDialog(onDismissRequest = { customOpen = false },
            title = { Text(uiText(R.string.update_custom)) },
            text = { OutlinedTextField(input, { input = it.filter(Char::isDigit).take(3) }, singleLine = true,
                label = { Text(uiText(R.string.update_custom_hint)) }, isError = value == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(enabled = value != null, onClick = {
                value?.let { hours -> prefs.update { it.copy(hours = hours) } }; customOpen = false
            }) { Text(uiText(R.string.ui_162)) } },
            dismissButton = { TextButton(onClick = { customOpen = false }) { Text(uiText(R.string.ui_103)) } })
    }
    if (restrictions) {
        var wifi by remember { mutableStateOf(s.wifi) }
        var unlimited by remember { mutableStateOf(s.unmetered) }
        var charging by remember { mutableStateOf(s.charging) }
        SakuraAlertDialog(onDismissRequest = { restrictions = false },
            title = { Text(uiText(R.string.update_constraints)) },
            text = { Column {
                CheckRow(uiText(R.string.update_wifi), wifi) { wifi = it }
                CheckRow(uiText(R.string.update_unmetered), unlimited) { unlimited = it }
                CheckRow(uiText(R.string.update_charging), charging) { charging = it }
            } },
            confirmButton = { TextButton(onClick = {
                prefs.update { it.copy(wifi = wifi, unmetered = unlimited, charging = charging) }
                restrictions = false
            }) { Text(uiText(R.string.ui_162)) } },
            dismissButton = { TextButton(onClick = { restrictions = false }) { Text(uiText(R.string.ui_103)) } })
    }
}

internal val knownGenres = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mystery",
    "Romance", "Sci-Fi", "Slice of Life", "Supernatural", "Thriller", "Psychological")
internal fun genreTitle(g: String): String = when (g) {
    "Action" -> uiText(R.string.genre_action)
    "Adventure" -> uiText(R.string.genre_adventure)
    "Comedy" -> uiText(R.string.genre_comedy)
    "Drama" -> uiText(R.string.genre_drama)
    "Fantasy" -> uiText(R.string.genre_fantasy)
    "Horror" -> uiText(R.string.genre_horror)
    "Mystery" -> uiText(R.string.genre_mystery)
    "Romance" -> uiText(R.string.genre_romance)
    "Sci-Fi" -> uiText(R.string.genre_scifi)
    "Slice of Life" -> uiText(R.string.genre_slice)
    "Supernatural" -> uiText(R.string.genre_supernatural)
    "Thriller" -> uiText(R.string.genre_thriller)
    "Psychological" -> uiText(R.string.genre_psychological)
    else -> g
}

@Composable
internal fun RecommendationSettingsPage(onBack: () -> Unit) {
    val prefs: RecommendationPrefs = koinInject()
    val s by prefs.state.collectAsStateWithLifecycle()
    var genresOpen by remember { mutableStateOf(false) }
    var resetOpen by remember { mutableStateOf(false) }
    var languageOpen by remember { mutableStateOf(false) }
    val repo: dev.sakura.plugin.PluginRepository = koinInject()
    var langs by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(repo) {
        try { langs = repo.installed().map { it.lang }.filter { it.isNotBlank() }.distinct().sorted() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }
    SettingsScaffold(uiText(R.string.feed_recommendations), onBack) {
        FeedSwitch(Icons.Default.Person, uiText(R.string.recommend_personal), uiText(R.string.recommend_personal_hint), s.personal) { v -> prefs.update { it.copy(personal = v) } }
        FeedSwitch(Icons.Default.DoneAll, uiText(R.string.recommend_exclude_read), uiText(R.string.recommend_exclude_read_hint), s.excludeRead) { v -> prefs.update { it.copy(excludeRead = v) } }
        FeedSwitch(Icons.Default.Favorite, uiText(R.string.recommend_exclude_library), uiText(R.string.recommend_exclude_library_hint), s.excludeLibrary) { v -> prefs.update { it.copy(excludeLibrary = v) } }
        FeedSwitch(Icons.Default.Warning, uiText(R.string.recommend_adult), uiText(R.string.recommend_adult_hint), s.adult) { v -> prefs.update { it.copy(adult = v) } }
        FeedSwitch(Icons.Default.Search, uiText(R.string.recommend_seed_queries), uiText(R.string.recommend_seed_queries_hint), s.seedQueries) { v -> prefs.update { it.copy(seedQueries = v) } }
        SectionTitle(uiText(R.string.recommend_catalogs))
        for ((key, title) in listOf("anilist" to "AniList", "shikimori" to "Shikimori", "mangaupdates" to "MangaUpdates",
            "novelupdates" to "NovelUpdates", "sources" to uiText(R.string.recommend_installed_sources))) {
            val hint = if (key in setOf("novelupdates", "sources")) uiText(R.string.recommend_unclassified_hint) else null
            FeedSwitch(if (key == "sources") Icons.Default.Extension else Icons.Default.Public, title, hint, key in s.catalogs) { enabled ->
                prefs.update { it.copy(catalogs = if (enabled) it.catalogs + key else it.catalogs - key) }
            }
        }
        ListItem(headlineContent = { Text(uiText(R.string.recommend_genres)) },
            leadingContent = { SettingsIcon(Icons.Default.Category) },
            supportingContent = { Text(s.genres.map(::genreTitle).sorted().joinToString(", ").ifBlank { uiText(R.string.recommend_auto) }) },
            modifier = Modifier.clickable { genresOpen = true })
        ListItem(headlineContent = { Text(uiText(R.string.recommend_languages)) },
            leadingContent = { SettingsIcon(Icons.Default.Language) },
            supportingContent = { Text(s.languages.sorted().joinToString(", ").ifBlank { uiText(R.string.recommend_all_languages) }) },
            modifier = Modifier.clickable { languageOpen = true })
        ListItem(headlineContent = { Text(uiText(R.string.recommend_reset), color = MaterialTheme.colorScheme.primary) },
            leadingContent = { SettingsIcon(Icons.Default.Refresh) },
            supportingContent = { Text(uiText(R.string.recommend_reset_hint)) }, modifier = Modifier.clickable { resetOpen = true })
        Text(uiText(R.string.recommend_privacy), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
    }
    if (languageOpen) ChoiceSetDialog(uiText(R.string.recommend_languages), (langs + s.languages).distinct().sorted().map { code -> code to code }, s.languages,
        { languageOpen = false }) { chosen -> prefs.update { it.copy(languages = chosen) } }
    if (genresOpen) {
        var chosen by remember { mutableStateOf(s.genres) }
        SakuraAlertDialog(onDismissRequest = { genresOpen = false }, title = { Text(uiText(R.string.recommend_genres)) },
            text = { Column(Modifier.heightIn(max = 360.dp)) {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(knownGenres.size) { i ->
                        val g = knownGenres[i]
                        CheckRow(genreTitle(g), g in chosen) { enabled -> chosen = if (enabled) chosen + g else chosen - g }
                    }
                }
            } },
            confirmButton = { TextButton(onClick = { prefs.update { it.copy(genres = chosen) }; genresOpen = false }) { Text(uiText(R.string.ui_162)) } },
            dismissButton = { TextButton(onClick = { genresOpen = false }) { Text(uiText(R.string.ui_103)) } })
    }
    if (resetOpen) SakuraAlertDialog(onDismissRequest = { resetOpen = false },
        title = { Text(uiText(R.string.recommend_reset)) },
        text = { Text(uiText(R.string.recommend_reset_hint)) },
        confirmButton = { TextButton(onClick = { prefs.reset(); resetOpen = false }) { Text(uiText(R.string.ui_162)) } },
        dismissButton = { TextButton(onClick = { resetOpen = false }) { Text(uiText(R.string.ui_103)) } })
}

@Composable
private fun FeedSwitch(icon: ImageVector, title: String, hint: String?, value: Boolean, change: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(title) },
        leadingContent = { SettingsIcon(icon) },
        supportingContent = if (hint == null) null else ({ Text(hint) }),
        trailingContent = { Switch(value, onCheckedChange = null) },
        modifier = Modifier.clickable { change(!value) })
}

@Composable
private fun CheckRow(label: String, value: Boolean, change: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(label) }, leadingContent = { Checkbox(value, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable { change(!value) })
}

@Composable
private fun ChoiceSetDialog(title: String, options: List<Pair<String, String>>, selected: Set<String>, dismiss: () -> Unit, save: (Set<String>) -> Unit) {
    var chosen by remember { mutableStateOf(selected) }
    SakuraAlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (options.isEmpty()) item { Text(uiText(R.string.feed_no_options)) }
                items(options.size) { i ->
                    val (id, label) = options[i]
                    CheckRow(label, id in chosen) { enabled -> chosen = if (enabled) chosen + id else chosen - id }
                }
            }
        },
        confirmButton = { TextButton(onClick = { save(chosen); dismiss() }) { Text(uiText(R.string.ui_162)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(uiText(R.string.ui_103)) } })
}
