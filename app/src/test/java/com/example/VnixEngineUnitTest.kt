package com.example

import com.example.data.ClipEntity
import com.example.data.VideoEntity
import com.example.engine.CaptionTools
import com.example.engine.CloudAiClipAdvisor
import com.example.engine.MotionTracker
import com.example.engine.SignalAnalyzer
import com.example.media.CaptionRenderer
import com.example.media.MediaProbe
import com.example.model.AiConnectionStatus
import com.example.model.AnalysisFocusMode
import com.example.model.CaptionFontOption
import com.example.model.CaptionPreset
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.CaptionStyleHelper
import com.example.model.CaptionWordTiming
import com.example.model.GeminiChatMessage
import com.example.model.GeminiClipContext
import com.example.model.SceneEvent
import com.example.model.SilenceInterval
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper
import com.example.model.StudioSettings
import com.example.model.TrackKeyframe
import com.example.model.VideoResolution
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VnixEngineUnitTest {

    @Test
    fun computeCropBox_landscapeProducesEven9x16Dimensions() {
        val box = MotionTracker.computeCropBox(srcW = 1920, srcH = 1080, zoom = 1.0f)
        assertEquals(0, box.cropWidth % 2)
        assertEquals(0, box.cropHeight % 2)
        assertEquals(1080, box.cropHeight)
        val ratio = box.cropWidth.toFloat() / box.cropHeight.toFloat()
        assertTrue(abs(ratio - (9f / 16f)) < 0.01f)
        assertTrue(box.maxX > 0)
        assertEquals(0, box.maxY)
    }

    @Test
    fun cropXYFromFocus_clampsWithinSourceBounds() {
        val box = MotionTracker.computeCropBox(srcW = 1280, srcH = 720, zoom = 1.5f)
        val (xLeft, yTop) = MotionTracker.cropXYFromFocus(1280, 720, box.cropWidth, box.cropHeight, 0.0f, 0.0f)
        assertEquals(0, xLeft)
        assertEquals(0, yTop)

        val (xRight, yBot) = MotionTracker.cropXYFromFocus(1280, 720, box.cropWidth, box.cropHeight, 1.0f, 1.0f)
        assertEquals(1280 - box.cropWidth, xRight)
        assertEquals(720 - box.cropHeight, yBot)
    }

    @Test
    fun smoothTrackPoints_limitsPanVelocityAndPreservesLength() {
        val raw = listOf(
            TrackKeyframe(0.0f, 0.1f, 0.5f, 0.2f),
            TrackKeyframe(0.25f, 0.9f, 0.5f, 0.8f),
            TrackKeyframe(0.50f, 0.9f, 0.5f, 0.6f),
            TrackKeyframe(0.75f, 0.2f, 0.5f, 0.5f)
        )
        val smoothed = MotionTracker.smoothTrackPoints(raw)
        assertEquals(raw.size, smoothed.size)
        for (i in 1 until smoothed.size) {
            val dx = abs(smoothed[i].focusX - smoothed[i - 1].focusX)
            assertTrue("Pan step exceeded velocity limit: $dx", dx <= 0.12f)
        }
        val (fxMid, _) = MotionTracker.interpolateTrackAt(smoothed, 0.375f)
        assertTrue(fxMid in 0.08f..0.92f)
    }

    @Test
    fun scoreCandidateWindows_ranksActiveMomentsAndSuppressesOverlap() {
        val dur = 60f
        val n = 60
        val rms = FloatArray(n) { -42f }
        val peak = FloatArray(n) { -35f }
        val silence = FloatArray(n) { 0.8f }
        val motion = FloatArray(n) { 0.1f }
        val scenes = FloatArray(n) { 0f }

        // High-activity peak 1 around 10..26s
        for (i in 10..25) {
            rms[i] = -12f
            peak[i] = -3f
            silence[i] = 0f
            motion[i] = 0.8f
        }
        scenes[12] = 2f

        // High-activity peak 2 around 40..55s
        for (i in 40..54) {
            rms[i] = -14f
            peak[i] = -5f
            silence[i] = 0f
            motion[i] = 0.7f
        }
        scenes[42] = 1f

        val clips = SignalAnalyzer.scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rms,
            peakSec = peak,
            silenceSec = silence,
            sceneBins = scenes,
            motionSec = motion,
            silenceIntervals = listOf(SilenceInterval(0f, 9.5f), SilenceInterval(26f, 39.5f)),
            sceneEvents = listOf(SceneEvent(12f, 0.8f), SceneEvent(42f, 0.7f)),
            rmsLow = -42f,
            rmsSpan = 30f,
            motHigh = 0.8f,
            hasAudio = true,
            targetDur = 15,
            maxClips = 5
        )

        assertTrue(clips.isNotEmpty())
        val bestClip = clips.maxBy { it.score }
        assertTrue("Expected top score >= 60, got ${bestClip.score}", bestClip.score >= 60)
        assertTrue(bestClip.startSec in 8f..20f || bestClip.startSec in 38f..48f)
        // Verify non-maximum suppression keeps clips distinct
        if (clips.size >= 2) {
            for (i in 1 until clips.size) {
                assertTrue(clips[i].startSec >= clips[i - 1].startSec)
                val overlap = (minOf(clips[i].endSec, clips[i - 1].endSec) - maxOf(clips[i].startSec, clips[i - 1].startSec)).coerceAtLeast(0f)
                val minLen = minOf(clips[i].endSec - clips[i].startSec, clips[i - 1].endSec - clips[i - 1].startSec)
                assertTrue(overlap / minLen <= 0.25f)
            }
        }
    }

    @Test
    fun splitLayout_clampsBoxesAndCoverCropMatchesStripAspect() {
        val srcW = 1920
        val srcH = 1080
        val outAspect = 9f / 16f
        val raw = SplitLayout(
            faceCx = 1.5f,
            faceCy = -0.5f,
            faceW = 0.30f,
            faceH = 0.45f,
            gameCx = -0.3f,
            gameCy = 1.4f,
            gameW = 0.80f,
            gameH = 0.70f,
            faceRatio = 0.80f,
            fitMode = SplitLayoutHelper.FIT_COVER
        )

        val clamped = SplitLayoutHelper.clampLayout(raw)
        assertEquals(0.55f, clamped.faceRatio, 0.0001f)
        assertEquals(0.30f, clamped.faceW, 0.0001f)
        assertEquals(0.45f, clamped.faceH, 0.0001f)

        val rawFace = SplitLayoutHelper.faceRect(clamped)
        val rawGame = SplitLayoutHelper.gameRect(clamped)
        assertTrue(rawFace.left >= -0.0001f && rawFace.right <= 1.0001f)
        assertTrue(rawFace.top >= -0.0001f && rawFace.bottom <= 1.0001f)
        assertTrue(rawGame.left >= -0.0001f && rawGame.right <= 1.0001f)
        assertTrue(rawGame.top >= -0.0001f && rawGame.bottom <= 1.0001f)

        // Cover mode crops inside the user's free box so output strip has zero stretching
        val fSample = SplitLayoutHelper.effectiveFaceSampleRect(clamped, srcW, srcH, outAspect)
        val gSample = SplitLayoutHelper.effectiveGameSampleRect(clamped, srcW, srcH, outAspect)

        val facePixelAspect = (fSample.width * srcW) / (fSample.height * srcH)
        val expectedFaceStripAspect = outAspect / clamped.faceRatio
        assertEquals(expectedFaceStripAspect, facePixelAspect, 0.02f)

        val gamePixelAspect = (gSample.width * srcW) / (gSample.height * srcH)
        val expectedGameStripAspect = outAspect / (1f - clamped.faceRatio)
        assertEquals(expectedGameStripAspect, gamePixelAspect, 0.02f)

        // Stretch mode preserves the exact raw box dimensions
        val stretched = clamped.copy(fitMode = SplitLayoutHelper.FIT_STRETCH)
        val fStretch = SplitLayoutHelper.effectiveFaceSampleRect(stretched, srcW, srcH, outAspect)
        assertEquals(rawFace.width, fStretch.width, 0.0001f)
        assertEquals(rawFace.height, fStretch.height, 0.0001f)
    }

    @Test
    fun splitLayout_defaultLayoutAndSerializationRoundTrip() {
        val json = Json { ignoreUnknownKeys = true }
        val defaults = SplitLayoutHelper.defaultLayout(1920, 1080)
        val fRect = SplitLayoutHelper.faceRect(defaults)
        val gRect = SplitLayoutHelper.gameRect(defaults)
        assertTrue(fRect.left >= 0f && fRect.right <= 1f && fRect.top >= 0f && fRect.bottom <= 1f)
        assertTrue(gRect.left >= 0f && gRect.right <= 1f && gRect.top >= 0f && gRect.bottom <= 1f)

        val original = SplitLayout(
            faceCx = 0.82f,
            faceCy = 0.25f,
            faceW = 0.28f,
            faceH = 0.34f,
            gameCx = 0.48f,
            gameCy = 0.52f,
            gameW = 0.46f,
            gameH = 0.90f,
            faceRatio = 0.42f,
            fitMode = SplitLayoutHelper.FIT_STRETCH
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<SplitLayout>(encoded)
        assertEquals(original, decoded)

        // Legacy JSON missing faceH/gameH/fitMode deserializes safely using defaults
        val legacyJson = """{"faceCx":0.2,"faceCy":0.2,"faceW":0.25,"gameCx":0.5,"gameCy":0.5,"gameW":0.6,"faceRatio":0.38}"""
        val legacyDecoded = json.decodeFromString<SplitLayout>(legacyJson)
        assertEquals(0.25f, legacyDecoded.faceW, 0.0001f)
        assertEquals(SplitLayoutHelper.FIT_COVER, legacyDecoded.fitMode)
    }

    @Test
    fun streamUrl_validationAndAdaptiveDetection() {
        assertTrue(MediaProbe.validateStreamUrl("https://cdn.example.com/live/stream.m3u8?token=abc").isSuccess)
        assertTrue(MediaProbe.validateStreamUrl("http://192.168.1.10:8080/vod.mp4").isSuccess)
        assertTrue(MediaProbe.validateStreamUrl("https://www.twitch.tv/live").isFailure)
        assertTrue(MediaProbe.validateStreamUrl("https://youtube.com/watch?v=12345").isFailure)
        assertTrue(MediaProbe.validateStreamUrl("ftp://example.com/video.mp4").isFailure)
        assertTrue(MediaProbe.validateStreamUrl("   ").isFailure)

        assertTrue(MediaProbe.isAdaptiveStreamUrl("https://cdn.example.com/master.m3u8?exp=99"))
        assertTrue(MediaProbe.isAdaptiveStreamUrl("https://cdn.example.com/manifest.mpd"))
        assertFalse(MediaProbe.isAdaptiveStreamUrl("https://cdn.example.com/replay.mp4"))
        assertTrue(MediaProbe.isRemoteStreamUrl("https://cdn.example.com/replay.mp4"))
        assertFalse(MediaProbe.isRemoteStreamUrl("content://media/external/video/media/42"))

        assertEquals("Live CS2", MediaProbe.inferStreamDisplayName("https://cdn.example.com/live.m3u8", "Live CS2"))
        assertTrue(MediaProbe.inferStreamDisplayName("https://cdn.example.com/stream/live.m3u8", null).contains("live.m3u8"))
    }

    @Test
    fun captionTools_parsesSrtAndAutoChunksScript() {
        val srt = """
            1
            00:00:10,500 --> 00:00:12,500
            Olha essa jogada

            2
            00:00:13,000 --> 00:00:15,500
            Foi absurdo demais
        """.trimIndent()
        val parsed = CaptionTools.parseSrtOrVtt(srt, clipStartSec = 10f, clipEndSec = 20f)
        assertEquals(2, parsed.size)
        assertEquals(0.5f, parsed[0].startSec, 0.05f)
        assertEquals(2.5f, parsed[0].endSec, 0.05f)
        assertEquals("Olha essa jogada", parsed[0].text)
        assertEquals(3.0f, parsed[1].startSec, 0.05f)

        val chunked = CaptionTools.autoChunkTextToSegments(
            rawText = "Um dois tres quatro cinco seis sete",
            clipDurationSec = 10f,
            speechWindows = listOf(1f to 4f, 5f to 9f),
            maxWordsPerChunk = 3
        )
        assertEquals(3, chunked.size)
        assertEquals(1.0f, chunked.first().startSec, 0.01f)
        assertEquals(9.0f, chunked.last().endSec, 0.01f)

        val tightSingle = CaptionTools.autoChunkTextToSegments(
            rawText = "Olha isso aqui",
            clipDurationSec = 5f,
            speechWindows = listOf(0.5f to 1.8f, 2.2f to 3.4f),
            maxWordsPerChunk = 4
        )
        assertEquals(1, tightSingle.size)
        assertEquals(0.5f, tightSingle.first().startSec, 0.01f)
        assertEquals(3.4f, tightSingle.first().endSec, 0.01f)

        // When background gameplay sits around -28 dB and speech peaks around -14 dB,
        // computeSpeechContrastDb lifts threshold above gameplay floor instead of staying at -34 dB.
        val gameAndSpeechDbs = FloatArray(100) { i -> if (i in 45..75) -14f else -28f }
        val gateDb = CaptionTools.computeSpeechContrastDb(gameAndSpeechDbs, userSilenceDb = -34)
        assertTrue("Expected gate above -28 dB gameplay floor, got $gateDb", gateDb > -26f && gateDb < -16f)

        // Energy-weighted chunking keeps short phrase snapped to strongest vocal burst rather than spanning pause
        val profile = FloatArray(70) { idx -> if (idx in 44..67) 0.45f else 0.06f }
        val snapped = CaptionTools.autoChunkTextToSegments(
            rawText = "Olha isso",
            clipDurationSec = 3.5f,
            speechWindows = listOf(0.0f to 1.2f, 2.2f to 3.4f),
            maxWordsPerChunk = 4,
            energyProfile = profile,
            energyBinSec = 0.05f
        )
        assertEquals(1, snapped.size)
        assertTrue("Expected single short phrase snapped to second louder window, got ${snapped[0].startSec}", snapped[0].startSec >= 2.1f)

        // Shout peaks (-3 dB) mixed with normal speech (-20 dB) and background (-32 dB) must keep normal speech above gate
        val shoutClipDbs = FloatArray(100) { i ->
            when {
                i in 65..72 -> -3f
                i in 20..64 -> -20f
                else -> -32f
            }
        }
        val shoutGate = CaptionTools.computeSpeechContrastDb(shoutClipDbs, userSilenceDb = -34)
        assertTrue("Gate $shoutGate should preserve normal -20 dB speech", shoutGate <= -21f)

        // Long continuous phrase splits at the quietest vocal dip inside [30%..70%]
        val dipBins = FloatArray(200) { i -> if (i in 88..94) -30f else -14f } // dip at ~4.55s
        val specs = CaptionTools.buildAsrPhraseSpecs(
            rawWindows = listOf(0.5f to 8.5f),
            clipDur = 10f,
            binDbs = dipBins,
            binDurationSec = 0.05f
        )
        assertEquals(2, specs.size)
        assertTrue("Split ${specs[0].coreEndSec} should land near quiet dip ~4.55s", specs[0].coreEndSec in 4.2f..4.9f)
        assertEquals(specs[0].coreEndSec, specs[1].coreStartSec, 0.001f)
    }

    @Test
    fun captionRenderer_resolvesKaraokeWordAndClampsStyle() {
        val style = CaptionStyleHelper.clampStyle(
            CaptionPreset.VIRAL_NEON.style.copy(fontSizeSp = 200f, positionY = 2f)
        )
        assertEquals(76f, style.fontSizeSp, 0.01f)
        assertEquals(0.92f, style.positionY, 0.01f)
        assertEquals(CaptionFontOption.MONTSERRAT.id, style.fontId)

        val topClamped = CaptionStyleHelper.clampStyle(style.copy(positionY = 0.01f))
        assertEquals(0.08f, topClamped.positionY, 0.01f)

        val segs = listOf(
            CaptionSegment("1", startSec = 1.0f, endSec = 4.0f, text = "Primeira Segunda Terceira")
        )
        assertEquals(null, CaptionRenderer.resolveActiveState(segs, 0.5f, style))
        // When paused in a gap or at 0.0s, resolvePreviewState keeps caption visible for editing
        val pausedFallback = CaptionRenderer.resolvePreviewState(segs, 0.5f, topClamped, isPlaying = false)
        assertEquals(0, pausedFallback?.segmentIndex)
        assertEquals(null, CaptionRenderer.resolvePreviewState(segs, 0.5f, topClamped, isPlaying = true))

        val early = CaptionRenderer.resolveActiveState(segs, 1.2f, style)
        assertEquals(0, early?.activeWordIndex)
        val mid = CaptionRenderer.resolveActiveState(segs, 2.5f, style)
        assertEquals(1, mid?.activeWordIndex)
        val late = CaptionRenderer.resolveActiveState(segs, 3.8f, style)
        assertEquals(2, late?.activeWordIndex)

        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(style)
        val decoded = json.decodeFromString<CaptionStyle>(encoded)
        assertEquals(style, decoded)
    }

    @Test
    fun captionTools_emptySlotsNeverRenderAndAsrPhraseRangesMergeSplit() {
        val slots = CaptionTools.buildSpeechSlots(
            speechWindows = listOf(0.5f to 2.0f, 3.0f to 5.0f),
            clipDurationSec = 6.0f
        )
        assertEquals(2, slots.size)
        assertTrue(slots.all { it.text.isEmpty() })
        val enabledStyle = CaptionPreset.VIRAL_NEON.style.copy(enabled = true)
        assertEquals(null, CaptionRenderer.resolveActiveState(slots, 1.0f, enabledStyle))

        val ranges = CaptionTools.buildAsrPhraseRanges(
            rawWindows = listOf(0.2f to 1.5f, 1.8f to 3.4f, 5.0f to 19.0f),
            clipDur = 20.0f
        )
        assertTrue(ranges.size >= 4)
        // First two close windows merged (~0.05..3.55)
        assertTrue(ranges.first().second - ranges.first().first <= 6.5f)
        // Every chunk is bounded <= 6.55s
        assertTrue(ranges.all { (s, e) -> e - s <= 6.55f && s >= 0f && e <= 20.0f })
    }

    @Test
    fun scoreCandidateWindows_exactDurationEnforces30SecondsAnd540pPresetResolves() {
        val dur = 120f
        val n = 120
        val rms = FloatArray(n) { -42f }
        val peak = FloatArray(n) { -34f }
        val silence = FloatArray(n) { 0.8f }
        val motion = FloatArray(n) { 0.1f }
        val scenes = FloatArray(n) { 0f }

        for (i in 10..42) {
            rms[i] = -10f
            peak[i] = -2f
            silence[i] = 0f
            motion[i] = 0.85f
        }
        for (i in 65..98) {
            rms[i] = -12f
            peak[i] = -4f
            silence[i] = 0f
            motion[i] = 0.75f
        }

        val exactClips = SignalAnalyzer.scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rms,
            peakSec = peak,
            silenceSec = silence,
            sceneBins = scenes,
            motionSec = motion,
            silenceIntervals = listOf(SilenceInterval(0f, 9.2f), SilenceInterval(40.8f, 64.0f)),
            sceneEvents = listOf(SceneEvent(10.5f, 0.9f), SceneEvent(66.0f, 0.8f)),
            rmsLow = -42f,
            rmsSpan = 32f,
            motHigh = 0.85f,
            hasAudio = true,
            targetDur = 30,
            maxClips = 4,
            exactDuration = true
        )

        assertTrue(exactClips.isNotEmpty())
        exactClips.forEach { clip ->
            val len = clip.endSec - clip.startSec
            assertEquals("Expected exact 30.0s clip, got $len", 30.0f, len, 0.05f)
        }

        val res540 = VideoResolution.fromId("540x960")
        assertEquals(VideoResolution.SD_540, res540)
        assertEquals(540, res540.width)
        assertEquals(960, res540.height)
    }

    @Test
    fun scoreCandidateWindows_speechFocusPrefersStrongOpeningHook() {
        val dur = 80f
        val n = 80
        val rms = FloatArray(n) { -44f }
        val peak = FloatArray(n) { -38f }
        val silence = FloatArray(n) { 0.85f }
        val motion = FloatArray(n) { 0.15f }
        val scenes = FloatArray(n) { 0f }

        // Window B (dead-air intro then loud late): 10..30s
        for (i in 18..30) {
            rms[i] = -12f
            peak[i] = -3f
            silence[i] = 0f
            motion[i] = 0.3f
        }

        // Window A (immediate crisp speech hook + steady dialogue): 45..65s
        for (i in 45..65) {
            rms[i] = -11f
            peak[i] = -2f
            silence[i] = 0f
            motion[i] = 0.45f
        }
        scenes[45] = 1f

        val clips = SignalAnalyzer.scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rms,
            peakSec = peak,
            silenceSec = silence,
            sceneBins = scenes,
            motionSec = motion,
            silenceIntervals = listOf(SilenceInterval(0f, 17.5f), SilenceInterval(31f, 44.5f)),
            sceneEvents = listOf(SceneEvent(45f, 0.8f)),
            rmsLow = -44f,
            rmsSpan = 33f,
            motHigh = 0.5f,
            hasAudio = true,
            targetDur = 20,
            maxClips = 3,
            exactDuration = true,
            focusMode = AnalysisFocusMode.SPEECH
        )

        assertTrue(clips.isNotEmpty())
        val top = clips.maxBy { it.score }
        assertTrue("Expected top clip around 43..47s hook, got ${top.startSec}", top.startSec in 42f..48f)
        assertEquals(20.0f, top.endSec - top.startSec, 0.1f)
    }

    @Test
    fun adaptiveSilenceDbAndQuietStreamScoring_producesConsistentStandoutScores() {
        val dur = 75f
        val n = 75
        // Quiet mic / low-gain stream: noise floor ~ -52 dB, speech ~ -33..-26 dB, user threshold at -30 dB
        val rms = FloatArray(n) { -52f }
        val peak = FloatArray(n) { -46f }
        val motion = FloatArray(n) { 0.12f }
        val scenes = FloatArray(n) { 0f }

        for (i in 15..46) {
            rms[i] = if (i % 4 == 0) -27f else -33f
            peak[i] = if (i % 4 == 0) -16f else -22f
            motion[i] = 0.65f
        }
        scenes[16] = 1f

        val adaptiveDb = SignalAnalyzer.computeAdaptiveSilenceDb(rms, userSilenceDb = -30)
        assertTrue("Adaptive silence threshold ($adaptiveDb) should sit below quiet speech (-33 dB)", adaptiveDb < -33.5f)

        val silence = FloatArray(n) { b -> if (rms[b] < adaptiveDb) 1f else 0f }
        val sortedRms = rms.sorted()
        val rmsLow = sortedRms[(sortedRms.size * 0.15f).toInt()]
        val rmsHigh = sortedRms[(sortedRms.size * 0.92f).toInt()]
        val rmsSpan = maxOf(4.5f, rmsHigh - rmsLow)

        val clips = SignalAnalyzer.scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rms,
            peakSec = peak,
            silenceSec = silence,
            sceneBins = scenes,
            motionSec = motion,
            silenceIntervals = listOf(SilenceInterval(0f, 15f), SilenceInterval(47f, 75f)),
            sceneEvents = listOf(SceneEvent(16f, 0.7f)),
            rmsLow = rmsLow,
            rmsSpan = rmsSpan,
            motHigh = 0.65f,
            hasAudio = true,
            targetDur = 30,
            maxClips = 3,
            exactDuration = true
        )

        assertTrue(clips.isNotEmpty())
        val top = clips.maxBy { it.score }
        assertTrue("Quiet standout clip should score >= 65/100 after self-calibration, got ${top.score}", top.score >= 65)
        assertTrue(top.indicators.activeAudioPct >= 80)
    }

    @Test
    fun deadAudioFallback_usesVisualMotionAndScenes() {
        val dur = 50f
        val n = 50
        val rms = FloatArray(n) { -60f }
        val peak = FloatArray(n) { -60f }
        val silence = FloatArray(n) { 0f }
        val motion = FloatArray(n) { 0.05f }
        val scenes = FloatArray(n) { 0f }

        for (i in 15..34) {
            motion[i] = 0.85f
        }
        scenes[17] = 2f

        val clips = SignalAnalyzer.scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rms,
            peakSec = peak,
            silenceSec = silence,
            sceneBins = scenes,
            motionSec = motion,
            silenceIntervals = emptyList(),
            sceneEvents = listOf(SceneEvent(17f, 0.9f)),
            rmsLow = -60f,
            rmsSpan = 4.5f,
            motHigh = 0.85f,
            hasAudio = false,
            targetDur = 20,
            maxClips = 3,
            exactDuration = true
        )

        assertTrue(clips.isNotEmpty())
        val top = clips.maxBy { it.score }
        assertTrue("Expected visual-only standout clip >= 60/100, got ${top.score}", top.score >= 60)
        assertTrue(top.startSec in 12f..20f)
    }

    @Test
    fun scoreCandidateWindows_prefersScreamAndBodyMovementOverFlatMonotone() {
        val dur = 95f
        val n = 95
        val rms = FloatArray(n) { -24f }
        val peak = FloatArray(n) { -18f }
        val silence = FloatArray(n) { 0f }
        val motion = FloatArray(n) { 0.12f }
        val scenes = FloatArray(n) { 0f }

        // Flat monotone section 8..38s
        for (i in 8..38) {
            rms[i] = -21f
            peak[i] = -15f
            motion[i] = 0.14f
        }

        // Scream ("grito") + heavy body movement burst at 60..64s inside 52..82s segment
        for (i in 60..64) {
            rms[i] = -8f
            peak[i] = -1f
            motion[i] = 0.92f
        }
        scenes[61] = 1f

        val sortedRms = rms.sorted()
        val rmsLow = sortedRms[(sortedRms.size * 0.15f).toInt()]
        val rmsHigh = sortedRms[(sortedRms.size * 0.92f).toInt()]

        val clips = SignalAnalyzer.scoreCandidateWindows(
            durationSec = dur,
            rmsSec = rms,
            peakSec = peak,
            silenceSec = silence,
            sceneBins = scenes,
            motionSec = motion,
            silenceIntervals = emptyList(),
            sceneEvents = listOf(SceneEvent(61f, 0.8f)),
            rmsLow = rmsLow,
            rmsSpan = maxOf(4.5f, rmsHigh - rmsLow),
            motHigh = 0.92f,
            hasAudio = true,
            targetDur = 30,
            maxClips = 2,
            exactDuration = true,
            focusMode = AnalysisFocusMode.BALANCED
        )

        assertTrue(clips.isNotEmpty())
        val top = clips.maxBy { it.score }
        // Top clip must capture the 60..64s scream & body-movement climax
        assertTrue(
            "Expected top clip [${top.startSec}..${top.endSec}] to cover scream at 60..64s",
            top.startSec <= 60f && top.endSec >= 64f
        )
        assertTrue("Expected standout score >= 65, got ${top.score}", top.score >= 65)
        assertTrue(
            "Expected scream or body motion explanation, got: ${top.reason}",
            top.reason.contains("grito", ignoreCase = true) || top.reason.contains("movimenta", ignoreCase = true)
        )
    }

    @Test
    fun splitLayout_proportionalScaleAndRatioPreserveZeroDistortion() {
        val outAspect = 9f / 16f
        val resolutions = listOf(1920 to 1080, 1080 to 1920, 1280 to 960)
        for ((srcW, srcH) in resolutions) {
            var layout = SplitLayoutHelper.defaultLayout(srcW, srcH)
            for (scale in listOf(0.15f, 0.45f, 0.85f, 1.0f)) {
                layout = SplitLayoutHelper.withProportionalBoxScale(layout, isFace = true, scale = scale, srcW = srcW, srcH = srcH)
                layout = SplitLayoutHelper.withProportionalBoxScale(layout, isFace = false, scale = scale, srcW = srcW, srcH = srcH)

                val fRaw = SplitLayoutHelper.faceRect(layout)
                val fEff = SplitLayoutHelper.effectiveFaceSampleRect(layout, srcW, srcH, outAspect)
                assertEquals(fRaw.width, fEff.width, 0.002f)
                assertEquals(fRaw.height, fEff.height, 0.002f)

                val fPixelAspect = (fEff.width * srcW) / (fEff.height * srcH)
                assertEquals(outAspect / layout.faceRatio, fPixelAspect, 0.02f)

                val gRaw = SplitLayoutHelper.gameRect(layout)
                val gEff = SplitLayoutHelper.effectiveGameSampleRect(layout, srcW, srcH, outAspect)
                assertEquals(gRaw.width, gEff.width, 0.002f)
                assertEquals(gRaw.height, gEff.height, 0.002f)

                val gPixelAspect = (gEff.width * srcW) / (gEff.height * srcH)
                assertEquals(outAspect / (1f - layout.faceRatio), gPixelAspect, 0.02f)
            }

            val ratioUpdated = SplitLayoutHelper.withFaceRatioPreservingAspect(layout, 0.50f, srcW, srcH, outAspect)
            val fAfter = SplitLayoutHelper.effectiveFaceSampleRect(ratioUpdated, srcW, srcH, outAspect)
            val gAfter = SplitLayoutHelper.effectiveGameSampleRect(ratioUpdated, srcW, srcH, outAspect)
            assertEquals(outAspect / 0.50f, (fAfter.width * srcW) / (fAfter.height * srcH), 0.02f)
            assertEquals(outAspect / 0.50f, (gAfter.width * srcW) / (gAfter.height * srcH), 0.02f)
        }
    }

    @Test
    fun captionTools_encodesValid16kMonoWavHeader() {
        val pcm = ByteArray(1600) { i -> (i % 127).toByte() }
        val wav = CaptionTools.encodePcm16kMonoToWavBytes(pcm, sampleRate = 16000)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        val sampleRateLe = (wav[24].toInt() and 0xFF) or
            ((wav[25].toInt() and 0xFF) shl 8) or
            ((wav[26].toInt() and 0xFF) shl 16) or
            ((wav[27].toInt() and 0xFF) shl 24)
        assertEquals(16000, sampleRateLe)
        val dataSizeLe = (wav[40].toInt() and 0xFF) or
            ((wav[41].toInt() and 0xFF) shl 8) or
            ((wav[42].toInt() and 0xFF) shl 16) or
            ((wav[43].toInt() and 0xFF) shl 24)
        assertEquals(pcm.size, dataSizeLe)
        assertEquals(pcm[42], wav[44 + 42])
    }

    @Test
    fun cloudAiSeparation_whisperModelsAndGeminiConversationContext() {
        val modelsPayload = """
            {
              "data": [
                {"id": "llama-3.1-8b-instant"},
                {"id": "whisper-large-v3"},
                {"id": "playai-tts"},
                {"id": "whisper-large-v3-turbo"}
              ]
            }
        """.trimIndent()
        val chosenWhisper = CloudAiClipAdvisor.pickPreferredGroqWhisperModelsFromJson(modelsPayload)
        assertEquals(listOf("whisper-large-v3-turbo", "whisper-large-v3"), chosenWhisper)

        val geminiModelsPayload = """
            {
              "models": [
                {"name": "models/text-embedding-004", "supportedGenerationMethods": ["embedContent"]},
                {"name": "models/gemini-2.5-flash", "supportedGenerationMethods": ["generateContent"]},
                {"name": "models/gemini-3.5-flash-lite", "supportedGenerationMethods": ["generateContent"]},
                {"name": "models/gemini-2.5-flash-preview-tts", "supportedGenerationMethods": ["generateContent"]}
              ]
            }
        """.trimIndent()
        val chosenGemini = CloudAiClipAdvisor.pickGeminiModelsFromJson(geminiModelsPayload)
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-2.5-flash"), chosenGemini.take(2))
        assertFalse(chosenGemini.any { it.contains("embedding") || it.contains("tts") })

        val video = VideoEntity(
            id = "vid_1",
            name = "live_domingo.mp4",
            uriString = "file:///tmp/live.mp4",
            source = "local",
            width = 1920,
            height = 1080,
            rotation = 0,
            fps = 30f,
            durationSec = 180f,
            sizeBytes = 1024L,
            hasAudio = true,
            thumbPath = null
        )
        val clip = ClipEntity(
            id = "clip_1",
            videoId = "vid_1",
            title = "Clipe 1",
            origin = "auto",
            startSec = 10f,
            endSec = 25f
        )
        val captions = listOf(
            CaptionSegment("c1", 1.2f, 3.0f, "Mano do céu que jogada!"),
            CaptionSegment("c2", 3.1f, 5.2f, "Não acredito que funcionou.")
        )
        val context = GeminiClipContext(
            streamerName = "ElGato",
            contentType = "Humor",
            extraContext = "Rindo após erro no final da partida"
        )
        val sysText = CloudAiClipAdvisor.buildGeminiSystemContextText(video, clip, captions, context)
        assertTrue(sysText.contains("NÃO recebeu nem assistiu aos frames ou imagens do vídeo"))
        assertTrue(sysText.contains("ElGato"))
        assertTrue(sysText.contains("Humor"))
        assertTrue(sysText.contains("Mano do céu que jogada!"))

        val emptySysText = CloudAiClipAdvisor.buildGeminiSystemContextText(video, clip, emptyList(), GeminiClipContext())
        assertTrue(emptySysText.contains("Ainda não há legendas transcritas neste clipe"))

        val history = listOf(
            GeminiChatMessage("u1", "user", "Crie 3 títulos para YouTube Shorts"),
            GeminiChatMessage("m1", "model", "1. \"JOGADA ABSURDA DO ELGATO!\"")
        )
        val bodyJson = CloudAiClipAdvisor.buildGeminiConversationBody(
            video = video,
            clip = clip,
            clipCaptions = captions,
            context = context,
            chatHistory = history,
            userPrompt = "Deixe mais engraçado",
            includeSystemInstruction = true
        )
        assertTrue(bodyJson.contains("systemInstruction"))
        assertTrue(bodyJson.contains("Deixe mais engraçado"))
        assertTrue(bodyJson.contains("JOGADA ABSURDA DO ELGATO!"))

        val reply = """
            Aqui estão opções ligadas ao clipe:
            1. "ELE ACHOU QUE TINHA PERDIDO E DEU CERTO!"
            2. "A REAÇÃO DO ELGATO NO FINAL FOI INSANA"
            3. https://example.com/ignorar
            #shorts #elgato
        """.trimIndent()
        val titles = CloudAiClipAdvisor.extractSuggestedTitlesFromReply(reply)
        assertEquals(
            listOf(
                "ELE ACHOU QUE TINHA PERDIDO E DEU CERTO!",
                "A REAÇÃO DO ELGATO NO FINAL FOI INSANA"
            ),
            titles
        )
    }

    @Test
    fun cloudAiTelemetry_parsesRealUsageHeadersAndRateLimits() {
        val groqBody = """
            {"usage":{"prompt_tokens":412,"completion_tokens":138,"total_tokens":550}}
        """.trimIndent()
        val groqUsage = CloudAiClipAdvisor.parseGroqTokenUsage(groqBody)
        assertEquals(412, groqUsage.promptTokens)
        assertEquals(138, groqUsage.completionTokens)
        assertEquals(550, groqUsage.totalTokens)

        val geminiBody = """
            {"usageMetadata":{"promptTokenCount":320,"candidatesTokenCount":140,"totalTokenCount":460}}
        """.trimIndent()
        val geminiUsage = CloudAiClipAdvisor.parseGeminiTokenUsage(geminiBody)
        assertEquals(320, geminiUsage.promptTokens)
        assertEquals(140, geminiUsage.completionTokens)
        assertEquals(460, geminiUsage.totalTokens)

        val groqHeaders = mapOf(
            "x-ratelimit-limit-requests" to "1000",
            "x-ratelimit-remaining-requests" to "985",
            "x-ratelimit-reset-requests" to "2h14m3.2s",
            "x-ratelimit-limit-tokens" to "12000",
            "x-ratelimit-remaining-tokens" to "11450",
            "x-ratelimit-reset-tokens" to "4.5s"
        )
        val groqTel = CloudAiClipAdvisor.buildGroqTelemetryFromHeaders(
            headers = groqHeaders,
            status = AiConnectionStatus.CONNECTED,
            nowMs = 1000L,
            latencyMs = 240L,
            activeModel = "whisper-large-v3-turbo",
            availableModelsCount = 2,
            lastError = null,
            httpCode = 200
        )
        assertTrue(groqTel.quotaHeadersAvailable)
        assertEquals(1000, groqTel.limitRequests)
        assertEquals(985, groqTel.remainingRequests)
        assertEquals(12000, groqTel.limitTokens)
        assertEquals(11450, groqTel.remainingTokens)
        assertEquals("2h 14m", CloudAiClipAdvisor.formatRateLimitResetPt(groqTel.resetRequestsRaw))
        assertEquals("5s", CloudAiClipAdvisor.formatRateLimitResetPt(groqTel.resetTokensRaw))
    }

    @Test
    fun captionRhythm_trimShiftNudgeAndRealignPreserveSync() {
        val original = listOf(
            CaptionSegment("a", startSec = 1.0f, endSec = 3.0f, text = "Primeira frase"),
            CaptionSegment("b", startSec = 4.0f, endSec = 6.5f, text = "Segunda frase"),
            CaptionSegment("c", startSec = 8.0f, endSec = 9.5f, text = "Terceira frase")
        )

        // Moving trim start from 10s -> 12s shifts clip-relative timestamps by -2s and drops out-of-window segs
        val shiftedForward = CaptionStyleHelper.shiftSegmentsForStartChange(
            segments = original,
            oldStartSec = 10f,
            newStartSec = 12f,
            newClipDurationSec = 6f
        )
        assertEquals(2, shiftedForward.size)
        assertEquals(0.0f, shiftedForward[0].startSec, 0.01f)
        assertEquals(1.0f, shiftedForward[0].endSec, 0.01f)
        assertEquals(2.0f, shiftedForward[1].startSec, 0.01f)
        assertEquals(4.5f, shiftedForward[1].endSec, 0.01f)

        // Shortening clip drops out-of-bounds trailing segments cleanly instead of squashing into final 0.2s
        val clampedShort = CaptionStyleHelper.clampSegments(original, maxDurationSec = 5.0f)
        assertEquals(2, clampedShort.size)
        assertEquals("a", clampedShort[0].id)
        assertEquals(5.0f, clampedShort[1].endSec, 0.01f)

        // Nudge preserves durations and strictly prevents neighbor overlap
        val packed = listOf(
            CaptionSegment("1", startSec = 0.05f, endSec = 1.05f, text = "Um"),
            CaptionSegment("2", startSec = 1.05f, endSec = 2.05f, text = "Dois")
        )
        val nudgedBack = CaptionStyleHelper.nudgeSegments(packed, deltaSec = -0.20f, clipDurationSec = 4f)
        assertEquals(0.0f, nudgedBack[0].startSec, 0.01f)
        assertEquals(1.0f, nudgedBack[0].endSec, 0.01f)
        assertTrue(nudgedBack[1].startSec >= nudgedBack[0].endSec - 0.001f)
        assertEquals(1.0f, nudgedBack[1].endSec - nudgedBack[1].startSec, 0.01f)

        // Realign preserves IDs & texts while snapping timestamps onto vocal energy bursts
        val energy = FloatArray(100) { idx ->
            when {
                idx in 20..44 -> 0.85f // 1.0..2.25s
                idx in 60..89 -> 0.90f // 3.0..4.50s
                else -> 0.02f
            }
        }
        val realigned = CaptionTools.realignSegmentsToSpeech(
            segments = listOf(
                CaptionSegment("id1", 0.0f, 0.8f, "Fala um"),
                CaptionSegment("id2", 0.8f, 1.6f, "Fala dois")
            ),
            clipDurationSec = 5.0f,
            speechWindows = listOf(1.0f to 2.25f, 3.0f to 4.5f),
            energyProfile = energy,
            energyBinSec = 0.05f
        )
        assertEquals(2, realigned.size)
        assertEquals("id1", realigned[0].id)
        assertEquals("Fala um", realigned[0].text)
        assertEquals("id2", realigned[1].id)
        assertEquals("Fala dois", realigned[1].text)
        assertTrue("First segment should snap to >= 0.95s burst, got ${realigned[0].startSec}", realigned[0].startSec >= 0.95f)
        assertTrue("Second segment should snap to second burst (~3.0s), got ${realigned[1].startSec}", realigned[1].startSec >= 2.95f)

        // Exact boundary transition & negative pre-roll guard in CaptionRenderer
        val style = CaptionPreset.VIRAL_NEON.style.copy(enabled = true)
        val touching = listOf(
            CaptionSegment("s1", 1.0f, 2.0f, "Primeiro"),
            CaptionSegment("s_blank", 2.0f, 2.5f, "   "),
            CaptionSegment("s2", 2.0f, 3.5f, "Segundo")
        )
        assertEquals(null, CaptionRenderer.resolveActiveState(touching, -0.25f, style))
        val atBoundary = CaptionRenderer.resolveActiveState(touching, 2.0f, style)
        assertEquals("s2", atBoundary?.segment?.id)
    }

    @Test
    fun captionWhisperWordTimingAndContrastGate_preventDelayOnSoftNarratorSpeech() {
        // Narrated Shorts profile: 12% pauses around -33 dB, soft voice at -28..-25 dB, loud voice at -18 dB
        // Must NOT lift gate above -28 dB (which previously dropped soft voice phrases)
        val narratedDbs = FloatArray(100) { i ->
            when {
                i < 12 -> -33f
                i < 55 -> -25f
                else -> -18f
            }
        }
        val gate = CaptionTools.computeSpeechContrastDb(narratedDbs, userSilenceDb = -34)
        assertTrue("Gate $gate must keep -28 dB soft narrator voices active", gate <= -30f)

        // Loudness variation must NOT warp time: two equal-weight phrases across a 4s continuous window
        // split evenly around 2.0s even when the second half is 3x louder in energy
        val skewedEnergy = FloatArray(80) { i -> if (i < 40) 0.40f else 1.35f }
        val nonWarped = CaptionTools.autoChunkTextToSegments(
            rawText = "Casa azul bola verde",
            clipDurationSec = 4.0f,
            speechWindows = listOf(0f to 4.0f),
            maxWordsPerChunk = 2,
            energyProfile = skewedEnergy,
            energyBinSec = 0.05f
        )
        assertEquals(2, nonWarped.size)
        assertTrue("Split ${nonWarped[0].endSec} should stay near ~2.0s instead of warping late", nonWarped[0].endSec in 1.75f..2.25f)

        // Groq Whisper verbose_json word-level timestamps group cleanly at pauses & punctuation and drive exact karaoke
        val whisperJson = """
            {
              "text": "Ele comprou a Anthropic! E o mercado parou.",
              "words": [
                {"word": "Ele", "start": 1.00, "end": 1.20},
                {"word": "comprou", "start": 1.22, "end": 1.55},
                {"word": "a", "start": 1.56, "end": 1.62},
                {"word": "Anthropic!", "start": 1.64, "end": 2.15},
                {"word": "E", "start": 2.60, "end": 2.70},
                {"word": "o", "start": 2.72, "end": 2.80},
                {"word": "mercado", "start": 2.82, "end": 3.25},
                {"word": "parou.", "start": 3.27, "end": 3.70}
              ]
            }
        """.trimIndent()
        val (segs, wordCount) = CloudAiClipAdvisor.parseGroqWhisperVerboseJson(
            rawJson = whisperJson,
            clipDurationSec = 5.0f,
            maxWordsPerChunk = 4
        )
        assertEquals(8, wordCount)
        assertEquals(2, segs.size)
        assertEquals("Ele comprou a Anthropic!", segs[0].text)
        assertEquals("E o mercado parou.", segs[1].text)
        assertEquals(4, segs[0].wordTimings.size)
        assertEquals(1.00f, segs[0].startSec, 0.005f)
        assertEquals(2.60f, segs[1].startSec, 0.005f)

        val style = CaptionPreset.VIRAL_NEON.style.copy(enabled = true, karaokeHighlight = true)
        val atAnthropic = CaptionRenderer.resolveActiveState(segs, 1.70f, style)
        assertEquals(3, atAnthropic?.activeWordIndex)
        val atMercado = CaptionRenderer.resolveActiveState(segs, 2.90f, style)
        assertEquals(2, atMercado?.activeWordIndex)
    }

    @Test
    fun captionSyncOffset_karaokeBoundaries_andWhisperHallucinationFilter() {
        val clampedHigh = CaptionStyleHelper.clampStyle(CaptionStyle(syncOffsetMs = 2400))
        val clampedLow = CaptionStyleHelper.clampStyle(CaptionStyle(syncOffsetMs = -2400))
        assertEquals(1000, clampedHigh.syncOffsetMs)
        assertEquals(-1000, clampedLow.syncOffsetMs)

        val segs = listOf(
            CaptionSegment(
                id = "w1",
                startSec = 1.00f,
                endSec = 2.20f,
                text = "Olha isso agora",
                wordTimings = listOf(
                    CaptionWordTiming("Olha", 1.20f, 1.45f),
                    CaptionWordTiming("isso", 1.50f, 1.75f),
                    CaptionWordTiming("agora", 1.80f, 2.05f)
                )
            )
        )
        val baseStyle = CaptionPreset.VIRAL_NEON.style.copy(enabled = true, karaokeHighlight = true, syncOffsetMs = 0)

        // Before first word starts -> activeWordIndex must be -1 (not stuck on word 0)
        val beforeFirstWord = CaptionRenderer.resolveActiveState(segs, 1.05f, baseStyle)
        assertEquals(-1, beforeFirstWord?.activeWordIndex)
        // During second word
        val onSecondWord = CaptionRenderer.resolveActiveState(segs, 1.60f, baseStyle)
        assertEquals(1, onSecondWord?.activeWordIndex)
        // After last word end + 0.12s -> -1
        val afterLastWord = CaptionRenderer.resolveActiveState(segs, 2.19f, baseStyle)
        assertEquals(-1, afterLastWord?.activeWordIndex)

        // Positive syncOffsetMs (+300 ms) shifts caption appearance 0.30s later -> [1.30, 2.50)
        val delayedStyle = baseStyle.copy(syncOffsetMs = 300)
        assertNull(CaptionRenderer.resolveActiveState(segs, 1.15f, delayedStyle))
        val activeDelayed = CaptionRenderer.resolveActiveState(segs, 2.35f, delayedStyle)
        assertEquals("w1", activeDelayed?.segment?.id)

        // Negative syncOffsetMs (-300 ms) shifts caption appearance 0.30s earlier -> [0.70, 1.90)
        val earlierStyle = baseStyle.copy(syncOffsetMs = -300)
        val activeEarlier = CaptionRenderer.resolveActiveState(segs, 0.80f, earlierStyle)
        assertEquals("w1", activeEarlier?.segment?.id)
        assertNull(CaptionRenderer.resolveActiveState(segs, 2.00f, earlierStyle))

        // Silence hallucination & consecutive duplicate word collapse in Whisper JSON
        val noisyWhisper = """
            {
              "segments": [
                {"start": 0.0, "end": 1.2, "text": "Legendas pela comunidade Amara.org", "no_speech_prob": 0.92, "avg_logprob": -1.3},
                {"start": 2.0, "end": 3.1, "text": "Salve galera!", "no_speech_prob": 0.05, "avg_logprob": -0.2}
              ],
              "words": [
                {"word": "Legendas", "start": 0.10, "end": 0.40},
                {"word": "pela", "start": 0.42, "end": 0.65},
                {"word": "Salve", "start": 2.00, "end": 2.25},
                {"word": "Salve", "start": 2.04, "end": 2.26},
                {"word": "galera!", "start": 2.45, "end": 2.95}
              ]
            }
        """.trimIndent()
        val (cleanSegs, _) = CloudAiClipAdvisor.parseGroqWhisperVerboseJson(
            rawJson = noisyWhisper,
            clipDurationSec = 4.0f,
            maxWordsPerChunk = 4
        )
        assertEquals(1, cleanSegs.size)
        assertEquals("Salve galera!", cleanSegs[0].text)
        assertEquals(2.00f, cleanSegs[0].startSec, 0.005f)
    }
}
