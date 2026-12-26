package dev.fuyu.app.domain.library

import dev.fuyu.app.domain.manga.MangaId

@JvmInline
value class CategoryId(val value: String) {
    init {
        require(value.isNotBlank())
    }
}

data class MangaCategory(
    val id: CategoryId,
    val name: String,
    val position: Int,
)

data class CategoryState(
    val categories: List<MangaCategory> = emptyList(),
    val memberships: Map<MangaId, Set<CategoryId>> = emptyMap(),
) {
    fun normalized(): CategoryState {
        val normalizedCategories = categories
            .mapNotNull { category ->
                category.name.trim().takeIf(String::isNotEmpty)?.let { category.copy(name = it) }
            }
            .distinctBy(MangaCategory::id)
            .mapIndexed { index, category -> category.copy(position = index) }
        val validIds = normalizedCategories.mapTo(hashSetOf(), MangaCategory::id)
        val normalizedMemberships = memberships
            .mapValues { (_, ids) -> ids.intersect(validIds) }
            .filterValues { it.isNotEmpty() }
        return copy(categories = normalizedCategories, memberships = normalizedMemberships)
    }

    fun moveCategory(id: CategoryId, delta: Int): CategoryState {
        if (delta == 0) return normalized()
        val ordered = normalized().categories.toMutableList()
        val from = ordered.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in ordered.indices) return copy(categories = ordered)
        ordered.add(to, ordered.removeAt(from))
        return copy(categories = ordered).normalized()
    }

    fun deleteCategory(id: CategoryId): CategoryState {
        if (categories.none { it.id == id }) return normalized()
        return copy(
            categories = categories.filterNot { it.id == id },
            memberships = memberships
                .mapValues { (_, ids) -> ids - id }
                .filterValues { it.isNotEmpty() },
        ).normalized()
    }
}

object CategoryRules {
    fun normalizedName(raw: String): String? = raw.trim().takeIf(String::isNotEmpty)

    fun resolveActiveCategory(
        selectedId: CategoryId?,
        categories: List<MangaCategory>,
    ): CategoryId? {
        if (selectedId == null) return null
        return selectedId.takeIf { selected -> categories.any { it.id == selected } }
            ?: categories.firstOrNull()?.id
    }
}
