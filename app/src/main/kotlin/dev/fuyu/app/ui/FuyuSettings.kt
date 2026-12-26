package dev.fuyu.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.data.THEME_DARK
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.data.THEME_SYSTEM
import dev.fuyu.app.manga.MangaReaderMode
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.modeLabel
import dev.fuyu.app.uiText

@Composable
internal fun FuyuSettings(theme: AppThemePrefs, vm: MangaViewModel) {
    val context = LocalContext.current
    val mode by theme.mode.collectAsStateWithLifecycle()
    val dynamic by theme.materialYou.collectAsStateWithLifecycle()
    val reader by vm.state.collectAsStateWithLifecycle()
    var language by remember { mutableStateOf(UiLanguage.selected(context)) }
    Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth()) {
        SettingsHeading(uiText(R.string.theme_title))
        listOf(
            THEME_SYSTEM to R.string.theme_system, THEME_LIGHT to R.string.theme_light,
            THEME_DARK to R.string.theme_dark, THEME_AMOLED to R.string.theme_amoled,
        ).forEach { (value, label) ->
            SettingChoice(uiText(label), mode == value) { theme.setMode(value) }
        }
        ListItem(
            headlineContent = { Text(uiText(R.string.material_you)) },
            trailingContent = { Switch(checked = dynamic, onCheckedChange = theme::setMaterialYou) },
        )
        SettingsHeading(uiText(R.string.reader_defaults))
        MangaReaderMode.entries.forEach { value ->
            SettingChoice(modeLabel(value), reader.mode == value) { vm.setMode(value) }
        }
        ListItem(
            headlineContent = { Text(uiText(R.string.manga_trim)) },
            trailingContent = { Switch(checked = reader.crop, onCheckedChange = { vm.toggleCrop() }) },
        )
        SettingsHeading(uiText(R.string.network_title))
        FuyuNetworkSettings()
        SettingsHeading(uiText(R.string.language_title))
        listOf(
            "system" to R.string.language_system,
            "ru" to R.string.language_ru,
            "en" to R.string.language_en,
        ).forEach { (value, label) ->
            SettingChoice(uiText(label), language == value) {
                language = value
                UiLanguage.select(context, value)
            }
        }
    }
}

@Composable
private fun SettingsHeading(label: String) {
    Text(label, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp),
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun SettingChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 16.dp))
    }
}
