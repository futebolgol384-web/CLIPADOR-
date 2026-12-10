package com.example.model

import kotlinx.serialization.Serializable

@Serializable
data class TimelinePoint(
    val second: Int,
    val rmsDb: Float,
    val peakDb: Float,
    val silenceFraction: Float,
    val sceneChanges: Int,
    val motion: Float,
    val activity: Float
)

@Serializable
data class TrackKeyframe(
    val timeSec: Float,
    val focusX: Float,
    val focusY: Float,
    val motion: Float
)

@Serializable
data class ClipIndicators(
    val audioEnergy: Int,
    val audioPeaks: Int,
    val activeAudioPct: Int,
    val visualMotion: Int,
    val sceneActivity: Int,
    val maxPeakDb: Float? = null
)

@Serializable
data class SilenceInterval(
    val startSec: Float,
    val endSec: Float
)

@Serializable
data class SceneEvent(
    val timeSec: Float,
    val score: Float
)

@Serializable
data class AnalysisResultData(
    val timeline: List<TimelinePoint>,
    val silenceIntervals: List<SilenceInterval>,
    val sceneEvents: List<SceneEvent>,
    val totalSilenceSec: Float,
    val sceneChangesCount: Int,
    val avgRmsDb: Float,
    val peakMaxDb: Float
)

enum class ExportPreset(
    val id: String,
    val label: String,
    val shortLabel: String,
    val maxFps: Int,
    val audioBitrate: Int
) {
    SHORTS("shorts", "YouTube Shorts (MP4)", "Shorts", 60, 192_000),
    TIKTOK("tiktok", "TikTok (MP4)", "TikTok", 30, 128_000),
    REELS("reels", "Instagram Reels (30fps)", "Reels", 30, 128_000);

    companion object {
        fun fromId(id: String): ExportPreset = entries.firstOrNull { it.id == id } ?: SHORTS
    }
}

enum class VideoResolution(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int
) {
    SD_540("540x960", "540x960 (Celular Fraco • Leve)", 540, 960),
    HD_720("720x1280", "720x1280 (Rápido Android)", 720, 1280),
    FHD_1080("1080x1920", "1080x1920 (Full HD)", 1080, 1920);

    companion object {
        fun fromId(id: String): VideoResolution = entries.firstOrNull { it.id == id } ?: HD_720
    }
}

enum class EncodeQualityPreset(
    val id: String,
    val label: String,
    val videoBitrate540: Int,
    val videoBitrate720: Int,
    val videoBitrate1080: Int
) {
    FAST("ultrafast", "Rápido (Arquivo Leve)", 2_000_000, 3_200_000, 6_000_000),
    BALANCED("veryfast", "Equilibrado Android", 2_800_000, 4_500_000, 8_500_000),
    HIGH("high", "Alta Qualidade", 4_000_000, 6_500_000, 12_000_000);

    companion object {
        fun fromId(id: String): EncodeQualityPreset = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class AnalysisFocusMode(
    val id: String,
    val label: String,
    val description: String
) {
    BALANCED("balanced", "Equilibrado", "Combina gritos, movimentação corporal, fala e ganchos iniciais"),
    SPEECH("speech", "Gritos e Reações", "Prioriza gritos, risadas, picos de voz, falas fortes e ganchos"),
    ACTION("action", "Movimento e Jogo", "Prioriza movimentação corporal intensa, jogadas e cortes de cena");

    companion object {
        fun fromId(id: String): AnalysisFocusMode = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class AiProvider(
    val id: String,
    val label: String,
    val hintUrl: String
) {
    GROQ("groq", "Groq (Llama)", "console.groq.com/keys"),
    GEMINI("gemini", "Google Gemini", "aistudio.google.com/apikey");

    companion object {
        fun fromId(id: String): AiProvider = entries.firstOrNull { it.id == id } ?: GROQ
    }
}

@Serializable
enum class AiConnectionStatus(val label: String) {
    UNCONFIGURED("Sem chave"),
    UNTESTED("Não testado"),
    CONNECTED("Conectado"),
    RATE_LIMITED("Limite atingido"),
    ERROR("Erro de conexão")
}

@Serializable
data class ProviderTelemetry(
    val providerId: String,
    val status: AiConnectionStatus = AiConnectionStatus.UNCONFIGURED,
    val lastCheckedAtMs: Long? = null,
    val latencyMs: Long? = null,
    val activeModel: String? = null,
    val availableModelsCount: Int = 0,
    val lastError: String? = null,
    val lastHttpCode: Int? = null,
    val limitRequests: Int? = null,
    val remainingRequests: Int? = null,
    val resetRequestsRaw: String? = null,
    val limitTokens: Int? = null,
    val remainingTokens: Int? = null,
    val resetTokensRaw: String? = null,
    val quotaHeadersAvailable: Boolean = false
)

@Serializable
data class DailyAiUsage(
    val date: String,
    val groqTokens: Long = 0L,
    val groqRequests: Int = 0,
    val geminiTokens: Long = 0L,
    val geminiRequests: Int = 0
) {
    val totalTokens: Long get() = groqTokens + geminiTokens
    val totalRequests: Int get() = groqRequests + geminiRequests
}

data class AiLabAnalysisResult(
    val clipId: String,
    val clipTitle: String,
    val providerLabel: String,
    val viralScore: Int,
    val verdictSummary: String,
    val improvementTips: List<String>,
    val bestTitle: String,
    val suggestedTitles: List<String>,
    val suggestedPostCaption: String,
    val hashtags: List<String>,
    val usedCaptionsCount: Int,
    val tokensUsed: Int? = null,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val latencyMs: Long = 0L
)

data class StudioSettings(
    val encodePreset: EncodeQualityPreset = EncodeQualityPreset.BALANCED,
    val defaultResolution: VideoResolution = VideoResolution.HD_720,
    val silenceDb: Int = -30,
    val minSilenceSec: Float = 0.6f,
    val targetClipDuration: Int = 30,
    val exactClipDuration: Boolean = true,
    val maxAutoClips: Int = 8,
    val analysisFocus: AnalysisFocusMode = AnalysisFocusMode.BALANCED,
    val autoSaveGallery: Boolean = true,
    val liteMode: Boolean = false,
    val aiProvider: AiProvider = AiProvider.GROQ,
    val smartAiMode: Boolean = true,
    val groqApiKey: String = "",
    val geminiApiKey: String = ""
) {
    val activeApiKey: String
        get() = keyFor(aiProvider)

    fun keyFor(provider: AiProvider): String = when (provider) {
        AiProvider.GROQ -> groqApiKey.trim()
        AiProvider.GEMINI -> geminiApiKey.trim()
    }
}

enum class JobKind {
    IMPORT,
    ANALYZE,
    TRACK_MOTION,
    EXPORT
}

enum class JobStatus {
    QUEUED,
    RUNNING,
    DONE,
    ERROR,
    CANCELLED
}

data class StudioJob(
    val id: String,
    val kind: JobKind,
    val title: String,
    val status: JobStatus = JobStatus.QUEUED,
    val progress: Int = 0,
    val message: String = "Na fila de processamento..."
)

data class DeviceCapabilities(
    val androidVersion: String,
    val abi: String,
    val hasAvcEncoder: Boolean,
    val hasHevcEncoder: Boolean,
    val hasAacEncoder: Boolean,
    val availableMemoryMb: Long,
    val whisperFreeVerified: Boolean = true
)
