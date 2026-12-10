package com.example.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.example.media.MediaProbe
import com.example.model.CaptionSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

object CaptionTools {

    private val TIMESTAMP_LINE_REGEX = Regex(
        """(\d{1,2}:)?\d{1,2}:\d{2}[,.]\d{1,3}\s*-->\s*(\d{1,2}:)?\d{1,2}:\d{2}[,.]\d{1,3}"""
    )

    fun parseSrtTimestampSec(token: String): Float? {
        val clean = token.trim().replace(',', '.')
        val parts = clean.split(':')
        return when (parts.size) {
            2 -> {
                val m = parts[0].toIntOrNull() ?: return null
                val s = parts[1].toFloatOrNull() ?: return null
                m * 60f + s
            }
            3 -> {
                val h = parts[0].toIntOrNull() ?: return null
                val m = parts[1].toIntOrNull() ?: return null
                val s = parts[2].toFloatOrNull() ?: return null
                h * 3600f + m * 60f + s
            }
            else -> null
        }
    }

    /**
     * Parses .srt / .vtt subtitles. If subtitles use source video timestamps (within clipStart..clipEnd)
     * they are shifted to clip-relative time; otherwise relative timestamps starting near 0s are kept.
     */
    fun parseSrtOrVtt(
        rawText: String,
        clipStartSec: Float,
        clipEndSec: Float
    ): List<CaptionSegment> {
        val clipDur = (clipEndSec - clipStartSec).coerceAtLeast(0.5f)
        val lines = rawText.replace("\r\n", "\n").split('\n')
        val parsed = mutableListOf<Triple<Float, Float, String>>()

        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (TIMESTAMP_LINE_REGEX.containsMatchIn(line)) {
                val arrowParts = line.split("-->")
                if (arrowParts.size == 2) {
                    val s = parseSrtTimestampSec(arrowParts[0].trim().substringBefore(' '))
                    val e = parseSrtTimestampSec(arrowParts[1].trim().substringBefore(' '))
                    val textLines = mutableListOf<String>()
                    var j = i + 1
                    while (j < lines.size && lines[j].isNotBlank()) {
                        textLines.add(lines[j].trim())
                        j++
                    }
                    val body = textLines.joinToString(" ").replace(Regex("<[^>]+>"), "").trim()
                    if (s != null && e != null && e > s && body.isNotEmpty()) {
                        parsed.add(Triple(s, e, body))
                    }
                    i = j
                    continue
                }
            }
            i++
        }

        if (parsed.isEmpty()) return emptyList()

        val looksAbsolute = clipStartSec > 2f && parsed.any { (s, e, _) ->
            e > clipStartSec && s < clipEndSec
        }

        return parsed.mapNotNull { (rawS, rawE, text) ->
            val relS = if (looksAbsolute) rawS - clipStartSec else rawS
            val relE = if (looksAbsolute) rawE - clipStartSec else rawE
            if (relE <= 0.05f || relS >= clipDur - 0.05f) return@mapNotNull null
            val clampedS = relS.coerceIn(0f, (clipDur - 0.2f).coerceAtLeast(0f))
            val clampedE = relE.coerceIn(clampedS + 0.2f, clipDur)
            CaptionSegment(
                id = "cap_${UUID.randomUUID().toString().take(8)}",
                startSec = clampedS,
                endSec = clampedE,
                text = text
            )
        }
    }

    /**
     * Splits a script or dictated text into short viral chunks (e.g. 3-4 words) and aligns
     * them smoothly onto detected speech windows weighted by phonetic length so captions stay
     * tightly synced with spoken syllables rather than lagging across silence pauses.
     */
    fun autoChunkTextToSegments(
        rawText: String,
        clipDurationSec: Float,
        speechWindows: List<Pair<Float, Float>> = emptyList(),
        maxWordsPerChunk: Int = 4,
        energyProfile: FloatArray? = null,
        energyBinSec: Float = 0.05f
    ): List<CaptionSegment> {
        val words = rawText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        val safeDur = clipDurationSec.coerceAtLeast(0.5f)
        val chunkWords = maxWordsPerChunk.coerceIn(1, 8)
        val chunkWordLists = words.chunked(chunkWords)
        val chunks = chunkWordLists.map { it.joinToString(" ") }

        var windows = speechWindows
            .map { (s, e) -> s.coerceIn(0f, safeDur) to e.coerceIn(0f, safeDur) }
            .filter { (s, e) -> e - s >= 0.15f }
            .ifEmpty { listOf(0f to safeDur) }

        val chunkWeights = chunkWordLists.map { list ->
            list.sumOf { w -> w.length.coerceIn(2, 16) + 2 }.toFloat()
        }
        val totalWeight = chunkWeights.sum().coerceAtLeast(1f)

        if (energyProfile != null && energyProfile.isNotEmpty() && energyBinSec > 0.005f) {
            if (chunks.size == 1 && windows.size > 1 && words.size <= 4) {
                val totalSpanDur = windows.sumOf { (s, e) -> (e - s).toDouble() }.toFloat()
                val maxNaturalSec = max(1.6f, words.size * 0.55f)
                if (totalSpanDur > maxNaturalSec) {
                    val bestWindow = windows.maxByOrNull { (ws, we) ->
                        val b0 = (ws / energyBinSec).toInt().coerceIn(0, energyProfile.lastIndex)
                        val b1 = ((we - 0.001f) / energyBinSec).toInt().coerceIn(b0, energyProfile.lastIndex)
                        var sum = 0.0
                        for (b in b0..b1) sum += energyProfile[b]
                        sum
                    }
                    if (bestWindow != null && (bestWindow.second - bestWindow.first) >= max(0.35f, words.size * 0.20f)) {
                        windows = listOf(bestWindow)
                    }
                }
            }

            // Build cumulative vocal-energy timeline strictly over active speech bins
            val activeBins = mutableListOf<Triple<Float, Float, Float>>() // (start, end, energy)
            for ((ws, we) in windows) {
                val b0 = (ws / energyBinSec).toInt().coerceIn(0, energyProfile.lastIndex)
                val b1 = ((we - 0.001f) / energyBinSec).toInt().coerceIn(b0, energyProfile.lastIndex)
                for (b in b0..b1) {
                    val bs = max(ws, b * energyBinSec)
                    val be = minOf(we, (b + 1) * energyBinSec)
                    if (be > bs + 0.001f) {
                        val eVal = energyProfile[b].coerceAtLeast(0f)
                        activeBins.add(Triple(bs, be, eVal * (be - bs)))
                    }
                }
            }

            if (activeBins.isNotEmpty()) {
                val sortedNonZero = activeBins.map { it.third }.filter { it > 0f }.sorted()
                val floorEnergy = if (sortedNonZero.isNotEmpty()) {
                    sortedNonZero[sortedNonZero.size / 2] * 0.35f
                } else {
                    0.40f
                }
                val weights = FloatArray(activeBins.size) { i ->
                    max(activeBins[i].third, floorEnergy)
                }
                val totalEnergy = weights.sum().coerceAtLeast(1e-5f)

                fun timeAtFraction(frac: Float): Float {
                    if (frac <= 0f) return activeBins.first().first
                    if (frac >= 1f) return activeBins.last().second
                    val target = frac * totalEnergy
                    var acc = 0f
                    for (i in activeBins.indices) {
                        val w = weights[i]
                        if (acc + w >= target) {
                            val local = ((target - acc) / w.coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                            val (bs, be, _) = activeBins[i]
                            return bs + (be - bs) * local
                        }
                        acc += w
                    }
                    return activeBins.last().second
                }

                val result = mutableListOf<CaptionSegment>()
                var cumW = 0f
                chunks.forEachIndexed { idx, chunkText ->
                    val startFrac = cumW / totalWeight
                    cumW += chunkWeights[idx]
                    val endFrac = (cumW / totalWeight).coerceIn(startFrac, 1f)
                    val segStart = timeAtFraction(startFrac).coerceIn(0f, (safeDur - 0.15f).coerceAtLeast(0f))
                    val rawEnd = timeAtFraction(endFrac)
                    val segEnd = rawEnd.coerceAtLeast((segStart + 0.18f).coerceAtMost(safeDur)).coerceAtMost(safeDur)
                    result.add(
                        CaptionSegment(
                            id = "cap_${UUID.randomUUID().toString().take(8)}",
                            startSec = segStart,
                            endSec = segEnd,
                            text = chunkText
                        )
                    )
                }
                return result
            }
        }

        val totalSpeechDur = windows.sumOf { (s, e) -> (e - s).toDouble() }.toFloat().coerceAtLeast(0.25f)
        val result = mutableListOf<CaptionSegment>()
        var windowIdx = 0
        var windowCursor = windows[0].first

        chunks.forEachIndexed { idx, chunkText ->
            val chunkDurTarget = (totalSpeechDur * (chunkWeights[idx] / totalWeight)).coerceAtLeast(0.20f)

            while (windowIdx < windows.lastIndex && windowCursor >= windows[windowIdx].second - 0.08f) {
                windowIdx++
                windowCursor = windows[windowIdx].first
            }

            val segStart = windowCursor.coerceIn(0f, (safeDur - 0.15f).coerceAtLeast(0f))
            val winEnd = windows[windowIdx].second
            val isLast = idx == chunks.lastIndex
            val segEnd = if (isLast) {
                max(segStart + 0.22f, windows.last().second).coerceAtMost(safeDur)
            } else {
                val rawEnd = segStart + chunkDurTarget
                if (rawEnd > winEnd + 0.08f && windowIdx < windows.lastIndex) {
                    val roomInWin = (winEnd - segStart).coerceAtLeast(0f)
                    if (roomInWin >= 0.22f) {
                        winEnd
                    } else {
                        rawEnd.coerceAtMost(safeDur)
                    }
                } else {
                    rawEnd.coerceAtMost(winEnd.coerceAtLeast(segStart + 0.18f)).coerceAtMost(safeDur)
                }
            }.coerceAtLeast((segStart + 0.15f).coerceAtMost(safeDur))

            result.add(
                CaptionSegment(
                    id = "cap_${UUID.randomUUID().toString().take(8)}",
                    startSec = segStart,
                    endSec = segEnd,
                    text = chunkText
                )
            )
            windowCursor = segEnd
        }
        return result
    }

    /**
     * Builds editable timed caption slots from locally detected speech bursts in the clip's audio.
     * Text starts blank so unedited slots never render placeholder labels onto the video preview/export.
     */
    fun buildSpeechSlots(
        speechWindows: List<Pair<Float, Float>>,
        clipDurationSec: Float
    ): List<CaptionSegment> {
        val safeDur = clipDurationSec.coerceAtLeast(0.5f)
        val windows = speechWindows.ifEmpty {
            val count = ceil((safeDur / 3.0f).toDouble()).toInt().coerceIn(1, 12)
            val step = safeDur / count
            (0 until count).map { i -> (i * step) to ((i + 1) * step) }
        }
        return windows.map { (s, e) ->
            val cs = s.coerceIn(0f, (safeDur - 0.3f).coerceAtLeast(0f))
            val ce = e.coerceIn(cs + 0.3f, safeDur)
            CaptionSegment(
                id = "slot_${UUID.randomUUID().toString().take(8)}",
                startSec = cs,
                endSec = ce,
                text = ""
            )
        }
    }

    data class SpeechWindowPcm(
        val startSec: Float,
        val endSec: Float,
        val pcm16kMonoLe: ByteArray,
        val fineSpeechWindows: List<Pair<Float, Float>> = emptyList(),
        val voiceEnergyBins: FloatArray = FloatArray(0),
        val binDurationSec: Float = 0.05f
    )

    data class ExtractedClipAudio(
        val clipDurationSec: Float,
        val speechWindows: List<Pair<Float, Float>>,
        val phrasePcmWindows: List<SpeechWindowPcm>,
        val fullPcm16kMonoLe: ByteArray = ByteArray(0)
    )

    /**
     * Scans only the clip's [clipStartSec..clipEndSec] audio range locally using MediaExtractor + MediaCodec
     * to find active speech windows without needing any cloud or server.
     */
    suspend fun detectSpeechWindowsLocal(
        context: Context,
        uri: Uri,
        clipStartSec: Float,
        clipEndSec: Float,
        silenceDb: Int = -34
    ): List<Pair<Float, Float>> = withContext(Dispatchers.IO) {
        extractSpeechWindowsAndPcm(
            context = context,
            uri = uri,
            clipStartSec = clipStartSec,
            clipEndSec = clipEndSec,
            silenceDb = silenceDb,
            capturePcm = false
        ).speechWindows
    }

    /**
     * Single-pass MediaExtractor + MediaCodec decoder over [clipStartSec..clipEndSec] that computes
     * speech activity windows and optionally resamples audio to 16 kHz mono PCM-16LE for on-device ASR.
     */
    suspend fun extractSpeechWindowsAndPcm(
        context: Context,
        uri: Uri,
        clipStartSec: Float,
        clipEndSec: Float,
        silenceDb: Int = -34,
        capturePcm: Boolean = true
    ): ExtractedClipAudio = withContext(Dispatchers.IO) {
        val clipDur = (clipEndSec - clipStartSec).coerceAtLeast(0.5f)
        if (MediaProbe.isAdaptiveStreamUrl(uri.toString())) {
            return@withContext ExtractedClipAudio(clipDur, emptyList(), emptyList())
        }

        val binDurationSec = 0.05f
        val numBins = ceil((clipDur / binDurationSec).toDouble()).toInt().coerceIn(4, 3600)
        val binSumSq = DoubleArray(numBins)
        val binCounts = LongArray(numBins)
        val pcmOut = if (capturePcm) java.io.ByteArrayOutputStream(32000 * clipDur.toInt().coerceIn(1, 180)) else null
        val maxPcmBytes = 32000 * 180 // Cap at ~180s (~5.76 MB) of 16kHz mono 16-bit PCM

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            MediaProbe.setExtractorDataSource(extractor, context, uri)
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
            if (audioIdx < 0 || audioFormat == null) {
                return@withContext ExtractedClipAudio(clipDur, emptyList(), emptyList())
            }

            extractor.selectTrack(audioIdx)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)
                ?: return@withContext ExtractedClipAudio(clipDur, emptyList(), emptyList())
            val sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else 44100
            val channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val startUs = (clipStartSec.coerceAtLeast(0f) * 1_000_000f).toLong()
            val endUs = (clipEndSec * 1_000_000f).toLong()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val bufferInfo = MediaCodec.BufferInfo()
            val invSampleRate = 1f / sampleRate
            val stepRatio = 16000.0 / sampleRate.toDouble()
            // 1-pole vocal bandpass (~280 Hz - 3400 Hz) separates speech from game bass/hiss
            val hpAlpha = kotlin.math.exp(-2.0 * Math.PI * 280.0 / sampleRate).toFloat()
            val lpAlpha = (1.0 - kotlin.math.exp(-2.0 * Math.PI * 3400.0 / sampleRate)).toFloat()
            var hpState = 0f
            var lpState = 0f
            var prevRawMono = 0f
            var resamplePhase = 0.0
            var prevMono = 0f
            var alignedLeadingSilence = false
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos) {
                currentCoroutineContext().ensureActive()
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        val ptsUs = extractor.sampleTime
                        if (sampleSize < 0 || ptsUs > endUs + 250_000L) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0 && bufferInfo.presentationTimeUs >= startUs - 200_000L) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val ch = channelCount
                        val totalFrames = shortBuf.remaining() / ch
                        val ptsRelSec = (bufferInfo.presentationTimeUs - startUs) / 1_000_000f
                        val frameStride = if (capturePcm) 1 else 6
                        var f = 0
                        while (f < totalFrames) {
                            var mono = 0f
                            val base = f * ch
                            for (c in 0 until ch) {
                                mono += shortBuf.get(base + c) / 32768f
                            }
                            mono /= ch
                            val hp = hpAlpha * (hpState + mono - prevRawMono)
                            hpState = hp
                            prevRawMono = mono
                            lpState += lpAlpha * (hp - lpState)
                            val tRel = ptsRelSec + f * invSampleRate
                            if (tRel in 0f..clipDur) {
                                if (!capturePcm || (f % 4 == 0)) {
                                    val bin = (tRel / binDurationSec).toInt().coerceIn(0, numBins - 1)
                                    binSumSq[bin] += (lpState * lpState).toDouble()
                                    binCounts[bin]++
                                }
                                if (pcmOut != null && pcmOut.size() < maxPcmBytes) {
                                    if (!alignedLeadingSilence) {
                                        alignedLeadingSilence = true
                                        val leadSamples = (tRel * 16000f).toInt().coerceIn(0, 16000)
                                        repeat(leadSamples) {
                                            pcmOut.write(0)
                                            pcmOut.write(0)
                                        }
                                    }
                                    resamplePhase += stepRatio
                                    while (resamplePhase >= 1.0 && pcmOut.size() < maxPcmBytes) {
                                        resamplePhase -= 1.0
                                        val frac = (1.0 - resamplePhase).toFloat().coerceIn(0f, 1f)
                                        val interp = prevMono + (mono - prevMono) * frac
                                        val pcmSample = (interp.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
                                        pcmOut.write(pcmSample and 0xFF)
                                        pcmOut.write((pcmSample ushr 8) and 0xFF)
                                    }
                                }
                            }
                            prevMono = mono
                            f += frameStride
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        sawOutputEos = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEos) {
                    // continue draining
                }
            }
        } catch (_: Throwable) {
            return@withContext ExtractedClipAudio(clipDur, emptyList(), emptyList())
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }

        val binDbs = FloatArray(numBins) { b ->
            if (binCounts[b] == 0L) -60f
            else {
                val rms = sqrt(binSumSq[b] / binCounts[b]).toFloat().coerceAtLeast(1e-6f)
                (20f * log10(rms)).coerceIn(-60f, 0f)
            }
        }
        val measuredDbs = FloatArray(binCounts.count { it > 0L }.coerceAtLeast(1))
        var mIdx = 0
        for (b in 0 until numBins) {
            if (binCounts[b] > 0L) {
                measuredDbs[mIdx++] = binDbs[b]
            }
        }
        val effectiveSilenceDb = if (mIdx > 0) {
            computeSpeechContrastDb(measuredDbs, silenceDb)
        } else {
            silenceDb.toFloat()
        }
        val p90Db = if (mIdx > 0) {
            val sorted = measuredDbs.sorted()
            sorted[(sorted.size * 0.90f).toInt().coerceIn(0, sorted.lastIndex)]
        } else {
            effectiveSilenceDb + 14f
        }
        val dbDynRange = max(12f, p90Db - effectiveSilenceDb)

        // Compressed syllable activity + onset flux (prevents loud screams from squashing normal words)
        val syllableActivityBins = FloatArray(numBins) { b ->
            if (binCounts[b] == 0L || binDbs[b] < effectiveSilenceDb) 0f
            else {
                val dbNorm = ((binDbs[b] - effectiveSilenceDb) / dbDynRange).coerceIn(0f, 1f)
                val prevDb = if (b > 0 && binCounts[b - 1] > 0L) binDbs[b - 1] else effectiveSilenceDb
                val onsetFlux = ((binDbs[b] - prevDb).coerceIn(0f, 12f) / 12f) * 0.35f
                0.40f + 0.60f * dbNorm + onsetFlux
            }
        }

        val rawActiveBins = BooleanArray(numBins) { b ->
            binCounts[b] > 0L && binDbs[b] >= effectiveSilenceDb
        }
        // Bridge single 50ms consonant gaps so natural syllables aren't fragmented
        val activeBins = BooleanArray(numBins) { b ->
            rawActiveBins[b] || (b > 0 && b < numBins - 1 && rawActiveBins[b - 1] && rawActiveBins[b + 1])
        }

        val fineWindows = detectWindowsFromBins(
            activeBins = activeBins,
            binDbs = binDbs,
            binDurationSec = binDurationSec,
            clipDur = clipDur,
            maxGapBins = 3, // 150ms pause closes a speech sub-window cleanly
            minWindowSec = 0.15f,
            edgeFloorDb = effectiveSilenceDb + 1.5f
        )

        val windows = detectWindowsFromBins(
            activeBins = activeBins,
            binDbs = binDbs,
            binDurationSec = binDurationSec,
            clipDur = clipDur,
            maxGapBins = 6, // 300ms pause separates phrase groups
            minWindowSec = 0.25f,
            edgeFloorDb = effectiveSilenceDb + 1.0f
        )

        // Short caption display windows (<= 3.2s)
        val splitWindows = mutableListOf<Pair<Float, Float>>()
        for ((s, e) in windows) {
            val len = e - s
            if (len <= 3.2f) {
                splitWindows.add(s to e)
            } else {
                val subCount = ceil((len / 2.5f).toDouble()).toInt().coerceAtLeast(2)
                val subStep = len / subCount
                for (k in 0 until subCount) {
                    splitWindows.add((s + k * subStep) to (s + (k + 1) * subStep))
                }
            }
        }

        val capturedFullPcm = pcmOut?.toByteArray() ?: ByteArray(0)
        val phrasePcm = mutableListOf<SpeechWindowPcm>()
        if (capturedFullPcm.size >= 3200) {
            val phraseRanges = buildAsrPhraseSpecs(
                rawWindows = windows,
                clipDur = clipDur,
                binDbs = binDbs,
                binDurationSec = binDurationSec
            )
            for (spec in phraseRanges) {
                val ps = spec.asrStartSec
                val pe = spec.asrEndSec
                val startByte = ((ps * 16000f).toInt() * 2).coerceIn(0, capturedFullPcm.size).let { it and 0x7FFFFFFE }
                val endByte = ((pe * 16000f).toInt() * 2).coerceIn(startByte, capturedFullPcm.size).let { it and 0x7FFFFFFE }
                if (endByte - startByte >= 3200) {
                    val subWindowsInPhrase = fineWindows.mapNotNull { (fs, fe) ->
                        val cs = max(fs, spec.coreStartSec)
                        val ce = minOf(fe, spec.coreEndSec)
                        if (ce - cs >= 0.15f) cs to ce else null
                    }.ifEmpty {
                        listOf(spec.coreStartSec to spec.coreEndSec)
                    }
                    val energyOriginSec = subWindowsInPhrase.first().first
                    val energyEndSec = subWindowsInPhrase.last().second
                    val eBinStart = (energyOriginSec / binDurationSec).toInt().coerceIn(0, syllableActivityBins.lastIndex)
                    val eBinEnd = ((energyEndSec - 0.001f) / binDurationSec).toInt().coerceIn(eBinStart, syllableActivityBins.lastIndex)
                    val slicedEnergy = syllableActivityBins.copyOfRange(eBinStart, eBinEnd + 1)
                    phrasePcm.add(
                        SpeechWindowPcm(
                            startSec = ps,
                            endSec = pe,
                            pcm16kMonoLe = capturedFullPcm.copyOfRange(startByte, endByte),
                            fineSpeechWindows = subWindowsInPhrase,
                            voiceEnergyBins = slicedEnergy,
                            binDurationSec = binDurationSec
                        )
                    )
                }
            }
        }

        ExtractedClipAudio(
            clipDurationSec = clipDur,
            speechWindows = splitWindows,
            phrasePcmWindows = phrasePcm,
            fullPcm16kMonoLe = capturedFullPcm
        )
    }

    /**
     * Wraps 16kHz 16-bit mono little-endian PCM into a standard 44-byte RIFF/WAVE container.
     */
    fun encodePcm16kMonoToWavBytes(
        pcm16kMonoLe: ByteArray,
        sampleRate: Int = 16000
    ): ByteArray {
        val dataSize = pcm16kMonoLe.size
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val riffChunkSize = 36 + dataSize
        val out = ByteArray(44 + dataSize)

        fun writeAscii(offset: Int, text: String) {
            for (i in text.indices) out[offset + i] = text[i].code.toByte()
        }
        fun writeIntLe(offset: Int, value: Int) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }
        fun writeShortLe(offset: Int, value: Int) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        }

        writeAscii(0, "RIFF")
        writeIntLe(4, riffChunkSize)
        writeAscii(8, "WAVE")
        writeAscii(12, "fmt ")
        writeIntLe(16, 16) // PCM fmt chunk size
        writeShortLe(20, 1) // AudioFormat = 1 (PCM)
        writeShortLe(22, channels)
        writeIntLe(24, sampleRate)
        writeIntLe(28, byteRate)
        writeShortLe(32, blockAlign)
        writeShortLe(34, bitsPerSample)
        writeAscii(36, "data")
        writeIntLe(40, dataSize)
        System.arraycopy(pcm16kMonoLe, 0, out, 44, dataSize)
        return out
    }

    /**
     * Extracts [clipStartSec..clipEndSec] as a compact 16kHz mono WAV byte array ready for cloud ASR/AI upload.
     */
    suspend fun extractClipWavBytes(
        context: Context,
        uri: Uri,
        clipStartSec: Float,
        clipEndSec: Float,
        silenceDb: Int = -34
    ): ByteArray? = withContext(Dispatchers.IO) {
        val extracted = extractSpeechWindowsAndPcm(
            context = context,
            uri = uri,
            clipStartSec = clipStartSec,
            clipEndSec = clipEndSec,
            silenceDb = silenceDb,
            capturePcm = true
        )
        if (extracted.fullPcm16kMonoLe.size < 3200) return@withContext null
        encodePcm16kMonoToWavBytes(extracted.fullPcm16kMonoLe, sampleRate = 16000)
    }

    internal fun computeSpeechContrastDb(voiceBinDbs: FloatArray, userSilenceDb: Int): Float {
        if (voiceBinDbs.isEmpty()) return userSilenceDb.toFloat()
        val sorted = voiceBinDbs.sorted()
        val p20 = sorted[(sorted.size * 0.20f).toInt().coerceIn(0, sorted.lastIndex)]
        // Use p72 (conversational speech body) instead of high shout percentiles so normal speech stays intact
        val p72 = sorted[(sorted.size * 0.72f).toInt().coerceIn(0, sorted.lastIndex)]
        val p95 = sorted[(sorted.size * 0.95f).toInt().coerceIn(0, sorted.lastIndex)]
        val span = p72 - p20
        val userDb = userSilenceDb.toFloat()
        if (span >= 5.5f && p95 > -50f && p20 > userDb - 4f) {
            return minOf(p72 - 4.0f, p20 + span * 0.30f).coerceIn(-56f, -12f)
        }
        return SignalAnalyzer.computeAdaptiveSilenceDb(voiceBinDbs, userSilenceDb)
    }

    private fun detectWindowsFromBins(
        activeBins: BooleanArray,
        binDbs: FloatArray,
        binDurationSec: Float,
        clipDur: Float,
        maxGapBins: Int,
        minWindowSec: Float,
        edgeFloorDb: Float
    ): List<Pair<Float, Float>> {
        val windows = mutableListOf<Pair<Float, Float>>()

        fun emitTrimmed(startBin: Int, endBin: Int) {
            if (endBin < startBin) return
            var ts = startBin
            var te = endBin
            val minBins = ceil((minWindowSec / binDurationSec).toDouble()).toInt().coerceAtLeast(1)
            while (ts < te && (te - ts + 1) > minBins && binDbs[ts] < edgeFloorDb) ts++
            while (te > ts && (te - ts + 1) > minBins && binDbs[te] < edgeFloorDb) te--
            val segStart = ts * binDurationSec
            val segEnd = ((te + 1) * binDurationSec).coerceAtMost(clipDur)
            if (segEnd - segStart >= minWindowSec) {
                windows.add(segStart to segEnd)
            }
        }

        var segStartBin = -1
        var lastActiveBin = -1
        var gapBins = 0
        for (b in activeBins.indices) {
            if (activeBins[b]) {
                if (segStartBin < 0) segStartBin = b
                lastActiveBin = b
                gapBins = 0
            } else if (segStartBin >= 0) {
                gapBins++
                if (gapBins >= maxGapBins) {
                    emitTrimmed(segStartBin, lastActiveBin)
                    segStartBin = -1
                    lastActiveBin = -1
                    gapBins = 0
                }
            }
        }
        if (segStartBin >= 0 && lastActiveBin >= segStartBin) {
            emitTrimmed(segStartBin, lastActiveBin)
        }
        return windows
    }

    internal data class AsrPhraseSpec(
        val asrStartSec: Float,
        val asrEndSec: Float,
        val coreStartSec: Float,
        val coreEndSec: Float
    )

    internal fun buildAsrPhraseRanges(
        rawWindows: List<Pair<Float, Float>>,
        clipDur: Float
    ): List<Pair<Float, Float>> {
        return buildAsrPhraseSpecs(rawWindows, clipDur, FloatArray(0), 0.05f)
            .map { it.asrStartSec to it.asrEndSec }
    }

    /**
     * Merges nearby speech windows into <= 4.8s phrases and splits long continuous speech at the
     * quietest vocal-energy pause dip so SpeechRecognizer never slices mid-word while keeping
     * non-overlapping core display boundaries.
     */
    internal fun buildAsrPhraseSpecs(
        rawWindows: List<Pair<Float, Float>>,
        clipDur: Float,
        binDbs: FloatArray,
        binDurationSec: Float
    ): List<AsrPhraseSpec> {
        val base = rawWindows.ifEmpty {
            listOf(0f to clipDur)
        }
        val mergedCore = mutableListOf<Pair<Float, Float>>()
        for ((ws, we) in base) {
            val s = ws.coerceIn(0f, clipDur)
            val e = we.coerceIn(s, clipDur)
            if (mergedCore.isNotEmpty() && s - mergedCore.last().second <= 0.30f && (e - mergedCore.last().first) <= 4.8f) {
                mergedCore[mergedCore.lastIndex] = mergedCore.last().first to e
            } else {
                mergedCore.add(s to e)
            }
        }

        fun findBestSplitSec(s: Float, e: Float): Float {
            val mid = (s + e) * 0.5f
            if (binDbs.isEmpty() || binDurationSec <= 0.005f) return mid
            val searchStart = s + (e - s) * 0.30f
            val searchEnd = s + (e - s) * 0.70f
            val b0 = (searchStart / binDurationSec).toInt().coerceIn(0, binDbs.lastIndex)
            val b1 = (searchEnd / binDurationSec).toInt().coerceIn(b0, binDbs.lastIndex)
            var bestBin = (mid / binDurationSec).toInt().coerceIn(b0, b1)
            var bestScore = Float.MAX_VALUE
            for (b in b0..b1) {
                val left = binDbs[(b - 1).coerceAtLeast(0)]
                val cur = binDbs[b]
                val right = binDbs[(b + 1).coerceAtMost(binDbs.lastIndex)]
                val smoothedDb = (left + cur + right) / 3f
                val t = (b + 0.5f) * binDurationSec
                val distPenalty = abs(t - mid) * 1.2f
                val score = smoothedDb + distPenalty
                if (score < bestScore) {
                    bestScore = score
                    bestBin = b
                }
            }
            return ((bestBin + 0.5f) * binDurationSec).coerceIn(s + 1.0f, e - 1.0f)
        }

        val finalCore = mutableListOf<Pair<Float, Float>>()
        val queue = ArrayDeque(mergedCore)
        while (queue.isNotEmpty()) {
            val (s, e) = queue.removeFirst()
            if (e - s <= 4.8f) {
                finalCore.add(s to e)
            } else {
                val splitAt = findBestSplitSec(s, e)
                queue.addFirst(splitAt to e)
                queue.addFirst(s to splitAt)
            }
        }

        return finalCore.map { (cs, ce) ->
            AsrPhraseSpec(
                asrStartSec = (cs - 0.08f).coerceAtLeast(0f),
                asrEndSec = (ce + 0.08f).coerceAtMost(clipDur),
                coreStartSec = cs,
                coreEndSec = ce
            )
        }
    }
}
