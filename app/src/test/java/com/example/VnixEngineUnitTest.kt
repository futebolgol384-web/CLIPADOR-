package com.example

import com.example.engine.MotionTracker
import com.example.engine.SignalAnalyzer
import com.example.model.SceneEvent
import com.example.model.SilenceInterval
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper
import com.example.model.TrackKeyframe
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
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
    fun splitLayout_locksAspectRatioAndClampsWithinFrame() {
        val srcW = 1920
        val srcH = 1080
        val outAspect = 9f / 16f
        val raw = SplitLayout(
            faceCx = 1.5f,
            faceCy = -0.5f,
            faceW = 0.99f,
            gameCx = -0.3f,
            gameCy = 1.4f,
            gameW = 0.99f,
            faceRatio = 0.80f
        )

        val clamped = SplitLayoutHelper.clampLayout(raw, srcW, srcH, outAspect)
        assertEquals(0.55f, clamped.faceRatio, 0.0001f)

        val fRect = SplitLayoutHelper.faceRect(clamped, srcW, srcH, outAspect)
        val gRect = SplitLayoutHelper.gameRect(clamped, srcW, srcH, outAspect)

        // Boxes stay strictly inside [0..1]
        assertTrue(fRect.left >= -0.0001f && fRect.right <= 1.0001f)
        assertTrue(fRect.top >= -0.0001f && fRect.bottom <= 1.0001f)
        assertTrue(gRect.left >= -0.0001f && gRect.right <= 1.0001f)
        assertTrue(gRect.top >= -0.0001f && gRect.bottom <= 1.0001f)

        // Pixel aspect ratio of each box matches its output strip aspect ratio (no stretching)
        val faceBoxPixelAspect = (fRect.width * srcW) / (fRect.height * srcH)
        val expectedFaceStripAspect = outAspect / clamped.faceRatio
        assertEquals(expectedFaceStripAspect, faceBoxPixelAspect, 0.02f)

        val gameBoxPixelAspect = (gRect.width * srcW) / (gRect.height * srcH)
        val expectedGameStripAspect = outAspect / (1f - clamped.faceRatio)
        assertEquals(expectedGameStripAspect, gameBoxPixelAspect, 0.02f)
    }

    @Test
    fun splitLayout_serializationRoundTripPreservesFields() {
        val json = Json { ignoreUnknownKeys = true }
        val original = SplitLayout(
            faceCx = 0.82f,
            faceCy = 0.25f,
            faceW = 0.28f,
            gameCx = 0.48f,
            gameCy = 0.52f,
            gameW = 0.46f,
            faceRatio = 0.42f
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<SplitLayout>(encoded)
        assertEquals(original, decoded)
    }
}
