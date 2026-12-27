// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.manga.MangaRepository
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Captures the real settings routes on an isolated Android emulator. */
@RunWith(AndroidJUnit4::class)
class FullUiAuditTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext

    private fun waitForText(text: String) {
        compose.waitUntil(15000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(id: Int) {
        compose.onNodeWithText(uiText(id)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun event(down: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        try { check(automation.injectInputEvent(e, true)) } finally { e.recycle() }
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
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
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
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun captureSettingsRoutes() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fullUiAudit") == "true")
        context.getSharedPreferences("fuyu_ui_language", Context.MODE_PRIVATE).edit().putString("language", "ru").commit()
        context.getSharedPreferences("fuyu_onboarding", Context.MODE_PRIVATE).edit().putBoolean("finished", true).commit()
        UiLanguage.init(context)
        val theme = AppThemePrefs(context).apply { setSchedule(false); setMaterialYou(false); setMode(THEME_LIGHT) }
        val vm = MangaViewModel(MangaRepository(context))
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent { FuyuTheme(theme) { FuyuHome(theme, vm = vm) } }
        waitForText(uiText(R.string.home_settings))
        compose.onNodeWithText(uiText(R.string.home_settings)).performClick()
        waitForText(uiText(R.string.settings_appearance))
        ends("01-hub")
        val interval = context.resources.getIdentifier("port_interval", "string", context.packageName)
        val updates = context.resources.getIdentifier("port_updates", "string", context.packageName)
        for ((id, marker, name) in listOf(
            Triple(if (updates != 0) updates else R.string.update_settings, if (interval != 0) interval else R.string.update_wifi, "02-updates"),
            Triple(R.string.fuyu_downloads, R.string.download_queue_empty, "03-downloads"),
            Triple(R.string.fuyu_recommendations, R.string.recommend_personal, "04-recommendations"),
            Triple(R.string.network_title, R.string.fuyu_network_connection, "05-network"),
            Triple(R.string.fuyu_storage, R.string.storage_location, "06-storage"),
            Triple(R.string.ui_382, R.string.ui_383, "07-logs"),
            Triple(R.string.ui_403, R.string.ui_403, "09-about"),
        )) {
            click(id)
            if (id == R.string.ui_403) waitForText("Fuyu") else waitForText(uiText(marker))
            ends(name)
            if (id == R.string.ui_382) {
                for ((log, logName) in listOf(R.string.ui_389 to "08-app-log",
                    R.string.fuyu_network_log to "08-network-log", R.string.fuyu_crash_log to "08-crash-log")) {
                    click(log)
                    waitForText(uiText(log))
                    ends(logName)
                    back()
                    waitForText(uiText(R.string.ui_383))
                }
            }
            back()
            waitForText(uiText(R.string.settings_appearance))
        }
    }
}
