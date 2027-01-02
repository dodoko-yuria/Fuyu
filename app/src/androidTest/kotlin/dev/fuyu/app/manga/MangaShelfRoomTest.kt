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
class MangaShelfRoomTest {
    private class IsolatedContext(base: Context) : ContextWrapper(base), ScopedRoomPreferencesContext {
        override val roomPreferencePrefix = "room-library-test-${UUID.randomUUID()}:"
        override fun getApplicationContext(): Context = this
    }

    @Test
    fun legacySnapshotMigratesToRelationalRowsAndBackupRoundTrips() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = IsolatedContext(base)
        val entry = ShelfEntry(
            source = "MANGADEX",
            id = 987654321L,
            url = "/fixture",
            publicUrl = "https://example.org/fixture",
            title = "Room library fixture",
            cover = null,
            largeCover = null,
            authors = setOf("Author"),
            favorite = true,
            lastRead = 123456L,
            addedAt = 123L,
            chapterCount = 3,
            completedChapters = setOf(11L, 12L),
            publicationState = null,
            contentRating = null,
        )
        context.roomPreferences("fuyu_shelf").edit()
            .putString("entries", JSONArray().put(entry.json()).toString())
            .commit()

        val shelf = MangaShelf(context)
        assertEquals(listOf(entry), shelf.entries.value)
        assertFalse(context.roomPreferences("fuyu_shelf").contains("entries"))
        assertEquals(listOf(entry), MangaShelf(context).entries.value)

        val isolatedContext = IsolatedContext(base)
        val isolatedShelf = MangaShelf(isolatedContext)
        assertTrue(isolatedShelf.entries.value.isEmpty())

        val repository = MangaRepository(context, networkEnabled = false)
        val backup = repository.backup.export(setOf(BackupGroup.LIBRARY))
        val exported = JSONObject(backup).getJSONObject("sections")
            .getJSONObject("fuyu_shelf").getString("entries").let(::JSONArray)
        assertEquals(1, exported.length())
        assertEquals(entry, ShelfEntry.from(exported.getJSONObject(0)))

        shelf.replaceAll(emptyList())
        repository.backup.restore(repository.backup.validate(backup))
        shelf.reload()
        assertEquals(listOf(entry), shelf.entries.value)
        assertEquals(listOf(entry), repository.shelf.entries.value)
        AppPreferences.clearScopedDataForTests(context)
        AppPreferences.clearScopedDataForTests(isolatedContext)
    }
}
