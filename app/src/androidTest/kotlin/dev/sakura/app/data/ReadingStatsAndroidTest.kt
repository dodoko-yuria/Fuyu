package dev.sakura.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReadingStatsAndroidTest {
    private fun isolated(test: suspend (Context) -> Unit) = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "stats-224-" + UUID.randomUUID()).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        }
        try { test(context) } finally { root.deleteRecursively() }
    }

    private fun item(path: String) = LibraryItem("p", path, path, null, emptyMap(), 5, 1L)
    private fun historyItem(path: String) = HistoryItem("p", path, path, null, emptyMap(), 5, "one", "One", 1L)

    @Test fun openingNovelCreatesPersistentEmptyEntryWithoutResettingExistingData() = isolated { context ->
        val stats = ReadingStats(context)
        val library = LibraryRepository(context, stats)
        val history = HistoryRepository(context, stats)
        val key = "p|opened"
        stats.ensureNovel(key, "Opened")
        val initial = requireNotNull(stats.entries.value[key])
        assertEquals("Opened", initial.title)
        assertEquals(0L, initial.millis)
        assertTrue(initial.days.isEmpty())
        assertEquals(emptySet<String>(), initial.completedChapters)
        assertTrue(library.state.value.items.isEmpty())
        assertTrue(history.state.value.isEmpty())
        stats.ensureNovel(key, "Another title")
        assertEquals(initial, stats.entries.value[key])
        stats.flush()
        assertEquals(initial, ReadingStats(context).entries.value[key])

        stats.add(key, "Opened", 12_345L)
        stats.markCompleted(key, "Opened", "one")
        val existing = stats.entries.value[key]
        stats.ensureNovel(key, "Another title")
        assertEquals(existing, stats.entries.value[key])

        stats.forgetNovel(key)
        assertFalse(stats.entries.value.containsKey(key))
        stats.ensureNovel(key, "Opened again")
        assertEquals(0L, stats.entries.value[key]?.millis)
        assertEquals(emptySet<String>(), stats.entries.value[key]?.completedChapters)
        stats.flush()
        assertEquals(stats.entries.value, ReadingStats(context).entries.value)
    }

    @Test fun deletingStatsDoesNotChangeProgressAndNewReadingStartsFresh() = isolated { context ->
        val stats = ReadingStats(context)
        val library = LibraryRepository(context, stats)
        val history = HistoryRepository(context, stats)
        library.add(item("a"))
        history.record(historyItem("a"))
        library.markRead("p", "a", "one", "One")
        stats.add("p|a", "A", 60_000L)
        stats.markCompleted("p|a", "A", "one")
        stats.forgetNovel("p|a")
        assertFalse(stats.entries.value.containsKey("p|a"))
        assertEquals(setOf("one"), library.state.value.read["p|a"])
        assertEquals("one", library.state.value.progress["p|a"]?.chapterPath)
        assertEquals(1, library.state.value.items.size)
        assertEquals(1, history.state.value.size)
        stats.add("p|a", "A", 5_000L)
        assertEquals(emptySet<String>(), stats.entries.value["p|a"]?.completedChapters)
        stats.markCompleted("p|a", "A", "one")
        stats.markCompleted("p|a", "A", "one")
        assertEquals(setOf("one"), stats.entries.value["p|a"]?.completedChapters)
        stats.flush(); library.flush(); history.flush()
        assertEquals(stats.entries.value, ReadingStats(context).entries.value)
    }

    @Test fun historyAndLibraryRemovalAreIndependentAndUndoMergesNewReading() = isolated { context ->
        val stats = ReadingStats(context)
        val library = LibraryRepository(context, stats)
        val history = HistoryRepository(context, stats)
        for (path in listOf("a", "b", "c")) {
            library.add(item(path))
            history.record(historyItem(path))
            stats.add("p|$path", path, 60_000L)
            stats.markCompleted("p|$path", path, "one")
        }
        history.removeAll(setOf("p|a", "p|b"))
        assertEquals(setOf("p|c"), stats.entries.value.keys)
        assertEquals(3, library.state.value.items.size)
        val undo = requireNotNull(library.removeWithUndo("p", "c"))
        assertTrue(stats.entries.value.isEmpty())
        assertEquals("c", history.state.value.single().path)
        stats.add("p|c", "c", 30_000L)
        stats.markCompleted("p|c", "c", "two")
        undo()
        assertEquals(90_000L, stats.entries.value["p|c"]?.millis)
        assertEquals(setOf("one", "two"), stats.entries.value["p|c"]?.completedChapters)
        assertEquals(3, library.state.value.items.size)
        library.remove("p", "c")
        assertTrue(stats.entries.value.isEmpty())
        stats.flush(); library.flush(); history.flush()
        assertTrue(ReadingStats(context).entries.value.isEmpty())
    }

    @Test fun oldStatsRemainReadableAndRestoreDoesNotOverwriteNewData() = isolated { context ->
        File(context.filesDir, "reading_stats.json").writeText("""{"p|a":{"title":"A","millis":60000,"days":{"2026-01-01":60000}}}""")
        val stats = ReadingStats(context)
        assertNull(stats.entries.value["p|a"]?.completedChapters)
        val legacy = stats.entries.value["p|a"]
        stats.ensureNovel("p|a", "Reopened")
        assertEquals(legacy, stats.entries.value["p|a"])
        val removed = stats.takeNovels(setOf("p|a"))
        stats.add("p|a", "A", 10_000L)
        stats.restoreRemoved(removed)
        assertEquals(70_000L, stats.entries.value["p|a"]?.millis)
        assertNull(stats.entries.value["p|a"]?.completedChapters)
        stats.flush()
        assertEquals(stats.entries.value, ReadingStats(context).entries.value)
    }
}
