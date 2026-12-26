package dev.fuyu.app.domain.navigation

object MainTabIds {
    const val HISTORY = "history"
    const val LIBRARY = "library"
    const val FEED = "feed"
    const val SOURCES = "sources"
    const val SETTINGS = "settings"

    val stableOrder = listOf(HISTORY, LIBRARY, FEED, SOURCES, SETTINGS)
    val availableNow = setOf(LIBRARY, SETTINGS)
}

enum class LibraryLayout(val id: String) {
    GRID("grid"),
    LIST("list");

    companion object {
        fun fromId(id: String?): LibraryLayout =
            entries.firstOrNull { it.id == id } ?: GRID
    }
}

object NavigationRules {
    fun normalizeTabOrder(saved: List<String>?): List<String> {
        val valid = saved.orEmpty().filter { it in MainTabIds.stableOrder }.distinct()
        return valid + MainTabIds.stableOrder.filterNot(valid::contains)
    }

    fun moveTab(order: List<String>, tabId: String, delta: Int): List<String> {
        if (delta == 0) return normalizeTabOrder(order)
        val normalized = normalizeTabOrder(order).toMutableList()
        val from = normalized.indexOf(tabId)
        val to = from + delta
        if (from < 0 || to !in normalized.indices) return normalized
        normalized.add(to, normalized.removeAt(from))
        return normalized
    }

    fun resolveStartupTab(startupId: String?, availableIds: Set<String>): String {
        startupId?.takeIf { it in availableIds }?.let { return it }
        return MainTabIds.LIBRARY.takeIf { it in availableIds }
            ?: availableIds.firstOrNull()
            ?: MainTabIds.LIBRARY
    }

    fun resolveSelectedTab(
        selectedId: String?,
        orderedIds: List<String>,
        availableIds: Set<String>,
    ): String {
        val visibleIds = orderedIds.filter { it in availableIds }
        selectedId?.takeIf { it in visibleIds }?.let { return it }
        return resolveStartupTab(null, visibleIds.toSet())
    }
}
