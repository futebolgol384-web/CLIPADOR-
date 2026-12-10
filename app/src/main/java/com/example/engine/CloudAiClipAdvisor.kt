package com.example.engine

import com.example.data.ClipEntity
import com.example.data.VideoEntity
import com.example.model.AiLabAnalysisResult
import com.example.model.AiProvider
import com.example.model.CaptionSegment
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

/**
 * Lightweight cloud AI evaluator driven by end-user API keys (Groq or Google Gemini).
 * Uses the clip's existing captions (created by the user), title, duration, and local signal
 * indicators to recommend the best viral title, best hashtags (#), and a virality score.
 */
object CloudAiClipAdvisor {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private class CloudHttpException(
        val httpCode: Int,
        val rawBody: String,
        message: String
    ) : IllegalStateException(message)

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

    suspend fun analyzeClipWithCloudAi(
        provider: AiProvider,
        apiKey: String,
        video: VideoEntity,
        clip: ClipEntity,
        clipCaptions: List<CaptionSegment>,
        onProgress: (String) -> Unit = {}
    ): AiLabAnalysisResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) {
            "Cole sua chave da API (${provider.label}) antes de testar."
        }

        val activeCaptions = clipCaptions.filter { it.text.isNotBlank() }
        val clipDur = (clip.endSec - clip.startSec).coerceAtLeast(0.5f)
        val prompt = buildEditorialPrompt(
            video = video,
            clip = clip,
            clipDur = clipDur,
            captions = activeCaptions
        )

        return@withContext when (provider) {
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
    }

    private fun runGroqTextPipeline(
        apiKey: String,
        clip: ClipEntity,
        prompt: String,
        usedCaptionsCount: Int,
        onProgress: (String) -> Unit
    ): AiLabAnalysisResult {
        onProgress("Consultando modelos disponíveis na Groq...")
        val chatModels = resolveGroqChatModels(apiKey)

        var rawChatResponse: String? = null
        var usedChatModel = chatModels.first()
        var lastChatErr: Throwable? = null

        for (modelId in chatModels) {
            onProgress("Gerando nota, título e # ($modelId)...")
            try {
                rawChatResponse = callGroqChatWithJsonFallback(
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

        val finalRaw = rawChatResponse
            ?: throw (lastChatErr ?: IllegalStateException("Nenhum modelo de texto disponível na sua conta Groq."))
        val contentJson = extractOpenAiChoiceContent(finalRaw)
        return parseEditorialReviewJson(
            rawJson = contentJson,
            clip = clip,
            providerLabel = "Groq • $usedChatModel",
            usedCaptionsCount = usedCaptionsCount
        )
    }

    private fun runGeminiTextPipeline(
        apiKey: String,
        clip: ClipEntity,
        prompt: String,
        usedCaptionsCount: Int,
        onProgress: (String) -> Unit
    ): AiLabAnalysisResult {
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

        var rawResponse: String? = null
        var usedModel = geminiModels.first()
        var lastErr: Throwable? = null

        for (modelId in geminiModels) {
            onProgress("Gerando nota, título e # ($modelId)...")
            try {
                rawResponse = try {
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

        val finalRaw = rawResponse
            ?: throw (lastErr ?: IllegalStateException("Nenhum modelo Gemini disponível para esta chave."))
        val contentJson = extractGeminiCandidateText(finalRaw)
        return parseEditorialReviewJson(
            rawJson = contentJson,
            clip = clip,
            providerLabel = "Gemini • $usedModel",
            usedCaptionsCount = usedCaptionsCount
        )
    }

    private fun callGroqChatWithJsonFallback(
        apiKey: String,
        modelId: String,
        prompt: String
    ): String {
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
        val raw = runCatching {
            getJson(
                urlStr = "https://api.groq.com/openai/v1/models",
                headers = mapOf("Authorization" to "Bearer $apiKey"),
                providerName = "Groq"
            )
        }.getOrElse { err ->
            if (err is CloudHttpException && (err.httpCode == 401 || err.httpCode == 403)) throw err
            return PREFERRED_GROQ_MODELS
        }
        return pickPreferredGroqChatModelsFromJson(raw).ifEmpty { PREFERRED_GROQ_MODELS }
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
        val raw = runCatching {
            getJson(
                urlStr = "https://generativelanguage.googleapis.com/v1beta/models",
                headers = mapOf("x-goog-api-key" to apiKey),
                providerName = "Gemini"
            )
        }.getOrElse { err ->
            if (err is CloudHttpException && (err.httpCode == 401 || err.httpCode == 403)) throw err
            return FALLBACK_GEMINI_MODELS
        }
        val ids = runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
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

        if (filtered.isEmpty()) return FALLBACK_GEMINI_MODELS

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
        usedCaptionsCount: Int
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
            usedCaptionsCount = usedCaptionsCount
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
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            return readHttpResponse(conn, providerName)
        } finally {
            conn.disconnect()
        }
    }

    private fun postJson(
        urlStr: String,
        headers: Map<String, String>,
        bodyJson: String,
        providerName: String
    ): String {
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
            return readHttpResponse(conn, providerName)
        } finally {
            conn.disconnect()
        }
    }

    private fun readHttpResponse(conn: HttpURLConnection, providerName: String): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code in 200..299) return text

        val friendly = when (code) {
            401, 403 -> "Chave da API $providerName inválida ou sem permissão (HTTP $code). Confira sua chave."
            429 -> "Limite gratuito da API $providerName atingido no momento (HTTP 429). Aguarde alguns segundos."
            else -> "Erro da API $providerName (HTTP $code): ${extractErrorMessage(text)}"
        }
        throw CloudHttpException(httpCode = code, rawBody = text, message = friendly)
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
