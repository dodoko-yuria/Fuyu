// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.jsoup.HttpStatusException
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class KotatsuPortTest {
    @Test fun canonicalDomains() {
        assertEquals("example.org", normalizeSourceDomain(" HTTPS://Example.ORG/manga/ "))
        assertEquals("xn--e1afmkfd.xn--p1ai", normalizeSourceDomain("пример.рф"))
        for (invalid in listOf("", "http://example.org", "https://user:pass@example.org",
            "https://example.org:8080", "https://example.org/?token=a", "example.org#fragment",
            "localhost", "a..org", "ex ample.org", "file:///example.org")) {
            assertNull(invalid, normalizeSourceDomain(invalid))
        }
    }

    @Test fun mirrorFailuresAndHealth() {
        assertTrue(canTryMirror(UnknownHostException()))
        assertTrue(canTryMirror(Exception(SocketTimeoutException())))
        assertTrue(canTryMirror(HttpStatusException("temporary", 503, "https://example.org")))
        for (code in listOf(401, 403, 407, 429)) {
            val error = HttpStatusException("request", code, "https://example.org")
            assertFalse(canTryMirror(error))
            if (code in listOf(401, 403)) assertEquals(SourceHealth.LOGIN, sourceFailure(error, true))
        }
        assertEquals(SourceHealth.OFFLINE, sourceFailure(UnknownHostException(), false))
        assertEquals(SourceHealth.TEMPORARY_ERROR, sourceFailure(UnknownHostException(), true))
        assertEquals(.5, localSourceScore(null), .00001)
        assertTrue(localSourceScore(SourceObservation(SourceHealth.AVAILABLE, 8, 1, System.currentTimeMillis())) > .5)
    }

    @Test fun continuousZoomAndProgress() {
        assertEquals(50, zoomAnchorOffset(100, 2f, 0, 50f, 0f))
        assertEquals(125, zoomAnchorOffset(100, 2f, -50, 25f, 0f))
        assertEquals(45, zoomAnchorOffset(100, 2f, 0, 50f, 5f))
        assertEquals(0, zoomAnchorOffset(0, 2f, 0, 50f, 0f))
        assertEquals((1 to 16) to 0, readerProgress(0, 16, 0, 5))
        assertEquals((16 to 16) to 100, readerProgress(15, 16, 4, 5))
        assertEquals((1 to 1) to 100, readerProgress(0, 1, 0, 1))
        assertEquals((2 to 4) to 37, readerProgress(1, 4, 1, 4, .5f))
        assertEquals(null to null, readerProgress(-1, 0, 0, 0))
        assertEquals(MangaReaderMode.WEBTOON, detectReaderMode(100, listOf(200, 300, 120)))
        assertNull(detectReaderMode(100, listOf(130, 140)))
        assertNull(detectReaderMode(0, listOf(300)))
    }

    @Test fun readingPaceExcludesPausesAndBacktracking() {
        val pace = ReadingPace()
        pace.resume(0, 0); pace.changed(1, 2_000); pace.changed(2, 5_000)
        assertNull(pace.remaining(2, 10))
        pace.pause(); pace.changed(3, 900_000); pace.resume(2, 900_000)
        pace.changed(3, 904_000)
        assertEquals(18_000L, pace.remaining(3, 10))
        pace.changed(1, 910_000)
        assertEquals(24_000L, pace.remaining(1, 10))
    }

    @Test fun naturalOrderAndTrackerNumbers() {
        assertEquals(listOf("1.png", "2.png", "10.png", "100.png"),
            listOf("100.png", "10.png", "2.png", "1.png").sortedWith(::naturalPageOrder))
        assertTrue(naturalPageOrder("9999999999999999999.png", "10000000000000000000.png") < 0)
        assertEquals(12, trackerChapterNumber(12f))
        for (value in listOf(0f, -1f, 1.5f, Float.NaN, Float.POSITIVE_INFINITY)) assertNull(trackerChapterNumber(value))
    }

    @Test fun chapterSequenceDoesNotMixTranslationsOrBranches() {
        val source = object : MangaSource { override val name = "fixture" }
        val chapters = listOf("A" to "main", "B" to "main", "A" to "side", "A" to "main").mapIndexed { i, pair ->
            MangaChapter(i.toLong(), null, (i + 1).toFloat(), 0, "/$i", pair.first, 0, pair.second, source)
        }
        assertEquals(listOf(0L, 3L), chapterSequence(chapters, chapters.first()).map { it.id })
        assertEquals(chapters[3], chapterNeighbors(chapters, chapters[0]).next)
    }
}
