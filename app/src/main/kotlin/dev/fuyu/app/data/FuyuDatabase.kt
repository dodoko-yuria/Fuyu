// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(
    tableName = "app_preferences",
    primaryKeys = ["scope", "pref_key"],
    indices = [Index(value = ["scope"])],
)
internal data class PreferenceRow(
    val scope: String,
    @ColumnInfo(name = "pref_key") val key: String,
    @ColumnInfo(name = "value_type") val valueType: String,
    @ColumnInfo(name = "value") val value: String,
)

@Entity(tableName = "library_titles", primaryKeys = ["scope", "source_name", "manga_id"])
internal data class LibraryTitleRow(
    val scope: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    val url: String,
    @ColumnInfo(name = "public_url") val publicUrl: String,
    val title: String,
    val cover: String?,
    @ColumnInfo(name = "large_cover") val largeCover: String?,
    val authors: String,
    val favorite: Boolean,
    @ColumnInfo(name = "last_read") val lastRead: Long,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "chapter_count") val chapterCount: Int,
    @ColumnInfo(name = "publication_state") val publicationState: String?,
    @ColumnInfo(name = "content_rating") val contentRating: String?,
)

@Entity(
    tableName = "library_read_chapters",
    primaryKeys = ["scope", "source_name", "manga_id", "chapter_id"],
    foreignKeys = [
        ForeignKey(
            entity = LibraryTitleRow::class,
            parentColumns = ["scope", "source_name", "manga_id"],
            childColumns = ["scope", "source_name", "manga_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["scope", "source_name", "manga_id"])],
)
internal data class LibraryReadChapterRow(
    val scope: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "chapter_id") val chapterId: Long,
)

@Entity(tableName = "library_categories", primaryKeys = ["scope", "category_id"])
internal data class LibraryCategoryRow(
    val scope: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val name: String,
    val sort: String,
    val visible: Boolean,
    val tracking: Boolean,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
)

@Entity(
    tableName = "library_category_memberships",
    primaryKeys = ["scope", "manga_key", "category_id"],
    foreignKeys = [
        ForeignKey(
            entity = LibraryCategoryRow::class,
            parentColumns = ["scope", "category_id"],
            childColumns = ["scope", "category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["scope", "category_id"])],
)
internal data class LibraryCategoryMembershipRow(
    val scope: String,
    @ColumnInfo(name = "manga_key") val mangaKey: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
)

@Entity(
    tableName = "library_category_pins",
    primaryKeys = ["scope", "category_id", "manga_key"],
    foreignKeys = [
        ForeignKey(
            entity = LibraryCategoryRow::class,
            parentColumns = ["scope", "category_id"],
            childColumns = ["scope", "category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["scope", "category_id", "sort_order"])],
)
internal data class LibraryCategoryPinRow(
    val scope: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    @ColumnInfo(name = "manga_key") val mangaKey: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
)

@Entity(
    tableName = "manga_bookmarks",
    primaryKeys = ["scope", "bookmark_key"],
    indices = [Index(value = ["scope", "source_name", "manga_id", "chapter_id"])],
)
internal data class MangaBookmarkRow(
    val scope: String,
    @ColumnInfo(name = "bookmark_key") val bookmarkKey: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "chapter_id") val chapterId: Long,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String,
    @ColumnInfo(name = "page_id") val pageId: Long?,
    @ColumnInfo(name = "page_index") val pageIndex: Int?,
    val offset: Float,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "entry_json") val entryJson: String,
)

@Entity(
    tableName = "reading_stats",
    primaryKeys = ["scope", "day", "title_key"],
    indices = [Index(value = ["scope", "title_key"])],
)
internal data class ReadingStatRow(
    val scope: String,
    val day: String,
    @ColumnInfo(name = "title_key") val titleKey: String,
    val title: String,
    val millis: Long,
    val chapters: Int,
)

@Entity(
    tableName = "reading_completions",
    primaryKeys = ["scope", "title_key", "chapter_id"],
    indices = [Index(value = ["scope", "title_key"])],
)
internal data class ReadingCompletionRow(
    val scope: String,
    @ColumnInfo(name = "title_key") val titleKey: String,
    @ColumnInfo(name = "chapter_id") val chapterId: Long,
)

/** Keeps the legacy hashed identity while separating position records from application settings. */
@Entity(
    tableName = "reading_positions",
    primaryKeys = ["scope", "record_key"],
    indices = [Index(value = ["scope", "kind"])],
)
internal data class ReadingPositionRow(
    val scope: String,
    @ColumnInfo(name = "record_key") val recordKey: String,
    val kind: String,
    @ColumnInfo(name = "long_value") val longValue: Long?,
    @ColumnInfo(name = "int_value") val intValue: Int?,
    @ColumnInfo(name = "float_value") val floatValue: Float?,
)

@Entity(
    tableName = "manga_downloads",
    primaryKeys = ["scope", "download_key"],
    indices = [Index(value = ["scope", "source_name", "manga_id", "chapter_id"])],
)
internal data class MangaDownloadRow(
    val scope: String,
    @ColumnInfo(name = "download_key") val downloadKey: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "chapter_id") val chapterId: Long,
    @ColumnInfo(name = "chapter_url") val chapterUrl: String,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String,
    val pages: Int,
    val bytes: Long,
    val time: Long,
    @ColumnInfo(name = "external_folder") val externalFolder: String?,
    val format: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "entry_json") val entryJson: String,
)

@Entity(
    tableName = "download_history",
    primaryKeys = ["scope", "bucket", "record_key"],
    indices = [Index(value = ["scope", "bucket", "sort_order"])],
)
internal data class DownloadHistoryRow(
    val scope: String,
    val bucket: String,
    @ColumnInfo(name = "record_key") val recordKey: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "chapter_id") val chapterId: Long,
    val chapter: String,
    val status: String,
    val time: Long,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "entry_json") val entryJson: String,
)

@Entity(
    tableName = "manga_updates",
    primaryKeys = ["scope", "title_key"],
    indices = [Index(value = ["scope", "sort_order"])],
)
internal data class MangaUpdateRow(
    val scope: String,
    @ColumnInfo(name = "title_key") val titleKey: String,
    val count: Int,
    val time: Long,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
)

@Entity(
    tableName = "diagnostic_logs",
    primaryKeys = ["scope", "sort_order"],
    indices = [Index(value = ["scope", "time"])],
)
internal data class DiagnosticLogRow(
    val scope: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    val time: Long,
    val network: Boolean,
    val message: String,
    val level: String?,
    val subsystem: String,
)

@Entity(
    tableName = "crash_reports",
    primaryKeys = ["scope", "sort_order"],
)
internal data class CrashReportRow(
    val scope: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    val report: String,
)

internal data class LibraryTitleWithProgress(
    @Embedded val title: LibraryTitleRow,
    @ColumnInfo(name = "completed_chapter_id") val completedChapterId: Long?,
)

@Dao
internal interface PreferenceDao {
    @Query("SELECT * FROM app_preferences")
    suspend fun all(): List<PreferenceRow>

    @Query("SELECT value FROM app_preferences WHERE scope = :scope AND pref_key = :key LIMIT 1")
    suspend fun value(scope: String, key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<PreferenceRow>)

    @Query("DELETE FROM app_preferences WHERE scope = :scope")
    suspend fun deleteScope(scope: String)

    @Query("DELETE FROM app_preferences WHERE substr(scope, 1, length(:prefix)) = :prefix")
    suspend fun deleteScopePrefix(prefix: String)

    @Query("DELETE FROM app_preferences WHERE scope = :scope AND pref_key IN (:keys)")
    suspend fun deleteKeys(scope: String, keys: List<String>)
}

@Dao
internal interface LibraryDao {
    @Query(
        """
        SELECT library_titles.*, library_read_chapters.chapter_id AS completed_chapter_id
        FROM library_titles
        LEFT JOIN library_read_chapters
            ON library_titles.scope = library_read_chapters.scope
            AND library_titles.source_name = library_read_chapters.source_name
            AND library_titles.manga_id = library_read_chapters.manga_id
        WHERE library_titles.scope = :scope
        ORDER BY library_titles.source_name, library_titles.manga_id, library_read_chapters.chapter_id
        """,
    )
    suspend fun all(scope: String): List<LibraryTitleWithProgress>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTitle(row: LibraryTitleRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCompleted(rows: List<LibraryReadChapterRow>)

    @Query("DELETE FROM library_read_chapters WHERE scope = :scope AND source_name = :source AND manga_id = :mangaId")
    suspend fun deleteCompleted(scope: String, source: String, mangaId: Long)

    @Query("DELETE FROM library_titles WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun put(row: LibraryTitleRow, completed: List<LibraryReadChapterRow>) {
        putTitle(row)
        deleteCompleted(row.scope, row.sourceName, row.mangaId)
        if (completed.isNotEmpty()) putCompleted(completed)
    }

    @Transaction
    suspend fun replaceAll(scope: String, titles: List<LibraryTitleRow>, completed: List<LibraryReadChapterRow>) {
        deleteAll(scope)
        if (titles.isNotEmpty()) titles.forEach { putTitle(it) }
        if (completed.isNotEmpty()) putCompleted(completed)
    }
}

@Dao
internal interface CategoryDao {
    @Query("SELECT * FROM library_categories WHERE scope = :scope ORDER BY sort_order")
    suspend fun categories(scope: String): List<LibraryCategoryRow>

    @Query("SELECT * FROM library_category_memberships WHERE scope = :scope")
    suspend fun memberships(scope: String): List<LibraryCategoryMembershipRow>

    @Query("SELECT * FROM library_category_pins WHERE scope = :scope ORDER BY category_id, sort_order")
    suspend fun pins(scope: String): List<LibraryCategoryPinRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCategories(rows: List<LibraryCategoryRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMemberships(rows: List<LibraryCategoryMembershipRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPins(rows: List<LibraryCategoryPinRow>)

    @Query("DELETE FROM library_categories WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(
        scope: String,
        categories: List<LibraryCategoryRow>,
        memberships: List<LibraryCategoryMembershipRow>,
        pins: List<LibraryCategoryPinRow>,
    ) {
        deleteAll(scope)
        if (categories.isNotEmpty()) putCategories(categories)
        if (memberships.isNotEmpty()) putMemberships(memberships)
        if (pins.isNotEmpty()) putPins(pins)
    }
}

@Dao
internal interface BookmarkDao {
    @Query("SELECT * FROM manga_bookmarks WHERE scope = :scope ORDER BY sort_order")
    suspend fun all(scope: String): List<MangaBookmarkRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<MangaBookmarkRow>)

    @Query("DELETE FROM manga_bookmarks WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(scope: String, rows: List<MangaBookmarkRow>) {
        deleteAll(scope)
        if (rows.isNotEmpty()) put(rows)
    }
}

@Dao
internal interface ReadingStatsDao {
    @Query("SELECT * FROM reading_stats WHERE scope = :scope ORDER BY day, title_key")
    suspend fun stats(scope: String): List<ReadingStatRow>

    @Query("SELECT * FROM reading_completions WHERE scope = :scope")
    suspend fun completions(scope: String): List<ReadingCompletionRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putStats(rows: List<ReadingStatRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCompletions(rows: List<ReadingCompletionRow>)

    @Query("DELETE FROM reading_stats WHERE scope = :scope")
    suspend fun deleteStats(scope: String)

    @Query("DELETE FROM reading_completions WHERE scope = :scope")
    suspend fun deleteCompletions(scope: String)

    @Transaction
    suspend fun replace(
        scope: String,
        stats: List<ReadingStatRow>,
        completions: List<ReadingCompletionRow>,
    ) {
        deleteStats(scope)
        deleteCompletions(scope)
        if (stats.isNotEmpty()) putStats(stats)
        if (completions.isNotEmpty()) putCompletions(completions)
    }
}

@Dao
internal interface ReadingPositionDao {
    @Query("SELECT * FROM reading_positions WHERE scope = :scope AND record_key = :key LIMIT 1")
    suspend fun get(scope: String, key: String): ReadingPositionRow?

    @Query("SELECT * FROM reading_positions WHERE scope = :scope")
    suspend fun all(scope: String): List<ReadingPositionRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<ReadingPositionRow>)

    @Transaction
    suspend fun replace(scope: String, rows: List<ReadingPositionRow>) {
        deleteAll(scope)
        if (rows.isNotEmpty()) put(rows)
    }

    @Query("DELETE FROM reading_positions WHERE scope = :scope AND record_key IN (:keys)")
    suspend fun delete(scope: String, keys: List<String>)

    @Query("DELETE FROM reading_positions WHERE scope = :scope")
    suspend fun deleteAll(scope: String)
}

@Dao
internal interface MangaDownloadDao {
    @Query("SELECT * FROM manga_downloads WHERE scope = :scope ORDER BY sort_order")
    suspend fun all(scope: String): List<MangaDownloadRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<MangaDownloadRow>)

    @Query("DELETE FROM manga_downloads WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(scope: String, rows: List<MangaDownloadRow>) {
        deleteAll(scope)
        if (rows.isNotEmpty()) put(rows)
    }
}

@Dao
internal interface DownloadHistoryDao {
    @Query("SELECT * FROM download_history WHERE scope = :scope AND bucket = :bucket ORDER BY sort_order")
    suspend fun all(scope: String, bucket: String): List<DownloadHistoryRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<DownloadHistoryRow>)

    @Query("DELETE FROM download_history WHERE scope = :scope AND bucket = :bucket")
    suspend fun deleteBucket(scope: String, bucket: String)

    @Query("DELETE FROM download_history WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(scope: String, bucket: String, rows: List<DownloadHistoryRow>) {
        deleteBucket(scope, bucket)
        if (rows.isNotEmpty()) put(rows)
    }
}

@Dao
internal interface MangaUpdateDao {
    @Query("SELECT * FROM manga_updates WHERE scope = :scope ORDER BY sort_order")
    suspend fun all(scope: String): List<MangaUpdateRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<MangaUpdateRow>)

    @Query("DELETE FROM manga_updates WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(scope: String, rows: List<MangaUpdateRow>) {
        deleteAll(scope)
        if (rows.isNotEmpty()) put(rows)
    }
}

@Dao
internal interface DiagnosticLogDao {
    @Query("SELECT * FROM diagnostic_logs WHERE scope = :scope ORDER BY sort_order")
    suspend fun all(scope: String): List<DiagnosticLogRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<DiagnosticLogRow>)

    @Query("DELETE FROM diagnostic_logs WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(scope: String, rows: List<DiagnosticLogRow>) {
        deleteAll(scope)
        if (rows.isNotEmpty()) put(rows)
    }
}

@Dao
internal interface CrashReportDao {
    @Query("SELECT * FROM crash_reports WHERE scope = :scope ORDER BY sort_order")
    suspend fun all(scope: String): List<CrashReportRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<CrashReportRow>)

    @Query("DELETE FROM crash_reports WHERE scope = :scope")
    suspend fun deleteAll(scope: String)

    @Transaction
    suspend fun replace(scope: String, rows: List<CrashReportRow>) {
        deleteAll(scope)
        if (rows.isNotEmpty()) put(rows)
    }
}

@Database(
    entities = [
        PreferenceRow::class,
        LibraryTitleRow::class,
        LibraryReadChapterRow::class,
        LibraryCategoryRow::class,
        LibraryCategoryMembershipRow::class,
        LibraryCategoryPinRow::class,
        MangaBookmarkRow::class,
        ReadingStatRow::class,
        ReadingCompletionRow::class,
        ReadingPositionRow::class,
        MangaDownloadRow::class,
        DownloadHistoryRow::class,
        MangaUpdateRow::class,
        DiagnosticLogRow::class,
        CrashReportRow::class,
    ],
    version = 6,
    exportSchema = true,
)
internal abstract class FuyuDatabase : RoomDatabase() {
    abstract fun preferences(): PreferenceDao
    abstract fun library(): LibraryDao
    abstract fun categories(): CategoryDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun readingStats(): ReadingStatsDao
    abstract fun readingPositions(): ReadingPositionDao
    abstract fun mangaDownloads(): MangaDownloadDao
    abstract fun downloadHistory(): DownloadHistoryDao
    abstract fun mangaUpdates(): MangaUpdateDao
    abstract fun diagnosticLogs(): DiagnosticLogDao
    abstract fun crashReports(): CrashReportDao

    companion object {
        private val instances = mutableMapOf<String, FuyuDatabase>()

        fun get(context: Context, name: String = "fuyu.db"): FuyuDatabase = synchronized(instances) {
            instances[name] ?: Room.databaseBuilder(
                context.applicationContext,
                FuyuDatabase::class.java,
                name,
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build().also { instances[name] = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_titles` (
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
                        PRIMARY KEY(`source_name`, `manga_id`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_read_chapters` (
                        `source_name` TEXT NOT NULL,
                        `manga_id` INTEGER NOT NULL,
                        `chapter_id` INTEGER NOT NULL,
                        PRIMARY KEY(`source_name`, `manga_id`, `chapter_id`),
                        FOREIGN KEY(`source_name`, `manga_id`)
                            REFERENCES `library_titles`(`source_name`, `manga_id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_library_read_chapters_source_name_manga_id` " +
                        "ON `library_read_chapters` (`source_name`, `manga_id`)",
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_titles_new` (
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
                    """INSERT INTO `library_titles_new`
                        (`scope`, `source_name`, `manga_id`, `url`, `public_url`, `title`, `cover`,
                         `large_cover`, `authors`, `favorite`, `last_read`, `added_at`, `chapter_count`,
                         `publication_state`, `content_rating`)
                        SELECT '', `source_name`, `manga_id`, `url`, `public_url`, `title`, `cover`,
                               `large_cover`, `authors`, `favorite`, `last_read`, `added_at`, `chapter_count`,
                               `publication_state`, `content_rating`
                        FROM `library_titles`""".trimIndent(),
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_read_chapters_new` (
                        `scope` TEXT NOT NULL,
                        `source_name` TEXT NOT NULL,
                        `manga_id` INTEGER NOT NULL,
                        `chapter_id` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `source_name`, `manga_id`, `chapter_id`),
                        FOREIGN KEY(`scope`, `source_name`, `manga_id`)
                            REFERENCES `library_titles_new`(`scope`, `source_name`, `manga_id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent(),
                )
                db.execSQL(
                    """INSERT INTO `library_read_chapters_new`
                        (`scope`, `source_name`, `manga_id`, `chapter_id`)
                        SELECT '', `source_name`, `manga_id`, `chapter_id`
                        FROM `library_read_chapters`""".trimIndent(),
                )
                db.execSQL("DROP TABLE `library_read_chapters`")
                db.execSQL("DROP TABLE `library_titles`")
                db.execSQL("ALTER TABLE `library_titles_new` RENAME TO `library_titles`")
                db.execSQL("ALTER TABLE `library_read_chapters_new` RENAME TO `library_read_chapters`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_library_read_chapters_scope_source_name_manga_id` " +
                        "ON `library_read_chapters` (`scope`, `source_name`, `manga_id`)",
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_categories` (
                        `scope` TEXT NOT NULL,
                        `category_id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sort` TEXT NOT NULL,
                        `visible` INTEGER NOT NULL,
                        `tracking` INTEGER NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `category_id`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_category_memberships` (
                        `scope` TEXT NOT NULL,
                        `manga_key` TEXT NOT NULL,
                        `category_id` TEXT NOT NULL,
                        PRIMARY KEY(`scope`, `manga_key`, `category_id`),
                        FOREIGN KEY(`scope`, `category_id`)
                            REFERENCES `library_categories`(`scope`, `category_id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_library_category_memberships_scope_category_id` " +
                        "ON `library_category_memberships` (`scope`, `category_id`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `library_category_pins` (
                        `scope` TEXT NOT NULL,
                        `category_id` TEXT NOT NULL,
                        `manga_key` TEXT NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `category_id`, `manga_key`),
                        FOREIGN KEY(`scope`, `category_id`)
                            REFERENCES `library_categories`(`scope`, `category_id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_library_category_pins_scope_category_id_sort_order` " +
                        "ON `library_category_pins` (`scope`, `category_id`, `sort_order`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `manga_bookmarks` (
                        `scope` TEXT NOT NULL,
                        `bookmark_key` TEXT NOT NULL,
                        `source_name` TEXT NOT NULL,
                        `manga_id` INTEGER NOT NULL,
                        `chapter_id` INTEGER NOT NULL,
                        `chapter_title` TEXT NOT NULL,
                        `page_id` INTEGER,
                        `page_index` INTEGER,
                        `offset` REAL NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `entry_json` TEXT NOT NULL,
                        PRIMARY KEY(`scope`, `bookmark_key`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_manga_bookmarks_scope_source_name_manga_id_chapter_id` " +
                        "ON `manga_bookmarks` (`scope`, `source_name`, `manga_id`, `chapter_id`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `reading_stats` (
                        `scope` TEXT NOT NULL,
                        `day` TEXT NOT NULL,
                        `title_key` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `millis` INTEGER NOT NULL,
                        `chapters` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `day`, `title_key`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_stats_scope_title_key` " +
                        "ON `reading_stats` (`scope`, `title_key`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `reading_completions` (
                        `scope` TEXT NOT NULL,
                        `title_key` TEXT NOT NULL,
                        `chapter_id` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `title_key`, `chapter_id`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_completions_scope_title_key` " +
                        "ON `reading_completions` (`scope`, `title_key`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `reading_positions` (
                        `scope` TEXT NOT NULL,
                        `record_key` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `long_value` INTEGER,
                        `int_value` INTEGER,
                        `float_value` REAL,
                        PRIMARY KEY(`scope`, `record_key`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_positions_scope_kind` " +
                        "ON `reading_positions` (`scope`, `kind`)",
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `manga_downloads` (
                        `scope` TEXT NOT NULL,
                        `download_key` TEXT NOT NULL,
                        `source_name` TEXT NOT NULL,
                        `manga_id` INTEGER NOT NULL,
                        `chapter_id` INTEGER NOT NULL,
                        `chapter_url` TEXT NOT NULL,
                        `chapter_title` TEXT NOT NULL,
                        `pages` INTEGER NOT NULL,
                        `bytes` INTEGER NOT NULL,
                        `time` INTEGER NOT NULL,
                        `external_folder` TEXT,
                        `format` TEXT NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `entry_json` TEXT NOT NULL,
                        PRIMARY KEY(`scope`, `download_key`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_manga_downloads_scope_source_name_manga_id_chapter_id` " +
                        "ON `manga_downloads` (`scope`, `source_name`, `manga_id`, `chapter_id`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `download_history` (
                        `scope` TEXT NOT NULL,
                        `bucket` TEXT NOT NULL,
                        `record_key` TEXT NOT NULL,
                        `source_name` TEXT NOT NULL,
                        `manga_id` INTEGER NOT NULL,
                        `chapter_id` INTEGER NOT NULL,
                        `chapter` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `time` INTEGER NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `entry_json` TEXT NOT NULL,
                        PRIMARY KEY(`scope`, `bucket`, `record_key`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_download_history_scope_bucket_sort_order` " +
                        "ON `download_history` (`scope`, `bucket`, `sort_order`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `manga_updates` (
                        `scope` TEXT NOT NULL,
                        `title_key` TEXT NOT NULL,
                        `count` INTEGER NOT NULL,
                        `time` INTEGER NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        PRIMARY KEY(`scope`, `title_key`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_manga_updates_scope_sort_order` " +
                        "ON `manga_updates` (`scope`, `sort_order`)",
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `diagnostic_logs` (
                        `scope` TEXT NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `time` INTEGER NOT NULL,
                        `network` INTEGER NOT NULL,
                        `message` TEXT NOT NULL,
                        `level` TEXT,
                        `subsystem` TEXT NOT NULL,
                        PRIMARY KEY(`scope`, `sort_order`)
                    )""".trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_diagnostic_logs_scope_time` " +
                        "ON `diagnostic_logs` (`scope`, `time`)",
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `crash_reports` (
                        `scope` TEXT NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `report` TEXT NOT NULL,
                        PRIMARY KEY(`scope`, `sort_order`)
                    )""".trimIndent(),
                )
            }
        }
    }
}
