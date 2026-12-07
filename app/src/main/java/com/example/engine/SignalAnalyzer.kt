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
import com.example.model.SplitLayoutHelper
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
            onProgress(6, "Analisando voz, gritos e picos do áudio...")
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
                onProgress = { p ->
                    onProgress(6 + (p * 0.34f).toInt(), "Detectando gritos e falas... $p%")
                }
            )
        }

        coroutineContext.ensureActive()
        val sortedRms = rmsSec.sorted()
        val rmsLow = sortedRms[(sortedRms.size * 0.15f).toInt().coerceIn(0, sortedRms.lastIndex)]
        val rmsHigh = sortedRms[(sortedRms.size * 0.92f).toInt().coerceIn(0, sortedRms.lastIndex)]
        val peakMaxDb = peakSec.maxOrNull() ?: -60f
        val effectiveHasAudio = hasAudio && measuredAudioBins > 0 && peakMaxDb > -56f && rmsHigh > -58f
        if (!effectiveHasAudio) {
            silenceIntervals.clear()
        }

        // Identify top acoustic climax timestamps so visual analysis also inspects body movement right there
        val topAcousticPeakSecs = if (effectiveHasAudio) {
            findTopAudioPeakSeconds(rmsSec, peakSec, limit = if (settings.liteMode) 4 else 7)
        } else {
            emptyList()
        }

        onProgress(42, "Analisando movimentação corporal e mudanças de cena...")

        val motionSec = FloatArray(numBins)
        val sceneBins = FloatArray(numBins)
        val sceneEvents = mutableListOf<SceneEvent>()

        analyzeVisualSignal(
            context = context,
            uri = uri,
            durationSec = dur,
            numBins = numBins,
            liteMode = settings.liteMode,
            hasAudio = effectiveHasAudio,
            extraTargetSecs = topAcousticPeakSecs,
            motionOut = motionSec,
            sceneBinsOut = sceneBins,
            sceneEventsOut = sceneEvents,
            onProgress = { p ->
                onProgress(42 + (p * 0.46f).toInt(), "Detectando movimentação e cenas... $p%")
            }
        )

        coroutineContext.ensureActive()
        onProgress(90, "Pontuando melhores momentos (gritos + movimento)...")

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
        val motHigh = max(0.08f, sortedMot[(sortedMot.size * 0.90f).toInt().coerceIn(0, sortedMot.lastIndex)])

        val timeline = ArrayList<TimelinePoint>(numBins)
        for (b in 0 until numBins) {
            val rmsN = if (effectiveHasAudio) ((rmsSec[b] - rmsLow) / rmsSpan).coerceIn(0f, 1f) else 0f
            val peakN = if (effectiveHasAudio) ((peakSec[b] - rmsLow) / rmsSpan).coerceIn(0f, 1f) else 0f
            val motN = (motionSec[b] / motHigh).coerceIn(0f, 1f)
            val scN = (sceneBins[b] / 2f).coerceIn(0f, 1f)
            val silN = silenceSec[b].coerceIn(0f, 1f)
            val act = if (effectiveHasAudio) {
                0.34f * rmsN + 0.30f * peakN + 0.24f * motN + 0.12f * (1f - silN)
            } else {
                0.75f * motN + 0.25f * scN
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
                autoFollow = false,
                zoom = 1.0f,
                offsetX = 0f,
                offsetY = 0f,
                layoutMode = SplitLayoutHelper.MODE_SPLIT
            )
        }

        onProgress(100, "Análise concluída (${autoClips.size} momentos detectados).")
        FullAnalysisOutput(analysisData = analysisData, autoClips = autoClips)
    }

    private fun findTopAudioPeakSeconds(
        rmsSec: FloatArray,
        peakSec: FloatArray,
        limit: Int
    ): List<Float> {
        if (rmsSec.isEmpty() || limit <= 0) return emptyList()
        val sortedRms = rmsSec.sorted()
        val medianRms = sortedRms[sortedRms.size / 2]
        val scores = FloatArray(rmsSec.size) { i ->
            val rmsJump = (rmsSec[i] - medianRms).coerceAtLeast(0f)
            val peakJump = (peakSec[i] - medianRms).coerceAtLeast(0f)
            rmsJump * 0.55f + peakJump * 0.45f
        }
        val ranked = scores.indices.sortedByDescending { scores[it] }
        val chosen = mutableListOf<Int>()
        for (idx in ranked) {
            if (chosen.size >= limit) break
            if (scores[idx] < 2.5f && chosen.isNotEmpty()) break
            if (chosen.none { abs(it - idx) < 6 }) {
                chosen.add(idx)
            }
        }
        return chosen.sorted().map { it.toFloat() }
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
        if (com.example.media.MediaProbe.isAdaptiveStreamUrl(uri.toString())) {
            return 0
        }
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
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else 44100
            var channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            // High-speed subsampling: at 44.1kHz, stride 24/40 still yields >1,100 samples/sec
            val frameStride = if (liteMode) 40 else 24
            var invSampleRate = 1f / sampleRate

            fun accumulateOutputBuffer(outBuf: java.nio.ByteBuffer, size: Int, offset: Int, ptsUs: Long) {
                if (size <= 0) return
                outBuf.position(offset)
                outBuf.limit(offset + size)
                val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val ptsSec = (ptsUs / 1_000_000f).coerceAtLeast(0f)
                val ch = max(1, channelCount)
                val totalFrames = shortBuf.remaining() / ch
                var f = 0
                while (f < totalFrames) {
                    val baseIdx = f * ch
                    var monoSample = 0f
                    if (ch == 1) {
                        monoSample = shortBuf.get(baseIdx) / 32768f
                    } else if (ch == 2) {
                        monoSample = (shortBuf.get(baseIdx) + shortBuf.get(baseIdx + 1)) / 65536f
                    } else {
                        for (c in 0 until ch) {
                            monoSample += shortBuf.get(baseIdx + c) / 32768f
                        }
                        monoSample /= ch
                    }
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
                        val inIdx = codec.dequeueInputBuffer(1_500)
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

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 1_500)
                    if (outIdx >= 0) {
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEos = true
                        }
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            accumulateOutputBuffer(outBuf, bufferInfo.size, bufferInfo.offset, bufferInfo.presentationTimeUs)
                            val ptsSec = (bufferInfo.presentationTimeUs / 1_000_000f).coerceAtLeast(0f)
                            val pct = ((ptsSec / durationSec) * 100f).toInt().coerceIn(0, 100)
                            if (pct >= lastReportedPct + 8) {
                                lastReportedPct = pct
                                onProgress(pct)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                            invSampleRate = 1f / sampleRate
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                }
            } else {
                // Fast seeked windows for long VODs/streams (> 3 min)
                val maxWindows = if (liteMode) 48 else 80
                val minWindows = if (liteMode) 32 else 48
                val windowCount = ceil((durationSec / 7f).toDouble()).toInt().coerceIn(minWindows, maxWindows)
                val scanSpan = (durationSec - 1.6f).coerceAtLeast(1f)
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
                    val windowEndSec = (wStartSec + 1.6f).coerceAtMost(durationSec)
                    while (windowBuffers < 58 && idleIters < 28 && loopCount < 200) {
                        coroutineContext.ensureActive()
                        loopCount++
                        val inIdx = codec.dequeueInputBuffer(1_200)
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
                        val outIdx = codec.dequeueOutputBuffer(bufferInfo, 1_200)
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
                                sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                                invSampleRate = 1f / sampleRate
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            }
                        } else if (inIdx < 0) {
                            idleIters++
                        }
                    }
                    if (wIdx % 4 == 0 || wIdx == windowCount - 1) {
                        onProgress(((wIdx + 1) * 100) / windowCount)
                    }
                }
            }
        } catch (_: Exception) {
            // Audio decode failed on unsupported stream; continue with visual analysis
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }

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
        if (p90 >= userDb + 4.5f) {
            val activeCount = rmsSec.count { it >= userDb }
            if (activeCount >= (rmsSec.size * 0.18f).toInt()) {
                return userDb
            }
        }
        val dynamicRange = p90 - p15
        if (dynamicRange < 2.5f) {
            return min(userDb, p90 - 4f).coerceIn(-58f, -12f)
        }
        val floorBased = p15 + dynamicRange * 0.28f
        val speechCeiling = p90 - 8f
        return min(userDb, max(floorBased, speechCeiling)).coerceIn(-58f, -12f)
    }

    /**
     * Measures genuine intra-scene body movement by comparing close frame pairs (t vs t + 0.45s)
     * across checkpoints + targeted acoustic peak moments, instead of comparing frames 30s apart.
     */
    private suspend fun analyzeVisualSignal(
        context: Context,
        uri: Uri,
        durationSec: Float,
        numBins: Int,
        liteMode: Boolean,
        hasAudio: Boolean,
        extraTargetSecs: List<Float>,
        motionOut: FloatArray,
        sceneBinsOut: FloatArray,
        sceneEventsOut: MutableList<SceneEvent>,
        onProgress: (Int) -> Unit
    ) {
        if (com.example.media.MediaProbe.isAdaptiveStreamUrl(uri.toString())) {
            return
        }

        val w = if (liteMode) 36 else 44
        val h = if (liteMode) 20 else 25
        val frameSize = w * h

        val baseGridCount = when {
            !hasAudio && liteMode -> 16
            !hasAudio -> 26
            liteMode -> 12
            else -> 18
        }
        val checkpoints = linkedSetOf<Float>()
        val usableDur = (durationSec - 0.55f).coerceAtLeast(0.1f)
        for (i in 0 until baseGridCount) {
            val t = ((i + 0.5f) / baseGridCount) * usableDur
            checkpoints.add((t * 2f).roundToInt() / 2f)
        }
        for (peakT in extraTargetSecs) {
            val clamped = peakT.coerceIn(0f, usableDur)
            if (checkpoints.none { abs(it - clamped) < 3.5f }) {
                checkpoints.add(clamped)
            }
        }
        val sortedCheckpoints = checkpoints.sorted()

        val motionAccum = FloatArray(numBins)
        val motionCounts = IntArray(numBins)

        val retriever = MediaMetadataRetriever()
        var prevCheckpointLuma: IntArray? = null
        try {
            com.example.media.MediaProbe.setRetrieverDataSource(retriever, context, uri)
            for ((idx, tSec) in sortedCheckpoints.withIndex()) {
                coroutineContext.ensureActive()
                val tA = tSec.coerceIn(0f, usableDur)
                val tB = (tA + 0.45f).coerceAtMost(durationSec - 0.05f)

                val lumaA = MotionTracker.extractLumaGrid(
                    retriever = retriever,
                    timeUs = (tA * 1_000_000f).toLong(),
                    w = w,
                    h = h,
                    closestSync = false
                ) ?: MotionTracker.extractLumaGrid(
                    retriever = retriever,
                    timeUs = (tA * 1_000_000f).toLong(),
                    w = w,
                    h = h,
                    closestSync = true
                )

                val lumaB = if (tB - tA >= 0.25f) {
                    MotionTracker.extractLumaGrid(
                        retriever = retriever,
                        timeUs = (tB * 1_000_000f).toLong(),
                        w = w,
                        h = h,
                        closestSync = false
                    )
                } else null

                if (lumaA != null) {
                    val bin = tA.toInt().coerceIn(0, numBins - 1)

                    // 1. Real body / gameplay movement inside [tA .. tA+0.45s]
                    if (lumaB != null) {
                        var sumA = 0L
                        var sumB = 0L
                        for (i in 0 until frameSize) {
                            sumA += lumaA[i]
                            sumB += lumaB[i]
                        }
                        val meanDelta = ((sumB - sumA).toFloat() / frameSize).roundToInt()

                        var compDiffAcc = 0L
                        var activeMovingPixels = 0
                        for (i in 0 until frameSize) {
                            val d = abs((lumaB[i] - lumaA[i]) - meanDelta)
                            compDiffAcc += d
                            if (d > 16) activeMovingPixels++
                        }

                        val avgCompDiff = compDiffAcc.toFloat() / frameSize
                        val moveCoverage = activeMovingPixels.toFloat() / frameSize

                        // If > 76% of pixels jumped sharply inside 0.45s, it's a hard cut rather than pure body motion
                        val localBodyMotion = if (moveCoverage > 0.76f && avgCompDiff > 32f) {
                            sceneBinsOut[bin] += 1f
                            sceneEventsOut.add(
                                SceneEvent(
                                    timeSec = (tA * 100f).roundToInt() / 100f,
                                    score = moveCoverage.coerceIn(0f, 1f)
                                )
                            )
                            0.55f
                        } else {
                            // Combine amplitude + active pixel area so gesturing/leaning/jumping registers strongly
                            val ampScore = (avgCompDiff / 22f).coerceIn(0f, 1f)
                            val areaScore = (moveCoverage / 0.42f).coerceIn(0f, 1f)
                            (0.55f * ampScore + 0.45f * areaScore).coerceIn(0f, 1f)
                        }

                        motionAccum[bin] += localBodyMotion
                        motionCounts[bin]++
                    }

                    // 2. Coarse 4x4 layout comparison across checkpoints for true camera/scene cuts
                    if (prevCheckpointLuma != null) {
                        val cutScore = computeCoarseBlockCutScore(prevCheckpointLuma, lumaA, w, h)
                        if (cutScore > 0.36f) {
                            sceneBinsOut[bin] += 1f
                            sceneEventsOut.add(
                                SceneEvent(
                                    timeSec = (tA * 100f).roundToInt() / 100f,
                                    score = cutScore.coerceIn(0f, 1f)
                                )
                            )
                        }
                    }
                    prevCheckpointLuma = lumaB ?: lumaA
                }

                if (idx % 2 == 0 || idx == sortedCheckpoints.lastIndex) {
                    onProgress(((idx + 1) * 100) / sortedCheckpoints.size.coerceAtLeast(1))
                }
            }
        } catch (_: Exception) {
            // Remote adaptive streams do not support MediaMetadataRetriever frame seeking
        } finally {
            runCatching { retriever.release() }
        }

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

    private fun computeCoarseBlockCutScore(a: IntArray, b: IntArray, w: Int, h: Int): Float {
        val gridCols = 4
        val gridRows = 4
        val cellW = (w / gridCols).coerceAtLeast(1)
        val cellH = (h / gridRows).coerceAtLeast(1)
        var changedBlocks = 0
        var totalDiff = 0f
        var blocks = 0
        for (gr in 0 until gridRows) {
            for (gc in 0 until gridCols) {
                var sumA = 0L
                var sumB = 0L
                var cnt = 0
                val y0 = gr * cellH
                val y1 = min(h, y0 + cellH)
                val x0 = gc * cellW
                val x1 = min(w, x0 + cellW)
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) {
                        val idx = row + x
                        sumA += a[idx]
                        sumB += b[idx]
                        cnt++
                    }
                }
                if (cnt > 0) {
                    val diff = abs((sumA - sumB).toFloat() / cnt)
                    totalDiff += diff
                    if (diff > 30f) changedBlocks++
                    blocks++
                }
            }
        }
        if (blocks == 0) return 0f
        val meanBlockDiffN = ((totalDiff / blocks) / 55f).coerceIn(0f, 1f)
        val blockFrac = changedBlocks.toFloat() / blocks
        return (0.5f * meanBlockDiffN + 0.5f * blockFrac).coerceIn(0f, 1f)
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

        // Compute baseline normal-speech RMS and per-second scream + body-movement signals
        val activeRmsSamples = (0 until n).filter { silenceSec[it] < 0.5f }.map { rmsSec[it] }
        val sortedBaselineSource = (if (activeRmsSamples.size >= 4) activeRmsSamples else rmsSec.toList()).sorted()
        val baselineRms = sortedBaselineSource[(sortedBaselineSource.size * 0.50f).toInt().coerceIn(0, sortedBaselineSource.lastIndex)]

        val screamSec = FloatArray(n)
        val motNormSec = FloatArray(n) { i -> (motionSec[i] / motHigh).coerceIn(0f, 1f) }
        val excitementSec = FloatArray(n)
        for (i in 0 until n) {
            if (hasAudio) {
                val rmsSurge = ((rmsSec[i] - baselineRms) / 10f).coerceIn(0f, 1.3f)
                val peakSurge = ((peakSec[i] - baselineRms - 3f) / 13f).coerceIn(0f, 1.3f)
                val loudAbs = ((peakSec[i] + 10f) / 9f).coerceIn(0f, 1f)
                val silenceDamp = (1f - silenceSec[i] * 0.65f).coerceIn(0.25f, 1f)
                val sc = ((0.44f * peakSurge + 0.36f * rmsSurge + 0.20f * loudAbs) * silenceDamp).coerceIn(0f, 1f)
                screamSec[i] = sc
                excitementSec[i] = (0.62f * sc + 0.38f * motNormSec[i]).coerceIn(0f, 1f)
            } else {
                excitementSec[i] = motNormSec[i]
            }
        }

        // Pick top excitement peaks for smart event-anchored windows (so screams/action aren't cut off!)
        val topPeaks = excitementSec.indices
            .sortedByDescending { excitementSec[it] }
            .filter { excitementSec[it] >= 0.40f }
        val eventPeakIndices = mutableListOf<Int>()
        for (pIdx in topPeaks) {
            if (eventPeakIndices.size >= 14) break
            if (eventPeakIndices.none { abs(it - pIdx) < 6 }) {
                eventPeakIndices.add(pIdx)
            }
        }

        val step = if (n <= 420) 1 else (safeTargetDur / 10).coerceIn(2, 4)
        val rawCandidates = mutableListOf<CandidateClip>()

        for (wDur in durList) {
            if (wDur > n) continue
            val maxStartIdx = max(0, n - wDur)
            val candidateStarts = linkedSetOf<Int>()

            // Event-anchored starts: give ~20-35% build-up before the scream/body reaction hits
            for (pIdx in eventPeakIndices) {
                candidateStarts.add((pIdx - (wDur * 0.28f).roundToInt()).coerceIn(0, maxStartIdx))
                candidateStarts.add((pIdx - (wDur * 0.14f).roundToInt()).coerceIn(0, maxStartIdx))
                candidateStarts.add((pIdx - 2).coerceIn(0, maxStartIdx))
            }

            var gridI = 0
            while (gridI <= maxStartIdx) {
                candidateStarts.add(gridI)
                gridI += step
            }

            for (startI in candidateStarts) {
                val endI = min(n, startI + wDur)
                val span = max(1, endI - startI)

                var sumRms = 0f
                var sumPeak = 0f
                var maxPeak = -90f
                var sumSil = 0f
                var sumMot = 0f
                var sceneCnt = 0f

                var bestScream3s = 0f
                var maxScream1s = 0f
                var bestMot3s = 0f
                var synergyBurst = 0f

                for (i in startI until endI) {
                    sumRms += rmsSec[i]
                    sumPeak += peakSec[i]
                    if (peakSec[i] > maxPeak) maxPeak = peakSec[i]
                    sumSil += silenceSec[i]
                    sumMot += motionSec[i]
                    sceneCnt += sceneBins[i]

                    if (screamSec[i] > maxScream1s) maxScream1s = screamSec[i]
                    val winEnd3 = min(endI, i + 3)
                    val winLen3 = max(1, winEnd3 - i)
                    var s3 = 0f
                    var m3 = 0f
                    for (k in i until winEnd3) {
                        s3 += screamSec[k]
                        m3 += motNormSec[k]
                    }
                    s3 /= winLen3
                    m3 /= winLen3
                    if (s3 > bestScream3s) bestScream3s = s3
                    if (m3 > bestMot3s) bestMot3s = m3
                    val syn = min(s3, m3)
                    if (syn > synergyBurst) synergyBurst = syn
                }

                val avgRms = sumRms / span
                val avgPeak = sumPeak / span
                val silFrac = sumSil / span
                val activeRatio = (1f - silFrac).coerceIn(0f, 1f)
                val avgMot = sumMot / span

                // Hook strength in the opening 3 seconds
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
                    (0.50f * hookRmsN + 0.30f * hookActive + 0.20f * hookMotN).coerceIn(0f, 1f)
                } else {
                    hookMotN
                }

                // Energy dynamics / variance (expressive peaks vs flat drone)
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
                val rmsStdScale = max(2.0f, rmsSpan * 0.38f)
                val dynamicsN = (rmsStd / rmsStdScale).coerceIn(0f, 1f)
                val sustainedN = if (activeRatio >= 0.72f) ((activeRatio - 0.5f) * 2f).coerceIn(0f, 1f) else 0f
                val expressiveOrSustained = max(dynamicsN, sustainedN * 0.72f)
                val climaxN = ((bestBurst3s - rmsLow) / rmsSpan).coerceIn(0f, 1f)
                val screamN = (0.58f * bestScream3s + 0.42f * maxScream1s).coerceIn(0f, 1f)

                val ctx0 = max(0, startI - 12)
                val ctx1 = min(n, endI + 12)
                var ctxSum = 0f
                for (i in ctx0 until ctx1) ctxSum += rmsSec[i]
                val ctxRms = ctxSum / max(1, ctx1 - ctx0)
                val contrastN = ((avgRms - ctxRms + 3f) / 10f).coerceIn(0f, 1f)

                val rmsN = ((avgRms - rmsLow) / rmsSpan).coerceIn(0f, 1f)
                val peakN = (0.35f * ((avgPeak - rmsLow) / rmsSpan) + 0.30f * climaxN + 0.20f * screamN + 0.15f * contrastN).coerceIn(0f, 1f)

                val avgMotN = (avgMot / motHigh).coerceIn(0f, 1f)
                val motN = (0.48f * avgMotN + 0.52f * bestMot3s).coerceIn(0f, 1f)
                val sceneRate = sceneCnt / max(1f, span / 10f)
                val sceneN = (sceneRate / 3f).coerceIn(0f, 1f)

                var rawScore = if (hasAudio) {
                    val base = when (focusMode) {
                        AnalysisFocusMode.SPEECH -> {
                            0.24f * screamN + 0.22f * activeRatio + 0.20f * hookN + 0.16f * peakN + 0.10f * expressiveOrSustained + 0.08f * motN
                        }
                        AnalysisFocusMode.ACTION -> {
                            0.36f * motN + 0.20f * screamN + 0.18f * sceneN + 0.14f * peakN + 0.12f * hookN
                        }
                        AnalysisFocusMode.BALANCED -> {
                            0.22f * screamN + 0.18f * motN + 0.16f * peakN + 0.14f * rmsN + 0.14f * activeRatio + 0.12f * hookN + 0.04f * sceneN
                        }
                    }
                    // Synergy boost when a loud scream/reaction aligns with strong body movement
                    base + (synergyBurst * 0.11f)
                } else {
                    0.60f * motN + 0.22f * sceneN + 0.18f * hookN
                }

                if (hasAudio && hookSilSum / hookLen > 0.65f) rawScore *= 0.78f
                if (hasAudio && activeRatio < 0.40f) rawScore *= 0.62f

                var sT = startI.toFloat()
                var eT = min(durationSec, endI.toFloat())
                if (exactDuration) {
                    val requestedLen = min(durationSec, wDur.toFloat())
                    var bestStart = sT
                    var bestOnsetDist = Float.MAX_VALUE
                    for (sil in silenceIntervals) {
                        val d = abs(sil.endSec - sT)
                        if (d <= 2.5f && d < bestOnsetDist) {
                            bestOnsetDist = d
                            bestStart = sil.endSec
                        }
                    }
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
                if (hasAudio && screamN >= 0.55f) reasons.add("grito / explosão de voz (${"%.1f".format(maxPeak)} dB)")
                if (bestMot3s >= 0.55f || motN >= 0.52f) reasons.add("muita movimentação corporal")
                if (hasAudio && hookN >= 0.62f) reasons.add("gancho forte nos 3s iniciais")
                if (hasAudio && dynamicsN >= 0.48f && screamN < 0.55f) reasons.add("variação expressiva (reação/risada)")
                if (hasAudio && (peakN >= 0.62f || maxPeak > -6f) && screamN < 0.55f) {
                    reasons.add("clímax sonoro de ${"%.1f".format(maxPeak)} dB")
                }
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
                            audioPeaks = (max(peakN, screamN) * 100).roundToInt(),
                            activeAudioPct = if (hasAudio) (activeRatio * 100).roundToInt() else 0,
                            visualMotion = (motN * 100).roundToInt(),
                            sceneActivity = (sceneN * 100).roundToInt(),
                            maxPeakDb = if (hasAudio) (maxPeak * 10f).roundToInt() / 10f else null
                        ),
                        reason = reasons.take(3).joinToString(" + ").replaceFirstChar { it.uppercase() }
                    )
                )
            }
        }

        val maxPrelim = rawCandidates.maxOfOrNull { it.score } ?: 0
        val calibratedCandidates = if (maxPrelim in 35..86) {
            val denom = maxPrelim.toFloat().coerceAtLeast(45f)
            rawCandidates.map { cand ->
                val activeOk = !hasAudio || cand.indicators.activeAudioPct >= 42
                if (!activeOk || cand.score < 28) {
                    cand
                } else {
                    val intrinsic = cand.score / 100f
                    val relative = (cand.score / denom).coerceIn(0f, 1f)
                    val blended = (0.70f * intrinsic + 0.30f * relative * 0.92f).coerceIn(0f, 0.99f)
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
