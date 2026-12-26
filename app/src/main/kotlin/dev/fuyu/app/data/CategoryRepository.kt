package dev.fuyu.app.data

import dev.fuyu.app.domain.library.CategoryId
import dev.fuyu.app.domain.library.CategoryRules
import dev.fuyu.app.domain.library.CategoryState
import dev.fuyu.app.domain.library.MangaCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

class CategoryRepository(private val database: FuyuDatabase) {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(CategoryState())
    val state: StateFlow<CategoryState> = _state.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                try {
                    _state.value = database.readCategoryState()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _loadFailed.value = true
                } finally {
                    _isLoaded.value = true
                }
            }
        }
    }

    suspend fun create(rawName: String): CategoryId? = mutex.withLock {
        requireAvailable()
        val name = CategoryRules.normalizedName(rawName) ?: return@withLock null
        val old = _state.value
        val id = CategoryId(UUID.randomUUID().toString())
        val category = MangaCategory(id, name, old.categories.size)
        withContext(Dispatchers.IO) { database.insertCategory(category) }
        _state.value = old.copy(categories = old.categories + category).normalized()
        id
    }

    suspend fun rename(id: CategoryId, rawName: String): Boolean = mutex.withLock {
        requireAvailable()
        val name = CategoryRules.normalizedName(rawName) ?: return@withLock false
        if (_state.value.categories.none { it.id == id }) return@withLock false
        val changed = withContext(Dispatchers.IO) { database.renameCategory(id, name) }
        if (changed) {
            _state.value = _state.value.copy(
                categories = _state.value.categories.map { category ->
                    if (category.id == id) category.copy(name = name) else category
                },
            ).normalized()
        }
        changed
    }

    suspend fun move(id: CategoryId, delta: Int): Boolean = mutex.withLock {
        requireAvailable()
        val old = _state.value
        val next = old.moveCategory(id, delta)
        if (next.categories == old.categories) return@withLock false
        withContext(Dispatchers.IO) {
            database.writeCategoryOrder(next.categories.map(MangaCategory::id))
        }
        _state.value = next
        true
    }

    suspend fun delete(id: CategoryId): Boolean = mutex.withLock {
        requireAvailable()
        if (_state.value.categories.none { it.id == id }) return@withLock false
        val removed = withContext(Dispatchers.IO) { database.deleteCategory(id) }
        if (removed) _state.value = _state.value.deleteCategory(id)
        removed
    }

    private fun requireAvailable() {
        check(_isLoaded.value && !_loadFailed.value) { "Categories are not available" }
    }
}
