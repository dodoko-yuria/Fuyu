// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami

import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

class OpenRouterTranslationService(
    private val client: OkHttpClient,
    private val json: Json,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
) {

    suspend fun translateBatch(
        segments: List<String>,
        params: OpenRouterTranslationParams,
        onLog: ((String) -> Unit)? = null,
    ): List<String?>? {
        if (segments.isEmpty()) return emptyList()
        if (params.apiKey.isBlank()) return null

        val model = params.model.trim()
        if (model.isBlank()) return null

        val baseUrl = normalizeOpenRouterBaseUrl(params.baseUrl)
        if (baseUrl.isBlank()) return null

        val taggedInput = segments.mapIndexed { index, text ->
            "<s i='$index'>$text</s>"
        }.joinToString("\n")
        val promptFamily = resolveNovelTranslationPromptFamily(params.targetLang)
        val systemPrompt = buildSystemPrompt(
            mode = params.promptMode,
            modifiers = params.promptModifiers,
            family = promptFamily,
        )
        val userPrompt = buildUserPrompt(
            sourceLang = params.sourceLang,
            targetLang = params.targetLang,
            taggedInput = taggedInput,
            family = promptFamily,
        )
        val requestBody = buildJsonObject {
            put("model", model)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        },
                    )
                },
            )
            put("temperature", params.temperature)
            put("top_p", params.topP)
            params.reasoningEffort
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) }
                ?.let { effort ->
                    put(
                        "reasoning",
                        buildJsonObject {
                            put("effort", effort)
                            put("exclude", true)
                        },
                    )
                }
            put("max_tokens", computeOpenAiStyleMaxTokens(segments, minTokens = 4_096, maxTokens = 16_384))
            put("stream", false)
        }

        onLog?.invoke("request budget=${requestBody["max_tokens"]?.asLooseStringOrNull() ?: "unknown"}; inputChars=${segments.sumOf { it.length }}")
        for (attempt in 1..MAX_ATTEMPTS) {
            when (
                val outcome = executeRequest(
                    baseUrl = baseUrl,
                    apiKey = params.apiKey,
                    requestBody = requestBody.toString(),
                    attempt = attempt,
                )
            ) {
                is OpenRouterRequestOutcome.Failure -> {
                    onLog?.invoke(outcome.message)
                    return null
                }
                is OpenRouterRequestOutcome.RateLimited -> {
                    if (attempt == MAX_ATTEMPTS) {
                        onLog?.invoke(
                            "OpenRouter rate limited (attempt $attempt/$MAX_ATTEMPTS): ${outcome.details}. No retries left",
                        )
                        return null
                    }
                    onLog?.invoke(
                        "OpenRouter rate limited (attempt $attempt/$MAX_ATTEMPTS): ${outcome.details}. " +
                            "Retrying in ${"%.1f".format(outcome.waitMs / 1000f)}s",
                    )
                    retryDelay(outcome.waitMs)
                }
                is OpenRouterRequestOutcome.Success -> {
                    val payload = runCatching { json.parseToJsonElement(outcome.body) as? JsonObject }
                        .getOrNull()
                        ?: run {
                            onLog?.invoke("OpenRouter response is not valid JSON object")
                            onLog?.invoke("OpenRouter response payload: ${outcome.body.take(1200)}")
                            return null
                        }

                    val apiError = payload.extractApiErrorMessage()
                    if (apiError != null) {
                        onLog?.invoke(apiError)
                        onLog?.invoke("OpenRouter response payload: ${payload.toString().take(1200)}")
                        return null
                    }

                    val choice = payload["choices"]
                        .asArrayOrNull()
                        ?.firstOrNull()
                        ?.asObjectOrNull()
                        ?: run {
                            onLog?.invoke("OpenRouter response has no choices")
                            onLog?.invoke("OpenRouter response payload: ${payload.toString().take(1200)}")
                            return null
                        }

                    return parseGeneratedSegments(choice.extractOpenAiStyleChoiceContent(), segments.size, choice["finish_reason"].asStringOrNull(), onLog)
                }
            }
        }

        return null
    }

    private fun buildSystemPrompt(
        mode: GeminiPromptMode,
        modifiers: String,
        family: NovelTranslationPromptFamily,
    ): String {
        val basePrompt = when (mode) {
            GeminiPromptMode.CLASSIC -> when (family) {
                NovelTranslationPromptFamily.RUSSIAN -> GeminiPromptResolver.CLASSIC_SYSTEM_PROMPT
                NovelTranslationPromptFamily.ENGLISH -> GeminiPromptResolver.CLASSIC_SYSTEM_PROMPT_EN
            }
            GeminiPromptMode.ADULT_18 -> when (family) {
                NovelTranslationPromptFamily.RUSSIAN -> GeminiPromptResolver.CLASSIC_SYSTEM_PROMPT
                NovelTranslationPromptFamily.ENGLISH -> GeminiPromptResolver.CLASSIC_SYSTEM_PROMPT_EN
            }
        }
        return if (modifiers.isBlank()) {
            basePrompt
        } else {
            basePrompt + "\n\n" + modifiers.trim()
        }
    }

    private fun buildUserPrompt(
        sourceLang: String,
        targetLang: String,
        taggedInput: String,
        family: NovelTranslationPromptFamily,
    ): String {
        return buildNovelTranslationUserPrompt(
            sourceLang = sourceLang,
            targetLang = targetLang,
            taggedInput = taggedInput,
            family = family,
        )
    }

    private suspend fun executeRequest(
        baseUrl: String,
        apiKey: String,
        requestBody: String,
        attempt: Int,
    ): OpenRouterRequestOutcome {
        return runCatching {
            withIOContext {
                val request = POST(
                    url = "$baseUrl/chat/completions",
                    headers = headersOf(
                        "Content-Type",
                        "application/json",
                        "Authorization",
                        "Bearer $apiKey",
                        "HTTP-Referer",
                        "https://aniyomi.org",
                        "X-Title",
                        "Aniyomi Novel Reader",
                    ),
                    body = requestBody.toRequestBody(jsonMime),
                )
                client.newCall(request).useTranslationResponse {
                    val rawBody = it.body?.string().orEmpty()
                    if (it.isSuccessful) reportTranslationUsage(rawBody)
                    if (!it.isSuccessful) {
                        val details = extractApiErrorMessage(rawBody) ?: rawBody.take(1200)
                        if (it.code == 429) {
                            val hintSeconds = extractRetryAfterSeconds(rawBody)
                                ?: it.header("Retry-After")?.toDoubleOrNull()
                            return@useTranslationResponse OpenRouterRequestOutcome.RateLimited(
                                waitMs = computeRateLimitDelayMs(attempt = attempt, hintSeconds = hintSeconds),
                                details = details,
                            )
                        }
                        return@useTranslationResponse OpenRouterRequestOutcome.Failure(
                            "OpenRouter API error ${it.code}: $details",
                        )
                    }
                    OpenRouterRequestOutcome.Success(rawBody)
                }
            }
        }.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException || error is TranslationRequestException) throw error
            OpenRouterRequestOutcome.Failure(
                "OpenRouter request exception: ${formatAiTranslationThrowableForLog(error)}",
            )
        }
    }
}

private sealed interface OpenRouterRequestOutcome {
    data class Success(val body: String) : OpenRouterRequestOutcome
    data class RateLimited(val waitMs: Long, val details: String) : OpenRouterRequestOutcome
    data class Failure(val message: String) : OpenRouterRequestOutcome
}

private fun normalizeOpenRouterBaseUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/')
    if (trimmed.isBlank()) return ""
    val lower = trimmed.lowercase()
    return when {
        lower.endsWith("/api/v1") -> trimmed
        lower.endsWith("/v1") -> trimmed
        else -> "$trimmed/api/v1"
    }
}

private fun JsonObject.extractApiErrorMessage(): String? {
    val error = this["error"].asObjectOrNull() ?: return null
    val code = error["code"].asStringOrNull()
    val message = error["message"].asLooseStringOrNull().orEmpty().ifBlank { error.toString() }
    return if (code.isNullOrBlank()) {
        "OpenRouter API error: $message"
    } else {
        "OpenRouter API error $code: $message"
    }
}

private fun extractApiErrorMessage(rawBody: String): String? {
    val text = rawBody.trim()
    if (text.isBlank()) return null
    return runCatching {
        val payload = openRouterErrorJson.parseToJsonElement(text) as? JsonObject
        payload?.extractApiErrorMessage()
    }.getOrNull()
}

private const val MAX_ATTEMPTS = 1
private val openRouterErrorJson = Json { ignoreUnknownKeys = true }
