// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.reader.autoscrollRefreshRate
import dev.fuyu.app.reader.erase.*
import dev.fuyu.app.reader.pace.*
import dev.fuyu.app.ui.settingsSearchMatches
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.File

class ReaderStageFourTest {
    @Test fun progressUsesSequenceAndHandlesMissingData() {
        assertEquals((27 to 27) to 0, readerProgress(26, 27, 0, 10))
        assertEquals((1 to 3) to 100, readerProgress(0, 3, 9, 10))
        assertEquals(null to null, readerProgress(-1, 0, 0, 0))
        assertEquals((2 to 3) to 100, readerProgress(1, 3, 1, 2, atEnd = true))
    }

    @Test fun orientationMigratesAndAnimationChecksContentAndSize() {
        assertEquals(ReaderOrientation.LOCK_CURRENT, readerOrientation("", true))
        assertEquals(ReaderOrientation.SYSTEM, readerOrientation(null, false))
        assertEquals(ReaderOrientation.LANDSCAPE, readerOrientation("LANDSCAPE", true))
        assertTrue(possibleAnimatedImage("GIF89a".toByteArray()))
        val webp = ByteArray(21)
        "RIFF".toByteArray().copyInto(webp, 0)
        "WEBPVP8X".toByteArray().copyInto(webp, 8)
        webp[20] = 2
        assertTrue(possibleAnimatedImage(webp))
        webp[20] = 0
        assertFalse(possibleAnimatedImage(webp))
        assertFalse(possibleAnimatedImage("not an image".toByteArray()))
        assertEquals(4, animationSample(4000, 8000, 4_000_000))
    }

    @Test fun masksMapOriginalPositionsAndNeverModifyFiles() {
        val mask = pageMask(100, 100000, listOf(SourceRegion(0, 100, 100, 200),
            SourceRegion(0, 180, 100, 250), SourceRegion(15, 700, 35, 800)))!!
        assertEquals(99850, mask.visibleHeight)
        assertEquals(100, mask.toVisible(125))
        assertEquals(250, mask.toSource(100))
        val coordinates = ReaderPageCoordinates(mask, 20, 99990)
        val fraction = coordinates.sourceFraction(.7f)
        assertEquals(.7f, coordinates.displayFraction(fraction), .0001f)
        val file = File.createTempFile("original", ".img")
        try {
            file.writeBytes(byteArrayOf(1, 2, 3))
            val digest = sha256File(file)
            maskedTiles(mask, SourceRegion(0, 0, 100, 100000))
            assertEquals(digest, sha256File(file))
        } finally { file.delete() }
    }

    @Test fun gestureRequiresReversalsAndRejectsSecondFinger() {
        val detector = EraseGestureDetector(20f)
        detector.onDown(0f, 0f, 0)
        detector.onMove(30f, 0f, 100)
        detector.onMove(0f, 0f, 200)
        assertEquals(EraseGestureDetector.Phase.RECOGNIZED, detector.onMove(30f, 0f, 300))
        detector.onDown(0f, 0f, 0)
        detector.onExtraPointer()
        assertEquals(EraseGestureDetector.Phase.REJECTED, detector.onMove(50f, 0f, 100))
    }

    @Test fun fingerprintsDistinguishContentAndBlankSelections() {
        fun page(seed: Int): PageLuma {
            val width = 128
            val bytes = ByteArray(width * 160) { i ->
                val x = i % width; val y = i / width
                if (y in 40..89) (((x * (seed + 11) + y * (seed + 7)) xor (x * y * seed)) and 255).toByte()
                else 255.toByte()
            }
            return PageLuma(width, 160, width, 160, bytes)
        }
        val original = page(3)
        val region = SourceRegion(0, 40, 128, 90)
        val a = EraseProposer.describe(original, region)!!
        val b = EraseProposer.describe(page(3), region)!!
        assertEquals(0, a.fingerprint!!.distanceTo(b.fingerprint!!))
        assertTrue(a.isRecognisable)
        val rule = HiddenImageRule(1, a.fingerprint, a.aspect, a.xStart, a.xEnd, a.signature,
            padTop = a.padTop, padBottom = a.padBottom, removesRows = a.removesRows, colour = a.colour)
        assertTrue(1L in HiddenImageMatcher.resolve(original, listOf(rule)).ruleIds)
        assertTrue(HiddenImageMatcher.resolve(page(13), listOf(rule)).ruleIds.isEmpty())
        val blank = EraseProposer.describe(original, SourceRegion(0, 0, 128, 25))!!
        assertFalse(blank.isRecognisable)
        assertEquals(PageResolution.Visible, HiddenImageMatcher.resolve(original, emptyList()))
    }

    @Test fun paceAndRefreshRespectLimitsAndPausedClock() {
        assertEquals(0f, autoscrollRefreshRate(0f, 120f), 0f)
        assertEquals(30f, autoscrollRefreshRate(30f, 120f), 0f)
        assertEquals(1000L, AutoscrollPace.pagedDelayMs(.1))
        assertEquals(60000L, AutoscrollPace.pagedDelayMs(100.0))
        assertEquals(emptyList<WebtoonWindow>(), PaceCodec.decodeWebtoon("invalid"))
        val estimator = PaceEstimator()
        estimator.setClockRunning(false, 0)
        estimator.onScroll(1000, 5.0, 1.0)
        estimator.onPageShown(1000, 1, 0)
        estimator.onPageShown(5000, 1, 1)
        assertTrue(estimator.webtoonData.isEmpty())
        assertTrue(estimator.pagedData.isEmpty())
    }

    @Test fun queueIdentityAndBranchSelectionAreStable() {
        fun identity(pages: List<Pair<Long, String>>, format: DownloadFormat = DownloadFormat.CBZ) =
            downloadIdentity("source", 1, 2, "/chapter", format, "session", pages)
        val pages = listOf(1L to "a", 2L to "b")
        assertEquals(identity(pages), identity(pages))
        assertNotEquals(identity(pages), identity(pages.reversed()))
        assertNotEquals(identity(pages), identity(pages, DownloadFormat.FOLDER))
        assertFalse(resumeAfterQueuePause("paused"))
        assertTrue(resumeAfterQueuePause("queued"))
        val source = object : MangaSource { override val name = "test" }
        val chapters = listOf("A" to "main", "B" to "main", "A" to "side").mapIndexed { i, (t, b) ->
            MangaChapter(i.toLong(), null, 1f, 0, "/$i", t, 0, b, source)
        }
        assertEquals(listOf(0L), selectedTranslationBranch(chapters, "main", "A", true).map { it.id })
        assertEquals(2, chapterGridSpan(300, 1f))
        assertTrue(chapterGridSpan(600, 1f) > chapterGridSpan(600, 2f))
    }

    @Test fun settingsSearchNormalizesRussianAndEnglish() {
        assertTrue(settingsSearchMatches("кэш", "Очистка кэш", "Хранилище", "cache"))
        assertTrue(settingsSearchMatches("cache storage", "Clear cache", "Storage", ""))
        assertTrue(settingsSearchMatches("темная", "Тёмная тема", "Оформление", ""))
        assertFalse(settingsSearchMatches("пароль", "Яркость", "Читалка", "brightness"))
    }
}
