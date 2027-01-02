// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.*
import org.koitharu.kotatsu.parsers.model.MangaState as ParserMangaState
import java.util.Locale

internal data class CatalogPreferences(
    val order: String? = null,
    val tags: Set<String> = emptySet(), val excludedTags: Set<String> = emptySet(),
    val states: Set<String> = emptySet(), val ratings: Set<String> = emptySet(),
    val types: Set<String> = emptySet(), val demographics: Set<String> = emptySet(),
    val locale: String? = null, val year: Int = 0, val author: String = "",
) {
    fun filter(source: MangaSource, query: String, useFilters: Boolean): MangaListFilter {
        if (!useFilters) return MangaListFilter(query = query.trim().ifEmpty { null })
        return MangaListFilter(
            query = query.trim().ifEmpty { null },
            tags = tags.mapTo(hashSetOf()) { MangaTag(it, it, source) },
            tagsExclude = excludedTags.mapTo(hashSetOf()) { MangaTag(it, it, source) },
            states = ParserMangaState.entries.filterTo(hashSetOf()) { it.name in states },
            contentRating = ContentRating.entries.filterTo(hashSetOf()) { it.name in ratings },
            types = ContentType.entries.filterTo(hashSetOf()) { it.name in types },
            demographics = Demographic.entries.filterTo(hashSetOf()) { it.name in demographics },
            locale = locale?.let(Locale::forLanguageTag),
            year = year, author = author.trim().ifEmpty { null },
        )
    }
}

internal class MangaCatalogPreferences(context: Context) {
    private val prefs = context.roomPreferences("fuyu_catalog_preferences")
    fun get(source: String): CatalogPreferences = runCatching {
        val o = JSONObject(prefs.getString(source, "{}") ?: "{}")
        fun set(key: String): Set<String> = o.optJSONArray(key)?.let { a -> (0 until a.length()).mapTo(hashSetOf()) { a.getString(it) } }.orEmpty()
        CatalogPreferences(o.optString("order").ifBlank { null }, set("tags"), set("excludedTags"), set("states"),
            set("ratings"), set("types"), set("demographics"), o.optString("locale").ifBlank { null },
            o.optInt("year"), o.optString("author"))
    }.getOrDefault(CatalogPreferences())

    fun save(source: String, p: CatalogPreferences) {
        val o = JSONObject().put("order", p.order).put("tags", JSONArray(p.tags.toList()))
            .put("excludedTags", JSONArray(p.excludedTags.toList())).put("states", JSONArray(p.states.toList()))
            .put("ratings", JSONArray(p.ratings.toList())).put("types", JSONArray(p.types.toList()))
            .put("demographics", JSONArray(p.demographics.toList())).put("locale", p.locale)
            .put("year", p.year).put("author", p.author)
        prefs.edit().putString(source, o.toString()).apply()
    }
}
