// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.lock.DeferredActionSlot
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.DirectParsersAccess
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.core.ParsersBundleImpl
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource
import kotlin.random.Random

class StageThreeTest {
    @OptIn(DirectParsersAccess::class)
    private val bundle: ParsersBundle = ParsersBundleImpl
    private val source = object : MangaSource { override val name = "fixture" }
    private fun entry(id: Long = 1, title: String = "Title") =
        ShelfEntry("fixture", id, "/$id", "https://example.invalid/$id", title, null, null,
            setOf("Author"), true, 100, chapterCount = 4, contentRating = "SAFE")
    private fun chapter(id: Long, title: String?, number: Float = id.toFloat(), translator: String? = null) =
        MangaChapter(id, title, number, 1, "/$id", translator, 0, null, source)
    private fun manga(id: Long = 2, title: String = "Title", src: MangaSource = source) =
        Manga(id = id, title = title, altTitles = emptySet(), url = "/$id", publicUrl = "https://example.invalid/$id",
            rating = -1f, contentRating = null, coverUrl = null, tags = emptySet(), state = null,
            authors = setOf("Author"), largeCoverUrl = null, chapters = emptyList(), source = src)

    @Test fun catalogsRespectConsentAndIsolateFailures() = runTest {
        val calls = mutableListOf<Pair<String, List<String>>>()
        val options = RecommendationOptions(catalogs = setOf("AniList", "Shikimori", "MangaUpdates"))
        val loaded = loadRecommendationCatalogs(options, listOf("private")) { catalog, titles ->
            calls += catalog to titles
            if (catalog == "Shikimori") throw java.io.IOException("429")
            listOf(catalog)
        }
        assertEquals(1, loaded.failures)
        assertEquals(setOf("AniList", "MangaUpdates"), loaded.items.toSet())
        assertTrue(calls.all { it.second.isEmpty() })
        calls.clear()
        loadRecommendationCatalogs(options.copy(catalogs = setOf("AniList"), shareTitles = true), listOf("private")) { c, t ->
            calls += c to t; listOf(c)
        }
        assertEquals(listOf("AniList" to emptyList<String>()), calls)
        assertEquals(listOf("private"), permittedSeeds("MangaUpdates", options.copy(shareTitles = true), listOf("private")))
        assertTrue(permittedSeeds("Shikimori", options.copy(shareTitles = true), listOf("private")).isEmpty())
    }

    @Test fun settingsKeepHiddenAndDoNotEnableCatalogsByDefault() {
        val options = RecommendationOptions(catalogs = setOf("Shikimori", "AniList"), hidden = setOf("shikimori:17"))
        val disabled = options.copy(catalogs = options.catalogs - "Shikimori")
        val restored = disabled.copy(catalogs = disabled.catalogs + "Shikimori")
        val persisted = recommendationOptions(restored.fields())
        assertEquals(restored, persisted)
        assertEquals(options.hidden, restored.hidden)
        assertEquals(setOf("AniList"), disabled.catalogs)
        assertTrue(RecommendationOptions().catalogs.isEmpty())
        assertEquals(setOf("AniList", "Shikimori"), restored.catalogs)
    }

    @Test fun queriesAreNormalizedScopedAndRemoved() {
        val history = rememberQuery(rememberQuery(emptyList(), "  One   Piece "), "Second")
        val repeated = rememberQuery(history, "one piece")
        assertEquals(listOf("one piece", "Second"), repeated)
        assertEquals(listOf("Second"), removeQuery(repeated, " ONE  PIECE "))
        assertEquals(repeated, rememberQuery(repeated, "   "))
        assertNotEquals(searchScopeKey(null), searchScopeKey("global"))
        assertNotEquals(searchScopeKey("a"), searchScopeKey("b"))
        assertEquals(2, rememberQuery(listOf("b", "c"), "a", 2).size)
    }

    @Test fun randomChoiceKeepsFiltersAndHandlesEmpty() {
        assertEquals(2, randomCatalogItem(listOf(1, 2, 3), Random(1)) { it % 2 == 0 })
        assertNull(randomCatalogItem(listOf(1, 3), Random(1)) { it % 2 == 0 })
    }

    @Test fun rankingResolvesOnlySupportedDuplicatesAndIgnoresHistoryWhenDisabled() {
        val a = WorkIdentity("a", "one", "Title", authors = setOf("Author"), genres = setOf("Drama"))
        val b = a.copy(key = "b", provider = "two")
        val sequel = a.copy(key = "c", title = "Title 2")
        val namesake = a.copy(key = "d", authors = setOf("Other"))
        assertTrue(sameWork(a, b))
        assertFalse(sameWork(a, sequel))
        assertFalse(sameWork(a, namesake))
        assertTrue(sameWork(a.copy(ids = setOf("mal:4")), namesake.copy(ids = setOf("mal:4"))))
        val evidence = listOf(ReadingEvidence(setOf("Drama"), 100, 1f, true))
        val works = listOf(a, b, sequel, namesake)
        assertEquals(3, rankWorks(works, evidence, true, 100).size)
        assertEquals(rankWorks(works, emptyList(), false, 100), rankWorks(works, evidence, false, 100))
        val mixed = listOf(a, a.copy(key = "e", title = "E", provider = "one"),
            a.copy(key = "f", title = "F", provider = "two", genres = setOf("Action")))
        assertEquals(3, rankWorks(mixed, evidence, true, 100).size)
    }

    @Test fun wifiAndNotificationPolicyRejectMobileAndRepeatedOffers() {
        assertFalse(recommendationNetworkAllowed(true, true, false))
        assertTrue(recommendationNetworkAllowed(false, true, false))
        assertFalse(recommendationNetworkAllowed(false, false, true))
        val day = 86_400_000L
        assertFalse(mayNotify(day, 0, emptySet(), "a", false))
        assertFalse(mayNotify(day * 2, day, setOf("a"), "a", true))
        assertFalse(mayNotify(day + 1, day, emptySet(), "b", true))
        assertTrue(mayNotify(day * 2, day, setOf("a"), "b", true))
        assertEquals(60_000L, catalogCooldown(null))
        assertEquals(1_000L, catalogCooldown(0))
        assertEquals("mal:42", externalWorkId("https://myanimelist.net/manga/42/Name", "myanimelist.net", "mal"))
        assertNull(externalWorkId("https://myanimelist.net.evil.invalid/manga/42", "myanimelist.net", "mal"))
    }

    @Test fun sourcesAndShortcutsRespectFirstRunPrivacyAndLimits() {
        assertTrue(addedSources(null, setOf("a", "b")).isEmpty())
        assertEquals(setOf("b"), addedSources(setOf("a"), setOf("a", "b")))
        assertTrue(addedSources(setOf("a", "b"), setOf("a", "b")).isEmpty())
        assertFalse(shortcutAllowed(true, null, false))
        assertFalse(shortcutAllowed(true, "SAFE", true))
        assertFalse(shortcutAllowed(true, "ADULT", false))
        assertTrue(shortcutAllowed(true, "SAFE", false))
        assertTrue(shortcutAllowed(false, null, false))
        val slot = DeferredActionSlot<String>()
        slot.offer(1, "target")
        assertNull(slot.take(1, false))
        assertEquals("target", slot.take(1, true))
        assertNull(slot.take(1, true))
        slot.offer(2, "next")
        assertNull(slot.take(1, true))
        assertEquals("next", slot.take(2, true))
        assertTrue(recentShortcutEntries(listOf(entry()), emptyMap(), true, 1).isEmpty())
    }

    @Test fun chapterNumbersAndTranslationsRequireReview() {
        val old = listOf(chapter(1, "Chapter 1", 1f, "A"), chapter(2, "The gate", 2f, "B"))
        val new = listOf(chapter(3, "Chapter 1", 1f, "C"), chapter(4, "The gate", 2f, "C"))
        assertEquals(1, batchChapterMatches(old, new, false).size)
        assertTrue(batchChapterMatches(old, new, true).any { it.byNumber })
        val row = BatchRow(entry(), manga().copy(chapters = old),
            listOf(BatchCandidate(manga().copy(chapters = new), MatchEvidence(1.0, true))), choice = 0)
        assertTrue(row.needsGroups)
        val chosen = row.copy(fromGroup = chapterGroups(old).first(), toGroup = chapterGroups(new).single())
        assertFalse(chosen.needsGroups)
    }

    @Test fun planningUsesFakeNetworkAndNeverWritesBeforeConfirmation() = runTest {
        val site = bundle.sources.first()
        val target = manga(src = site)
        var searches = 0
        var details = 0
        val planner = BatchMigrationPlanner(
            search = { _, _ -> searches++; listOf(target) },
            details = { details++; it },
            restore = { manga(it.id, it.title) },
        )
        val compared = planner.compare(listOf(entry()), listOf(site))
        assertEquals(1, compared.single().sample)
        val rows = planner.prepare(listOf(entry()), listOf(site))
        assertEquals(1, rows.size)
        assertFalse(rows.single().confirmed)
        assertTrue(searches >= 2 && details >= 1)
        assertTrue(comparisonSample((1L..40L).map { entry(it) }).size <= 20)
    }

    @Test fun plannerDistinguishesTimeoutAndCancellation() = runTest {
        val site = bundle.sources.first()
        val planner = BatchMigrationPlanner(search = { _, _ -> delay(16_000); emptyList() },
            details = { it }, restore = { manga() })
        val result = planner.compare(listOf(entry()), listOf(site)).single()
        assertEquals(1, result.failures[MatchFailure.TIMEOUT])
        val job = launch { planner.compare(listOf(entry()), listOf(site)) }
        yield()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }
}
