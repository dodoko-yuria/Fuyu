// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ScopedRoomPreferencesContext
import dev.fuyu.app.data.roomPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RoomDomainDataTest {
    private class IsolatedContext(base: Context) : ContextWrapper(base), ScopedRoomPreferencesContext {
        override val roomPreferencePrefix = "room-domain-test-${UUID.randomUUID()}:"
        override fun getApplicationContext(): Context = this
    }

    @Test
    fun categoriesBookmarksPositionsAndStatsMigrateAndBackupRoundTrips() {
        val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val titleKey = mangaKey("MANGADEX", 824L)
        val chapterKey = mangaKey("MANGADEX", 824L, 992L)
        val pageKey = mangaKey("MANGADEX", 824L, 992L, 443L)
        val entry = ShelfEntry(
            "MANGADEX", 824L, "/fixture", "https://example.org/fixture", "Domain fixture",
            null, null, setOf("Author"), false, 1_700_000_000_000L,
        )
        val bookmark = MangaBookmark(entry, 992L, "Chapter", 443L, 2, .4f, 1_700_000_000_001L)
        val download = MangaDownload(entry, 993L, "/fixture/chapter", "Downloaded chapter", 4, 4096L, 1_700_000_000_002L)
        val interrupted = DownloadResult(entry, 994L, "Interrupted chapter", "running", 1_700_000_000_003L)
        val completed = DownloadResult(entry, 993L, "Downloaded chapter", "completed", 1_700_000_000_004L)

        context.roomPreferences("fuyu_library_categories").edit().putString(
            "state",
            JSONObject()
                .put("categories", JSONArray()
                    .put(JSONObject().put("id", UNCATEGORIZED).put("name", "").put("sort", "RECENT"))
                    .put(JSONObject().put("id", "favorites").put("name", "Favorites").put("sort", "TITLE")
                        .put("visible", true).put("tracking", false)))
                .put("assignments", JSONObject().put(titleKey, JSONArray().put("favorites")))
                .put("pins", JSONObject().put("favorites", JSONArray().put(titleKey)))
                .toString(),
        ).commit()
        context.roomPreferences("fuyu_bookmarks").edit()
            .putString("entries", JSONArray().put(bookmark.json()).toString()).commit()
        context.roomPreferences("fuyu_manga_positions").edit()
            .putLong("last:$titleKey", 992L)
            .putInt("page:$chapterKey", 2)
            .putFloat("offset:$pageKey", .4f)
            .putFloat("progress:$chapterKey", .4f)
            .putString("mode", "RTL")
            .commit()
        context.roomPreferences("fuyu_reading_stats").edit()
            .putString("entries", JSONObject().put("2024-02-29:$titleKey",
                JSONObject().put("day", "2024-02-29").put("key", titleKey).put("title", "Domain fixture")
                    .put("millis", 120_000L).put("chapters", 1)).toString())
            .putString("completed", JSONObject().put(titleKey, JSONArray().put("$titleKey:992")).toString())
            .commit()
        context.roomPreferences("fuyu_downloads").edit()
            .putString("entries", JSONArray().put(download.json()).toString()).commit()
        context.roomPreferences("fuyu_download_history").edit()
            .putString("pending", JSONArray().put(interrupted.json()).toString())
            .putString("results", JSONArray().put(completed.json()).toString())
            .commit()
        context.roomPreferences("fuyu_updates").edit()
            .putString("events", JSONArray().put(JSONObject().put("key", titleKey)
                .put("count", 2).put("time", 1_700_000_000_005L)).toString())
            .commit()

        val categories = LibraryCategories(context)
        val bookmarks = MangaBookmarks(context)
        val positions = MangaPositions(context)
        val stats = MangaReadingStats(context)
        assertEquals(setOf("favorites"), categories.state.value.membership(titleKey))
        assertEquals(listOf(titleKey), categories.state.value.pins["favorites"])
        assertEquals(listOf(bookmark), bookmarks.entries.value)
        assertEquals(MangaPosition(992L, 2), positions.get("MANGADEX", 824L))
        assertEquals(.4f, positions.offset("MANGADEX", 824L, 992L, 443L), .001f)
        assertEquals("RTL", context.roomPreferences("fuyu_manga_positions").getString("mode", null))
        assertFalse(context.roomPreferences("fuyu_manga_positions").contains("last:$titleKey"))
        assertEquals(120_000L, stats.entries.value.single().millis)
        val repository = MangaRepository(context, networkEnabled = false)
        assertEquals(listOf(download), repository.downloads.entries.value)
        assertEquals(listOf(interrupted), repository.downloadHistory.unfinished.value)
        assertEquals(listOf(completed), repository.downloadHistory.results.value)
        assertEquals(listOf(MangaUpdate(titleKey, 2, 1_700_000_000_005L)), repository.updates.events.value)
        assertFalse(context.roomPreferences("fuyu_downloads").contains("entries"))
        assertFalse(context.roomPreferences("fuyu_download_history").contains("pending"))
        assertFalse(context.roomPreferences("fuyu_download_history").contains("results"))
        assertFalse(context.roomPreferences("fuyu_updates").contains("events"))
        assertEquals(setOf("$titleKey:992"), stats.backupValues()["completed"].let {
            JSONObject(it as String).getJSONArray(titleKey).let { ids -> (0 until ids.length()).map { i -> ids.getString(i) }.toSet() }
        })

        val backup = repository.backup.export(setOf(BackupGroup.LIBRARY, BackupGroup.READING))
        val validated = repository.backup.validate(backup)
        repository.categories.assign(titleKey, emptySet())
        repository.bookmarks.restore(emptyList())
        repository.positions.restoreState(emptyMap())
        repository.readingStats.clear()
        repository.backup.restore(validated)

        assertEquals(setOf("favorites"), repository.categories.state.value.membership(titleKey))
        assertEquals(listOf(bookmark), repository.bookmarks.entries.value)
        assertEquals(MangaPosition(992L, 2), repository.positions.get("MANGADEX", 824L))
        assertEquals(120_000L, repository.readingStats.entries.value.single().millis)
        assertEquals(listOf(MangaUpdate(titleKey, 2, 1_700_000_000_005L)), repository.updates.events.value)
        AppPreferences.clearScopedDataForTests(context)
    }
}
