package dev.fuyu.app.manga

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ScopedRoomPreferencesContext
import dev.fuyu.app.data.roomPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingStatsUpgradeTest {
    @Test fun v031BucketsSurviveReloadMergeAndDeletion() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "fuyu_stats_test_${System.nanoTime()}"
        val isolated = object : ContextWrapper(app), ScopedRoomPreferencesContext {
            override val roomPreferencePrefix = "$name:"
        }
        val prefs = isolated.roomPreferences("fuyu_reading_stats")
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val old = """{"2024-02-29:$a":{"day":"2024-02-29","key":"$a","title":"Same","millis":30000,"chapters":1},"2024-02-29:$b":{"day":"2024-02-29","key":"$b","title":"Same","millis":30000,"chapters":2}}"""
        try {
            assertTrue(prefs.edit().putString("entries", old).commit())
            val stats = MangaReadingStats(isolated)
            assertEquals(2, stats.entries.value.size)
            assertFalse(stats.merge(a, a, "Same"))
            assertTrue(stats.merge(a, b, "Same"))
            stats.reload()
            val merged = stats.entries.value.single()
            assertEquals(b, merged.key)
            assertEquals(60_000L, merged.millis)
            assertEquals(3, merged.chapters)
            stats.recordCompleted(b, "Same", 9, emptySet())
            stats.recordCompleted(b, "Same", 9, emptySet())
            stats.reload()
            assertEquals(4, stats.entries.value.sumOf { it.chapters })
            stats.recordCompleted(a, "Same", 9, emptySet())
            assertEquals(1, stats.entries.value.filter { it.key == a }.sumOf { it.chapters })
            assertTrue(stats.forget(a))
            assertTrue(stats.forget(b))
            stats.reload()
            assertTrue(stats.entries.value.isEmpty())
        } finally {
            AppPreferences.clearScopedDataForTests(isolated)
        }
    }
}
