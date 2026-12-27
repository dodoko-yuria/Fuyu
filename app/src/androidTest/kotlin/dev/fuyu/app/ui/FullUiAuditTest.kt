// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.manga.*
import kotlinx.coroutines.flow.MutableStateFlow
import dev.fuyu.app.uiText
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject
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

    private val variant get() = InstrumentationRegistry.getArguments().getString("auditVariant") ?: "baseline"
    private fun capture(name: String) {
        compose.waitForIdle()
        // Allow platform dialogs and their window transitions to finish drawing.
        SystemClock.sleep(900)
        automation.waitForIdle(500, 5000)
        val dir = File(context.getExternalFilesDir(null), "full-ui-evidence/" + variant).apply { mkdirs() }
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
        val language = InstrumentationRegistry.getArguments().getString("auditLocale") ?: "ru"
        context.getSharedPreferences("fuyu_ui_language", Context.MODE_PRIVATE).edit().putString("language", language).commit()
        context.getSharedPreferences("fuyu_onboarding", Context.MODE_PRIVATE).edit().putBoolean("finished", true).commit()
        UiLanguage.init(context)
        val theme = AppThemePrefs(context).apply { setSchedule(false); setMaterialYou(false); setMode(if (variant == "en-amoled") THEME_AMOLED else THEME_LIGHT) }
        val candidate = context.resources.getIdentifier("port_updates", "string", context.packageName) != 0
        val sources = MangaRepository(context).sources
        if (candidate) {
            val cover = File(context.cacheDir, "audit-cover.png")
            val bitmap = Bitmap.createBitmap(160, 240, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(38, 53, 89))
            canvas.drawCircle(80f, 85f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 178, 215) })
            cover.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val entry = ShelfEntry(sources.first().name, 9182736000L, "/fixture", "https://example.invalid/fixture",
                "A very long shared manga title for two different sources", cover.toURI().toString(), null,
                emptySet(), false, 0)
            val downloads = (1..4).map { number ->
                val item = MangaDownload(entry, number.toLong(), "/chapter/$number", "First chapter $number", 1,
                    cover.length(), 1700000000000L + number)
                val folder = File(context.filesDir, "fuyu_downloads/${item.key}").apply { mkdirs() }
                cover.copyTo(File(folder, "123.img"), overwrite = true)
                File(folder, "manifest.json").writeText(JSONObject().put("download", item.json())
                    .put("pages", JSONArray().put(JSONObject().put("id", 123).put("url", "/page"))).toString())
                item
            }
            bitmap.recycle()
            context.getSharedPreferences("fuyu_downloads", Context.MODE_PRIVATE).edit()
                .putString("entries", JSONArray(downloads.map { it.json() }).toString()).commit()
        }
        val repository = MangaRepository(context)
        val vm = MangaViewModel(repository)
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent { FuyuTheme(theme) { FuyuHome(theme, vm = vm) } }
        waitForText(uiText(R.string.home_settings))
        compose.onNodeWithText(uiText(R.string.home_settings)).performClick()
        waitForText(uiText(R.string.settings_appearance))
        ends("01-hub")
        val interval = context.resources.getIdentifier("port_interval", "string", context.packageName)
        val updates = context.resources.getIdentifier("port_updates", "string", context.packageName)
        if (candidate) {
            fun entry(index: Int) = ShelfEntry(sources[index].name, 9182736000L + index, "/fixture",
                "https://example.invalid/fixture", "A very long shared manga title for two different sources",
                File(context.cacheDir, "audit-cover.png").toURI().toString(), null,
                emptySet(), false, 0)
            val first = entry(0); val second = entry(1)
            (1..4).forEach { repository.downloadHistory.finish(DownloadResult(first, it.toLong(), "First chapter $it", "completed", 1700000000000L + it)) }
            repository.downloadHistory.finish(DownloadResult(second, 5, "Second chapter", "completed", 1700000000005L))
            repository.downloadHistory.finish(DownloadResult(second, 6, "Failed chapter", "failed", 1700000000006L))
            @Suppress("UNCHECKED_CAST")
            val tasks = vm.javaClass.getDeclaredField("_tasks").apply { isAccessible = true }
                .get(vm) as MutableStateFlow<Map<String, MangaDownloadTask>>
            val task = MangaDownloadTask("fixture-active", first, "Active chapter", 1, 4, 7)
            tasks.value = mapOf(task.key to task)
        }
        for ((id, marker, name) in listOf(
            Triple(if (updates != 0) updates else R.string.update_settings, if (interval != 0) interval else R.string.update_wifi, "02-updates"),
            Triple(R.string.fuyu_downloads, if (candidate) R.string.fuyu_downloads else R.string.download_queue_empty, "03-downloads"),
            Triple(R.string.fuyu_recommendations, R.string.recommend_personal, "04-recommendations"),
            Triple(R.string.network_title, R.string.fuyu_network_connection, "05-network"),
            Triple(R.string.fuyu_storage, R.string.storage_location, "06-storage"),
            Triple(R.string.ui_382, R.string.ui_383, "07-logs"),
            Triple(R.string.ui_403, R.string.ui_403, "09-about"),
        )) {
            click(id)
            if (id == R.string.ui_403) waitForText("Fuyu") else waitForText(uiText(marker))
            ends(name)

            if (candidate && id == R.string.network_title) capture("05-network-mobile")
            if (candidate && id == R.string.fuyu_storage) {
                val delete = context.resources.getIdentifier("port_delete_data", "string", context.packageName)
                click(delete); ends("06-storage-delete")
                compose.onNodeWithText("A very long shared manga title for two different sources").performScrollTo().performClick()
                capture("06-storage-delete-expanded")
                back()
            }
            if (candidate && id == R.string.fuyu_recommendations) {
                val genres = context.resources.getIdentifier("port_excluded_genres", "string", context.packageName)
                click(genres)
                capture("04-recommendations-genres")
                compose.onNodeWithText(uiText(R.string.action_cancel)).performClick()
            }
            if (candidate && id == R.string.fuyu_downloads) {
                val tag = "download-group:completed:${mangaKey(sources.first().name, 9182736000L)}"
                val queue = compose.onNodeWithTag("download-queue")
                queue.performScrollToNode(hasTestTag(tag))
                capture("03-downloads-completed")
                compose.onNodeWithTag(tag).performClick()
                (1..4).forEach { compose.onNodeWithText("First chapter $it").assertExists() }
                // Place the completed section at the top so all four chapters are visible.
                queue.performScrollToIndex(5)
                capture("03-downloads-expanded")
            }
            if (candidate && name == "02-updates") {
                val constraints = context.resources.getIdentifier("port_constraints", "string", context.packageName)
                click(constraints); capture("02-update-constraints")
                compose.onNodeWithText(uiText(R.string.action_cancel)).performClick()
            }
            if (id == R.string.ui_382) {
                if (candidate) {
                    capture("07-logs-disabled")
                    compose.onNodeWithText(uiText(R.string.ui_383)).performClick()
                    vm.diagnostics.record("Application information", level = DiagnosticLevel.INFO)
                    vm.diagnostics.record("Application warning", level = DiagnosticLevel.WARN)
                    vm.diagnostics.record("Application error", level = DiagnosticLevel.ERROR)
                    vm.diagnostics.record("Network warning", network = true, level = DiagnosticLevel.WARN)
                    capture("07-logs-enabled")
                }
                for ((log, logName) in listOf(R.string.ui_389 to "08-app-log",
                    R.string.fuyu_network_log to "08-network-log", R.string.fuyu_crash_log to "08-crash-log")) {
                    click(log)
                    waitForText(uiText(log))
                    ends(logName)
                    if (candidate && log == R.string.ui_389) {
                        compose.onNodeWithText(uiText(R.string.port_warn)).performClick()
                        capture("08-app-log-warnings")
                    }
                    back()
                    waitForText(uiText(R.string.ui_383))
                }
            }
            back()
            waitForText(uiText(R.string.settings_appearance))
        }

    }
}
