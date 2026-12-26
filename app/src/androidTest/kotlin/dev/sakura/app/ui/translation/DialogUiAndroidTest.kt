package dev.sakura.app.ui.translation

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.app.MainActivity
import dev.sakura.app.R
import dev.sakura.app.ui.DataDeleteDialog
import dev.sakura.app.ui.settings.SettingsRadioDialog
import dev.sakura.app.ui.settings.StatisticsActionDialog
import dev.sakura.app.ui.library.LocalBookUpdateDialog
import dev.sakura.app.data.LocalImportCandidate
import dev.sakura.app.data.LocalUpdateChoice
import dev.sakura.app.uiText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Local Compose checks, using fixture labels and no sources or translation providers. */
@RunWith(AndroidJUnit4::class)
class DialogUiAndroidTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text) return node
        for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
        return null
    }
    private fun findMatching(node: AccessibilityNodeInfo?, text: String, accept: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text && node.refresh() && accept(node)) return node
        for (i in 0 until node.childCount) findMatching(node.getChild(i), text, accept)?.let { return it }
        return null
    }
    private fun node(text: String, accept: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            val automation = instrumentation.uiAutomation
            val roots = sequenceOf(automation.rootInActiveWindow) + automation.windows.asSequence().map { it.root }
            for (root in roots.filterNotNull().filter { it.packageName?.toString() == instrumentation.targetContext.packageName }) {
                findMatching(root, text, accept)?.let { return it }
            }
            SystemClock.sleep(50)
        }
        throw AssertionError("Dialog fixture was not found: $text")
    }
    private fun click(text: String) {
        node(text) { child ->
            generateSequence(child) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        instrumentation.waitForIdleSync()
    }
    private fun activity(): android.app.Activity {
        instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        return instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test fun volumeKeysReachReaderThroughPublicActivityCallbacks() {
        val activity = activity() as MainActivity
        val directions = java.util.concurrent.CopyOnWriteArrayList<Int>()
        try {
            instrumentation.runOnMainSync { activity.readerVolumeScroll = { directions.add(it); true } }
            instrumentation.waitForIdleSync()
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_VOLUME_UP)
            instrumentation.waitForIdleSync()
            assertEquals(listOf(1, -1), directions.toList())
        } finally { instrumentation.runOnMainSync { activity.readerVolumeScroll = null; activity.finish() } }
    }

    @Test fun cancellingRadioSelectionDiscardsDraftAndConfirmAppliesIt() {
        val activity = activity()
        val open = mutableStateOf(true)
        val selected = mutableStateOf(0)
        try {
            instrumentation.runOnMainSync {
                activity.setContentView(ComposeView(activity).apply { setContent {
                    MaterialTheme(colorScheme = darkColorScheme(background = Color.Black)) {
                        if (open.value) SettingsRadioDialog("Fixture sort", listOf("First option", "Second option"), selected.value,
                            onDismiss = { open.value = false }, onSelect = { selected.value = it }, confirmSelection = true)
                    }
                } })
            }
            click("Second option")
            assertEquals(0, selected.value)
            click(uiText(R.string.ui_103))
            assertEquals(0, selected.value)
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (find(instrumentation.uiAutomation.rootInActiveWindow, "Fixture sort") != null && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50)
            }
            assertNull(find(instrumentation.uiAutomation.rootInActiveWindow, "Fixture sort"))
            instrumentation.runOnMainSync { open.value = true }
            node("First option") { child -> generateSequence(child) { it.parent }.any { it.isSelected || it.isChecked } }
            click("Second option")
            click(uiText(R.string.library_action_ok))
            assertEquals(1, selected.value)
            assertFalse(open.value)
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun statisticsActionMenuDispatchesOnlyTheChosenAction() {
        val activity = activity()
        val open = mutableStateOf(true)
        val action = mutableStateOf<String?>(null)
        try {
            instrumentation.runOnMainSync {
                activity.setContentView(ComposeView(activity).apply { setContent {
                    MaterialTheme(colorScheme = darkColorScheme(surface = Color.Black)) {
                        if (open.value) StatisticsActionDialog(
                            novelTitle = "Fixture novel",
                            onDismiss = { open.value = false },
                            onMerge = { action.value = "merge"; open.value = false },
                            onDelete = { action.value = "delete"; open.value = false },
                        )
                    }
                } })
            }
            node("Fixture novel")
            click(uiText(R.string.ui_103))
            assertNull(action.value)
            instrumentation.runOnMainSync { open.value = true }
            click(uiText(R.string.stats_merge))
            assertEquals("merge", action.value)
            instrumentation.runOnMainSync { open.value = true }
            click(uiText(R.string.stats_delete_action))
            assertEquals("delete", action.value)
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun localUpdateDialogKeepsDefaultAndSeparateImportDistinct() {
        val activity = activity()
        val candidates = listOf(LocalImportCandidate("old", "Fixture book", 29, 21, appendedCount = 3))
        val open = mutableStateOf(true)
        val confirmed = mutableListOf<LocalUpdateChoice?>()
        try {
            instrumentation.runOnMainSync {
                activity.setContentView(ComposeView(activity).apply { setContent {
                    MaterialTheme {
                        if (open.value) LocalBookUpdateDialog(candidates,
                            onDismiss = { open.value = false },
                            onConfirm = { confirmed.add(it); open.value = false })
                    }
                } })
            }
            node("29")
            node("32")
            node(uiText(R.string.local_update_action)) { child ->
                generateSequence(child) { it.parent }.any { it.isChecked || it.isSelected }
            }
            click(uiText(R.string.library_action_ok))
            assertEquals(listOf(LocalUpdateChoice("old")), confirmed)
            instrumentation.runOnMainSync { open.value = true }
            click(uiText(R.string.local_update_overwrite))
            node("21")
            click(uiText(R.string.library_action_ok))
            assertEquals(listOf(LocalUpdateChoice("old"), LocalUpdateChoice("old", true)), confirmed)
            instrumentation.runOnMainSync { open.value = true }
            click(uiText(R.string.local_update_separate))
            click(uiText(R.string.ui_103))
            assertEquals(2, confirmed.size)
            instrumentation.runOnMainSync { open.value = true }
            click(uiText(R.string.local_update_separate))
            click(uiText(R.string.library_action_ok))
            assertEquals(listOf(LocalUpdateChoice("old"), LocalUpdateChoice("old", true), null), confirmed)
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun deletionRequiresAnAvailableCheckedType() {
        val activity = activity()
        val open = mutableStateOf(true)
        var result: Pair<Boolean, Boolean>? = null
        try {
            instrumentation.runOnMainSync {
                activity.setContentView(ComposeView(activity).apply { setContent {
                    MaterialTheme {
                        if (open.value) DataDeleteDialog("Fixture delete", 3, 0,
                            onDismiss = { open.value = false }, onConfirm = { originals, translated ->
                                result = originals to translated; open.value = false
                            })
                    }
                } })
            }
            click(uiText(R.string.delete_downloaded_count, 3))
            assertNull(result)
            node(uiText(R.string.library_action_ok)) { child -> generateSequence(child) { it.parent }.any { !it.isEnabled } }
            click(uiText(R.string.delete_downloaded_count, 3))
            click(uiText(R.string.library_action_ok))
            assertEquals(true to false, result)
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
