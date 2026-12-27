// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.manga.MangaRepository
import dev.fuyu.app.manga.MangaState
import dev.fuyu.app.manga.MangaStage
import dev.fuyu.app.manga.MangaViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.File

/** The same controlled checking frame is rendered against v0.3.2 and the candidate. */
@RunWith(AndroidJUnit4::class)
class DetailsBaselineUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun checkingFrame() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val legacy = InstrumentationRegistry.getArguments().getString("expected") == "legacy"
        val context = compose.activity.applicationContext
        UiLanguage.init(context)
        val source = object : MangaSource { override val name = "fixture" }
        val manga = Manga(1, "Baseline fixture", emptySet(), "/fixture", "https://example.org/fixture",
            -1f, null, null, emptySet(), null, emptySet(), null, "Local description",
            listOf(MangaChapter(11, "First chapter", 1f, 0, "/1", null, 0, null, source)), source)
        val vm = MangaViewModel(MangaRepository(context))
        var checking by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                FuyuMangaDetails(MangaState(stage = MangaStage.DETAILS, manga = manga, checkingDetails = checking),
                    vm, {}, {}, remember { LazyListState() })
            }
        }
        compose.onAllNodesWithText("Baseline fixture").onFirst().assertExists()
        compose.runOnIdle { checking = true }
        compose.waitForIdle()
        if (legacy) compose.onAllNodesWithText("Baseline fixture").assertCountEquals(0)
        else compose.onAllNodesWithText("Baseline fixture").onFirst().assertExists()
        val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        val dir = File(requireNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "ui-evidence")
        dir.mkdirs()
        File(dir, if (legacy) "legacy-checking.png" else "fixed-checking.png").outputStream()
            .use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
