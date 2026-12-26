package dev.sakura.app.ui.edit

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.NovelOverride
import dev.sakura.app.data.OverridesRepository
import dev.sakura.plugin.NovelStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditState(
    val saving: Boolean = false,
    val importing: Boolean = false,
    val error: String? = null,
    val loaded: Boolean = false,
    val originalTitle: String = "",
    val originalCover: String? = null,
    val imageHeaders: Map<String, String> = emptyMap(),
    val title: String = "",
    /** Выбранная пользователем обложка (копия в хранилище приложения); null — обложка с сайта. */
    val coverFile: String? = null,
    val originalAuthor: String = "",
    val author: String = "",
    val originalSummary: String = "",
    val summary: String = "",
    val originalStatus: NovelStatus = NovelStatus.Unknown,
    val status: NovelStatus = NovelStatus.Unknown,
    /** Жанры одной строкой через запятую. */
    val originalGenres: String = "",
    val genres: String = "",
) {
    /** Есть ли что-то, отличающееся от данных сайта (для кнопки «Сбросить всё»). */
    val changed: Boolean
        get() = coverFile != null || title != originalTitle || author != originalAuthor || summary != originalSummary ||
            status != originalStatus || genres != originalGenres
}

class EditViewModel(
    handle: SavedStateHandle,
    private val cache: NovelCache,
    private val library: LibraryRepository,
    private val overrides: OverridesRepository,
) : ViewModel() {
    private val pluginId: String = checkNotNull(handle["pluginId"])
    private val path: String = checkNotNull(handle["path"])

    private val _state = MutableStateFlow(EditState())
    val state: StateFlow<EditState> = _state.asStateFlow()

    /** Файл, скопированный в этой сессии, но ещё не сохранённый: при отмене его нужно удалить. */
    private var pending: String? = null
    private var saved = false

    init {
        viewModelScope.launch {
            val novel = cache.get(pluginId, path)
            val item = library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == path }
            val ov = overrides.get(pluginId, path)
            val original = novel?.novel?.name ?: item?.name.orEmpty()
            val n = novel?.novel
            val origAuthor = n?.author.orEmpty()
            val origSummary = n?.summary.orEmpty()
            val origStatus = n?.status ?: NovelStatus.Unknown
            val origGenres = n?.genres?.joinToString(", ").orEmpty()
            _state.value = EditState(
                loaded = true,
                originalTitle = original,
                originalCover = novel?.novel?.cover ?: item?.cover,
                imageHeaders = novel?.imageHeaders ?: item?.imageHeaders.orEmpty(),
                title = ov?.title ?: original,
                coverFile = ov?.coverFile,
                originalAuthor = origAuthor, author = ov?.author ?: origAuthor,
                originalSummary = origSummary, summary = ov?.summary ?: origSummary,
                originalStatus = origStatus,
                status = ov?.status?.let { s -> NovelStatus.entries.firstOrNull { it.name == s } } ?: origStatus,
                originalGenres = origGenres, genres = ov?.genres?.joinToString(", ") ?: origGenres,
            )
        }
    }

    fun setAuthor(v: String) { _state.update { if (it.saving) it else it.copy(author = v) } }
    fun setSummary(v: String) { _state.update { if (it.saving) it else it.copy(summary = v) } }
    fun setStatus(v: NovelStatus) { _state.update { if (it.saving) it else it.copy(status = v) } }
    fun setGenres(v: String) { _state.update { if (it.saving) it else it.copy(genres = v) } }

    fun resetAuthor() { _state.update { if (it.saving) it else it.copy(author = it.originalAuthor) } }
    fun resetSummary() { _state.update { if (it.saving) it else it.copy(summary = it.originalSummary) } }
    fun resetStatus() { _state.update { if (it.saving) it else it.copy(status = it.originalStatus) } }
    fun resetGenres() { _state.update { if (it.saving) it else it.copy(genres = it.originalGenres) } }

    /** Вернуть всё по умолчанию: название, обложку, автора, описание, статус и жанры с сайта. */
    fun resetAll() {
        if (_state.value.saving || _state.value.importing) return
        discardPending()
        _state.update {
            it.copy(
                title = it.originalTitle, coverFile = null, author = it.originalAuthor, summary = it.originalSummary,
                status = it.originalStatus, genres = it.originalGenres,
            )
        }
    }

    fun setTitle(t: String) { _state.update { if (it.saving) it else it.copy(title = t) } }

    fun resetTitle() { _state.update { if (it.saving) it else it.copy(title = it.originalTitle) } }

    fun pickCover(uri: Uri) {
        if (_state.value.importing || _state.value.saving) return
        _state.update { it.copy(importing = true, error = null) }
        viewModelScope.launch {
            try {
                val file = overrides.importCover(uri)
                if (file == null) _state.update { it.copy(error = dev.sakura.app.uiText(dev.sakura.app.R.string.resource_import_error)) }
                else {
                    discardPending()
                    pending = file
                    _state.update { it.copy(coverFile = file) }
                }
            } finally { _state.update { it.copy(importing = false) } }
        }
    }

    fun useDefaultCover() {
        if (_state.value.saving || _state.value.importing) return
        discardPending()
        _state.update { it.copy(coverFile = null) }
    }

    fun save(onDone: () -> Unit) {
        val s = _state.value
        if (!s.loaded || s.importing || s.saving) return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                // Поле, совпадающее с данными сайта, как правку не храним: тогда оно продолжает обновляться вместе с сайтом.
                val genres = s.genres.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                val origGenres = s.originalGenres.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                overrides.set(
                    pluginId, path,
                    NovelOverride(
                        title = s.title.trim().takeIf { it.isNotEmpty() && it != s.originalTitle },
                        coverFile = s.coverFile,
                        author = s.author.trim().takeIf { it != s.originalAuthor.trim() && it.isNotEmpty() },
                        summary = s.summary.trim().takeIf { it != s.originalSummary.trim() && it.isNotEmpty() },
                        status = s.status.takeIf { it != s.originalStatus }?.name,
                        genres = genres.takeIf { it != origGenres && it.isNotEmpty() },
                    ),
                )
                overrides.flush()
                saved = true
                pending = null
                onDone()
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) {
                dev.sakura.plugin.AppLog.e("storage", "Cannot save novel changes", error)
                _state.update { it.copy(error = dev.sakura.app.uiText(dev.sakura.app.R.string.ui_025)) }
            } finally { _state.update { it.copy(saving = false) } }
        }
    }

    private fun discardPending() {
        pending?.let { path ->
            if (overrides.state.value.values.none { it.coverFile == path }) {
                try { overrides.deleteFile(path) }
                catch (error: Exception) { dev.sakura.plugin.AppLog.w("storage", "Cannot clean unused cover", error) }
            }
        }
        pending = null
    }

    override fun onCleared() {
        if (!saved) discardPending()
    }
}
