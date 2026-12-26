package dev.sakura.app.data

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Репозитории источников: ссылки на plugins.min.json, которые добавил пользователь.
 * В приложении нет ни одного репозитория по умолчанию. Здесь же читается файл плагина (.js), выбранный из памяти телефона.
 */
class SourceRepos(private val context: Context) {
    private val prefs = context.getSharedPreferences("sakura_repos", Context.MODE_PRIVATE)

    private val _repos = MutableStateFlow(load())
    val repos: StateFlow<List<String>> = _repos.asStateFlow()

    fun add(url: String) {
        val clean = url.trim()
        if (clean.isEmpty() || clean in _repos.value) return
        save(_repos.value + clean)
    }

    fun remove(url: String) = save(_repos.value - url)

    /** Ограничивает объём ещё во время чтения выбранного файла. */
    suspend fun readText(uri: Uri): String = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException(uiText(R.string.ui_001))
        input.use { s ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                ensureActive()
                val count = s.read(buffer)
                if (count < 0) break
                if (output.size() + count > 5 * 1024 * 1024) throw IOException(uiText(R.string.ui_022))
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    private fun save(list: List<String>) {
        _repos.value = list
        prefs.edit().putString("urls", JSONArray(list).toString()).apply()
    }

    private fun load(): List<String> = runCatching {
        val a = JSONArray(prefs.getString("urls", "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())
}
