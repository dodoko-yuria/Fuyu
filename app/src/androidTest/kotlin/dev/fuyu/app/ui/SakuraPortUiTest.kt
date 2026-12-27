package dev.fuyu.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.manga.MangaRepository
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.ReaderBottomBar
import dev.fuyu.app.uiText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SakuraPortUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun settingsOpensStatisticsAndReturns() {
        val context = compose.activity.applicationContext
        UiLanguage.init(context)
        val vm = MangaViewModel(MangaRepository(context))
        val theme = AppThemePrefs(context)
        compose.setContent { MaterialTheme { FuyuSettings(theme, vm) { content -> content() } } }
        compose.onNodeWithText(uiText(R.string.fuyu_statistics)).performScrollTo().performClick()
        compose.onNodeWithTag("reading-stats-calendar").assertExists()
        compose.onNodeWithText(uiText(R.string.reading_stats_today)).performScrollTo().assertExists()
        compose.onNodeWithContentDescription(uiText(R.string.ui_092)).performClick()
        compose.onNodeWithText(uiText(R.string.fuyu_statistics)).assertExists()
    }

    @Test fun readerActionsRemainAvailableAtChapterBoundaries() {
        UiLanguage.init(compose.activity.applicationContext)
        var next = 0
        var chapters = 0
        compose.setContent {
            MaterialTheme {
                ReaderBottomBar(false, true, true, true, 0f, 4,
                    onPrevious = {}, onNext = { next++ }, onChapters = { chapters++ }, onSite = {},
                    onPageChange = {}, onPageChangeFinished = {})
            }
        }
        compose.onNodeWithTag("reader-previous").assertIsNotEnabled()
        compose.onNodeWithTag("reader-next").assertIsEnabled().performClick()
        compose.onNodeWithTag("reader-chapters").assertIsEnabled().performClick()
        compose.onNodeWithTag("reader-slider").assertIsEnabled()
        compose.onNodeWithTag("reader-site").assertIsEnabled()
        compose.runOnIdle { check(next == 1 && chapters == 1) }
    }
}
