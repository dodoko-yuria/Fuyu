// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami


data class GeminiPromptModifier(
    val id: String,


    val prompt: String,
    val englishPrompt: String = prompt,
) {
    fun promptFor(family: NovelTranslationPromptFamily): String {
        return when (family) {
            NovelTranslationPromptFamily.RUSSIAN -> prompt
            NovelTranslationPromptFamily.ENGLISH -> englishPrompt
        }
    }
}

object GeminiPromptModifiers {
    val all: List<GeminiPromptModifier> = listOf(
        GeminiPromptModifier(
            id = "xianxia",


            prompt = """
                ### XIANXIA/CULTIVATION DIRECTIVE
                This is a Chinese cultivation novel. Use established Russian xianxia terminology:
                - Cultivation -> Культивация, Совершенствование
                - Qi -> Ци
                - Dantian -> Даньтянь
                - Meridians -> Меридианы
                - Foundation Establishment -> Становление Основы
                - Core Formation -> Формирование Ядра
                - Nascent Soul -> Юань Ин / Зарождение Души
                - Immortal -> Бессмертный
                - Heavenly Tribulation -> Небесная Кара / Небесное Испытание
                - Dao -> Дао, Путь
                - Spirit Stones -> Духовные Камни
                - Sect -> Секта
                - Elder -> Старейшина
                - Patriarch -> Патриарх
                - Keep Chinese names in pinyin transliteration
            """.trimIndent(),
            englishPrompt = """
                ### XIANXIA/CULTIVATION DIRECTIVE
                This is a Chinese cultivation novel. Use established English xianxia terminology:
                - Cultivation -> Cultivation
                - Qi -> Qi
                - Dantian -> Dantian
                - Meridians -> Meridians
                - Foundation Establishment -> Foundation Establishment
                - Core Formation -> Core Formation
                - Nascent Soul -> Nascent Soul
                - Immortal -> Immortal
                - Heavenly Tribulation -> Heavenly Tribulation
                - Dao -> Dao, Path
                - Spirit Stones -> Spirit Stones
                - Sect -> Sect
                - Elder -> Elder
                - Patriarch -> Patriarch
                - Keep Chinese names in pinyin transliteration
            """.trimIndent(),
        ),
        GeminiPromptModifier(
            id = "comedy",


            prompt = """
                ### COMEDY/PARODY DIRECTIVE
                This is a comedy/parody novel. Prioritize HUMOR over literal accuracy:
                - Exaggerate comedic timing with punctuation and line breaks
                - Use modern Russian internet slang and memes where fitting
                - Translate jokes to culturally equivalent Russian humor
                - Add comedic particles (ну, блин, типа, короче) liberally
                - Physical comedy should sound absurd and dynamic
                - Tsukkomi/boke dynamics should feel natural in Russian
            """.trimIndent(),
            englishPrompt = """
                ### COMEDY/PARODY DIRECTIVE
                This is a comedy/parody novel. Prioritize HUMOR over literal accuracy:
                - Exaggerate comedic timing with punctuation and line breaks
                - Use modern English internet slang and memes where fitting
                - Translate jokes to culturally equivalent English humor
                - Add comedic particles and interjections liberally
                - Physical comedy should sound absurd and dynamic
                - Tsukkomi/boke dynamics should feel natural in English
            """.trimIndent(),
        ),
        GeminiPromptModifier(
            id = "dark",


            prompt = """
                ### DARK FANTASY DIRECTIVE
                This is a dark/grimdark fantasy. Embrace the bleakness:
                - Use harsh, gritty vocabulary
                - Violence should feel visceral and impactful
                - Moral ambiguity should be preserved in dialogue
                - Avoid softening character cruelty or world darkness
                - Despair and hopelessness should resonate in word choice
                - Gore descriptions should be detailed when present
            """.trimIndent(),
            englishPrompt = """
                ### DARK FANTASY DIRECTIVE
                This is a dark/grimdark fantasy. Embrace the bleakness:
                - Use harsh, gritty vocabulary
                - Violence should feel visceral and impactful
                - Moral ambiguity should be preserved in dialogue
                - Avoid softening character cruelty or world darkness
                - Despair and hopelessness should resonate in word choice
                - Gore descriptions should be detailed when present
            """.trimIndent(),
        ),
        GeminiPromptModifier(
            id = "litrpg",


            prompt = """
                ### LITRPG DIRECTIVE
                This is a LitRPG/GameLit novel. Use established gaming terminology:
                - Skill -> Навык
                - Level -> Уровень
                - Stats -> Характеристики (СИЛ, ЛОВ, ИНТ, ВЫН)
                - Dungeon -> Подземелье
                - Party -> Группа/Пати
                - HP/MP -> ОЗ/МП or just HP/MP
                - Quest -> Квест
                - Boss -> Босс
                - Loot -> Лут
                - Drop -> Дроп
                - Buff/Debuff -> Бафф/Дебафф
                - Aggro -> Аггро
                - Tank/DPS/Healer -> Танк/ДД/Хил
                - Keep system messages/notifications in their original format style
                - Stat windows should maintain visual structure
            """.trimIndent(),
            englishPrompt = """
                ### LITRPG DIRECTIVE
                This is a LitRPG/GameLit novel. Use established gaming terminology:
                - Skill -> Skill
                - Level -> Level
                - Stats -> Stats (STR, AGI, INT, VIT)
                - Dungeon -> Dungeon
                - Party -> Party
                - HP/MP -> HP/MP or keep as HP/MP
                - Quest -> Quest
                - Boss -> Boss
                - Loot -> Loot
                - Drop -> Drop
                - Buff/Debuff -> Buff/Debuff
                - Aggro -> Aggro
                - Tank/DPS/Healer -> Tank/DPS/Healer
                - Keep system messages/notifications in their original format style
                - Stat windows should maintain visual structure
            """.trimIndent(),
        ),
    )

    fun buildPromptText(
        enabledIds: List<String>,
        customModifier: String,
        family: NovelTranslationPromptFamily = NovelTranslationPromptFamily.RUSSIAN,
    ): String {
        val parts = buildList {
            enabledIds.forEach { id ->
                all.firstOrNull { it.id == id }?.let { add(it.promptFor(family)) }
            }
            val custom = customModifier.trim()
            if (custom.isNotBlank()) {
                add("### CUSTOM DIRECTIVE\n$custom")
            }
        }
        return parts.joinToString("\n\n")
    }
}
