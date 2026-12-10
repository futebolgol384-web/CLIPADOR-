package com.example.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.FrameworkMuxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.data.ClipEntity
import com.example.data.ExportEntity
import com.example.data.VideoEntity
import com.example.engine.MotionTracker
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.EncodeQualityPreset
import com.example.model.ExportPreset
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper
import com.example.model.TrackKeyframe
import com.example.model.VideoResolution
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@UnstableApi
private class CleanPcmPassthroughProcessor : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding == C.ENCODING_INVALID) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val out = replaceOutputBuffer(remaining)
        out.put(inputBuffer)
        out.flip()
    }
}

@UnstableApi
object VideoExporter {

    private val splitJson = Json { ignoreUnknownKeys = true }

    private data class ExportAttemptConfig(
        val resolution: VideoResolution,
        val useFrameworkMuxer: Boolean,
        val overrideFrameRate: Boolean
    )

    suspend fun exportClip(
        context: Context,
        video: VideoEntity,
        clip: ClipEntity,
        keyframes: List<TrackKeyframe>,
        preset: ExportPreset,
        resolutionOverride: VideoResolution?,
        qualityPreset: EncodeQualityPreset,
        saveToGallery: Boolean,
        liteMode: Boolean = false,
        onProgress: (Int, String) -> Unit
    ): ExportEntity {
        val requestedResolution = resolutionOverride ?: VideoResolution.fromId(clip.resolution)
        val startMs = kotlin.math.round(clip.startSec.coerceAtLeast(0f) * 1000.0).toLong()
        val endMs = kotlin.math.round(clip.endSec.coerceAtMost(video.durationSec) * 1000.0).toLong()
        val durSec = ((endMs - startMs) / 1000f).coerceAtLeast(0.5f)
        if (durSec < 0.5f) {
            throw IllegalArgumentException("Duração do corte precisa ser de pelo menos 0.5 segundo.")
        }

        val isSplitMode = clip.layoutMode == SplitLayoutHelper.MODE_SPLIT
        val autoFollow = !isSplitMode && clip.autoFollow && keyframes.isNotEmpty()
        val parsedSplitLayout = if (isSplitMode) {
            clip.splitJson
                ?.takeIf { it.isNotBlank() }
                ?.let { raw -> runCatching { splitJson.decodeFromString<SplitLayout>(raw) }.getOrNull() }
                ?: SplitLayout()
        } else {
            null
        }

        val captions = clip.captionsJson
            ?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { splitJson.decodeFromString<List<CaptionSegment>>(raw) }.getOrNull() }
            .orEmpty()
        val captionStyle = clip.captionStyleJson
            ?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { splitJson.decodeFromString<CaptionStyle>(raw) }.getOrNull() }
            ?: CaptionStyle()

        fun buildComposition(targetRes: VideoResolution, overrideFrameRate: Boolean): Composition {
            val outW = targetRes.width
            val outH = targetRes.height
            val videoEffects: List<Effect> = if (isSplitMode && parsedSplitLayout != null) {
                listOf(SplitScreenGlEffect(parsedSplitLayout, outW, outH))
            } else {
                val srcW = video.width.coerceAtLeast(16)
                val srcH = video.height.coerceAtLeast(16)
                val zoom = clip.zoom.coerceIn(1.0f, 3.0f)
                val offX = clip.offsetX.coerceIn(-1f, 1f)
                val offY = clip.offsetY.coerceIn(-1f, 1f)
                val cropBox = MotionTracker.computeCropBox(srcW, srcH, zoom)

                val panZoomTransformation = MatrixTransformation { presentationTimeUs ->
                    val tRelSec = (presentationTimeUs / 1_000_000f).coerceAtLeast(0f)
                    val (fx, fy) = if (autoFollow) {
                        val (trX, trY) = MotionTracker.interpolateTrackAt(keyframes, tRelSec)
                        (trX + offX * 0.35f).coerceIn(0f, 1f) to (trY + offY * 0.35f).coerceIn(0f, 1f)
                    } else {
                        (0.5f + offX * 0.5f).coerceIn(0f, 1f) to (0.5f + offY * 0.5f).coerceIn(0f, 1f)
                    }

                    val (cropX, cropY) = MotionTracker.cropXYFromFocus(
                        srcW = srcW,
                        srcH = srcH,
                        cropW = cropBox.cropWidth,
                        cropH = cropBox.cropHeight,
                        focusX = fx,
                        focusY = fy
                    )

                    val centerPxX = cropX + cropBox.cropWidth / 2f
                    val centerPxY = cropY + cropBox.cropHeight / 2f
                    val centerNdcX = (centerPxX / srcW) * 2f - 1f
                    val centerNdcY = 1f - (centerPxY / srcH) * 2f

                    Matrix().apply {
                        postTranslate(-centerNdcX, -centerNdcY)
                        postScale(zoom, zoom)
                    }
                }

                val presentationEffect = Presentation.createForWidthAndHeight(
                    outW,
                    outH,
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
                listOf(panZoomTransformation, presentationEffect)
            }

            val allVideoEffects: List<Effect> = if (captionStyle.enabled && captions.isNotEmpty()) {
                videoEffects + OverlayEffect(
                    listOf(
                        CaptionBitmapOverlay(
                            context = context,
                            segments = captions,
                            rawStyle = captionStyle,
                            outputWidth = outW,
                            outputHeight = outH
                        )
                    )
                )
            } else {
                videoEffects
            }

            val mediaItem = MediaProbe.buildMediaItem(
                uri = Uri.parse(video.uriString),
                startMs = startMs,
                endMs = endMs
            )

            // Re-encoding clipped audio via CleanPcmPassthroughProcessor prevents raw AAC packet
            // timestamp / edit-list mismatches that trigger "Muxer error" on trimmed live streams.
            val audioProcessors: List<AudioProcessor> = if (video.hasAudio) {
                listOf(CleanPcmPassthroughProcessor())
            } else {
                emptyList()
            }

            val editedBuilder = EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(audioProcessors, allVideoEffects))
            if (!video.hasAudio) {
                editedBuilder.setRemoveAudio(true)
            }
            if (overrideFrameRate && video.fps > 31f && (liteMode || preset == ExportPreset.REELS || preset == ExportPreset.TIKTOK)) {
                editedBuilder.setFrameRate(if (liteMode) 30 else preset.maxFps)
            }
            val editedItem = editedBuilder.build()

            val sequence = if (video.hasAudio) {
                EditedMediaItemSequence.withAudioAndVideoFrom(listOf(editedItem))
            } else {
                EditedMediaItemSequence.withVideoFrom(listOf(editedItem))
            }
            return Composition.Builder(sequence)
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .build()
        }

        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val tmpDir = File(context.cacheDir, "vnix_tmp").apply { mkdirs() }
        val expId = UUID.randomUUID().toString().replace("-", "").take(10)
        val safeTitle = clip.title.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "clipe" }.take(32)
        val fileName = "VNIX_${preset.id}_${safeTitle}_$expId.mp4"
        val tmpFile = File(tmpDir, "tmp_$fileName")
        val finalFile = File(exportsDir, fileName)

        val attempts = buildList {
            add(ExportAttemptConfig(requestedResolution, useFrameworkMuxer = false, overrideFrameRate = true))
            add(ExportAttemptConfig(requestedResolution, useFrameworkMuxer = true, overrideFrameRate = false))
            if (requestedResolution.width >= 1080) {
                add(ExportAttemptConfig(VideoResolution.HD_720, useFrameworkMuxer = true, overrideFrameRate = false))
            }
        }

        var completedResolution = requestedResolution
        var lastError: Throwable? = null

        try {
            for ((idx, attempt) in attempts.withIndex()) {
                tmpFile.delete()
                val res = attempt.resolution
                val targetBitrate = when {
                    res.width >= 1080 -> qualityPreset.videoBitrate1080
                    res.width >= 720 -> qualityPreset.videoBitrate720
                    else -> qualityPreset.videoBitrate540
                }
                val attemptLabel = when (idx) {
                    0 -> "Iniciando renderização ${res.id} (${preset.shortLabel})..."
                    1 -> "Reajustando muxer para compatibilidade (${res.id})..."
                    else -> "Aplicando fallback seguro ${res.id} para este aparelho..."
                }
                onProgress(8, attemptLabel)

                try {
                    val composition = buildComposition(res, attempt.overrideFrameRate)
                    runTransformerOnMain(
                        context = context,
                        composition = composition,
                        outputPath = tmpFile.absolutePath,
                        targetBitrate = targetBitrate,
                        useFrameworkMuxer = attempt.useFrameworkMuxer,
                        onProgress = { pct ->
                            val scaled = 10 + (pct * 0.85f).toInt()
                            onProgress(scaled.coerceIn(10, 95), "Renderizando ${res.id}... $pct%")
                        }
                    )
                    if (tmpFile.exists() && tmpFile.length() > 0L) {
                        completedResolution = res
                        lastError = null
                        break
                    } else {
                        lastError = IllegalStateException("Arquivo MP4 não foi gerado.")
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    lastError = t
                    if (idx == attempts.lastIndex) {
                        throw t
                    }
                }
            }

            if (lastError != null) {
                throw lastError
            }
            if (!tmpFile.exists() || tmpFile.length() == 0L) {
                throw IllegalStateException("Arquivo MP4 não foi gerado.")
            }

            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }

            onProgress(97, "Finalizando arquivo...")
            val galleryUri = if (saveToGallery) {
                runCatching { copyToMediaStoreGallery(context, finalFile) }.getOrNull()
            } else {
                null
            }

            onProgress(100, "Exportação concluída!")
            return ExportEntity(
                id = expId,
                clipId = clip.id,
                videoId = video.id,
                title = clip.title,
                preset = preset.id,
                resolution = completedResolution.id,
                durationSec = durSec,
                autoFollow = autoFollow,
                fileName = fileName,
                filePath = finalFile.absolutePath,
                galleryUri = galleryUri?.toString(),
                sizeBytes = finalFile.length()
            )
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    private suspend fun runTransformerOnMain(
        context: Context,
        composition: Composition,
        outputPath: String,
        targetBitrate: Int,
        useFrameworkMuxer: Boolean,
        onProgress: (Int) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        suspendCancellableCoroutine<Unit> { cont: CancellableContinuation<Unit> ->
            mainHandler.post {
                val encoderFactory = DefaultEncoderFactory.Builder(context)
                    .setEnableFallback(true)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(targetBitrate)
                            .build()
                    )
                    .build()

                var progressRunnable: Runnable? = null
                lateinit var transformer: Transformer

                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        progressRunnable?.let { mainHandler.removeCallbacks(it) }
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        progressRunnable?.let { mainHandler.removeCallbacks(it) }
                        if (cont.isActive) {
                            val detail = exportException.cause?.message
                                ?.takeIf { it.isNotBlank() && it != exportException.message }
                                ?.let { ": $it" }
                                .orEmpty()
                            val readable = IllegalStateException(
                                "${exportException.message ?: "Erro ao exportar"} [${exportException.errorCodeName}]$detail",
                                exportException
                            )
                            cont.resumeWithException(readable)
                        }
                    }
                }

                val builder = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .setMaxDelayBetweenMuxerSamplesMs(C.TIME_UNSET)
                    .addListener(listener)

                if (useFrameworkMuxer) {
                    builder.setMuxerFactory(FrameworkMuxer.Factory())
                }

                transformer = builder.build()

                cont.invokeOnCancellation {
                    mainHandler.post {
                        progressRunnable?.let { mainHandler.removeCallbacks(it) }
                        transformer.cancel()
                    }
                }

                transformer.start(composition, outputPath)

                val holder = ProgressHolder()
                val poller = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        val state = transformer.getProgress(holder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress.coerceIn(0, 100))
                        }
                        if (state != Transformer.PROGRESS_STATE_NOT_STARTED) {
                            mainHandler.postDelayed(this, 350L)
                        }
                    }
                }
                progressRunnable = poller
                mainHandler.postDelayed(poller, 350L)
            }
        }
    }

    fun copyToMediaStoreGallery(context: Context, sourceFile: File): Uri? {
        if (!sourceFile.exists()) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, sourceFile.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/VNIX Clipes")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val itemUri = resolver.insert(collection, values) ?: return null
        resolver.openOutputStream(itemUri)?.use { out ->
            FileInputStream(sourceFile).use { input ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val doneValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, doneValues, null, null)
        }
        return itemUri
    }

    fun createShareIntent(context: Context, export: ExportEntity): Intent {
        val file = File(export.filePath)
        val uri = if (file.exists()) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            Uri.parse(export.galleryUri ?: "")
        }
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, export.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
