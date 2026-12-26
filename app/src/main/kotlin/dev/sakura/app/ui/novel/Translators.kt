package dev.sakura.app.ui.novel

import dev.sakura.plugin.ChapterItem

/** Команда переводчиков и число её глав. */
data class Translator(val name: String, val count: Int)

/** Переводчики романа, у кого больше глав — выше. Пусто, если плагин не отдаёт scanlator. */
fun translatorsOf(chapters: List<ChapterItem>): List<Translator> =
    chapters.map { it.scanlator.orEmpty() }
        .groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }
        .map { Translator(it.key, it.value) }

/** Сохранённый выбор, если он ещё актуален, иначе переводчик с наибольшим числом глав. */
fun pickTranslator(list: List<Translator>, saved: String?): String? =
    saved?.takeIf { s -> list.any { it.name == s } } ?: list.firstOrNull()?.name

/** Главы выбранного перевода. Чипы показываются от двух переводчиков; при одном (или без данных) фильтра нет. */
fun visibleChapters(chapters: List<ChapterItem>, translators: List<Translator>, selected: String?): List<ChapterItem> =
    if (translators.size >= 2 && selected != null) chapters.filter { it.scanlator.orEmpty() == selected } else chapters

/** «742 главы», «1 глава», «5 глав». */
fun chaptersWord(n: Int): String {
    return dev.sakura.app.UiLanguage.quantity(dev.sakura.app.R.plurals.chapter_count, n, n)
}

fun translatorLabel(name: String): String = name.ifBlank { dev.sakura.app.uiText(dev.sakura.app.R.string.branch_unnamed) }
