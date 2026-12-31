// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

/** Stable IDs are stored independently of the light/dark mode and the custom accent. */
enum class ThemePalette(val id: String, val accent: Int?, val container: Int?, val winter: Boolean = false) {
    TOTORO("totoro", 0xFFAACBFF.toInt(), 0xFF303338.toInt()),
    DYNAMIC("dynamic", null, null),
    EXPRESSIVE("expressive", 0xFFB3C9FF.toInt(), 0xFF40465A.toInt()),
    MIKU("miku", 0xFF72DCE2.toInt(), 0xFF303737.toInt()),
    FROST_NIGHT("frost_night", 0xFFA9CCFF.toInt(), 0xFF243E67.toInt(), true),
    CHRISTMAS("christmas", 0xFFFFB4AB.toInt(), 0xFF632D32.toInt(), true),
    AURORA("aurora", 0xFF79E5C5.toInt(), 0xFF154B45.toInt(), true),
    CUSTOM("custom", null, null);

    companion object {
        val cards = entries.filter { it != CUSTOM }

        /** Missing and future IDs retain the previous installation's appearance. */
        fun restore(id: String?, materialYou: Boolean): ThemePalette =
            entries.firstOrNull { it.id == id } ?: if (materialYou) DYNAMIC else CUSTOM
    }
}
