package dev.fuyu.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.fuyu.app.domain.library.CategoryId
import dev.fuyu.app.domain.library.CategoryState
import dev.fuyu.app.domain.library.MangaCategory

class FuyuDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION,
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE categories (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL CHECK (length(trim(name)) > 0),
                position INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX categories_position_idx ON categories(position, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("No data-preserving Fuyu database migration from version $oldVersion to $newVersion")
    }

    fun readCategoryState(): CategoryState {
        val categories = readableDatabase.query(
            "categories",
            arrayOf("id", "name", "position"),
            null,
            null,
            null,
            null,
            "position ASC, id ASC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        MangaCategory(
                            id = CategoryId(cursor.getString(0)),
                            name = cursor.getString(1),
                            position = cursor.getInt(2),
                        ),
                    )
                }
            }
        }
        return CategoryState(categories = categories).normalized()
    }

    fun insertCategory(category: MangaCategory) {
        val values = ContentValues().apply {
            put("id", category.id.value)
            put("name", category.name)
            put("position", category.position)
        }
        writableDatabase.insertOrThrow("categories", null, values)
    }

    fun renameCategory(id: CategoryId, name: String): Boolean {
        val values = ContentValues().apply { put("name", name) }
        return writableDatabase.update("categories", values, "id = ?", arrayOf(id.value)) == 1
    }

    fun deleteCategory(id: CategoryId): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val removed = db.delete("categories", "id = ?", arrayOf(id.value)) == 1
            if (removed) {
                val remaining = db.query(
                    "categories",
                    arrayOf("id"),
                    null,
                    null,
                    null,
                    null,
                    "position ASC, id ASC",
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) add(CategoryId(cursor.getString(0)))
                    }
                }
                writeOrder(db, remaining)
            }
            db.setTransactionSuccessful()
            return removed
        } finally {
            db.endTransaction()
        }
    }

    fun writeCategoryOrder(ids: List<CategoryId>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            writeOrder(db, ids)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun writeOrder(db: SQLiteDatabase, ids: List<CategoryId>) {
        ids.forEachIndexed { position, id ->
            val values = ContentValues().apply { put("position", position) }
            db.update("categories", values, "id = ?", arrayOf(id.value))
        }
    }

    private companion object {
        const val DATABASE_NAME = "fuyu.db"
        const val DATABASE_VERSION = 1
    }
}
