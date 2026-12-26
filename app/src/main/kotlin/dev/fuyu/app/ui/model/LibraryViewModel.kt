package dev.fuyu.app.ui.model

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.CategoryRepository
import dev.fuyu.app.domain.library.CategoryId
import dev.fuyu.app.domain.library.CategoryState
import dev.fuyu.app.domain.navigation.LibraryLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LibraryViewModel(
    private val categories: CategoryRepository,
    private val preferences: AppThemePrefs,
) : ViewModel() {
    val categoryState: StateFlow<CategoryState> = categories.state
    val categoriesLoaded: StateFlow<Boolean> = categories.isLoaded
    val categoriesLoadFailed: StateFlow<Boolean> = categories.loadFailed
    val layout: StateFlow<LibraryLayout> = preferences.libraryLayout

    private val _operationFailed = MutableStateFlow(false)
    val operationFailed = _operationFailed.asStateFlow()

    fun setLayout(layout: LibraryLayout) = preferences.setLibraryLayout(layout)

    fun createCategory(name: String) = runCategoryOperation { categories.create(name); Unit }

    fun renameCategory(id: CategoryId, name: String) = runCategoryOperation { categories.rename(id, name) }

    fun moveCategory(id: CategoryId, delta: Int) = runCategoryOperation { categories.move(id, delta) }

    fun deleteCategory(id: CategoryId) = runCategoryOperation { categories.delete(id) }

    private fun runCategoryOperation(operation: suspend () -> Unit) {
        viewModelScope.launch {
            _operationFailed.value = false
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _operationFailed.value = true
            }
        }
    }
}
