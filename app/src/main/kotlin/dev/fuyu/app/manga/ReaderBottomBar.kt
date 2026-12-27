// SPDX-License-Identifier: GPL-3.0-only
// Based on Sakura ReaderScreen's bottom bar at 708ecdff.
package dev.fuyu.app.manga

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.uiText

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderBottomBar(
    previousEnabled: Boolean, nextEnabled: Boolean, chaptersEnabled: Boolean, siteEnabled: Boolean,
    page: Float, lastPage: Int, onPrevious: () -> Unit, onNext: () -> Unit, onChapters: () -> Unit,
    onSite: () -> Unit, onPageChange: (Float) -> Unit, onPageChangeFinished: () -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                // Keep the controls fixed while Android animates its navigation bar.
                .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious, enabled = previousEnabled, modifier = Modifier.testTag("reader-previous")) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiText(R.string.manga_previous_chapter))
            }
            Slider(value = page.coerceIn(0f, lastPage.coerceAtLeast(1).toFloat()), onValueChange = onPageChange,
                onValueChangeFinished = onPageChangeFinished, valueRange = 0f..lastPage.coerceAtLeast(1).toFloat(),
                enabled = lastPage > 0, modifier = Modifier.weight(1f).testTag("reader-slider"))
            IconButton(onClick = onNext, enabled = nextEnabled, modifier = Modifier.testTag("reader-next")) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiText(R.string.manga_next_chapter))
            }
            IconButton(onClick = onChapters, enabled = chaptersEnabled, modifier = Modifier.testTag("reader-chapters")) {
                Icon(Icons.AutoMirrored.Filled.List, uiText(R.string.reading_stats_chapters_list))
            }
            if (siteEnabled) IconButton(onClick = onSite, modifier = Modifier.testTag("reader-site")) {
                Icon(Icons.Default.Public, uiText(R.string.manga_open_site))
            }
        }
    }
}
