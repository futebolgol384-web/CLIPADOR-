package com.example.media

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper

@UnstableApi
class SplitScreenGlEffect(
    private val layout: SplitLayout,
    private val outputWidth: Int,
    private val outputHeight: Int
) : GlEffect {

    @Throws(VideoFrameProcessingException::class)
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return SplitScreenShaderProgram(
            useHdr = useHdr,
            layout = layout,
            outputWidth = outputWidth,
            outputHeight = outputHeight
        )
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

@UnstableApi
private class SplitScreenShaderProgram(
    useHdr: Boolean,
    private val layout: SplitLayout,
    private val outputWidth: Int,
    private val outputHeight: Int
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {

    private val glProgram: GlProgram
    private var faceLeft = 0f
    private var faceTop = 0f
    private var faceWidth = 0.25f
    private var faceHeight = 0.25f
    private var gameLeft = 0f
    private var gameTop = 0f
    private var gameWidth = 0.5f
    private var gameHeight = 0.5f
    private var faceRatio = 0.38f

    init {
        try {
            glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            glProgram.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        val outAspect = outputWidth.toFloat() / outputHeight.coerceAtLeast(1).toFloat()
        val clamped = SplitLayoutHelper.clampLayout(layout, inputWidth, inputHeight, outAspect)
        val fRect = SplitLayoutHelper.faceRect(clamped, inputWidth, inputHeight, outAspect)
        val gRect = SplitLayoutHelper.gameRect(clamped, inputWidth, inputHeight, outAspect)

        faceLeft = fRect.left
        faceTop = fRect.top
        faceWidth = fRect.width
        faceHeight = fRect.height

        gameLeft = gRect.left
        gameTop = gRect.top
        gameWidth = gRect.width
        gameHeight = gRect.height

        faceRatio = clamped.faceRatio
        return Size(outputWidth, outputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setFloatsUniform("uFaceRect", floatArrayOf(faceLeft, faceTop, faceWidth, faceHeight))
            glProgram.setFloatsUniform("uGameRect", floatArrayOf(gameLeft, gameTop, gameWidth, gameHeight))
            glProgram.setFloatUniform("uFaceRatio", faceRatio)
            glProgram.bindAttributesAndUniforms()

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            #version 100
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        private const val FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec4 uFaceRect;
            uniform vec4 uGameRect;
            uniform float uFaceRatio;
            varying vec2 vTexSamplingCoord;

            void main() {
              float yFromTop = 1.0 - vTexSamplingCoord.y;
              vec2 srcCoord;
              if (yFromTop < uFaceRatio) {
                float localY = yFromTop / max(uFaceRatio, 0.001);
                float imgX = uFaceRect.x + vTexSamplingCoord.x * uFaceRect.z;
                float imgY = uFaceRect.y + localY * uFaceRect.w;
                srcCoord = vec2(imgX, 1.0 - imgY);
              } else {
                float localY = (yFromTop - uFaceRatio) / max(1.0 - uFaceRatio, 0.001);
                float imgX = uGameRect.x + vTexSamplingCoord.x * uGameRect.z;
                float imgY = uGameRect.y + localY * uGameRect.w;
                srcCoord = vec2(imgX, 1.0 - imgY);
              }
              gl_FragColor = texture2D(uTexSampler, clamp(srcCoord, 0.0, 1.0));
            }
        """
    }
}
