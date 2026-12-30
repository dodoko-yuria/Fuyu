// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaSource

class StageTwoTest {
    private val shelf = ShelfEntry("source", 1, "/one", "https://example.invalid/one", "Title", null, null,
        emptySet(), true, 10, completedChapters = linkedSetOf(1, 2, 3, 4))
    private fun download(id: Long, format: DownloadFormat = DownloadFormat.FOLDER, folder: String? = null) =
        MangaDownload(shelf, id, "/chapter/$id", "Chapter $id", 2, 100, id, folder, format)

    @Test fun legacyAndPageBookmarksSurviveMergeAndTransfer() {
        val legacy = MangaBookmark(shelf, 1, "Chapter")
        val first = legacy.copy(pageId = 101, pageIndex = 0, offset = .35f, createdAt = 30)
        val second = legacy.copy(pageId = 102, pageIndex = 1, offset = .75f, createdAt = 40)
        assertEquals(mangaKey(shelf.source, shelf.id, 1L), legacy.key)
        assertEquals(0, bookmarkPageIndex(legacy, listOf(101, 102)))
        assertNull(bookmarkPageIndex(legacy, emptyList()))
        assertEquals(0, bookmarkPageIndex(second, listOf(102, 101)))
        assertNull(bookmarkPageIndex(second, listOf(101, 103)))
        assertNotEquals(first.key, second.key)
        val destination = shelf.copy(source = "other", id = 2)
        val copies = listOf(first, second).map { transferBookmark(it, destination, 9, "Translation") }
        assertTrue(copies.all { it.pageId == null && it.chapterId == 9L })
        assertEquals(listOf(0, 1), copies.map { it.pageIndex })
        assertEquals(listOf(.35f, .75f), copies.map { it.offset })
        assertEquals(5, mergeBookmarks(listOf(legacy, first, second), copies + first).size)
        assertEquals(1, bookmarkPageIndex(copies[1], listOf(201, 202)))
        assertNull(bookmarkPageIndex(copies[1], listOf(201)))
        val backup = bookmarkBackupEntry(shelf.copy(cover = "https://example.invalid/?token=secret", largeCover = "private"))
        assertNull(backup.cover); assertNull(backup.largeCover)
        assertEquals(shelf.key, backup.key)
    }

    @Test fun webtoonChapterBoundariesAndRelativeOffsets() {
        val source = object : MangaSource { override val name = "fixture" }
        fun chapter(id: Long) = MangaChapter(id, null, id.toFloat(), 0, "/$id", "main", 0, null, source)
        fun page(id: Long) = MangaPage(id, "/$id", null, source)
        val one = chapter(1); val two = chapter(2)
        val content = MangaReaderContent.create(listOf(
            ReaderChapterPages(one, listOf(page(11), page(12))),
            ReaderChapterPages(two, listOf(page(21), page(22)))))
        assertEquals(listOf(1L, 1L, 2L, 2L), content.pages.map { it.chapter.id })
        assertEquals(listOf(0, 1, 0, 1), content.pages.map { it.chapterIndex })
        val anchor = "chapter-2-page-21" to .62f
        assertEquals(.62f, pageOffsetFor(anchor, "chapter-2-page-21"))
        assertEquals(0f, pageOffsetFor(anchor, "chapter-1-page-12"))
        assertEquals(1f, pageOffsetFor("page" to 1.5f, "page"))
    }

    @Test fun selectionOrderingNamesAndPartialExportRetry() {
        val selection = ReaderPageSelection().toggle(4).toggle(1).toggle(3).toggle(1)
        assertEquals(listOf(3, 4), selection.ordered(5))
        assertEquals(listOf(0, 1, 2), selection.all(3).ordered(3))
        assertEquals(listOf(1, 4), remainingExports(listOf(4, 1, 2, 4), setOf(2)))
        assertEquals("Fuyu (2).png", uniquePageName("Fuyu", "png", setOf("Fuyu.png", "Fuyu (1).png")))
        assertEquals("A_B.jpg", uniquePageName("A/B", "jpg", emptySet()))
        requireExportTreeAccess(true, true)
        for ((read, write) in listOf(false to true, true to false, false to false)) {
            try { requireExportTreeAccess(read, write); fail("Revoked access must fail") }
            catch (_: SecurityException) { }
        }
    }

    @Test fun inversionPreservesAlphaAndVolumeDirection() {
        val identity = readerColorMatrix(ReaderDisplay())
        val inverse = readerColorMatrix(ReaderDisplay(inverted = true))
        assertEquals(1f, identity[0], .0001f)
        assertEquals(-1f, inverse[0], .0001f)
        assertEquals(255f, inverse[4], .0001f)
        assertEquals(listOf(0f, 0f, 0f, 1f, 0f), inverse.drop(15))
        val adjusted = readerColorMatrix(ReaderDisplay(brightness = .2f, contrast = .8f, saturation = .4f))
        val adjustedInverse = readerColorMatrix(ReaderDisplay(brightness = .2f, contrast = .8f, saturation = .4f, inverted = true))
        for (row in 0..2) {
            for (col in 0..3) assertEquals(-adjusted[row * 5 + col], adjustedInverse[row * 5 + col], .0001f)
            assertEquals(255f - adjusted[row * 5 + 4], adjustedInverse[row * 5 + 4], .0001f)
        }
        assertEquals(1, volumeNavigationStep(1, false))
        assertEquals(-1, volumeNavigationStep(1, true))
        assertEquals(1, volumeNavigationStep(-1, true))
    }

    @Test fun cleanupUsesExplicitReadStatusAndProtectsLastNAndBookmarks() {
        val items = listOf(download(1), download(2, DownloadFormat.CBZ), download(3), download(4), download(5))
        val facts = CleanupFacts(items, listOf(shelf), setOf(shelf.key to 2L), emptySet(), items.map { it.key }.toSet())
        assertEquals(listOf(1L, 3L), cleanupCandidates(facts, automatic = true, keep = 1).map { it.chapterId })
        assertEquals(listOf(1L, 2L, 3L, 4L), cleanupCandidates(facts).map { it.chapterId })
        assertTrue(cleanupCandidates(facts, titleKey = "missing").isEmpty())
        val protected = facts.copy(protectedKeys = setOf(items[0].key), verified = facts.verified - items[2].key)
        assertEquals(listOf(2L, 4L), cleanupCandidates(protected).map { it.chapterId })
        val local = shelf.copy(source = LocalMangaSource.name)
        val imported = download(1).copy(entry = local)
        assertTrue(cleanupCandidates(CleanupFacts(listOf(imported), listOf(local), emptySet(), emptySet(), setOf(imported.key))).isEmpty())
    }

    @Test fun sharedArchivesAndUnknownSizesAreNeverDoubleCounted() {
        val first = download(1, DownloadFormat.CBZ, "content://shared")
        val second = download(2, DownloadFormat.CBZ, "content://shared")
        val facts = CleanupFacts(listOf(first, second), listOf(shelf), emptySet(), emptySet(), setOf(first.key, second.key))
        assertTrue(cleanupCandidates(facts).isEmpty())
        assertEquals(100L, knownDownloadBytes(listOf(first, second)))
        assertNull(knownDownloadBytes(listOf(download(1).copy(bytes = -1))))
        assertEquals(200L, knownDownloadBytes(listOf(download(1), download(2, DownloadFormat.CBZ))))
    }

    @Test fun interruptedDeletionCanResumeOnlyWithItsOriginalManifest() {
        val expected = setOf("manifest.json", "001.jpg", "002.jpg")
        val remaining = setOf("manifest.json", "002.jpg")
        assertNull(ownedFileSet(expected, remaining, false))
        assertEquals(remaining, ownedFileSet(expected, remaining, true))
        assertNull(ownedFileSet(expected, remaining + "foreign.txt", true))
        assertNull(ownedFileSet(expected, setOf("002.jpg"), true))
        assertEquals("manifest.json", deletionOrder(expected).last())
        val items = listOf(download(1), download(2), download(3))
        val facts = CleanupFacts(items, listOf(shelf), emptySet(), emptySet(), items.map { it.key }.toSet())
        val afterSuccess = facts.copy(downloads = items.drop(1))
        assertEquals(listOf(2L, 3L), cleanupCandidates(afterSuccess, automatic = true).map { it.chapterId })
    }

    @Test fun profilesPreserveUnknownAndEmptySelectionsAndDeletingKeepsCurrent() {
        val original = SourceProfile("original", "Original", setOf("en"), setOf("known", "temporarily_missing"))
        val empty = SourceProfile("empty", "Empty", emptySet(), emptySet())
        val state = SourceProfileSelection(original.languages, original.sources, listOf(original, empty), original.id)
        assertEquals(setOf("known", "temporarily_missing"), state.apply("original").sources)
        val applied = state.apply("empty")
        assertTrue(applied.sources.isEmpty()); assertTrue(applied.languages.isEmpty())
        val deleted = applied.delete("empty")
        assertNull(deleted.active); assertEquals(applied.sources, deleted.sources)
        val edited = state.save(original.copy(name = "Renamed", sources = setOf("temporarily_missing")))
        assertEquals(setOf("temporarily_missing"), edited.sources)
        assertEquals("Renamed", edited.profiles.first { it.id == "original" }.name)
        assertEquals(state, state.apply("unknown"))
    }
}
