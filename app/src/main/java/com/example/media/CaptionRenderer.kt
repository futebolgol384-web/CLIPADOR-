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
        if (!style.enabled || segments.isEmpty() || timeRelSec < 0f) return null
        val offsetSec = style.syncOffsetMs.coerceIn(-1000, 1000) / 1000f
        val evalSec = timeRelSec - offsetSec
        if (evalSec < 0f) return null

        val exactIdx = segments.indexOfLast { seg ->
            seg.text.isNotBlank() && evalSec >= seg.startSec && evalSec < seg.endSec
        }
        val idx = if (exactIdx >= 0) {
            exactIdx
        } else {
            segments.indexOfLast { seg ->
                seg.text.isNotBlank() && evalSec >= seg.startSec && evalSec <= seg.endSec
            }
        }
        if (idx < 0) return null
        val seg = segments[idx]
        val rawText = if (style.uppercase) seg.text.uppercase() else seg.text
        val words = rawText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null

        val activeWordIdx = if (style.karaokeHighlight && words.size > 1) {
            if (seg.wordTimings.size == words.size) {
                val firstStart = seg.wordTimings.first().startSec
                val lastEnd = seg.wordTimings.last().endSec
                if (evalSec < firstStart - 0.005f) {
                    -1
                } else {
                    val matched = seg.wordTimings.indexOfLast { wt ->
                        evalSec >= wt.startSec - 0.005f
                    }
                    when {
                        matched == words.lastIndex && evalSec > lastEnd + 0.12f -> -1
                        matched >= 0 -> matched.coerceIn(0, words.lastIndex)
                        else -> -1
                    }
                }
            } else {
                val weights = FloatArray(words.size) { i ->
                    (words[i].count { it.isLetterOrDigit() }.coerceIn(2, 16) + 2).toFloat()
                }
                val totalW = weights.sum().coerceAtLeast(1f)
                val targetW = ((evalSec - seg.startSec) / seg.durationSec).coerceIn(0f, 0.9999f) * totalW
                var acc = 0f
                var found = words.lastIndex
                for (i in words.indices) {
                    acc += weights[i]
                    if (targetW < acc) {
                        found = i
                        break
                    }
                }
                found
            }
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

    fun resolvePreviewState(
        segments: List<CaptionSegment>,
        timeRelSec: Float,
        style: CaptionStyle,
        isPlaying: Boolean
    ): ActiveCaptionState? {
        if (!style.enabled || segments.isEmpty()) return null
        resolveActiveState(segments, timeRelSec, style)?.let { return it }
        if (isPlaying) return null

        // When paused for editing/positioning, display the nearest non-empty caption so
        // moving captions vertically or toggling presets never makes the caption vanish at gaps.
        val evalSec = (timeRelSec - style.syncOffsetMs.coerceIn(-1000, 1000) / 1000f).coerceAtLeast(0f)
        val nonEmpty = segments.withIndex().filter { it.value.text.trim().isNotEmpty() }
        if (nonEmpty.isEmpty()) return null
        val nearest = nonEmpty.minByOrNull { (_, seg) ->
            when {
                evalSec < seg.startSec -> seg.startSec - evalSec
                evalSec > seg.endSec -> evalSec - seg.endSec
                else -> 0f
            }
        } ?: nonEmpty.first()
        val seg = nearest.value
        val rawText = if (style.uppercase) seg.text.uppercase() else seg.text
        val words = rawText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return ActiveCaptionState(
            segmentIndex = nearest.index,
            segment = seg,
            words = words,
            activeWordIndex = if (style.karaokeHighlight) 0 else -1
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
        if (widthPx <= 0 || heightPx <= 0) return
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

        // Hardware-safe explicit shadow paint avoids GPU setShadowLayer clip glitches near canvas edges
        val shadowPaint = if (style.shadowEnabled) {
            Paint(fillPaint).apply {
                if (style.outlineWidth > 0f) {
                    this.style = Paint.Style.FILL_AND_STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    this.strokeWidth = strokePaint.strokeWidth
                }
                color = 0xB8000000.toInt()
            }
        } else {
            null
        }
        val shadowDx = 2.2f * scale
        val shadowDy = 3.2f * scale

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
        val singleLineH = (fm.descent - fm.ascent).coerceAtLeast(1f)
        val lineGap = textSizePx * 0.16f
        val totalTextH = lines.size * singleLineH + (lines.size - 1) * lineGap

        val lineWidths = lines.map { line ->
            line.sumOf { it.width.toDouble() }.toFloat() + (line.size - 1).coerceAtLeast(0) * spaceWidth
        }
        val maxActualLineW = lineWidths.maxOrNull() ?: 0f

        val marginY = 12f * scale
        val minCenterY = (totalTextH / 2f + marginY).coerceAtMost(heightPx * 0.5f)
        val maxCenterY = max(minCenterY, heightPx - totalTextH / 2f - marginY)
        val centerY = (heightPx * style.positionY).coerceIn(minCenterY, maxCenterY)
        val topY = centerY - totalTextH / 2f

        if (style.bgAlpha > 0.01f) {
            val padX = 22f * scale
            val padY = 12f * scale
            val boxRect = RectF(
                ((widthPx - maxActualLineW) / 2f - padX).coerceAtLeast(4f * scale),
                (topY - padY).coerceAtLeast(4f * scale),
                ((widthPx + maxActualLineW) / 2f + padX).coerceAtMost(widthPx - 4f * scale),
                (topY + totalTextH + padY).coerceAtMost(heightPx - 4f * scale)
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
                if (shadowPaint != null) {
                    canvas.drawText(entry.text, cursorX + shadowDx, baselineY + shadowDy, shadowPaint)
                }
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
    outputWidth: Int,
    outputHeight: Int
) : BitmapOverlay() {

    private val style = CaptionStyleHelper.clampStyle(rawStyle)
    private val typeface: Typeface = CaptionRenderer.loadTypeface(context, style.fontId, style.bold)
    private val w = max(16, outputWidth)
    private val h = max(16, outputHeight)
    private val bitmaps: Array<Bitmap> = arrayOf(
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888),
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    )
    private val canvases: Array<Canvas> = arrayOf(
        Canvas(bitmaps[0]),
        Canvas(bitmaps[1])
    )
    private var activeIndex: Int = 0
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
            activeIndex = 1 - activeIndex
            val targetCanvas = canvases[activeIndex]
            targetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            if (state != null) {
                CaptionRenderer.drawCaptionOnCanvas(
                    canvas = targetCanvas,
                    widthPx = w,
                    heightPx = h,
                    state = state,
                    rawStyle = style,
                    typeface = typeface
                )
            }
        }
        return bitmaps[activeIndex]
    }

    override fun release() {
        super.release()
        bitmaps.forEach { bmp ->
            if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }
}
