package dev.sakura.app.data

import org.junit.Assert.*
import org.junit.Test

class TadamiSuggestionTest {
    private val seed = SuggestionSeed("p", "book", "Original", listOf("Original", "Оригинал"), "Author", listOf("Fantasy"))
    private fun novel(key: String, title: String, aliases: List<String> = listOf(title)) =
        CatalogNovel(key, "Fixture", title, aliases, null, emptySet(), 0.0, 0, 0)

    @Test fun unicodeTitleScoringAndWeightedAliasDeduplication() {
        assertEquals(100, SuggestionTitleResolver.scoreMatch("ОРИГИНАЛ", "Оригинал"))
        assertEquals(75, SuggestionTitleResolver.scoreMatch("Original", "Original story"))
        assertEquals(0, SuggestionTitleResolver.scoreMatch("", "Original"))
        assertTrue(SuggestionTitleResolver.candidates("Название", "Original: Original", "novel/other-name").contains("Original"))
        val weak = SuggestionRanking.score(novel("weak", "Original story"), seed, SuggestionRanking.TITLE)
        val strong = SuggestionRanking.score(novel("strong", "Original story", listOf("Original story", "Другое название")), seed, SuggestionRanking.EXTERNAL)
        val alias = novel("alias", "Другое название")
        assertEquals(listOf("strong", "weak", "alias"), SuggestionRanking.deduplicate(listOf(weak, alias, strong)).map { it.key })
        val same = novel("same", "Original story", listOf("Original story", "Другое название"))
        assertEquals(listOf("strong"), SuggestionRanking.deduplicate(listOf(same, strong)).map { it.key })
        assertTrue(MultilingualQueryHelper.genreVariants("фэнтези").contains("fantasy"))
    }

    @Test fun cacheHasDailyTtlAndBoundedStaleEntries() {
        val cache = SuggestionCache()
        val items = listOf(novel("one", "One"))
        cache.put("key", 100, items)
        assertTrue(cache.fresh("key", 100 + 86_399_999L, false))
        assertFalse(cache.fresh("key", 100 + 86_400_000L, false))
        assertEquals(items, cache.get("key")?.items)
        assertFalse(cache.fresh("key", 60_100, true))
        assertTrue(cache.permit("key", 100))
        assertFalse(cache.permit("key", 200))
        repeat(301) { cache.put("entry" + it, it.toLong(), items) }
        assertNull(cache.get("key"))
    }
}
