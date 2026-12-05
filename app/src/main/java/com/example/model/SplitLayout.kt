package com.example.model

import kotlinx.serialization.Serializable

@Serializable
data class SplitLayout(
    val faceCx: Float = 0.84f,
    val faceCy: Float = 0.22f,
    val faceW: Float = 0.24f,
    val gameCx: Float = 0.50f,
    val gameCy: Float = 0.50f,
    val gameW: Float = 0.45f,
    val faceRatio: Float = 0.38f
)

data class NormalizedCropRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
}

object SplitLayoutHelper {

    const val MODE_NORMAL = "normal"
    const val MODE_SPLIT = "split"

    fun clampLayout(
        layout: SplitLayout,
        srcW: Int,
        srcH: Int,
        outputAspect: Float = 9f / 16f
    ): SplitLayout {
        val ratio = layout.faceRatio.coerceIn(0.25f, 0.55f)
        val srcAspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()

        val faceStripAspect = outputAspect / ratio
        val maxFaceW = (faceStripAspect / srcAspect).coerceIn(0.10f, 1.0f)
        val faceW = layout.faceW.coerceIn(0.10f.coerceAtMost(maxFaceW), maxFaceW)
        val faceH = (faceW * srcAspect / faceStripAspect).coerceIn(0.05f, 1.0f)
        val faceCx = layout.faceCx.coerceIn(faceW / 2f, 1f - faceW / 2f)
        val faceCy = layout.faceCy.coerceIn(faceH / 2f, 1f - faceH / 2f)

        val gameStripAspect = outputAspect / (1f - ratio)
        val maxGameW = (gameStripAspect / srcAspect).coerceIn(0.12f, 1.0f)
        val gameW = layout.gameW.coerceIn(0.12f.coerceAtMost(maxGameW), maxGameW)
        val gameH = (gameW * srcAspect / gameStripAspect).coerceIn(0.05f, 1.0f)
        val gameCx = layout.gameCx.coerceIn(gameW / 2f, 1f - gameW / 2f)
        val gameCy = layout.gameCy.coerceIn(gameH / 2f, 1f - gameH / 2f)

        return SplitLayout(
            faceCx = faceCx,
            faceCy = faceCy,
            faceW = faceW,
            gameCx = gameCx,
            gameCy = gameCy,
            gameW = gameW,
            faceRatio = ratio
        )
    }

    fun maxWidthForBox(
        isFace: Boolean,
        faceRatio: Float,
        srcW: Int,
        srcH: Int,
        outputAspect: Float = 9f / 16f
    ): Float {
        val ratio = faceRatio.coerceIn(0.25f, 0.55f)
        val srcAspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()
        val stripAspect = if (isFace) outputAspect / ratio else outputAspect / (1f - ratio)
        return (stripAspect / srcAspect).coerceIn(0.12f, 1.0f)
    }

    fun faceRect(
        layout: SplitLayout,
        srcW: Int,
        srcH: Int,
        outputAspect: Float = 9f / 16f
    ): NormalizedCropRect {
        val clamped = clampLayout(layout, srcW, srcH, outputAspect)
        val srcAspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()
        val stripAspect = outputAspect / clamped.faceRatio
        val h = (clamped.faceW * srcAspect / stripAspect).coerceIn(0.05f, 1f)
        return NormalizedCropRect(
            left = (clamped.faceCx - clamped.faceW / 2f).coerceIn(0f, 1f - clamped.faceW),
            top = (clamped.faceCy - h / 2f).coerceIn(0f, 1f - h),
            width = clamped.faceW,
            height = h
        )
    }

    fun gameRect(
        layout: SplitLayout,
        srcW: Int,
        srcH: Int,
        outputAspect: Float = 9f / 16f
    ): NormalizedCropRect {
        val clamped = clampLayout(layout, srcW, srcH, outputAspect)
        val srcAspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()
        val stripAspect = outputAspect / (1f - clamped.faceRatio)
        val h = (clamped.gameW * srcAspect / stripAspect).coerceIn(0.05f, 1f)
        return NormalizedCropRect(
            left = (clamped.gameCx - clamped.gameW / 2f).coerceIn(0f, 1f - clamped.gameW),
            top = (clamped.gameCy - h / 2f).coerceIn(0f, 1f - h),
            width = clamped.gameW,
            height = h
        )
    }
}
