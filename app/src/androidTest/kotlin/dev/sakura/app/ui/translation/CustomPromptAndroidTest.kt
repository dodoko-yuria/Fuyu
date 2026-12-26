package dev.sakura.app.ui.translation

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.app.MainActivity
import dev.sakura.app.R
import dev.sakura.app.uiText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CustomPromptAndroidTest {
    @Test fun collapsingAndExpandingRetainsTheSavedPrompt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        fun appRoot(): AccessibilityNodeInfo? {
            val packageName = instrumentation.targetContext.packageName
            val active = automation.rootInActiveWindow
            if (active?.packageName?.toString() == packageName) return active
            return automation.windows.asSequence().mapNotNull { it.root }
                .firstOrNull { it.packageName?.toString() == packageName }
        }
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val prompt = "Keep character names and preserve dialogue formatting. ".repeat(10)
        fun find(node: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (node == null) return null
            if (predicate(node)) return node
            for (index in 0 until node.childCount) find(node.getChild(index), predicate)?.let { return it }
            return null
        }
        fun awaitNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (SystemClock.uptimeMillis() < deadline) {
                find(appRoot(), predicate)?.let { return it }
                SystemClock.sleep(100)
            }
            fun describe(node: AccessibilityNodeInfo?, depth: Int = 0): String {
                if (node == null || depth > 12) return ""
                return "  ".repeat(depth) + "${node.className}: text=${node.text}, description=${node.contentDescription}, editable=${node.isEditable}\n" +
                    (0 until node.childCount).joinToString("") { describe(node.getChild(it), depth + 1) }
            }
            throw AssertionError("Prompt accessibility node was not found\n" + describe(automation.rootInActiveWindow))
        }
        fun toggle(label: String) {
            var button = awaitNode { it.contentDescription?.toString() == label }
            while (!button.isClickable) button = button.parent ?: throw AssertionError("Prompt toggle is not clickable")
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContentView(ComposeView(activity).apply {
                    setContent { MaterialTheme { CustomPromptEditor(prompt, "test|book") { fail("Folding must not change the prompt") } } }
                })
            }
            assertEquals(prompt, awaitNode { it.isEditable }.text.toString())
            toggle(uiText(R.string.translation_prompt_collapse))
            awaitNode { it.contentDescription?.toString() == uiText(R.string.translation_prompt_expand) }
            assertNull(find(appRoot()) { it.isEditable })
            toggle(uiText(R.string.translation_prompt_expand))
            assertEquals(prompt, awaitNode { it.isEditable }.text.toString())
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
