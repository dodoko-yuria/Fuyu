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

class MistralTranslationService(
    private val client: OkHttpClient,
    private val json: Json,
    private val resolveSystemPrompt: (GeminiPromptMode, NovelTranslationPromptFamily) -> String,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) },
) {

    suspend fun translateBatch(
        segments: List<String>,
        params: MistralTranslationParams,
        onLog: ((String) -> Unit)? = null,
    ): List<String?>? {
        if (segments.isEmpty()) return emptyList()
        if (params.apiKey.isBlank()) return null
        if (params.model.isBlank()) return null

        val baseUrl = normalizeMistralBaseUrl(params.baseUrl)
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
            put("model", params.model.trim())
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
            params.reasoningEffort?.let { effort ->
                put("reasoning_effort", effort)
            }
            put("max_tokens", computeOpenAiStyleMaxTokens(segments))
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
                is MistralRequestOutcome.Failure -> {
                    onLog?.invoke(outcome.message)
                    return null
                }
                is MistralRequestOutcome.RateLimited -> {
                    if (attempt == MAX_ATTEMPTS) {
                        onLog?.invoke(
                            "Mistral rate limited (attempt $attempt/$MAX_ATTEMPTS): ${outcome.details}. No retries left",
                        )
                        return null
                    }
                    onLog?.invoke(
                        "Mistral rate limited (attempt $attempt/$MAX_ATTEMPTS): ${outcome.details}. " +
                            "Retrying in ${"%.1f".format(outcome.waitMs / 1000f)}s",
                    )
                    retryDelay(outcome.waitMs)
                }
                is MistralRequestOutcome.Success -> {
                    val payload = runCatching { json.parseToJsonElement(outcome.body) as? JsonObject }
                        .getOrNull()
                        ?: run {
                            onLog?.invoke("Mistral response is not valid JSON object")
                            onLog?.invoke("Mistral response payload: ${outcome.body.take(1200)}")
                            return null
                        }

                    val apiError = payload.extractApiErrorMessage()
                    if (apiError != null) {
                        onLog?.invoke(apiError)
                        onLog?.invoke("Mistral response payload: ${payload.toString().take(1200)}")
                        return null
                    }

                    val choice = payload["choices"]
                        .asArrayOrNull()
                        ?.firstOrNull()
                        ?.asObjectOrNull()
                        ?: run {
                            onLog?.invoke("Mistral response has no choices")
                            onLog?.invoke("Mistral response payload: ${payload.toString().take(1200)}")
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
        val basePrompt = resolveSystemPrompt(mode, family)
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
    ): MistralRequestOutcome {
        return runCatching {
            withIOContext {
                val request = POST(
                    url = "$baseUrl/chat/completions",
                    headers = headersOf(
                        "Content-Type",
                        "application/json",
                        "Authorization",
                        "Bearer $apiKey",
                    ),
                    body = requestBody.toRequestBody(jsonMime),
                )
                client.newCall(request).useTranslationResponse {
                    val rawBody = it.body?.string().orEmpty()
                    if (it.isSuccessful) reportTranslationUsage(rawBody)
                    if (!it.isSuccessful) {
                        val details = extractOpenAiApiErrorMessage(rawBody) ?: rawBody.take(1200)
                        if (it.code == 429) {
                            val hintSeconds = extractRetryAfterSeconds(rawBody)
                                ?: it.header("Retry-After")?.toDoubleOrNull()
                            return@useTranslationResponse MistralRequestOutcome.RateLimited(
                                waitMs = computeRateLimitDelayMs(attempt = attempt, hintSeconds = hintSeconds),
                                details = details,
                            )
                        }
                        return@useTranslationResponse MistralRequestOutcome.Failure(
                            "Mistral API error ${it.code}: $details",
                        )
                    }
                    MistralRequestOutcome.Success(rawBody)
                }
            }
        }.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException || error is TranslationRequestException) throw error
            MistralRequestOutcome.Failure("Mistral request exception: ${formatAiTranslationThrowableForLog(error)}")
        }
    }
}

private sealed interface MistralRequestOutcome {
    data class Success(val body: String) : MistralRequestOutcome
    data class RateLimited(val waitMs: Long, val details: String) : MistralRequestOutcome
    data class Failure(val message: String) : MistralRequestOutcome
}

private fun JsonObject.extractApiErrorMessage(): String? {
    val error = this["error"].asObjectOrNull() ?: return null
    val type = error["type"].asStringOrNull()
    val message = error["message"].asLooseStringOrNull().orEmpty().ifBlank { error.toString() }
    return if (type.isNullOrBlank()) {
        "Mistral API error: $message"
    } else {
        "Mistral API error $type: $message"
    }
}

private const val MAX_ATTEMPTS = 1
