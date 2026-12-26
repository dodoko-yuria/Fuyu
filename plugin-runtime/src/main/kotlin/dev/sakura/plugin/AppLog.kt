package dev.sakura.plugin

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel(val letter: Char) { DEBUG('D'), INFO('I'), WARN('W'), ERROR('E') }

data class LogEntry(val time: Long, val level: LogLevel, val tag: String, val message: String)

/**
 * Журнал приложения: события плагинов, сети, кэша, читалки и необработанные падения.
 * Три выключателя: «вести логи» (по умолчанию вкл.), «подробные» — уровень DEBUG (выкл.), «писать в файл» (выкл.).
 * В памяти хранятся последние [MAX_MEMORY] записей; файл `logs/sakura.log` ротируется при превышении ~1 МБ.
 */
object AppLog {
    private const val MAX_MEMORY = 2000
    private const val FILE_LIMIT = 1_000_000L

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val _enabled = MutableStateFlow(true)
    val enabledFlow: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _verbose = MutableStateFlow(false)
    val verboseFlow: StateFlow<Boolean> = _verbose.asStateFlow()
    private val _toFile = MutableStateFlow(false)
    val toFileFlow: StateFlow<Boolean> = _toFile.asStateFlow()

    val enabled: Boolean get() = _enabled.value

    private var prefs: SharedPreferences? = null
    private var logDir: File? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileLock = Any()

    /** Вызывается один раз при старте приложения. Заодно ставит перехватчик необработанных падений. */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("sakura_logs", Context.MODE_PRIVATE)
        prefs = p
        _enabled.value = p.getBoolean("enabled", true)
        _verbose.value = p.getBoolean("verbose", false)
        _toFile.value = p.getBoolean("toFile", false)
        logDir = File(context.filesDir, "logs").apply { mkdirs() }

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(LogLevel.ERROR, "crash", "Uncaught exception in thread ${thread.name}", error, syncFile = true) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun setEnabled(v: Boolean) { _enabled.value = v; prefs?.edit()?.putBoolean("enabled", v)?.apply() }
    fun setVerbose(v: Boolean) { _verbose.value = v; prefs?.edit()?.putBoolean("verbose", v)?.apply() }
    fun setToFile(v: Boolean) { _toFile.value = v; prefs?.edit()?.putBoolean("toFile", v)?.apply() }

    fun d(tag: String, msg: String) = record(LogLevel.DEBUG, tag, msg, null)
    fun i(tag: String, msg: String) = record(LogLevel.INFO, tag, msg, null)
    fun w(tag: String, msg: String, t: Throwable? = null) = record(LogLevel.WARN, tag, msg, t)
    fun e(tag: String, msg: String, t: Throwable? = null) = record(LogLevel.ERROR, tag, msg, t)

    fun clear() {
        _entries.value = emptyList()
        synchronized(fileLock) { logDir?.listFiles()?.forEach { it.delete() } }
    }

    /** Весь журнал текстом (для «Копировать» и «Поделиться»). */
    fun exportText(): String = _entries.value.joinToString("\n") { format(it, withDate = true) }

    fun format(e: LogEntry, withDate: Boolean = false): String {
        val pattern = if (withDate) "yyyy-MM-dd HH:mm:ss.SSS" else "HH:mm:ss.SSS"
        return "${SimpleDateFormat(pattern, Locale.US).format(Date(e.time))} ${e.level.letter}/${e.tag}: ${e.message}"
    }

    private fun record(level: LogLevel, tag: String, msg: String, t: Throwable?, syncFile: Boolean = false) {
        if (!_enabled.value) return
        if (level == LogLevel.DEBUG && !_verbose.value) return
        val text = sanitize(if (t == null) msg else "$msg\n${summarize(t)}")
        val safeTag = sanitize(tag).take(100)
        val entry = LogEntry(System.currentTimeMillis(), level, safeTag, text)
        _entries.update { previous ->
            val first = (previous.size + 1 - MAX_MEMORY).coerceAtLeast(0)
            ArrayList<LogEntry>(previous.size - first + 1).apply {
                addAll(previous.subList(first, previous.size))
                add(entry)
            }
        }
        runCatching {
            Log.println(
                when (level) { LogLevel.DEBUG -> Log.DEBUG; LogLevel.INFO -> Log.INFO; LogLevel.WARN -> Log.WARN; LogLevel.ERROR -> Log.ERROR },
                "Sakura/$safeTag", text,
            )
        }
        if (_toFile.value) {
            if (syncFile) appendToFile(entry) else ioScope.launch { appendToFile(entry) }
        }
    }

    private fun summarize(error: Throwable): String {
        val chain = ArrayList<Throwable>()
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        while (current != null && seen.add(current)) {
            chain.add(current)
            current = current.cause
        }
        val selected = if (chain.size > 6) chain.take(2) + chain.takeLast(4) else chain
        return selected.mapIndexed { index, cause ->
            buildString {
                if (index > 0) append("Caused by: ")
                append(cause.javaClass.name)
                cause.message?.let { append(": ").append(it.take(500)) }
                for (frame in cause.stackTrace.take(if (index == 0) 24 else 8)) append("\n\tat ").append(frame)
            }
        }.joinToString("\n")
    }

    private fun sanitize(value: String): String {
        val safeUrls = WEB_ADDRESS.replace(value.take(20_000)) { match ->
            val url = runCatching { java.net.URI(match.value) }.getOrNull()
            val host = url?.host
            if (host == null) "[URL]" else "${url.scheme}://$host"
        }
        return CREDENTIAL.replace(safeUrls) { "${it.groupValues[1]}=[redacted]" }
    }

    private val WEB_ADDRESS = Regex("""(?i)https?://[^\s<>"']+""")
    private val CREDENTIAL = Regex(
        """(?i)["']?(authorization|proxy-authorization|cookie|set-cookie|(?:x-)?api[-_ ]?key|access[-_ ]?token|refresh[-_ ]?token|password)["']?\s*[:=]\s*[^\r\n]*""",
    )

    private fun appendToFile(e: LogEntry) {
        val dir = logDir ?: return
        synchronized(fileLock) {
            runCatching {
                val f = File(dir, "sakura.log")
                if (f.length() > FILE_LIMIT) {
                    val old = File(dir, "sakura.log.1")
                    old.delete()
                    f.renameTo(old)
                }
                f.appendText(format(e, withDate = true) + "\n")
            }
        }
    }
}
