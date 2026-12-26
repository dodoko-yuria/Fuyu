package dev.sakura.plugin

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class NetEntry(
    val time: Long, val method: String, val url: String, val status: Int?,
    val contentType: String?, val bytes: Int, val ms: Long, val error: String?, val snippet: String?,
)

/** Сайт отдал страницу защиты (Cloudflare / DDoS-Guard): её нужно пройти в WebView. */
data class Challenge(val url: String, val userAgent: String, val host: String)

/** Журнал запросов плагинов и очередь сайтов, требующих проверки в браузере. */
object NetworkLog {
    private const val MAX = 80
    private val _entries = MutableStateFlow<List<NetEntry>>(emptyList())
    val entries: StateFlow<List<NetEntry>> = _entries.asStateFlow()

    private val _challenge = MutableStateFlow<Challenge?>(null)
    val challenge: StateFlow<Challenge?> = _challenge.asStateFlow()
    private val challenges = LinkedHashMap<String, Challenge>()

    fun add(e: NetEntry) {
        if (!AppLog.enabled) return // «Вести логи» выключено
        _entries.update { (listOf(e) + it).take(MAX) }
    }
    fun clear() { _entries.value = emptyList() }
    @Synchronized fun setChallenge(c: Challenge) {
        if (challenges.size < MAX) challenges.putIfAbsent(c.url, c)
        _challenge.value = challenges.values.firstOrNull()
    }
    @Synchronized fun dismissChallenge(expected: Challenge) {
        if (challenges[expected.url] == expected) challenges.remove(expected.url)
        _challenge.value = challenges.values.firstOrNull()
    }
}
