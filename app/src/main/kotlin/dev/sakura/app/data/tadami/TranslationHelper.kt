// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal val xmlSegmentStartRegex = Regex("(?i)<s\\s+i=['\"]\\d+['\"]>")
internal val xmlSegmentEndRegex = Regex("(?i)</s>")

fun String.trimNonXmlTail(): String {
    val source = trim()
    val start = xmlSegmentStartRegex.find(source)?.range?.first ?: return source
    val end = xmlSegmentEndRegex.findAll(source).lastOrNull()?.range?.last ?: return source
    if (end < start) return source
    return source.substring(start, end + 1).trim()
}

fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject
fun JsonElement?.asArrayOrNull(): JsonArray? = this as? JsonArray

fun JsonElement?.asStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return if (primitive.isString) primitive.content else null
}

fun JsonElement?.asLooseStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    return primitive.content.takeIf { it.isNotBlank() }
}

fun JsonElement?.extractTextCandidates(includeThinking: Boolean = false): List<String> {
    return when (this) {
        is JsonPrimitive -> {
            if (isString) {
                content.trim().takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
            } else {
                emptyList()
            }
        }
        is JsonArray -> flatMap { it.extractTextCandidates(includeThinking) }
        is JsonObject -> {
            val isThinking = this["type"].asStringOrNull()?.equals("thinking", ignoreCase = true) == true
            if (isThinking && !includeThinking) return emptyList()
            val direct = listOf("text", "content", "output_text")
                .flatMap { key -> this[key].extractTextCandidates(includeThinking) }
            val functionArgs = this["function"].asObjectOrNull()?.get("arguments")
                .extractTextCandidates(includeThinking)
            (direct + functionArgs).distinct()
        }
        else -> emptyList()
    }
}

private val retryAfterSecondsRegex =
    Regex("(?i)try\\s+again\\s+in\\s+([0-9]+(?:\\.[0-9]+)?)\\s*seconds?")

fun extractRetryAfterSeconds(raw: String): Double? {
    val match = retryAfterSecondsRegex.find(raw) ?: return null
    return match.groupValues.getOrNull(1)?.toDoubleOrNull()
}

fun computeRateLimitDelayMs(
    attempt: Int,
    hintSeconds: Double?,
): Long {
    if (hintSeconds != null) {
        val ms = ((hintSeconds + 0.3) * 1000.0).toLong()
        return ms.coerceIn(1_200L, 120_000L)
    }
    return when (attempt) {
        1 -> 2_000L
        2 -> 5_000L
        3 -> 15_000L
        else -> 60_000L
    }
}

/**
 * Extracts the assistant text from a standard OpenAI-style "choice" object.
 * Works for Mistral, OpenRouter, DeepSeek and similar providers.
 * The choice object is the first element from `response["choices"]`.
 */
internal fun JsonObject.extractOpenAiStyleChoiceContent(): String {
    val message = this["message"].asObjectOrNull()
    val content = message?.get("content")
    if (content is JsonPrimitive) return content.asStringOrNull().orEmpty()
    if (content is JsonArray) return content.joinToString("") { part ->
        if (part is JsonPrimitive) part.asStringOrNull().orEmpty()
        else {
            val obj = part.asObjectOrNull()
            val type = obj?.get("type").asStringOrNull()
            if (type == null || type in setOf("text", "output_text")) obj?.get("text").asStringOrNull().orEmpty()
            else ""
        }
    }
    return message?.get("text").asStringOrNull() ?: this["text"].asStringOrNull().orEmpty()
}

internal class GenerationRejected(val reason: String) : java.io.IOException("Generation rejected: $reason")

/** Non-normal stops must never turn arbitrary response text into a completed translation. */
internal fun parseGeneratedSegments(
    text: String, expected: Int, reason: String?, onLog: ((String) -> Unit)?,
): List<String?>? {
    val normalized = reason?.lowercase(java.util.Locale.ROOT)
    val allowed = normalized in setOf("stop", "length", "max_tokens")
    val safeReason = if (normalized in setOf("stop", "length", "max_tokens", "content_filter", "tool_calls", "safety", "recitation", "error", "incomplete")) normalized else "unknown"
    onLog?.invoke("generation reason=$safeReason; chars=${text.length}; expected=$expected")
    if (text.isNotEmpty()) onLog?.invoke("diagnostic-raw:" + text.take(1000))
    if (normalized in setOf("content_filter", "tool_calls", "safety", "recitation", "function_call")) throw GenerationRejected(safeReason.orEmpty())
    if (!allowed) return null
    val parsed = GeminiXmlSegmentParser.parse(text, expected)
    onLog?.invoke("parsed=${parsed.count { it != null }}/$expected; missing=${parsed.indices.filter { parsed[it] == null }}")
    return parsed
}

/**
 * Estimates a reasonable max_tokens value for standard chat-completion providers
 * (Mistral, OpenRouter, DeepSeek non-thinking, etc.).
 */
internal fun computeOpenAiStyleMaxTokens(
    segments: List<String>,
    minTokens: Int = 4_096,
    maxTokens: Int = 8_192,
): Int {
    val estimated = segments.sumOf { (it.length / 2).coerceAtLeast(32) } + segments.size * 24
    return estimated.coerceIn(minTokens, maxTokens)
}
