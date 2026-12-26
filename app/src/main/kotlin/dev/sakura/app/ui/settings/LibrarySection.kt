package dev.sakura.app.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Label

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.data.CategoryRepository

class LibrarySettingsViewModel(val categories: CategoryRepository) : ViewModel()

/** Раздел «Библиотека» в настройках: те же категории, что настраиваются на вкладке «Библиотека». */
@Composable
fun LibrarySection(vm: LibrarySettingsViewModel, onManage: () -> Unit) {
    val st by vm.categories.state.collectAsStateWithLifecycle()
    SectionTitle(uiText(R.string.ui_205))
    ListItem(
        headlineContent = { Text(uiText(R.string.ui_207)) },
        leadingContent = { SettingsIcon(Icons.Default.Label) },
        supportingContent = {
            Text(st.categories.count { !it.system }.let { if (it == 0) uiText(R.string.ui_413) else uiText(R.string.ui_414, it) })
        },
        modifier = Modifier.clickable(onClick = onManage),
    )
}
