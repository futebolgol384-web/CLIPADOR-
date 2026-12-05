package com.example.model

import kotlinx.serialization.Serializable

@Serializable
data class SplitLayout(
    val faceCx: Float = 0.14f,
    val faceCy: Float = 0.14f,
    val faceW: Float = 0.22f,
    val faceH: Float = 0.20f,
    val gameCx: Float = 0.50f,
    val gameCy: Float = 0.50f,
    val gameW: Float = 0.50f,
    val gameH: Float = 1.00f,
    val faceRatio: Float = 0.38f,
    val fitMode: String = SplitLayoutHelper.FIT_COVER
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
    const val FIT_COVER = "cover"
    const val FIT_STRETCH = "stretch"

    fun defaultLayout(
        srcW: Int,
        srcH: Int,
        faceRatio: Float = 0.38f,
        outputAspect: Float = 9f / 16f
    ): SplitLayout {
        val ratio = faceRatio.coerceIn(0.25f, 0.55f)
        val srcAspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()

        val faceW = 0.22f
        val faceH = (faceW * srcAspect * ratio / outputAspect).coerceIn(0.04f, 1.0f)
        val faceCx = (0.03f + faceW / 2f).coerceIn(faceW / 2f, 1f - faceW / 2f)
        val faceCy = (0.04f + faceH / 2f).coerceIn(faceH / 2f, 1f - faceH / 2f)

        val gameH = 1.0f
        val gameW = ((outputAspect / (1f - ratio)) / srcAspect).coerceIn(0.04f, 1.0f)

        return clampLayout(
            SplitLayout(
                faceCx = faceCx,
                faceCy = faceCy,
                faceW = faceW,
                faceH = faceH,
                gameCx = 0.50f,
                gameCy = 0.50f,
                gameW = gameW,
                gameH = gameH,
                faceRatio = ratio,
                fitMode = FIT_COVER
            )
        )
    }

    fun clampLayout(layout: SplitLayout): SplitLayout {
        val ratio = layout.faceRatio.coerceIn(0.25f, 0.55f)

        val faceW = layout.faceW.coerceIn(0.04f, 1.0f)
        val faceH = layout.faceH.coerceIn(0.04f, 1.0f)
        val faceCx = layout.faceCx.coerceIn(faceW / 2f, 1f - faceW / 2f)
        val faceCy = layout.faceCy.coerceIn(faceH / 2f, 1f - faceH / 2f)

        val gameW = layout.gameW.coerceIn(0.04f, 1.0f)
        val gameH = layout.gameH.coerceIn(0.04f, 1.0f)
        val gameCx = layout.gameCx.coerceIn(gameW / 2f, 1f - gameW / 2f)
        val gameCy = layout.gameCy.coerceIn(gameH / 2f, 1f - gameH / 2f)

        val fit = if (layout.fitMode == FIT_STRETCH) FIT_STRETCH else FIT_COVER

        return SplitLayout(
            faceCx = faceCx,
            faceCy = faceCy,
            faceW = faceW,
            faceH = faceH,
            gameCx = gameCx,
            gameCy = gameCy,
            gameW = gameW,
            gameH = gameH,
            faceRatio = ratio,
            fitMode = fit
        )
    }

    fun clampLayout(
        layout: SplitLayout,
        @Suppress("UNUSED_PARAMETER") srcW: Int,
        @Suppress("UNUSED_PARAMETER") srcH: Int,
        @Suppress("UNUSED_PARAMETER") outputAspect: Float = 9f / 16f
    ): SplitLayout = clampLayout(layout)

    fun faceRect(layout: SplitLayout): NormalizedCropRect {
        val c = clampLayout(layout)
        return NormalizedCropRect(
            left = (c.faceCx - c.faceW / 2f).coerceIn(0f, 1f - c.faceW),
            top = (c.faceCy - c.faceH / 2f).coerceIn(0f, 1f - c.faceH),
            width = c.faceW,
            height = c.faceH
        )
    }

    fun gameRect(layout: SplitLayout): NormalizedCropRect {
        val c = clampLayout(layout)
        return NormalizedCropRect(
            left = (c.gameCx - c.gameW / 2f).coerceIn(0f, 1f - c.gameW),
            top = (c.gameCy - c.gameH / 2f).coerceIn(0f, 1f - c.gameH),
            width = c.gameW,
            height = c.gameH
        )
    }

    fun effectiveFaceSampleRect(
        layout: SplitLayout,
        srcW: Int,
        srcH: Int,
        outputAspect: Float = 9f / 16f
    ): NormalizedCropRect {
        val c = clampLayout(layout)
        val raw = faceRect(c)
        if (c.fitMode == FIT_STRETCH) return raw
        val stripAspect = outputAspect / c.faceRatio
        return coverCropRect(raw, srcW, srcH, stripAspect)
    }

    fun effectiveGameSampleRect(
        layout: SplitLayout,
        srcW: Int,
        srcH: Int,
        outputAspect: Float = 9f / 16f
    ): NormalizedCropRect {
        val c = clampLayout(layout)
        val raw = gameRect(c)
        if (c.fitMode == FIT_STRETCH) return raw
        val stripAspect = outputAspect / (1f - c.faceRatio)
        return coverCropRect(raw, srcW, srcH, stripAspect)
    }

    private fun coverCropRect(
        box: NormalizedCropRect,
        srcW: Int,
        srcH: Int,
        stripAspect: Float
    ): NormalizedCropRect {
        val srcAspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()
        val boxPixelAspect = (box.width * srcAspect) / box.height.coerceAtLeast(0.001f)
        return if (boxPixelAspect > stripAspect) {
            val newW = (box.height * stripAspect / srcAspect).coerceIn(0.001f, box.width)
            val newLeft = (box.left + (box.width - newW) / 2f).coerceIn(0f, 1f - newW)
            NormalizedCropRect(
                left = newLeft,
                top = box.top,
                width = newW,
                height = box.height
            )
        } else {
            val newH = (box.width * srcAspect / stripAspect).coerceIn(0.001f, box.height)
            val newTop = (box.top + (box.height - newH) / 2f).coerceIn(0f, 1f - newH)
            NormalizedCropRect(
                left = box.left,
                top = newTop,
                width = box.width,
                height = newH
            )
        }
    }
}
