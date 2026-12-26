package dev.fuyu.app.ui.settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import dev.fuyu.app.ui.FuyuAlertDialog

@Composable
internal fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var text by remember { mutableStateOf(String.format("#%06X", initial and 0xFFFFFF)) }
    val parsed = parseHexColor(text)
    FuyuAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.ui_376)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(parsed?.let { Color(it) } ?: MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(9) },
                    label = { Text(uiText(R.string.ui_377)) },
                    placeholder = { Text("#RRGGBB") },
                    singleLine = true,
                    isError = parsed == null,
                    supportingText = { Text(if (parsed == null) uiText(R.string.ui_378) else uiText(R.string.ui_379)) },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                )
            }
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onPick) }, enabled = parsed != null) { Text(uiText(R.string.ui_380)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } },
    )
}

/** «#RGB», «#RRGGBB» или «#AARRGGBB» (решётка необязательна) -> ARGB. null, если запись неверная. */
internal fun parseHexColor(raw: String): Int? {
    val h = raw.trim().removePrefix("#")
    if (h.isEmpty() || !h.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
    return when (h.length) {
        3 -> h.map { "$it$it" }.joinToString("").toLong(16).toInt() or 0xFF000000.toInt()
        6 -> (h.toLong(16) or 0xFF000000L).toInt()
        8 -> h.toLong(16).toInt()
        else -> null
    }
}

