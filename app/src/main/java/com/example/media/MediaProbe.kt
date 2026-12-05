package com.example.media

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.data.VideoEntity
import com.example.model.DeviceCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object MediaProbe {

    suspend fun probeAndCreateVideo(
        context: Context,
        uri: Uri,
        source: String
    ): VideoEntity = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "video_${System.currentTimeMillis().toString().takeLast(5)}.mp4"
        var sizeBytes = 0L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }

        if (sizeBytes <= 0L) {
            runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) sizeBytes = afd.length
                }
            }
        }

        val retriever = MediaMetadataRetriever()
        var width = 0
        var height = 0
        var rotation = 0
        var durationSec = 0f
        var hasAudio = false
        var fps = 30f

        try {
            retriever.setDataSource(context, uri)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            durationSec = (durMs / 1000f).coerceAtLeast(0f)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val capFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()
            if (capFps != null && capFps in 1f..120f) fps = capFps

            if (kotlin.math.abs(rotation) == 90 || kotlin.math.abs(rotation) == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }
        } finally {
            runCatching { retriever.release() }
        }

        if (width <= 0 || height <= 0 || durationSec <= 0.1f) {
            throw IllegalArgumentException("Arquivo selecionado não contém uma faixa de vídeo válida.")
        }

        // Read exact FPS from MediaExtractor if available
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/") && fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    val trackFps = fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                    if (trackFps in 1f..120f) fps = trackFps
                    break
                }
            }
        } catch (_: Exception) {
            // Keep retriever fallback fps
        } finally {
            runCatching { extractor.release() }
        }

        val id = UUID.randomUUID().toString().replace("-", "").take(10)
        val thumbPath = generateThumbnail(context, uri, id, durationSec)

        VideoEntity(
            id = id,
            name = displayName,
            uriString = uri.toString(),
            source = source,
            width = width,
            height = height,
            rotation = rotation,
            fps = fps,
            durationSec = durationSec,
            sizeBytes = sizeBytes,
            hasAudio = hasAudio,
            thumbPath = thumbPath
        )
    }

    private fun generateThumbnail(
        context: Context,
        uri: Uri,
        videoId: String,
        durationSec: Float
    ): String? {
        val thumbsDir = File(context.filesDir, "thumbs").apply { mkdirs() }
        val thumbFile = File(thumbsDir, "$videoId.jpg")
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val seekUs = (minOf(2.0f, (durationSec * 0.15f).coerceAtLeast(0f)) * 1_000_000L).toLong()
            val frame: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(seekUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270)
            } else {
                retriever.getFrameAtTime(seekUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            if (frame != null) {
                FileOutputStream(thumbFile).use { fos ->
                    frame.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                }
                frame.recycle()
                thumbFile.absolutePath
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun detectCapabilities(context: Context): DeviceCapabilities {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val hasAvc = codecs.any { it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) } }
        val hasHevc = codecs.any { it.isEncoder && it.supportedTypes.any { t -> t.equals("video/hevc", true) } }
        val hasAac = codecs.any { it.isEncoder && it.supportedTypes.any { t -> t.equals("audio/mp4a-latm", true) } }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val availMb = memInfo.availMem / (1024L * 1024L)

        return DeviceCapabilities(
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
            hasAvcEncoder = hasAvc,
            hasHevcEncoder = hasHevc,
            hasAacEncoder = hasAac,
            availableMemoryMb = availMb,
            whisperFreeVerified = true
        )
    }

    fun cleanupTempFiles(context: Context): Int {
        var removed = 0
        val tmpDir = File(context.cacheDir, "vnix_tmp")
        if (tmpDir.exists()) {
            tmpDir.listFiles()?.forEach { f ->
                if (f.deleteRecursively()) removed++
            }
        }
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.startsWith("vnix_") || f.name.endsWith(".tmp"))) {
                if (f.delete()) removed++
            }
        }
        return removed
    }
}
