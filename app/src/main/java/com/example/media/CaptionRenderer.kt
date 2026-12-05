package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import com.example.model.CaptionFontOption
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.CaptionStyleHelper
import kotlin.math.max
import kotlin.math.roundToInt

data class ActiveCaptionState(
    val segmentIndex: Int,
    val segment: CaptionSegment,
    val words: List<String>,
    val activeWordIndex: Int
)

object CaptionRenderer {

    fun loadTypeface(context: Context, fontId: String, bold: Boolean): Typeface {
        val option = CaptionFontOption.fromId(fontId)
        val base = runCatching { ResourcesCompat.getFont(context, option.fontRes) }.getOrNull()
            ?: Typeface.DEFAULT
        return if (bold) Typeface.create(base, Typeface.BOLD) else base
    }

    fun resolveActiveState(
        segments: List<CaptionSegment>,
        timeRelSec: Float,
        style: CaptionStyle
    ): ActiveCaptionState? {
        if (!style.enabled || segments.isEmpty()) return null
        val idx = segments.indexOfFirst { seg ->
            timeRelSec >= seg.startSec && timeRelSec <= seg.endSec
        }
        if (idx < 0) return null
        val seg = segments[idx]
        val rawText = if (style.uppercase) seg.text.uppercase() else seg.text
        val words = rawText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null

        val activeWordIdx = if (style.karaokeHighlight && words.size > 1) {
            val frac = ((timeRelSec - seg.startSec) / seg.durationSec).coerceIn(0f, 0.9999f)
            (frac * words.size).toInt().coerceIn(0, words.lastIndex)
        } else if (style.karaokeHighlight) {
            0
        } else {
            -1
        }
        return ActiveCaptionState(
            segmentIndex = idx,
            segment = seg,
            words = words,
            activeWordIndex = activeWordIdx
        )
    }

    fun drawCaptionOnCanvas(
        canvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        state: ActiveCaptionState,
        rawStyle: CaptionStyle,
        typeface: Typeface
    ) {
        val style = CaptionStyleHelper.clampStyle(rawStyle)
        val scale = (widthPx / 720f).coerceAtLeast(0.25f)
        val textSizePx = style.fontSizeSp * scale * 1.15f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            textSize = textSizePx
            isFakeBoldText = style.bold
            this.style = Paint.Style.FILL
        }

        val strokePaint = Paint(fillPaint).apply {
            this.style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = style.outlineWidth * scale * 1.6f
            color = style.outlineColorHex.toInt()
        }

        if (style.shadowEnabled) {
            val shadowRadius = 7f * scale
            val shadowDy = 3f * scale
            if (style.outlineWidth > 0f) {
                strokePaint.setShadowLayer(shadowRadius, 0f, shadowDy, 0xCC000000.toInt())
            } else {
                fillPaint.setShadowLayer(shadowRadius, 0f, shadowDy, 0xCC000000.toInt())
            }
        }

        val maxLineWidth = widthPx * 0.86f
        val spaceWidth = fillPaint.measureText(" ")

        data class WordEntry(val text: String, val wordIndex: Int, val width: Float)
        val entries = state.words.mapIndexed { i, w ->
            WordEntry(w, i, fillPaint.measureText(w))
        }

        val lines = mutableListOf<List<WordEntry>>()
        var currentLine = mutableListOf<WordEntry>()
        var currentW = 0f
        for (entry in entries) {
            val needed = if (currentLine.isEmpty()) entry.width else currentW + spaceWidth + entry.width
            if (currentLine.isNotEmpty() && needed > maxLineWidth) {
                lines.add(currentLine)
                currentLine = mutableListOf(entry)
                currentW = entry.width
            } else {
                currentLine.add(entry)
                currentW = needed
            }
        }
        if (currentLine.isNotEmpty()) {
            lines.add(currentLine)
        }
        if (lines.isEmpty()) return

        val fm = fillPaint.fontMetrics
        val singleLineH = fm.descent - fm.ascent
        val lineGap = textSizePx * 0.16f
        val totalTextH = lines.size * singleLineH + (lines.size - 1) * lineGap

        val lineWidths = lines.map { line ->
            line.sumOf { it.width.toDouble() }.toFloat() + (line.size - 1).coerceAtLeast(0) * spaceWidth
        }
        val maxActualLineW = lineWidths.maxOrNull() ?: 0f

        val centerY = (heightPx * style.positionY).coerceIn(
            totalTextH / 2f + 18f * scale,
            heightPx - totalTextH / 2f - 18f * scale
        )
        val topY = centerY - totalTextH / 2f

        if (style.bgAlpha > 0.01f) {
            val padX = 22f * scale
            val padY = 12f * scale
            val boxRect = RectF(
                (widthPx - maxActualLineW) / 2f - padX,
                topY - padY,
                (widthPx + maxActualLineW) / 2f + padX,
                topY + totalTextH + padY
            )
            val baseBg = style.bgColorHex.toInt()
            val alphaInt = (style.bgAlpha * 255f).roundToInt().coerceIn(0, 255)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(
                    alphaInt,
                    Color.red(baseBg),
                    Color.green(baseBg),
                    Color.blue(baseBg)
                )
            }
            val radius = style.bgCornerRadius * scale
            canvas.drawRoundRect(boxRect, radius, radius, bgPaint)
        }

        val normalColor = style.textColorHex.toInt()
        val highlightColor = style.highlightColorHex.toInt()

        lines.forEachIndexed { lineIdx, line ->
            val lineW = lineWidths[lineIdx]
            var cursorX = (widthPx - lineW) / 2f
            val baselineY = topY + lineIdx * (singleLineH + lineGap) - fm.ascent

            line.forEachIndexed { wordPos, entry ->
                if (style.outlineWidth > 0f) {
                    canvas.drawText(entry.text, cursorX, baselineY, strokePaint)
                }
                fillPaint.color = if (entry.wordIndex == state.activeWordIndex) {
                    highlightColor
                } else {
                    normalColor
                }
                canvas.drawText(entry.text, cursorX, baselineY, fillPaint)
                cursorX += entry.width + if (wordPos < line.lastIndex) spaceWidth else 0f
            }
        }
    }
}

@UnstableApi
class CaptionBitmapOverlay(
    context: Context,
    private val segments: List<CaptionSegment>,
    rawStyle: CaptionStyle,
    private val outputWidth: Int,
    private val outputHeight: Int
) : BitmapOverlay() {

    private val style = CaptionStyleHelper.clampStyle(rawStyle)
    private val typeface: Typeface = CaptionRenderer.loadTypeface(context, style.fontId, style.bold)
    private val bitmap: Bitmap = Bitmap.createBitmap(
        max(16, outputWidth),
        max(16, outputHeight),
        Bitmap.Config.ARGB_8888
    )
    private val canvas: Canvas = Canvas(bitmap)
    private var lastRenderKey: Long = Long.MIN_VALUE

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val tRelSec = (presentationTimeUs / 1_000_000f).coerceAtLeast(0f)
        val state = CaptionRenderer.resolveActiveState(segments, tRelSec, style)
        val renderKey = if (state == null) {
            -1L
        } else {
            (state.segmentIndex.toLong() shl 16) or (state.activeWordIndex.toLong() and 0xFFFFL)
        }

        if (renderKey != lastRenderKey) {
            lastRenderKey = renderKey
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            if (state != null) {
                CaptionRenderer.drawCaptionOnCanvas(
                    canvas = canvas,
                    widthPx = bitmap.width,
                    heightPx = bitmap.height,
                    state = state,
                    rawStyle = style,
                    typeface = typeface
                )
            }
        }
        return bitmap
    }

    override fun release() {
        super.release()
        if (!bitmap.isRecycled) {
            bitmap.recycle()
        }
    }
}
