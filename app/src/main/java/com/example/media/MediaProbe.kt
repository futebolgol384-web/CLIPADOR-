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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.example.data.VideoEntity
import com.example.model.DeviceCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object MediaProbe {

    private val WEBPAGE_STREAM_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "youtu.be",
        "twitch.tv",
        "www.twitch.tv",
        "m.twitch.tv",
        "kick.com",
        "www.kick.com",
        "tiktok.com",
        "www.tiktok.com",
        "vm.tiktok.com",
        "instagram.com",
        "www.instagram.com",
        "facebook.com",
        "www.facebook.com",
        "fb.watch"
    )

    private val DIRECT_MEDIA_EXTENSIONS = listOf(".m3u8", ".mpd", ".mp4", ".mov", ".webm", ".mkv")

    fun isRemoteStreamUrl(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    fun isAdaptiveStreamUrl(raw: String): Boolean {
        val pathOnly = raw.trim().lowercase().substringBefore('?').substringBefore('#')
        return pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".mpd")
    }

    fun validateStreamUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Cole o link do stream (.m3u8, .mpd ou .mp4)."))
        }
        val parsed = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Link inválido. Verifique o endereço completo com https:// ou http://."))
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Result.failure(IllegalArgumentException("O link precisa começar com https:// ou http://."))
        }
        val host = parsed.host?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalArgumentException("Endereço do servidor inválido no link informado."))

        val pathLower = (parsed.path ?: "").lowercase()
        val looksDirectMedia = DIRECT_MEDIA_EXTENSIONS.any { pathLower.endsWith(it) }
        if (host in WEBPAGE_STREAM_HOSTS && !looksDirectMedia) {
            return Result.failure(
                IllegalArgumentException(
                    "Esse link é de uma página web. Cole a URL direta do stream (.m3u8, .mpd ou .mp4)."
                )
            )
        }
        return Result.success(trimmed)
    }

    fun inferStreamDisplayName(urlString: String, customTitle: String? = null): String {
        val cleaned = customTitle?.trim()?.takeIf { it.isNotBlank() }
        if (cleaned != null) return cleaned.take(80)

        val parsed = runCatching { URI(urlString.trim()) }.getOrNull()
        val host = parsed?.host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
        val seg = parsed?.path
            ?.split('/')
            ?.lastOrNull { it.isNotBlank() }
            ?.takeIf { it.isNotBlank() && it.length <= 42 }

        return when {
            seg != null && host != null -> "$host • $seg".take(80)
            seg != null -> seg.take(80)
            host != null -> "Stream • $host".take(80)
            else -> "Stream Online"
        }
    }

    fun buildMediaItem(
        uri: Uri,
        startMs: Long? = null,
        endMs: Long? = null
    ): MediaItem {
        val raw = uri.toString()
        val pathLower = raw.lowercase().substringBefore('?').substringBefore('#')
        val builder = MediaItem.Builder().setUri(uri)
        when {
            pathLower.endsWith(".m3u8") -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            pathLower.endsWith(".mpd") -> builder.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        if (startMs != null && endMs != null && endMs > startMs) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
        }
        return builder.build()
    }

    fun setRetrieverDataSource(
        retriever: MediaMetadataRetriever,
        context: Context,
        uri: Uri
    ) {
        if (isRemoteStreamUrl(uri.toString())) {
            retriever.setDataSource(uri.toString(), emptyMap())
        } else {
            retriever.setDataSource(context, uri)
        }
    }

    fun setExtractorDataSource(
        extractor: MediaExtractor,
        context: Context,
        uri: Uri
    ) {
        if (isRemoteStreamUrl(uri.toString())) {
            extractor.setDataSource(uri.toString(), emptyMap())
        } else {
            extractor.setDataSource(context, uri, null)
        }
    }

    fun isVideoUriReadable(context: Context, uri: Uri): Boolean {
        if (isRemoteStreamUrl(uri.toString())) return true
        if (uri.scheme == "file") {
            val path = uri.path ?: return false
            return File(path).let { it.exists() && it.canRead() && it.length() > 0L }
        }
        val resolver = context.contentResolver
        val afdOk = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length != 0L
            } ?: false
        }.getOrDefault(false)
        if (afdOk) return true

        val pfdOk = runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                pfd.statSize != 0L
            } ?: false
        }.getOrDefault(false)
        if (pfdOk) return true

        return runCatching {
            resolver.openInputStream(uri)?.use { input ->
                input.read() >= 0
            } ?: false
        }.getOrDefault(false)
    }

    private fun hasPersistedReadPermission(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission
            }
        }.getOrDefault(false)
    }

    private fun copyContentUriToAppStorage(context: Context, uri: Uri, videoId: String): Uri? {
        val dir = File(context.filesDir, "imported_videos").apply { mkdirs() }
        val target = File(dir, "$videoId.mp4")
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: return null
            if (target.exists() && target.length() > 0L) Uri.fromFile(target) else {
                target.delete()
                null
            }
        }.getOrElse {
            target.delete()
            null
        }
    }

    suspend fun probeAndCreateVideo(
        context: Context,
        uri: Uri,
        source: String,
        customTitle: String? = null
    ): VideoEntity = withContext(Dispatchers.IO) {
        if (isRemoteStreamUrl(uri.toString())) {
            return@withContext probeAndCreateRemoteStreamVideo(context, uri, source, customTitle)
        }

        val id = UUID.randomUUID().toString().replace("-", "").take(10)
        val resolver = context.contentResolver
        var displayName = customTitle?.trim()?.takeIf { it.isNotBlank() }
            ?: "video_${System.currentTimeMillis().toString().takeLast(5)}.mp4"
        var sizeBytes = 0L

        if (customTitle.isNullOrBlank()) {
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
        }

        if (sizeBytes <= 0L && uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            sizeBytes = runCatching { File(uri.path!!).length() }.getOrDefault(0L)
        }
        if (sizeBytes <= 0L) {
            runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) sizeBytes = afd.length
                }
            }
        }

        // Persist permission for SAF documents, and always mirror Photo Picker / Share content URIs
        // into app-owned storage so Android never revokes video access across restarts.
        if (uri.scheme == "content") {
            runCatching {
                resolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val shouldCopyLocally = uri.scheme == "content" && (
            source == "photo-picker" ||
                source == "share-intent" ||
                !hasPersistedReadPermission(context, uri)
            )
        val durableUri = if (shouldCopyLocally) {
            copyContentUriToAppStorage(context, uri, id) ?: uri
        } else {
            uri
        }

        val retriever = MediaMetadataRetriever()
        var width = 0
        var height = 0
        var rotation = 0
        var durationSec = 0f
        var hasAudio = false
        var fps = 30f

        try {
            retriever.setDataSource(context, durableUri)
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
            if (durableUri != uri && durableUri.scheme == "file") {
                durableUri.path?.let { runCatching { File(it).delete() } }
            }
            throw IllegalArgumentException("Arquivo selecionado não contém uma faixa de vídeo válida.")
        }

        // Read exact FPS and verify audio track presence via MediaExtractor if retriever missed it
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, durableUri, null)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/") && fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    val trackFps = fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                    if (trackFps in 1f..120f) fps = trackFps
                } else if (mime.startsWith("audio/")) {
                    hasAudio = true
                }
            }
        } catch (_: Exception) {
            // Keep retriever fallback values
        } finally {
            runCatching { extractor.release() }
        }

        val thumbPath = generateThumbnail(context, durableUri, id, durationSec)

        VideoEntity(
            id = id,
            name = displayName,
            uriString = durableUri.toString(),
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

    private data class RemoteProbeInfo(
        val width: Int,
        val height: Int,
        val durationSec: Float,
        val fps: Float,
        val hasAudio: Boolean
    )

    private suspend fun probeAndCreateRemoteStreamVideo(
        context: Context,
        uri: Uri,
        source: String,
        customTitle: String?
    ): VideoEntity {
        val probe = probeRemoteStreamWithExoPlayer(context, uri)
        val id = UUID.randomUUID().toString().replace("-", "").take(10)
        val thumbPath = if (!isAdaptiveStreamUrl(uri.toString())) {
            generateThumbnail(context, uri, id, probe.durationSec)
        } else {
            null
        }
        return VideoEntity(
            id = id,
            name = inferStreamDisplayName(uri.toString(), customTitle),
            uriString = uri.toString(),
            source = source,
            width = probe.width,
            height = probe.height,
            rotation = 0,
            fps = probe.fps,
            durationSec = probe.durationSec,
            sizeBytes = 0L,
            hasAudio = probe.hasAudio,
            thumbPath = thumbPath
        )
    }

    private suspend fun probeRemoteStreamWithExoPlayer(
        context: Context,
        uri: Uri
    ): RemoteProbeInfo {
        val result = withTimeoutOrNull(18_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val player = ExoPlayer.Builder(context).build()

                    fun tryFinishIfReady() {
                        if (!cont.isActive) return
                        if (player.playbackState != Player.STATE_READY) return
                        val vs = player.videoSize
                        if (vs.width <= 0 || vs.height <= 0) return

                        var durMs = player.duration
                        var isSeekable = player.isCurrentMediaItemSeekable
                        if (!player.currentTimeline.isEmpty) {
                            val win = Timeline.Window()
                            player.currentTimeline.getWindow(player.currentMediaItemIndex, win)
                            if (durMs == C.TIME_UNSET || durMs <= 0L) {
                                durMs = win.durationMs
                            }
                            isSeekable = win.isSeekable
                        }

                        if (durMs == C.TIME_UNSET || durMs <= 500L || !isSeekable) {
                            player.release()
                            cont.resumeWithException(
                                IllegalStateException(
                                    "Live sem janela DVR/busca não permite marcar início e fim. Use um replay/VOD (.m3u8 / .mp4) ou stream com DVR."
                                )
                            )
                            return
                        }

                        var fps = 30f
                        var hasAudio = false
                        val tracks = player.currentTracks
                        for (group in tracks.groups) {
                            if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
                                val f = group.getTrackFormat(0).frameRate
                                if (f > 0f && f <= 120f) {
                                    fps = f
                                }
                            } else if (group.type == C.TRACK_TYPE_AUDIO && group.length > 0) {
                                hasAudio = true
                            }
                        }

                        val info = RemoteProbeInfo(
                            width = vs.width,
                            height = vs.height,
                            durationSec = (durMs / 1000f).coerceAtLeast(1f),
                            fps = fps,
                            hasAudio = hasAudio
                        )
                        player.release()
                        cont.resume(info)
                    }

                    val listener = object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            tryFinishIfReady()
                        }

                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            tryFinishIfReady()
                        }

                        override fun onTracksChanged(tracks: Tracks) {
                            tryFinishIfReady()
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            if (!cont.isActive) return
                            player.release()
                            val detail = error.localizedMessage ?: error.errorCodeName
                            cont.resumeWithException(
                                IllegalStateException("Não foi possível abrir o stream: $detail")
                            )
                        }
                    }

                    cont.invokeOnCancellation {
                        player.removeListener(listener)
                        player.release()
                    }

                    player.addListener(listener)
                    player.setMediaItem(buildMediaItem(uri))
                    player.playWhenReady = false
                    player.prepare()
                }
            }
        }
        return result ?: throw IllegalStateException(
            "Tempo esgotado ao conectar no link do stream. Verifique a URL e a conexão."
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
            setRetrieverDataSource(retriever, context, uri)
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
