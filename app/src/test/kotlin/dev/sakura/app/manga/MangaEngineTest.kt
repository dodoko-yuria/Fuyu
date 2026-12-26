// SPDX-License-Identifier: GPL-3.0-only
package dev.sakura.app.manga

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class MangaEngineTest {
    @Test
    fun readAheadIsNearestFirstAndBounded() {
        assertEquals(listOf(3, 4, 5, 1), readAheadIndices(2, 8))
        assertEquals(listOf(1, 2), readAheadIndices(0, 3))
        assertEquals(listOf(1), readAheadIndices(2, 3))
        assertTrue(readAheadIndices(3, 3).isEmpty())
    }

    @Test
    fun sourceAndChapterKeysCannotOverlap() {
        assertNotEquals(mangaKey("A", 12L, 3L), mangaKey("B", 12L, 3L))
        assertNotEquals(mangaKey("a", "bc"), mangaKey("ab", "c"))
        assertEquals(mangaKey("a", 12L), mangaKey("a", 12L))
    }

    @Test
    fun oversizedPageIsRejectedBeforeWriting() {
        val output = ByteArrayOutputStream()
        try {
            copyLimited(ByteArrayInputStream(ByteArray(5)), output, 4) { true }
            fail("Expected IOException")
        } catch (_: IOException) {
            assertEquals(0, output.size())
        }
    }

    @Test
    fun queuedPrefetchDoesNotBlockVisiblePage() = runTest {
        val slots = DownloadSlots()
        val started = mutableListOf<Long>()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val visible = CompletableDeferred<Unit>()
        val a = launch(start = CoroutineStart.UNDISPATCHED) { slots.withSlot(10) { started += 10L; first.await() } }
        val b = launch(start = CoroutineStart.UNDISPATCHED) { slots.withSlot(11) { started += 11L; second.await() } }
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { slots.withSlot(12) { started += 12L } }
        slots.setOnScreen(1, true)
        val current = launch(start = CoroutineStart.UNDISPATCHED) { slots.withSlot(1) { started += 1L; visible.await() } }
        assertEquals(listOf(10L, 11L, 1L), started)
        waiting.cancelAndJoin()
        first.complete(Unit)
        second.complete(Unit)
        visible.complete(Unit)
        runCurrent()
        a.join(); b.join(); current.join()
        assertFalse(12L in started)
    }

    @Test
    fun activeCancellationReleasesDownloadSlot() = runTest {
        val slots = DownloadSlots(maxAhead = 1)
        val gate = CompletableDeferred<Unit>()
        var nextStarted = false
        val active = launch(start = CoroutineStart.UNDISPATCHED) { slots.withSlot(2) { gate.await() } }
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { slots.withSlot(3) { nextStarted = true } }
        assertFalse(nextStarted)
        active.cancelAndJoin()
        runCurrent()
        waiting.join()
        assertTrue(nextStarted)
    }
}
