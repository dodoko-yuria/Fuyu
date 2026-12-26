package dev.sakura.app.ui.browse

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import dev.sakura.app.ui.SakuraAlertDialog

/** Одна опция фильтра: подпись и значение. */
private data class Opt(val label: String, val value: String)

private fun JSONObject.options(): List<Opt> = optJSONArray("options")?.let { a ->
    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Opt(it.optString("label"), it.optString("value")) } }
}.orEmpty()

private fun JSONArray?.strings(): Set<String> = if (this == null) emptySet() else (0 until length()).map { optString(it) }.toSet()

/** Состояние исключаемой группы: включить / исключить. */
private data class Tri(val include: Set<String>, val exclude: Set<String>)

/**
 * Окно фильтров источника. Схема фильтров приходит от плагина в формате LNReader (поля Picker, TextInput, Switch,
 * CheckboxGroup, ExcludableCheckboxGroup); на выходе та же схема с выбранными значениями.
 */
@Composable
fun FiltersDialog(
    filters: JSONObject,
    onApply: (JSONObject) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val keys = remember(filters) { filters.keys().asSequence().filter { filters.optJSONObject(it) != null }.toList() }
    // Правим значения локально, а в схему возвращаем только по кнопке «Применить».
    val values = remember(filters) {
        mutableStateMapOf<String, Any?>().apply {
            keys.forEach { k ->
                val f = filters.getJSONObject(k)
                put(
                    k,
                    when (f.optString("type")) {
                        "Switch" -> f.optBoolean("value", false)
                        "CheckboxGroup" -> f.optJSONArray("value").strings()
                        "ExcludableCheckboxGroup" -> f.optJSONObject("value").let { Tri(it?.optJSONArray("include").strings(), it?.optJSONArray("exclude").strings()) }
                        else -> if (f.isNull("value")) "" else f.optString("value")
                    },
                )
            }
        }
    }

    SakuraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.ui_096)) },
        text = {
            Column(
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(uiText(R.string.ui_097), style = MaterialTheme.typography.bodySmall)
                keys.forEach { k ->
                    val f = filters.getJSONObject(k)
                    val label = f.optString("label", k)
                    when (f.optString("type")) {
                        "TextInput" -> OutlinedTextField(
                            value = values[k] as? String ?: "",
                            onValueChange = { values[k] = it },
                            label = { Text(label) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        "Switch" -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, modifier = Modifier.weight(1f))
                            Switch(checked = values[k] as? Boolean ?: false, onCheckedChange = { values[k] = it })
                        }
                        "Picker" -> Column {
                            Text(label, style = MaterialTheme.typography.titleSmall)
                            val cur = values[k] as? String ?: ""
                            f.options().forEach { o ->
                                dev.sakura.app.ui.settings.SettingsRadioRow(o.label, selected = cur == o.value) {
                                    values[k] = o.value
                                }
                            }
                        }
                        "CheckboxGroup" -> Column {
                            Text(label, style = MaterialTheme.typography.titleSmall)
                            @Suppress("UNCHECKED_CAST")
                            val cur = values[k] as? Set<String> ?: emptySet()
                            f.options().forEach { o ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { values[k] = if (o.value in cur) cur - o.value else cur + o.value },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = o.value in cur, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp, top = 6.dp, bottom = 6.dp))
                                    Text(o.label)
                                }
                            }
                        }
                        "ExcludableCheckboxGroup" -> Column {
                            Text(label, style = MaterialTheme.typography.titleSmall)
                            Text(uiText(R.string.ui_098), style = MaterialTheme.typography.bodySmall)
                            val cur = values[k] as? Tri ?: Tri(emptySet(), emptySet())
                            f.options().forEach { o ->
                                Row(
                                    Modifier.fillMaxWidth().clickable {
                                        values[k] = when (o.value) {
                                            in cur.include -> Tri(cur.include - o.value, cur.exclude + o.value)
                                            in cur.exclude -> Tri(cur.include, cur.exclude - o.value)
                                            else -> Tri(cur.include + o.value, cur.exclude)
                                        }
                                    }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    when (o.value) {
                                        in cur.include -> Icon(Icons.Default.Check, uiText(R.string.ui_099), tint = MaterialTheme.colorScheme.primary)
                                        in cur.exclude -> Icon(Icons.Default.Close, uiText(R.string.ui_100), tint = MaterialTheme.colorScheme.error)
                                        else -> Checkbox(checked = false, onCheckedChange = null, modifier = Modifier.padding(0.dp))
                                    }
                                    Text(o.label, modifier = Modifier.padding(start = 12.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val out = JSONObject(filters.toString())
                keys.forEach { k ->
                    val f = out.getJSONObject(k)
                    when (f.optString("type")) {
                        "Switch" -> f.put("value", values[k] as? Boolean ?: false)
                        "CheckboxGroup" -> f.put("value", JSONArray(((values[k] as? Set<*>) ?: emptySet<String>()).toList()))
                        "ExcludableCheckboxGroup" -> {
                            val t = values[k] as? Tri ?: Tri(emptySet(), emptySet())
                            f.put("value", JSONObject().put("include", JSONArray(t.include.toList())).put("exclude", JSONArray(t.exclude.toList())))
                        }
                        "Picker", "TextInput" -> f.put("value", values[k] as? String ?: "")
                    }
                }
                onApply(out)
            }) { Text(uiText(R.string.ui_101)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onReset) { Text(uiText(R.string.ui_102)) }
                TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) }
            }
        },
    )
}
