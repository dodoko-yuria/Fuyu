package dev.sakura.app.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.app.ui.SakuraAlertDialog

@Composable
internal fun LibraryAppearanceDialog(columns: Int, listMode: Boolean, onColumns: (Int) -> Unit, onList: (Boolean) -> Unit, onDismiss: () -> Unit) {
    SakuraAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.library_view)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !listMode, onClick = { onList(false) }, label = { Text(uiText(R.string.library_grid)) })
                FilterChip(selected = listMode, onClick = { onList(true) }, label = { Text(uiText(R.string.library_list)) })
            }
            if (!listMode) {
                Text(if (columns == 0) uiText(R.string.library_adaptive) else uiText(R.string.library_columns, columns))
                Slider(value = if (columns == 0) 1f else columns.coerceIn(2, 6).toFloat(),
                    onValueChange = { onColumns(kotlin.math.round(it).toInt().let { count -> if (count == 1) 0 else count }) },
                    valueRange = 1f..6f, steps = 4)
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_162)) } })
}
