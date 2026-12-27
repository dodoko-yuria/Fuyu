// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaSource

@OptIn(ExperimentalCoroutinesApi::class)
class MangaDetailsLoaderTest {
    private val source = object : MangaSource { override val name = "fixture" }
    private fun title(id: Long = 1) = Manga(
        id = id, title = "Title $id", altTitles = emptySet(), url = "/$id",
        publicUrl = "https://example.org/$id", rating = -1f, contentRating = null,
        coverUrl = null, tags = emptySet(), state = null, authors = emptySet(),
        largeCoverUrl = null, description = "Description", chapters = emptyList(), source = source,
    )
    private val now = 100_000_000L

    @Test fun freshSnapshotDoesNotFetch() = runTest {
        val events = mutableListOf<DetailsEvent>()
        var calls = 0
        val loader = MangaDetailsLoader({ "a" }, { DetailsSnapshot(title(), now) },
            { _, _ -> calls++; title() }, { true }, { now })
        loader.load(title(), false, null, events::add)
        assertEquals(0, calls)
        assertEquals(listOf(DetailsEvent.Ready(DetailsKey("fixture", 1, "a"), title(), false)), events)
    }

    @Test fun staleSnapshotIsPublishedBeforeOneForcedFetch() = runTest {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<DetailsEvent>()
        var calls = 0
        val loader = MangaDetailsLoader({ "a" }, { DetailsSnapshot(title(), now - DETAILS_FRESH_MS) },
            { _, force -> assertTrue(force); calls++; gate.await(); title().copy(description = "New") },
            { true }, { now })
        val job = launch { loader.load(title(), false, null, events::add) }
        runCurrent()
        assertTrue((events.single() as DetailsEvent.Ready).refreshing)
        assertEquals(1, calls)
        gate.complete(Unit); job.join()
        assertEquals("New", (events.last() as DetailsEvent.Ready).manga.description)
        assertFalse((events.last() as DetailsEvent.Ready).refreshing)
    }

    @Test fun manualRefreshRetainsDataAndForcesOneRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<DetailsEvent>()
        var calls = 0
        val loader = MangaDetailsLoader({ "a" }, { DetailsSnapshot(title(), now) },
            { _, force -> assertTrue(force); calls++; gate.await(); title() }, { false }, { now })
        val job = launch { loader.load(title(), true, null, events::add) }
        runCurrent()
        assertEquals(title(), (events.single() as DetailsEvent.Ready).manga)
        assertTrue((events.single() as DetailsEvent.Ready).refreshing)
        gate.complete(Unit); job.join()
        assertEquals(1, calls)
    }

    @Test fun offlineStaleSnapshotDoesNotFetch() = runTest {
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ "a" }, { DetailsSnapshot(title(), now - DETAILS_FRESH_MS) },
            { _, _ -> error("Unexpected fetch") }, { false }, { now })
        loader.load(title(), false, null, events::add)
        assertFalse((events.single() as DetailsEvent.Ready).refreshing)
    }

    @Test fun refreshFailureKeepsTheLastPublishedTitle() = runTest {
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ "a" }, { DetailsSnapshot(title(), now) },
            { _, _ -> throw java.io.IOException("offline") }, { true }, { now })
        loader.load(title(), true, null, events::add)
        assertTrue(events.first() is DetailsEvent.Ready)
        assertTrue(events.last() is DetailsEvent.FailedRefresh)
    }

    @Test fun missingSnapshotShowsLoadingUntilSuccessfulEmptyResult() = runTest {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ "a" }, { null },
            { _, force -> assertFalse(force); gate.await(); title() }, { true }, { now })
        val job = launch { loader.load(title(), false, null, events::add) }
        runCurrent()
        assertTrue(events.single() is DetailsEvent.Loading)
        gate.complete(Unit); job.join()
        assertEquals(emptyList<Any>(), (events.last() as DetailsEvent.Ready).manga.chapters)
    }

    @Test fun initialFailureIsNotAnEmptySuccess() = runTest {
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ "a" }, { null },
            { _, _ -> throw java.io.IOException("offline") }, { false }, { now })
        val failure = runCatching { loader.load(title(), false, null, events::add) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertTrue(events.single() is DetailsEvent.Loading)
    }

    @Test fun changedSessionDuringSnapshotNeverPublishesOldData() = runTest {
        var session = "a"
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ session }, { gate.await(); DetailsSnapshot(title(), now) },
            { _, _ -> title() }, { true }, { now })
        var failure: Throwable? = null
        val job = launch { failure = runCatching { loader.load(title(), false, null, events::add) }.exceptionOrNull() }
        runCurrent(); session = "b"; gate.complete(Unit); job.join()
        assertTrue(failure is SourceSessionChanged)
        assertTrue(events.isEmpty())
    }

    @Test fun changedSessionDuringFetchDoesNotPublishResult() = runTest {
        var session = "a"
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ session }, { null },
            { _, _ -> session = "b"; title() }, { true }, { now })
        val failure = runCatching { loader.load(title(), false, null, events::add) }.exceptionOrNull()
        assertTrue(failure is SourceSessionChanged)
        assertTrue(events.single() is DetailsEvent.Loading)
    }

    @Test fun previousTitleOrSessionIsNeverReused() = runTest {
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ "b" }, { null }, { _, _ -> title(2) }, { true }, { now })
        loader.load(title(2), false, DetailsKey("fixture", 1, "a") to title(), events::add)
        assertTrue(events.first() is DetailsEvent.Loading)
        assertEquals(2L, (events.last() as DetailsEvent.Ready).manga.id)
    }

    @Test fun cancelledSnapshotCannotPublishAfterBackOrNewRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<DetailsEvent>()
        val loader = MangaDetailsLoader({ "a" }, {
            withContext(NonCancellable) { gate.await() }; DetailsSnapshot(it, now)
        }, { _, _ -> title() }, { true }, { now })
        val a = launch { loader.load(title(1), false, null, events::add) }
        runCurrent(); a.cancel()
        val b = launch { loader.load(title(2), false, null, events::add) }
        gate.complete(Unit); a.join(); b.join()
        assertEquals(2L, (events.single() as DetailsEvent.Ready).manga.id)
    }
}
