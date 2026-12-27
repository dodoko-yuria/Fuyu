// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.app.Instrumentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.manga.MangaRepository
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Exercises the settings routes through the actual home navigation on an isolated emulator. */
@RunWith(AndroidJUnit4::class)
class FullUiAuditTest {
    private val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext

    private fun find(text: String): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it)?.let { hit -> return hit } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for $label")
    }

    private fun event(down: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        try { check(automation.injectInputEvent(e, true)) } finally { e.recycle() }
    }

    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        event(down, MotionEvent.ACTION_DOWN, x, y)
        SystemClock.sleep(45)
        event(down, MotionEvent.ACTION_UP, x, y)
    }

    private fun swipe(up: Boolean) {
        val size = context.resources.displayMetrics
        val x = size.widthPixels * .55f
        val a = size.heightPixels * if (up) .75f else .30f
        val b = size.heightPixels * if (up) .30f else .75f
        val down = SystemClock.uptimeMillis()
        event(down, MotionEvent.ACTION_DOWN, x, a)
        for (i in 1..16) {
            SystemClock.sleep(16)
            event(down, MotionEvent.ACTION_MOVE, x, a + (b-a)*i/16)
        }
        event(down, MotionEvent.ACTION_UP, x, b)
        SystemClock.sleep(350)
    }

    private fun bounds(text: String): Rect? {
        val n = find(text) ?: return null
        val r = Rect().also(n::getBoundsInScreen)
        return r.takeIf { !it.isEmpty && it.centerY() in 30 until context.resources.displayMetrics.heightPixels - 30 }
    }

    private fun click(id: Int) {
        val label = uiText(id)
        var r = bounds(label)
        if (r == null) {
            repeat(6) { if (r == null) { swipe(true); r = bounds(label) } }
            repeat(6) { if (r == null) { swipe(false); r = bounds(label) } }
        }
        checkNotNull(r) { "Missing visible row $label" }
        var node = find(label)
        while (node != null && !node.isClickable) node = node.parent
        if (node == null || !node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            tap(r!!.exactCenterX(), r!!.exactCenterY())
        }
        SystemClock.sleep(700)
    }

    private fun capture(name: String) {
        SystemClock.sleep(350)
        val dir = File(context.getExternalFilesDir(null), "full-ui-evidence").apply { mkdirs() }
        val bmp = checkNotNull(automation.takeScreenshot())
        File(dir, "$name.png").outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bmp.recycle()
    }

    private fun ends(name: String) {
        capture("$name-top")
        repeat(5) { swipe(true) }
        capture("$name-bottom")
        repeat(5) { swipe(false) }
    }

    private fun back() {
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        SystemClock.sleep(500)
    }

    @Test fun captureSettingsRoutes() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fullUiAudit") == "true")
        context.getSharedPreferences("fuyu_ui_language", Context.MODE_PRIVATE).edit().putString("language", "ru").commit()
        context.getSharedPreferences("fuyu_onboarding", Context.MODE_PRIVATE).edit().putBoolean("finished", true).commit()
        UiLanguage.init(context)
        val theme = AppThemePrefs(context).apply { setSchedule(false); setMaterialYou(false); setMode(THEME_LIGHT) }
        val vm = MangaViewModel(MangaRepository(context))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.enableEdgeToEdge(); it.setContent { FuyuTheme(theme) { FuyuHome(theme, vm = vm) } } }
            waitFor("home settings") { bounds(uiText(R.string.home_settings)) != null }
            click(R.string.home_settings)
            waitFor("settings hub") { find(uiText(R.string.settings_appearance)) != null }
            ends("01-hub")
            for ((id, name) in listOf(
                R.string.update_settings to "02-updates", R.string.fuyu_downloads to "03-downloads",
                R.string.fuyu_recommendations to "04-recommendations", R.string.network_title to "05-network",
                R.string.fuyu_storage to "06-storage", R.string.ui_382 to "07-logs", R.string.ui_403 to "09-about",
            )) {
                click(id)
                val marker = when (id) {
                    R.string.update_settings -> R.string.update_wifi
                    R.string.fuyu_downloads -> R.string.download_queue_empty
                    R.string.fuyu_recommendations -> R.string.recommend_personal
                    R.string.network_title -> R.string.network_proxy
                    R.string.fuyu_storage -> R.string.storage_location
                    R.string.ui_382 -> R.string.ui_383
                    else -> R.string.ui_452
                }
                waitFor("page $name") {
                    if (id == R.string.ui_403) find("Fuyu") != null else find(uiText(marker)) != null
                }
                ends(name)
                if (id == R.string.ui_382) {
                    for ((log, logName) in listOf(R.string.ui_389 to "08-app-log",
                        R.string.fuyu_network_log to "08-network-log", R.string.fuyu_crash_log to "08-crash-log")) {
                        click(log)
                        waitFor(logName) { find(uiText(log)) != null }
                        ends(logName)
                        back()
                    }
                }
                back()
                waitFor("settings hub after $name") { find(uiText(R.string.settings_appearance)) != null ||
                    find(uiText(R.string.home_settings)) != null }
            }
        }
    }
}
