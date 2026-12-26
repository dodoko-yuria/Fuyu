package dev.sakura.app.ui.plugins

import dev.sakura.plugin.PluginIndexEntry

/** Название языка источника без невидимых RTL-меток (у арабского они есть). */
fun PluginIndexEntry.langName(): String =
    lang.replace("\u200e", "").replace("\u200f", "").trim().ifEmpty { "Другие" }

/** Русский и английский выше остальных, дальше по алфавиту. */
fun langRank(name: String): Int = when (name) {
    "Русский" -> 0
    "English" -> 1
    else -> 2
}

/** Display only: keep stored filters and grouping keys stable across locale changes. */
fun displayLang(name: String): String = when (name) {
    "Другие" -> dev.sakura.app.uiText(dev.sakura.app.R.string.source_other_languages)
    "Локальные" -> dev.sakura.app.uiText(dev.sakura.app.R.string.source_local_languages)
    else -> name
}
