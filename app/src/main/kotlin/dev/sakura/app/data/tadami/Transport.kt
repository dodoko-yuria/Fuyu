package dev.sakura.app.data.tadami

import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Adapter for Tadami's network primitives; no global interceptors or source cookies.
internal val jsonMime = "application/json; charset=utf-8".toMediaType()
internal fun GET(url: String, headers: Headers = Headers.Builder().build()): Request =
    Request.Builder().url(url).headers(headers).get().build()
internal fun POST(url: String, headers: Headers = Headers.Builder().build(), body: RequestBody): Request =
    Request.Builder().url(url).headers(headers).post(body).build()
internal suspend fun <T> withIOContext(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
internal suspend fun Call.await(): Response {
    kotlinx.coroutines.currentCoroutineContext()[TranslationRequestSpacing]?.waitTurn()
    return suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, value, _ -> value.close() }
        }
    })
    }
}

/** Keep cancellation linked after headers have arrived, including blocking response-body reads. */
internal suspend fun <T> Call.useResponse(block: suspend (Response) -> T): T = linkedResponse(false, block)
internal suspend fun <T> Call.useTranslationResponse(block: suspend (Response) -> T): T = linkedResponse(true, block)

private suspend fun <T> Call.linkedResponse(translation: Boolean, block: suspend (Response) -> T): T = kotlinx.coroutines.coroutineScope {
    val completed = java.util.concurrent.atomic.AtomicBoolean(false)
    val call = this@linkedResponse
    val cancellation = launch(kotlinx.coroutines.Dispatchers.Unconfined, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        try { kotlinx.coroutines.awaitCancellation() }
        finally { if (!completed.get()) call.cancel() }
    }
    try { (if (translation) call.awaitTranslation() else call.await()).use { block(it) } }
    finally {
        completed.set(true)
        cancellation.cancel()
        cancellation.join()
    }
}

/** HTTP status and Retry-After are retained without storing response bodies or credentials. */
internal class TranslationRequestException(
    val status: Int?,
    val retryable: Boolean,
    val retryAfterMs: Long = 0L,
    cause: IOException? = null,
) : IOException(if (status != null) "HTTP $status" else "Translation network failure", cause)

internal suspend fun Call.awaitTranslation(): Response {
    val response = try {
        await()
    } catch (e: IOException) {
        val retryable = e !is javax.net.ssl.SSLHandshakeException &&
            e !is javax.net.ssl.SSLPeerUnverifiedException &&
            e !is java.net.ProtocolException
        throw TranslationRequestException(null, retryable, cause = e)
    }
    if (response.isSuccessful) return response
    response.use {
        val status = it.code
        val retryAfter = it.header("Retry-After")?.trim()
        val wait = retryAfter?.toLongOrNull()?.coerceIn(0L, Long.MAX_VALUE / 1000)?.times(1000)
            ?: retryAfter?.let { value ->
                runCatching {
                    (java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0L)
                }.getOrNull()
            } ?: 0L
        if (status == 429 || (status == 503 && wait > 0)) {
            kotlinx.coroutines.currentCoroutineContext()[TranslationRequestSpacing]?.pauseFor(maxOf(wait, 1_000L))
        }
        throw TranslationRequestException(status, status == 408 || status == 429 || status in 500..599, wait)
    }
}

internal class TranslationRequestGate {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private data class ProviderWindow(var lastStart: Long = 0L, var pausedUntil: Long = 0L)
    private val windows = hashMapOf<String, ProviderWindow>()
    fun spacing(provider: String, ms: Int, usage: (Long) -> Unit) =
        TranslationRequestSpacing(this, provider, ms.coerceIn(0, 5000), usage)

    suspend fun pauseFor(provider: String, millis: Long) = lock.withLock {
        val now = android.os.SystemClock.elapsedRealtime()
        val window = windows.getOrPut(provider) { ProviderWindow() }
        window.pausedUntil = maxOf(window.pausedUntil, now + millis.coerceAtMost(Long.MAX_VALUE - now))
    }

    suspend fun waitTurn(provider: String, ms: Int) {
        while (true) {
            val wait = lock.withLock {
                val now = android.os.SystemClock.elapsedRealtime()
                val window = windows.getOrPut(provider) { ProviderWindow() }
                val remaining = maxOf(window.pausedUntil, window.lastStart + ms) - now
                if (remaining <= 0) window.lastStart = now
                remaining
            }
            if (wait <= 0) return
            if (wait > 600_000L) throw TranslationRequestException(429, false, wait)
            kotlinx.coroutines.delay(wait)
        }
    }
}

internal class TranslationRequestSpacing(
    private val gate: TranslationRequestGate, private val provider: String, private val ms: Int, val usage: (Long) -> Unit,
) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<TranslationRequestSpacing>
    suspend fun waitTurn() = gate.waitTurn(provider, ms)
    suspend fun pauseFor(millis: Long) = gate.pauseFor(provider, millis)
}

internal suspend fun reportTranslationUsage(body: String) {
    val report = kotlinx.coroutines.currentCoroutineContext()[TranslationRequestSpacing]?.usage ?: return
    val tokens = runCatching {
        val root = org.json.JSONObject(body)
        val open = root.optJSONObject("usage")
        val gemini = root.optJSONObject("usageMetadata")
        when {
            open != null -> open.optLong("total_tokens").takeIf { it > 0 } ?: (open.optLong("prompt_tokens") + open.optLong("completion_tokens"))
            gemini != null -> gemini.optLong("totalTokenCount").takeIf { it > 0 } ?: (gemini.optLong("promptTokenCount") + gemini.optLong("candidatesTokenCount"))
            root.has("prompt_eval_count") || root.has("eval_count") -> root.optLong("prompt_eval_count") + root.optLong("eval_count")
            else -> 0L
        }
    }.getOrDefault(0L)
    if (tokens > 0) report(tokens)
}

// Settings types from Tadami, independent of its preference/i18n framework.
enum class GeminiPromptMode { CLASSIC, ADULT_18 }
enum class NovelTranslationStylePreset { PROFESSIONAL, LITERARY, CONVERSATIONAL, VULGAR_18, MINIMAL }
enum class NovelTranslationProvider { GEMINI, GEMINI_PRIVATE, OPENROUTER, DEEPSEEK, MISTRAL, NVIDIA, OLLAMA_CLOUD }
internal fun String.normalizeGeminiModelId(): String = removePrefix("models/").trim()
