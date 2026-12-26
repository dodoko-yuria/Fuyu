package dev.sakura.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import java.util.Locale

/** App locale is independent of source and translation languages. */
object UiLanguage {
    private const val PREFS = "sakura_ui_language"
    private const val KEY = "language"
    @Volatile private lateinit var localized: Context
    fun selected(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY, "system")?.takeIf { it in setOf("system", "ru", "en") } ?: "system"

    fun wrap(context: Context): Context {
        val code = selected(context).let { if (it == "system") Resources.getSystem().configuration.locales[0].language else it }
        val locale = Locale.forLanguageTag(if (code == "en") "en" else "ru")
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config)
    }

    fun init(context: Context) { localized = wrap(context.applicationContext) }

    fun select(context: Context, code: String) {
        require(code in setOf("system", "ru", "en"))
        if (selected(context) == code) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, code).apply()
        init(context)
        var current = context
        while (current is ContextWrapper && current !is Activity) current = current.baseContext
        (current as? Activity)?.recreate()
    }

    fun text(@StringRes id: Int, vararg args: Any?): String = if (args.isEmpty()) localized.getString(id) else localized.getString(id, *args)
    fun quantity(@PluralsRes id: Int, count: Int, vararg args: Any?): String = localized.resources.getQuantityString(id, count, *args)
}

fun uiText(@StringRes id: Int, vararg args: Any?): String = UiLanguage.text(id, *args)
