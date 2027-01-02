// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.data.roomPreferences
import dev.fuyu.app.ui.FuyuSources
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.uiText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Captures the production composables with offline fixture data in two themes. */
@RunWith(AndroidJUnit4::class)
class KotatsuPortEvidenceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext
    private val variant get() = InstrumentationRegistry.getArguments().getString("portVariant") ?: "ru-light"
    private var route by mutableStateOf("sources")
    private var readerSettings by mutableStateOf(false)
    private var frameIndex = 0
    private val frameDir get() = File(context.getExternalFilesDir(null), "kotatsu-evidence/$variant/zoom-frames")

    private fun capture(name: String) {
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        automation.waitForIdle(500, 5000)
        SystemClock.sleep(750)
        val image = requireNotNull(automation.takeScreenshot())
        val dir = File(context.getExternalFilesDir(null), "kotatsu-evidence/$variant").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
    }
    /** Sample the real display during the gesture; emulator screenrecord may omit image layers. */
    private fun recordFrame() {
        if (variant != "ru-light") return
        frameDir.mkdirs()
        // A newly composed lazy page can still be decoding after the input event.
        // Wait for the fixture image to be drawn before sampling the display.
        val deadline = SystemClock.elapsedRealtime() + 5_000
        var image: Bitmap
        while (true) {
            // Advance the Compose test clock after input injected outside the test rule.
            compose.waitForIdle()
            instrumentation.waitForIdleSync()
            SystemClock.sleep(150)
            image = requireNotNull(automation.takeScreenshot())
            val blueSamples = listOf(.25f to .33f, .75f to .33f, .25f to .67f, .75f to .67f).count { (x, y) ->
                val pixel = image.getPixel((image.width * x).toInt(), (image.height * y).toInt())
                Color.blue(pixel) - Color.red(pixel) > 25 && Color.green(pixel) - Color.red(pixel) > 12
            }
            if (blueSamples >= 3) break
            image.recycle()
            check(SystemClock.elapsedRealtime() < deadline) { "Webtoon page did not render during gesture" }
        }
        val time = SystemClock.elapsedRealtime()
        val name = "%05d.png".format(java.util.Locale.ROOT, frameIndex++)
        File(frameDir, name).outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
        File(frameDir, "frames.tsv").appendText("$time\t$name\n")
    }
    private fun event(down: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        try { check(automation.injectInputEvent(e, true)) } finally { e.recycle() }
    }
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        event(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(35)
        event(down, MotionEvent.ACTION_UP, x, y)
    }
    private fun swipe(x: Float, start: Float, end: Float) {
        val down = SystemClock.uptimeMillis()
        event(down, MotionEvent.ACTION_DOWN, x, start)
        for (i in 1..18) {
            SystemClock.sleep(16); event(down, MotionEvent.ACTION_MOVE, x, start + (end - start) * i / 18)
        }
        event(down, MotionEvent.ACTION_UP, x, end)
    }
    private fun pinch(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, distance: Float, count: Int) {
            val props = Array(count) { i -> MotionEvent.PointerProperties().apply {
                id = i; toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                this.x = x + if (i == 0) -distance else distance
                this.y = y; pressure = 1f; size = 1f
            } }
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(automation.injectInputEvent(e, true)) } finally { e.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 25f, 1)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 25f, 2)
        for (i in 1..14) {
            SystemClock.sleep(40); send(MotionEvent.ACTION_MOVE, 25f + 50f * i / 14, 2)
            SystemClock.sleep(40); recordFrame()
        }
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 75f, 2)
        send(MotionEvent.ACTION_UP, 75f, 1)
    }
    private fun page(): ByteArray {
        val bitmap = Bitmap.createBitmap(160, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(105, 145, 180))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(48, 76, 110) }
        for (y in 15 until 240 step 35) canvas.drawRect(20f, y.toFloat(), 140f, y + 3f, paint)
        return ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); bitmap.recycle(); out.toByteArray()
        }
    }

    @Test fun captureSourcesAndContinuousZoom() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("kotatsuEvidence") == "true")
        val language = context.roomPreferences("fuyu_ui_language")
        val oldLanguage = language.getString("language", null)
        if (variant == "ru-light") frameDir.deleteRecursively()
        language.edit().putString("language", if (variant == "ru-light") "ru" else "en").commit()
        UiLanguage.init(context)
        try {
            PortTestContext(context).use { ctx ->
                val repo = MangaRepository(ctx, networkEnabled = false)
                val sources = repo.sources.take(2)
                repo.sourceSelection.let { selection ->
                    selection.enabled.value.forEach { selection.setEnabled(it, false) }
                    sources.forEach { selection.setEnabled(it.name, true) }
                }
                val vm = MangaViewModel(repo)
                val theme = AppThemePrefs(ctx).apply {
                    setSchedule(false); setMaterialYou(false)
                    setMode(if (variant == "ru-light") THEME_LIGHT else THEME_AMOLED)
                }
                val png = page()
                val manga = runBlocking {
                    repo.local.importStream(ByteArrayInputStream(fixtureArchive((1..9).map { "$it.png" to png })), "Webtoon fixture")
                }
                compose.runOnUiThread {
                    compose.activity.enableEdgeToEdge()
                    compose.activity.setContent {
                        val state by vm.state.collectAsStateWithLifecycle()
                        FuyuTheme(theme) {
                            if (route == "sources") {
                                FuyuSources(vm, { content -> content() }, {})
                            } else if (state.session != null) {
                                Box(Modifier.fillMaxSize()) {
                                    MangaReaderScreen(state, vm, { vm.back() }, {}, readerSettings) { readerSettings = true }
                                    if (readerSettings) MangaReaderSettingsScreen(state, vm) { readerSettings = false }
                                }
                            }
                        }
                    }
                }
                compose.waitForIdle()
                capture("01-sources")
                compose.onNodeWithTag("sources-search").performClick()
                compose.onNode(hasSetTextAction()).performTextInput(sources.first().title)
                capture("02-source-search")
                compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                compose.onNodeWithTag("source-settings:${sources.first().name}").performClick()
                compose.waitUntil(15_000) {
                    runCatching { compose.onAllNodesWithText(uiText(R.string.source_setting_domain), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
                }
                compose.onNodeWithText(uiText(R.string.source_setting_domain)).assertIsDisplayed()
                capture("03-source-settings-domain")
                compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                compose.runOnIdle { vm.setMode(MangaReaderMode.WEBTOON); vm.openManga(manga) }
                compose.waitUntil(15_000) { vm.state.value.stage == MangaStage.DETAILS && !vm.state.value.loading }
                compose.runOnIdle { route = "reader"; vm.openChapter(manga.chapters!!.single()) }
                compose.waitUntil(15_000) { vm.state.value.session != null }
                compose.onNodeWithContentDescription(uiText(R.string.manga_reader_settings)).performClick()
                capture("04-reader-menu")
                compose.onNodeWithText(uiText(R.string.manga_reader_settings)).performClick()
                compose.waitUntil(15_000) {
                    runCatching {
                        compose.onNodeWithText(uiText(R.string.kt_page_gap), substring = true).assertExists()
                    }.isSuccess
                }
                compose.onNodeWithText(uiText(R.string.kt_page_gap), substring = true).assertExists()
                compose.onNodeWithText(uiText(R.string.manga_reader_appearance)).assertExists()
                compose.onNodeWithTag("reader-menu-sheet", useUnmergedTree = true).assertDoesNotExist()
                capture("04-reader-settings-fullscreen")
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                compose.waitUntil(15_000) { !readerSettings }
                val bounds = compose.activity.window.decorView
                val width = bounds.width.toFloat(); val height = bounds.height.toFloat()
                tap(width * .5f, height * .48f)
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithContentDescription(uiText(R.string.reading_stats_chapters_list))
                        .fetchSemanticsNodes().isEmpty()
                }
                tap(width * .5f, height * .48f)
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithContentDescription(uiText(R.string.reading_stats_chapters_list))
                        .fetchSemanticsNodes().isNotEmpty()
                }
                // The modal sheet has its own window and back dispatcher.
                compose.onNodeWithContentDescription(uiText(R.string.manga_reader_settings)).performClick()
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithTag("reader-menu-sheet", useUnmergedTree = true)
                        .fetchSemanticsNodes().isEmpty()
                }
                val first = compose.onNodeWithTag("webtoon-page-0")
                compose.waitUntil(15_000) {
                    runCatching { first.fetchSemanticsNode().size.height > 100 }.getOrDefault(false)
                }
                tap(width * .5f, height * .48f)
                compose.waitForIdle()
                capture("05-reader-info")
                val before = first.fetchSemanticsNode().size.height
                val seam = compose.onNodeWithTag("webtoon-page-1").fetchSemanticsNode().positionInRoot.y
                assertTrue("The page seam must be visible", seam in 24f..(height - 24f))
                recordFrame()
                pinch(width * .5f, seam)
                compose.waitForIdle()
                val enlarged = (0..2).mapNotNull { i ->
                    runCatching { compose.onNodeWithTag("webtoon-page-$i").fetchSemanticsNode().size.height }.getOrNull()
                }.maxOrNull() ?: 0
                assertTrue("Continuous zoom did not enlarge the pages", enlarged > before * 1.2f)
                capture("06-zoom-at-seam")
                repeat(24) {
                    if (vm.state.value.pageIndex < 5) {
                        swipe(width * .55f, height * .80f, height * .22f)
                        recordFrame()
                    }
                }
                compose.waitForIdle()
                assertTrue("Scrolling must reach five more pages", vm.state.value.pageIndex >= 5)
                val later = (5..8).mapNotNull { i ->
                    runCatching { compose.onNodeWithTag("webtoon-page-$i").fetchSemanticsNode().size.height }.getOrNull()
                }.maxOrNull() ?: 0
                assertTrue("Later pages must retain the shared zoom", later > before * 1.2f)
                capture("07-zoom-after-five-pages")
                recordFrame()
            }
        } finally {
            language.edit().apply { if (oldLanguage == null) remove("language") else putString("language", oldLanguage) }.commit()
            UiLanguage.init(context)
        }
    }
}
