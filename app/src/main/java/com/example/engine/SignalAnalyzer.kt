package com.example.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.example.data.ClipEntity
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
        onProgress: (Int, String) -> Unit
    ): FullAnalysisOutput = withContext(Dispatchers.IO) {
        val dur = durationSec.coerceAtLeast(1.0f)
        val numBins = ceil(dur).toInt().coerceAtLeast(1)

        val rmsSec = FloatArray(numBins) { -60f }
        val peakSec = FloatArray(numBins) { -60f }
        val silenceIntervals = mutableListOf<SilenceInterval>()

        if (hasAudio) {
            onProgress(6, "Analisando volume RMS, picos e silêncios do áudio...")
            analyzeAudioTrack(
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

        val silenceSec = FloatArray(numBins)
        for (s in silenceIntervals) {
            val b0 = floor(s.startSec).toInt().coerceIn(0, numBins - 1)
            val b1 = floor(s.endSec).toInt().coerceIn(0, numBins - 1)
            for (b in b0..b1) {
                val overlap = (min(b + 1f, s.endSec) - max(b.toFloat(), s.startSec)).coerceAtLeast(0f)
                silenceSec[b] = min(1f, silenceSec[b] + overlap)
            }
        }

        val sortedRms = rmsSec.sorted()
        val rmsLow = sortedRms[(sortedRms.size * 0.15f).toInt().coerceIn(0, sortedRms.lastIndex)]
        val rmsHigh = sortedRms[(sortedRms.size * 0.95f).toInt().coerceIn(0, sortedRms.lastIndex)]
        val rmsSpan = max(6f, rmsHigh - rmsLow)

        val sortedMot = motionSec.sorted()
        val motHigh = max(0.15f, sortedMot[(sortedMot.size * 0.95f).toInt().coerceIn(0, sortedMot.lastIndex)])

        val timeline = ArrayList<TimelinePoint>(numBins)
        for (b in 0 until numBins) {
            val rmsN = if (hasAudio) ((rmsSec[b] - rmsLow) / rmsSpan).coerceIn(0f, 1f) else 0f
            val peakN = if (hasAudio) ((peakSec[b] - rmsLow) / rmsSpan).coerceIn(0f, 1f) else 0f
            val motN = (motionSec[b] / motHigh).coerceIn(0f, 1f)
            val scN = (sceneBins[b] / 2f).coerceIn(0f, 1f)
            val silN = silenceSec[b].coerceIn(0f, 1f)
            val act = if (hasAudio) {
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
            hasAudio = hasAudio,
            targetDur = targetDurationSec,
            maxClips = maxClips,
            exactDuration = exactDuration
        )

        val analysisData = AnalysisResultData(
            timeline = timeline,
            silenceIntervals = silenceIntervals,
            sceneEvents = sceneEvents,
            totalSilenceSec = (silenceSec.sum() * 10f).roundToInt() / 10f,
            sceneChangesCount = sceneEvents.size,
            avgRmsDb = ((rmsSec.average().toFloat()) * 10f).roundToInt() / 10f,
            peakMaxDb = ((peakSec.maxOrNull() ?: -60f) * 10f).roundToInt() / 10f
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
    ) {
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
            if (audioIdx < 0 || audioFormat == null) return

            extractor.selectTrack(audioIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return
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
            val frameStride = if (liteMode) 8 else 4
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

            if (durationSec <= 180f) {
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
                // For long videos/lives (> 3 min), sample 45 evenly spaced 1.4s windows via seekTo instead of decoding hours of audio
                val windowCount = 45
                val scanSpan = (durationSec - 1.5f).coerceAtLeast(1f)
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
                    val windowEndSec = (wStartSec + 1.4f).coerceAtMost(durationSec)
                    while (windowBuffers < 36 && idleIters < 40 && loopCount < 200) {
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

        // Convert sampled bin averages to dB, interpolating any unsampled gap bins for long videos
        var silStart: Float? = null
        var lastKnownRms = -60f
        var lastKnownPeak = -60f
        var hasAnySample = false
        for (b in 0 until numBins) {
            if (binCounts[b] > 0) {
                val rms = sqrt(binSumSq[b] / binCounts[b]).toFloat().coerceAtLeast(1e-5f)
                lastKnownRms = (20f * log10(rms)).coerceIn(-90f, 0f)
                val pk = binPeak[b].coerceAtLeast(1e-5f)
                lastKnownPeak = (20f * log10(pk)).coerceIn(-90f, 0f)
                hasAnySample = true
                rmsOut[b] = lastKnownRms
                peakOut[b] = lastKnownPeak
            } else {
                rmsOut[b] = if (hasAnySample) lastKnownRms else -60f
                peakOut[b] = if (hasAnySample) lastKnownPeak else -60f
            }

            if (rmsOut[b] < silenceDb) {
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
            ceil(durationSec * 0.5f).toInt().coerceIn(8, 20)
        } else {
            ceil(durationSec).toInt().coerceIn(10, 40)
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
        var lastVal = 0f
        for (b in 0 until numBins) {
            if (motionCounts[b] > 0) {
                lastVal = motionAccum[b] / motionCounts[b]
            }
            motionOut[b] = lastVal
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
        exactDuration: Boolean = true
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

        val step = (safeTargetDur / 6).coerceIn(2, 5)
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

                val ctx0 = max(0, startI - 12)
                val ctx1 = min(n, endI + 12)
                var ctxSum = 0f
                for (i in ctx0 until ctx1) ctxSum += rmsSec[i]
                val ctxRms = ctxSum / max(1, ctx1 - ctx0)
                val contrastN = ((avgRms - ctxRms + 3f) / 10f).coerceIn(0f, 1f)

                val rmsN = ((avgRms - rmsLow) / rmsSpan).coerceIn(0f, 1f)
                val peakN = (0.6f * ((avgPeak - rmsLow) / rmsSpan) + 0.4f * contrastN).coerceIn(0f, 1f)
                val motN = (avgMot / motHigh).coerceIn(0f, 1f)
                val sceneRate = sceneCnt / max(1f, span / 10f)
                val sceneN = (sceneRate / 3f).coerceIn(0f, 1f)

                var rawScore = if (hasAudio) {
                    0.30f * rmsN + 0.25f * peakN + 0.20f * activeRatio + 0.15f * motN + 0.10f * sceneN
                } else {
                    0.65f * motN + 0.35f * sceneN
                }
                if (hasAudio && activeRatio < 0.45f) rawScore *= 0.65f

                val score100 = (rawScore * 100f).roundToInt().coerceIn(1, 99)

                var sT = startI.toFloat()
                var eT = min(durationSec, endI.toFloat())
                if (exactDuration) {
                    val requestedLen = min(durationSec, wDur.toFloat())
                    for (sil in silenceIntervals) {
                        if (abs(sil.endSec - sT) <= 1.5f) {
                            sT = sil.endSec
                            break
                        }
                    }
                    sT = sT.coerceIn(0f, max(0f, durationSec - requestedLen))
                    eT = (sT + requestedLen).coerceAtMost(durationSec)
                } else {
                    for (sil in silenceIntervals) {
                        if (abs(sil.endSec - sT) <= 1.5f && (eT - sil.endSec) >= 8f) {
                            sT = sil.endSec
                            break
                        }
                    }
                    for (sil in silenceIntervals) {
                        if (abs(sil.startSec - eT) <= 1.5f && (sil.startSec - sT) >= 8f) {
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
                if (hasAudio && rmsN >= 0.55f) reasons.add("energia de áudio elevada (${"%.1f".format(avgRms)} dB)")
                if (hasAudio && (peakN >= 0.6f || maxPeak > -6f)) reasons.add("pico sonoro de ${"%.1f".format(maxPeak)} dB")
                if (motN >= 0.5f) reasons.add("alta movimentação visual")
                if (sceneCnt >= 2f) reasons.add("${sceneCnt.toInt()} mudanças de cena")
                if (hasAudio) reasons.add("${(activeRatio * 100).roundToInt()}% de atividade sonora")
                if (reasons.isEmpty()) reasons.add("atividade combinada acima da média")

                val clampedStart = sT.coerceIn(0f, max(0f, durationSec - 1f))
                val clampedEnd = eT.coerceIn(min(durationSec, clampedStart + 1f), durationSec)

                rawCandidates.add(
                    CandidateClip(
                        startSec = (clampedStart * 100f).roundToInt() / 100f,
                        endSec = (clampedEnd * 100f).roundToInt() / 100f,
                        score = score100,
                        indicators = ClipIndicators(
                            audioEnergy = (rmsN * 100).roundToInt(),
                            audioPeaks = (peakN * 100).roundToInt(),
                            activeAudioPct = if (hasAudio) (activeRatio * 100).roundToInt() else 0,
                            visualMotion = (motN * 100).roundToInt(),
                            sceneActivity = (sceneN * 100).roundToInt(),
                            maxPeakDb = if (hasAudio) (maxPeak * 10f).roundToInt() / 10f else null
                        ),
                        reason = reasons.joinToString(" + ").replaceFirstChar { it.uppercase() }
                    )
                )

                startI += step
            }
        }

        rawCandidates.sortByDescending { it.score }
        val selected = mutableListOf<CandidateClip>()
        val minCenterGap = max(6f, targetDur * 0.45f)

        for (cand in rawCandidates) {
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
