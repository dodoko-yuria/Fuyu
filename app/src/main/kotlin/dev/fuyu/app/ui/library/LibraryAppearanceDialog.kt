package dev.fuyu.app.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import dev.fuyu.app.ui.FuyuAlertDialog

@Composable
internal fun LibraryAppearanceDialog(columns: Int, listMode: Boolean, onColumns: (Int) -> Unit, onList: (Boolean) -> Unit, onDismiss: () -> Unit) {
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.library_view)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !listMode, onClick = { onList(false) }, label = { Text(uiText(R.string.library_grid)) })
                FilterChip(selected = listMode, onClick = { onList(true) }, label = { Text(uiText(R.string.library_list)) })
            }
            if (!listMode) {
                Text(if (columns == 0) uiText(R.string.library_auto) else uiText(R.string.fuyu_column_count, columns))
                Slider(value = if (columns == 0) 1f else columns.coerceIn(2, 6).toFloat(),
                    onValueChange = { onColumns(kotlin.math.round(it).toInt().let { count -> if (count == 1) 0 else count }) },
                    valueRange = 1f..6f, steps = 4)
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_162)) } })
}
