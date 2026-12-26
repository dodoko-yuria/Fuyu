package dev.sakura.plugin

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/**
 * Один плагин LNReader = один изолированный QuickJS-инстанс.
 * Вызовы сериализуются мьютексом (внутри плагина могут быть общие состояния).
 */
class JsPlugin private constructor(
    private val js: QuickJs,
    initialMeta: PluginMeta,
    private val code: String,
    private val sessionState: SessionState,
) : AutoCloseable, NovelSource {

    private val mutex = Mutex()
    @Volatile override var meta = initialMeta
        private set

    /**
     * Existing ViewModels may still hold this JsPlugin. Recreate the JS export inside the
     * same mutex rather than closing a runtime which another operation is about to use.
     */
    private class SessionState(
        private val pluginId: String,
        private val site: String?,
        private val storage: PluginStorage,
        private val validating: Boolean,
    ) {
        var snapshot: WebSession? = storage.webSession(pluginId, site)
            private set
        // Session-derived plugin values stay in memory, not in the exported plugin settings.
        private val transient = HashMap<String, String?>()
        var settingKeys: Set<String> = emptySet()

        fun refresh(): Boolean {
            val next = storage.webSession(pluginId, site)
            if (next == snapshot) return false
            snapshot = next
            transient.clear()
            return true
        }

        fun web(kind: String): String? = when (kind) {
            "local" -> snapshot?.local
            "session" -> snapshot?.session
            else -> null
        }

        private fun privateKey(key: String) =
            (pluginId == "RLIB" && key == "user") || key.contains("password", true) ||
                key.contains("token", true) || key.contains("cookie", true) || key.contains("secret", true)
        fun get(key: String): String? =
            if (transient.containsKey(key)) transient[key]
            else if (validating || pluginId == "RLIB" && key == "user") null
            else storage.get(pluginId, key)

        fun set(key: String, value: String?) {
            if (validating || privateKey(key) || (snapshot != null && key !in settingKeys)) transient[key] = value
            else storage.set(pluginId, key, value)
        }
    }

    private var reloadPending = false

    /** Значения фильтров по умолчанию: описание из плагина, где у каждого фильтра есть `value`. */
    fun defaultFilters(): JSONObject = JSONObject(meta.filters?.toString() ?: "{}")

    suspend fun popularNovels(page: Int, filters: JSONObject = defaultFilters(), showLatest: Boolean = false): List<NovelItem> {
        val opts = JSONObject().put("showLatestNovels", showLatest).put("filters", filters)
        return parseNovelList(call("popularNovels", JSONArray().put(page).put(opts)))
    }

    suspend fun searchNovels(query: String, page: Int = 1): List<NovelItem> =
        parseNovelList(call("searchNovels", JSONArray().put(query).put(page)))

    /** Optional Tadami LNReader extension; ordinary plugins do not need to implement it. */
    internal suspend fun relatedNovels(path: String): List<NovelItem>? = mutex.withLock {
        refreshSession()
        if (!js.evaluate<Boolean>("typeof globalThis.plugin.relatedNovels === 'function'")) return@withLock null
        val raw = evaluate("relatedNovels", JSONArray().put(path))
        if (raw == "null") emptyList() else parseNovelList(raw)
    }

    override suspend fun parseNovel(path: String): NovelDetails {
        val o = JSONObject(call("parseNovel", JSONArray().put(path)))
        return NovelDetails(
            name = o.str("name").orEmpty(), path = o.str("path") ?: path, cover = o.str("cover"),
            summary = o.str("summary"), author = o.str("author"), artist = o.str("artist"),
            genres = o.str("genres")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            status = NovelStatus.parse(o.str("status")), rating = o.optDouble("rating").takeUnless { it.isNaN() },
            chapters = parseChapters(o.optJSONArray("chapters")),
            totalPages = o.optInt("totalPages", 1).coerceAtLeast(1),
        )
    }

    /** Для плагинов с постраничным списком глав (parsePage есть примерно у 23 из 373). */
    override suspend fun parsePage(novelPath: String, page: String): List<ChapterItem> {
        val o = JSONObject(call("parsePage", JSONArray().put(novelPath).put(page)))
        return parseChapters(o.optJSONArray("chapters"))
    }

    /** HTML главы. Плагин вернул null/undefined -> пустая строка (org.json иначе дал бы строку "null"). */
    override suspend fun parseChapter(path: String): String =
        JSONArray("[" + call("parseChapter", JSONArray().put(ChapterIdentity.sourcePath(path))) + "]").let { if (it.isNull(0)) "" else it.getString(0) }

    /** Адрес для «открыть в браузере». */
    override suspend fun resolveUrl(path: String, isNovel: Boolean): String = mutex.withLock {
        refreshSession()
        if (meta.hasResolveUrl) JSONArray("[" + evaluate("resolveUrl", JSONArray().put(if (isNovel) path else ChapterIdentity.sourcePath(path)).put(isNovel)) + "]").getString(0)
        else meta.site.trimEnd('/') + "/" + (if (isNovel) path else ChapterIdentity.sourcePath(path)).trimStart('/')
    }

    private suspend fun call(method: String, args: JSONArray): String = mutex.withLock {
        refreshSession()
        evaluate(method, args)
    }

    private suspend fun refreshSession() {
        if (sessionState.refresh()) reloadPending = true
        if (reloadPending) {
            js.evaluate<Any?>("__loadPlugin(${JSONObject.quote(code)});")
            meta = readMetadata(js, meta.id, validate = false)
            sessionState.settingKeys = meta.settings.mapTo(hashSetOf()) { it.key }
            reloadPending = false
        }
    }

    internal suspend fun refreshMetadata() = mutex.withLock { refreshSession() }

    private suspend fun evaluate(method: String, args: JSONArray): String {
        val t0 = System.currentTimeMillis()
        try {
            val result = withTimeoutOrNull(70_000L) {
                js.evaluate<String>("await __call(${JSONObject.quote(method)}, ${JSONObject.quote(args.toString())})")
            } ?: throw java.io.IOException("Source operation timed out")
            return result.also {
                AppLog.d("plugin", "${meta.id}.$method: completed in ${System.currentTimeMillis() - t0} ms, response ${it.length} chars")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.w("plugin", "${meta.id}.$method: ${e.javaClass.simpleName}")
            throw e
        }
    }

    override fun close() = js.close()

    /** Закрывает инстанс, дождавшись текущего вызова: close() посреди evaluate рушит выполняющийся JS. */
    suspend fun shutdown() = mutex.withLock { js.close() }

    private fun parseNovelList(json: String): List<NovelItem> =
        JSONArray(json).let { a ->
            List(a.length()) { i ->
                a.getJSONObject(i).let { NovelItem(it.str("name").orEmpty(), it.getString("path"), it.str("cover")) }
            }
        }

    private fun parseChapters(a: JSONArray?): List<ChapterItem> =
        if (a == null) emptyList() else List(a.length()) { i ->
            a.getJSONObject(i).let {
                ChapterItem(it.str("name").orEmpty(), it.getString("path"), it.str("releaseTime"),
                    it.optDouble("chapterNumber").takeUnless { n -> n.isNaN() }, it.str("scanlator"))
            }
        }

    companion object {
        private fun parseSettings(o: JSONObject?): List<PluginSetting> =
            if (o == null) emptyList() else o.keys().asSequence().mapNotNull { k ->
                val s = o.optJSONObject(k) ?: return@mapNotNull null
                PluginSetting(
                    key = k, label = s.optString("label", k), type = s.optString("type", "Switch"),
                    defaultValue = if (s.isNull("value")) "" else s.optString("value"),
                    options = s.optJSONArray("options")?.let { a ->
                        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { it.optString("label") to it.optString("value") } }
                    }.orEmpty(),
                )
            }.toList()

        suspend fun create(
            pluginId: String, code: String, http: HttpBridge, storage: PluginStorage, assets: JsAssets,
            timeZoneId: String = TimeZone.getDefault().id,
            webSessionSite: String? = null,
            validate: Boolean = false,
        ): JsPlugin {
            val state = SessionState(pluginId, webSessionSite, storage, validate)
            val js = QuickJs.create(Dispatchers.Default).apply {
                evaluationTimeoutMillis = if (validate) 5_000L else 65_000L
                if (validate) memoryLimit = 64L * 1024 * 1024
            }
            val transport = http.clientForSource(webSessionSite)
            try {
                // нативные мосты — до загрузки bootstrap.js
                js.asyncFunction("__fetch") { args ->
                    check(!validate) { "Network is unavailable during source validation" }
                    http.execute(args[0] as String, args[1] as String, transport)
                }
                js.asyncFunction("__sleep") { args -> delay((args[0] as Number).toLong()); null }
                js.function("__storageGet") { args -> state.get(args[0] as String) }
                js.function("__storageSet") { args -> state.set(args[0] as String, args[1] as String?); null }
                js.function("__webStorageGet") { args -> state.web(args[0] as String) }
                js.function("__log") { args ->
                    val level = (args[0] as? String)?.takeIf { it in setOf("error", "warn", "debug", "trace", "info", "log") } ?: "log"
                    AppLog.d("plugin", "$pluginId emitted a console $level message")
                    null
                }

                js.evaluate<Any?>("globalThis.__timeZone = ${JSONObject.quote(timeZoneId)};")
                js.evaluate<Any?>(assets.libs)
                js.evaluate<Any?>(assets.bootstrap)
                js.evaluate<Any?>("__loadPlugin(${JSONObject.quote(code)});")

                val meta = readMetadata(js, pluginId, validate)
                state.settingKeys = meta.settings.mapTo(hashSetOf()) { it.key }
                return JsPlugin(js, meta, code, state)
            } catch (t: Throwable) {
                js.close(); throw t
            }
        }

        private suspend fun readMetadata(js: QuickJs, pluginId: String, validate: Boolean): PluginMeta {
            val m = JSONObject(js.evaluate<String>("__pluginMeta()"))
            if (validate) {
                require(m.get("id") is String && m.getString("id").isNotBlank()) { "Invalid source ID" }
                require(js.evaluate<Boolean>(
                    "['popularNovels','searchNovels','parseNovel','parseChapter'].every(k => typeof globalThis.plugin[k] === 'function')",
                )) { "Source lacks an LNReader method" }
            }
            return PluginMeta(
                id = m.getString("id"), name = m.str("name") ?: pluginId, icon = m.str("icon"),
                site = m.str("site").orEmpty(), version = m.str("version").orEmpty(),
                filters = m.optJSONObject("filters"), hasResolveUrl = m.optBoolean("hasResolveUrl"),
                imageHeaders = m.optJSONObject("imageRequestInit")?.optJSONObject("headers")?.let { h ->
                    h.keys().asSequence().associateWith { k -> h.optString(k) }
                }.orEmpty(),
                settings = parseSettings(m.optJSONObject("pluginSettings")),
            )
        }
    }
}
