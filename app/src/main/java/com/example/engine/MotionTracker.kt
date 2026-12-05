package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.example.model.TrackKeyframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

data class CropBox(
    val cropWidth: Int,
    val cropHeight: Int,
    val maxX: Int,
    val maxY: Int
)

object MotionTracker {

    fun computeCropBox(srcW: Int, srcH: Int, zoom: Float): CropBox {
        val safeW = srcW.coerceAtLeast(16)
        val safeH = srcH.coerceAtLeast(16)
        val z = zoom.coerceIn(1.0f, 3.0f)
        val targetRatio = 9.0f / 16.0f
        val baseW: Float
        val baseH: Float
        if (safeW.toFloat() / safeH.toFloat() >= targetRatio) {
            baseH = safeH.toFloat()
            baseW = baseH * targetRatio
        } else {
            baseW = safeW.toFloat()
            baseH = baseW / targetRatio
        }

        val maxEvenW = (safeW and 1.inv()).coerceAtLeast(2)
        val maxEvenH = (safeH and 1.inv()).coerceAtLeast(2)

        val cropW = ((baseW / z).roundToInt() and 1.inv()).coerceIn(16, maxEvenW)
        val cropH = ((baseH / z).roundToInt() and 1.inv()).coerceIn(16, maxEvenH)

        return CropBox(
            cropWidth = cropW,
            cropHeight = cropH,
            maxX = (safeW - cropW).coerceAtLeast(0),
            maxY = (safeH - cropH).coerceAtLeast(0)
        )
    }

    fun cropXYFromFocus(
        srcW: Int,
        srcH: Int,
        cropW: Int,
        cropH: Int,
        focusX: Float,
        focusY: Float
    ): Pair<Int, Int> {
        val maxX = (srcW - cropW).coerceAtLeast(0)
        val maxY = (srcH - cropH).coerceAtLeast(0)
        val x = (focusX.coerceIn(0f, 1f) * srcW - cropW / 2f).roundToInt().coerceIn(0, maxX)
        val y = (focusY.coerceIn(0f, 1f) * srcH - cropH / 2f).roundToInt().coerceIn(0, maxY)
        return x to y
    }

    fun smoothTrackPoints(points: List<TrackKeyframe>): List<TrackKeyframe> {
        if (points.size <= 2) return points
        val n = points.size
        val fwdX = FloatArray(n)
        val fwdY = FloatArray(n)
        val alpha = 0.28f

        fwdX[0] = points[0].focusX
        fwdY[0] = points[0].focusY
        for (i in 1 until n) {
            fwdX[i] = alpha * points[i].focusX + (1f - alpha) * fwdX[i - 1]
            fwdY[i] = alpha * points[i].focusY + (1f - alpha) * fwdY[i - 1]
        }

        val bwdX = FloatArray(n)
        val bwdY = FloatArray(n)
        bwdX[n - 1] = fwdX[n - 1]
        bwdY[n - 1] = fwdY[n - 1]
        for (i in n - 2 downTo 0) {
            bwdX[i] = alpha * fwdX[i] + (1f - alpha) * bwdX[i + 1]
            bwdY[i] = alpha * fwdY[i] + (1f - alpha) * bwdY[i + 1]
        }

        val out = ArrayList<TrackKeyframe>(n)
        var curX = bwdX[0]
        var curY = bwdY[0]
        for (i in 0 until n) {
            val p = points[i]
            val dt = if (i > 0) (p.timeSec - points[i - 1].timeSec).coerceAtLeast(0.05f) else 0.25f
            val maxStep = 0.35f * dt
            val dx = (bwdX[i] - curX).coerceIn(-maxStep, maxStep)
            val dy = (bwdY[i] - curY).coerceIn(-maxStep, maxStep)
            curX = (curX + dx).coerceIn(0.08f, 0.92f)
            curY = (curY + dy).coerceIn(0.12f, 0.88f)
            out.add(
                TrackKeyframe(
                    timeSec = p.timeSec,
                    focusX = curX,
                    focusY = curY,
                    motion = p.motion
                )
            )
        }
        return out
    }

    fun interpolateTrackAt(track: List<TrackKeyframe>, timeRelSec: Float): Pair<Float, Float> {
        if (track.isEmpty()) return 0.5f to 0.45f
        if (timeRelSec <= track.first().timeSec) return track.first().focusX to track.first().focusY
        if (timeRelSec >= track.last().timeSec) return track.last().focusX to track.last().focusY

        var lo = 0
        var hi = track.size - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (track[mid].timeSec <= timeRelSec) lo = mid else hi = mid
        }
        val p0 = track[lo]
        val p1 = track[hi]
        val dt = (p1.timeSec - p0.timeSec).coerceAtLeast(1e-5f)
        val u = ((timeRelSec - p0.timeSec) / dt).coerceIn(0f, 1f)
        return (p0.focusX + (p1.focusX - p0.focusX) * u) to (p0.focusY + (p1.focusY - p0.focusY) * u)
    }

    suspend fun computeMotionTrack(
        context: Context,
        uri: Uri,
        startSec: Float,
        endSec: Float,
        liteMode: Boolean = false,
        onProgress: ((Int) -> Unit)? = null
    ): List<TrackKeyframe> = withContext(Dispatchers.Default) {
        val dur = (endSec - startSec).coerceAtLeast(0.5f)
        val w = if (liteMode) 64 else 80
        val h = if (liteMode) 36 else 45
        val frameSize = w * h
        // Keep sampling responsive on mobile devices (fewer seeks in liteMode for weak phones)
        val sampleCount = if (liteMode) {
            ceil(dur * 0.7f).toInt().coerceIn(5, 12)
        } else {
            ceil(dur * 1.5f).toInt().coerceIn(6, 20)
        }
        val stepSec = dur / sampleCount
        val useClosestSync = liteMode || dur > 15f

        val retriever = MediaMetadataRetriever()
        val points = ArrayList<TrackKeyframe>(sampleCount)
        var prevLuma: IntArray? = null
        var lastFx = 0.5f
        var lastFy = 0.45f

        try {
            com.example.media.MediaProbe.setRetrieverDataSource(retriever, context, uri)
            for (idx in 0..sampleCount) {
                coroutineContext.ensureActive()
                val tRel = (idx * stepSec).coerceAtMost(dur)
                val seekUs = ((startSec + tRel) * 1_000_000f).toLong().coerceAtLeast(0L)
                val luma = extractLumaGrid(retriever, seekUs, w, h, closestSync = useClosestSync)
                if (luma == null) {
                    points.add(TrackKeyframe(tRel, lastFx, lastFy, 0f))
                    continue
                }

                if (prevLuma == null) {
                    var salX = 0f
                    var salY = 0f
                    var salW = 0f
                    for (y in 2 until h - 2) {
                        val rowOff = y * w
                        val yBias = if (y < (h * 0.65f).toInt()) 1.15f else 0.75f
                        for (x in 1 until w - 1) {
                            val g = abs(luma[rowOff + x + 1] - luma[rowOff + x - 1])
                            if (g > 18) {
                                val wt = g * yBias
                                salX += x * wt
                                salY += y * wt
                                salW += wt
                            }
                        }
                    }
                    if (salW > 0f) {
                        lastFx = ((salX / salW) / (w - 1)).coerceIn(0.15f, 0.85f)
                        lastFy = ((salY / salW) / (h - 1)).coerceIn(0.20f, 0.75f)
                    }
                    points.add(TrackKeyframe(tRel, lastFx, lastFy, 0f))
                    prevLuma = luma
                } else {
                    var motX = 0f
                    var motY = 0f
                    var motW = 0f
                    var diffSum = 0L
                    for (y in 1 until h - 1) {
                        val rowOff = y * w
                        val yBias = if (y < (h * 0.68f).toInt()) 1.2f else 0.8f
                        for (x in 1 until w - 1) {
                            val i = rowOff + x
                            val d = abs(luma[i] - prevLuma[i])
                            diffSum += d
                            if (d > 14) {
                                val wt = (d - 10) * yBias
                                motX += x * wt
                                motY += y * wt
                                motW += wt
                            }
                        }
                    }
                    val motionNorm = ((diffSum.toFloat() / frameSize) / 35f).coerceIn(0f, 1f)
                    if (motW > 180f) {
                        val targetFx = (motX / motW) / (w - 1)
                        val targetFy = (motY / motW) / (h - 1)
                        val blend = if (motionNorm > 0.15f) 0.72f else 0.35f
                        lastFx = blend * targetFx + (1f - blend) * lastFx
                        lastFy = blend * targetFy + (1f - blend) * lastFy
                    } else {
                        var salX = 0f
                        var salW = 0f
                        for (y in 4 until h - 4 step 2) {
                            val rowOff = y * w
                            for (x in 2 until w - 2 step 2) {
                                val g = abs(luma[rowOff + x + 1] - luma[rowOff + x - 1])
                                if (g > 24) {
                                    salX += x * g
                                    salW += g
                                }
                            }
                        }
                        if (salW > 0f) {
                            val sFx = (salX / salW) / (w - 1)
                            lastFx = 0.12f * sFx + 0.88f * lastFx
                        }
                    }
                    points.add(TrackKeyframe(tRel, lastFx, lastFy, motionNorm))
                    prevLuma = luma
                }
                onProgress?.invoke(((idx + 1) * 100) / (sampleCount + 1))
            }
        } catch (_: Exception) {
            // Stream or codec does not support random frame seeking via MediaMetadataRetriever
        } finally {
            runCatching { retriever.release() }
        }

        if (points.isEmpty()) {
            listOf(TrackKeyframe(0f, 0.5f, 0.45f, 0f))
        } else {
            smoothTrackPoints(points)
        }
    }

    internal fun extractLumaGrid(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        w: Int,
        h: Int,
        closestSync: Boolean = false
    ): IntArray? {
        val option = if (closestSync) {
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        } else {
            MediaMetadataRetriever.OPTION_CLOSEST
        }
        val rawBitmap: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(timeUs, option, w * 2, h * 2)
        } else {
            retriever.getFrameAtTime(timeUs, option)
        }
        rawBitmap ?: return null
        val scaled = if (rawBitmap.width != w || rawBitmap.height != h) {
            Bitmap.createScaledBitmap(rawBitmap, w, h, true).also {
                if (it !== rawBitmap) rawBitmap.recycle()
            }
        } else {
            rawBitmap
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        scaled.recycle()

        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = (r * 77 + g * 150 + b * 29) shr 8
        }
        return luma
    }
}
