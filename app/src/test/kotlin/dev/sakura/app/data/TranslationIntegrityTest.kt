package dev.sakura.app.data

import dev.sakura.app.data.tadami.GeminiXmlSegmentParser
import dev.sakura.app.data.tadami.parseGeneratedSegments
import dev.sakura.app.data.tadami.extractOpenAiStyleChoiceContent
import dev.sakura.app.data.tadami.GenerationRejected
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class TranslationIntegrityTest {
    @Test fun dialogueAndConciseCompletedTranslation() {
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check("I can't help.", "Я не могу помочь.", "ru").status)
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check(
            "There was absolutely no reason for him to say anything at all.", "Он промолчал.", "ru",
        ).status)
    }

    @Test fun splitPreservesProtectedSpansAndEscapingBudget() {
        val source = "⟦SKRF0⟧" + "long thought ".repeat(80) + "⟦SKR/F0⟧ tail"
        val pieces = TranslationIntegrity.split(source, 300)
        assertEquals(source, pieces.joinToString("") { it.first + it.second })
        assertTrue(pieces.all { TranslationIntegrity.markersMatch(it.first, it.first) })
        assertTrue(TranslationIntegrity.inputCost("&".repeat(200)) > 1_000)
    }

    @Test fun closedAndReordered() {
        assertEquals(listOf("А", "Б"), GeminiXmlSegmentParser.parse("<s i='1'>Б</s><s i='0'>А</s>", 2))
    }
    @Test fun truncatedLast() {
        assertEquals(listOf("А", null), GeminiXmlSegmentParser.parse("<s i='0'>А</s><s i='1'>Рем уже с помощью ма", 2))
    }
    @Test fun truncatedIntermediate() {
        assertEquals(listOf(null, "Б"), GeminiXmlSegmentParser.parse("<s i='0'>А<s i='1'>Б</s>", 2))
    }
    @Test fun duplicatesAndNesting() {
        assertEquals(listOf(null, "Б"), GeminiXmlSegmentParser.parse("<s i='0'>А</s><s i='0'>В</s><s i='1'>Б</s>", 2))
        assertEquals(listOf(null, null), GeminiXmlSegmentParser.parse("<s i='0'>А<s i='1'>Б</s></s>", 2))
    }
    @Test fun unknownAndEmptyAndPlaintext() {
        assertEquals(listOf(null, "Б"), GeminiXmlSegmentParser.parse("<s i='9'>?</s><s i='0'> </s><s i='1'>Б</s>", 2))
        assertEquals(listOf(null, null), GeminiXmlSegmentParser.parse("А\nБ", 2))
    }
    @Test fun escapedTextAndMultiline() {
        assertEquals(listOf("А & Б <s> «текст»\n— Б"), GeminiXmlSegmentParser.parse(
            "<s i='0'>А &amp; Б &lt;s&gt; &#171;текст&#187;\n— Б</s>", 1))
        assertEquals(listOf("&lt;"), GeminiXmlSegmentParser.parse("<s i='0'>&amp;lt;</s>", 1))
    }
    @Test fun reasoningNotTranslation() {
        assertEquals(listOf("Ответ"), GeminiXmlSegmentParser.parse("<think><s i='0'>Draft</s></think><s i='0'>Ответ</s>", 1))
        assertEquals(listOf(null), GeminiXmlSegmentParser.parse("<s i='0'><analysis>Draft</analysis>Ответ</s>", 1))
    }
    @Test fun finishMetadata() {
        assertEquals(listOf("А", null), parseGeneratedSegments("<s i='0'>А</s><s i='1'>Б", 2, "MAX_TOKENS", null))
        assertNull(parseGeneratedSegments("<s i='0'>А</s>", 1, null, null))
        try {
            parseGeneratedSegments("<s i='0'>А</s>", 1, "content_filter", null)
            fail("Filtered generation accepted")
        } catch (_: GenerationRejected) {}
    }
    @Test fun multipleContentParts() {
        val choice = Json.parseToJsonElement("""{"message":{"content":[{"type":"thinking","text":"hidden"},{"type":"text","text":"<s i='0'>А "},{"type":"text","text":"Б</s>"}]}}""").jsonObject
        assertEquals("<s i='0'>А Б</s>", choice.extractOpenAiStyleChoiceContent())
    }
    @Test fun returnFromWrathTruncations() {
        assertEquals(SegmentStatus.SUSPICIOUS, TranslationIntegrity.check("How could she lie to him?", "Как она", "ru").status)
        assertEquals(SegmentStatus.SUSPICIOUS, TranslationIntegrity.check(
            "Rem was about to begin treating his head with healing magic when her hand suddenly stopped.",
            "Рем уже собиралась исцелить его голову с помощью ма", "ru").status)
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check("How could she lie to him?", "Как она могла ему солгать?", "ru").status)
        // Structural checks cannot guarantee tense or grammatical/semantic correctness.
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check("He would let her kill him.", "Он позволит ей убить себя.", "ru").status)
    }
    @Test fun intentionalFragmentsAndMarkers() {
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check("And finally...", "И наконец…", "ru").status)
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check("Chapter One", "Глава первая", "ru").status)
        val source = "⟦SKRF0⟧Thought⟦SKR/F0⟧⟦SKRN0⟧Link https://example.org"
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check(source, "⟦SKRF0⟧Мысль⟦SKR/F0⟧⟦SKRN0⟧Ссылка https://example.org", "ru").status)
        assertEquals(SegmentStatus.DAMAGED, TranslationIntegrity.check(source, "Мысль", "ru").status)
        assertFalse(TranslationIntegrity.markersMatch("⟦SKRF0⟧Text⟦SKR/F0⟧", "⟦SKRF0⟧⟦SKR/F0⟧"))
        assertEquals(SegmentStatus.SUSPICIOUS, TranslationIntegrity.check("Some source text.", "Вот готовый перевод", "ru").status)
    }
    @Test fun refusalCaseAndUnicodeBoundary() {
        val source = "Some source text."
        assertEquals(SegmentStatus.SUSPICIOUS, TranslationIntegrity.check(source, "ВОТ ГОТОВЫЙ ПЕРЕВОД: текст", "ru").status)
        assertEquals(SegmentStatus.SUSPICIOUS, TranslationIntegrity.check(source, "Я не могу перевести", "ru").status)
        assertEquals(SegmentStatus.SUSPICIOUS, TranslationIntegrity.check(source, "I CAN'T translate this", "en").status)
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check(source, "Вот готовый переводчик", "ru").status)
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check(source, "Как она могла ему солгать?", "ru").status)
    }
    @Test fun adaptiveBatchesAndLosslessSourceSplit() {
        val input = List(12) { it to "a".repeat(200) }
        val chunks = TranslationIntegrity.pack(input, 4, 600)
        assertEquals(input, chunks.flatten())
        assertTrue(chunks.all { it.size <= 4 && it.sumOf { p -> p.second.length + 32 } <= 600 })
        val original = ("Sentence with words. ").repeat(80) + "End."
        val pieces = TranslationIntegrity.split(original, 300)
        assertTrue(pieces.size > 1)
        assertEquals(original, pieces.joinToString("") { it.first + it.second })
        assertTrue(TranslationIntegrity.inputBudget(8000) < TranslationIntegrity.inputBudget(1000))
    }
}
