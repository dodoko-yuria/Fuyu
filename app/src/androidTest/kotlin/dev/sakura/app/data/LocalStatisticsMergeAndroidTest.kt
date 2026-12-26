package dev.sakura.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.plugin.LocalNovelSource
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalStatisticsMergeAndroidTest {
    @Test fun mergeLocalChaptersDeduplicatesAndPreservesTime() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "stats-227-" + UUID.randomUUID()).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        }
        try {
            fun book(chapters: List<Pair<String, String>>): String {
                val id = UUID.randomUUID().toString()
                val dir = File(LocalNovelSource.root(context), id).apply { mkdirs() }
                File(dir, "novel.json").writeText(JSONObject().put("title", "Book")
                    .put("chapters", JSONArray(chapters.map { it.first })).put("originalRetained", false).toString())
                chapters.forEachIndexed { i, pair -> File(dir, "chapter-" + (i + 1) + ".html").writeText(pair.second) }
                return id
            }
            val old = book(listOf("One" to "<p>First</p>", "Other" to "<p>Different</p>"))
            val new = book(listOf("One" to "<p>First</p>", "Two" to "<p>Second</p>"))
            val source = libraryKey(LocalNovelSource.ID, old)
            val target = libraryKey(LocalNovelSource.ID, new)
            val stats = ReadingStats(context)
            val library = LibraryRepository(context, stats)
            val history = HistoryRepository(context, stats)
            for (id in listOf(old, new)) library.add(LibraryItem(LocalNovelSource.ID, id, "Book", null, emptyMap(), 2, 1L))
            library.markRead(LocalNovelSource.ID, old, "$old/1", "One")
            stats.add(source, "Old", 60_000L)
            stats.markCompleted(source, "Old", "$old/1")
            stats.markCompleted(source, "Old", "$old/2")
            stats.add(target, "New", 30_000L)
            stats.markCompleted(target, "New", "$new/1")
            assertTrue(stats.mergeNovel(source, target, "Book", library, history))
            assertFalse(stats.entries.value.containsKey(source))
            val merged = requireNotNull(stats.entries.value[target])
            assertEquals(90_000L, merged.millis)
            assertEquals(90_000L, merged.days.values.sum())
            assertEquals(2, merged.completedChapters?.size)
            assertTrue(merged.completedChapters.orEmpty().contains("$new/1"))
            assertFalse(stats.mergeNovel(source, target, "Book", library, history))
            assertEquals(90_000L, stats.entries.value[target]?.millis)
            assertEquals(setOf("$old/1"), library.state.value.read[source])
            assertEquals(2, library.state.value.items.size)
            stats.flush(); library.flush()
            assertEquals(merged, ReadingStats(context).entries.value[target])
        } finally { root.deleteRecursively() }
    }

    @Test fun targetWithNoStatisticsAndUnrelatedPathsDoNotCollide() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "stats-227-network-" + UUID.randomUUID()).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        }
        try {
            val stats = ReadingStats(context)
            val library = LibraryRepository(context, stats)
            val history = HistoryRepository(context, stats)
            library.add(LibraryItem("b", "book", "Target", null, emptyMap(), 1, 1L))
            stats.add("a|book", "Source", 1000L)
            stats.markCompleted("a|book", "Source", "chapter")
            assertTrue(stats.mergeNovel("a|book", "b|book", "Target", library, history))
            stats.markCompleted("b|book", "Target", "chapter")
            assertEquals(2, stats.entries.value["b|book"]?.completedChapters?.size)
            stats.flush(); library.flush()
        } finally { root.deleteRecursively() }
    }
}
