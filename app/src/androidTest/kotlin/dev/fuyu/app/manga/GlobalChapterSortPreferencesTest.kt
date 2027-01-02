// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ScopedRoomPreferencesContext
import dev.fuyu.app.data.roomPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GlobalChapterSortPreferencesTest {
    private class IsolatedContext(base: Context) : ContextWrapper(base), ScopedRoomPreferencesContext {
        override val roomPreferencePrefix = "chapter-sort-test-${UUID.randomUUID()}:"
        override fun getApplicationContext(): Context = this
    }

    @Test
    fun globalDirectionIgnoresLegacyPerTitleValuesAndOtherTitleSettings() {
        val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            val sourceA = "SOURCE_A"
            val sourceB = "SOURCE_B"
            val titleA = mangaKey(sourceA, 101L)
            val titleB = mangaKey(sourceB, 202L)
            val preferences = context.roomPreferences("fuyu_title_preferences")
            preferences.edit()
                .putString(titleA, """{"reverse":false,"read":1}""")
                .putString(titleB, """{"reverse":true,"read":2,"downloaded":1}""")
                .commit()

            val titles = MangaTitlePreferences(context)
            val globalSort = GlobalChapterSortPreferences(context)
            assertTrue(globalSort.newestFirst())
            assertEquals(1, titles.get(sourceA, 101L).read)
            assertEquals(2, titles.get(sourceB, 202L).read)
            assertEquals(1, titles.get(sourceB, 202L).downloaded)

            globalSort.setNewestFirst(false)
            assertFalse(GlobalChapterSortPreferences(context).newestFirst())
            titles.save(sourceA, 101L, titles.get(sourceA, 101L).copy(read = 0))
            assertFalse(globalSort.newestFirst())
            assertEquals(2, titles.get(sourceB, 202L).read)
            assertFalse(JSONObject(requireNotNull(preferences.getString(titleA, null))).has("reverse"))

            MangaReaderPreferences(context).save(ReaderPreferences(awake = true))
            assertFalse(globalSort.newestFirst())
            assertTrue(AppPreferences.awaitWrites())
            val row = runBlocking(Dispatchers.IO) {
                AppPreferences.database(context).preferences().all().single {
                    it.scope == context.roomPreferencePrefix + "fuyu_reader_preferences" &&
                        it.key == GlobalChapterSortPreferences.KEY_NEWEST_FIRST
                }
            }
            assertEquals("false", row.value)
        } finally {
            AppPreferences.clearScopedDataForTests(context)
        }
    }

    @Test
    fun globalDirectionUsesExistingBackupSectionAndLegacyBackupsKeepIt() {
        val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            val repository = MangaRepository(context, networkEnabled = false)
            val sort = repository.chapterSortPreferences
            sort.setNewestFirst(false)

            val backup = repository.backup.export(setOf(BackupGroup.SETTINGS))
            val exported = JSONObject(backup)
                .getJSONObject("sections").getJSONObject("fuyu_reader_preferences")
            assertFalse(exported.getBoolean(GlobalChapterSortPreferences.KEY_NEWEST_FIRST))

            sort.setNewestFirst(true)
            repository.backup.restore(repository.backup.validate(backup))
            assertFalse(sort.newestFirst())

            val previousVersionBackup = JSONObject()
                .put("format", 2)
                .put("sections", JSONObject().put("fuyu_reader_preferences", JSONObject().put("settings", "{}")))
                .toString()
            repository.backup.restore(repository.backup.validate(previousVersionBackup))
            assertFalse(sort.newestFirst())
        } finally {
            AppPreferences.clearScopedDataForTests(context)
        }
    }
}
