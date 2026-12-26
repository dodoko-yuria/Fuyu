package dev.sakura.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.app.data.BackupGroup
import dev.sakura.app.data.BackupManager
import dev.sakura.app.data.BackupPreview
import dev.sakura.app.data.PreparedBackup
import dev.sakura.plugin.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BackupUi(val busy: Boolean = false, val message: String? = null, val restored: Boolean = false,
    val preview: BackupPreview? = null)

class BackupViewModel(
    private val backup: BackupManager,
    private val library: dev.sakura.app.data.LibraryRepository,
    private val history: dev.sakura.app.data.HistoryRepository,
    private val positions: dev.sakura.app.data.PositionRepository,
    private val categories: dev.sakura.app.data.CategoryRepository,
    private val overrides: dev.sakura.app.data.OverridesRepository,
    private val bookmarks: dev.sakura.app.data.BookmarkRepository,
    private val statistics: dev.sakura.app.data.ReadingStats,
    private val operations: dev.sakura.app.data.OperationHistory,
) : ViewModel() {
    private val _state = MutableStateFlow(BackupUi())
    val state: StateFlow<BackupUi> = _state.asStateFlow()
    private var prepared: PreparedBackup? = null
    private val _recovery = MutableStateFlow<List<BackupManager.RecoveryCandidate>>(emptyList())
    val recovery = _recovery.asStateFlow()
    private val _pendingExports = MutableStateFlow<List<dev.sakura.app.data.BackupPublication.Pending>>(emptyList())
    internal val pendingExports = _pendingExports.asStateFlow()

    fun savePending(id: String, uri: Uri) {
        if (_state.value.busy) return
        _state.value = BackupUi(busy = true)
        viewModelScope.launch {
            try {
                backup.retryExport(id, uri)
                _state.value = BackupUi(message = uiText(R.string.backup_export_recovered))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.value = BackupUi(message = uiText(R.string.backup_export_pending)) }
            finally { _pendingExports.value = backup.pendingExports() }
        }
    }

    fun findRecovery() { viewModelScope.launch {
        _recovery.value = backup.recoveryCandidates()
        if (_recovery.value.isEmpty()) _state.update { it.copy(message = uiText(R.string.recovery_empty)) }
    } }
    fun closeRecovery() { _recovery.value = emptyList() }

    fun recover(id: String) {
        if (_state.value.busy) return
        _state.value = BackupUi(busy = true)
        _recovery.value = emptyList()
        viewModelScope.launch {
            try {
                backup.discard(prepared)
                prepared = backup.prepareRecovery(id)
                _state.value = BackupUi(preview = prepared!!.preview)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.value = BackupUi(message = uiText(R.string.recovery_no_records)) }
        }
    }

    init {
        viewModelScope.launch {
            _pendingExports.value = backup.pendingExports()
            backup.consumeResult()?.let { ok ->
                _state.update { it.copy(message = uiText(if (ok) R.string.backup_restored else R.string.backup_restore_failed)) }
            }
        }
    }

    fun export(uri: Uri, selected: Set<BackupGroup>) {
        if (_state.value.busy || selected.isEmpty()) return
        _state.value = BackupUi(busy = true)
        viewModelScope.launch {
            try {
                if (BackupGroup.Library in selected || BackupGroup.History in selected) library.flush()
                if (BackupGroup.Library in selected) { categories.flush(); overrides.flush() }
                if (BackupGroup.History in selected) { history.flush(); positions.flush(); operations.flush() }
                if (BackupGroup.Bookmarks in selected) bookmarks.flush()
                if (BackupGroup.Statistics in selected) statistics.flush()
                val n = backup.export(uri, selected)
                AppLog.i("backup", "Backup saved, files: $n")
                _state.value = BackupUi(message = uiText(R.string.ui_320, n))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _state.value = BackupUi(message = uiText(R.string.ui_321, e.message ?: e))
            } finally {
                _pendingExports.value = backup.pendingExports()
            }
        }
    }

    fun preview(uri: Uri) {
        if (_state.value.busy) return
        _state.value = BackupUi(busy = true)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { backup.discard(prepared) }
                prepared = null
                val next = backup.prepare(uri)
                prepared = next
                _state.value = BackupUi(preview = next.preview)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.value = BackupUi(message = uiText(R.string.ui_322, e.message ?: e)) }
        }
    }

    fun cancelPreview() {
        if (_state.value.busy) return
        val old = prepared
        prepared = null
        _state.update { it.copy(preview = null) }
        viewModelScope.launch(Dispatchers.IO) { backup.discard(old) }
    }

    fun restore(selected: Set<BackupGroup>) {
        val copy = prepared ?: return
        if (_state.value.busy || selected.isEmpty()) return
        prepared = null // The running restore owns this directory until scheduling succeeds or fails.
        _state.value = BackupUi(busy = true)
        viewModelScope.launch {
            try {
                backup.scheduleRestore(copy, selected)
                _state.value = BackupUi(restored = true)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                prepared = copy
                _state.value = BackupUi(preview = copy.preview, message = uiText(R.string.ui_322, e.message ?: e))
            }
        }
    }

    fun clearMessage() { _state.update { it.copy(message = null) } }

    override fun onCleared() {
        backup.discard(prepared)
        super.onCleared()
    }
}
