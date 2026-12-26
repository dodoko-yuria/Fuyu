// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami


data class NovelTranslationStylePresetDescriptor(
    val id: NovelTranslationStylePreset,



    val promptDirective: String,
    val englishPromptDirective: String = promptDirective,
) {
    fun promptDirective(family: NovelTranslationPromptFamily): String {
        return when (family) {
            NovelTranslationPromptFamily.RUSSIAN -> promptDirective
            NovelTranslationPromptFamily.ENGLISH -> englishPromptDirective
        }
    }
}

object NovelTranslationStylePresets {
    val all: List<NovelTranslationStylePresetDescriptor> = listOf(
        NovelTranslationStylePresetDescriptor(
            id = NovelTranslationStylePreset.PROFESSIONAL,



            promptDirective =
            "STYLE PRESET: PROFESSIONAL.\n" +
                "Use neutral professional literary Russian.\n" +
                "Avoid slang, vulgarity, and over-stylization unless explicitly present in source.",
            englishPromptDirective =
            "STYLE PRESET: PROFESSIONAL.\n" +
                "Use neutral professional literary English.\n" +
                "Avoid slang, vulgarity, and over-stylization unless explicitly present in source.",
        ),
        NovelTranslationStylePresetDescriptor(
            id = NovelTranslationStylePreset.LITERARY,



            promptDirective =
            "STYLE PRESET: LITERARY.\n" +
                "Favor elegant prose, richer imagery, and expressive but natural syntax.\n" +
                "Keep dialogue believable and avoid pretentious wording.",
            englishPromptDirective =
            "STYLE PRESET: LITERARY.\n" +
                "Favor elegant prose, richer imagery, and expressive but natural syntax.\n" +
                "Keep dialogue believable and avoid pretentious wording.",
        ),
        NovelTranslationStylePresetDescriptor(
            id = NovelTranslationStylePreset.CONVERSATIONAL,



            promptDirective =
            "STYLE PRESET: CONVERSATIONAL.\n" +
                "Prioritize natural spoken Russian in dialogue.\n" +
                "Allow mild colloquial phrasing while keeping narration coherent and readable.",
            englishPromptDirective =
            "STYLE PRESET: CONVERSATIONAL.\n" +
                "Prioritize natural spoken English in dialogue.\n" +
                "Allow mild colloquial phrasing while keeping narration coherent and readable.",
        ),
        NovelTranslationStylePresetDescriptor(
            id = NovelTranslationStylePreset.VULGAR_18,
            promptDirective = "Preserve the original colloquial register and profanity. Do not add content.",
        ),
        NovelTranslationStylePresetDescriptor(
            id = NovelTranslationStylePreset.MINIMAL,



            promptDirective =
            "STYLE PRESET: MINIMAL.\n" +
                "Use concise, clear Russian.\n" +
                "Reduce decorative phrasing and keep meaning straightforward.",
            englishPromptDirective =
            "STYLE PRESET: MINIMAL.\n" +
                "Use concise, clear English.\n" +
                "Reduce decorative phrasing and keep meaning straightforward.",
        ),
    )

    fun byId(id: NovelTranslationStylePreset): NovelTranslationStylePresetDescriptor {
        return all.firstOrNull { it.id == id } ?: all.first()
    }

    fun promptDirective(
        id: NovelTranslationStylePreset,
        family: NovelTranslationPromptFamily = NovelTranslationPromptFamily.RUSSIAN,
    ): String {
        return byId(id).promptDirective(family)
    }
}
