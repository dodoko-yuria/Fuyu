// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/** This test also runs against the installed 0.3.5 APK. It uses only the old on-disk format. */
@RunWith(AndroidJUnit4::class)
class LegacySeedTest {
    private fun key(vararg parts: Any): String {
        val hash = MessageDigest.getInstance("SHA-256")
        parts.forEach {
            val bytes = it.toString().toByteArray(Charsets.UTF_8)
            hash.update(ByteBuffer.allocate(4).putInt(bytes.size).array()); hash.update(bytes)
        }
        return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    @Test fun seedLegacy() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("upgradeCheck") == "true")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val source = "MANGADEX"
        val id = 987654321L
        val chapter = 123L
        val entry = JSONObject().put("source", source).put("id", id).put("url", "/upgrade")
            .put("publicUrl", "https://example.org/upgrade").put("title", "Upgrade fixture")
            .put("authors", JSONArray()).put("favorite", true).put("lastRead", 123456L)
            .put("addedAt", 123L).put("chapterCount", 1).put("completedChapters", JSONArray().put(chapter))
        val download = JSONObject().put("entry", entry).put("chapterId", chapter)
            .put("chapterUrl", "/upgrade/chapter").put("chapterTitle", "Chapter")
            .put("pages", 1).put("bytes", 100).put("time", 123456L)
        fun put(name: String, field: String, value: String) {
            assertTrue(ctx.getSharedPreferences(name, 0).edit().putString(field, value).commit())
        }
        put("fuyu_shelf", "entries", JSONArray().put(entry).toString())
        put("fuyu_bookmarks", "entries", JSONArray().put(JSONObject().put("entry", entry)
            .put("chapterId", chapter).put("chapterTitle", "Chapter")).toString())
        put("fuyu_downloads", "entries", JSONArray().put(download).toString())
        put("fuyu_reader_preferences", "settings", """{"volume":true,"speed":90,"skipRead":false}""")
        assertTrue(ctx.getSharedPreferences("fuyu_sources", 0).edit().putStringSet("pinned", setOf(source)).commit())
        assertTrue(ctx.getSharedPreferences("fuyu_search", 0).edit().putStringSet("sources", setOf(source)).commit())
        assertTrue(ctx.getSharedPreferences("fuyu_manga_positions", 0).edit()
            .putLong("last:${key(source, id)}", chapter).putInt("page:${key(source, id, chapter)}", 0)
            .putString("mode", "RTL").commit())
        val folder = File(ctx.filesDir, "fuyu_downloads/${key(source, id, chapter)}").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(32, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff336699.toInt())
        File(folder, "123.img").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        File(folder, "manifest.json").writeText(JSONObject().put("pages", JSONArray().put(
            JSONObject().put("id", 123).put("url", "/page").put("preview", JSONObject.NULL)))
            .put("chapters", JSONArray()).toString())
    }
}
