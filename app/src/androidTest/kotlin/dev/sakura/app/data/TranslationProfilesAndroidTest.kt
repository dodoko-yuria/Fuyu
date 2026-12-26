package dev.sakura.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TranslationProfilesAndroidTest {
    private fun isolated(test: (Context) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "novel-profiles-" + java.util.UUID.randomUUID() + "-"
        val names = mutableSetOf<String>()
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                names.add(name)
                return base.getSharedPreferences(prefix + name, mode)
            }
        }
        try { test(context) } finally { names.forEach { base.deleteSharedPreferences(prefix + it) } }
    }

    @Test fun automaticProfilesKeepNovelsIndependentAndCredentialsShared() = isolated { context ->
        val prefs = TranslationPrefs(context)
        prefs.update { it.copy(provider = "gemini", keys = mapOf("gemini" to "sample-key"), target = "ru") }
        // Merely reading a chapter's language must not freeze its defaults before translation is configured.
        prefs.settingsFor("source|unopened")
        val stored = context.getSharedPreferences("sakura_translate_profiles", Context.MODE_PRIVATE)
        assertFalse(stored.contains("novel:source|unopened"))
        prefs.ensureNovelProfile("source|one")
        prefs.ensureNovelProfile("source|two")
        prefs.updateFor("source|one") { it.copy(target = "uk", customModifier = "Keep the character names") }
        prefs.updateFor(null) { it.copy(target = "en") }
        assertEquals("uk", prefs.settingsFor("source|one").target)
        assertEquals("ru", prefs.settingsFor("source|two").target)
        assertEquals("en", prefs.ensureNovelProfile("source|unopened").target)
        prefs.saveProfile("Book template", "source|one")
        assertEquals("Book template", prefs.assignments.value["source|one"])
        prefs.updateFor("source|one") { it.copy(keys = mapOf("gemini" to "replacement-key")) }
        assertEquals("replacement-key", prefs.settingsFor("source|two").key)
        assertFalse(JSONObject(stored.getString("novel:source|one", "")!!).has("keys"))
        val reopened = TranslationPrefs(context)
        assertEquals("uk", reopened.settingsFor("source|one").target)
        assertEquals("Keep the character names", reopened.settingsFor("source|one").customModifier)
        assertEquals("ru", reopened.settingsFor("source|two").target)
        assertEquals("en", reopened.state.value.target)
    }

    @Test fun migratesSharedAssignmentsBeforeTemplateChangesOrDeletion() = isolated { context ->
        val template = JSONObject().put("provider", "gemini").put("target", "ru").put("customModifier", "Original prompt")
        val stored = context.getSharedPreferences("sakura_translate_profiles", Context.MODE_PRIVATE)
        stored.edit().putString("profiles", JSONObject().put("Shared", template).toString())
            .putString("assignments", JSONObject().put("source|one", "Shared").put("source|two", "Shared").toString()).commit()
        val prefs = TranslationPrefs(context)
        prefs.updateFor("source|one") { it.copy(target = "uk") }
        assertEquals("ru", prefs.profiles.value["Shared"]!!.target)
        assertEquals("ru", prefs.settingsFor("source|two").target)
        prefs.applyProfile("Shared", "source|three")
        prefs.updateFor("source|three") { it.copy(customModifier = "New prompt") }
        prefs.deleteProfile("Shared")
        val reopened = TranslationPrefs(context)
        assertEquals("uk", reopened.settingsFor("source|one").target)
        assertEquals("Original prompt", reopened.settingsFor("source|two").customModifier)
        assertEquals("New prompt", reopened.settingsFor("source|three").customModifier)
    }

    @Test fun globalPromptIsLiveAndNeverCopiedIntoNovelEditor() = isolated { context ->
        val prefs = TranslationPrefs(context)
        prefs.update { it.copy(provider = "gemini", modifiers = setOf("custom", "litrpg"), customModifier = "Common rules") }
        val one = "source|one"
        val two = "source|two"
        assertEquals("", prefs.ensureNovelProfile(one).customModifier)
        assertFalse("custom" in prefs.settingsFor(one).modifiers)
        assertTrue("litrpg" in prefs.settingsFor(one).modifiers)
        assertEquals("Common rules", prefs.translationSettingsFor(one).customModifier)
        assertEquals("Common rules", prefs.translationSettingsFor(two).customModifier)
        val originalFingerprint = prefs.translationSettingsFor(two).fingerprint()
        prefs.updateFor(one) { it.copy(modifiers = it.modifiers + "custom", customModifier = "Book rules") }
        val combined = prefs.translationSettingsFor(one)
        assertTrue(combined.customModifier.indexOf("Common rules") < combined.customModifier.indexOf("Book rules"))
        assertTrue(TranslationPrompts.modifiers(combined).contains("Book rules"))
        assertTrue(TranslationPrompts.modifiers(combined).contains("Common rules"))
        assertTrue(TranslationPrompts.modifiers(combined).contains("MANDATORY SAKURA RESPONSE PROTOCOL"))
        prefs.update { it.copy(customModifier = "Updated common rules") }
        assertEquals("Book rules", prefs.settingsFor(one).customModifier)
        assertEquals("", prefs.settingsFor(two).customModifier)
        assertTrue(prefs.translationSettingsFor(one).customModifier.contains("Updated common rules"))
        assertEquals("Updated common rules", prefs.translationSettingsFor(two).customModifier)
        assertNotEquals(originalFingerprint, prefs.translationSettingsFor(two).fingerprint())
        prefs.saveProfile("One", one)
        assertEquals("Book rules", prefs.profiles.value.getValue("One").customModifier)
        val stored = context.getSharedPreferences("sakura_translate_profiles", Context.MODE_PRIVATE)
        assertEquals("Book rules", JSONObject(stored.getString("novel:$one", "")!!).getString("customModifier"))
        val reopened = TranslationPrefs(context)
        assertEquals("Book rules", reopened.settingsFor(one).customModifier)
        assertEquals("", reopened.settingsFor(two).customModifier)
        assertTrue(reopened.translationSettingsFor(one).customModifier.contains("Updated common rules"))
        reopened.updateFor(one) { it.copy(modifiers = it.modifiers - "custom") }
        assertEquals("Updated common rules", reopened.translationSettingsFor(one).customModifier)
        reopened.update { it.copy(modifiers = it.modifiers - "custom") }
        assertFalse(TranslationPrompts.modifiers(reopened.translationSettingsFor(one)).contains("Updated common rules"))
        assertEquals("Book rules", reopened.settingsFor(one).customModifier)
        reopened.updateFor(one) { it.copy(modifiers = it.modifiers + "custom") }
        assertEquals("Book rules", reopened.translationSettingsFor(one).customModifier)
    }

    @Test fun olderDuplicateSnapshotsAreSeparatedWithoutDiscardingDistinctOrNamedPrompts() = isolated { context ->
        val prefs = TranslationPrefs(context)
        prefs.update { it.copy(modifiers = setOf("custom"), customModifier = "Common") }
        val stored = context.getSharedPreferences("sakura_translate_profiles", Context.MODE_PRIVATE)
        fun old(text: String) = JSONObject().put("customModifier", text).put("modifiers", org.json.JSONArray(listOf("custom")))
        stored.edit()
            .putString("novel:source|duplicate", old("Common").toString())
            .putString("novel:source|distinct", old("Unique").toString())
            .putString("novel:source|named", old("Common").toString())
            .putString("profiles", JSONObject().put("Template", old("Common")).toString())
            .putString("assignments", JSONObject().put("source|named", "Template").toString()).commit()
        val reopened = TranslationPrefs(context)
        assertEquals("", reopened.settingsFor("source|duplicate").customModifier)
        assertEquals("Unique", reopened.settingsFor("source|distinct").customModifier)
        assertEquals("Common", reopened.settingsFor("source|named").customModifier)
        assertEquals("Common", reopened.profiles.value.getValue("Template").customModifier)
        assertEquals("Common", reopened.translationSettingsFor("source|named").customModifier)
        reopened.update { it.copy(customModifier = "Unique") }
        val again = TranslationPrefs(context)
        assertEquals("Unique", again.settingsFor("source|distinct").customModifier)
        assertEquals("Unique", again.translationSettingsFor("source|distinct").customModifier)
        assertEquals("", again.settingsFor("source|duplicate").customModifier)
        assertEquals("Unique", again.translationSettingsFor("source|duplicate").customModifier)
    }
}
