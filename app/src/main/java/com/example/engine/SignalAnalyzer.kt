package com.example.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.example.data.ClipEntity
import com.example.model.AnalysisFocusMode
import com.example.model.AnalysisResultData
import com.example.model.ClipIndicators
import com.example.model.SceneEvent
import com.example.model.SilenceInterval
import com.example.model.StudioSettings
import com.example.model.TimelinePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class CandidateClip(
    val startSec: Float,
    val endSec: Float,
    val score: Int,
    val indicators: ClipIndicators,
    val reason: String
)

data class FullAnalysisOutput(
    val analysisData: AnalysisResultData,
    val autoClips: List<ClipEntity>
)

object SignalAnalyzer {

    suspend fun analyzeVideo(
        context: Context,
        videoId: String,
        uri: Uri,
        durationSec: Float,
        hasAudio: Boolean,
        settings: StudioSettings,
        silenceDb: Int,
        targetDurationSec: Int,
        maxClips: Int,
        exactDuration: Boolean = settings.exactClipDuration,
        focusMode: AnalysisFocusMode = settings.analysisFocus,
        onProgress: (Int, String) -> Unit
    ): FullAnalysisOutput = withContext(Dispatchers.IO) {
        val dur = durationSec.coerceAtLeast(1.0f)
        val numBins = ceil(dur).toInt().coerceAtLeast(1)

        val rmsSec = FloatArray(numBins) { -60f }
        val peakSec = FloatArray(numBins) { -60f }
        val silenceIntervals = mutableListOf<SilenceInterval>()
        var measuredAudioBins = 0

        if (hasAudio) {
            onProgress(6, "Analisando volume RMS, picos e silêncios do áudio...")
            measuredAudioBins = analyzeAudioTrack(
                context = context,
                uri = uri,
                durationSec = dur,
                numBins = numBins,
                silenceDb = silenceDb,
                minSilenceSec = settings.minSilenceSec,
                liteMode = settings.liteMode,
                rmsOut = rmsSec,
                peakOut = peakSec,
                silenceOut = silenceIntervals,
                onProgress = { p -> onProgress(6 + (p * 0.42f).toInt(), "Decodificando sinal de áudio... $p%") }
            )
        }

        coroutineContext.ensureActive()
        onProgress(50, "Detectando mudanças de cena e movimentação visual...")

        val motionSec = FloatArray(numBins)
        val sceneBins = FloatArray(numBins)
        val sceneEvents = mutableListOf<SceneEvent>()

        analyzeVisualSignal(
            context = context,
            uri = uri,
            durationSec = dur,
            numBins = numBins,
            liteMode = settings.liteMode,
            motionOut = motionSec,
            sceneBinsOut = sceneBins,
            sceneEventsOut = sceneEvents,
            onProgress = { p -> onProgress(50 + (p * 0.38f).toInt(), "Analisando cenas e movimento... $p%") }
        )

        coroutineContext.ensureActive()
        onProgress(90, "Calculando pontuação dos melhores momentos...")

        val sortedRms = rmsSec.sorted()
        val rmsLow = sortedRms[(sortedRms.size * 0.15f).toInt().coerceIn(0, sortedRms.lastIndex)]
        val rmsHigh = sortedRms[(sortedRms.size * 0.92f).toInt().coerceIn(0, sortedRms.lastIndex)]
        val peakMaxDb = peakSec.maxOrNull() ?: -60f
        val effectiveHasAudio = hasAudio && measuredAudioBins > 0 && peakMaxDb > -56f && rmsHigh > -58f
        if (!effectiveHasAudio) {
            silenceIntervals.clear()
        }
        val rmsSpan = max(4.5f, rmsHigh - rmsLow)

        val silenceSec = FloatArray(numBins)
        for (s in silenceIntervals) {
            val b0 = floor(s.startSec).toInt().coerceIn(0, numBins - 1)
            val b1 = floor(s.endSec).toInt().coerceIn(0, numBins - 1)
            for (b in b0..b1) {
                val overlap = (min(b + 1f, s.endSec) - max(b.toFloat(), s.startSec)).coerceAtLeast(0f)
                silenceSec[b] = min(1f, silenceSec[b] + overlap)
            }
        }

        val sortedMot = motionSec.sorted()
        val motHigh = max(0.10f, sortedMot[(sortedMot.size * 0.90f).toInt().coerceIn(0, sortedMot.lastIndex)])

        val timeline = ArrayList<TimelinePoint>(numBins)
        for (b in 0 until numBins) {
            val rmsN = if (effectiveHasAudio) ((rmsSec[b] - rmsLow) / rmsSpan).coerceIn(0f, 1f) else 0f
            val peakN = if (effectiveHasAudio) ((peakSec[b] - rmsLow) / rmsSpan).coerceIn(0f, 1f) else 0f
            val motN = (motionSec[b] / motHigh).coerceIn(0f, 1f)
            val scN = (sceneBins[b] / 2f).coerceIn(0f, 1f)
            val silN = silenceSec[b].coerceIn(0f, 1f)
            val act = if (effectiveHasAudio) {
                0.40f * rmsN + 0.25f * peakN + 0.20f * motN + 0.15f * (1f - silN)
            } else {
                0.70f * motN + 0.30f * scN
            }
            timeline.add(
                TimelinePoint(
                    second = b,
                    rmsDb = (rmsSec[b] * 10f).roundToInt() / 10f,
                    peakDb = (peakSec[b] * 10f).roundToInt() / 10f,
                    silenceFraction = silN,
                    sceneChanges = sceneBins[b].toInt(),
                    motion = motN,
                    activity = act.coerceIn(0f, 1f)
                )
            )
        }

        val candidates = scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rmsSec,
            peakSec = peakSec,
            silenceSec = silenceSec,
            sceneBins = sceneBins,
            motionSec = motionSec,
            silenceIntervals = silenceIntervals,
            sceneEvents = sceneEvents,
            rmsLow = rmsLow,
            rmsSpan = rmsSpan,
            motHigh = motHigh,
            hasAudio = effectiveHasAudio,
            targetDur = targetDurationSec,
            maxClips = maxClips,
            exactDuration = exactDuration,
            focusMode = focusMode
        )

        val analysisData = AnalysisResultData(
            timeline = timeline,
            silenceIntervals = silenceIntervals,
            sceneEvents = sceneEvents,
            totalSilenceSec = (silenceSec.sum() * 10f).roundToInt() / 10f,
            sceneChangesCount = sceneEvents.size,
            avgRmsDb = ((rmsSec.average().toFloat()) * 10f).roundToInt() / 10f,
            peakMaxDb = (peakMaxDb * 10f).roundToInt() / 10f
        )

        val autoClips = candidates.mapIndexed { idx, cand ->
            ClipEntity(
                id = "auto_${videoId}_${idx + 1}_${UUID.randomUUID().toString().take(5)}",
                videoId = videoId,
                title = "Momento #${idx + 1} (${cand.score}/100)",
                origin = "auto",
                startSec = cand.startSec,
                endSec = cand.endSec,
                score = cand.score,
                audioEnergy = cand.indicators.audioEnergy,
                audioPeaks = cand.indicators.audioPeaks,
                activeAudioPct = cand.indicators.activeAudioPct,
                visualMotion = cand.indicators.visualMotion,
                sceneActivity = cand.indicators.sceneActivity,
                maxPeakDb = cand.indicators.maxPeakDb,
                reason = cand.reason,
                selected = false,
                resolution = settings.defaultResolution.id,
                autoFollow = true,
                zoom = 1.0f,
                offsetX = 0f,
                offsetY = 0f
            )
        }

        onProgress(100, "Análise concluída (${autoClips.size} momentos detectados).")
        FullAnalysisOutput(analysisData = analysisData, autoClips = autoClips)
    }

    private suspend fun analyzeAudioTrack(
        context: Context,
        uri: Uri,
        durationSec: Float,
        numBins: Int,
        silenceDb: Int,
        minSilenceSec: Float,
        liteMode: Boolean,
        rmsOut: FloatArray,
        peakOut: FloatArray,
        silenceOut: MutableList<SilenceInterval>,
        onProgress: (Int) -> Unit
    ): Int {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val binSumSq = DoubleArray(numBins)
        val binCounts = LongArray(numBins)
        val binPeak = FloatArray(numBins) { 0f }

        try {
            com.example.media.MediaProbe.setExtractorDataSource(extractor, context, uri)
            var audioIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioIdx = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioIdx < 0 || audioFormat == null) return 0

            extractor.selectTrack(audioIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return 0
            var sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            var channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val frameStride = if (liteMode) 10 else 5
            val invSampleRate = 1f / max(8000, sampleRate)

            fun accumulateOutputBuffer(outBuf: java.nio.ByteBuffer, size: Int, offset: Int, ptsUs: Long) {
                if (size <= 0) return
                outBuf.position(offset)
                outBuf.limit(offset + size)
                val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val ptsSec = (ptsUs / 1_000_000f).coerceAtLeast(0f)
                val totalFrames = shortBuf.remaining() / max(1, channelCount)
                val ch = max(1, channelCount)
                var f = 0
                while (f < totalFrames) {
                    var monoSample = 0f
                    val baseIdx = f * ch
                    for (c in 0 until ch) {
                        monoSample += shortBuf.get(baseIdx + c) / 32768f
                    }
                    monoSample /= ch
                    val tSec = ptsSec + f * invSampleRate
                    val bin = tSec.toInt().coerceIn(0, numBins - 1)
                    val sq = (monoSample * monoSample).toDouble()
                    binSumSq[bin] += sq
                    binCounts[bin]++
                    val absVal = abs(monoSample)
                    if (absVal > binPeak[bin]) binPeak[bin] = absVal
                    f += frameStride
                }
            }

            if (durationSec <= 300f) {
                var sawInputEos = false
                var sawOutputEos = false
                var lastReportedPct = -1

                while (!sawOutputEos) {
                    coroutineContext.ensureActive()

                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(5_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5_000)
                    if (outIdx >= 0) {
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEos = true
                        }
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            accumulateOutputBuffer(outBuf, bufferInfo.size, bufferInfo.offset, bufferInfo.presentationTimeUs)
                            val ptsSec = (bufferInfo.presentationTimeUs / 1_000_000f).coerceAtLeast(0f)
                            val pct = ((ptsSec / durationSec) * 100f).toInt().coerceIn(0, 100)
                            if (pct >= lastReportedPct + 5) {
                                lastReportedPct = pct
                                onProgress(pct)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            } else {
                // For long videos (> 5 min), sample evenly spaced 1.8s windows across full duration
                val maxWindows = if (liteMode) 80 else 120
                val minWindows = if (liteMode) 48 else 65
                val windowCount = ceil((durationSec / 8f).toDouble()).toInt().coerceIn(minWindows, maxWindows)
                val scanSpan = (durationSec - 1.8f).coerceAtLeast(1f)
                val stepSec = scanSpan / windowCount
                for (wIdx in 0 until windowCount) {
                    coroutineContext.ensureActive()
                    val wStartSec = wIdx * stepSec
                    val targetUs = (wStartSec * 1_000_000f).toLong().coerceAtLeast(0L)
                    extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    runCatching { codec.flush() }

                    var windowBuffers = 0
                    var idleIters = 0
                    var loopCount = 0
                    val windowEndSec = (wStartSec + 1.8f).coerceAtMost(durationSec)
                    while (windowBuffers < 95 && idleIters < 40 && loopCount < 320) {
                        coroutineContext.ensureActive()
                        loopCount++
                        val inIdx = codec.dequeueInputBuffer(3_000)
                        if (inIdx >= 0) {
                            idleIters = 0
                            val inBuf = codec.getInputBuffer(inIdx)
                            val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                            if (sampleSize < 0) {
                                break
                            }
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                        val outIdx = codec.dequeueOutputBuffer(bufferInfo, 3_000)
                        if (outIdx >= 0) {
                            idleIters = 0
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                accumulateOutputBuffer(outBuf, bufferInfo.size, bufferInfo.offset, bufferInfo.presentationTimeUs)
                                windowBuffers++
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (bufferInfo.presentationTimeUs / 1_000_000f >= windowEndSec) {
                                break
                            }
                        } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val newFmt = codec.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        } else if (inIdx < 0) {
                            idleIters++
                        }
                    }
                    if (wIdx % 3 == 0 || wIdx == windowCount - 1) {
                        onProgress(((wIdx + 1) * 100) / windowCount)
                    }
                }
            }
        } catch (_: Exception) {
            // Audio decode failed on unsupported stream; continue with visual-only analysis
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }

        // Convert sampled bin averages to dB and linearly interpolate any unsampled gap bins
        val measuredIndices = mutableListOf<Int>()
        for (b in 0 until numBins) {
            if (binCounts[b] > 0) {
                val rms = sqrt(binSumSq[b] / binCounts[b]).toFloat().coerceAtLeast(1e-5f)
                rmsOut[b] = (20f * log10(rms)).coerceIn(-90f, 0f)
                val pk = binPeak[b].coerceAtLeast(1e-5f)
                peakOut[b] = (20f * log10(pk)).coerceIn(-90f, 0f)
                measuredIndices.add(b)
            }
        }
        if (measuredIndices.isEmpty()) {
            for (b in 0 until numBins) {
                rmsOut[b] = -60f
                peakOut[b] = -60f
            }
        } else {
            val firstIdx = measuredIndices.first()
            for (b in 0 until firstIdx) {
                rmsOut[b] = rmsOut[firstIdx]
                peakOut[b] = peakOut[firstIdx]
            }
            for (m in 0 until measuredIndices.lastIndex) {
                val a = measuredIndices[m]
                val c = measuredIndices[m + 1]
                val span = (c - a).coerceAtLeast(1)
                for (b in (a + 1) until c) {
                    val u = (b - a).toFloat() / span
                    rmsOut[b] = rmsOut[a] + (rmsOut[c] - rmsOut[a]) * u
                    peakOut[b] = peakOut[a] + (peakOut[c] - peakOut[a]) * u
                }
            }
            val lastIdx = measuredIndices.last()
            for (b in (lastIdx + 1) until numBins) {
                rmsOut[b] = rmsOut[lastIdx]
                peakOut[b] = peakOut[lastIdx]
            }
        }

        val effectiveSilenceDb = computeAdaptiveSilenceDb(rmsOut, silenceDb)
        var silStart: Float? = null
        for (b in 0 until numBins) {
            if (rmsOut[b] < effectiveSilenceDb) {
                if (silStart == null) silStart = b.toFloat()
            } else {
                if (silStart != null) {
                    val len = b.toFloat() - silStart
                    if (len >= minSilenceSec) {
                        silenceOut.add(SilenceInterval(silStart, b.toFloat()))
                    }
                    silStart = null
                }
            }
        }
        if (silStart != null && (numBins.toFloat() - silStart) >= minSilenceSec) {
            silenceOut.add(SilenceInterval(silStart, durationSec))
        }
        return measuredIndices.size
    }

    /**
     * Self-calibrates the silence threshold against each video's true RMS distribution so quieter
     * microphones or OBS streams aren't falsely treated as dead silence when the user keeps a
     * standard threshold (e.g. -30 dB).
     */
    fun computeAdaptiveSilenceDb(rmsSec: FloatArray, userSilenceDb: Int): Float {
        if (rmsSec.isEmpty()) return userSilenceDb.toFloat()
        val sorted = rmsSec.sorted()
        val p15 = sorted[(sorted.size * 0.15f).toInt().coerceIn(0, sorted.lastIndex)]
        val p90 = sorted[(sorted.size * 0.90f).toInt().coerceIn(0, sorted.lastIndex)]
        val userDb = userSilenceDb.toFloat()
        // If most of the video clearly exceeds the user threshold, honor it directly.
        if (p90 >= userDb + 4.5f) {
            val activeCount = rmsSec.count { it >= userDb }
            if (activeCount >= (rmsSec.size * 0.18f).toInt()) {
                return userDb
            }
        }
        // Quieter recording: anchor threshold cleanly between noise floor (p15) and speech band (p90).
        val dynamicRange = p90 - p15
        if (dynamicRange < 2.5f) {
            // Very flat track; classify as silence only if genuinely near digital floor.
            return min(userDb, p90 - 4f).coerceIn(-58f, -12f)
        }
        val floorBased = p15 + dynamicRange * 0.28f
        val speechCeiling = p90 - 8f
        return min(userDb, max(floorBased, speechCeiling)).coerceIn(-58f, -12f)
    }

    private suspend fun analyzeVisualSignal(
        context: Context,
        uri: Uri,
        durationSec: Float,
        numBins: Int,
        liteMode: Boolean,
        motionOut: FloatArray,
        sceneBinsOut: FloatArray,
        sceneEventsOut: MutableList<SceneEvent>,
        onProgress: (Int) -> Unit
    ) {
        val w = if (liteMode) 48 else 64
        val h = if (liteMode) 27 else 36
        val frameSize = w * h
        val sampleCount = if (liteMode) {
            ceil(durationSec * 0.6f).toInt().coerceIn(10, 28)
        } else {
            ceil(durationSec).toInt().coerceIn(16, 64)
        }
        val stepSec = durationSec / sampleCount

        val motionAccum = FloatArray(numBins)
        val motionCounts = IntArray(numBins)

        val retriever = MediaMetadataRetriever()
        var prevLuma: IntArray? = null
        try {
            com.example.media.MediaProbe.setRetrieverDataSource(retriever, context, uri)
            for (idx in 0 until sampleCount) {
                coroutineContext.ensureActive()
                val tSec = (idx * stepSec).coerceAtMost(durationSec - 0.05f).coerceAtLeast(0f)
                val luma = MotionTracker.extractLumaGrid(
                    retriever = retriever,
                    timeUs = (tSec * 1_000_000f).toLong(),
                    w = w,
                    h = h,
                    closestSync = true
                )
                if (luma != null) {
                    if (prevLuma != null) {
                        var diffAcc = 0L
                        var highDiffPixels = 0
                        for (i in 0 until frameSize) {
                            val d = abs(luma[i] - prevLuma[i])
                            diffAcc += d
                            if (d > 42) highDiffPixels++
                        }
                        val mot = ((diffAcc.toFloat() / frameSize) / 30f).coerceIn(0f, 1f)
                        val bin = tSec.toInt().coerceIn(0, numBins - 1)
                        motionAccum[bin] += mot
                        motionCounts[bin]++

                        val sceneFraction = highDiffPixels.toFloat() / frameSize
                        if (sceneFraction > 0.34f || mot > 0.62f) {
                            sceneBinsOut[bin] += 1f
                            sceneEventsOut.add(
                                SceneEvent(
                                    timeSec = (tSec * 100f).roundToInt() / 100f,
                                    score = max(sceneFraction, mot).coerceIn(0f, 1f)
                                )
                            )
                        }
                    }
                    prevLuma = luma
                }
                if (idx % 4 == 0 || idx == sampleCount - 1) {
                    onProgress(((idx + 1) * 100) / sampleCount)
                }
            }
        } catch (_: Exception) {
            // Remote adaptive streams do not support MediaMetadataRetriever frame seeking
        } finally {
            runCatching { retriever.release() }
        }

        // Fill sampled bins and interpolate sparse bins when duration > sampleCount/2
        val measuredMotion = mutableListOf<Int>()
        for (b in 0 until numBins) {
            if (motionCounts[b] > 0) {
                motionOut[b] = motionAccum[b] / motionCounts[b]
                measuredMotion.add(b)
            }
        }
        if (measuredMotion.isNotEmpty()) {
            val firstM = measuredMotion.first()
            for (b in 0 until firstM) motionOut[b] = motionOut[firstM]
            for (m in 0 until measuredMotion.lastIndex) {
                val a = measuredMotion[m]
                val c = measuredMotion[m + 1]
                val span = (c - a).coerceAtLeast(1)
                for (b in (a + 1) until c) {
                    val u = (b - a).toFloat() / span
                    motionOut[b] = motionOut[a] + (motionOut[c] - motionOut[a]) * u
                }
            }
            val lastM = measuredMotion.last()
            for (b in (lastM + 1) until numBins) motionOut[b] = motionOut[lastM]
        }
    }

    fun scoreCandidateWindows(
        durationSec: Float,
        rmsSec: FloatArray,
        peakSec: FloatArray,
        silenceSec: FloatArray,
        sceneBins: FloatArray,
        motionSec: FloatArray,
        silenceIntervals: List<SilenceInterval>,
        sceneEvents: List<SceneEvent>,
        rmsLow: Float,
        rmsSpan: Float,
        motHigh: Float,
        hasAudio: Boolean,
        targetDur: Int,
        maxClips: Int,
        exactDuration: Boolean = true,
        focusMode: AnalysisFocusMode = AnalysisFocusMode.BALANCED
    ): List<CandidateClip> {
        val n = rmsSec.size
        if (durationSec <= 3f || n == 0) return emptyList()

        val safeTargetDur = targetDur.coerceIn(5, max(5, floor(durationSec).toInt()))
        val durList = if (durationSec <= targetDur + 1f) {
            listOf(durationSec.roundToInt().coerceAtLeast(3))
        } else if (exactDuration) {
            listOf(safeTargetDur)
        } else {
            listOf(
                (targetDur - 10).coerceIn(8, durationSec.toInt()),
                safeTargetDur,
                (targetDur + 12).coerceIn(12, min(180f, durationSec).toInt())
            ).distinct().sorted()
        }

        // 1-second resolution up to 7 min so candidates hit exact speech/hook onsets
        val step = if (n <= 420) 1 else (safeTargetDur / 10).coerceIn(2, 4)
        val rawCandidates = mutableListOf<CandidateClip>()

        for (wDur in durList) {
            if (wDur > n) continue
            var startI = 0
            while (startI <= max(0, n - wDur)) {
                val endI = min(n, startI + wDur)
                val span = max(1, endI - startI)

                var sumRms = 0f
                var sumPeak = 0f
                var maxPeak = -90f
                var sumSil = 0f
                var sumMot = 0f
                var sceneCnt = 0f

                for (i in startI until endI) {
                    sumRms += rmsSec[i]
                    sumPeak += peakSec[i]
                    if (peakSec[i] > maxPeak) maxPeak = peakSec[i]
                    sumSil += silenceSec[i]
                    sumMot += motionSec[i]
                    sceneCnt += sceneBins[i]
                }

                val avgRms = sumRms / span
                val avgPeak = sumPeak / span
                val silFrac = sumSil / span
                val activeRatio = (1f - silFrac).coerceIn(0f, 1f)
                val avgMot = sumMot / span

                // Hook strength in the opening 3 seconds (crucial for vertical retention)
                val hookLen = min(span, 3)
                var hookRmsSum = 0f
                var hookMotSum = 0f
                var hookSilSum = 0f
                for (i in startI until (startI + hookLen)) {
                    hookRmsSum += rmsSec[i]
                    hookMotSum += motionSec[i]
                    hookSilSum += silenceSec[i]
                }
                val hookRmsN = (((hookRmsSum / hookLen) - rmsLow) / rmsSpan).coerceIn(0f, 1f)
                val hookMotN = ((hookMotSum / hookLen) / motHigh).coerceIn(0f, 1f)
                val hookActive = (1f - hookSilSum / hookLen).coerceIn(0f, 1f)
                val hookN = if (hasAudio) {
                    (0.55f * hookRmsN + 0.30f * hookActive + 0.15f * hookMotN).coerceIn(0f, 1f)
                } else {
                    hookMotN
                }

                // Energy dynamics / variance (rewards expressive peaks/laughter/reactions, penalizes flat drone)
                var rmsVarSum = 0f
                var bestBurst3s = -90f
                for (i in startI until endI) {
                    val d = rmsSec[i] - avgRms
                    rmsVarSum += d * d
                    if (i + 2 < endI) {
                        val b3 = (rmsSec[i] + rmsSec[i + 1] + rmsSec[i + 2]) / 3f
                        if (b3 > bestBurst3s) bestBurst3s = b3
                    }
                }
                val rmsStd = sqrt(rmsVarSum / span)
                val rmsStdScale = max(2.2f, rmsSpan * 0.42f)
                val dynamicsN = (rmsStd / rmsStdScale).coerceIn(0f, 1f)
                val sustainedN = if (activeRatio >= 0.72f) ((activeRatio - 0.5f) * 2f).coerceIn(0f, 1f) else 0f
                val expressiveOrSustained = max(dynamicsN, sustainedN * 0.78f)
                val climaxN = ((bestBurst3s - rmsLow) / rmsSpan).coerceIn(0f, 1f)

                val ctx0 = max(0, startI - 12)
                val ctx1 = min(n, endI + 12)
                var ctxSum = 0f
                for (i in ctx0 until ctx1) ctxSum += rmsSec[i]
                val ctxRms = ctxSum / max(1, ctx1 - ctx0)
                val contrastN = ((avgRms - ctxRms + 3f) / 10f).coerceIn(0f, 1f)

                val rmsN = ((avgRms - rmsLow) / rmsSpan).coerceIn(0f, 1f)
                val peakN = (0.45f * ((avgPeak - rmsLow) / rmsSpan) + 0.30f * climaxN + 0.25f * contrastN).coerceIn(0f, 1f)
                val motN = (avgMot / motHigh).coerceIn(0f, 1f)
                val sceneRate = sceneCnt / max(1f, span / 10f)
                val sceneN = (sceneRate / 3f).coerceIn(0f, 1f)

                var rawScore = if (hasAudio) {
                    when (focusMode) {
                        AnalysisFocusMode.SPEECH -> {
                            0.26f * activeRatio + 0.24f * hookN + 0.20f * rmsN + 0.16f * expressiveOrSustained + 0.10f * peakN + 0.04f * motN
                        }
                        AnalysisFocusMode.ACTION -> {
                            0.32f * motN + 0.20f * sceneN + 0.20f * peakN + 0.16f * hookN + 0.12f * expressiveOrSustained
                        }
                        AnalysisFocusMode.BALANCED -> {
                            0.22f * rmsN + 0.20f * peakN + 0.18f * activeRatio + 0.16f * hookN + 0.12f * expressiveOrSustained + 0.08f * motN + 0.04f * sceneN
                        }
                    }
                } else {
                    0.55f * motN + 0.25f * sceneN + 0.20f * hookN
                }

                // Penalize openings that start in silence or clips with mostly dead air
                if (hasAudio && hookSilSum / hookLen > 0.65f) rawScore *= 0.80f
                if (hasAudio && activeRatio < 0.40f) rawScore *= 0.62f

                var sT = startI.toFloat()
                var eT = min(durationSec, endI.toFloat())
                if (exactDuration) {
                    val requestedLen = min(durationSec, wDur.toFloat())
                    var bestStart = sT
                    var bestOnsetDist = Float.MAX_VALUE
                    // Prefer starting right where silence ends (clean hook onset) within +-2.5s
                    for (sil in silenceIntervals) {
                        val d = abs(sil.endSec - sT)
                        if (d <= 2.5f && d < bestOnsetDist) {
                            bestOnsetDist = d
                            bestStart = sil.endSec
                        }
                    }
                    // If current start bin is silent and no silence-end matched, advance past silence up to 2s
                    if (bestOnsetDist == Float.MAX_VALUE && startI < n - 2 && silenceSec[startI] > 0.6f) {
                        for (shift in 1..2) {
                            if (startI + shift < n && silenceSec[startI + shift] <= 0.4f) {
                                bestStart = (startI + shift).toFloat()
                                break
                            }
                        }
                    }
                    sT = bestStart.coerceIn(0f, max(0f, durationSec - requestedLen))
                    eT = (sT + requestedLen).coerceAtMost(durationSec)
                } else {
                    for (sil in silenceIntervals) {
                        if (abs(sil.endSec - sT) <= 1.8f && (eT - sil.endSec) >= 8f) {
                            sT = sil.endSec
                            break
                        }
                    }
                    for (sil in silenceIntervals) {
                        if (abs(sil.startSec - eT) <= 1.8f && (sil.startSec - sT) >= 8f) {
                            eT = sil.startSec
                            break
                        }
                    }
                    for (ev in sceneEvents) {
                        if (abs(ev.timeSec - sT) <= 1f && (eT - ev.timeSec) >= 8f) {
                            sT = ev.timeSec
                            break
                        }
                    }
                }

                val reasons = mutableListOf<String>()
                if (hasAudio && hookN >= 0.60f) reasons.add("gancho forte nos 3s iniciais")
                if (hasAudio && dynamicsN >= 0.50f) reasons.add("variação expressiva (reação/ritmo)")
                if (hasAudio && rmsN >= 0.55f) reasons.add("energia de áudio elevada (${"%.1f".format(avgRms)} dB)")
                if (hasAudio && (peakN >= 0.62f || maxPeak > -6f)) reasons.add("clímax sonoro de ${"%.1f".format(maxPeak)} dB")
                if (motN >= 0.50f) reasons.add("alta movimentação visual")
                if (sceneCnt >= 2f) reasons.add("${sceneCnt.toInt()} cortes de cena")
                if (hasAudio && reasons.size < 2) reasons.add("${(activeRatio * 100).roundToInt()}% de fala/áudio ativo")
                if (reasons.isEmpty()) reasons.add("atividade combinada acima da média")

                val clampedStart = sT.coerceIn(0f, max(0f, durationSec - 1f))
                val clampedEnd = eT.coerceIn(min(durationSec, clampedStart + 1f), durationSec)

                val prelimScore = (rawScore * 100f).roundToInt().coerceIn(1, 99)
                rawCandidates.add(
                    CandidateClip(
                        startSec = (clampedStart * 100f).roundToInt() / 100f,
                        endSec = (clampedEnd * 100f).roundToInt() / 100f,
                        score = prelimScore,
                        indicators = ClipIndicators(
                            audioEnergy = (rmsN * 100).roundToInt(),
                            audioPeaks = (peakN * 100).roundToInt(),
                            activeAudioPct = if (hasAudio) (activeRatio * 100).roundToInt() else 0,
                            visualMotion = (motN * 100).roundToInt(),
                            sceneActivity = (sceneN * 100).roundToInt(),
                            maxPeakDb = if (hasAudio) (maxPeak * 10f).roundToInt() / 10f else null
                        ),
                        reason = reasons.take(3).joinToString(" + ").replaceFirstChar { it.uppercase() }
                    )
                )

                startI += step
            }
        }

        // Cross-video calibration: blend intrinsic window quality (74%) with relative prominence
        // among valid active windows of this video (26%) so standout clips from quiet or steady
        // streams aren't unfairly penalized while dead-air clips stay low.
        val maxPrelim = rawCandidates.maxOfOrNull { it.score } ?: 0
        val calibratedCandidates = if (maxPrelim in 35..84) {
            val denom = maxPrelim.toFloat().coerceAtLeast(45f)
            rawCandidates.map { cand ->
                val activeOk = !hasAudio || cand.indicators.activeAudioPct >= 45
                if (!activeOk || cand.score < 28) {
                    cand
                } else {
                    val intrinsic = cand.score / 100f
                    val relative = (cand.score / denom).coerceIn(0f, 1f)
                    val blended = (0.74f * intrinsic + 0.26f * relative * 0.90f).coerceIn(0f, 0.99f)
                    cand.copy(score = max(cand.score, (blended * 100f).roundToInt().coerceIn(1, 99)))
                }
            }
        } else {
            rawCandidates
        }

        val sortedCandidates = calibratedCandidates.sortedByDescending { it.score }
        val selected = mutableListOf<CandidateClip>()
        val minCenterGap = max(6f, targetDur * 0.45f)

        for (cand in sortedCandidates) {
            if (selected.size >= maxClips) break
            val cMid = (cand.startSec + cand.endSec) / 2f
            val cLen = max(1f, cand.endSec - cand.startSec)
            var conflict = false
            for (picked in selected) {
                val pMid = (picked.startSec + picked.endSec) / 2f
                val pLen = max(1f, picked.endSec - picked.startSec)
                val ov = max(0f, min(cand.endSec, picked.endSec) - max(cand.startSec, picked.startSec))
                val ovRatio = ov / min(cLen, pLen)
                if (ovRatio > 0.22f || abs(cMid - pMid) < minCenterGap) {
                    conflict = true
                    break
                }
            }
            if (!conflict) selected.add(cand)
        }

        selected.sortBy { it.startSec }
        return selected
    }
}
