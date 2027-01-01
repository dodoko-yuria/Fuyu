// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.manga.opds.OpdsFeedParser
import dev.fuyu.app.manga.opds.OpdsFormat
import dev.fuyu.app.manga.opds.OpdsParseResult
import dev.fuyu.app.manga.opds.formatOf
import dev.fuyu.app.manga.opds.opdsUrl
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaState as PublicationState
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReleaseFeaturesTest {
    @Test fun archiveLinksAndKinds() {
        assertTrue(safeArchivePath("OEBPS/images/page 1.jpg"))
        for (path in listOf("../x", "/x", "a/../x", "a//b", "a\\b")) assertFalse(safeArchivePath(path))
        assertEquals("OEBPS/images/a.jpg" to null, archiveLink("OEBPS/text/ch.xhtml", "../images/a.jpg"))
        assertEquals("OEBPS/text/ch.xhtml" to "part", archiveLink("OEBPS/text/ch.xhtml", "#part"))
        assertNull(archiveLink("a.xhtml", "https://example.org/a"))
        assertNull(archiveLink("a.xhtml", "../../outside"))
        assertTrue(acceptsLocalKind(LocalFilter.BOOKS, LocalKind.PDF))
        assertTrue(acceptsLocalKind(LocalFilter.BOOKS, LocalKind.EPUB))
        assertFalse(acceptsLocalKind(LocalFilter.BOOKS, LocalKind.COMICS))
        assertTrue(acceptsLocalKind(LocalFilter.COMICS, LocalKind.COMICS))
        assertTrue(acceptsLocalKind(LocalFilter.ALL, null))
    }

    @Test fun staleRequiresRegularReleasesAndSuccessfulCheck() {
        val day = 86_400_000L
        val now = 200 * day
        val dates = listOf(160, 153, 146, 139).map { it * day }
        fun track(state: PublicationState? = PublicationState.ONGOING, checked: Long = now, releases: List<Long> = dates) =
            StaleTrackPolicy.Track(1, state, 160 * day, 0, checked, releases)
        assertTrue(StaleTrackPolicy.isStale(track(), now))
        assertFalse(StaleTrackPolicy.isStale(track(checked = 170 * day), now))
        assertFalse(StaleTrackPolicy.isStale(track(releases = dates.take(3)), now))
        assertFalse(StaleTrackPolicy.isStale(track(state = PublicationState.FINISHED), now))
        assertFalse(StaleTrackPolicy.canNotify(now - 6 * day, now))
        assertTrue(StaleTrackPolicy.canNotify(now - 7 * day, now))
    }

    @Test fun scoresIgnoreUnprovenAndSelectPopular() {
        val scores = mapOf("A" to SourceScore(.9, .9, 10), "B" to SourceScore(.9, .95, 1),
            "C" to SourceScore(.8, .85, 8))
        assertEquals(setOf("A", "C"), popularSources(scores, "ru") { if (it == "C") "ru" else "en" })
        assertEquals(sourceComposite(null, .5, .4), sourceComposite(scores["B"], .5, .4), .00001)
        val proven = scores.getValue("A")
        assertEquals(sourceComposite(proven, 0.0, .4), sourceComposite(proven, 1.0, .4), .00001)
        assertTrue(sourceComposite(proven, 1.0, .4, observations = 100) >
            sourceComposite(proven, 0.0, .4, observations = 100))
    }

    @Test fun opdsResolvesOnlySupportedLinks() {
        val xml = """<feed xmlns="http://www.w3.org/2005/Atom"><title>Books</title>
            <entry><id>1</id><title>Test</title><link rel="http://opds-spec.org/acquisition"
            type="application/pdf" href="book.pdf"/></entry><link rel="next" href="?page=2"/></feed>"""
        val result = OpdsFeedParser.parseFeed(xml, "https://example.org/catalog/") as OpdsParseResult.Success
        assertEquals("https://example.org/catalog/book.pdf", result.feed.entries.single().acquisitions.single().url)
        assertEquals(OpdsFormat.PDF, result.feed.entries.single().acquisitions.single().format)
        assertEquals("https://example.org/catalog/?page=2", result.feed.nextUrl)
        assertEquals(OpdsFormat.CBZ, formatOf("", "https://example.org/a.zip"))
        assertNull(opdsUrl("file:///tmp/book"))
        assertNull(opdsUrl("https://user:password@example.org/"))
    }

    @Test fun zipLeaseSurvivesInvalidation() {
        val file = File.createTempFile("fuyu-test", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("page")); it.write(7); it.closeEntry() }
            LocalZipPool.read(file) { zip ->
                LocalZipPool.invalidate(file)
                assertEquals(7, zip.getInputStream(zip.getEntry("page")).use { it.read() })
            }
            LocalZipPool.read(file) { zip -> assertNotNull(zip.getEntry("page")) }
        } finally { LocalZipPool.invalidate(file); file.delete() }
    }

    @Test fun coverHashTolerance() {
        assertTrue(similarCovers(0, 31))
        assertFalse(similarCovers(0, 63))
    }
}
