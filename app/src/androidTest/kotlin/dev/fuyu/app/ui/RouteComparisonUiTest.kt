// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import dev.fuyu.app.manga.ShelfEntry
import dev.fuyu.app.uiText
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses only APIs shared with the v0.3.4 baseline for paired screenshots. */
@RunWith(AndroidJUnit4::class)
class RouteComparisonUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun capture(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(900)
        instrumentation.uiAutomation.waitForIdle(500, 5000)
        val label = InstrumentationRegistry.getArguments().getString("comparison") ?: "after"
        val dir = File(context.getExternalFilesDir(null), "route-comparison/$label").apply { mkdirs() }
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(dir, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }

    @Test fun compareRoutes() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("routeComparison") == "true")
        context.getSharedPreferences("fuyu_ui_language", Context.MODE_PRIVATE).edit().putString("language", "ru").commit()
        context.getSharedPreferences("fuyu_onboarding", Context.MODE_PRIVATE).edit().putBoolean("finished", true).commit()
        context.getSharedPreferences("fuyu_search", Context.MODE_PRIVATE).edit().putStringSet("sources", emptySet()).commit()
        UiLanguage.init(context)
        val repository = MangaRepository(context)
        val entries = (0..2).map { index ->
            val file = File(context.cacheDir, "comparison-cover-$index.png")
            val bitmap = Bitmap.createBitmap(220, 330, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(listOf(Color.rgb(38, 53, 89), Color.rgb(75, 43, 82), Color.rgb(29, 82, 72))[index])
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 178, 215) }
            canvas.drawCircle(110f, 130f, 65f, paint)
            canvas.drawRect(25f, 230f, 195f, 265f, paint)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            ShelfEntry(repository.sources[index].name, 9182737000L + index, "/fixture", "https://example.invalid/fixture",
                "Shared title ${index + 1}", file.toURI().toString(), null, emptySet(), true,
                1700000000000L + index, 1700000000000L + index, 4)
        }
        repository.shelf.restoreFavorites(entries)
        repository.shelf.restoreHistory(entries)
        val theme = AppThemePrefs(context).apply { setSchedule(false); setMaterialYou(false); setMode(THEME_LIGHT) }
        val vm = MangaViewModel(repository)
        var welcome by mutableStateOf(true)
        compose.setContent { FuyuTheme(theme) {
            if (welcome) FuyuOnboarding(theme, vm) { welcome = false } else FuyuHome(theme, vm = vm)
        } }
        capture("welcome")
        compose.runOnIdle { welcome = false }
        fun tab(id: Int) {
            compose.onAllNodesWithText(uiText(id)).onLast().performClick()
            compose.waitForIdle()
        }
        compose.waitUntil(15000) { compose.onAllNodesWithText("Shared title 1").fetchSemanticsNodes().isNotEmpty() }
        capture("history")
        compose.onNodeWithContentDescription(uiText(R.string.ui_174)).performClick()
        compose.onNodeWithText(uiText(R.string.fuyu_global_search)).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Shared title")
        compose.onNodeWithContentDescription(uiText(R.string.action_search)).performClick()
        SystemClock.sleep(500)
        capture("local-search")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        tab(R.string.ui_205); capture("library")
        tab(R.string.home_sources); capture("sources")
        tab(R.string.feed_title); capture("feed")
        tab(R.string.home_settings)
        fun settingsPage(id: Int, name: String) {
            compose.onNodeWithText(uiText(id)).performScrollTo().performClick()
            capture(name)
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        settingsPage(R.string.settings_appearance, "appearance")
        settingsPage(R.string.library_categories, "categories")
        settingsPage(R.string.reader_defaults, "reader-settings")
        val stats = context.resources.getIdentifier("port_stats", "string", context.packageName)
        settingsPage(if (stats == 0) R.string.fuyu_statistics else stats, "statistics")
        settingsPage(R.string.fuyu_backup, "backup")
    }
}
