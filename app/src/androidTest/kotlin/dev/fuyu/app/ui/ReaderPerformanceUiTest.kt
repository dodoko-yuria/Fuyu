// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Window
import android.view.WindowInsets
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
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.data.roomPreferences
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.FuyuTheme
import dev.fuyu.app.uiText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.Closeable
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Runs in a normal Activity with the real Android frame clock and system input injection.
 * A disposable debug probe records recognition time. PixelCopy observes the window surface.
 */
@RunWith(AndroidJUnit4::class)
class ReaderPerformanceUiTest {
    private val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation: UiAutomation get() = instrumentation.uiAutomation
    private val label get() = InstrumentationRegistry.getArguments().getString("label") ?: "test"
    private val probe by lazy { runCatching { Class.forName("dev.fuyu.app.manga.ReaderPerfProbe") }.getOrNull() }
    private fun probeLong(name: String) = probe?.getField(name)?.getLong(null) ?: 0L
    private fun probeInt(name: String) = probe?.getField(name)?.getInt(null) ?: 0
    private fun probeFloat(name: String) = probe?.getField(name)?.getFloat(null) ?: 1f
    private fun resetRecognition() { probe?.getField("recognizedAt")?.setLong(null, 0) }

    private fun waitFor(
        description: String,
        timeout: Long = 15_000,
        details: (() -> String)? = null,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(25)
        }
        fail("Timed out waiting for $description${details?.invoke()?.let { " ($it)" }.orEmpty()}")
    }

    private fun accessibilitySummary(): String {
        val root = automation.rootInActiveWindow ?: return "<no accessibility root>"
        val labels = mutableListOf<String>()
        fun collect(node: AccessibilityNodeInfo) {
            val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .distinct().joinToString("|")
            if (label.isNotBlank()) labels += label
            for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
        }
        collect(root)
        return labels.take(80).joinToString(" / ").take(3000)
    }

    private fun node(description: String? = null, text: String? = null, substring: Boolean = false): AccessibilityNodeInfo? {
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val textMatches = text?.let { expected ->
                val actual = n.text?.toString()
                if (substring) actual?.contains(expected) == true else actual == expected
            } ?: false
            if ((description != null && n.contentDescription?.toString() == description) ||
                textMatches) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { find(it)?.let { hit -> return hit } }
            return null
        }
        return automation.rootInActiveWindow?.let(::find)
    }

    private fun controlsVisible() = node(description = uiText(R.string.reading_stats_chapters_list)) != null
    private fun clickText(text: String) {
        waitFor("text $text") { node(text = text) != null }
        val bounds = Rect()
        node(text = text)!!.getBoundsInScreen(bounds)
        tap(bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun event(down: Long, time: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, time, action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        try { check(automation.injectInputEvent(e, true)) } finally { e.recycle() }
    }

    private fun tap(x: Float, y: Float): Long {
        val immersivePrompt = node(text = "Got it") ?: node(text = "Понятно")
        if (immersivePrompt != null) {
            val bounds = Rect()
            immersivePrompt.getBoundsInScreen(bounds)
            injectTap(bounds.exactCenterX(), bounds.exactCenterY())
            waitFor("system immersive prompt dismissal", timeout = 3_000) {
                node(text = "Got it") == null && node(text = "Понятно") == null
            }
        }
        return injectTap(x, y)
    }

    private fun injectTap(x: Float, y: Float): Long {
        val down = SystemClock.uptimeMillis()
        event(down, down, MotionEvent.ACTION_DOWN, x, y)
        SystemClock.sleep(35)
        val up = SystemClock.uptimeMillis()
        event(down, up, MotionEvent.ACTION_UP, x, y)
        return up
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        val down = SystemClock.uptimeMillis()
        event(down, down, MotionEvent.ACTION_DOWN, x1, y1)
        for (i in 1..16) {
            SystemClock.sleep(16)
            val f = i / 16f
            event(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x1 + (x2-x1)*f, y1 + (y2-y1)*f)
        }
        event(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x2, y2)
    }

    private fun pinch(x: Float, y: Float, zoomIn: Boolean = true) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, spread: Float, count: Int) {
            val props = Array(count) { i -> MotionEvent.PointerProperties().apply {
                id = i; toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                this.x = x + if (i == 0) -spread else spread
                this.y = y
                pressure = 1f
                size = 1f
            } }
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(automation.injectInputEvent(e, true)) } finally { e.recycle() }
        }
        val start = if (zoomIn) 30f else 70f
        val end = if (zoomIn) 70f else 30f
        send(MotionEvent.ACTION_DOWN, start, 1)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), start, 2)
        for (i in 1..10) {
            SystemClock.sleep(16)
            send(MotionEvent.ACTION_MOVE, start + (end - start) * i / 10f, 2)
        }
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), end, 2)
        send(MotionEvent.ACTION_UP, end, 1)
    }

    private data class Fixture(
        val activity: ComponentActivity, val vm: MangaViewModel, val theme: AppThemePrefs,
        val chapter: MangaChapter, val next: MangaChapter, val area: Rect,
    ) {
        fun x(f: Float = .5f) = area.left + area.width() * f
        fun y(f: Float = .5f) = area.top + area.height() * f
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        val context = instrumentation.targetContext
        UiLanguage.init(context)
        val onboarding = context.roomPreferences("fuyu_onboarding")
        val finished = onboarding.getBoolean("finished", false)
        onboarding.edit().putBoolean("finished", true).commit()
        val repo = MangaRepository(context)
        val oldEntries = repo.downloads.entries.value
        val themePrefs = context.roomPreferences("fuyu_theme")
        val oldTheme = themePrefs.all.toMap()
        val source = repo.sources.first()
        val positions = MangaPositions(context)
        val oldPositions = positions.exportState()
        val titles = context.roomPreferences("fuyu_title_preferences")
        val titleKey = mangaKey(source.name, 849260099L)
        val lastKey = "last:$titleKey"
        val pageKeys = (0..1).map { "page:" + mangaKey(source.name, 849260099L, 849260100L + it) }
        val oldTitle = titles.getString(titleKey, null)
        titles.edit().remove(titleKey).commit()
        positions.restoreState(oldPositions.toMutableMap().apply {
            remove(lastKey)
            pageKeys.forEach { remove(it) }
            put(lastKey, 849260100L)
            put(pageKeys.first(), 1)
        })
        val chapters = (0..1).map { i ->
            MangaChapter(849260100L + i, "Reader fixture chapter ${i+1}", (i+1).toFloat(),
                0, "/reader-fixture-chapter-$i", null, 0, null, source)
        }
        val manga = Manga(id = 849260099L, title = "Reader fixture", altTitles = emptySet(),
            url = "/reader-fixture", publicUrl = "https://example.invalid/fixture", rating = -1f,
            contentRating = null, coverUrl = null, largeCoverUrl = null, tags = emptySet(), state = null,
            authors = emptySet(), description = "Local fixture", chapters = chapters, source = source)
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        requireNotNull(context.getSystemService(android.view.WindowManager::class.java)).defaultDisplay.getRealMetrics(metrics)
        val scale = min(1f, 1600f / max(metrics.widthPixels, metrics.heightPixels))
        val width = (metrics.widthPixels * scale).toInt().coerceAtLeast(1)
        val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)
        val dirs = mutableListOf<File>()
        try {
            val entries = oldEntries.toMutableList()
            for (chapter in chapters) {
                val entry = MangaDownload(ShelfEntry.from(manga, false, 0), chapter.id, chapter.url,
                    chapter.title.orEmpty(), 3, 1, 1)
                val dir = File(context.filesDir, "fuyu_downloads/${entry.key}")
                check(!dir.exists() && dir.mkdirs())
                dirs += dir
                val pages = JSONArray()
                for (i in 0..2) {
                    val id = i + 1
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(if (i == 0) Color.BLACK else Color.WHITE)
                    if (i == 2) {
                        val canvas = android.graphics.Canvas(bitmap)
                        val paint = Paint()
                        for (row in 0 until 16) for (col in 0 until 9) {
                            paint.color = if ((row + col) % 2 == 0) Color.BLACK else Color.rgb(240, 180, 90)
                            canvas.drawRect(col*width/9f, row*height/16f, (col+1)*width/9f, (row+1)*height/16f, paint)
                        }
                    } else {
                        val canvas = android.graphics.Canvas(bitmap)
                        val paint = Paint().apply { color = if (i == 0) Color.WHITE else Color.BLACK }
                        canvas.drawRect(width*.416f, height*.453f, width*.584f, height*.547f, paint)
                    }
                    File(dir, "$id.img").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                    pages.put(JSONObject().put("id", id).put("url", "/page-$id").put("preview", JSONObject.NULL))
                }
                File(dir, "manifest.json").writeText(JSONObject().put("pages", pages)
                    .put("chapters", JSONArray()).toString())
                entries += entry
            }
            repo.downloads.replaceEntries(entries)
            val loader = MangaDetailsLoader(session = repo::detailsSession,
                snapshot = { DetailsSnapshot(manga, System.currentTimeMillis()) },
                fetch = { _, _ -> error("Fixture must use its local snapshot") }, online = { false })
            val vm = MangaViewModel(repo, loader)
            val theme = AppThemePrefs(context).apply {
                setSchedule(false); setMaterialYou(false); setMode(THEME_LIGHT)
            }
            vm.setMode(MangaReaderMode.LTR)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                lateinit var activity: ComponentActivity
                scenario.onActivity {
                    activity = it
                    it.enableEdgeToEdge()
                    it.setContent { FuyuTheme(theme) { FuyuHome(theme, vm = vm) } }
                }
                instrumentation.runOnMainSync { vm.openManga(manga) }
                waitFor("details") { vm.state.value.stage == MangaStage.DETAILS }
                clickText(chapters[0].title!!)
                waitFor("reader session") { vm.state.value.session != null }
                waitFor("reader controls") { controlsVisible() }
                SystemClock.sleep(700)
                val area = Rect()
                instrumentation.runOnMainSync {
                    val v = activity.window.decorView
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    area.set(loc[0], loc[1], loc[0]+v.width, loc[1]+v.height)
                }
                check(area.width() > 0 && area.height() > 0)
                block(Fixture(activity, vm, theme, chapters[0], chapters[1], area))
            }
        } finally {
            repo.downloads.replaceEntries(oldEntries)
            onboarding.edit().putBoolean("finished", finished).commit()
            titles.edit().apply { if (oldTitle == null) remove(titleKey) else putString(titleKey, oldTitle) }.commit()
            positions.restoreState(oldPositions)
            themePrefs.edit().clear().apply {
                oldTheme.forEach { (k, v) -> when (v) {
                    is String -> putString(k, v)
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Float -> putFloat(k, v)
                    is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
                    else -> Unit
                } }
            }.commit()
            dirs.forEach { it.deleteRecursively() }
        }
    }

    private data class Sample(val start: Long, val end: Long, val pixels: IntArray)
    private class Strip(private val window: Window) : Closeable {
        private val height = window.decorView.height
        private val thread = HandlerThread("reader-pixel-copy").apply { start() }
        private val handler = Handler(thread.looper)
        private val bitmap = Bitmap.createBitmap(1, height, Bitmap.Config.ARGB_8888)
        fun capture(): Sample {
            repeat(5) {
                val latch = CountDownLatch(1)
                var result = PixelCopy.ERROR_UNKNOWN
                val start = SystemClock.uptimeMillis()
                PixelCopy.request(window, Rect(2, 0, 3, height), bitmap, { code ->
                    result = code; latch.countDown()
                }, handler)
                check(latch.await(3, TimeUnit.SECONDS)) { "PixelCopy timed out" }
                if (result == PixelCopy.SUCCESS) {
                    val pixels = IntArray(height)
                    bitmap.getPixels(pixels, 0, 1, 0, 0, 1, height)
                    return Sample(start, SystemClock.uptimeMillis(), pixels)
                }
                SystemClock.sleep(10)
            }
            error("PixelCopy could not read the reader window")
        }
        override fun close() { thread.quitSafely(); bitmap.recycle() }
    }

    private data class TouchFrames(val up: Long, val recognized: Long, val frames: List<Sample>)
    private fun captureTap(strip: Strip, x: Float, y: Float): TouchFrames {
        resetRecognition()
        val running = AtomicBoolean(true)
        val frames = mutableListOf<Sample>()
        var failure: Throwable? = null
        val sampler = Thread {
            try {
                while (running.get()) {
                    frames += strip.capture()
                    SystemClock.sleep(8)
                }
            } catch (e: Throwable) { failure = e }
        }
        sampler.start()
        SystemClock.sleep(40)
        val up = tap(x, y)
        val remaining = up + 1100 - SystemClock.uptimeMillis()
        if (remaining > 0) SystemClock.sleep(remaining)
        running.set(false)
        sampler.join(5000)
        check(!sampler.isAlive && failure == null) { "Pixel sampling failed: $failure" }
        return TouchFrames(up, probeLong("recognizedAt"), frames)
    }

    private fun distance(a: Int, b: Int): Int = max(abs(Color.red(a)-Color.red(b)),
        max(abs(Color.green(a)-Color.green(b)), abs(Color.blue(a)-Color.blue(b))))

    private data class PanelTiming(val first: Long, val transition: Long, val interval: Long)
    private data class Timing(
        val recognize: Long, val top: Long, val bottom: Long, val interval: Long,
        val topTransition: Long, val bottomTransition: Long,
    )
    private fun timing(touch: TouchFrames, from: Sample, to: Sample, top: IntRange, bottom: IntRange): Timing {
        fun panel(range: IntRange): PanelTiming {
            var previous = touch.up
            var first = -1L
            var interval = 0L
            var stableAt = -1L
            var stableSamples = 0
            val changedPixels = range.filter { distance(from.pixels[it], to.pixels[it]) >= 48 }
            check(changedPixels.size >= 3) { "Insufficient panel contrast in $range" }
            for (sample in touch.frames) {
                if (sample.end < touch.up) continue
                if (first < 0) {
                    var streak = 0
                    for (i in range) {
                        val total = distance(from.pixels[i], to.pixels[i])
                        val threshold = min(32, max(12, total/3))
                        val changed = total >= 48 && distance(sample.pixels[i], from.pixels[i]) >= threshold &&
                            distance(sample.pixels[i], to.pixels[i]) <= total - threshold/2
                        streak = if (changed) streak + 1 else 0
                        if (streak >= 3) {
                            first = (sample.end - touch.up).coerceAtLeast(0)
                            interval = (sample.end - previous).coerceAtLeast(0)
                            break
                        }
                    }
                }
                if (first >= 0) {
                    // Measure the visible transition until at least 90% of the changed
                    // strip matches the destination in two consecutive samples.
                    val matching = changedPixels.count { i ->
                        val total = distance(from.pixels[i], to.pixels[i])
                        distance(sample.pixels[i], to.pixels[i]) <= max(8, total/6)
                    }
                    if (matching * 10 >= changedPixels.size * 9) {
                        if (stableSamples++ == 0) stableAt = (sample.end - touch.up).coerceAtLeast(0)
                        if (stableSamples >= 2) return PanelTiming(first, (stableAt - first).coerceAtLeast(0), interval)
                    } else {
                        stableSamples = 0
                    }
                }
                previous = sample.end
            }
            error("No stable panel change in ${range.first}..${range.last}")
        }
        val a = panel(top)
        val b = panel(bottom)
        check(touch.recognized >= touch.up) { "Missing recognition timestamp" }
        return Timing(touch.recognized-touch.up, a.first, b.first, max(a.interval,b.interval), a.transition, b.transition)
    }

    @Test fun measureRealTouchToVisiblePanels() {
        assumeTrue("Disposable timing probe is installed by the Android UI workflow", probe != null)
        withFixture { f ->
            val window = f.activity.window
            val h = window.decorView.height
            val density = f.activity.resources.displayMetrics.density
            val (status, nav) = run {
                var insets = 0 to 0
                instrumentation.runOnMainSync {
                    val root = window.decorView.rootWindowInsets!!
                    insets = root.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top to
                        root.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
                }
                insets
            }
            val top = (status + 2)..min(h-1, status + (60*density).toInt())
            val bottom = max(0, h-nav-(52*density).toInt())..min(h-1, h-nav-(4*density).toInt())
            Strip(window).use { strip ->
                val shown = strip.capture()
                val firstClose = captureTap(strip, f.x(), f.y())
                waitFor("hidden controls") { !controlsVisible() }
                val hidden = strip.capture()
                val records = mutableListOf<Pair<String, Timing>>()
                records += "first-close" to timing(firstClose, shown, hidden, top, bottom)
                val firstOpen = captureTap(strip, f.x(), f.y())
                waitFor("shown controls") { controlsVisible() }
                records += "first-open" to timing(firstOpen, hidden, shown, top, bottom)
                repeat(3) {
                    tap(f.x(), f.y()); waitFor("warmup hide") { !controlsVisible() }; SystemClock.sleep(400)
                    tap(f.x(), f.y()); waitFor("warmup show") { controlsVisible() }; SystemClock.sleep(400)
                }
                repeat(20) {
                    val close = captureTap(strip, f.x(), f.y())
                    waitFor("hidden controls") { !controlsVisible() }
                    records += "close" to timing(close, shown, hidden, top, bottom)
                    val open = captureTap(strip, f.x(), f.y())
                    waitFor("shown controls") { controlsVisible() }
                    records += "open" to timing(open, hidden, shown, top, bottom)
                }
                val output = File(instrumentation.targetContext.getExternalFilesDir(null), "reader-evidence")
                output.mkdirs()
                File(output, "latency-$label.csv").writeText("phase,recognition_ms,top_ms,bottom_ms,sample_interval_ms,top_transition_ms,bottom_transition_ms\n" +
                    records.joinToString("\n") { (phase, v) ->
                        "$phase,${v.recognize},${v.top},${v.bottom},${v.interval},${v.topTransition},${v.bottomTransition}"
                    } + "\n")
                for (phase in listOf("first-close", "first-open", "close", "open")) {
                    val values = records.filter { it.first == phase }.map { it.second }
                    fun summary(nums: List<Long>): String {
                        val sorted = nums.sorted()
                        val median = if (sorted.size % 2 == 0) (sorted[sorted.size/2-1] + sorted[sorted.size/2])/2.0
                            else sorted[sorted.size/2].toDouble()
                        return "median=$median p95=${sorted[(kotlin.math.ceil(sorted.size*.95).toInt()-1).coerceAtLeast(0)]}"
                    }
                    android.util.Log.i("ReaderPerf", "$label $phase n=${values.size} " +
                        "recognition[${summary(values.map { it.recognize })}] " +
                        "top[${summary(values.map { it.top })}] bottom[${summary(values.map { it.bottom })}] " +
                        "top_transition[${summary(values.map { it.topTransition })}] " +
                        "bottom_transition[${summary(values.map { it.bottomTransition })}] " +
                        "max_sample_interval=${values.maxOf { it.interval }}ms")
                }
            }
        }
    }

    @Test fun measureChapterLookupCost() {
        val source = object : org.koitharu.kotatsu.parsers.model.MangaSource { override val name = "reader-benchmark" }
        val chapters = (0 until 10_000).map { i ->
            MangaChapter(i.toLong(), "Chapter $i", i.toFloat(), 0, "/$i",
                if (i % 3 == 0) "A" else "B", 0, if (i % 5 == 0) "extra" else "main", source)
        }
        val current = chapters[5001]
        fun original(delta: Int): MangaChapter? {
            val sequence = chapterSequence(chapters, current)
            val index = sequence.indexOfFirst { it.id == current.id }
            return if (index >= 0) sequence.getOrNull(index + delta) else null
        }
        val optimized = runCatching {
            Class.forName("dev.fuyu.app.manga.MangaTitlePreferencesKt")
                .getDeclaredMethod("chapterNeighbors", List::class.java, MangaChapter::class.java)
        }.getOrNull()
        val originalExpected = original(-1) to original(1)
        fun lookup() {
            if (optimized == null) {
                original(-1); original(1)
            } else {
                val result = optimized.invoke(null, chapters, current)!!
                assertEquals(originalExpected.first, result.javaClass.getMethod("getPrevious").invoke(result))
                assertEquals(originalExpected.second, result.javaClass.getMethod("getNext").invoke(result))
            }
        }
        repeat(8) { lookup() }
        val times = (0 until 30).map {
            val start = System.nanoTime()
            lookup()
            (System.nanoTime() - start) / 1000
        }.sorted()
        android.util.Log.i("ReaderPerf", "$label chapter-lookup-10000 us median=${(times[14]+times[15])/2.0} p95=${times[28]}")
    }

    private fun centerPixels(area: Rect): List<Int> {
        val bitmap = automation.takeScreenshot() ?: error("Screenshot unavailable")
        return try {
            (0 until 24).flatMap { row -> (0 until 24).map { col ->
                val x = area.left + (area.width() * (0.32f + col * 0.015f)).toInt()
                val y = area.top + (area.height() * (0.32f + row * 0.015f)).toInt()
                bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), y.coerceIn(0, bitmap.height - 1))
            } }
        } finally { bitmap.recycle() }
    }

    private fun saveScreen(name: String) {
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "reader-evidence")
        dir.mkdirs()
        val bitmap = automation.takeScreenshot() ?: error("Screenshot unavailable")
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun gesturesModesAndContrastScreens() {
        withFixture { f ->
            for ((themeName, theme) in listOf("light" to THEME_LIGHT, "amoled" to THEME_AMOLED)) {
                instrumentation.runOnMainSync { f.theme.setMode(theme) }
                SystemClock.sleep(500)
                for (page in 0..2) {
                    check(controlsVisible())
                    saveScreen("$themeName-page$page-open")
                    tap(f.x(), f.y())
                    waitFor("hidden controls") { !controlsVisible() }
                    SystemClock.sleep(400)
                    saveScreen("$themeName-page$page-closed")
                    tap(f.x(), f.y())
                    waitFor("shown controls") { controlsVisible() }
                    SystemClock.sleep(400)
                    if (page < 2) {
                        tap(f.x(.85f), f.y())
                        waitFor("page ${page+1}") { f.vm.state.value.pageIndex == page+1 }
                        SystemClock.sleep(400)
                    }
                }
                for (page in 1 downTo 0) {
                    tap(f.x(.15f), f.y())
                    waitFor("return to page $page") { f.vm.state.value.pageIndex == page }
                    SystemClock.sleep(500)
                }
            }
            for (mode in MangaReaderMode.entries) {
                instrumentation.runOnMainSync { f.vm.setMode(mode) }
                SystemClock.sleep(600)
                // In double-page layouts the exact screen center is the seam between two hit targets.
                val menuX = f.x(if (mode == MangaReaderMode.DOUBLE_LTR || mode == MangaReaderMode.DOUBLE_RTL) .42f else .5f)
                val visible = controlsVisible()
                val page = f.vm.state.value.pageIndex
                val taps = probeInt("tapCount")
                val transforms = probeInt("transformCount")
                tap(menuX, f.y())
                waitFor("first tap") { controlsVisible() != visible }
                tap(menuX, f.y())
                waitFor("second tap") { controlsVisible() == visible }
                assertEquals("$mode taps changed page", page, f.vm.state.value.pageIndex)
                if (probe != null) {
                    assertEquals("$mode taps were not recognized independently", taps + 2, probeInt("tapCount"))
                    assertEquals("$mode taps changed zoom", transforms, probeInt("transformCount"))
                }
                val beforePinch = probeInt("tapCount")
                val beforeZoom = probeInt("zoomCount")
                pinch(f.x(), f.y())
                SystemClock.sleep(600)
                assertEquals("$mode pinch changed menu", visible, controlsVisible())
                if (probe != null) {
                    assertEquals("$mode pinch became a tap", beforePinch, probeInt("tapCount"))
                    assertTrue("$mode pinch did not transform", probeInt("zoomCount") > beforeZoom)
                }
                // Reset the pinch zoom before testing a page scroll.
                pinch(f.x(), f.y(), zoomIn = false); SystemClock.sleep(600)
                val beforeScroll = probeInt("tapCount")
                if (mode == MangaReaderMode.LTR || mode == MangaReaderMode.RTL)
                    swipe(f.x(.8f), f.y(), f.x(.2f), f.y())
                else swipe(f.x(), f.y(.8f), f.x(), f.y(.25f))
                SystemClock.sleep(600)
                assertEquals("$mode scroll changed menu", visible, controlsVisible())
                if (probe != null) assertEquals("$mode scroll became a tap", beforeScroll, probeInt("tapCount"))
                tap(menuX, f.y())
                waitFor("menu toggled in $mode") { controlsVisible() != visible }
                tap(menuX, f.y())
                waitFor("menu restored in $mode") { controlsVisible() == visible }
                if (!controlsVisible()) {
                    tap(menuX, f.y())
                    waitFor("chapter controls in $mode") { controlsVisible() }
                }
                fun goToChapter(description: String, chapter: MangaChapter) {
                    waitFor("chapter button in $mode", details = {
                        "description='$description', target=${chapter.id}, " +
                            "chapter=${f.vm.state.value.chapter?.id}, " +
                            "chapters=${f.vm.state.value.manga?.chapters?.map { it.id }}, " +
                            "adjacent=${f.vm.adjacentChapter(if (description == uiText(R.string.manga_next_chapter)) 1 else -1)?.id}, " +
                            "controls=${controlsVisible()}, accessibility=${accessibilitySummary()}"
                    }) { node(description = description) != null }
                    val bounds = Rect()
                    node(description = description)!!.getBoundsInScreen(bounds)
                    tap(bounds.exactCenterX(), bounds.exactCenterY())
                    waitFor("chapter ${chapter.id} in $mode") { f.vm.state.value.session?.chapter?.id == chapter.id }
                    assertEquals("chapter changed reader mode", mode, f.vm.state.value.mode)
                    waitFor("controls after chapter change in $mode") { controlsVisible() }
                }
                goToChapter(uiText(R.string.manga_next_chapter), f.next)
                goToChapter(uiText(R.string.manga_previous_chapter), f.chapter)
            }
            instrumentation.runOnMainSync { f.vm.setMode(MangaReaderMode.WEBTOON) }
            waitFor("Webtoon mode") { f.vm.state.value.mode == MangaReaderMode.WEBTOON }
            val continuousSession = f.vm.state.value.session
            if (controlsVisible()) {
                tap(f.x(), f.y())
                waitFor("hidden Webtoon controls") { !controlsVisible() }
            }
            repeat(10) {
                if (f.vm.state.value.chapter?.id != f.next.id) swipe(f.x(), f.y(.82f), f.x(), f.y(.18f))
            }
            waitFor("continuous next chapter") { f.vm.state.value.chapter?.id == f.next.id }
            assertSame("Webtoon chapter boundary replaced the reader session", continuousSession, f.vm.state.value.session)
            instrumentation.runOnMainSync { f.vm.openChapter(f.chapter) }
            waitFor("reset Webtoon test chapter") {
                f.vm.state.value.session != null && f.vm.state.value.session !== continuousSession &&
                    f.vm.state.value.chapter?.id == f.chapter.id
            }
            // openChapter publishes its state before Compose has replaced the chapter's reader subtree.
            SystemClock.sleep(500)
            if (!controlsVisible()) {
                tap(f.x(), f.y())
                waitFor("reader controls after Webtoon", details = {
                    "mode=${f.vm.state.value.mode}, chapter=${f.vm.state.value.chapter?.id}, " +
                        "controls=${controlsVisible()}, accessibility=${accessibilitySummary()}"
                }) { controlsVisible() }
            }
            if (!controlsVisible()) { tap(f.x(), f.y()); waitFor("menu") { controlsVisible() } }
            val settings = node(description = uiText(R.string.manga_reader_settings))!!
            val bounds = Rect()
            settings.getBoundsInScreen(bounds)
            tap(bounds.exactCenterX(), bounds.exactCenterY())
            waitFor("reader settings page") { node(text = uiText(R.string.kt_page_gap), substring = true) != null }
            check(node(text = uiText(R.string.manga_reader_appearance)) != null)
            check(node(description = uiText(R.string.reading_stats_chapters_list)) == null)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitFor("return from reader settings") { controlsVisible() }
            val desc = uiText(R.string.reading_stats_chapters_list)
            node(description = desc)!!.getBoundsInScreen(bounds)
            tap(bounds.exactCenterX(), bounds.exactCenterY())
            waitFor("chapter sheet") { node(text = f.next.title!!) != null }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitFor("return from chapter sheet") { controlsVisible() }
            val next = node(description = uiText(R.string.manga_next_chapter))!!
            next.getBoundsInScreen(bounds)
            tap(bounds.exactCenterX(), bounds.exactCenterY())
            waitFor("next chapter") { f.vm.state.value.session?.chapter?.id == f.next.id }
            instrumentation.runOnMainSync { f.theme.setMode(THEME_LIGHT) }
            SystemClock.sleep(400)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitFor("return to details") { f.vm.state.value.stage == MangaStage.DETAILS }
            waitFor("system status bar restored") {
                var restored = false
                instrumentation.runOnMainSync {
                    val window = f.activity.window
                    val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    val insets = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
                    restored = controller.isAppearanceLightStatusBars &&
                        insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars()) == true
                }
                restored
            }
        }
    }
}
