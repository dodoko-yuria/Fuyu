// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.MangaChapter

@RunWith(AndroidJUnit4::class)
class LegacyUpgradeTest {
    @Test fun verifyLegacy() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("upgradeCheck") == "true")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = MangaRepository(ctx, networkEnabled = false)
        val entry = repo.shelf.entries.value.single { it.id == 987654321L }
        assertTrue(entry.favorite)
        assertEquals(setOf(123L), entry.completedChapters)
        assertEquals(MangaPosition(123L, 0), repo.positions.get("MANGADEX", entry.id))
        assertEquals(MangaReaderMode.RTL, repo.positions.mode)
        assertTrue(repo.readerPreferences.get().volume)
        assertEquals(90f, repo.readerPreferences.get().autoSpeed, .01f)
        assertEquals(123L, repo.bookmarks.entries.value.single().chapterId)
        assertTrue("MANGADEX" in repo.sourceSelection.enabled.value)
        val source = repo.sources.first { it.name == "MANGADEX" }
        val chapter = MangaChapter(123L, "Chapter", 1f, 0, "/upgrade/chapter", null, 0, null, source)
        val item = repo.downloads.entries.value.single()
        assertEquals(DownloadFormat.FOLDER, item.format)
        runBlocking {
            val pages = requireNotNull(repo.downloads.pages(chapter))
            assertEquals(1, pages.size)
            assertTrue(repo.pageCache.load(chapter, pages.single(), DownloadSlots()).file.isFile)
            assertEquals(1, repo.downloads.verifyIndex().available)
        }
    }
}
