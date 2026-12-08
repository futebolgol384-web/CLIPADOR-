package com.example.media

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Hardware-accelerated dual-output OpenGL ES renderer for the Editor.
 *
 * ExoPlayer decodes once into an OES SurfaceTexture; the GPU immediately draws the full frame to
 * the main editor player TextureView and the live 9:16 Rosto + Jogo cropped frame to the preview
 * TextureView at native video resolution and framerate with zero CPU pixel readback.
 */
class SplitPreviewGlRenderer(
    private val onFrameRendered: () -> Unit
) {
    private data class WindowTarget(
        val surfaceTexture: SurfaceTexture,
        var eglSurface: EGLSurface,
        var width: Int,
        var height: Int
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val glThread = HandlerThread("vnix-split-gl-preview").apply { start() }
    private val glHandler = Handler(glThread.looper)

    @Volatile
    private var released = false

    @Volatile
    private var glReady = false

    @Volatile
    private var hasDecodedFrame = false

    @Volatile
    private var currentLayout = SplitLayout()

    @Volatile
    private var srcVideoWidth = 16

    @Volatile
    private var srcVideoHeight = 9

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var aPosLoc = -1
    private var uTexSamplerLoc = -1
    private var uTexMatrixLoc = -1
    private var uSplitModeLoc = -1
    private var uFaceRectLoc = -1
    private var uGameRectLoc = -1
    private var uFaceRatioLoc = -1

    private var oesTexId = 0
    private var inputSurfaceTexture: SurfaceTexture? = null
    var inputSurface: Surface? = null
        private set

    private var mainWindow: WindowTarget? = null
    private var previewWindow: WindowTarget? = null

    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    private val redrawRunnable = Runnable {
        if (!released && glReady && hasDecodedFrame) {
            drawActiveWindows()
        }
    }

    val isAvailable: Boolean
        get() = glReady && inputSurface != null

    init {
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                initEglAndResources()
            } catch (_: Throwable) {
                glReady = false
                cleanupGlOnGlThread()
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(1500L, TimeUnit.MILLISECONDS) }
    }

    fun updateLayout(layout: SplitLayout, videoWidth: Int, videoHeight: Int) {
        currentLayout = SplitLayoutHelper.clampLayout(layout)
        srcVideoWidth = videoWidth.coerceAtLeast(16)
        srcVideoHeight = videoHeight.coerceAtLeast(16)
        if (!released && glReady && hasDecodedFrame) {
            glHandler.removeCallbacks(redrawRunnable)
            glHandler.post(redrawRunnable)
        }
    }

    fun clearDecodedFrameFlag() {
        if (released) return
        glHandler.post {
            hasDecodedFrame = false
        }
    }

    fun setMainSurface(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        glHandler.post {
            mainWindow = attachOrUpdateWindow(mainWindow, surfaceTexture, width, height)
            if (hasDecodedFrame) {
                mainWindow?.let { drawWindow(it, isSplit = false) }
            }
        }
    }

    fun updateMainSurfaceSize(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        glHandler.post {
            val target = mainWindow
            if (target != null && target.surfaceTexture === surfaceTexture) {
                target.width = width.coerceAtLeast(1)
                target.height = height.coerceAtLeast(1)
                if (hasDecodedFrame) {
                    drawWindow(target, isSplit = false)
                }
            }
        }
    }

    fun clearMainSurface(surfaceTexture: SurfaceTexture) {
        if (released) return
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                val target = mainWindow
                if (target != null && target.surfaceTexture === surfaceTexture) {
                    destroyWindow(target)
                    mainWindow = null
                }
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(400L, TimeUnit.MILLISECONDS) }
    }

    fun setPreviewSurface(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        glHandler.post {
            previewWindow = attachOrUpdateWindow(previewWindow, surfaceTexture, width, height)
            if (hasDecodedFrame) {
                previewWindow?.let { drawWindow(it, isSplit = true) }
            }
        }
    }

    fun updatePreviewSurfaceSize(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        glHandler.post {
            val target = previewWindow
            if (target != null && target.surfaceTexture === surfaceTexture) {
                target.width = width.coerceAtLeast(1)
                target.height = height.coerceAtLeast(1)
                if (hasDecodedFrame) {
                    drawWindow(target, isSplit = true)
                }
            }
        }
    }

    fun clearPreviewSurface(surfaceTexture: SurfaceTexture) {
        if (released) return
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                val target = previewWindow
                if (target != null && target.surfaceTexture === surfaceTexture) {
                    destroyWindow(target)
                    previewWindow = null
                }
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(400L, TimeUnit.MILLISECONDS) }
    }

    fun release() {
        if (released) return
        released = true
        glHandler.removeCallbacksAndMessages(null)
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                cleanupGlOnGlThread()
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(600L, TimeUnit.MILLISECONDS) }
        glThread.quitSafely()
    }

    private fun initEglAndResources() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "EGL display unavailable" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        eglDisplay = display

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0) {
            "eglChooseConfig failed"
        }
        val cfg = configs[0] ?: error("No EGLConfig")
        eglConfig = cfg

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        check(context != null && context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        eglContext = context

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE
        )
        val pbuf = EGL14.eglCreatePbufferSurface(display, cfg, pbufferAttribs, 0)
        check(pbuf != null && pbuf != EGL14.EGL_NO_SURFACE) { "eglCreatePbufferSurface failed" }
        pbufferSurface = pbuf

        check(EGL14.eglMakeCurrent(display, pbuf, pbuf, context)) { "eglMakeCurrent failed" }

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        oesTexId = texIds[0]
        check(oesTexId != 0) { "glGenTextures failed" }

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPosLoc = GLES20.glGetAttribLocation(program, "aPosition")
        uTexSamplerLoc = GLES20.glGetUniformLocation(program, "uTexSampler")
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        uSplitModeLoc = GLES20.glGetUniformLocation(program, "uSplitMode")
        uFaceRectLoc = GLES20.glGetUniformLocation(program, "uFaceRect")
        uGameRectLoc = GLES20.glGetUniformLocation(program, "uGameRect")
        uFaceRatioLoc = GLES20.glGetUniformLocation(program, "uFaceRatio")

        val st = SurfaceTexture(oesTexId)
        st.setOnFrameAvailableListener({ surfaceTex ->
            if (released || !glReady) return@setOnFrameAvailableListener
            if (ensurePbufferCurrent()) {
                runCatching {
                    surfaceTex.updateTexImage()
                    surfaceTex.getTransformMatrix(stMatrix)
                    hasDecodedFrame = true
                }
                drawActiveWindows()
                mainHandler.post {
                    if (!released) onFrameRendered()
                }
            }
        }, glHandler)

        inputSurfaceTexture = st
        inputSurface = Surface(st)
        glReady = true
    }

    private fun attachOrUpdateWindow(
        existing: WindowTarget?,
        surfaceTexture: SurfaceTexture,
        width: Int,
        height: Int
    ): WindowTarget? {
        if (!glReady || eglDisplay == EGL14.EGL_NO_DISPLAY) return existing
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        if (existing != null && existing.surfaceTexture === surfaceTexture && existing.eglSurface != EGL14.EGL_NO_SURFACE) {
            existing.width = safeW
            existing.height = safeH
            return existing
        }
        if (existing != null) {
            destroyWindow(existing)
        }
        val cfg = eglConfig ?: return null
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val eglSurf = runCatching {
            EGL14.eglCreateWindowSurface(eglDisplay, cfg, surfaceTexture, surfaceAttribs, 0)
        }.getOrNull()
        if (eglSurf == null || eglSurf == EGL14.EGL_NO_SURFACE) {
            return null
        }
        return WindowTarget(surfaceTexture, eglSurf, safeW, safeH)
    }

    private fun destroyWindow(target: WindowTarget) {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            ensurePbufferCurrent()
            if (target.eglSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, target.eglSurface) }
                target.eglSurface = EGL14.EGL_NO_SURFACE
            }
        }
    }

    private fun ensurePbufferCurrent(): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglContext == EGL14.EGL_NO_CONTEXT || pbufferSurface == EGL14.EGL_NO_SURFACE) {
            return false
        }
        return EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
    }

    private fun drawActiveWindows() {
        mainWindow?.let { drawWindow(it, isSplit = false) }
        previewWindow?.let { drawWindow(it, isSplit = true) }
        ensurePbufferCurrent()
    }

    private fun drawWindow(target: WindowTarget, isSplit: Boolean) {
        if (!glReady || eglDisplay == EGL14.EGL_NO_DISPLAY || target.eglSurface == EGL14.EGL_NO_SURFACE) return
        if (!EGL14.eglMakeCurrent(eglDisplay, target.eglSurface, target.eglSurface, eglContext)) {
            return
        }
        EGL14.eglSwapInterval(eglDisplay, 0)

        GLES20.glViewport(0, 0, target.width, target.height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(uTexSamplerLoc, 0)
        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, stMatrix, 0)

        if (isSplit) {
            val outAspect = (target.width.toFloat() / target.height.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 0.8f)
            val clamped = SplitLayoutHelper.clampLayout(currentLayout)
            val fRect = SplitLayoutHelper.effectiveFaceSampleRect(clamped, srcVideoWidth, srcVideoHeight, outAspect)
            val gRect = SplitLayoutHelper.effectiveGameSampleRect(clamped, srcVideoWidth, srcVideoHeight, outAspect)
            GLES20.glUniform1i(uSplitModeLoc, 1)
            GLES20.glUniform4f(uFaceRectLoc, fRect.left, fRect.top, fRect.width, fRect.height)
            GLES20.glUniform4f(uGameRectLoc, gRect.left, gRect.top, gRect.width, gRect.height)
            GLES20.glUniform1f(uFaceRatioLoc, clamped.faceRatio)
        } else {
            GLES20.glUniform1i(uSplitModeLoc, 0)
        }

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPosLoc)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPosLoc)

        EGL14.eglSwapBuffers(eglDisplay, target.eglSurface)
    }

    private fun cleanupGlOnGlThread() {
        glReady = false
        hasDecodedFrame = false

        runCatching { inputSurfaceTexture?.setOnFrameAvailableListener(null) }
        runCatching { inputSurface?.release() }
        inputSurface = null
        runCatching { inputSurfaceTexture?.release() }
        inputSurfaceTexture = null

        mainWindow?.let { destroyWindow(it) }
        mainWindow = null
        previewWindow?.let { destroyWindow(it) }
        previewWindow = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            ensurePbufferCurrent()
            if (program != 0) {
                runCatching { GLES20.glDeleteProgram(program) }
                program = 0
            }
            if (oesTexId != 0) {
                runCatching { GLES20.glDeleteTextures(1, intArrayOf(oesTexId), 0) }
                oesTexId = 0
            }
            runCatching { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, pbufferSurface) }
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            runCatching { EGL14.eglReleaseThread() }
            runCatching { EGL14.eglTerminate(eglDisplay) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    private fun createProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        check(prog != 0) { "glCreateProgram failed" }
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            val info = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            error("GL program link error: $info")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed" }
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            val info = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GL shader compile error: $info")
        }
        return shader
    }

    companion object {
        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            varying vec2 vScreenCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vScreenCoord = aPosition * 0.5 + 0.5;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexSampler;
            uniform mat4 uTexMatrix;
            uniform int uSplitMode;
            uniform vec4 uFaceRect;
            uniform vec4 uGameRect;
            uniform float uFaceRatio;
            varying vec2 vScreenCoord;

            void main() {
                vec2 baseCoord;
                if (uSplitMode == 0) {
                    baseCoord = vScreenCoord;
                } else {
                    float yFromTop = 1.0 - vScreenCoord.y;
                    if (yFromTop < uFaceRatio) {
                        float localY = clamp(yFromTop / max(uFaceRatio, 0.001), 0.0, 1.0);
                        float imgX = uFaceRect.x + vScreenCoord.x * uFaceRect.z;
                        float imgY = uFaceRect.y + localY * uFaceRect.w;
                        baseCoord = vec2(imgX, 1.0 - imgY);
                    } else {
                        float localY = clamp((yFromTop - uFaceRatio) / max(1.0 - uFaceRatio, 0.001), 0.0, 1.0);
                        float imgX = uGameRect.x + vScreenCoord.x * uGameRect.z;
                        float imgY = uGameRect.y + localY * uGameRect.w;
                        baseCoord = vec2(imgX, 1.0 - imgY);
                    }
                }
                vec2 clamped = clamp(baseCoord, vec2(0.0), vec2(1.0));
                vec2 transformed = (uTexMatrix * vec4(clamped, 0.0, 1.0)).xy;
                gl_FragColor = texture2D(uTexSampler, transformed);
            }
        """
    }
}
