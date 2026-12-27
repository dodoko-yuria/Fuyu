// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class MangaDetailsCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = object : MangaSource { override val name = "source-a" }
    private val b = object : MangaSource { override val name = "source-b" }
    private var time = 1000L
    private fun manga(source: MangaSource = a, id: Long = 1): Manga = Manga(
        id = id, title = "Title", altTitles = setOf("Other"), url = "/title/$id",
        publicUrl = "https://example.org/title/$id", rating = .75f,
        contentRating = ContentRating.SAFE, coverUrl = "https://example.org/cover",
        tags = setOf(MangaTag("Drama", "drama", source)), state = org.koitharu.kotatsu.parsers.model.MangaState.ONGOING,
        authors = setOf("Author"), largeCoverUrl = null, description = "<p>Details</p>",
        chapters = listOf(
            MangaChapter(11, "First", 1.5f, 2, "/chapter/11", "Group", 42, "main", source),
            MangaChapter(12, null, Float.NaN, 0, "/chapter/12", null, 0, null, source),
        ), source = source,
    )
    private fun cache(dir: File, maxBytes: Long = 32L * 1024 * 1024) =
        MangaDetailsCache(dir, { name -> listOf(a, b).find { it.name == name } }, { time }, 100L, maxBytes)

    @Test fun fullSnapshotSurvivesRestartAndExpiresWithoutChangingOnFailure() = runBlocking {
        val dir = temp.newFolder()
        val first = cache(dir)
        val calls = AtomicInteger()
        val full = manga()
        suspend fun load(): Manga { calls.incrementAndGet(); return full }
        try {
            assertEquals(full, first.fetch(full.copy(chapters = null), "session", currentSession = { "session" }, load = ::load))
            assertEquals(full, first.fetch(full, "session", currentSession = { "session" }, load = ::load))
            assertEquals(1, calls.get())
        } finally { first.close() }
        val reopened = cache(dir)
        try {
            val stored = reopened.snapshot(full, "session")!!
            assertEquals(full, stored.manga)
            assertTrue(stored.fresh(time, 100))
            assertEquals(full, reopened.fetch(full, "session", currentSession = { "session" }, load = ::load))
            assertEquals(1, calls.get())
            time += 100
            assertFalse(stored.fresh(time, 100))
            try {
                reopened.fetch(full, "session", force = true, currentSession = { "session" }) { error("offline") }
                fail("Expected failure")
            } catch (_: IllegalStateException) { }
            assertEquals(1000L, reopened.snapshot(full, "session")!!.fetchedAt)
            val updated = full.copy(chapters = full.chapters!! + MangaChapter(13, "New", 3f, 0, "/13", null, 0, null, a))
            reopened.fetch(full, "session", force = true, currentSession = { "session" }) {
                calls.incrementAndGet(); updated
            }
            assertEquals(2, calls.get())
            assertEquals(updated, reopened.snapshot(full, "session")!!.manga)
        } finally { reopened.close() }
    }

    @Test fun simultaneousRequestsShareOneParserCall() = runBlocking {
        val cache = cache(temp.newFolder())
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val full = manga()
        suspend fun load(): Manga { calls.incrementAndGet(); started.complete(Unit); release.await(); return full }
        try {
            val one = async { cache.fetch(full, "s", true, { "s" }, ::load) }
            withTimeout(5000) { started.await() }
            val two = async { cache.fetch(full, "s", true, { "s" }, ::load) }
            delay(100)
            release.complete(Unit)
            assertEquals(full, one.await())
            assertEquals(full, two.await())
            assertEquals(1, calls.get())
        } finally { release.complete(Unit); cache.close() }
    }

    @Test fun sourcesSessionsAndInvalidationAreIndependent() = runBlocking {
        val cache = cache(temp.newFolder())
        val one = manga(a)
        val two = manga(b)
        try {
            cache.fetch(one, "old", true, { "old" }) { one }
            cache.fetch(two, "old", true, { "old" }) { two }
            assertNull(cache.snapshot(one, "new"))
            assertEquals(two, cache.snapshot(two, "old")!!.manga)
            try {
                cache.fetch(one, "old", true, { "new" }) { one }
                fail("Expected session change")
            } catch (_: SourceSessionChanged) { }
            assertNull(cache.snapshot(one, "old"))
            cache.invalidate(b.name)
            assertNull(cache.snapshot(two, "old"))
            assertNull(cache.snapshot(one, "old"))
        } finally { cache.close() }
    }

    @Test fun cancellationStopsAnUnobservedRequest() = runBlocking {
        val cache = cache(temp.newFolder())
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val full = manga()
        try {
            val request = launch {
                cache.fetch(full, "s", true, { "s" }) {
                    try { started.complete(Unit); awaitCancellation() }
                    finally { stopped.complete(Unit) }
                }
            }
            withTimeout(5000) { started.await() }
            request.cancelAndJoin()
            withTimeout(5000) { stopped.await() }
            assertNull(cache.snapshot(full, "s"))
        } finally { cache.close() }
    }

    @Test fun corruptFilesAndIncompleteResultsAreNeverUsed() = runBlocking {
        val dir = temp.newFolder()
        val full = manga()
        val first = cache(dir)
        try { first.fetch(full, "s", true, { "s" }) { full } } finally { first.close() }
        dir.walkTopDown().first { it.isFile && it.extension == "bin" }.writeText("broken")
        val second = cache(dir)
        try {
            assertNull(second.snapshot(full, "s"))
            try {
                second.fetch(full, "s", true, { "s" }) { full.copy(chapters = null) }
                fail("Expected incomplete details to fail")
            } catch (_: java.io.IOException) { }
            assertNull(second.snapshot(full, "s"))
            second.clear()
            assertEquals(0L, second.size())
        } finally { second.close() }
    }

    @Test fun clearingDuringARequestCannotRepopulateAndSecretsAreNotWritten() = runBlocking {
        val dir = temp.newFolder()
        val cache = cache(dir)
        val started = CompletableDeferred<Unit>()
        val full = manga()
        try {
            val pending = async {
                runCatching { cache.fetch(full, "s", true, { "s" }) { started.complete(Unit); awaitCancellation() } }
            }
            withTimeout(5000) { started.await() }
            cache.clear()
            pending.await()
            assertNull(cache.snapshot(full, "s"))
            val secret = full.copy(publicUrl = "https://example.org/title?token=private")
            cache.fetch(secret, "s", true, { "s" }) { secret }
            assertEquals(0L, cache.size())
            assertNull(cache.snapshot(secret, "s"))
        } finally { cache.close() }
    }

    @Test fun diskBudgetEvictsOldFiles() = runBlocking {
        val dir = temp.newFolder()
        val cache = cache(dir, 1)
        try {
            val full = manga()
            cache.fetch(full, "s", true, { "s" }) { full }
            assertEquals(0L, cache.size())
            assertEquals(full, cache.snapshot(full, "s")!!.manga)
        } finally { cache.close() }
    }
}
