package dev.sakura.app.ui.translation

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.ChapterTranslator
import dev.sakura.app.data.TranslationCache
import dev.sakura.app.data.TranslationPrefs
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.LogEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelsUi(val loading: Boolean = false, val list: List<String> = emptyList(), val error: String? = null, val provider: String? = null)

/** Состояние панелей перевода: список моделей, размер кэша, записи журнала перевода. */
class TranslationUiViewModel(
    val prefs: TranslationPrefs,
    private val translator: ChapterTranslator,
    private val cache: TranslationCache,
) : ViewModel() {
    val settings = prefs.state

    private val _models = MutableStateFlow(ModelsUi())
    val models: StateFlow<ModelsUi> = _models.asStateFlow()

    private val _cacheSize = MutableStateFlow(0L)
    val cacheSize: StateFlow<Long> = _cacheSize.asStateFlow()

    /** Последние записи журнала с меткой translate. */
    val logs: StateFlow<List<LogEntry>> = AppLog.entries
        .map { all -> all.filter { it.tag == "translate" }.takeLast(40) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init { refreshCacheSize() }

    private var modelsJob: Job? = null
    private var modelsIdentity: Pair<String, String>? = null
    private val catalogs = mutableMapOf<Pair<String, String>, List<String>>()

    fun refreshModels(novelKey: String?, force: Boolean = false) {
        val s = prefs.settingsFor(novelKey)
        val identity = s.provider to dev.sakura.app.data.promptHash(s.key)
        if (modelsIdentity == identity && modelsJob?.isActive == true) return
        modelsJob?.cancel()
        modelsIdentity = identity
        if (!s.prov.isSelected) { _models.value = ModelsUi(); return }
        if (!force) catalogs[identity]?.let { _models.value = ModelsUi(list = it, provider = s.provider); return }
        if (s.key.isEmpty()) { _models.value = ModelsUi(error = uiText(R.string.ui_115), provider = s.provider); return }
        _models.value = ModelsUi(loading = true, provider = s.provider)
        modelsJob = viewModelScope.launch {
            try {
                val models = translator.listModels(s.prov, s.key)
                catalogs[identity] = models
                val current = prefs.settingsFor(novelKey)
                if (current.provider == s.provider && current.key == s.key) _models.value = ModelsUi(list = models, provider = s.provider)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val error = (e.message ?: e.javaClass.simpleName).replace(s.key, "[API key]")
                AppLog.d("translate", "Failed to fetch models ${s.prov.title}: $error")
                val current = prefs.settingsFor(novelKey)
                if (current.provider == s.provider && current.key == s.key) _models.value = ModelsUi(error = uiText(R.string.ui_116, error), provider = s.provider)
            }
        }
    }

    fun refreshCacheSize() { viewModelScope.launch {
        try { _cacheSize.value = cache.sizeBytes() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { AppLog.w("translate", "Translation storage unavailable", e) }
    } }

    fun clearCache() { viewModelScope.launch { translator.clearSegmentCache(); cache.clear(); refreshCacheSize() } }
}
