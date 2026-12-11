package com.example.engine

import com.example.data.ClipEntity
import com.example.data.VideoEntity
import com.example.model.AiConnectionStatus
import com.example.model.AiProvider
import com.example.model.CaptionSegment
import com.example.model.CaptionWordTiming
import com.example.model.GeminiChatMessage
import com.example.model.GeminiClipContext
import com.example.model.ProviderTelemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.ceil

/**
 * Cloud AI client with strict separation of responsibilities:
 * - Groq: Official Whisper Speech-to-Text transcription (`whisper-large-v3-turbo` / `whisper-large-v3`) ONLY.
 * - Google Gemini: Conversational Assistant ("CONVERSAR COM GEMINI") for titles, hashtags,
 *   descriptions, punchy hooks, and clip context analysis based on real transcripts/metadata.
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

    data class GroqWhisperOutcome(
        val segments: List<CaptionSegment>,
        val telemetry: ProviderTelemetry,
        val wordsCount: Int,
        val modelUsed: String
    )

    data class GeminiChatOutcome(
        val replyText: String,
        val modelUsed: String,
        val telemetry: ProviderTelemetry,
        val tokensUsed: Int,
        val promptTokens: Int?,
        val completionTokens: Int?,
        val latencyMs: Long,
        val suggestedTitles: List<String>
    )

    class AiAnalysisException(
        val telemetry: ProviderTelemetry,
        message: String,
        cause: Throwable? = null
    ) : IllegalStateException(message, cause)

    private val WHISPER_MODELS = listOf(
        "whisper-large-v3-turbo",
        "whisper-large-v3"
    )

    private val FALLBACK_GEMINI_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-2.0-flash"
    )

    private val SILENCE_HALLUCINATION_PHRASES = listOf(
        "legendas pela comunidade",
        "obrigado por assistir",
        "inscreva-se no canal",
        "subtitles by",
        "amara.org"
    )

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
            AiProvider.GROQ -> testGroqWhisperConnection(cleanKey)
            AiProvider.GEMINI -> testGeminiConnection(cleanKey)
        }
    }

    private fun testGroqWhisperConnection(apiKey: String): ConnectionTestOutcome {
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

        val whisperModels = pickPreferredGroqWhisperModelsFromJson(modelsRes.body)
        if (whisperModels.isEmpty()) {
            val tel = buildGroqTelemetryFromHeaders(
                headers = modelsRes.headers,
                status = AiConnectionStatus.ERROR,
                nowMs = nowMs,
                latencyMs = modelsRes.latencyMs,
                activeModel = null,
                availableModelsCount = 0,
                lastError = "Nenhum modelo Whisper ativo encontrado nesta conta Groq.",
                httpCode = modelsRes.code
            )
            return ConnectionTestOutcome(
                telemetry = tel,
                tokensUsed = 0,
                requestsCount = 0,
                message = tel.lastError ?: "Modelos Whisper indisponíveis."
            )
        }

        val primaryWhisper = whisperModels.first()
        val tel = buildGroqTelemetryFromHeaders(
            headers = modelsRes.headers,
            status = AiConnectionStatus.CONNECTED,
            nowMs = nowMs,
            latencyMs = modelsRes.latencyMs,
            activeModel = primaryWhisper,
            availableModelsCount = whisperModels.size,
            lastError = null,
            httpCode = modelsRes.code
        )
        return ConnectionTestOutcome(
            telemetry = tel,
            tokensUsed = 0,
            requestsCount = 0,
            message = "Groq Whisper conectada ($primaryWhisper • ${modelsRes.latencyMs}ms)!"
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
            message = "Gemini conectado (${activeModel ?: "modelos ativos"} • ${res.latencyMs}ms)!"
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

        var rawHttp: HttpResponseData? = null
        var usedModel = WHISPER_MODELS.first()
        var lastErr: CloudHttpException? = null

        for (modelId in WHISPER_MODELS) {
            try {
                rawHttp = try {
                    postMultipartAudio(
                        urlStr = "https://api.groq.com/openai/v1/audio/transcriptions",
                        apiKey = cleanKey,
                        wavBytes = wavBytes,
                        modelId = modelId,
                        languageCode = langCode,
                        includeSegmentGranularity = true
                    )
                } catch (e: CloudHttpException) {
                    val lower = e.rawBody.lowercase()
                    if (e.httpCode == 400 && (lower.contains("granularit") || lower.contains("segment"))) {
                        postMultipartAudio(
                            urlStr = "https://api.groq.com/openai/v1/audio/transcriptions",
                            apiKey = cleanKey,
                            wavBytes = wavBytes,
                            modelId = modelId,
                            languageCode = langCode,
                            includeSegmentGranularity = false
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
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val msg = if (t is IOException) friendlyNetworkError("Groq Whisper", t)
                else (t.message ?: "Falha na transcrição Groq Whisper.")
                val tel = ProviderTelemetry(
                    providerId = AiProvider.GROQ.id,
                    status = AiConnectionStatus.ERROR,
                    lastCheckedAtMs = System.currentTimeMillis(),
                    activeModel = modelId,
                    lastError = msg
                )
                throw AiAnalysisException(tel, msg, t)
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
            availableModelsCount = WHISPER_MODELS.size,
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

        val segsArray = root["segments"]?.jsonArray
        val hallucinationIntervals = mutableListOf<Pair<Float, Float>>()
        if (segsArray != null) {
            for (elem in segsArray) {
                val obj = elem as? JsonObject ?: continue
                val txt = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val s = (obj["start"]?.jsonPrimitive?.floatOrNull ?: 0f).coerceIn(0f, safeDur)
                val e = (obj["end"]?.jsonPrimitive?.floatOrNull ?: s).coerceIn(s, safeDur)
                val noSpeech = obj["no_speech_prob"]?.jsonPrimitive?.floatOrNull ?: 0f
                val avgLogProb = obj["avg_logprob"]?.jsonPrimitive?.floatOrNull ?: 0f
                val lowerTxt = txt.lowercase()
                val isSilencePhantom = SILENCE_HALLUCINATION_PHRASES.any { lowerTxt.contains(it) } && noSpeech > 0.50f
                val isLikelyNoise = noSpeech > 0.85f && avgLogProb < -1.0f
                if (isSilencePhantom || isLikelyNoise) {
                    hallucinationIntervals.add(s to e)
                }
            }
        }

        val wordsArray = root["words"]?.jsonArray
        if (wordsArray != null && wordsArray.isNotEmpty()) {
            val timedWords = wordsArray.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val w = obj["word"]?.jsonPrimitive?.contentOrNull
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    .orEmpty()
                val s = obj["start"]?.jsonPrimitive?.floatOrNull ?: return@mapNotNull null
                val e = obj["end"]?.jsonPrimitive?.floatOrNull ?: s
                if (w.isEmpty()) return@mapNotNull null
                val mid = (s + e) * 0.5f
                val insideHallucination = hallucinationIntervals.any { (hs, he) ->
                    mid >= hs - 0.02f && mid <= he + 0.02f
                }
                if (insideHallucination) return@mapNotNull null
                val cs = s.coerceIn(0f, safeDur)
                val ce = e.coerceIn(cs, safeDur)
                CaptionWordTiming(w, cs, ce)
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

        if (segsArray != null && segsArray.isNotEmpty()) {
            val out = mutableListOf<CaptionSegment>()
            var totalWords = 0
            for (elem in segsArray) {
                val obj = elem as? JsonObject ?: continue
                val txt = obj["text"]?.jsonPrimitive?.contentOrNull
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    .orEmpty()
                val s = (obj["start"]?.jsonPrimitive?.floatOrNull ?: 0f).coerceIn(0f, safeDur)
                val e = (obj["end"]?.jsonPrimitive?.floatOrNull ?: (s + 0.5f)).coerceIn(s, safeDur)
                val noSpeech = obj["no_speech_prob"]?.jsonPrimitive?.floatOrNull ?: 0f
                val avgLogProb = obj["avg_logprob"]?.jsonPrimitive?.floatOrNull ?: 0f
                val lowerTxt = txt.lowercase()
                if (txt.isEmpty()) continue
                if (noSpeech > 0.85f && avgLogProb < -1.0f) continue
                if (SILENCE_HALLUCINATION_PHRASES.any { lowerTxt.contains(it) } && noSpeech > 0.50f) continue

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
                    val absS = (s + chunk.startSec).coerceIn(prevEnd, (safeDur - 0.10f).coerceAtLeast(prevEnd))
                    val absE = (s + chunk.endSec).coerceIn((absS + 0.12f).coerceAtMost(safeDur), safeDur)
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

    suspend fun chatWithGemini(
        apiKey: String,
        video: VideoEntity?,
        clip: ClipEntity?,
        clipCaptions: List<CaptionSegment>,
        context: GeminiClipContext,
        chatHistory: List<GeminiChatMessage>,
        userPrompt: String,
        onProgress: (String) -> Unit = {}
    ): GeminiChatOutcome = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) {
            "Cole sua chave da API Google Gemini na aba Configurações."
        }
        val cleanPrompt = userPrompt.trim()
        require(cleanPrompt.isNotEmpty()) {
            "Escreva uma instrução ou escolha um atalho para conversar com o Gemini."
        }

        try {
            onProgress("Consultando modelos Gemini disponíveis...")
            val geminiModels = resolveGeminiModels(cleanKey)
            val bodyWithSys = buildGeminiConversationBody(
                video = video,
                clip = clip,
                clipCaptions = clipCaptions,
                context = context,
                chatHistory = chatHistory,
                userPrompt = cleanPrompt,
                includeSystemInstruction = true
            )
            val bodyInlineSys = buildGeminiConversationBody(
                video = video,
                clip = clip,
                clipCaptions = clipCaptions,
                context = context,
                chatHistory = chatHistory,
                userPrompt = cleanPrompt,
                includeSystemInstruction = false
            )

            var rawHttp: HttpResponseData? = null
            var usedModel = geminiModels.first()
            var lastErr: Throwable? = null

            for (modelId in geminiModels) {
                onProgress("Gemini pensando ($modelId)...")
                try {
                    rawHttp = try {
                        postJson(
                            urlStr = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent",
                            headers = mapOf("x-goog-api-key" to cleanKey),
                            bodyJson = bodyWithSys,
                            providerName = "Gemini"
                        )
                    } catch (e: CloudHttpException) {
                        val lower = e.rawBody.lowercase()
                        if (e.httpCode == 400 && (lower.contains("system") || lower.contains("instruction"))) {
                            postJson(
                                urlStr = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent",
                                headers = mapOf("x-goog-api-key" to cleanKey),
                                bodyJson = bodyInlineSys,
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
            val replyText = extractGeminiCandidateText(finalHttp.body).trim()
            val tokenUsage = parseGeminiTokenUsage(finalHttp.body)
            val suggestedTitles = extractSuggestedTitlesFromReply(replyText)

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

            GeminiChatOutcome(
                replyText = replyText,
                modelUsed = usedModel,
                telemetry = telemetry,
                tokensUsed = tokenUsage.totalTokens ?: 0,
                promptTokens = tokenUsage.promptTokens,
                completionTokens = tokenUsage.completionTokens,
                latencyMs = finalHttp.latencyMs,
                suggestedTitles = suggestedTitles
            )
        } catch (e: CloudHttpException) {
            val status = if (e.httpCode == 429) AiConnectionStatus.RATE_LIMITED else AiConnectionStatus.ERROR
            val tel = ProviderTelemetry(
                providerId = AiProvider.GEMINI.id,
                status = status,
                lastCheckedAtMs = System.currentTimeMillis(),
                latencyMs = e.latencyMs,
                lastHttpCode = e.httpCode,
                lastError = e.message,
                quotaHeadersAvailable = false
            )
            throw AiAnalysisException(tel, e.message ?: "Erro na API Gemini.", e)
        } catch (t: Throwable) {
            if (t is AiAnalysisException) throw t
            if (t is CancellationException) throw t
            val msg = if (t is IOException) friendlyNetworkError("Gemini", t)
            else (t.message ?: "Falha ao conversar com o Gemini.")
            val tel = ProviderTelemetry(
                providerId = AiProvider.GEMINI.id,
                status = AiConnectionStatus.ERROR,
                lastCheckedAtMs = System.currentTimeMillis(),
                lastError = msg,
                quotaHeadersAvailable = false
            )
            throw AiAnalysisException(tel, msg, t)
        }
    }

    internal fun buildGeminiSystemContextText(
        video: VideoEntity?,
        clip: ClipEntity?,
        clipCaptions: List<CaptionSegment>,
        context: GeminiClipContext
    ): String {
        val activeCaptions = clipCaptions.filter { it.text.isNotBlank() }
        val clipBlock = if (clip != null) {
            val clipDur = (clip.endSec - clip.startSec).coerceAtLeast(0.5f)
            buildString {
                appendLine("DADOS REAIS DO CLIPE ATUAL:")
                video?.let { appendLine("- Vídeo de origem: \"${it.name}\"") }
                appendLine("- Título atual do clipe: \"${clip.title}\"")
                appendLine("- Duração do clipe: ${"%.1f".format(clipDur)} segundos")
                if (context.streamerName.isNotBlank()) {
                    appendLine("- Streamer / Criador: ${context.streamerName.trim()}")
                }
                if (context.contentType.isNotBlank()) {
                    appendLine("- Tipo de conteúdo: ${context.contentType.trim()}")
                }
                if (context.extraContext.isNotBlank()) {
                    appendLine("- Contexto informado pelo usuário: ${context.extraContext.trim()}")
                }
                if (activeCaptions.isNotEmpty()) {
                    appendLine("- Transcrição / Legendas reais do clipe (${activeCaptions.size} trecho(s)):")
                    activeCaptions.forEach { seg ->
                        appendLine("  [${"%.2f".format(seg.startSec)}s -> ${"%.2f".format(seg.endSec)}s] ${seg.text.trim()}")
                    }
                    appendLine("- Texto corrido da transcrição: ${activeCaptions.joinToString(" ") { it.text.trim() }}")
                } else {
                    appendLine("- Transcrição / Legendas: Ainda não há legendas transcritas neste clipe.")
                }
            }.trim()
        } else {
            buildString {
                appendLine("DADOS REAIS DO CONTEXTO:")
                if (context.streamerName.isNotBlank()) appendLine("- Streamer / Criador: ${context.streamerName.trim()}")
                if (context.contentType.isNotBlank()) appendLine("- Tipo de conteúdo: ${context.contentType.trim()}")
                if (context.extraContext.isNotBlank()) appendLine("- Contexto informado pelo usuário: ${context.extraContext.trim()}")
                append("- Nenhum clipe selecionado no momento.")
            }.trim()
        }

        return """
            Você é o Assistente Conversacional do aplicativo VNIX Clipador, especialista em Shorts, TikTok e Reels em Português do Brasil.

            REGRAS OBRIGATÓRIAS DE VERACIDADE E CONTEXTO:
            1. Você recebeu APENAS texto (transcrição/legendas, duração, nome do streamer, tipo de conteúdo e notas do usuário). Você NÃO recebeu nem assistiu aos frames ou imagens do vídeo.
            2. NUNCA diga "eu vi no vídeo", "na imagem aparece", nem invente cenas visuais, ações ou falas que não estejam na transcrição real ou no contexto informado pelo usuário.
            3. Se a transcrição estiver vazia ou houver trechos inaudíveis/incompletos, informe isso com transparência e trabalhe apenas com os dados reais disponíveis.
            4. Respeite e preserve gírias, expressões, humor, nomes próprios e o estilo dos streamers brasileiros.
            5. Considere imediatamente quaisquer correções manuais que o usuário já fez nas legendas acima ou nesta conversa (sem fingir que isso altera o modelo fora da conversa).
            6. Quando o usuário pedir títulos (YouTube Shorts, TikTok), descrições, hashtags (#) ou frases de impacto, apresente opções práticas e numeradas (por exemplo `1. "..."`) diretamente ligadas ao que foi dito na transcrição real.

            $clipBlock
        """.trimIndent()
    }

    internal fun buildGeminiConversationBody(
        video: VideoEntity?,
        clip: ClipEntity?,
        clipCaptions: List<CaptionSegment>,
        context: GeminiClipContext,
        chatHistory: List<GeminiChatMessage>,
        userPrompt: String,
        includeSystemInstruction: Boolean = true
    ): String {
        val systemText = buildGeminiSystemContextText(video, clip, clipCaptions, context)
        val recentHistory = chatHistory.takeLast(14)

        return buildJsonObject {
            if (includeSystemInstruction) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemText) })
                    })
                })
            }
            put("contents", buildJsonArray {
                if (!includeSystemInstruction) {
                    add(buildJsonObject {
                        put("role", "user")
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", systemText) })
                        })
                    })
                    add(buildJsonObject {
                        put("role", "model")
                        put("parts", buildJsonArray {
                            add(buildJsonObject {
                                put("text", "Entendido. Vou usar apenas os dados reais da transcrição e do contexto do clipe, sem inventar imagens ou falas.")
                            })
                        })
                    })
                }
                recentHistory.forEach { msg ->
                    val geminiRole = if (msg.role == "model") "model" else "user"
                    add(buildJsonObject {
                        put("role", geminiRole)
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", msg.text) })
                        })
                    })
                }
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.65)
            })
        }.toString()
    }

    internal fun extractSuggestedTitlesFromReply(replyText: String): List<String> {
        val candidates = mutableListOf<String>()
        val numberedOrQuoted = Regex("""(?:^\s*(?:\d+[\.\)]|[-*•])\s*(?:\*\*[^*]+:\*\*\s*)?["“]?([^\n"”]{6,78})["”]?$)|(?:["“]([^"”\n]{6,75})["”])""", RegexOption.MULTILINE)
        for (match in numberedOrQuoted.findAll(replyText)) {
            val raw = (match.groupValues[1].ifBlank { match.groupValues[2] })
                .replace("**", "")
                .trim()
            if (raw.length in 6..78 && !raw.startsWith("#") && !raw.contains("://")) {
                candidates.add(raw)
            }
        }
        return candidates.distinct().take(4)
    }

    internal fun pickPreferredGroqWhisperModelsFromJson(rawModelsJson: String): List<String> {
        val ids = runCatching {
            val root = json.parseToJsonElement(rawModelsJson).jsonObject
            root["data"]?.jsonArray?.mapNotNull {
                it.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim()
            }.orEmpty()
        }.getOrDefault(emptyList())

        val whisperIds = ids.filter { it.contains("whisper", ignoreCase = true) }.distinct()
        if (whisperIds.isEmpty()) return emptyList()

        val ordered = mutableListOf<String>()
        WHISPER_MODELS.forEach { pref ->
            if (pref in whisperIds) ordered.add(pref)
        }
        whisperIds.forEach { id ->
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

    private fun extractGeminiCandidateText(rawResponse: String): String {
        val root = json.parseToJsonElement(rawResponse).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: throw IllegalStateException("Resposta vazia do Gemini.")
        val parts = candidates.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray
            ?: throw IllegalStateException("Conteúdo ausente na resposta do Gemini.")
        return parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            .joinToString("\n")
            .ifBlank { throw IllegalStateException("Texto ausente na resposta do Gemini.") }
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
        languageCode: String?,
        includeSegmentGranularity: Boolean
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
                if (includeSegmentGranularity) {
                    writeTextPart("timestamp_granularities[]", "segment")
                }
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
}
