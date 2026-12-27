// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.manga.*
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.File

/**
 * Runs the production library, history, catalog, search and details composables with
 * local fixture data. The gates let the test inspect the screen before I/O completes.
 */
@RunWith(AndroidJUnit4::class)
class DetailsNavigationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var route by mutableStateOf("library")
    @Volatile private var snapshotGate: CompletableDeferred<Unit>? = null
    @Volatile private var fetchGate: CompletableDeferred<Unit>? = null
    private var fetches = 0

    private fun fixture(source: ParserMangaSource): Manga {
        val context = compose.activity.applicationContext
        val cover = File(context.cacheDir, "ui-fixture-cover.png")
        val bitmap = Bitmap.createBitmap(220, 330, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(38, 53, 89))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(135, 174, 241)
        canvas.drawCircle(110f, 130f, 65f, paint)
        paint.color = Color.rgb(65, 92, 151)
        canvas.drawRect(20f, 220f, 200f, 280f, paint)
        cover.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return Manga(
            id = 987654321L, title = "Fuyu UI fixture 033", altTitles = emptySet(),
            url = "/fixture", publicUrl = "https://example.org/fixture", rating = -1f,
            contentRating = null, coverUrl = cover.toURI().toString(), largeCoverUrl = null,
            tags = emptySet(), state = null, authors = setOf("Fixture author"),
            description = "A local test title with three chapters.",
            chapters = (1..3).map { MangaChapter(10L + it, "Chapter $it", it.toFloat(), 0,
                "/chapter/$it", null, 0, null, source) }, source = source,
        )
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Compose semantics can be ready before SurfaceFlinger presents the frame.
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
        Thread.sleep(200)
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        val dir = File(requireNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "ui-evidence")
        dir.mkdirs()
        File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun repeatedNavigationAndIntermediateStates() {
        val context = compose.activity.applicationContext
        UiLanguage.init(context)
        val repo = MangaRepository(context)
        val source = repo.sources.first()
        val manga = fixture(source)
        if (!repo.shelf.isFavorite(manga)) repo.shelf.toggleFavorite(manga)
        repo.shelf.markRead(manga, 11, true)
        val theme = AppThemePrefs(context)
        theme.setSchedule(false)
        theme.setMaterialYou(false)
        theme.setMode(THEME_AMOLED)
        val loader = MangaDetailsLoader(
            session = { "fixture-session" },
            snapshot = { snapshotGate?.await(); DetailsSnapshot(manga, System.currentTimeMillis()) },
            fetch = { _, force -> check(force); fetches++; fetchGate?.await(); manga },
            online = { true },
        )
        val vm = MangaViewModel(repo, loader)
        val cache = DiscoveryCache()
        val root: @Composable (content: @Composable () -> Unit) -> Unit = { it() }
        compose.setContent {
            FuyuTheme(theme) {
                val state by vm.state.collectAsState()
                when {
                    state.stage == MangaStage.DETAILS -> MangaScreen({}, {}, vm)
                    state.stage == MangaStage.CATALOG -> FuyuCatalog(
                        state.copy(source = source, catalog = listOf(manga), loading = false, hasMore = false),
                        vm, { vm.back() }, {})
                    route == "library" -> FuyuLibrary(vm, root, {}, {})
                    route == "history" -> FuyuHistory(vm, root, {}, {})
                    route == "catalog" -> FuyuCatalog(
                        MangaState(stage = MangaStage.CATALOG, source = source, catalog = listOf(manga)),
                        vm, { route = "library" }, {})
                    else -> FuyuGlobalSearch(vm, cache, onBack = { route = "library" })
                }
            }
        }
        compose.waitForIdle()
        // The previous screen remains visible while the cache lookup is suspended.
        val gate = CompletableDeferred<Unit>()
        compose.runOnIdle { snapshotGate = gate }
        compose.onAllNodesWithText(manga.title).onFirst().performClick()
        compose.onNodeWithTag("details-header").assertDoesNotExist()
        compose.onAllNodesWithText(manga.title).onFirst().assertExists()
        screenshot("pending-library.png")
        compose.runOnIdle { snapshotGate = null; gate.complete(Unit) }
        compose.onNodeWithTag("details-header").assertIsDisplayed()
        compose.onNodeWithTag("chapter-11").assertIsDisplayed()
        screenshot("details-amoled.png")

        val refresh = CompletableDeferred<Unit>()
        compose.runOnIdle { fetchGate = refresh; vm.refreshDetails() }
        compose.onNodeWithTag("details-header").assertIsDisplayed()
        compose.onNodeWithTag("chapter-11").assertIsDisplayed()
        compose.runOnIdle { check(fetches == 1); fetchGate = null; refresh.complete(Unit) }
        compose.onNodeWithTag("details-back").performClick()

        for (destination in listOf("library", "catalog", "history", "search")) {
            compose.runOnIdle { route = destination }
            val repeats = if (destination == "library" || destination == "catalog") 10 else 2
            repeat(repeats) {
                if (destination == "search") {
                    compose.onNode(hasSetTextAction()).performTextReplacement("Fuyu UI fixture")
                }
                compose.onAllNodesWithText(manga.title).onFirst().performClick()
                compose.onNodeWithTag("details-header").assertIsDisplayed()
                compose.onNodeWithTag("chapter-11").assertIsDisplayed()
                compose.onNodeWithTag("details-back").performClick()
                compose.waitForIdle()
            }
            if (destination == "catalog") compose.runOnIdle { vm.back() }
        }
        compose.runOnIdle { route = "library"; theme.setMode(THEME_LIGHT) }
        compose.onAllNodesWithText(manga.title).onFirst().performClick()
        compose.onNodeWithTag("details-header").assertIsDisplayed()
        screenshot("details-light.png")
        compose.onNodeWithTag("details-back").performClick()
        // Back while a cache lookup is suspended must not open the title later.
        val cancelled = CompletableDeferred<Unit>()
        compose.runOnIdle { snapshotGate = cancelled }
        compose.onAllNodesWithText(manga.title).onFirst().performClick()
        compose.runOnIdle { check(vm.state.value.pendingDetails); vm.cancelDetailsCheck(); snapshotGate = null; cancelled.complete(Unit) }
        compose.onNodeWithTag("details-header").assertDoesNotExist()
        compose.runOnIdle { theme.setMode(THEME_AMOLED) }
    }

    @Test fun libraryAndHistoryActionOrder() {
        val context = compose.activity.applicationContext
        UiLanguage.init(context)
        val repo = MangaRepository(context)
        val source = repo.sources.first()
        val manga = fixture(source)
        if (!repo.shelf.isFavorite(manga)) repo.shelf.toggleFavorite(manga)
        repo.shelf.markRead(manga, 11, true)
        val vm = MangaViewModel(repo)
        val root: @Composable (content: @Composable () -> Unit) -> Unit = { it() }
        compose.setContent {
            MaterialThemeForTest {
                if (route == "library") FuyuLibrary(vm, root, {}, {})
                else FuyuHistory(vm, root, {}, {})
            }
        }
        fun ordered(tags: List<String>) {
            val tops = tags.map { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInWindow.top }
            assertTrue("Unexpected order: $tops", tops.zipWithNext().all { (a, b) -> a < b })
        }
        compose.onNodeWithTag("library-menu").performClick()
        ordered(listOf("library-action_search", "library-library_sort_filter", "library-library_view",
            "library-library_categories", "library-fuyu_bookmarks"))
        compose.onNodeWithTag("library-menu").performClick()
        compose.runOnIdle { route = "history" }
        compose.onAllNodesWithText(manga.title).onFirst().performTouchInput { longClick() }
        compose.onNodeWithTag("history-menu").performClick()
        ordered(listOf("history-library_download_title", "history-category_assign", "history-edit_manga",
            "history-migration_title", "history-ui_210", "history-ui_211"))
    }
}

@Composable
private fun MaterialThemeForTest(content: @Composable () -> Unit) {
    androidx.compose.material3.MaterialTheme(content = content)
}
