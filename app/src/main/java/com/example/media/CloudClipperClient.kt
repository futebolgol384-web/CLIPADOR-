package com.example.media

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

@Serializable
data class CloudClipRequest(
    val url: String,
    val startTime: String,
    val durationSec: Int
)

@Serializable
data class CloudClipResponse(
    val ok: Boolean = false,
    val clipId: String? = null,
    val title: String? = null,
    val durationSec: Int? = null,
    val sizeBytes: Long? = null,
    val downloadPath: String? = null,
    val error: String? = null
)

@Serializable
data class CloudHealthResponse(
    val ok: Boolean = false,
    val service: String? = null,
    val maxDurationSec: Int? = null
)

data class CloudDownloadedClip(
    val file: File,
    val title: String,
    val durationSec: Int
)

object CloudClipperClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun normalizeServerUrl(raw: String): Result<String> {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Configure o endereço do seu servidor nuvem primeiro."))
        }
        val parsed = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Endereço do servidor inválido."))
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Result.failure(IllegalArgumentException("O servidor precisa começar com https:// ou http://."))
        }
        if (parsed.host.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Domínio do servidor inválido."))
        }
        return Result.success(trimmed)
    }

    fun validateSourcePageUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Cole o link da live ou VOD (Kick, Twitch, etc.)."))
        }
        val parsed = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Link inválido."))
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Result.failure(IllegalArgumentException("O link precisa começar com https:// ou http://."))
        }
        if (parsed.host.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Link sem domínio válido."))
        }
        return Result.success(trimmed)
    }

    fun parseStartTimeToSeconds(raw: String): Result<Int> {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return Result.success(0)
        cleaned.toDoubleOrNull()?.let { num ->
            if (!num.isFinite() || num < 0) {
                return Result.failure(IllegalArgumentException("Tempo inicial inválido."))
            }
            return Result.success(num.toInt())
        }
        val parts = cleaned.split(":").map { it.trim() }
        if (parts.size !in 2..3 || parts.any { p -> p.isEmpty() || p.any { !it.isDigit() } }) {
            return Result.failure(
                IllegalArgumentException("Use segundos (ex: 90) ou formato MM:SS / HH:MM:SS (ex: 01:24:10).")
            )
        }
        val nums = parts.mapNotNull { it.toIntOrNull() }
        if (nums.size != parts.size) {
            return Result.failure(IllegalArgumentException("Tempo inicial inválido."))
        }
        val total = if (nums.size == 2) {
            nums[0] * 60 + nums[1]
        } else {
            nums[0] * 3600 + nums[1] * 60 + nums[2]
        }
        return Result.success(total.coerceAtLeast(0))
    }

    suspend fun checkHealth(serverUrl: String): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeServerUrl(serverUrl).getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/health")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Servidor respondeu HTTP ${resp.code}")
                }
                val parsed = json.decodeFromString<CloudHealthResponse>(bodyStr)
                if (!parsed.ok) {
                    throw IllegalStateException("Servidor não está pronto.")
                }
                "Servidor online (${parsed.service ?: "vnix-cloud-clipper"})"
            }
        }
    }

    suspend fun trimAndDownloadClip(
        context: Context,
        serverUrl: String,
        apiToken: String,
        sourceUrl: String,
        startTimeRaw: String,
        durationSec: Int,
        onProgress: (Int, String) -> Unit
    ): CloudDownloadedClip = withContext(Dispatchers.IO) {
        val baseUrl = normalizeServerUrl(serverUrl).getOrThrow()
        val validSource = validateSourcePageUrl(sourceUrl).getOrThrow()
        val startSeconds = parseStartTimeToSeconds(startTimeRaw).getOrThrow()
        val clampedDuration = durationSec.coerceIn(5, 180)

        onProgress(12, "Pedindo trecho de ${clampedDuration}s para o servidor...")

        val payload = json.encodeToString(
            CloudClipRequest(
                url = validSource,
                startTime = startSeconds.toString(),
                durationSec = clampedDuration
            )
        )

        val clipReqBuilder = Request.Builder()
            .url("$baseUrl/api/clip")
            .post(payload.toRequestBody(jsonMediaType))
        if (apiToken.isNotBlank()) {
            clipReqBuilder.addHeader("Authorization", "Bearer ${apiToken.trim()}")
        }

        val clipMeta = httpClient.newCall(clipReqBuilder.build()).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            val parsed = runCatching { json.decodeFromString<CloudClipResponse>(bodyStr) }.getOrNull()
            if (!resp.isSuccessful || parsed == null || !parsed.ok) {
                val msg = parsed?.error ?: "Servidor retornou erro HTTP ${resp.code}"
                throw IllegalStateException(msg)
            }
            parsed
        }

        val dlPath = clipMeta.downloadPath
            ?.takeIf { Regex("^/clips/[a-f0-9]{16}\\.mp4$").matches(it) }
            ?: throw IllegalStateException("Resposta do servidor com caminho de clipe inválido.")

        onProgress(55, "Baixando só o trecho cortado (~leve)...")

        val dlReqBuilder = Request.Builder()
            .url("$baseUrl$dlPath")
            .get()
        if (apiToken.isNotBlank()) {
            dlReqBuilder.addHeader("Authorization", "Bearer ${apiToken.trim()}")
        }

        val cloudDir = File(context.filesDir, "cloud_imports").apply { mkdirs() }
        val safeId = (clipMeta.clipId ?: System.currentTimeMillis().toString())
            .replace(Regex("[^A-Za-z0-9_-]"), "")
            .ifBlank { "clip" }
        val outFile = File(cloudDir, "vnix_cloud_$safeId.mp4")

        httpClient.newCall(dlReqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Falha ao baixar trecho do servidor (HTTP ${resp.code}).")
            }
            val body = resp.body ?: throw IllegalStateException("Resposta de download vazia.")
            val totalBytes = body.contentLength()
            body.byteStream().use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var copied = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        copied += read
                        if (totalBytes > 0L) {
                            val pct = 55 + ((copied * 35L) / totalBytes).toInt().coerceIn(0, 35)
                            onProgress(pct, "Baixando trecho (${copied / (1024 * 1024)} MB)...")
                        }
                    }
                }
            }
        }

        if (!outFile.exists() || outFile.length() == 0L) {
            outFile.delete()
            throw IllegalStateException("Trecho baixado ficou vazio.")
        }

        onProgress(92, "Importando trecho no estúdio...")
        CloudDownloadedClip(
            file = outFile,
            title = clipMeta.title?.takeIf { it.isNotBlank() } ?: "Clipe da Live",
            durationSec = clipMeta.durationSec ?: clampedDuration
        )
    }
}
