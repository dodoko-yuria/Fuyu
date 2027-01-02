// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FuyuDatabaseMigrationTest {
    @Test
    fun versionThreeDatabaseMigratesToCurrentSchemaWithoutDroppingLibrary() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "fuyu-migration-${UUID.randomUUID()}.db"
        context.deleteDatabase(name)
        val oldDatabase = context.openOrCreateDatabase(name, android.content.Context.MODE_PRIVATE, null)
        try {
            val db = oldDatabase
            db.execSQL(
                """CREATE TABLE `app_preferences` (
                    `scope` TEXT NOT NULL,
                    `pref_key` TEXT NOT NULL,
                    `value_type` TEXT NOT NULL,
                    `value` TEXT NOT NULL,
                    PRIMARY KEY(`scope`, `pref_key`)
                )""".trimIndent(),
            )
            db.execSQL("CREATE INDEX `index_app_preferences_scope` ON `app_preferences` (`scope`)")
            db.execSQL(
                """CREATE TABLE `library_titles` (
                    `scope` TEXT NOT NULL,
                    `source_name` TEXT NOT NULL,
                    `manga_id` INTEGER NOT NULL,
                    `url` TEXT NOT NULL,
                    `public_url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `cover` TEXT,
                    `large_cover` TEXT,
                    `authors` TEXT NOT NULL,
                    `favorite` INTEGER NOT NULL,
                    `last_read` INTEGER NOT NULL,
                    `added_at` INTEGER NOT NULL,
                    `chapter_count` INTEGER NOT NULL,
                    `publication_state` TEXT,
                    `content_rating` TEXT,
                    PRIMARY KEY(`scope`, `source_name`, `manga_id`)
                )""".trimIndent(),
            )
            db.execSQL(
                """CREATE TABLE `library_read_chapters` (
                    `scope` TEXT NOT NULL,
                    `source_name` TEXT NOT NULL,
                    `manga_id` INTEGER NOT NULL,
                    `chapter_id` INTEGER NOT NULL,
                    PRIMARY KEY(`scope`, `source_name`, `manga_id`, `chapter_id`),
                    FOREIGN KEY(`scope`, `source_name`, `manga_id`)
                        REFERENCES `library_titles`(`scope`, `source_name`, `manga_id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                )""".trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX `index_library_read_chapters_scope_source_name_manga_id` " +
                    "ON `library_read_chapters` (`scope`, `source_name`, `manga_id`)",
            )
            db.execSQL(
                """INSERT INTO `library_titles`
                    (`scope`, `source_name`, `manga_id`, `url`, `public_url`, `title`, `cover`, `large_cover`,
                     `authors`, `favorite`, `last_read`, `added_at`, `chapter_count`, `publication_state`, `content_rating`)
                    VALUES ('migration-test:', 'MANGADEX', 88, '/fixture', 'https://example.org/fixture',
                            'Migration fixture', NULL, NULL, '[]', 1, 123, 456, 2, NULL, NULL)""".trimIndent(),
            )
            db.execSQL(
                "INSERT INTO `library_read_chapters` (`scope`, `source_name`, `manga_id`, `chapter_id`) " +
                    "VALUES ('migration-test:', 'MANGADEX', 88, 1234)",
            )
            db.version = 3
        } finally {
            oldDatabase.close()
        }

        val database = FuyuDatabase.get(context, name)
        try {
            val titles = runBlocking(Dispatchers.IO) { database.library().all("migration-test:") }
            assertEquals(1, titles.size)
            assertEquals("Migration fixture", titles.single().title.title)
            assertEquals(listOf(1234L), titles.single().completed.map { it.chapterId })
            assertEquals(emptyList<LibraryCategoryRow>(), runBlocking(Dispatchers.IO) {
                database.categories().categories("migration-test:")
            })
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
}
