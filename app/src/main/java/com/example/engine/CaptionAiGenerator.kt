package com.example.engine

import com.example.model.CaptionSegment
import java.util.UUID

data class CaptionAiResult(
    val segments: List<CaptionSegment>,
    val isPlaceholder: Boolean,
    val notice: String
)

interface CaptionAiGenerator {
    suspend fun generateSampleOrAiCaptions(clipDurationSec: Float): CaptionAiResult
}

/**
 * Fallback implementation used while Firebase AI Logic is not enabled.
 * Returns clearly labeled sample captions and informs the user that automatic Gemini transcription
 * requires enabling Firebase AI Logic.
 */
class PlaceholderCaptionAiGenerator : CaptionAiGenerator {
    override suspend fun generateSampleOrAiCaptions(clipDurationSec: Float): CaptionAiResult {
        val dur = clipDurationSec.coerceAtLeast(1.0f)
        val phrases = listOf(
            "Exemplo de legenda",
            "Edite este texto",
            "Ou dite por voz",
            "Personalize tudo abaixo"
        )
        val step = (dur / phrases.size).coerceAtLeast(0.4f)
        val samples = phrases.mapIndexedNotNull { idx, text ->
            val s = idx * step
            if (s >= dur - 0.25f) return@mapIndexedNotNull null
            val e = ((idx + 1) * step).coerceAtMost(dur)
            CaptionSegment(
                id = "sample_${UUID.randomUUID().toString().take(6)}",
                startSec = s,
                endSec = e,
                text = text
            )
        }
        return CaptionAiResult(
            segments = samples,
            isPlaceholder = true,
            notice = "Aviso: a transcrição automática por IA (Gemini) requer ativar o Firebase no projeto. Estas são legendas de exemplo — edite abaixo, dite por voz ou importe um texto/.SRT."
        )
    }
}
