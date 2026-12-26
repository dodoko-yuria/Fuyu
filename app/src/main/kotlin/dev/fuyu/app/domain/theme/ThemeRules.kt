package dev.fuyu.app.domain.theme

enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    AMOLED("amoled");

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

object AccentColorRules {
    fun parseHex(raw: String): Int? {
        val digits = raw.trim().removePrefix("#")
        if (digits.length != 6 && digits.length != 8) return null
        if (digits.any { it.digitToIntOrNull(16) == null }) return null
        val parsed = digits.toLongOrNull(16) ?: return null
        return if (digits.length == 6) (0xFF000000L or parsed).toInt() else parsed.toInt()
    }
}
