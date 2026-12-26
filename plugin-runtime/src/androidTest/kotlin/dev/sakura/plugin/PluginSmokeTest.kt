package dev.sakura.plugin

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

/** Проверяет проводку без сети: require(cheerio/dayjs), нативный storage и вызов методов. */
class PluginSmokeTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun inlinePlugin() = runBlocking {
        val code = """
            const cheerio = require('cheerio'); const dayjs = require('dayjs');
            const { storage } = require('@libs/storage');
            exports.default = {
              id: 'smoke', name: 'Smoke', site: 'https://example.org', version: '1.0.0', filters: {},
              async popularNovels(page) { storage.set('k', page); return [{ name: 'N' + storage.get('k'), path: '/n', cover: undefined }]; },
              async searchNovels() { return []; },
              async parseNovel(p) { return { path: p, name: 'X', chapters: [{ name: dayjs(0).format('YYYY'), path: 'c1' }] }; },
              async parseChapter() { return cheerio.load('<p>hi <b>there</b></p>')('p').html(); },
            };
        """.trimIndent()
        val http = HttpBridge(OkHttpClient())
        val p = JsPlugin.create("smoke", code, http, PluginStorage(ctx), JsAssets(ctx))
        assertEquals("N3", p.popularNovels(3).single().name)
        assertEquals("c1", p.parseNovel("/n").chapters.single().path)
        assertEquals("hi <b>there</b>", p.parseChapter("c1"))
        p.close()
    }

    /** Регрессия: console.* у плагина, new Intl.DateTimeFormat() и parseChapter, вернувший undefined. */
    @Test fun consoleIntlAndEmptyChapter() = runBlocking {
        val code = """
            exports.default = {
              id: 'smoke2', name: 'Smoke2', site: 'https://example.org', version: '1.0.0', filters: {},
              async popularNovels() {
                console.error('boom', { a: 1 });
                return [{ name: new Intl.DateTimeFormat().resolvedOptions().timeZone, path: '/n' }];
              },
              async searchNovels() { return []; },
              async parseNovel(p) { return { path: p, name: 'X', chapters: [] }; },
              async parseChapter() { },
            };
        """.trimIndent()
        val http = HttpBridge(OkHttpClient())
        val p = JsPlugin.create("smoke2", code, http, PluginStorage(ctx), JsAssets(ctx), timeZoneId = "Europe/Moscow")
        assertEquals("Europe/Moscow", p.popularNovels(1).single().name)
        assertEquals("", p.parseChapter("c"))
        p.close()
    }

    /** Регрессия: одна битая запись индекса не должна ронять весь каталог. */
    @Test fun indexSkipsBrokenEntries() {
        val json = """[{"id":"a","name":"A","url":"https://x/a.js"},{"name":"no id"},{"id":"b","name":"B","url":"https://x/b.js"}]"""
        assertEquals(listOf("a", "b"), PluginIndexEntry.parseList(json).map { it.id })
    }
}
