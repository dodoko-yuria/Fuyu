// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

/** Stable IDs are independent of the theme mode and the saved custom accent. */
enum class ThemePalette(val id: String, val accent: Int? = null) {
    DYNAMIC("dynamic"),
    BLUE("blue", DEFAULT_ACCENT),
    RED("red", 0xFFE53935.toInt()),
    ORANGE("orange", 0xFFFB8C00.toInt()),
    YELLOW("yellow", 0xFFFDD835.toInt()),
    GREEN("green", 0xFF43A047.toInt()),
    TEAL("teal", 0xFF00ACC1.toInt()),
    PURPLE("purple", 0xFF8E24AA.toInt()),
    PINK("pink", 0xFFEC407A.toInt()),
    CUSTOM("custom");

    companion object {
        val cards = entries.toList()
        private val retired = setOf("totoro", "expressive", "miku", "frost_night", "christmas", "aurora")

        fun restore(id: String?, materialYou: Boolean, accent: Int = DEFAULT_ACCENT, sdk: Int = 31, legacy: Boolean = true): ThemePalette {
            if (id in retired && sdk >= 31) return DYNAMIC
            if (id == DYNAMIC.id) return DYNAMIC
            val preset = entries.firstOrNull { it.accent == accent }
            if (id == CUSTOM.id) return if (legacy) preset ?: CUSTOM else CUSTOM
            entries.firstOrNull { it.id == id }?.let { return it }
            if (id == null && materialYou) return DYNAMIC
            return preset ?: CUSTOM
        }
    }
}
