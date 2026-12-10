package com.example.engine

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.data.ClipEntity
import com.example.data.VideoEntity
import com.example.media.MediaProbe
import com.example.model.AiLabAnalysisResult
import com.example.model.AiProvider
import com.example.model.CaptionSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Cloud AI test engine driven strictly by end-user provided API keys (Groq or Google Gemini).
 * Extracts the clip's 16kHz mono WAV audio locally, runs speech transcription with timestamps,
 * and asks the LLM for moment evaluation, viral title ideas, post captions, and hashtags.
 */
object CloudAiClipAdvisor {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Serializable
    private data class WhisperWord(
        val word: String = "",
        val start: Float = 0f,
        val end: Float = 0f
    )

    @Serializable
    private data class WhisperSegment(
        val start: Float = 0f,
        val end: Float = 0f,
        val text: String = ""
    )

    @Serializable
    private data class WhisperVerboseResponse(
        val text: String = "",
        val words: List<WhisperWord> = emptyList(),
        val segments: List<WhisperSegment> = emptyList()
    )

    suspend fun analyzeClipWithCloudAi(
        context: Context,
        provider: AiProvider,
        apiKey: String,
        video: VideoEntity,
        clip: ClipEntity,
        languageTag: String = "pt",
        maxWordsPerCaption: Int = 3,
        silenceDb: Int = -34,
        onProgress: (String) -> Unit = {}
    ): AiLabAnalysisResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) {
            "Cole sua chave da API (${provider.label}) na parte superior antes de testar."
        }
        if (MediaProbe.isAdaptiveStreamUrl(video.uriString)) {
            throw IllegalStateException("Links de stream ao vivo (.m3u8/.mpd) ainda não suportam extração de áudio para a IA. Use um vídeo MP4 importado.")
        }

        val clipDur = (clip.endSec - clip.startSec).coerceAtLeast(0.5f)
        onProgress("Extraindo áudio do clipe (${"%.1f".format(clipDur)}s)...")
        val wavBytes = CaptionTools.extractClipWavBytes(
            context = context,
            uri = Uri.parse(video.uriString),
            clipStartSec = clip.startSec,
            clipEndSec = clip.endSec,
            silenceDb = silenceDb
        )

        return@withContext when (provider) {
            AiProvider.GROQ -> runGroqPipeline(
                apiKey = cleanKey,
                video = video,
                clip = clip,
                clipDur = clipDur,
                wavBytes = wavBytes,
                languageTag = languageTag,
                maxWordsPerCaption = maxWordsPerCaption,
                onProgress = onProgress
            )
            AiProvider.GEMINI -> runGeminiPipeline(
                apiKey = cleanKey,
                video = video,
                clip = clip,
                clipDur = clipDur,
                wavBytes = wavBytes,
                languageTag = languageTag,
                maxWordsPerCaption = maxWordsPerCaption,
                onProgress = onProgress
            )
        }
    }

    private fun runGroqPipeline(
        apiKey: String,
        video: VideoEntity,
        clip: ClipEntity,
        clipDur: Float,
        wavBytes: ByteArray?,
        languageTag: String,
        maxWordsPerCaption: Int,
        onProgress: (String) -> Unit
    ): AiLabAnalysisResult {
        var transcriptText = ""
        var captions = emptyList<CaptionSegment>()

        if (wavBytes != null && wavBytes.size > 44) {
            onProgress("Transcrevendo fala com Whisper (Groq)...")
            val whisperJson = postGroqWhisperMultipart(
                apiKey = apiKey,
                wavBytes = wavBytes,
                languageTag = languageTag
            )
            val parsed = parseWhisperVerboseJsonToCaptions(
                rawJson = whisperJson,
                clipDurationSec = clipDur,
                maxWordsPerChunk = maxWordsPerCaption
            )
            transcriptText = parsed.first
            captions = parsed.second
        }

        onProgress("Avaliando momento e gerando títulos (Llama 3.3)...")
        val prompt = buildEditorialPrompt(
            video = video,
            clip = clip,
            clipDur = clipDur,
            transcriptText = transcriptText,
            includeTimedCaptions = false,
            languageTag = languageTag,
            maxWordsPerCaption = maxWordsPerCaption
        )
        val chatBody = buildJsonObject {
            put("model", "llama-3.3-70b-versatile")
            put("temperature", 0.4)
            put("response_format", buildJsonObject { put("type", "json_object") })
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put(
                        "content",
                        "Você é um editor especialista em Shorts, TikTok e Reels. Responda sempre em JSON válido no idioma solicitado."
                    )
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                })
            })
        }.toString()

        val rawChatResponse = postJson(
            urlStr = "https://api.groq.com/openai/v1/chat/completions",
            headers = mapOf("Authorization" to "Bearer $apiKey"),
            bodyJson = chatBody,
            providerName = "Groq"
        )
        val contentJson = extractOpenAiChoiceContent(rawChatResponse)
        return parseEditorialReviewJson(
            rawJson = contentJson,
            clip = clip,
            providerLabel = "Groq • Whisper + Llama 3.3",
            fallbackTranscript = transcriptText,
            overrideCaptions = captions
        )
    }

    private fun runGeminiPipeline(
        apiKey: String,
        video: VideoEntity,
        clip: ClipEntity,
        clipDur: Float,
        wavBytes: ByteArray?,
        languageTag: String,
        maxWordsPerCaption: Int,
        onProgress: (String) -> Unit
    ): AiLabAnalysisResult {
        val hasAudioPayload = wavBytes != null && wavBytes.size > 44
        onProgress(
            if (hasAudioPayload) "Ouvindo áudio e analisando momento no Gemini..."
            else "Analisando metadados do clipe no Gemini..."
        )
        val prompt = buildEditorialPrompt(
            video = video,
            clip = clip,
            clipDur = clipDur,
            transcriptText = "",
            includeTimedCaptions = hasAudioPayload,
            languageTag = languageTag,
            maxWordsPerCaption = maxWordsPerCaption
        )

        val partsJson = buildJsonArray {
            if (hasAudioPayload) {
                val base64Audio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
                add(buildJsonObject {
                    put("inline_data", buildJsonObject {
                        put("mime_type", "audio/wav")
                        put("data", base64Audio)
                    })
                })
            }
            add(buildJsonObject {
                put("text", prompt)
            })
        }

        val requestBody = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", partsJson)
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.3)
                put("responseMimeType", "application/json")
            })
        }.toString()

        val rawResponse = postJson(
            urlStr = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            headers = mapOf("x-goog-api-key" to apiKey),
            bodyJson = requestBody,
            providerName = "Gemini"
        )
        val contentJson = extractGeminiCandidateText(rawResponse)
        return parseEditorialReviewJson(
            rawJson = contentJson,
            clip = clip,
            providerLabel = "Google Gemini 2.5 Flash",
            fallbackTranscript = "",
            overrideCaptions = emptyList(),
            clipDurationSec = clipDur
        )
    }

    private fun buildEditorialPrompt(
        video: VideoEntity,
        clip: ClipEntity,
        clipDur: Float,
        transcriptText: String,
        includeTimedCaptions: Boolean,
        languageTag: String,
        maxWordsPerCaption: Int
    ): String {
        val audioCue = if (clip.audioEnergy > 0 || clip.visualMotion > 0) {
            "Indicadores locais: Energia de áudio ${clip.audioEnergy}/100, Picos ${clip.audioPeaks}, Fala ativa ${clip.activeAudioPct}%, Movimento visual ${clip.visualMotion}/100, Cortes de cena ${clip.sceneActivity}."
        } else {
            "Clipe manual de ${"%.1f".format(clipDur)} segundos."
        }
        val transcriptSection = if (transcriptText.isNotBlank()) {
            "Transcrição exata da fala neste clipe:\n\"\"\"$transcriptText\"\"\""
        } else if (includeTimedCaptions) {
            "Ouça atentamente o áudio anexado deste clipe de ${"%.1f".format(clipDur)} segundos."
        } else {
            "Clipe sem fala detectada no áudio; avalie pelo título atual (${clip.title}) e energia/movimento."
        }
        val captionSchema = if (includeTimedCaptions) {
            """
            "transcriptText": "transcrição completa do que foi falado (ou vazio se não houver fala)",
            "captions": [
              {"startSec": 0.2, "endSec": 1.4, "text": "frase curta com até $maxWordsPerCaption palavras"}
            ],
            """.trimIndent()
        } else ""

        return """
            Você está analisando UM CLIPE curto (${"%.1f".format(clipDur)}s, de ${"%.1f".format(clip.startSec)}s até ${"%.1f".format(clip.endSec)}s) retirado do vídeo "${video.name}".
            Título atual do clipe: "${clip.title}"
            Idioma principal: $languageTag
            $audioCue
            $transcriptSection

            Avalie se esse momento tem potencial para viralizar em Shorts/TikTok/Reels e como deixá-lo ainda melhor.
            Retorne EXATAMENTE um JSON neste formato (responda em Português do Brasil):
            {
              "viralScore": 0 a 100 (inteiro),
              "verdictSummary": "Resumo direto de 2 frases explicando por que o momento funciona ou o que falta para prender atenção nos primeiros 3s",
              "improvementTips": ["dica prática 1 (ex: corte, legenda, gancho)", "dica prática 2", "dica prática 3"],
              "suggestedTitles": ["título curto chamativo 1", "título curto chamativo 2", "título curto chamativo 3"],
              "suggestedPostCaption": "legenda curta de postagem para descrição do vídeo",
              "hashtags": ["#shorts", "#clips", "#viral", "#tag4", "#tag5"]${if (captionSchema.isNotEmpty()) ",\n              $captionSchema" else ""}
            }
        """.trimIndent()
    }

    /**
     * Parses Groq Whisper verbose_json word timestamps into crisp short CaptionSegments
     * snapped accurately to the spoken words. Falls back to segment timestamps if words are absent.
     */
    fun parseWhisperVerboseJsonToCaptions(
        rawJson: String,
        clipDurationSec: Float,
        maxWordsPerChunk: Int = 3
    ): Pair<String, List<CaptionSegment>> {
        val safeDur = clipDurationSec.coerceAtLeast(0.5f)
        val maxWords = maxWordsPerChunk.coerceIn(1, 6)
        val decoded = runCatching { json.decodeFromString<WhisperVerboseResponse>(rawJson) }
            .getOrElse { return "" to emptyList() }
        val fullText = decoded.text.trim()

        val validWords = decoded.words.filter { it.word.isNotBlank() }
        if (validWords.isNotEmpty()) {
            val result = mutableListOf<CaptionSegment>()
            val bucket = mutableListOf<WhisperWord>()

            fun flushBucket() {
                if (bucket.isEmpty()) return
                val text = bucket.joinToString(" ") { it.word.trim() }
                    .replace(Regex("\\s+([,.!?])"), "$1")
                    .trim()
                if (text.isNotEmpty()) {
                    val s = bucket.first().start.coerceIn(0f, (safeDur - 0.15f).coerceAtLeast(0f))
                    val rawEnd = bucket.last().end
                    val e = rawEnd.coerceAtLeast(s + 0.18f).coerceAtMost(safeDur)
                    result.add(
                        CaptionSegment(
                            id = "ai_${UUID.randomUUID().toString().take(8)}",
                            startSec = s,
                            endSec = e,
                            text = text
                        )
                    )
                }
                bucket.clear()
            }

            for (w in validWords) {
                val prev = bucket.lastOrNull()
                val gap = if (prev != null) (w.start - prev.end) else 0f
                val prevEndsPunct = prev?.word?.trim()?.let {
                    it.endsWith(".") || it.endsWith("!") || it.endsWith("?") || it.endsWith(",")
                } == true

                if (bucket.isNotEmpty() && (bucket.size >= maxWords || gap > 0.45f || prevEndsPunct)) {
                    flushBucket()
                }
                bucket.add(w)
            }
            flushBucket()
            return fullText to result
        }

        // Fallback to Whisper segment timestamps if word granularities weren't returned
        val segCaptions = mutableListOf<CaptionSegment>()
        for (seg in decoded.segments) {
            val txt = seg.text.trim()
            if (txt.isEmpty()) continue
            val s = seg.start.coerceIn(0f, (safeDur - 0.15f).coerceAtLeast(0f))
            val e = seg.end.coerceAtLeast(s + 0.25f).coerceAtMost(safeDur)
            val subDur = (e - s).coerceAtLeast(0.25f)
            val chunked = CaptionTools.autoChunkTextToSegments(
                rawText = txt,
                clipDurationSec = subDur,
                maxWordsPerChunk = maxWords
            )
            chunked.forEach { c ->
                segCaptions.add(
                    c.copy(
                        id = "ai_${UUID.randomUUID().toString().take(8)}",
                        startSec = (s + c.startSec).coerceIn(0f, safeDur),
                        endSec = (s + c.endSec).coerceIn(s + 0.15f, safeDur)
                    )
                )
            }
        }
        return fullText to segCaptions
    }

    internal fun parseEditorialReviewJson(
        rawJson: String,
        clip: ClipEntity,
        providerLabel: String,
        fallbackTranscript: String,
        overrideCaptions: List<CaptionSegment>,
        clipDurationSec: Float = (clip.endSec - clip.startSec).coerceAtLeast(0.5f)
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
            .ifBlank { "Momento analisado pela IA." }

        val tips = obj.stringList("improvementTips")
            .ifEmpty { listOf("Destaque o gancho nos primeiros 3 segundos e use legendas dinâmicas.") }

        val titles = obj.stringList("suggestedTitles")
            .filter { it.isNotBlank() }
            .take(4)
            .ifEmpty { listOf(clip.title) }

        val postCaption = obj.stringOrEmpty("suggestedPostCaption")
        val hashtags = obj.stringList("hashtags")
            .map { tag ->
                val clean = tag.trim().replace(" ", "")
                if (clean.startsWith("#")) clean else "#$clean"
            }
            .filter { it.length > 1 }
            .distinct()

        val transcript = obj.stringOrEmpty("transcriptText").ifBlank { fallbackTranscript }

        val finalCaptions = if (overrideCaptions.isNotEmpty()) {
            overrideCaptions
        } else {
            parseGeminiCaptionArray(obj["captions"], clipDurationSec)
        }

        return AiLabAnalysisResult(
            clipId = clip.id,
            clipTitle = clip.title,
            providerLabel = providerLabel,
            viralScore = viralScore,
            verdictSummary = verdict,
            improvementTips = tips,
            suggestedTitles = titles,
            suggestedPostCaption = postCaption,
            hashtags = hashtags,
            transcriptText = transcript,
            captions = finalCaptions
        )
    }

    private fun parseGeminiCaptionArray(
        elem: JsonElement?,
        clipDur: Float
    ): List<CaptionSegment> {
        val arr = elem as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val text = o.stringOrEmpty("text")
            if (text.isBlank()) return@mapNotNull null
            val rawS = o["startSec"]?.jsonPrimitive?.floatOrNull ?: return@mapNotNull null
            val rawE = o["endSec"]?.jsonPrimitive?.floatOrNull ?: (rawS + 1.2f)
            val s = rawS.coerceIn(0f, (clipDur - 0.15f).coerceAtLeast(0f))
            val e = rawE.coerceAtLeast(s + 0.18f).coerceAtMost(clipDur)
            CaptionSegment(
                id = "gem_${UUID.randomUUID().toString().take(8)}",
                startSec = s,
                endSec = e,
                text = text
            )
        }
    }

    internal fun stripMarkdownCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val lines = trimmed.lines()
        val droppedStart = if (lines.firstOrNull()?.startsWith("```") == true) lines.drop(1) else lines
        val droppedEnd = if (droppedStart.lastOrNull()?.trim() == "```") droppedStart.dropLast(1) else droppedStart
        return droppedEnd.joinToString("\n").trim()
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

    private fun postGroqWhisperMultipart(
        apiKey: String,
        wavBytes: ByteArray,
        languageTag: String
    ): String {
        val boundary = "----VnixBoundary${System.currentTimeMillis()}"
        val url = URL("https://api.groq.com/openai/v1/audio/transcriptions")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(BufferedOutputStream(conn.outputStream)).use { out ->
                fun writeField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.writeBytes("$value\r\n")
                }

                writeField("model", "whisper-large-v3-turbo")
                writeField("response_format", "verbose_json")
                writeField("timestamp_granularities[]", "word")
                writeField("timestamp_granularities[]", "segment")
                if (languageTag.isNotBlank()) {
                    writeField("language", languageTag.substringBefore('-').lowercase())
                }

                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"clip_audio.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                out.write(wavBytes)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            return readHttpResponse(conn, "Groq Whisper")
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
            readTimeout = 60_000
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
            413 -> "Áudio do clipe muito grande para envio grátis. Tente um clipe mais curto."
            else -> "Erro da API $providerName (HTTP $code): ${extractErrorMessage(text)}"
        }
        throw IllegalStateException(friendly)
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
