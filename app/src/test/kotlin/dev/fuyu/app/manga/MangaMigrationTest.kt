// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource

class MangaMigrationTest {
    private val source = object : MangaSource { override val name = "test" }
    private fun chapter(id: Long, title: String?, number: Float = -1f, volume: Int = 0) =
        MangaChapter(id, title, number, volume, "url" + id, null, 0, null, source)

    @Test fun titlesAreNormalizedAndOrderIsIgnored() {
        val old = listOf(chapter(1, " First  chapter "), chapter(2, "Second"))
        val new = listOf(chapter(20, "second"), chapter(10, "first chapter"))
        val matches = matchChapters(old, new, false)
        assertEquals(mapOf(1L to 10L, 2L to 20L), matches.associate { it.from.id to it.to.id })
        assertTrue(matches.none { it.byNumber })
    }

    @Test fun ambiguousTitlesAndNumbersAreNeverMatched() {
        val old = listOf(chapter(1, "Same", 1f), chapter(2, "Same", 1f))
        val new = listOf(chapter(3, "Same", 1f))
        assertTrue(matchChapters(old, new, true).isEmpty())
    }

    @Test fun numberMatchingRequiresOptInAndSameVolume() {
        val old = listOf(chapter(1, "A", 2f, 1))
        val new = listOf(chapter(2, "B", 2f, 1), chapter(3, "C", 2f, 2))
        assertTrue(matchChapters(old, new, false).isEmpty())
        val match = matchChapters(old, new, true).single()
        assertEquals(2L, match.to.id)
        assertTrue(match.byNumber)
    }

    @Test fun equalTitlesWithConflictingNumbersAreNotMatched() {
        assertTrue(matchChapters(listOf(chapter(1, "A", 1f)), listOf(chapter(2, "A", 2f)), false).isEmpty())
    }
}
