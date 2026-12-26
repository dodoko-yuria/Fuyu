package dev.sakura.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import android.content.Context
import android.content.ContextWrapper

@RunWith(AndroidJUnit4::class)
class DataIntegrityAndroidTest {
    @Test fun assignedProfileEditsTheEffectiveSettingsAndMigratesCredentials() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "audit-" + java.util.UUID.randomUUID() + "-"
        val names = mutableSetOf<String>()
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                names.add(name)
                return base.getSharedPreferences(prefix + name, mode)
            }
        }
        try {
            context.getSharedPreferences("sakura_translate", Context.MODE_PRIVATE).edit()
                .putString("settings", """{"provider":"gemini","keys":{"gemini":"test-key"},"target":"ru"}""").commit()
            val prefs = TranslationPrefs(context)
            assertEquals("test-key", prefs.state.value.keys["gemini"])
            prefs.saveProfile("Book")
            prefs.assignProfile("source|novel", "Book")
            prefs.updateFor("source|novel") { it.copy(target = "en") }
            assertEquals("en", prefs.settingsFor("source|novel").target)
            assertEquals("ru", prefs.state.value.target)
            assertEquals("en", TranslationPrefs(context).settingsFor("source|novel").target)
            val options = context.getSharedPreferences("sakura_translation_options", Context.MODE_PRIVATE)
                .getString("settings", "").orEmpty()
            org.junit.Assert.assertFalse(options.contains("test-key"))
            org.junit.Assert.assertTrue(context.getSharedPreferences("sakura_translate", Context.MODE_PRIVATE).all.isEmpty())
        } finally {
            names.forEach { base.deleteSharedPreferences(prefix + it) }
        }
    }

    @Test fun translationValidationUsesAndroidUnicodeRules() {
        val source = "⟦SKRF0⟧Wait⟦SKR/F0⟧⟦SKRN0⟧ here"
        assertEquals(SegmentStatus.VALID,
            TranslationIntegrity.check(source, "⟦SKRF0⟧Ждите⟦SKR/F0⟧⟦SKRN0⟧ здесь", "ru").status)
        assertEquals(SegmentStatus.DAMAGED, TranslationIntegrity.check(source, "Ждите здесь", "ru").status)
        assertEquals(SegmentStatus.SUSPICIOUS,
            TranslationIntegrity.check("Translate this.", "ВОТ ГОТОВЫЙ ПЕРЕВОД: текст", "ru").status)
        assertEquals(SegmentStatus.VALID, TranslationIntegrity.check("I can't help.", "Я не могу помочь.", "ru").status)
    }

    @Test fun rejectsWrongBackupDataTypesBeforeSchedulingRestore() {
        val expected = """[{"pid":"example","path":"/novel","count":1}]"""
        BackupValidation.json("history.json", expected)
        assertThrows(Exception::class.java) { BackupValidation.json("history.json", "{}") }
        assertThrows(Exception::class.java) { BackupValidation.json("history.json", """[{"pid":1,"path":"/novel"}]""") }
        assertThrows(Exception::class.java) { BackupValidation.json("positions.json", """{"key":[0,0]}""") }
    }

    @Test fun readsAndroidPreferenceMapsAndChecksKnownTypes() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val folder = File(cache, "backup-validation-test").apply { mkdirs() }
        val file = File(folder, "sakura_reader.xml")
        try {
            file.writeText("""<map><float name="fontSize" value="18.0"/><string name="chapterCss">a &amp; b</string></map>""")
            BackupValidation.preferences(file)
            file.writeText("""<map><string name="fontSize">18</string></map>""")
            assertThrows(Exception::class.java) { BackupValidation.preferences(file) }
        } finally {
            folder.deleteRecursively()
        }
    }
}
