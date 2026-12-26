package dev.sakura.app.ui.plugins

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.SourcePrefs
import dev.sakura.app.data.SourceRepos
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.PluginIndexEntry
import dev.sakura.plugin.PluginRepository
import dev.sakura.plugin.PluginSetting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PluginsUiState(
    val installed: List<PluginIndexEntry> = emptyList(),
    val available: List<PluginIndexEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val installing: Set<String> = emptySet(),
    val query: String = "",
    val updates: Map<String, PluginIndexEntry> = emptyMap(),
)

/** Открытый диалог настроек источника. */
data class SettingsDialog(
    val pluginId: String,
    val pluginName: String,
    val items: List<SettingItem>,
)

/** Настройка и её текущее значение (Boolean для Switch, String для остальных). */
data class SettingItem(val setting: PluginSetting, val value: Any?)

class PluginsViewModel(
    private val repo: PluginRepository,
    private val sources: SourcePrefs,
    private val repos: SourceRepos,
) : ViewModel() {
    private val _state = MutableStateFlow(PluginsUiState())
    val state: StateFlow<PluginsUiState> = _state.asStateFlow()

    /** Id установленных источников, у которых есть настройки (для значка-шестерёнки). */
    private val _withSettings = MutableStateFlow(emptySet<String>())
    val withSettings: StateFlow<Set<String>> = _withSettings.asStateFlow()

    private val _settingsDialog = MutableStateFlow<SettingsDialog?>(null)
    val settingsDialog: StateFlow<SettingsDialog?> = _settingsDialog.asStateFlow()

    fun refreshSettingsFlags() {
        viewModelScope.launch { _withSettings.value = runCatching { repo.pluginsWithSettings() }.getOrDefault(emptySet()) }
    }

    /** Запускает плагин, читает описание настроек и текущие значения. */
    fun openSettings(entry: PluginIndexEntry) {
        viewModelScope.launch {
            try {
                val list = repo.settings(entry.id)
                _settingsDialog.value = SettingsDialog(
                    entry.id, entry.name, list.map { SettingItem(it, repo.settingValue(entry.id, it.key)) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("repo", "Failed to open settings ${entry.id}", e)
                _state.update { it.copy(error = uiText(R.string.ui_314, entry.name, e.message ?: e)) }
            }
        }
    }

    fun closeSettings() { _settingsDialog.value = null }

    fun saveSettings(values: Map<String, Any?>) {
        val d = _settingsDialog.value ?: return
        _settingsDialog.value = null
        viewModelScope.launch {
            try {
                repo.saveSettings(d.pluginId, values)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("repo", "Failed to save settings ${d.pluginId}", e)
                _state.update { it.copy(error = uiText(R.string.ui_315, d.pluginName, e.message ?: e)) }
            }
        }
    }

    /** Скрытые языки источников. */
    val hiddenLangs: StateFlow<Set<String>> = sources.hiddenLangs
    val pinned = sources.pinned
    fun togglePin(id: String) = sources.togglePin(id)

    /** Репозитории, добавленные пользователем. По умолчанию их нет. */
    val repositories: StateFlow<List<String>> = repos.repos

    fun setLangHidden(lang: String, hidden: Boolean) = sources.setHidden(lang, hidden)

    init { refresh() }

    /** Перечитывает установленные источники и каталоги всех репозиториев. Нет репозиториев — каталог пуст. */
    private fun newer(candidate: String, installed: String): Boolean {
        fun parts(v: String): List<Long>? {
            val tokens = v.removePrefix("v").split('.')
            if (tokens.any { it.isEmpty() || it.any { ch -> !ch.isDigit() } }) return null
            return tokens.map { it.toLongOrNull() ?: return null }
        }
        val a = parts(candidate) ?: return false
        val b = parts(installed) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val order = a.getOrElse(i) { 0L }.compareTo(b.getOrElse(i) { 0L })
            if (order != 0) return order > 0
        }
        return false
    }
    private fun updates(installed: List<PluginIndexEntry>, candidates: Collection<PluginIndexEntry>): Map<String, PluginIndexEntry> =
        installed.mapNotNull { old ->
            if (old.url.startsWith("local:")) return@mapNotNull null
            val matches = candidates.filter { it.id == old.id && it.url == old.url && it.site == old.site && newer(it.version, old.version) }
            val latest = matches.reduceOrNull { a, b -> if (newer(b.version, a.version)) b else a }
            latest?.let { old.id to it }
        }.toMap()

    fun refresh() {
        if (_state.value.loading || _state.value.installing.isNotEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val installed = runCatching { repo.installed() }.getOrDefault(emptyList())
            _state.update { it.copy(installed = installed) }

            val urls = repos.repos.value
            if (urls.isEmpty()) {
                _state.update { it.copy(available = emptyList(), updates = emptyMap(), loading = false) }
                return@launch
            }
            val merged = LinkedHashMap<String, PluginIndexEntry>()
            val errors = mutableListOf<String>()
            val candidates = mutableListOf<PluginIndexEntry>()
            for (u in urls) {
                try {
                    repo.fetchIndex(u).forEach { candidates += it; merged.putIfAbsent(it.id, it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    errors += "$u: ${e.message ?: e}"
                    AppLog.w("repo", "Repository unavailable: $u", e)
                }
            }
            _state.update {
                it.copy(
                    available = merged.values.sortedBy { e -> e.name.lowercase() },
                    updates = updates(installed, candidates),
                    loading = false,
                    error = errors.takeIf { e -> e.isNotEmpty() }?.joinToString("\n"),
                )
            }
        }
    }

    fun setQuery(q: String) { _state.update { it.copy(query = q) } }

    /** Добавляет репозиторий, только если по ссылке лежит индекс плагинов. */
    fun addRepo(url: String) {
        viewModelScope.launch {
            val clean = url.trim()
            if (!(clean.startsWith("http://") || clean.startsWith("https://"))) {
                _state.update { it.copy(error = uiText(R.string.ui_316)) }
                return@launch
            }
            _state.update { it.copy(loading = true, error = null) }
            try {
                repo.fetchIndex(clean)
                repos.add(clean)
                AppLog.i("repo", "Repository added: $clean")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w("repo", "Failed to add repository $clean", e)
                _state.update { it.copy(loading = false, error = uiText(R.string.ui_317, e.message ?: e)) }
                return@launch
            }
            _state.update { it.copy(loading = false) }
            refresh()
        }
    }

    fun removeRepo(url: String) {
        repos.remove(url)
        AppLog.i("repo", "Repository removed: $url")
        refresh()
    }

    /** Импорт плагина из файла .js. */
    fun importFile(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(error = null) }
            try {
                repo.installLocal(repos.readText(uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("repo", "Plugin import failed", e)
                _state.update { it.copy(error = uiText(R.string.ui_318, e.message ?: e)) }
            }
            val installed = runCatching { repo.installed() }.getOrDefault(emptyList())
            _state.update { it.copy(installed = installed) }
        }
    }

    fun updateAll() {
        if (_state.value.installing.isNotEmpty() || _state.value.loading) return
        val entries = _state.value.updates.values.toList()
        if (entries.isEmpty()) return
        _state.update { it.copy(installing = entries.mapTo(HashSet()) { entry -> entry.id }, error = null) }
        viewModelScope.launch {
            try {
                for (entry in entries) {
                    try { repo.install(entry) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { _state.update { it.copy(error = uiText(R.string.ui_319, entry.name, e.message)) } }
                }
            } finally {
                val installed = repo.installed()
                _state.update { it.copy(installed = installed, installing = emptySet(), updates = updates(installed, it.updates.values)) }
            }
        }
    }

    fun install(entry: PluginIndexEntry) {
        if (_state.value.installing.isNotEmpty() || _state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(installing = it.installing + entry.id, error = null) }
            try {
                repo.install(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("repo", "Failed to install ${entry.id}", e)
                _state.update { it.copy(error = uiText(R.string.ui_319, entry.name, e.message)) }
            }
            val installed = runCatching { repo.installed() }.getOrDefault(emptyList())
            _state.update { it.copy(installed = installed, installing = it.installing - entry.id, updates = updates(installed, it.updates.values)) }
        }
    }

    fun uninstall(id: String) {
        if (_state.value.installing.isNotEmpty() || _state.value.loading) return
        _state.update { it.copy(installing = it.installing + id, error = null) }
        viewModelScope.launch {
            try {
                repo.uninstall(id)
                val installed = repo.installed()
                _state.update { it.copy(installed = installed) }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                dev.sakura.plugin.AppLog.e("repo", "Cannot uninstall source", error)
                _state.update { it.copy(error = uiText(R.string.ui_025)) }
            } finally { _state.update { it.copy(installing = it.installing - id) } }
        }
    }
}
