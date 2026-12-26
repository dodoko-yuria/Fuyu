// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami


enum class NovelTranslationPromptFamily {
    RUSSIAN,
    ENGLISH,
}

internal fun resolveNovelTranslationPromptFamily(targetLang: String?): NovelTranslationPromptFamily {
    val normalized = normalizeNovelLang(targetLang)
    val rootLang = normalized.substringBefore('-').lowercase()
    return if (rootLang == "ru") {
        NovelTranslationPromptFamily.RUSSIAN
    } else {
        NovelTranslationPromptFamily.ENGLISH
    }
}
