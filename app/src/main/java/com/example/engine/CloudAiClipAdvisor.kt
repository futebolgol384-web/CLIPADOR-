package com.example.engine

import com.example.data.ClipEntity
import com.example.data.VideoEntity
import com.example.model.AiConnectionStatus
import com.example.model.AiLabAnalysisResult
import com.example.model.AiProvider
import com.example.model.CaptionSegment
import com.example.model.CaptionWordTiming
import com.example.model.ProviderTelemetry
import com.example.model.StudioSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.ceil

/**
 * Cloud AI client for Groq and Google Gemini using end-user API keys.
 * Captures real token usage from response bodies (`usage` / `usageMetadata`) and
 * real rate-limit headers (`x-ratelimit-*` on Groq) without fabricating unavailable quota numbers.
 */
object CloudAiClipAdvisor {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    data class HttpResponseData(
        val code: Int,
        val body: String,
        val headers: Map<String, String>,
        val latencyMs: Long
    )

    private class CloudHttpException(
        val httpCode: Int,
        val rawBody: String,
        val headers: Map<String, String>,
        val latencyMs: Long,
        message: String
    ) : IllegalStateException(message)

    data class TokenUsageMetrics(
        val promptTokens: Int?,
        val completionTokens: Int?,
        val totalTokens: Int?
    )

    data class ConnectionTestOutcome(
        val telemetry: ProviderTelemetry,
        val tokensUsed: Int,
        val requestsCount: Int,
        val message: String
    )

    data class AiAnalysisOutcome(
        val result: AiLabAnalysisResult,
        val telemetry: ProviderTelemetry,
        val tokensUsed: Int
    )

    class AiAnalysisException(
        val telemetry: ProviderTelemetry,
        message: String,
        cause: Throwable? = null
    ) : IllegalStateException(message, cause)

    data class SmartSelectionDecision(
        val primary: AiProvider?,
        val fallback: AiProvider?,
        val reason: String
    )

    data class GroqWhisperOutcome(
        val segments: List<CaptionSegment>,
        val telemetry: ProviderTelemetry,
        val wordsCount: Int,
        val modelUsed: String
    )

    private val PREFERRED_GROQ_MODELS = listOf(
        "llama-3.3-70b-versatile",
        "meta-llama/llama-4-maverick-17b-128e-instruct",
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "openai/gpt-oss-120b",
        "llama-3.1-8b-instant",
        "openai/gpt-oss-20b",
        "qwen/qwen3-32b"
    )

    private val FALLBACK_GEMINI_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.5-flash"
    )

    fun chooseSmartProvider(
        settings: StudioSettings,
        telemetryMap: Map<AiProvider, ProviderTelemetry>
    ): SmartSelectionDecision {
        val groqHasKey = settings.groqApiKey.isNotBlank()
        val geminiHasKey = settings.geminiApiKey.isNotBlank()

        if (!groqHasKey && !geminiHasKey) {
            return SmartSelectionDecision(
                primary = null,
                fallback = null,
                reason = "Nenhuma chave API configurada."
            )
        }

        if (!settings.smartAiMode) {
            val chosen = settings.aiProvider
            val other = if (chosen == AiProvider.GROQ) AiProvider.GEMINI else AiProvider.GROQ
            return if (settings.keyFor(chosen).isNotBlank()) {
                SmartSelectionDecision(
                    primary = chosen,
                    fallback = null,
                    reason = "Modo manual: usando ${chosen.label}."
                )
            } else {
                SmartSelectionDecision(
                    primary = other,
                    fallback = null,
                    reason = "Chave de ${chosen.label} ausente; usando ${other.label}."
                )
            }
        }

        val groqTel = telemetryMap[AiProvider.GROQ]
        val geminiTel = telemetryMap[AiProvider.GEMINI]

        fun healthScore(provider: AiProvider, hasKey: Boolean, tel: ProviderTelemetry?): Int {
            if (!hasKey) return -1000
            var score = when (tel?.status) {
                AiConnectionStatus.CONNECTED -> 100
                AiConnectionStatus.UNTESTED, null -> 60
                AiConnectionStatus.RATE_LIMITED -> -50
                AiConnectionStatus.ERROR -> -200
                AiConnectionStatus.UNCONFIGURED -> -1000
            }
            if (provider == AiProvider.GROQ && tel?.remainingRequests == 0) {
                score -= 120
            }
            if (provider == AiProvider.GROQ && tel?.status == AiConnectionStatus.CONNECTED &&
                (tel.remainingRequests == null || tel.remainingRequests > 0)
            ) {
                // Slight tie-breaker for Groq when both are healthy because Groq exposes real quota headers & low latency
                score += 10
            }
            return score
        }

        val groqScore = healthScore(AiProvider.GROQ, groqHasKey, groqTel)
        val geminiScore = healthScore(AiProvider.GEMINI, geminiHasKey, geminiTel)

        val primary = if (groqScore >= geminiScore) AiProvider.GROQ else AiProvider.GEMINI
        val secondary = if (primary == AiProvider.GROQ) AiProvider.GEMINI else AiProvider.GROQ
        val fallback = secondary.takeIf { settings.keyFor(it).isNotBlank() && healthScore(it, true, telemetryMap[it]) > -150 }

        val reason = when {
            primary == AiProvider.GROQ && groqTel?.status == AiConnectionStatus.CONNECTED && groqTel.remainingRequests != null ->
                "Modo Inteligente: Groq (${groqTel.remainingRequests} req restantes)"
            primary == AiProvider.GEMINI && groqHasKey && (groqTel?.status == AiConnectionStatus.RATE_LIMITED || groqTel?.remainingRequests == 0) ->
                "Modo Inteligente: alternou para Gemini (Groq no limite)"
            primary == AiProvider.GEMINI && groqHasKey && groqTel?.status == AiConnectionStatus.ERROR ->
                "Modo Inteligente: alternou para Gemini (erro na Groq)"
            primary == AiProvider.GEMINI ->
                "Modo Inteligente: Google Gemini selecionado"
            else ->
                "Modo Inteligente: Groq selecionada"
        }

        return SmartSelectionDecision(primary = primary, fallback = fallback, reason = reason)
    }

    suspend fun testConnection(
        provider: AiProvider,
        apiKey: String
    ): ConnectionTestOutcome = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            val tel = ProviderTelemetry(
                providerId = provider.id,
                status = AiConnectionStatus.UNCONFIGURED
            )
            return@withContext ConnectionTestOutcome(
                telemetry = tel,
                tokensUsed = 0,
                requestsCount = 0,
                message = "Cole uma chave válida da ${provider.label} primeiro."
            )
        }

        return@withContext when (provider) {
            AiProvider.GROQ -> testGroqConnection(cleanKey)
            AiProvider.GEMINI -> testGeminiConnection(cleanKey)
        }
    }

    private fun testGroqConnection(apiKey: String): ConnectionTestOutcome {
        val nowMs = System.currentTimeMillis()
        val modelsRes = try {
            getJson(
                urlStr = "https://api.groq.com/openai/v1/models",
                headers = mapOf("Authorization" to "Bearer $apiKey"),
                providerName = "Groq"
            )
        } catch (e: CloudHttpException) {
            val status = if (e.httpCode == 429) AiConnectionStatus.RATE_LIMITED else AiConnectionStatus.ERROR
            val tel = buildGroqTelemetryFromHeaders(
                headers = e.headers,
                status = status,
                nowMs = nowMs,
                latencyMs = e.latencyMs,
                activeModel = null,
                availableModelsCount = 0,
                lastError = e.message,
                httpCode = e.httpCode
            )
            return ConnectionTestOutcome(tel, 0, 0, e.message ?: "Falha na conexão Groq.")
        } catch (t: Throwable) {
            val msg = friendlyNetworkError("Groq", t)
            val tel = ProviderTelemetry(
                providerId = AiProvider.GROQ.id,
                status = AiConnectionStatus.ERROR,
                lastCheckedAtMs = nowMs,
                lastError = msg
            )
            return ConnectionTestOutcome(tel, 0, 0, msg)
        }

        val chatModels = pickPreferredGroqChatModelsFromJson(modelsRes.body).ifEmpty { PREFERRED_GROQ_MODELS }
        var pingRes: HttpResponseData? = null
        var activeModel = chatModels.firstOrNull()
        var lastErr: CloudHttpException? = null

        for (modelId in chatModels) {
            val body = buildJsonObject {
                put("model", modelId)
                put("max_tokens", 1)
                put("temperature", 0.0)
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", "ok")
                    })
                })
            }.toString()
            try {
                pingRes = postJson(
                    urlStr = "https://api.groq.com/openai/v1/chat/completions",
                    headers = mapOf("Authorization" to "Bearer $apiKey"),
                    bodyJson = body,
                    providerName = "Groq"
                )
                activeModel = modelId
                break
            } catch (e: CloudHttpException) {
                lastErr = e
                if (isModelUnavailableError(e)) continue
                val status = if (e.httpCode == 429) AiConnectionStatus.RATE_LIMITED else AiConnectionStatus.ERROR
                val tel = buildGroqTelemetryFromHeaders(
                    headers = e.headers,
                    status = status,
                    nowMs = nowMs,
                    latencyMs = e.latencyMs,
                    activeModel = modelId,
                    availableModelsCount = chatModels.size,
                    lastError = e.message,
                    httpCode = e.httpCode
                )
                return ConnectionTestOutcome(tel, 0, 0, e.message ?: "Erro ao testar modelo Groq.")
            }
        }

        val finalPing = pingRes
        if (finalPing == null) {
            val tel = ProviderTelemetry(
                providerId = AiProvider.GROQ.id,
                status = AiConnectionStatus.ERROR,
                lastCheckedAtMs = nowMs,
                latencyMs = modelsRes.latencyMs,
                availableModelsCount = chatModels.size,
                lastHttpCode = lastErr?.httpCode,
                lastError = lastErr?.message ?: "Nenhum modelo de texto disponível nesta chave."
            )
            return ConnectionTestOutcome(tel, 0, 0, tel.lastError ?: "Erro na Groq.")
        }

        val usage = parseGroqTokenUsage(finalPing.body)
        val tokensUsed = usage.totalTokens ?: 0
        val tel = buildGroqTelemetryFromHeaders(
            headers = finalPing.headers,
            status = AiConnectionStatus.CONNECTED,
            nowMs = nowMs,
            latencyMs = finalPing.latencyMs,
            activeModel = activeModel,
            availableModelsCount = chatModels.size,
            lastError = null,
            httpCode = finalPing.code
        )
        return ConnectionTestOutcome(
            telemetry = tel,
            tokensUsed = tokensUsed,
            requestsCount = 1,
            message = "Groq conectada ($activeModel • ${finalPing.latencyMs}ms)!"
        )
    }

    private fun testGeminiConnection(apiKey: String): ConnectionTestOutcome {
        val nowMs = System.currentTimeMillis()
        val res = try {
            getJson(
                urlStr = "https://generativelanguage.googleapis.com/v1beta/models",
                headers = mapOf("x-goog-api-key" to apiKey),
                providerName = "Gemini"
            )
        } catch (e: CloudHttpException) {
            val status = if (e.httpCode == 429) AiConnectionStatus.RATE_LIMITED else AiConnectionStatus.ERROR
            val tel = ProviderTelemetry(
                providerId = AiProvider.GEMINI.id,
                status = status,
                lastCheckedAtMs = nowMs,
                latencyMs = e.latencyMs,
                lastHttpCode = e.httpCode,
                lastError = e.message,
                quotaHeadersAvailable = false
            )
            return ConnectionTestOutcome(tel, 0, 0, e.message ?: "Falha na conexão Gemini.")
        } catch (t: Throwable) {
            val msg = friendlyNetworkError("Gemini", t)
            val tel = ProviderTelemetry(
                providerId = AiProvider.GEMINI.id,
                status = AiConnectionStatus.ERROR,
                lastCheckedAtMs = nowMs,
                lastError = msg,
                quotaHeadersAvailable = false
            )
            return ConnectionTestOutcome(tel, 0, 0, msg)
        }

        val models = pickGeminiModelsFromJson(res.body).ifEmpty { FALLBACK_GEMINI_MODELS }
        val activeModel = models.firstOrNull()
        val tel = ProviderTelemetry(
            providerId = AiProvider.GEMINI.id,
            status = AiConnectionStatus.CONNECTED,
            lastCheckedAtMs = nowMs,
            latencyMs = res.latencyMs,
            activeModel = activeModel,
            availableModelsCount = models.size,
            lastHttpCode = res.code,
            lastError = null,
            quotaHeadersAvailable = false
        )
        return ConnectionTestOutcome(
            telemetry = tel,
            tokensUsed = 0,
            requestsCount = 0,
            message = "Gemini conectado (${models.size} modelos • ${res.latencyMs}ms)!"
        )
    }

    suspend fun transcribeWavWithGroqWhisper(
        apiKey: String,
        wavBytes: ByteArray,
        clipDurationSec: Float,
        maxWordsPerChunk: Int,
        languageTag: String = "pt-BR"
    ): GroqWhisperOutcome = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Chave da Groq ausente." }
        val langCode = languageTag.substringBefore('-').trim().lowercase().takeIf { it.length == 2 }
        val whisperModels = listOf("whisper-large-v3-turbo", "whisper-large-v3")

        var rawHttp: HttpResponseData? = null
        var usedModel = whisperModels.first()
        var lastErr: CloudHttpException? = null

        for (modelId in whisperModels) {
            try {
                rawHttp = postMultipartAudio(
                    urlStr = "https://api.groq.com/openai/v1/audio/transcriptions",
                    apiKey = cleanKey,
                    wavBytes = wavBytes,
                    modelId = modelId,
                    languageCode = langCode
                )
                usedModel = modelId
                break
            } catch (e: CloudHttpException) {
                lastErr = e
                if (isModelUnavailableError(e)) continue
                val status = if (e.httpCode == 429) AiConnectionStatus.RATE_LIMITED else AiConnectionStatus.ERROR
                val tel = buildGroqTelemetryFromHeaders(
                    headers = e.headers,
                    status = status,
                    nowMs = System.currentTimeMillis(),
                    latencyMs = e.latencyMs,
                    activeModel = modelId,
                    availableModelsCount = 0,
                    lastError = e.message,
                    httpCode = e.httpCode
                )
                throw AiAnalysisException(tel, e.message ?: "Erro ao transcrever com Groq Whisper.", e)
            }
        }

        val finalHttp = rawHttp ?: throw AiAnalysisException(
            telemetry = ProviderTelemetry(
                providerId = AiProvider.GROQ.id,
                status = AiConnectionStatus.ERROR,
                lastCheckedAtMs = System.currentTimeMillis(),
                lastHttpCode = lastErr?.httpCode,
                lastError = lastErr?.message ?: "Modelo Whisper indisponível."
            ),
            message = lastErr?.message ?: "Modelo Whisper indisponível."
        )

        val (segments, wordsCount) = parseGroqWhisperVerboseJson(
            rawJson = finalHttp.body,
            clipDurationSec = clipDurationSec,
            maxWordsPerChunk = maxWordsPerChunk
        )
        val telemetry = buildGroqTelemetryFromHeaders(
            headers = finalHttp.headers,
            status = AiConnectionStatus.CONNECTED,
            nowMs = System.currentTimeMillis(),
            latencyMs = finalHttp.latencyMs,
            activeModel = usedModel,
            availableModelsCount = whisperModels.size,
            lastError = null,
            httpCode = finalHttp.code
        )
        GroqWhisperOutcome(
            segments = segments,
            telemetry = telemetry,
            wordsCount = wordsCount,
            modelUsed = usedModel
        )
    }

    internal fun parseGroqWhisperVerboseJson(
        rawJson: String,
        clipDurationSec: Float,
        maxWordsPerChunk: Int
    ): Pair<List<CaptionSegment>, Int> {
        val safeDur = clipDurationSec.coerceAtLeast(0.5f)
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }
            .getOrElse { return emptyList<CaptionSegment>() to 0 }

        val wordsArray = root["words"]?.jsonArray
        if (wordsArray != null && wordsArray.isNotEmpty()) {
            val timedWords = wordsArray.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val w = obj["word"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val s = obj["start"]?.jsonPrimitive?.floatOrNull ?: return@mapNotNull null
                val e = obj["end"]?.jsonPrimitive?.floatOrNull ?: s
                if (w.isEmpty()) null else CaptionWordTiming(w, s.coerceIn(0f, safeDur), e.coerceIn(s, safeDur))
            }
            if (timedWords.isNotEmpty()) {
                val grouped = CaptionTools.groupTimedWordsToSegments(
                    timedWords = timedWords,
                    clipDurationSec = safeDur,
                    maxWordsPerChunk = maxWordsPerChunk
                )
                return grouped to timedWords.size
            }
        }

        val segsArray = root["segments"]?.jsonArray
        if (segsArray != null && segsArray.isNotEmpty()) {
            val out = mutableListOf<CaptionSegment>()
            var totalWords = 0
            for (elem in segsArray) {
                val obj = elem as? JsonObject ?: continue
                val txt = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val s = (obj["start"]?.jsonPrimitive?.floatOrNull ?: 0f).coerceIn(0f, safeDur)
                val e = (obj["end"]?.jsonPrimitive?.floatOrNull ?: (s + 1f)).coerceIn((s + 0.2f).coerceAtMost(safeDur), safeDur)
                if (txt.isEmpty()) continue
                val segWords = txt.split(Regex("\\s+")).filter { it.isNotEmpty() }
                totalWords += segWords.size
                val localDur = (e - s).coerceAtLeast(0.25f)
                val localChunks = CaptionTools.autoChunkTextToSegments(
                    rawText = txt,
                    clipDurationSec = localDur,
                    speechWindows = listOf(0f to localDur),
                    maxWordsPerChunk = maxWordsPerChunk
                ).map { chunk ->
                    val prevEnd = out.lastOrNull()?.endSec ?: 0f
                    val absS = (s + chunk.startSec).coerceIn(prevEnd, (safeDur - 0.15f).coerceAtLeast(prevEnd))
                    val absE = (s + chunk.endSec).coerceIn((absS + 0.18f).coerceAtMost(safeDur), safeDur)
                    chunk.copy(startSec = absS, endSec = absE)
                }
                out.addAll(localChunks)
            }
            return out to totalWords
        }

        val plainText = root["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (plainText.isNotEmpty()) {
            val chunks = CaptionTools.autoChunkTextToSegments(
                rawText = plainText,
                clipDurationSec = safeDur,
                maxWordsPerChunk = maxWordsPerChunk
            )
            return chunks to plainText.split(Regex("\\s+")).count { it.isNotEmpty() }
        }
        return emptyList<CaptionSegment>() to 0
    }

    suspend fun analyzeClipWithCloudAi(
        provider: AiProvider,
        apiKey: String,
        video: VideoEntity,
        clip: ClipEntity,
        clipCaptions: List<CaptionSegment>,
        onProgress: (String) -> Unit = {}
    ): AiAnalysisOutcome = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) {
            "Cole sua chave da API (${provider.label}) na aba Configurações."
        }

        val activeCaptions = clipCaptions.filter { it.text.isNotBlank() }
        val clipDur = (clip.endSec - clip.startSec).coerceAtLeast(0.5f)
        val prompt = buildEditorialPrompt(
            video = video,
            clip = clip,
            clipDur = clipDur,
            captions = activeCaptions
        )

        return@withContext try {
            when (provider) {
                AiProvider.GROQ -> runGroqTextPipeline(
                    apiKey = cleanKey,
                    clip = clip,
                    prompt = prompt,
                    usedCaptionsCount = activeCaptions.size,
                    onProgress = onProgress
                )
                AiProvider.GEMINI -> runGeminiTextPipeline(
                    apiKey = cleanKey,
                    clip = clip,
                    prompt = prompt,
                    usedCaptionsCount = activeCaptions.size,
                    onProgress = onProgress
                )
            }
        } catch (e: CloudHttpException) {
            val status = if (e.httpCode == 429) AiConnectionStatus.RATE_LIMITED else AiConnectionStatus.ERROR
            val nowMs = System.currentTimeMillis()
            val tel = when (provider) {
                AiProvider.GROQ -> buildGroqTelemetryFromHeaders(
                    headers = e.headers,
                    status = status,
                    nowMs = nowMs,
                    latencyMs = e.latencyMs,
                    activeModel = null,
                    availableModelsCount = 0,
                    lastError = e.message,
                    httpCode = e.httpCode
                )
                AiProvider.GEMINI -> ProviderTelemetry(
                    providerId = AiProvider.GEMINI.id,
                    status = status,
                    lastCheckedAtMs = nowMs,
                    latencyMs = e.latencyMs,
                    lastHttpCode = e.httpCode,
                    lastError = e.message,
                    quotaHeadersAvailable = false
                )
            }
            throw AiAnalysisException(tel, e.message ?: "Erro na API ${provider.label}.", e)
        } catch (t: Throwable) {
            if (t is AiAnalysisException) throw t
            if (t is kotlinx.coroutines.CancellationException) throw t
            val msg = if (t is java.io.IOException) {
                friendlyNetworkError(provider.label, t)
            } else {
                t.message ?: "Falha na API ${provider.label}."
            }
            val tel = ProviderTelemetry(
                providerId = provider.id,
                status = AiConnectionStatus.ERROR,
                lastCheckedAtMs = System.currentTimeMillis(),
                lastError = msg,
                quotaHeadersAvailable = false
            )
            throw AiAnalysisException(tel, msg, t)
        }
    }

    private fun runGroqTextPipeline(
        apiKey: String,
        clip: ClipEntity,
        prompt: String,
        usedCaptionsCount: Int,
        onProgress: (String) -> Unit
    ): AiAnalysisOutcome {
        onProgress("Consultando modelos disponíveis na Groq...")
        val chatModels = resolveGroqChatModels(apiKey)

        var rawHttp: HttpResponseData? = null
        var usedChatModel = chatModels.first()
        var lastChatErr: Throwable? = null

        for (modelId in chatModels) {
            onProgress("Gerando nota, título e # ($modelId)...")
            try {
                rawHttp = callGroqChatWithJsonFallback(
                    apiKey = apiKey,
                    modelId = modelId,
                    prompt = prompt
                )
                usedChatModel = modelId
                break
            } catch (e: CloudHttpException) {
                lastChatErr = e
                if (isModelUnavailableError(e)) continue
                throw e
            }
        }

        val finalHttp = rawHttp
            ?: throw (lastChatErr ?: IllegalStateException("Nenhum modelo de texto disponível na sua conta Groq."))
        val contentJson = extractOpenAiChoiceContent(finalHttp.body)
        val tokenUsage = parseGroqTokenUsage(finalHttp.body)
        val parsed = parseEditorialReviewJson(
            rawJson = contentJson,
            clip = clip,
            providerLabel = "Groq • $usedChatModel",
            usedCaptionsCount = usedCaptionsCount,
            tokensUsed = tokenUsage.totalTokens,
            promptTokens = tokenUsage.promptTokens,
            completionTokens = tokenUsage.completionTokens,
            latencyMs = finalHttp.latencyMs
        )
        val telemetry = buildGroqTelemetryFromHeaders(
            headers = finalHttp.headers,
            status = AiConnectionStatus.CONNECTED,
            nowMs = System.currentTimeMillis(),
            latencyMs = finalHttp.latencyMs,
            activeModel = usedChatModel,
            availableModelsCount = chatModels.size,
            lastError = null,
            httpCode = finalHttp.code
        )
        return AiAnalysisOutcome(
            result = parsed,
            telemetry = telemetry,
            tokensUsed = tokenUsage.totalTokens ?: 0
        )
    }

    private fun runGeminiTextPipeline(
        apiKey: String,
        clip: ClipEntity,
        prompt: String,
        usedCaptionsCount: Int,
        onProgress: (String) -> Unit
    ): AiAnalysisOutcome {
        onProgress("Consultando modelos disponíveis no Gemini...")
        val geminiModels = resolveGeminiModels(apiKey)

        val requestBodyJson = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.4)
                put("responseMimeType", "application/json")
            })
        }.toString()

        val requestBodyPlain = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.4)
            })
        }.toString()

        var rawHttp: HttpResponseData? = null
        var usedModel = geminiModels.first()
        var lastErr: Throwable? = null

        for (modelId in geminiModels) {
            onProgress("Gerando nota, título e # ($modelId)...")
            try {
                rawHttp = try {
                    postJson(
                        urlStr = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent",
                        headers = mapOf("x-goog-api-key" to apiKey),
                        bodyJson = requestBodyJson,
                        providerName = "Gemini"
                    )
                } catch (e: CloudHttpException) {
                    val lower = e.rawBody.lowercase()
                    if (e.httpCode == 400 && (lower.contains("responsemimetype") || lower.contains("json"))) {
                        postJson(
                            urlStr = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent",
                            headers = mapOf("x-goog-api-key" to apiKey),
                            bodyJson = requestBodyPlain,
                            providerName = "Gemini"
                        )
                    } else {
                        throw e
                    }
                }
                usedModel = modelId
                break
            } catch (e: CloudHttpException) {
                lastErr = e
                if (isModelUnavailableError(e)) continue
                throw e
            }
        }

        val finalHttp = rawHttp
            ?: throw (lastErr ?: IllegalStateException("Nenhum modelo Gemini disponível para esta chave."))
        val contentJson = extractGeminiCandidateText(finalHttp.body)
        val tokenUsage = parseGeminiTokenUsage(finalHttp.body)
        val parsed = parseEditorialReviewJson(
            rawJson = contentJson,
            clip = clip,
            providerLabel = "Gemini • $usedModel",
            usedCaptionsCount = usedCaptionsCount,
            tokensUsed = tokenUsage.totalTokens,
            promptTokens = tokenUsage.promptTokens,
            completionTokens = tokenUsage.completionTokens,
            latencyMs = finalHttp.latencyMs
        )
        val telemetry = ProviderTelemetry(
            providerId = AiProvider.GEMINI.id,
            status = AiConnectionStatus.CONNECTED,
            lastCheckedAtMs = System.currentTimeMillis(),
            latencyMs = finalHttp.latencyMs,
            activeModel = usedModel,
            availableModelsCount = geminiModels.size,
            lastHttpCode = finalHttp.code,
            lastError = null,
            quotaHeadersAvailable = false
        )
        return AiAnalysisOutcome(
            result = parsed,
            telemetry = telemetry,
            tokensUsed = tokenUsage.totalTokens ?: 0
        )
    }

    private fun callGroqChatWithJsonFallback(
        apiKey: String,
        modelId: String,
        prompt: String
    ): HttpResponseData {
        fun buildBody(useJsonMode: Boolean): String = buildJsonObject {
            put("model", modelId)
            put("temperature", 0.45)
            if (useJsonMode) {
                put("response_format", buildJsonObject { put("type", "json_object") })
            }
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put(
                        "content",
                        "Você é um estrategista viral especialista em Shorts, TikTok e Reels. Responda APENAS com um objeto JSON válido."
                    )
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                })
            })
        }.toString()

        return try {
            postJson(
                urlStr = "https://api.groq.com/openai/v1/chat/completions",
                headers = mapOf("Authorization" to "Bearer $apiKey"),
                bodyJson = buildBody(useJsonMode = true),
                providerName = "Groq"
            )
        } catch (e: CloudHttpException) {
            val lower = e.rawBody.lowercase()
            if (e.httpCode == 400 && (lower.contains("response_format") || lower.contains("json_object"))) {
                postJson(
                    urlStr = "https://api.groq.com/openai/v1/chat/completions",
                    headers = mapOf("Authorization" to "Bearer $apiKey"),
                    bodyJson = buildBody(useJsonMode = false),
                    providerName = "Groq"
                )
            } else {
                throw e
            }
        }
    }

    private fun resolveGroqChatModels(apiKey: String): List<String> {
        val res = runCatching {
            getJson(
                urlStr = "https://api.groq.com/openai/v1/models",
                headers = mapOf("Authorization" to "Bearer $apiKey"),
                providerName = "Groq"
            )
        }.getOrElse { err ->
            if (err is CloudHttpException && (err.httpCode == 401 || err.httpCode == 403)) throw err
            return PREFERRED_GROQ_MODELS
        }
        return pickPreferredGroqChatModelsFromJson(res.body).ifEmpty { PREFERRED_GROQ_MODELS }
    }

    internal fun pickPreferredGroqChatModelsFromJson(rawModelsJson: String): List<String> {
        val ids = runCatching {
            val root = json.parseToJsonElement(rawModelsJson).jsonObject
            root["data"]?.jsonArray?.mapNotNull {
                it.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim()
            }.orEmpty()
        }.getOrDefault(emptyList())

        val chatCapable = ids.filter { id ->
            val lower = id.lowercase()
            lower.isNotEmpty() &&
                !lower.contains("whisper") &&
                !lower.contains("guard") &&
                !lower.contains("tts") &&
                !lower.contains("playai") &&
                !lower.contains("orpheus") &&
                !lower.contains("compound")
        }.distinct()

        if (chatCapable.isEmpty()) return emptyList()

        val ordered = mutableListOf<String>()
        PREFERRED_GROQ_MODELS.forEach { pref ->
            if (pref in chatCapable) ordered.add(pref)
        }
        chatCapable.forEach { id ->
            if (id !in ordered) ordered.add(id)
        }
        return ordered
    }

    private fun resolveGeminiModels(apiKey: String): List<String> {
        val res = runCatching {
            getJson(
                urlStr = "https://generativelanguage.googleapis.com/v1beta/models",
                headers = mapOf("x-goog-api-key" to apiKey),
                providerName = "Gemini"
            )
        }.getOrElse { err ->
            if (err is CloudHttpException && (err.httpCode == 401 || err.httpCode == 403)) throw err
            return FALLBACK_GEMINI_MODELS
        }
        return pickGeminiModelsFromJson(res.body).ifEmpty { FALLBACK_GEMINI_MODELS }
    }

    internal fun pickGeminiModelsFromJson(rawModelsJson: String): List<String> {
        val ids = runCatching {
            val root = json.parseToJsonElement(rawModelsJson).jsonObject
            root["models"]?.jsonArray?.mapNotNull { elem ->
                val obj = elem.jsonObject
                val methods = obj["supportedGenerationMethods"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/")?.trim().orEmpty()
                if ("generateContent" in methods && name.startsWith("gemini")) name else null
            }.orEmpty()
        }.getOrDefault(emptyList())

        val filtered = ids.filter { id ->
            val lower = id.lowercase()
            !lower.contains("embedding") &&
                !lower.contains("tts") &&
                !lower.contains("image") &&
                !lower.contains("robotics") &&
                !lower.contains("live")
        }.distinct()

        if (filtered.isEmpty()) return emptyList()

        val ordered = mutableListOf<String>()
        FALLBACK_GEMINI_MODELS.forEach { pref ->
            if (pref in filtered) ordered.add(pref)
        }
        filtered.filter { it.contains("flash", ignoreCase = true) }.forEach { id ->
            if (id !in ordered) ordered.add(id)
        }
        filtered.forEach { id ->
            if (id !in ordered) ordered.add(id)
        }
        FALLBACK_GEMINI_MODELS.forEach { pref ->
            if (pref !in ordered) ordered.add(pref)
        }
        return ordered
    }

    internal fun buildGroqTelemetryFromHeaders(
        headers: Map<String, String>,
        status: AiConnectionStatus,
        nowMs: Long,
        latencyMs: Long?,
        activeModel: String?,
        availableModelsCount: Int,
        lastError: String?,
        httpCode: Int?
    ): ProviderTelemetry {
        val limitReq = headers["x-ratelimit-limit-requests"]?.toIntOrNull()
        val remReq = headers["x-ratelimit-remaining-requests"]?.toIntOrNull()
        val resetReq = headers["x-ratelimit-reset-requests"]?.takeIf { it.isNotBlank() }
        val limitTok = headers["x-ratelimit-limit-tokens"]?.toIntOrNull()
        val remTok = headers["x-ratelimit-remaining-tokens"]?.toIntOrNull()
        val resetTok = headers["x-ratelimit-reset-tokens"]?.takeIf { it.isNotBlank() }
        val hasHeaders = limitReq != null || remReq != null || limitTok != null || remTok != null
        return ProviderTelemetry(
            providerId = AiProvider.GROQ.id,
            status = status,
            lastCheckedAtMs = nowMs,
            latencyMs = latencyMs,
            activeModel = activeModel,
            availableModelsCount = availableModelsCount,
            lastError = lastError,
            lastHttpCode = httpCode,
            limitRequests = limitReq,
            remainingRequests = remReq,
            resetRequestsRaw = resetReq,
            limitTokens = limitTok,
            remainingTokens = remTok,
            resetTokensRaw = resetTok,
            quotaHeadersAvailable = hasHeaders
        )
    }

    internal fun parseGroqTokenUsage(rawResponse: String): TokenUsageMetrics {
        return runCatching {
            val usage = json.parseToJsonElement(rawResponse).jsonObject["usage"]?.jsonObject
                ?: return TokenUsageMetrics(null, null, null)
            TokenUsageMetrics(
                promptTokens = usage["prompt_tokens"]?.jsonPrimitive?.intOrNull,
                completionTokens = usage["completion_tokens"]?.jsonPrimitive?.intOrNull,
                totalTokens = usage["total_tokens"]?.jsonPrimitive?.intOrNull
            )
        }.getOrDefault(TokenUsageMetrics(null, null, null))
    }

    internal fun parseGeminiTokenUsage(rawResponse: String): TokenUsageMetrics {
        return runCatching {
            val usage = json.parseToJsonElement(rawResponse).jsonObject["usageMetadata"]?.jsonObject
                ?: return TokenUsageMetrics(null, null, null)
            TokenUsageMetrics(
                promptTokens = usage["promptTokenCount"]?.jsonPrimitive?.intOrNull,
                completionTokens = usage["candidatesTokenCount"]?.jsonPrimitive?.intOrNull,
                totalTokens = usage["totalTokenCount"]?.jsonPrimitive?.intOrNull
            )
        }.getOrDefault(TokenUsageMetrics(null, null, null))
    }

    fun formatRateLimitResetPt(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
        val hMatch = Regex("""(\d+)h""").find(cleaned)?.groupValues?.get(1)?.toIntOrNull()
        val mMatch = Regex("""(\d+)m(?!s)""").find(cleaned)?.groupValues?.get(1)?.toIntOrNull()
        val sMatch = Regex("""(\d+(?:\.\d+)?)s""").find(cleaned)?.groupValues?.get(1)?.toFloatOrNull()
        val parts = mutableListOf<String>()
        if (hMatch != null && hMatch > 0) parts.add("${hMatch}h")
        if (mMatch != null && mMatch > 0) parts.add("${mMatch}m")
        if (sMatch != null && sMatch > 0f && parts.size < 2) {
            parts.add("${ceil(sMatch.toDouble()).toInt()}s")
        }
        return if (parts.isNotEmpty()) parts.joinToString(" ") else cleaned
    }

    private fun isModelUnavailableError(e: CloudHttpException): Boolean {
        if (e.httpCode == 404) return true
        if (e.httpCode != 400) return false
        val lower = e.rawBody.lowercase()
        return lower.contains("model") && (
            lower.contains("not exist") ||
                lower.contains("not found") ||
                lower.contains("decommissioned") ||
                lower.contains("do not have access") ||
                lower.contains("not supported")
            )
    }

    private fun buildEditorialPrompt(
        video: VideoEntity,
        clip: ClipEntity,
        clipDur: Float,
        captions: List<CaptionSegment>
    ): String {
        val signalInfo = buildString {
            append("Vídeo de origem: \"${video.name}\"\n")
            append("Clipe atual: \"${clip.title}\" (${"%.1f".format(clipDur)}s)\n")
            if (clip.audioEnergy > 0 || clip.visualMotion > 0) {
                append("Indicadores locais: Energia de áudio ${clip.audioEnergy}/100, Picos ${clip.audioPeaks}, Fala ativa ${clip.activeAudioPct}%, Movimento ${clip.visualMotion}/100, Cortes de cena ${clip.sceneActivity}.\n")
            }
            if (clip.reason.isNotBlank()) {
                append("Resumo do corte: ${clip.reason}\n")
            }
        }

        val captionsBlock = if (captions.isNotEmpty()) {
            val joined = captions.joinToString("\n") { seg ->
                "- [${"%.1f".format(seg.startSec)}s–${"%.1f".format(seg.endSec)}s] ${seg.text}"
            }
            "Legendas colocadas pelo criador no clipe:\n$joined"
        } else {
            "O criador ainda não escreveu legendas neste clipe. Avalie pelo título, duração e indicadores acima."
        }

        return """
            $signalInfo
            $captionsBlock

            Com base nesse clipe, avalie o potencial de viralização para Shorts, TikTok e Reels, escolha o MELHOR título possível, dê mais opções de título e escolha as melhores hashtags (#).
            Responda em Português do Brasil EXATAMENTE neste formato JSON:
            {
              "viralScore": 0 a 100 (inteiro),
              "verdictSummary": "Resumo direto de 2 frases explicando a nota de viralização e o ponto forte do clipe",
              "improvementTips": ["dica curta 1 para aumentar retenção", "dica curta 2"],
              "bestTitle": "O melhor título principal curto e chamativo",
              "suggestedTitles": ["opção alternativa 1", "opção alternativa 2", "opção alternativa 3"],
              "suggestedPostCaption": "frase curta para colocar na descrição do post",
              "hashtags": ["#shorts", "#reels", "#tiktok", "#tag4", "#tag5", "#tag6"]
            }
        """.trimIndent()
    }

    internal fun parseEditorialReviewJson(
        rawJson: String,
        clip: ClipEntity,
        providerLabel: String,
        usedCaptionsCount: Int,
        tokensUsed: Int? = null,
        promptTokens: Int? = null,
        completionTokens: Int? = null,
        latencyMs: Long = 0L
    ): AiLabAnalysisResult {
        val cleaned = stripMarkdownCodeFences(rawJson)
        val obj = runCatching { json.parseToJsonElement(cleaned).jsonObject }
            .getOrElse {
                throw IllegalStateException("A IA respondeu em um formato inesperado. Tente novamente.")
            }

        val viralScore = (obj["viralScore"]?.jsonPrimitive?.intOrNull
            ?: obj["viralScore"]?.jsonPrimitive?.floatOrNull?.toInt()
            ?: 72).coerceIn(0, 100)

        val verdict = obj.stringOrEmpty("verdictSummary")
            .ifBlank { "Momento avaliado com sucesso." }

        val tips = obj.stringList("improvementTips")
            .ifEmpty { listOf("Capriche nos primeiros 2 segundos do gancho e publique em 9:16.") }

        val altTitles = obj.stringList("suggestedTitles")
            .filter { it.isNotBlank() }

        val bestTitle = obj.stringOrEmpty("bestTitle")
            .ifBlank { altTitles.firstOrNull() ?: clip.title }

        val allSuggestions = (listOf(bestTitle) + altTitles)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)

        val postCaption = obj.stringOrEmpty("suggestedPostCaption")
        val hashtags = obj.stringList("hashtags")
            .map { tag ->
                val clean = tag.trim().replace(" ", "")
                if (clean.startsWith("#")) clean else "#$clean"
            }
            .filter { it.length > 1 }
            .distinct()

        return AiLabAnalysisResult(
            clipId = clip.id,
            clipTitle = clip.title,
            providerLabel = providerLabel,
            viralScore = viralScore,
            verdictSummary = verdict,
            improvementTips = tips,
            bestTitle = bestTitle,
            suggestedTitles = allSuggestions,
            suggestedPostCaption = postCaption,
            hashtags = hashtags,
            usedCaptionsCount = usedCaptionsCount,
            tokensUsed = tokensUsed,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            latencyMs = latencyMs
        )
    }

    internal fun stripMarkdownCodeFences(raw: String): String {
        val noThink = raw.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "").trim()
        val trimmed = if (noThink.startsWith("```")) {
            val lines = noThink.lines()
            val droppedStart = if (lines.firstOrNull()?.startsWith("```") == true) lines.drop(1) else lines
            val droppedEnd = if (droppedStart.lastOrNull()?.trim() == "```") droppedStart.dropLast(1) else droppedStart
            droppedEnd.joinToString("\n").trim()
        } else {
            noThink
        }
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        return if (firstBrace >= 0 && lastBrace > firstBrace) {
            trimmed.substring(firstBrace, lastBrace + 1)
        } else {
            trimmed
        }
    }

    private fun extractOpenAiChoiceContent(rawResponse: String): String {
        val root = json.parseToJsonElement(rawResponse).jsonObject
        val choices = root["choices"]?.jsonArray ?: throw IllegalStateException("Resposta vazia da Groq.")
        val first = choices.firstOrNull()?.jsonObject ?: throw IllegalStateException("Nenhuma resposta gerada.")
        return first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("Conteúdo JSON ausente na resposta.")
    }

    private fun extractGeminiCandidateText(rawResponse: String): String {
        val root = json.parseToJsonElement(rawResponse).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: throw IllegalStateException("Resposta vazia do Gemini.")
        val parts = candidates.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray
            ?: throw IllegalStateException("Conteúdo ausente na resposta do Gemini.")
        return parts.firstNotNullOfOrNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?: throw IllegalStateException("Texto ausente na resposta do Gemini.")
    }

    private fun getJson(
        urlStr: String,
        headers: Map<String, String>,
        providerName: String
    ): HttpResponseData {
        val t0 = System.currentTimeMillis()
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            return readHttpResponse(conn, providerName, t0)
        } finally {
            conn.disconnect()
        }
    }

    private fun postJson(
        urlStr: String,
        headers: Map<String, String>,
        bodyJson: String,
        providerName: String
    ): HttpResponseData {
        val t0 = System.currentTimeMillis()
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
            return readHttpResponse(conn, providerName, t0)
        } finally {
            conn.disconnect()
        }
    }

    private fun postMultipartAudio(
        urlStr: String,
        apiKey: String,
        wavBytes: ByteArray,
        modelId: String,
        languageCode: String?
    ): HttpResponseData {
        val boundary = "----VnixWhisperBoundary${System.currentTimeMillis()}"
        val lineEnd = "\r\n"
        val t0 = System.currentTimeMillis()
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            conn.outputStream.use { out ->
                fun writeTextPart(name: String, value: String) {
                    val header = "--$boundary$lineEnd" +
                        "Content-Disposition: form-data; name=\"$name\"$lineEnd$lineEnd" +
                        "$value$lineEnd"
                    out.write(header.toByteArray(Charsets.UTF_8))
                }
                writeTextPart("model", modelId)
                writeTextPart("response_format", "verbose_json")
                writeTextPart("timestamp_granularities[]", "word")
                writeTextPart("temperature", "0")
                if (!languageCode.isNullOrBlank()) {
                    writeTextPart("language", languageCode)
                }
                val fileHeader = "--$boundary$lineEnd" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"clip_audio.wav\"$lineEnd" +
                    "Content-Type: audio/wav$lineEnd$lineEnd"
                out.write(fileHeader.toByteArray(Charsets.UTF_8))
                out.write(wavBytes)
                out.write(lineEnd.toByteArray(Charsets.UTF_8))
                out.write("--$boundary--$lineEnd".toByteArray(Charsets.UTF_8))
                out.flush()
            }
            return readHttpResponse(conn, "Groq", t0)
        } finally {
            conn.disconnect()
        }
    }

    private fun readHttpResponse(
        conn: HttpURLConnection,
        providerName: String,
        startMs: Long
    ): HttpResponseData {
        val code = conn.responseCode
        val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val lowerHeaders = buildMap {
            conn.headerFields.forEach { (key, values) ->
                if (!key.isNullOrBlank() && !values.isNullOrEmpty()) {
                    put(key.lowercase(), values.last())
                }
            }
        }
        if (code in 200..299) {
            return HttpResponseData(code = code, body = text, headers = lowerHeaders, latencyMs = latency)
        }

        val friendly = when (code) {
            401, 403 -> "Chave da API $providerName inválida ou sem permissão (HTTP $code)."
            429 -> "Limite gratuito da API $providerName atingido (HTTP 429). Aguarde a renovação."
            else -> "Erro da API $providerName (HTTP $code): ${extractErrorMessage(text)}"
        }
        throw CloudHttpException(
            httpCode = code,
            rawBody = text,
            headers = lowerHeaders,
            latencyMs = latency,
            message = friendly
        )
    }

    private fun friendlyNetworkError(providerName: String, t: Throwable): String {
        val msg = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
        return "Sem resposta da API $providerName ($msg). Verifique a internet."
    }

    private fun extractErrorMessage(raw: String): String {
        if (raw.isBlank()) return "sem detalhes"
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                ?: raw.take(180)
        }.getOrElse { raw.take(180) }
    }

    private fun JsonObject.stringOrEmpty(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.stringList(key: String): List<String> {
        val arr = this[key] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it.isNotEmpty() }
    }
}
