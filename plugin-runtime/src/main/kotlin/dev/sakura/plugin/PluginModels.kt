package dev.sakura.plugin

import org.json.JSONArray
import org.json.JSONObject

/** Запись из plugins.min.json (формат LNReader). */
data class PluginIndexEntry(
    val id: String, val name: String, val site: String, val lang: String,
    val version: String, val url: String, val iconUrl: String?,
) {
    fun toJson(): String = JSONObject().put("id", id).put("name", name).put("site", site).put("lang", lang)
        .put("version", version).put("url", url).put("iconUrl", iconUrl ?: JSONObject.NULL).toString()

    companion object {
        fun fromJson(o: JSONObject) = PluginIndexEntry(
            id = o.getString("id"), name = o.getString("name"), site = o.optString("site"),
            lang = o.optString("lang"), version = o.optString("version"), url = o.getString("url"),
            iconUrl = o.str("iconUrl"),
        )
        /** Битая запись индекса пропускается, а не роняет весь каталог. */
        fun parseList(json: String): List<PluginIndexEntry> =
            JSONArray(json).let { a ->
                (0 until a.length()).mapNotNull { i -> runCatching { fromJson(a.getJSONObject(i)) }.getOrNull() }
            }
    }
}

/** Метаданные, которые плагин отдаёт сам (id, site, filters, ...). */
data class PluginMeta(
    val id: String, val name: String, val icon: String?, val site: String, val version: String,
    /** Описание фильтров как есть (JSON-объект) — из него строится UI и значения по умолчанию. */
    val filters: JSONObject?, val hasResolveUrl: Boolean,
    /** Заголовки для загрузки картинок (imageRequestInit.headers у плагина). */
    val imageHeaders: Map<String, String> = emptyMap(),
    /** Настройки плагина (pluginSettings у LNReader): переключатели, текстовые поля, выбор из списка. */
    val settings: List<PluginSetting> = emptyList(),
)

/** Одна настройка плагина. type: Switch, Text или Select; значение хранится в storage плагина под этим же ключом. */
data class PluginSetting(
    val key: String, val label: String, val type: String,
    val defaultValue: String = "",
    /** Для Select: пары (подпись, значение). */
    val options: List<Pair<String, String>> = emptyList(),
)

data class NovelItem(val name: String, val path: String, val cover: String?)

data class ChapterItem(
    val name: String,
    val path: String,
    val releaseTime: String?,
    val chapterNumber: Double?,
    /** Команда переводчиков (поле scanlator у плагина); null — плагин такого не отдаёт. */
    val scanlator: String? = null,
)

enum class NovelStatus {
    Unknown, Ongoing, Completed, Licensed, PublishingFinished, Cancelled, OnHiatus, Inactive;
    companion object {
        fun parse(s: String?): NovelStatus = when (s?.replace(" ", "")?.lowercase()) {
            "ongoing" -> Ongoing; "completed" -> Completed; "licensed" -> Licensed
            "publishingfinished" -> PublishingFinished; "cancelled" -> Cancelled
            "onhiatus" -> OnHiatus; "inactive" -> Inactive; else -> Unknown
        }
    }
}

data class NovelDetails(
    val name: String, val path: String, val cover: String?, val summary: String?,
    val author: String?, val artist: String?, val genres: List<String>, val status: NovelStatus,
    val rating: Double?, val chapters: List<ChapterItem>,
    /** >1 у плагинов с постраничными главами: остальные страницы берутся через parsePage. */
    val totalPages: Int = 1,
)

/** null для отсутствующего/JSON-null/пустого значения (org.json иначе вернул бы строку "null"). */
internal fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }
