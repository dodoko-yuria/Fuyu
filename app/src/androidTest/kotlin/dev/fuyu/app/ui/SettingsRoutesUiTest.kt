// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Keeps test preferences and downloaded files separate from the installed application. */
private class UiTestContext(base: Context) : ContextWrapper(base) {
    private val prefix = "ui-test-" + UUID.randomUUID()
    private val root = File(base.filesDir, prefix).apply { mkdirs() }
    private val cache = File(root, "cache").apply { mkdirs() }
    private val names = mutableSetOf<String>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = root
    override fun getCacheDir(): File = cache
    override fun getSharedPreferences(name: String, mode: Int) =
        super.getSharedPreferences((prefix + "-" + name).also { names.add(it) }, mode)
    override fun getSystemService(name: String): Any? =
        if (name == Context.JOB_SCHEDULER_SERVICE) null else super.getSystemService(name)
    fun close() {
        names.forEach { baseContext.deleteSharedPreferences(it) }
        root.deleteRecursively()
    }
}

@RunWith(AndroidJUnit4::class)
class SettingsRoutesUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var context: UiTestContext
    private lateinit var repository: MangaRepository
    private lateinit var vm: MangaViewModel
    private lateinit var theme: AppThemePrefs

    @Before fun setup() {
        val base = compose.activity.applicationContext
        UiLanguage.init(base)
        context = UiTestContext(base)
        repository = MangaRepository(context)
        vm = MangaViewModel(repository)
        theme = AppThemePrefs(context).apply { setSchedule(false); setMaterialYou(false); setMode(THEME_LIGHT) }
    }
    @After fun cleanup() { context.close() }

    private fun startSettings() {
        compose.setContent { FuyuTheme(theme) { FuyuSettings(theme, vm) { content -> content() } } }
    }
    private fun click(id: Int) { compose.onNodeWithText(uiText(id)).performScrollTo().performClick() }
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun updateConstraintsCancelSaveAndNetworkPoliciesPersist() {
        startSettings()
        click(R.string.port_updates)
        click(R.string.port_constraints)
        compose.onNodeWithText(uiText(R.string.update_wifi)).performClick()
        compose.onNodeWithText(uiText(R.string.update_unmetered)).performClick()
        compose.onNodeWithText(uiText(R.string.action_cancel)).performClick()
        compose.runOnIdle {
            assertTrue(vm.readerPreferences.value.updateWifi)
            assertFalse(vm.readerPreferences.value.updateUnmetered)
        }
        click(R.string.port_constraints)
        compose.onNodeWithText(uiText(R.string.update_unmetered)).performClick()
        compose.onNodeWithText(uiText(R.string.update_charging)).performClick()
        compose.onNodeWithText(uiText(R.string.network_save)).performClick()
        click(R.string.port_skip_completed)
        compose.runOnIdle {
            val saved = MangaReaderPreferences(context).get()
            assertTrue(saved.updateWifi && saved.updateUnmetered && saved.updateCharging && saved.skipCompleted)
            assertTrue(saved.skipRead)
        }
        back()
        click(R.string.network_title)
        click(R.string.download_network_policy)
        compose.onNodeWithText(uiText(R.string.network_policy_unmetered)).performClick()
        back()
        click(R.string.network_title)
        compose.onNodeWithText(uiText(R.string.download_network_policy)).assertExists()
        compose.runOnIdle {
            assertEquals(NetworkPolicy.UNMETERED, MangaReaderPreferences(context).get().downloads)
        }
        back()
    }

    @Test fun logsHaveIndependentFiltersAndBoundedStorage() {
        val diagnostics = repository.diagnostics
        assertFalse(diagnostics.enabled.value)
        startSettings()
        click(R.string.ui_382)
        compose.onNodeWithText(uiText(R.string.port_file_logging)).assertIsNotEnabled()
        click(R.string.ui_383)
        compose.onNodeWithText(uiText(R.string.port_file_logging)).assertIsEnabled()
        diagnostics.record("information fixture", level = DiagnosticLevel.INFO)
        diagnostics.record("warning fixture", level = DiagnosticLevel.WARN)
        diagnostics.record("error fixture token=secret", level = DiagnosticLevel.ERROR)
        diagnostics.record("network fixture", network = true, level = DiagnosticLevel.WARN)
        click(R.string.ui_389)
        compose.onNodeWithText(uiText(R.string.port_warn)).performClick()
        compose.onNodeWithText("warning fixture", substring = true).assertExists()
        compose.onNodeWithText("error fixture", substring = true).assertExists()
        compose.onNodeWithText("information fixture", substring = true).assertDoesNotExist()
        compose.onNodeWithText("network fixture", substring = true).assertDoesNotExist()
        back()
        click(R.string.fuyu_network_log)
        compose.onNodeWithText("network fixture", substring = true).assertExists()
        compose.onNodeWithText("warning fixture", substring = true).assertDoesNotExist()
        back()
        repeat(150) { diagnostics.record("x".repeat(8192), level = DiagnosticLevel.INFO) }
        diagnostics.setFileEnabled(true)
        val file = File(context.filesDir, "diagnostics/logs.json")
        compose.waitUntil(15000) { file.isFile && file.length() > 0 }
        assertTrue(file.length() <= 1024 * 1024)
        assertFalse(file.readText().contains("token=secret"))
        diagnostics.setFileEnabled(false)
        val before = file.readText()
        diagnostics.record("not saved")
        assertEquals(before, file.readText())
        repeat(7) { CrashJournal.append(context, IllegalStateException("token=secret")) }
        assertEquals(5, CrashJournal.read(context).size)
        assertTrue(CrashJournal.read(context).none { it.contains("token=secret") })
    }

    @Test fun queueGroupsBySourceAndClearsOnlyCompletedRecords() {
        val sources = repository.sources.take(2)
        assertEquals(2, sources.size)
        fun entry(index: Int) = ShelfEntry(sources[index].name, (9182736000L + index), "/fixture",
            "https://example.invalid/fixture", "A very long shared manga title for both sources", null, null,
            emptySet(), false, 0)
        val first = entry(0); val second = entry(1)
        val results = (1..4).map { DownloadResult(first, it.toLong(), "First chapter $it", "completed", it.toLong()) } +
            DownloadResult(second, 5, "Second chapter", "completed", 5) +
            DownloadResult(second, 6, "Failed chapter", "failed", 6)
        results.forEach(repository.downloadHistory::finish)
        val marker = File(context.filesDir, "fuyu_downloads/fixture-page.img").apply {
            parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3))
        }
        @Suppress("UNCHECKED_CAST")
        val tasks = vm.javaClass.getDeclaredField("_tasks").apply { isAccessible = true }
            .get(vm) as MutableStateFlow<Map<String, MangaDownloadTask>>
        val active = MangaDownloadTask("fixture-active", first, "Active chapter", 1, 4, 7)
        val waiting = MangaDownloadTask("fixture-waiting", second, "Waiting chapter", 0, 0, 8, waitingForNetwork = true)
        tasks.value = mapOf(active.key to active, waiting.key to waiting)
        startSettings()
        click(R.string.fuyu_downloads)
        compose.onNodeWithText("Waiting chapter").assertDoesNotExist()
        compose.onAllNodesWithText(uiText(R.string.port_chapter_count, 1), substring = true).onFirst().performClick()
        compose.onAllNodesWithText(uiText(R.string.port_chapter_count, 1), substring = true).onFirst().performClick()
        compose.onNodeWithText(uiText(R.string.port_waiting)).assertExists()
        compose.onAllNodesWithText(uiText(R.string.port_chapter_count, 1), substring = true).onFirst().performClick()
        compose.onNodeWithText("First chapter 1").assertDoesNotExist()
        compose.onNodeWithText(uiText(R.string.port_chapter_count, 4), substring = true).performClick()
        (1..4).forEach { compose.onNodeWithText("First chapter $it").assertExists() }
        compose.onNodeWithText("Second chapter").assertDoesNotExist()
        compose.onNodeWithContentDescription(uiText(R.string.port_more)).performClick()
        compose.onNodeWithText(uiText(R.string.port_clear_completed)).performClick()
        compose.onNodeWithText(uiText(R.string.action_apply)).performClick()
        compose.runOnIdle {
            assertEquals(listOf("failed"), vm.downloadHistory.value.map { it.status })
            assertTrue(marker.isFile)
            assertArrayEquals(byteArrayOf(1, 2, 3), marker.readBytes())
            assertTrue(active.key in vm.tasks.value)
        }
        back()
    }

    @Test fun oldLogsRemainReadableWithoutInventingLevels() {
        context.getSharedPreferences("fuyu_diagnostics", 0).edit().putString("entries",
            JSONArray().put(JSONObject().put("time", 1).put("network", false)
                .put("message", "old token=secret")).toString()).commit()
        val diagnostics = MangaDiagnostics(context)
        assertNull(diagnostics.entries.value.single().level)
        assertFalse(diagnostics.entries.value.single().message.contains("secret"))
        diagnostics.clear(network = true)
        assertEquals(1, MangaDiagnostics(context).entries.value.size)
        diagnostics.clear(network = false)
        assertTrue(MangaDiagnostics(context).entries.value.isEmpty())
    }
}
