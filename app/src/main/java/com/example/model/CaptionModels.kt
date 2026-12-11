package com.example.model

import androidx.annotation.FontRes
import com.example.R
import kotlinx.serialization.Serializable

enum class CaptionFontOption(
    val id: String,
    val displayName: String,
    @FontRes val fontRes: Int
) {
    MONTSERRAT("montserrat", "Montserrat", R.font.montserrat),
    BEBAS_NEUE("bebas_neue", "Bebas Neue", R.font.bebas_neue),
    BANGERS("bangers", "Bangers (Pop)", R.font.bangers),
    POPPINS("poppins", "Poppins", R.font.poppins),
    OSWALD("oswald", "Oswald", R.font.oswald),
    SPACE_GROTESK("space_grotesk", "Space Grotesk", R.font.space_grotesk);

    companion object {
        fun fromId(id: String): CaptionFontOption =
            entries.firstOrNull { it.id == id } ?: MONTSERRAT
    }
}

@Serializable
data class CaptionWordTiming(
    val word: String,
    val startSec: Float,
    val endSec: Float
)

@Serializable
data class CaptionSegment(
    val id: String,
    val startSec: Float,
    val endSec: Float,
    val text: String,
    val wordTimings: List<CaptionWordTiming> = emptyList()
) {
    val durationSec: Float get() = (endSec - startSec).coerceAtLeast(0.2f)
}

@Serializable
data class CaptionStyle(
    val enabled: Boolean = false,
    val fontId: String = CaptionFontOption.MONTSERRAT.id,
    val fontSizeSp: Float = 44f,
    val textColorHex: Long = 0xFFFFFFFF,
    val highlightColorHex: Long = 0xFFFFD60A,
    val karaokeHighlight: Boolean = true,
    val outlineColorHex: Long = 0xFF000000,
    val outlineWidth: Float = 8f,
    val shadowEnabled: Boolean = true,
    val bgColorHex: Long = 0xFF000000,
    val bgAlpha: Float = 0f,
    val bgCornerRadius: Float = 18f,
    val uppercase: Boolean = true,
    val bold: Boolean = true,
    val positionY: Float = 0.76f,
    val maxWordsPerChunk: Int = 4,
    val syncOffsetMs: Int = 0
)

enum class CaptionPreset(
    val id: String,
    val label: String,
    val style: CaptionStyle
) {
    VIRAL_NEON(
        id = "viral_neon",
        label = "Viral Neon",
        style = CaptionStyle(
            enabled = true,
            fontId = CaptionFontOption.MONTSERRAT.id,
            fontSizeSp = 46f,
            textColorHex = 0xFFFFFFFF,
            highlightColorHex = 0xFFFFD60A,
            karaokeHighlight = true,
            outlineColorHex = 0xFF000000,
            outlineWidth = 10f,
            shadowEnabled = true,
            bgColorHex = 0xFF000000,
            bgAlpha = 0f,
            uppercase = true,
            bold = true,
            positionY = 0.75f
        )
    ),
    GAMER_POP(
        id = "gamer_pop",
        label = "Gamer Pop",
        style = CaptionStyle(
            enabled = true,
            fontId = CaptionFontOption.BANGERS.id,
            fontSizeSp = 50f,
            textColorHex = 0xFFFFEA00,
            highlightColorHex = 0xFF00F5D4,
            karaokeHighlight = true,
            outlineColorHex = 0xFF090D16,
            outlineWidth = 12f,
            shadowEnabled = true,
            bgColorHex = 0xFF000000,
            bgAlpha = 0f,
            uppercase = true,
            bold = true,
            positionY = 0.74f
        )
    ),
    REELS_CLEAN(
        id = "reels_clean",
        label = "Reels Clean",
        style = CaptionStyle(
            enabled = true,
            fontId = CaptionFontOption.POPPINS.id,
            fontSizeSp = 38f,
            textColorHex = 0xFFFFFFFF,
            highlightColorHex = 0xFF38BDF8,
            karaokeHighlight = true,
            outlineColorHex = 0xFF000000,
            outlineWidth = 3f,
            shadowEnabled = true,
            bgColorHex = 0xFF0B0F19,
            bgAlpha = 0.72f,
            bgCornerRadius = 20f,
            uppercase = false,
            bold = true,
            positionY = 0.78f
        )
    ),
    BEBAS_IMPACTO(
        id = "bebas_impacto",
        label = "Bebas Impacto",
        style = CaptionStyle(
            enabled = true,
            fontId = CaptionFontOption.BEBAS_NEUE.id,
            fontSizeSp = 54f,
            textColorHex = 0xFFFFFFFF,
            highlightColorHex = 0xFFFF4D6D,
            karaokeHighlight = true,
            outlineColorHex = 0xFF000000,
            outlineWidth = 10f,
            shadowEnabled = true,
            bgColorHex = 0xFF000000,
            bgAlpha = 0f,
            uppercase = true,
            bold = true,
            positionY = 0.76f
        )
    ),
    BOX_DESTAQUE(
        id = "box_destaque",
        label = "Tarja Forte",
        style = CaptionStyle(
            enabled = true,
            fontId = CaptionFontOption.OSWALD.id,
            fontSizeSp = 42f,
            textColorHex = 0xFF090D16,
            highlightColorHex = 0xFF6D28D9,
            karaokeHighlight = true,
            outlineColorHex = 0xFFFFFFFF,
            outlineWidth = 0f,
            shadowEnabled = false,
            bgColorHex = 0xFFFFD60A,
            bgAlpha = 0.94f,
            bgCornerRadius = 14f,
            uppercase = true,
            bold = true,
            positionY = 0.77f
        )
    ),
    TECH_STREAM(
        id = "tech_stream",
        label = "Streamer",
        style = CaptionStyle(
            enabled = true,
            fontId = CaptionFontOption.SPACE_GROTESK.id,
            fontSizeSp = 40f,
            textColorHex = 0xFFE2E8F0,
            highlightColorHex = 0xFF10B981,
            karaokeHighlight = true,
            outlineColorHex = 0xFF000000,
            outlineWidth = 7f,
            shadowEnabled = true,
            bgColorHex = 0xFF1E293B,
            bgAlpha = 0.55f,
            bgCornerRadius = 18f,
            uppercase = false,
            bold = true,
            positionY = 0.76f
        )
    )
}

object CaptionStyleHelper {
    val COLOR_PALETTE: List<Pair<String, Long>> = listOf(
        "Branco" to 0xFFFFFFFF,
        "Amarelo" to 0xFFFFD60A,
        "Ciano" to 0xFF00F5D4,
        "Verde" to 0xFF10B981,
        "Coral" to 0xFFFF4D6D,
        "Roxo" to 0xFFA855F7,
        "Laranja" to 0xFFFF8500,
        "Preto" to 0xFF090D16
    )

    fun clampStyle(style: CaptionStyle): CaptionStyle {
        val validFont = CaptionFontOption.fromId(style.fontId).id
        return style.copy(
            fontId = validFont,
            fontSizeSp = style.fontSizeSp.coerceIn(22f, 76f),
            outlineWidth = style.outlineWidth.coerceIn(0f, 18f),
            bgAlpha = style.bgAlpha.coerceIn(0f, 0.98f),
            bgCornerRadius = style.bgCornerRadius.coerceIn(0f, 36f),
            positionY = style.positionY.coerceIn(0.08f, 0.92f),
            maxWordsPerChunk = style.maxWordsPerChunk.coerceIn(1, 8),
            syncOffsetMs = style.syncOffsetMs.coerceIn(-1000, 1000)
        )
    }

    private fun shiftWordTimings(
        seg: CaptionSegment,
        txt: String,
        deltaSec: Float,
        segStart: Float,
        segEnd: Float
    ): List<CaptionWordTiming> {
        if (seg.wordTimings.isEmpty()) return emptyList()
        val wordsCount = txt.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        if (seg.wordTimings.size != wordsCount) return emptyList()
        return seg.wordTimings.map { wt ->
            val ws = (wt.startSec + deltaSec).coerceIn(segStart, segEnd)
            val we = (wt.endSec + deltaSec).coerceIn(ws, segEnd)
            wt.copy(startSec = ws, endSec = we)
        }
    }

    fun clampSegments(segments: List<CaptionSegment>, maxDurationSec: Float): List<CaptionSegment> {
        val safeMax = maxDurationSec.coerceAtLeast(0.5f)
        return segments
            .mapNotNull { seg ->
                val txt = seg.text.trim()
                if (txt.isEmpty()) return@mapNotNull null
                if (seg.endSec <= 0.05f || seg.startSec >= safeMax - 0.05f) return@mapNotNull null
                val s = seg.startSec.coerceIn(0f, (safeMax - 0.2f).coerceAtLeast(0f))
                val e = seg.endSec.coerceIn(s + 0.2f, safeMax)
                seg.copy(
                    startSec = s,
                    endSec = e,
                    text = txt,
                    wordTimings = shiftWordTimings(seg, txt, 0f, s, e)
                )
            }
            .sortedBy { it.startSec }
    }

    /**
     * Shifts clip-relative caption timestamps when the clip's trim start moves from [oldStartSec]
     * to [newStartSec], keeping existing captions locked to the exact spoken words in the video.
     */
    fun shiftSegmentsForStartChange(
        segments: List<CaptionSegment>,
        oldStartSec: Float,
        newStartSec: Float,
        newClipDurationSec: Float
    ): List<CaptionSegment> {
        val delta = oldStartSec - newStartSec
        val safeDur = newClipDurationSec.coerceAtLeast(0.5f)
        return segments
            .mapNotNull { seg ->
                val shiftedStart = seg.startSec + delta
                val shiftedEnd = seg.endSec + delta
                if (shiftedEnd <= 0.05f || shiftedStart >= safeDur - 0.05f) {
                    return@mapNotNull null
                }
                val s = shiftedStart.coerceIn(0f, (safeDur - 0.2f).coerceAtLeast(0f))
                val e = shiftedEnd.coerceIn(s + 0.2f, safeDur)
                seg.copy(
                    startSec = s,
                    endSec = e,
                    wordTimings = shiftWordTimings(seg, seg.text, delta, s, e)
                )
            }
            .sortedBy { it.startSec }
    }

    /**
     * Nudges all captions uniformly by [deltaSec] while clamping cleanly to [0f..clipDurationSec]
     * without collapsing durations or overlapping neighboring segments.
     */
    fun nudgeSegments(
        segments: List<CaptionSegment>,
        deltaSec: Float,
        clipDurationSec: Float
    ): List<CaptionSegment> {
        if (segments.isEmpty()) return emptyList()
        val safeEnd = clipDurationSec.coerceAtLeast(0.5f)
        val sorted = segments.sortedBy { it.startSec }
        val shifted = mutableListOf<CaptionSegment>()
        for (seg in sorted) {
            val origDur = (seg.endSec - seg.startSec).coerceAtLeast(0.20f)
            val prevEnd = shifted.lastOrNull()?.endSec ?: 0f
            val minStart = prevEnd.coerceAtMost((safeEnd - 0.20f).coerceAtLeast(0f))
            val rawStart = seg.startSec + deltaSec
            val ns = rawStart.coerceIn(minStart, (safeEnd - 0.20f).coerceAtLeast(minStart))
            val ne = (ns + origDur).coerceIn((ns + 0.20f).coerceAtMost(safeEnd), safeEnd)
            val actualDelta = ns - seg.startSec
            shifted.add(
                seg.copy(
                    startSec = ns,
                    endSec = ne,
                    wordTimings = shiftWordTimings(seg, seg.text, actualDelta, ns, ne)
                )
            )
        }
        return shifted
    }
}
