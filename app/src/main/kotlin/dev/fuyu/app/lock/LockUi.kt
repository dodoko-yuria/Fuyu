// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.lock

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.EditText
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** PIN text stays in the native password field and is never saved as Compose state. */
@Composable
private fun PinField(label: Int, field: Array<EditText?>) {
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    Column {
        Text(uiText(label), style = MaterialTheme.typography.labelLarge)
        AndroidView(factory = { context ->
            EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                filters = arrayOf(InputFilter.LengthFilter(12))
                setSingleLine(true)
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                setTextColor(color)
                field[0] = this
            }
        }, update = { it.setTextColor(color) }, modifier = Modifier.fillMaxWidth())
        DisposableEffect(Unit) { onDispose { field[0]?.text?.clear(); field[0] = null } }
    }
}

private fun takePin(field: Array<EditText?>): CharArray {
    val text = field[0]?.text ?: return CharArray(0)
    val pin = CharArray(text.length) { text[it] }
    text.clear()
    return pin
}

@Composable
internal fun LockScreen(store: AppLockStore, onUnlocked: () -> Unit, onBiometric: (() -> Unit)?) {
    val scope = rememberCoroutineScope()
    val field = remember { arrayOfNulls<EditText>(1) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableLongStateOf(store.waitMillis()) }
    LaunchedEffect(Unit) { while (true) { wait = store.waitMillis(); delay(1000) } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 400.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                Text(uiText(R.string.fuyu_locked), style = MaterialTheme.typography.headlineSmall)
                PinField(R.string.fuyu_enter_pin, field)
                if (error || wait > 0) Text(if (wait > 0) uiText(R.string.fuyu_pin_wait, (wait + 999) / 1000)
                    else uiText(R.string.fuyu_pin_invalid), color = MaterialTheme.colorScheme.error)
                Button(enabled = !busy && wait == 0L, onClick = {
                    val pin = takePin(field)
                    busy = true
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) { store.verify(pin) }
                            if (ok) onUnlocked() else { error = true; wait = store.waitMillis() }
                        } catch (e: CancellationException) { pin.fill('\u0000'); throw e }
                        catch (_: Exception) { pin.fill('\u0000'); error = true }
                        finally { busy = false }
                    }
                }) { Text(uiText(R.string.fuyu_unlock)) }
                if (store.biometric && wait == 0L && onBiometric != null) TextButton(onClick = onBiometric) {
                    Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text(uiText(R.string.fuyu_biometric))
                }
            }
        }
    }
}

private enum class LockEdit { CREATE, CHANGE, DISABLE, BIOMETRIC }

@Composable
internal fun AppLockSettings() {
    val context = LocalContext.current
    val store = remember(context) { AppLockStore(context) }
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(store.enabled) }
    var biometric by remember { mutableStateOf(store.biometric) }
    var edit by remember { mutableStateOf<LockEdit?>(null) }
    var verified by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val mode = edit
    fun close() { edit = null; verified = false; error = false }
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_app_lock)) },
        trailingContent = { Switch(enabled, null) },
        modifier = Modifier.fillMaxWidth().padding(8.dp).then(Modifier).let { mod ->
            mod // The switch is controlled by the verified action below.
        })
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { edit = if (enabled) LockEdit.DISABLE else LockEdit.CREATE }) {
            Text(uiText(if (enabled) R.string.fuyu_disable_lock else R.string.fuyu_enable_lock))
        }
    }
    if (enabled) {
        TextButton(onClick = { edit = LockEdit.CHANGE }) { Text(uiText(R.string.fuyu_change_pin)) }
        ListItem(headlineContent = { Text(uiText(R.string.fuyu_biometric)) },
            trailingContent = { Switch(biometric, null) })
        TextButton(onClick = { edit = LockEdit.BIOMETRIC }) {
            Text(uiText(if (biometric) R.string.fuyu_disable_biometric else R.string.fuyu_enable_biometric))
        }
    }
    if (mode != null) {
        val first = remember(mode, verified) { arrayOfNulls<EditText>(1) }
        val second = remember(mode, verified) { arrayOfNulls<EditText>(1) }
        val creating = mode == LockEdit.CREATE || mode == LockEdit.CHANGE && verified
        AlertDialog(onDismissRequest = { if (!busy) close() },
            title = { Text(uiText(if (creating) R.string.fuyu_create_pin else R.string.fuyu_enter_pin)) },
            text = { Column {
                PinField(if (creating) R.string.fuyu_create_pin else R.string.fuyu_enter_pin, first)
                if (creating) PinField(R.string.fuyu_confirm_pin, second)
                if (error) Text(uiText(R.string.fuyu_pin_invalid), color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val pin = takePin(first)
                val confirmation = if (creating) takePin(second) else CharArray(0)
                busy = true
                scope.launch {
                    try {
                        if (creating) {
                            val valid = pin.size in 4..12 && pin.all { it in '0'..'9' } && pin.contentEquals(confirmation)
                            confirmation.fill('\u0000')
                            if (!valid) { pin.fill('\u0000'); error = true }
                            else {
                                withContext(Dispatchers.IO) { store.setPin(pin) }
                                enabled = true; biometric = store.biometric
                                dev.fuyu.app.widget.WidgetUpdater.hide(context)
                                dev.fuyu.app.manga.FuyuShortcuts.hide(context)
                                context.getSystemService(android.app.NotificationManager::class.java)
                                    ?.cancel(dev.fuyu.app.manga.RecommendationScheduler.NOTIFICATION)
                                dev.fuyu.app.manga.RecommendationNotices(context).cancelOffer()
                                close()
                            }
                        } else {
                            val ok = withContext(Dispatchers.IO) { store.verify(pin) }
                            if (!ok) error = true else when (mode) {
                                LockEdit.CHANGE -> { verified = true; error = false }
                                LockEdit.DISABLE -> { withContext(Dispatchers.IO) { store.disable() }; enabled = false; biometric = false
                                    dev.fuyu.app.widget.WidgetUpdater.refresh(context)
                                    dev.fuyu.app.manga.FuyuShortcuts.refresh(context); close() }
                                LockEdit.BIOMETRIC -> { store.biometric = !biometric; biometric = store.biometric; close() }
                                LockEdit.CREATE -> Unit
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = true }
                    finally { pin.fill('\u0000'); confirmation.fill('\u0000'); busy = false }
                }
            }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { close() }, enabled = !busy) { Text(uiText(R.string.action_cancel)) } })
    }
}
