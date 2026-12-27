// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource

class MangaPreferencesTest {
    @Test fun tapZonesCoverTheViewport() {
        assertEquals(0, tapZone(-1f, -1f))
        assertEquals(4, tapZone(.5f, .5f))
        assertEquals(8, tapZone(1f, 1f))
        assertEquals(9, defaultTapZones().size)
    }

    @Test fun navigationKeepsBranchAndTranslator() {
        val source = object : MangaSource { override val name = "test" }
        fun chapter(id: Long, branch: String?, translator: String?) =
            MangaChapter(id, "Chapter $id", id.toFloat(), 0, "/$id", translator, 0, branch, source)
        val a = chapter(1, "main", "A")
        val b = chapter(2, "main", "B")
        val c = chapter(3, "main", "A")
        val d = chapter(4, "other", "A")
        assertEquals(listOf(a, c), chapterSequence(listOf(a, b, c, d), a))
        assertEquals(listOf(b), chapterSequence(listOf(a, b, c, d), b))
        assertEquals(listOf(d), chapterSequence(listOf(a, b, c, d), d))
    }

    @Test fun sanitizesCredentialsAndQueryStrings() {
        val clean = sanitizeDiagnostic("https://example.org/a?token=secret\nAuthorization: Bearer abc")
        assertFalse(clean.contains("secret"))
        assertFalse(clean.contains("abc"))
    }

    @Test fun normalizesGenres() {
        assertEquals(normalizedGenre("Фэнтези"), normalizedGenre("Fantasy"))
        assertEquals(normalizedGenre(" Комедия "), normalizedGenre("Comedy"))
    }
}
