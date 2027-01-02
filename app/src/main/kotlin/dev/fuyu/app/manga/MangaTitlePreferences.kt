// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter

/** Chapter filters and reader display preferences are independent for each source and title. */
internal data class TitlePreferences(
    val read: Int = 0,
    val downloaded: Int = 0,
    val bookmarked: Int = 0,
    val branch: String? = null,
    val translator: String? = null,
    val readerMode: String? = null,
    val crop: Boolean? = null,
    val display: ReaderDisplay = ReaderDisplay(),
    val chapterGrid: Boolean = false,
)

/** Legacy per-title `reverse` fields are intentionally not read or written. */
internal class GlobalChapterSortPreferences(context: Context) {
    private val prefs = context.roomPreferences("fuyu_reader_preferences")

    fun newestFirst(): Boolean = prefs.getBoolean(KEY_NEWEST_FIRST, true)

    fun setNewestFirst(value: Boolean) {
        check(prefs.edit().putBoolean(KEY_NEWEST_FIRST, value).commit()) {
            "Could not save global chapter sort"
        }
    }

    companion object {
        internal const val KEY_NEWEST_FIRST = "chapterSortNewestFirst"
    }
}

internal fun orderedChapters(chapters: List<MangaChapter>, newestFirst: Boolean): List<MangaChapter> =
    if (newestFirst) chapters.asReversed() else chapters

/** Width is measured in dp, with extra room for larger text. */
internal fun chapterGridSpan(widthDp: Int, fontScale: Float): Int =
    ((widthDp - 24) / (112 * fontScale.coerceIn(0.85f, 2f)).toInt()).coerceIn(1, 6)

internal fun selectedTranslationBranch(chapters: List<MangaChapter>, branch: String, translator: String?, multiple: Boolean) =
    chapters.filter { chapterBranch(it) == branch && (!multiple || chapterTranslator(it) == translator) }
        .distinctBy { it.id }

internal fun chapterBranch(chapter: MangaChapter) = chapter.branch?.trim().orEmpty()
internal fun chapterTranslator(chapter: MangaChapter) = chapter.scanlator?.trim().orEmpty()

internal fun translatorCounts(chapters: List<MangaChapter>): List<Pair<String, Int>> =
    chapters.groupingBy(::chapterTranslator).eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
        .map { it.key to it.value }

/** A stale position or a position from another selected translation cannot be resumed here. */
internal fun resumeChapter(
    chapters: List<MangaChapter>, position: MangaPosition?, branch: String, translator: String?, multipleTranslators: Boolean,
): MangaChapter? = position?.let { saved ->
    chapters.firstOrNull {
        it.id == saved.chapterId && chapterBranch(it) == branch &&
            (!multipleTranslators || chapterTranslator(it) == translator)
    }
}

internal fun chapterSequence(chapters: List<MangaChapter>, chapter: MangaChapter): List<MangaChapter> {
    val branch = chapters.filter { chapterBranch(it) == chapterBranch(chapter) }
    return if (translatorCounts(branch).size > 1) branch.filter { chapterTranslator(it) == chapterTranslator(chapter) } else branch
}

internal data class ChapterNeighbors(val previous: MangaChapter?, val next: MangaChapter?)

/** Find both neighbours in the same branch and translation in one pass. */
internal fun chapterNeighbors(chapters: List<MangaChapter>, chapter: MangaChapter): ChapterNeighbors {
    val branch = chapterBranch(chapter)
    val translator = chapterTranslator(chapter)
    var previous: MangaChapter? = null
    var found = false
    for (candidate in chapters) {
        if (chapterBranch(candidate) != branch || chapterTranslator(candidate) != translator) continue
        if (found) return ChapterNeighbors(previous, candidate)
        if (candidate.id == chapter.id) found = true else previous = candidate
    }
    return if (found) ChapterNeighbors(previous, null) else ChapterNeighbors(null, null)
}

internal class MangaTitlePreferences(context: Context) {
    private val prefs = context.roomPreferences("fuyu_title_preferences")
    fun copyIfAbsent(from: Manga, to: Manga) {
        if (prefs.contains(mangaKey(from.source.name, from.id)) && !prefs.contains(mangaKey(to.source.name, to.id))) {
            save(to.source.name, to.id, get(from.source.name, from.id).copy(branch = null, translator = null))
        }
    }

    fun get(source: String, id: Long): TitlePreferences {
        val raw = prefs.getString(mangaKey(source, id), null) ?: return TitlePreferences()
        return runCatching {
            val obj = JSONObject(raw)
            TitlePreferences(
                read = obj.optInt("read").coerceIn(0, 2),
                downloaded = obj.optInt("downloaded").coerceIn(0, 2),
                bookmarked = obj.optInt("bookmarked").coerceIn(0, 2),
                branch = if (obj.has("branch")) obj.getString("branch") else null,
                translator = if (obj.has("translator")) obj.getString("translator") else null,
                readerMode = obj.optString("readerMode").takeIf { value -> value == "AUTO" || MangaReaderMode.entries.any { it.name == value } },
                crop = if (obj.has("crop")) obj.getBoolean("crop") else null,
                display = ReaderDisplay(obj.optInt("gap", 0).coerceIn(0, 48),
                    ReaderFit.entries.find { it.name == obj.optString("fit") } ?: ReaderFit.FIT,
                    obj.optDouble("maxZoom", 4.0).toFloat().coerceIn(1f, 6f),
                    obj.optDouble("readerBrightness", 0.0).toFloat().coerceIn(-1f, 1f),
                    obj.optDouble("contrast", 1.0).toFloat().coerceIn(.5f, 2f),
                    obj.optDouble("saturation", 1.0).toFloat().coerceIn(0f, 2f), obj.optBoolean("inverted"), obj.optBoolean("economy")),
                chapterGrid = obj.optBoolean("chapterGrid"),
            )
        }.getOrDefault(TitlePreferences())
    }

    fun save(source: String, id: Long, value: TitlePreferences) {
        val obj = JSONObject().put("read", value.read.coerceIn(0, 2))
            .put("downloaded", value.downloaded.coerceIn(0, 2)).put("bookmarked", value.bookmarked.coerceIn(0, 2))
        value.branch?.let { obj.put("branch", it) }
        value.translator?.let { obj.put("translator", it) }
        value.readerMode?.let { obj.put("readerMode", it) }
        value.crop?.let { obj.put("crop", it) }
        obj.put("chapterGrid", value.chapterGrid)
        obj.put("gap", value.display.gap).put("fit", value.display.fit.name).put("maxZoom", value.display.maxZoom)
            .put("readerBrightness", value.display.brightness).put("contrast", value.display.contrast)
            .put("saturation", value.display.saturation).put("inverted", value.display.inverted).put("economy", value.display.economy)
        prefs.edit().putString(mangaKey(source, id), obj.toString()).apply()
    }
}
