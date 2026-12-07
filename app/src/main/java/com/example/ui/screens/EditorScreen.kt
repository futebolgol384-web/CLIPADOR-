package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.example.engine.CaptionAiResult
import com.example.engine.ClipTranscriptionResult
import com.example.media.ActiveCaptionState
import com.example.media.CaptionRenderer
import com.example.media.MediaProbe
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.CaptionStyleHelper
import com.example.model.ExportPreset
import com.example.model.NormalizedCropRect
import com.example.model.SplitLayout
import com.example.model.SplitLayoutHelper
import com.example.model.VideoResolution
import com.example.ui.VnixUiState
import com.example.ui.components.CaptionEditorSection
import com.example.ui.components.MetricChip
import com.example.ui.components.formatDurationSec
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, UnstableApi::class)
@Composable
fun EditorScreen(
    uiState: VnixUiState,
    onSelectVideo: (String) -> Unit,
    onSelectClip: (String?) -> Unit,
    onGoToImport: () -> Unit = {},
    onDetectSpeechSlots: (videoId: String, startSec: Float, endSec: Float, onResult: (List<CaptionSegment>) -> Unit) -> Unit,
    onTranscribeAudio: (videoId: String, startSec: Float, endSec: Float, maxWords: Int, languageTag: String, onProgress: (String) -> Unit, onResult: (ClipTranscriptionResult) -> Unit) -> Unit,
    onAutoSyncScript: (videoId: String, startSec: Float, endSec: Float, rawText: String, maxWords: Int, onResult: (List<CaptionSegment>) -> Unit) -> Unit,
    onGenerateAiOrSampleCaptions: (clipDurationSec: Float, onResult: (CaptionAiResult) -> Unit) -> Unit,
    onSaveClip: (
        clipId: String?,
        videoId: String,
        title: String,
        startSec: Float,
        endSec: Float,
        resolution: String,
        autoFollow: Boolean,
        zoom: Float,
        offsetX: Float,
        offsetY: Float,
        layoutMode: String,
        splitLayout: SplitLayout,
        captions: List<CaptionSegment>,
        captionStyle: CaptionStyle
    ) -> Unit,
    onDeleteClip: (String) -> Unit,
    onExportSingle: (
        clipId: String?,
        videoId: String,
        title: String,
        startSec: Float,
        endSec: Float,
        resolution: String,
        autoFollow: Boolean,
        zoom: Float,
        offsetX: Float,
        offsetY: Float,
        layoutMode: String,
        splitLayout: SplitLayout,
        captions: List<CaptionSegment>,
        captionStyle: CaptionStyle,
        preset: ExportPreset
    ) -> Unit
) {
    val context = LocalContext.current
    val activeVideo = uiState.activeVideo
    val activeClip = uiState.activeClip
    val videoClips = remember(uiState.clips, activeVideo?.id) {
        if (activeVideo == null) emptyList() else uiState.clips.filter { it.videoId == activeVideo.id }
    }
    val splitJsonParser = remember { Json { ignoreUnknownKeys = true } }
    val textMeasurer = rememberTextMeasurer()

    // Preserves requested start playhead when clicking "Novo" while switching from an existing clip
    var pendingNewClipStartSec by remember { mutableStateOf<Float?>(null) }

    var clipTitle by remember(activeClip?.id, activeVideo?.id) {
        mutableStateOf(activeClip?.title ?: "Clipe Manual")
    }
    var startSec by remember(activeClip?.id, activeVideo?.id) {
        val init = activeClip?.startSec ?: pendingNewClipStartSec ?: 0f
        mutableFloatStateOf(init)
    }
    var endSec by remember(activeClip?.id, activeVideo?.id) {
        val dur = activeVideo?.durationSec ?: 30f
        val baseStart = activeClip?.startSec ?: pendingNewClipStartSec ?: 0f
        val targetLen = uiState.settings.targetClipDuration.toFloat()
        val init = activeClip?.endSec ?: (baseStart + targetLen).coerceAtMost(dur)
        mutableFloatStateOf(init)
    }
    var customDurInput by remember(activeClip?.id, activeVideo?.id) {
        val dur = activeVideo?.durationSec ?: 30f
        val baseStart = activeClip?.startSec ?: pendingNewClipStartSec ?: 0f
        val targetLen = uiState.settings.targetClipDuration.toFloat()
        val initEnd = activeClip?.endSec ?: (baseStart + targetLen).coerceAtMost(dur)
        mutableStateOf(((initEnd - baseStart).roundToInt().coerceAtLeast(1)).toString())
    }
    LaunchedEffect(activeClip?.id, activeVideo?.id) {
        if (activeClip == null && pendingNewClipStartSec != null && activeVideo != null) {
            val targetLen = uiState.settings.targetClipDuration.toFloat().coerceAtMost(activeVideo.durationSec)
            val s = pendingNewClipStartSec!!.coerceIn(0f, (activeVideo.durationSec - 1f).coerceAtLeast(0f))
            val e = (s + targetLen).coerceAtMost(activeVideo.durationSec)
            startSec = s
            endSec = e
            customDurInput = ((e - s).roundToInt().coerceAtLeast(1)).toString()
            pendingNewClipStartSec = null
        }
    }

    var resolutionId by remember(activeClip?.id, activeVideo?.id) {
        mutableStateOf(activeClip?.resolution ?: uiState.settings.defaultResolution.id)
    }
    var splitLayout by remember(activeClip?.id, activeVideo?.id) {
        val initial = activeClip?.splitJson
            ?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { splitJsonParser.decodeFromString<SplitLayout>(raw) }.getOrNull() }
            ?: if (activeVideo != null) {
                SplitLayoutHelper.defaultLayout(activeVideo.width, activeVideo.height)
            } else {
                SplitLayout()
            }
        mutableStateOf(SplitLayoutHelper.clampLayout(initial))
    }
    var selectedSplitBox by remember(activeVideo?.id) { mutableStateOf("face") }
    var captions by remember(activeClip?.id, activeVideo?.id) {
        val initial = activeClip?.captionsJson
            ?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { splitJsonParser.decodeFromString<List<CaptionSegment>>(raw) }.getOrNull() }
            ?: emptyList()
        mutableStateOf(initial)
    }
    var captionStyle by remember(activeClip?.id, activeVideo?.id) {
        val initial = activeClip?.captionStyleJson
            ?.takeIf { it.isNotBlank() }
            ?.let { raw -> runCatching { splitJsonParser.decodeFromString<CaptionStyle>(raw) }.getOrNull() }
            ?: CaptionStyle()
        mutableStateOf(CaptionStyleHelper.clampStyle(initial))
    }
    var aiCaptionNotice by remember(activeClip?.id, activeVideo?.id) { mutableStateOf<String?>(null) }
    val captionTypeface = remember(captionStyle.fontId, captionStyle.bold) {
        CaptionRenderer.loadTypeface(context, captionStyle.fontId, captionStyle.bold)
    }
    var exportPreset by remember { mutableStateOf(ExportPreset.SHORTS) }

    var isPlaying by remember { mutableStateOf(false) }
    var currentTimeSec by remember { mutableFloatStateOf(startSec) }
    var segmentPlayActive by remember { mutableStateOf(false) }
    var loopSegment by remember { mutableStateOf(false) }
    var playerError by remember(activeVideo?.uriString) { mutableStateOf<String?>(null) }
    var isBuffering by remember(activeVideo?.uriString) { mutableStateOf(false) }
    var hasRenderedFirstFrame by remember(activeVideo?.uriString) { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var lastPreparedUri by remember { mutableStateOf<String?>(null) }
    var playWarmupUntilMs by remember { mutableLongStateOf(0L) }
    var lastSeekAtMs by remember { mutableLongStateOf(0L) }
    var segmentSeekLockUntilMs by remember { mutableLongStateOf(0L) }
    var pendingSyncedPlay by remember { mutableStateOf(false) }
    var seekRevision by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    val isLiteMode = uiState.settings.liteMode
    val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1500, 6000, 300, 500)
            .build()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    val startPlayAtMs: (Long?) -> Unit = { seekTargetMs ->
        val nowMs = SystemClock.elapsedRealtime()
        exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
        playWarmupUntilMs = nowMs + 550L
        if (seekTargetMs != null) {
            exoPlayer.pause()
            pendingSyncedPlay = true
            lastSeekAtMs = nowMs
            segmentSeekLockUntilMs = nowMs + 450L
            exoPlayer.seekTo(seekTargetMs)
            seekRevision++
        } else if (exoPlayer.playbackState == Player.STATE_BUFFERING || !hasRenderedFirstFrame) {
            exoPlayer.pause()
            pendingSyncedPlay = true
            seekRevision++
        } else {
            pendingSyncedPlay = false
            exoPlayer.play()
        }
    }

    val previewBufferBitmap = remember(isLiteMode) {
        val w = if (isLiteMode) 240 else 320
        val h = if (isLiteMode) 135 else 180
        Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
    }
    val previewImageBitmap = remember(previewBufferBitmap) {
        previewBufferBitmap.asImageBitmap()
    }
    var previewTick by remember { mutableIntStateOf(0) }
    var pendingCaptureCount by remember { mutableIntStateOf(0) }

    val textureView = remember(context, exoPlayer) {
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    exoPlayer.setVideoTextureView(this@apply)
                    pendingCaptureCount = 2
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    pendingCaptureCount = 2
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    hasRenderedFirstFrame = false
                    pendingCaptureCount = 2
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                    if (!hasRenderedFirstFrame) {
                        hasRenderedFirstFrame = true
                    }
                }
            }
        }
    }

    DisposableEffect(previewBufferBitmap) {
        onDispose { previewBufferBitmap.recycle() }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                pendingSyncedPlay = false
                segmentPlayActive = false
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(exoPlayer, previewBufferBitmap) {
        val captureNow = {
            if (textureView.isAvailable && textureView.width > 0 && textureView.height > 0 && !previewBufferBitmap.isRecycled) {
                runCatching {
                    textureView.getBitmap(previewBufferBitmap)
                    previewTick++
                }
            }
        }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    playWarmupUntilMs = SystemClock.elapsedRealtime() + 550L
                } else if (hasRenderedFirstFrame) {
                    pendingCaptureCount = 2
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playerError = null
                    pendingCaptureCount = 2
                    if (!exoPlayer.isPlaying && !pendingSyncedPlay) {
                        textureView.post { captureNow() }
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                playerError = null
                pendingCaptureCount = 2
                if (!exoPlayer.isPlaying && !pendingSyncedPlay) {
                    textureView.post { captureNow() }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                isPlaying = false
                pendingSyncedPlay = false
                segmentPlayActive = false
                playerError = "Não foi possível abrir este vídeo (${error.errorCodeName}). Toque em Recarregar ou reimporte."
            }
        }
        exoPlayer.addListener(listener)
        exoPlayer.setVideoTextureView(textureView)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.clearVideoTextureView(textureView)
            exoPlayer.release()
        }
    }

    LaunchedEffect(pendingSyncedPlay, seekRevision) {
        if (pendingSyncedPlay) {
            val deadlineMs = SystemClock.elapsedRealtime() + 1800L
            delay(35L)
            while (pendingSyncedPlay && SystemClock.elapsedRealtime() < deadlineMs) {
                val ready = exoPlayer.playbackState == Player.STATE_READY && hasRenderedFirstFrame
                if (ready) break
                delay(25L)
            }
            if (pendingSyncedPlay && playerError == null) {
                val nowMs = SystemClock.elapsedRealtime()
                playWarmupUntilMs = nowMs + 550L
                segmentSeekLockUntilMs = maxOf(segmentSeekLockUntilMs, nowMs + 350L)
                pendingSyncedPlay = false
                exoPlayer.play()
            } else {
                pendingSyncedPlay = false
            }
        }
    }

    LaunchedEffect(activeVideo?.uriString, reloadNonce) {
        pendingSyncedPlay = false
        segmentPlayActive = false
        if (activeVideo != null) {
            playerError = null
            hasRenderedFirstFrame = false
            isBuffering = true
            val uri = Uri.parse(activeVideo.uriString)
            val readable = withContext(Dispatchers.IO) {
                MediaProbe.isVideoUriReadable(context, uri)
            }
            if (!readable) {
                isBuffering = false
                lastPreparedUri = null
                exoPlayer.clearMediaItems()
                playerError = "O acesso a este vídeo expirou ao reiniciar o app. Reimporte o vídeo na aba Importar."
            } else {
                exoPlayer.setVideoTextureView(textureView)
                exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                exoPlayer.setMediaItem(MediaProbe.buildMediaItem(uri))
                exoPlayer.prepare()
                lastSeekAtMs = SystemClock.elapsedRealtime()
                exoPlayer.seekTo((startSec * 1000f).toLong())
                lastPreparedUri = activeVideo.uriString
                currentTimeSec = startSec
                pendingCaptureCount = 2
            }
        } else {
            playerError = null
            hasRenderedFirstFrame = false
            isBuffering = false
            lastPreparedUri = null
            exoPlayer.clearMediaItems()
        }
    }

    LaunchedEffect(activeClip?.id) {
        pendingSyncedPlay = false
        segmentPlayActive = false
        if (activeClip != null && playerError == null && activeVideo != null) {
            if (lastPreparedUri == activeVideo.uriString && exoPlayer.playbackState != Player.STATE_IDLE) {
                val targetMs = (activeClip.startSec * 1000f).toLong()
                if (kotlin.math.abs(exoPlayer.currentPosition - targetMs) > 150L) {
                    exoPlayer.pause()
                    exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                    lastSeekAtMs = SystemClock.elapsedRealtime()
                    exoPlayer.seekTo(targetMs)
                    pendingCaptureCount = 2
                }
                currentTimeSec = activeClip.startSec
            }
        }
    }

    LaunchedEffect(activeVideo?.id, isLiteMode, previewBufferBitmap, playerError) {
        var lastPosMs = -1L
        var lastCaptureMs = 0L
        val safeDurSec = activeVideo?.durationSec?.coerceAtLeast(0.5f) ?: 1f
        val captureMinIntervalMs = if (isLiteMode) 220L else 140L
        while (true) {
            if (activeVideo != null && playerError == null) {
                val nowMs = SystemClock.elapsedRealtime()
                val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val posSec = (posMs / 1000f).coerceIn(0f, safeDurSec)
                if (!pendingSyncedPlay && kotlin.math.abs(currentTimeSec - posSec) > 0.02f) {
                    currentTimeSec = posSec
                }
                if (segmentPlayActive && !pendingSyncedPlay && nowMs >= segmentSeekLockUntilMs && posSec >= endSec) {
                    if (loopSegment) {
                        startPlayAtMs((startSec * 1000f).toLong())
                    } else {
                        exoPlayer.pause()
                        segmentPlayActive = false
                    }
                }
                if (posMs != lastPosMs) {
                    lastPosMs = posMs
                    if (hasRenderedFirstFrame && !isPlaying) {
                        pendingCaptureCount = maxOf(pendingCaptureCount, 2)
                    }
                }
                val isReadyOrFrame = hasRenderedFirstFrame && exoPlayer.playbackState == Player.STATE_READY
                val pastWarmup = nowMs >= lastSeekAtMs + 180L && (!isPlaying || nowMs >= playWarmupUntilMs)
                val captureDue = if (isPlaying) {
                    pastWarmup && (nowMs - lastCaptureMs >= captureMinIntervalMs)
                } else {
                    !pendingSyncedPlay && nowMs >= lastSeekAtMs + 120L && pendingCaptureCount > 0
                }
                if (isReadyOrFrame && captureDue && textureView.isAvailable && textureView.width > 0 && textureView.height > 0 && !previewBufferBitmap.isRecycled) {
                    runCatching {
                        textureView.getBitmap(previewBufferBitmap)
                        lastCaptureMs = nowMs
                        if (pendingCaptureCount > 0) pendingCaptureCount--
                        previewTick++
                    }
                }
            }
            delay(if (isPlaying) 75L else 170L)
        }
    }

    var videoMenuExpanded by remember { mutableStateOf(false) }
    var clipMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Video + Clip Selector Card
        Card(
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, VnixBorder),
            colors = CardDefaults.cardColors(containerColor = VnixCard),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExposedDropdownMenuBox(
                    expanded = videoMenuExpanded,
                    onExpandedChange = { if (uiState.videos.isNotEmpty()) videoMenuExpanded = it }
                ) {
                    OutlinedTextField(
                        value = activeVideo?.name ?: "Importe um vídeo primeiro",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Vídeo") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(videoMenuExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = videoMenuExpanded,
                        onDismissRequest = { videoMenuExpanded = false }
                    ) {
                        uiState.videos.forEach { v ->
                            DropdownMenuItem(
                                text = { Text("${v.name} (${formatDurationSec(v.durationSec)})") },
                                onClick = {
                                    onSelectVideo(v.id)
                                    videoMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ExposedDropdownMenuBox(
                        expanded = clipMenuExpanded,
                        onExpandedChange = { if (videoClips.isNotEmpty()) clipMenuExpanded = it },
                        modifier = Modifier.weight(1f)
                    ) {
                        OutlinedTextField(
                            value = activeClip?.let { "${it.title} (${formatDurationSec(it.startSec)} - ${formatDurationSec(it.endSec)})" }
                                ?: "Novo corte manual",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Clipe / Momento") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(clipMenuExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        )
                        ExposedDropdownMenu(
                            expanded = clipMenuExpanded,
                            onDismissRequest = { clipMenuExpanded = false }
                        ) {
                            videoClips.forEach { c ->
                                DropdownMenuItem(
                                    text = { Text("${c.title} (${formatDurationSec(c.startSec)}-${formatDurationSec(c.endSec)})") },
                                    onClick = {
                                        pendingNewClipStartSec = null
                                        onSelectClip(c.id)
                                        clipMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val targetStart = if (activeVideo != null) {
                                val targetLen = uiState.settings.targetClipDuration.toFloat().coerceAtMost(activeVideo.durationSec)
                                if (activeVideo.durationSec - currentTimeSec < 2f) {
                                    (activeVideo.durationSec - targetLen).coerceAtLeast(0f)
                                } else {
                                    currentTimeSec.coerceIn(0f, (activeVideo.durationSec - 1f).coerceAtLeast(0f))
                                }
                            } else 0f
                            pendingNewClipStartSec = targetStart
                            if (activeClip == null && activeVideo != null) {
                                val targetLen = uiState.settings.targetClipDuration.toFloat().coerceAtMost(activeVideo.durationSec)
                                clipTitle = "Clipe Manual"
                                startSec = targetStart
                                endSec = (targetStart + targetLen).coerceAtMost(activeVideo.durationSec)
                                customDurInput = ((endSec - startSec).roundToInt().coerceAtLeast(1)).toString()
                                pendingNewClipStartSec = null
                            } else {
                                onSelectClip(null)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("new_manual_clip_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Novo")
                    }
                }
            }
        }

        if (activeVideo == null) {
            Card(
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, VnixBorder),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Filled.Movie,
                        contentDescription = null,
                        tint = VnixCyan,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Nenhum vídeo selecionado",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Importe um vídeo da Galeria ou Arquivos para cortar e enquadrar em Rosto + jogo 9:16.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = onGoToImport) {
                        Text("Importar Vídeo")
                    }
                }
            }
        } else {
            val clampedSplit = SplitLayoutHelper.clampLayout(splitLayout)

            val saveArgs: () -> Unit = {
                onSaveClip(
                    activeClip?.id,
                    activeVideo.id,
                    clipTitle,
                    startSec,
                    endSec,
                    resolutionId,
                    false,
                    1.0f,
                    0f,
                    0f,
                    SplitLayoutHelper.MODE_SPLIT,
                    clampedSplit,
                    captions,
                    captionStyle
                )
            }

            val playerSection: @Composable (Modifier) -> Unit = { mod ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, VnixBorder),
                    colors = CardDefaults.cardColors(containerColor = VnixCard),
                    modifier = mod
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("1. Player e Corte Preciso", style = MaterialTheme.typography.titleMedium)
                            PlaybackTimeChip(
                                currentTimeProvider = { currentTimeSec },
                                totalDurationSec = activeVideo.durationSec
                            )
                        }

                        // Interactive Video Stage with ROSTO (Blue) and JOGO (Green) framing boxes
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(
                                    (activeVideo.width.toFloat() / activeVideo.height.coerceAtLeast(1))
                                        .coerceIn(0.56f, 2.2f)
                                )
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black)
                                .pointerInput(activeVideo.id) {
                                    detectTapGestures { tapOffset ->
                                        val nx = (tapOffset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                        val ny = (tapOffset.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                        val fRect = SplitLayoutHelper.faceRect(splitLayout)
                                        val gRect = SplitLayoutHelper.gameRect(splitLayout)
                                        val inFace = nx in fRect.left..fRect.right && ny in fRect.top..fRect.bottom
                                        val inGame = nx in gRect.left..gRect.right && ny in gRect.top..gRect.bottom
                                        when {
                                            inFace && !inGame -> selectedSplitBox = "face"
                                            inGame && !inFace -> selectedSplitBox = "game"
                                            inFace && inGame -> {
                                                val dFace = hypot(nx - fRect.centerX, ny - fRect.centerY)
                                                val dGame = hypot(nx - gRect.centerX, ny - gRect.centerY)
                                                selectedSplitBox = if (dFace <= dGame) "face" else "game"
                                            }
                                        }
                                    }
                                }
                                .pointerInput(activeVideo.id) {
                                    detectTransformGestures { _, pan, zoomChange, _ ->
                                        if (pan == Offset.Zero && zoomChange == 1f) return@detectTransformGestures
                                        val dx = pan.x / size.width.toFloat().coerceAtLeast(1f)
                                        val dy = pan.y / size.height.toFloat().coerceAtLeast(1f)
                                        val cur = splitLayout
                                        val updated = if (selectedSplitBox == "face") {
                                            cur.copy(
                                                faceCx = cur.faceCx + dx,
                                                faceCy = cur.faceCy + dy,
                                                faceW = cur.faceW * zoomChange,
                                                faceH = cur.faceH * zoomChange
                                            )
                                        } else {
                                            cur.copy(
                                                gameCx = cur.gameCx + dx,
                                                gameCy = cur.gameCy + dy,
                                                gameW = cur.gameW * zoomChange,
                                                gameH = cur.gameH * zoomChange
                                            )
                                        }
                                        splitLayout = SplitLayoutHelper.clampLayout(updated)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            AndroidView(
                                factory = { textureView },
                                update = { tv ->
                                    if (tv.isAvailable && !hasRenderedFirstFrame) {
                                        exoPlayer.setVideoTextureView(tv)
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("split_overlay_canvas")
                            ) {
                                val fRect = SplitLayoutHelper.faceRect(clampedSplit)
                                val gRect = SplitLayoutHelper.gameRect(clampedSplit)
                                if (selectedSplitBox == "face") {
                                    drawSplitOverlayBox(gRect, "JOGO", VnixEmerald, isSelected = false, textMeasurer)
                                    drawSplitOverlayBox(fRect, "ROSTO", VnixPrimary, isSelected = true, textMeasurer)
                                } else {
                                    drawSplitOverlayBox(fRect, "ROSTO", VnixPrimary, isSelected = false, textMeasurer)
                                    drawSplitOverlayBox(gRect, "JOGO", VnixEmerald, isSelected = true, textMeasurer)
                                }
                            }
                            if (isBuffering && !hasRenderedFirstFrame && playerError == null) {
                                CircularProgressIndicator(color = VnixCyan)
                            }
                            if (playerError != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color(0xDD070A12))
                                        .padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = playerError ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = VnixCoral
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(onClick = { reloadNonce++ }) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Recarregar Vídeo")
                                    }
                                }
                            }
                        }

                        // Scrubber + Trim Range Bar
                        val safeDurationSec = activeVideo.durationSec.coerceAtLeast(0.5f)
                        PlaybackScrubber(
                            currentTimeProvider = { currentTimeSec },
                            durationSec = safeDurationSec,
                            onSeek = { v ->
                                pendingSyncedPlay = false
                                segmentPlayActive = false
                                currentTimeSec = v
                                exoPlayer.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                                lastSeekAtMs = SystemClock.elapsedRealtime()
                                exoPlayer.seekTo((v * 1000f).toLong())
                            }
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape)
                                .background(VnixBg)
                        ) {
                            val dur = activeVideo.durationSec.coerceAtLeast(0.5f)
                            val leftFrac = (startSec / dur).coerceIn(0f, 1f)
                            val widthFrac = ((endSec - startSec) / dur).coerceIn(0.02f, 1f - leftFrac)
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawRect(
                                    color = VnixCyan,
                                    topLeft = Offset(leftFrac * size.width, 0f),
                                    size = Size(widthFrac * size.width, size.height)
                                )
                            }
                        }

                        // Transport Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val frameStep = 1f / activeVideo.fps.coerceIn(15f, 60f)
                            IconButton(onClick = {
                                pendingSyncedPlay = false
                                exoPlayer.pause()
                                exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                                val t = (currentTimeSec - frameStep).coerceAtLeast(0f)
                                lastSeekAtMs = SystemClock.elapsedRealtime()
                                exoPlayer.seekTo((t * 1000f).toLong())
                                currentTimeSec = t
                            }) {
                                Icon(Icons.Filled.SkipPrevious, contentDescription = "-1 Quadro")
                            }
                            IconButton(onClick = {
                                pendingSyncedPlay = false
                                exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                                val t = (currentTimeSec - 1f).coerceAtLeast(0f)
                                lastSeekAtMs = SystemClock.elapsedRealtime()
                                exoPlayer.seekTo((t * 1000f).toLong())
                                currentTimeSec = t
                            }) {
                                Icon(Icons.Filled.FastRewind, contentDescription = "-1 segundo")
                            }
                            Button(
                                onClick = {
                                    segmentPlayActive = false
                                    if (isPlaying || pendingSyncedPlay) {
                                        pendingSyncedPlay = false
                                        exoPlayer.pause()
                                    } else {
                                        val targetSeek = if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                            currentTimeSec = startSec
                                            (startSec * 1000f).toLong()
                                        } else {
                                            null
                                        }
                                        startPlayAtMs(targetSeek)
                                    }
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("editor_play_pause_button")
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "Pausar" else "Reproduzir"
                                )
                            }
                            IconButton(onClick = {
                                pendingSyncedPlay = false
                                exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                                val t = (currentTimeSec + 1f).coerceAtMost(activeVideo.durationSec)
                                lastSeekAtMs = SystemClock.elapsedRealtime()
                                exoPlayer.seekTo((t * 1000f).toLong())
                                currentTimeSec = t
                            }) {
                                Icon(Icons.Filled.FastForward, contentDescription = "+1 segundo")
                            }
                            IconButton(onClick = {
                                pendingSyncedPlay = false
                                exoPlayer.pause()
                                exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                                val t = (currentTimeSec + frameStep).coerceAtMost(activeVideo.durationSec)
                                lastSeekAtMs = SystemClock.elapsedRealtime()
                                exoPlayer.seekTo((t * 1000f).toLong())
                                currentTimeSec = t
                            }) {
                                Icon(Icons.Filled.SkipNext, contentDescription = "+1 Quadro")
                            }
                        }

                        // Cut Range Controls
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    startSec = currentTimeSec.coerceAtMost((activeVideo.durationSec - 0.5f).coerceAtLeast(0f))
                                    if (endSec <= startSec + 0.5f) {
                                        endSec = (startSec + uiState.settings.targetClipDuration.toFloat())
                                            .coerceAtMost(activeVideo.durationSec)
                                    }
                                    customDurInput = ((endSec - startSec).roundToInt().coerceAtLeast(1)).toString()
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("mark_in_button")
                            ) {
                                Text("Marcar In [ (${formatDurationSec(startSec)})")
                            }
                            OutlinedButton(
                                onClick = {
                                    endSec = currentTimeSec.coerceAtLeast((startSec + 0.5f).coerceAtMost(activeVideo.durationSec))
                                    customDurInput = ((endSec - startSec).roundToInt().coerceAtLeast(1)).toString()
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("mark_out_button")
                            ) {
                                Text("Marcar Out ] (${formatDurationSec(endSec)})")
                            }
                            OutlinedButton(
                                onClick = {
                                    val needSeek = kotlin.math.abs(currentTimeSec - startSec) >= 0.2f ||
                                        exoPlayer.playbackState == Player.STATE_ENDED
                                    segmentPlayActive = true
                                    if (needSeek) {
                                        currentTimeSec = startSec
                                        startPlayAtMs((startSec * 1000f).toLong())
                                    } else {
                                        startPlayAtMs(null)
                                    }
                                },
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Reproduzir Trecho")
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Checkbox(checked = loopSegment, onCheckedChange = { loopSegment = it })
                                Text("Loop", style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        val applyCustomDurationSec: (Float) -> Unit = { targetLen ->
                            val maxClipDur = activeVideo.durationSec.coerceAtLeast(1f)
                            val clampedLen = targetLen.coerceIn(1f, maxClipDur)
                            var newStart = startSec.coerceIn(0f, (maxClipDur - 0.5f).coerceAtLeast(0f))
                            var newEnd = newStart + clampedLen
                            if (newEnd > activeVideo.durationSec) {
                                newEnd = activeVideo.durationSec
                                newStart = (newEnd - clampedLen).coerceAtLeast(0f)
                            }
                            startSec = newStart
                            endSec = newEnd
                            customDurInput = ((newEnd - newStart).roundToInt().coerceAtLeast(1)).toString()
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(VnixBg)
                                .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val currentClipLen = (endSec - startSec).coerceAtLeast(0f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Duração do Corte", style = MaterialTheme.typography.titleSmall)
                                MetricChip(
                                    label = "${"%.1f".format(currentClipLen)}s",
                                    accentColor = VnixCyan
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(15, 30, 45, 60).forEach { sec ->
                                    FilterChip(
                                        selected = kotlin.math.abs(currentClipLen - sec) < 0.25f,
                                        onClick = { applyCustomDurationSec(sec.toFloat()) },
                                        label = { Text("${sec}s") }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { applyCustomDurationSec((currentClipLen - 1f).coerceAtLeast(1f)) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier.height(48.dp)
                                ) { Text("-1s") }
                                OutlinedTextField(
                                    value = customDurInput,
                                    onValueChange = { raw -> customDurInput = raw.filter { it.isDigit() }.take(3) },
                                    label = { Text("Segundos") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("editor_custom_duration_input")
                                )
                                OutlinedButton(
                                    onClick = {
                                        val parsed = customDurInput.toFloatOrNull()
                                        if (parsed != null && parsed >= 1f) applyCustomDurationSec(parsed)
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("editor_apply_duration_button")
                                ) { Text("Aplicar") }
                                OutlinedButton(
                                    onClick = { applyCustomDurationSec(currentClipLen + 1f) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier.height(48.dp)
                                ) { Text("+1s") }
                            }
                        }

                        OutlinedTextField(
                            value = clipTitle,
                            onValueChange = { clipTitle = it },
                            label = { Text("Título do Clipe") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = saveArgs,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("save_clip_button")
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Salvar Clipe")
                            }
                            if (activeClip != null) {
                                OutlinedButton(
                                    onClick = { onDeleteClip(activeClip.id) },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VnixCoral),
                                    border = BorderStroke(1.dp, VnixCoral.copy(alpha = 0.5f)),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Excluir clipe")
                                }
                            }
                        }
                    }
                }
            }

            val rightColumnCards: @Composable (Modifier) -> Unit = { mod ->
                Column(
                    modifier = mod,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 2. Rosto + Jogo Framing Card (Exclusive Mode)
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, VnixBorder),
                        colors = CardDefaults.cardColors(containerColor = VnixCard),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("2. Rosto + Jogo (9:16)", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "Webcam em cima • Gameplay embaixo",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        splitLayout = SplitLayoutHelper.defaultLayout(
                                            activeVideo.width,
                                            activeVideo.height
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Filled.CenterFocusStrong, contentDescription = "Resetar caixas", modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Resetar")
                                }
                            }

                            val editingFace = selectedSplitBox == "face"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = editingFace,
                                    onClick = { selectedSplitBox = "face" },
                                    label = { Text("1 · Rosto (azul)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = VnixPrimary.copy(alpha = 0.28f),
                                        selectedLabelColor = Color.White
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = editingFace,
                                        selectedBorderColor = VnixPrimary,
                                        borderColor = VnixBorder
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("chip_edit_face")
                                )
                                FilterChip(
                                    selected = !editingFace,
                                    onClick = { selectedSplitBox = "game" },
                                    label = { Text("2 · Jogo (verde)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = VnixEmerald.copy(alpha = 0.28f),
                                        selectedLabelColor = Color.White
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = !editingFace,
                                        selectedBorderColor = VnixEmerald,
                                        borderColor = VnixBorder
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("chip_edit_game")
                                )
                            }

                            Text(
                                text = if (editingFace) {
                                    "Toque no player acima e arraste/faça pinça na caixa azul até pegar o rosto."
                                } else {
                                    "Toque no player acima e arraste/faça pinça na caixa verde sobre a área do jogo."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            )

                            val curBoxW = (if (editingFace) clampedSplit.faceW else clampedSplit.gameW).coerceIn(0.04f, 1f)
                            val curBoxH = (if (editingFace) clampedSplit.faceH else clampedSplit.gameH).coerceIn(0.04f, 1f)
                            val activeColor = if (editingFace) VnixPrimary else VnixEmerald

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Largura da caixa", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        text = "${(curBoxW * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = activeColor
                                    )
                                }
                                Slider(
                                    value = curBoxW,
                                    onValueChange = { newW ->
                                        val updated = if (editingFace) {
                                            clampedSplit.copy(faceW = newW)
                                        } else {
                                            clampedSplit.copy(gameW = newW)
                                        }
                                        splitLayout = SplitLayoutHelper.clampLayout(updated)
                                    },
                                    valueRange = 0.04f..1.0f,
                                    modifier = Modifier.testTag("split_box_width_slider")
                                )

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Altura da caixa", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        text = "${(curBoxH * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = activeColor
                                    )
                                }
                                Slider(
                                    value = curBoxH,
                                    onValueChange = { newH ->
                                        val updated = if (editingFace) {
                                            clampedSplit.copy(faceH = newH)
                                        } else {
                                            clampedSplit.copy(gameH = newH)
                                        }
                                        splitLayout = SplitLayoutHelper.clampLayout(updated)
                                    },
                                    valueRange = 0.04f..1.0f,
                                    modifier = Modifier.testTag("split_box_height_slider")
                                )

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Altura do rosto no corte", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        text = "${(clampedSplit.faceRatio * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = VnixPrimary
                                    )
                                }
                                Slider(
                                    value = clampedSplit.faceRatio.coerceIn(0.25f, 0.55f),
                                    onValueChange = { newRatio ->
                                        splitLayout = SplitLayoutHelper.clampLayout(
                                            clampedSplit.copy(faceRatio = newRatio)
                                        )
                                    },
                                    valueRange = 0.25f..0.55f,
                                    modifier = Modifier.testTag("split_face_ratio_slider")
                                )
                            }

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val isCover = clampedSplit.fitMode != SplitLayoutHelper.FIT_STRETCH
                                FilterChip(
                                    selected = isCover,
                                    onClick = { splitLayout = clampedSplit.copy(fitMode = SplitLayoutHelper.FIT_COVER) },
                                    label = { Text("Preencher (sem distorcer)") },
                                    modifier = Modifier.testTag("split_fit_cover_chip")
                                )
                                FilterChip(
                                    selected = !isCover,
                                    onClick = { splitLayout = clampedSplit.copy(fitMode = SplitLayoutHelper.FIT_STRETCH) },
                                    label = { Text("Esticar") },
                                    modifier = Modifier.testTag("split_fit_stretch_chip")
                                )
                            }

                            Text(
                                text = "Prévia Final 9:16 (Rosto + Jogo)",
                                style = MaterialTheme.typography.labelMedium,
                                color = VnixCyan
                            )
                            SplitPortraitPreviewCanvas(
                                previewTickProvider = { previewTick },
                                previewImageBitmap = previewImageBitmap,
                                previewBufferWidth = previewBufferBitmap.width,
                                previewBufferHeight = previewBufferBitmap.height,
                                isTextureAvailableProvider = { textureView.isAvailable && hasRenderedFirstFrame },
                                clampedSplit = clampedSplit,
                                videoWidth = activeVideo.width,
                                videoHeight = activeVideo.height,
                                relTimeProvider = { (currentTimeSec - startSec).coerceAtLeast(0f) },
                                isPlaying = isPlaying,
                                captions = captions,
                                captionStyle = captionStyle,
                                captionTypeface = captionTypeface
                            )
                        }
                    }

                    // 3. Captions Card
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, VnixBorder),
                        colors = CardDefaults.cardColors(containerColor = VnixCard),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("3. Legendas no Vídeo", style = MaterialTheme.typography.titleMedium)
                            CaptionEditorSection(
                                captions = captions,
                                captionStyle = captionStyle,
                                clipDurationSec = (endSec - startSec).coerceAtLeast(0.5f),
                                currentRelTimeProvider = { (currentTimeSec - startSec).coerceAtLeast(0f) },
                                isBusy = uiState.isTrackingMotion,
                                aiNotice = aiCaptionNotice,
                                onStyleChange = { captionStyle = CaptionStyleHelper.clampStyle(it) },
                                onCaptionsChange = { captions = it },
                                onDetectSpeechSlots = {
                                    aiCaptionNotice = null
                                    onDetectSpeechSlots(activeVideo.id, startSec, endSec) { slots ->
                                        captions = slots
                                        captionStyle = captionStyle.copy(enabled = true)
                                    }
                                },
                                onTranscribeAudio = { languageTag, onProgress ->
                                    aiCaptionNotice = null
                                    onTranscribeAudio(
                                        activeVideo.id,
                                        startSec,
                                        endSec,
                                        captionStyle.maxWordsPerChunk,
                                        languageTag,
                                        onProgress
                                    ) { res ->
                                        captions = res.segments
                                        aiCaptionNotice = if (res.usedPlaceholderSlots) res.statusMessage else null
                                        captionStyle = captionStyle.copy(enabled = true)
                                    }
                                },
                                onAutoSyncScript = { rawText ->
                                    onAutoSyncScript(
                                        activeVideo.id,
                                        startSec,
                                        endSec,
                                        rawText,
                                        captionStyle.maxWordsPerChunk
                                    ) { synced ->
                                        captions = synced
                                        captionStyle = captionStyle.copy(enabled = true)
                                    }
                                },
                                onDictatedText = { spoken ->
                                    onAutoSyncScript(
                                        activeVideo.id,
                                        startSec,
                                        endSec,
                                        spoken,
                                        captionStyle.maxWordsPerChunk
                                    ) { synced ->
                                        captions = synced
                                        captionStyle = captionStyle.copy(enabled = true)
                                    }
                                },
                                onGenerateAiOrSample = {
                                    val clipDur = (endSec - startSec).coerceAtLeast(0.5f)
                                    onGenerateAiOrSampleCaptions(clipDur) { res ->
                                        captions = res.segments
                                        aiCaptionNotice = res.notice
                                        captionStyle = captionStyle.copy(enabled = true)
                                    }
                                },
                                onSeekToRelSec = { relSec ->
                                    pendingSyncedPlay = false
                                    exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
                                    val target = (startSec + relSec).coerceIn(0f, activeVideo.durationSec)
                                    lastSeekAtMs = SystemClock.elapsedRealtime()
                                    exoPlayer.seekTo((target * 1000f).toLong())
                                    currentTimeSec = target
                                }
                            )
                        }
                    }

                    // 4. Single Export Card
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, VnixBorder),
                        colors = CardDefaults.cardColors(containerColor = VnixCard),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("4. Exportar Clipe 9:16", style = MaterialTheme.typography.titleMedium)

                            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Resolução 9:16", style = MaterialTheme.typography.bodySmall)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    VideoResolution.entries.forEach { res ->
                                        FilterChip(
                                            selected = resolutionId == res.id,
                                            onClick = { resolutionId = res.id },
                                            label = { Text(res.id) }
                                        )
                                    }
                                }
                                Text("Destino / Formato", style = MaterialTheme.typography.bodySmall)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ExportPreset.entries.forEach { p ->
                                        FilterChip(
                                            selected = exportPreset == p,
                                            onClick = { exportPreset = p },
                                            label = { Text(p.shortLabel) }
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    onExportSingle(
                                        activeClip?.id,
                                        activeVideo.id,
                                        clipTitle,
                                        startSec,
                                        endSec,
                                        resolutionId,
                                        false,
                                        1.0f,
                                        0f,
                                        0f,
                                        SplitLayoutHelper.MODE_SPLIT,
                                        clampedSplit,
                                        captions,
                                        captionStyle,
                                        exportPreset
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("export_single_clip_button")
                            ) {
                                Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Exportar 9:16 (${exportPreset.shortLabel})")
                            }
                        }
                    }
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isWide = maxWidth >= 820.dp
                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        playerSection(Modifier.weight(1.2f))
                        rightColumnCards(Modifier.weight(1f))
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        playerSection(Modifier.fillMaxWidth())
                        rightColumnCards(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawSplitOverlayBox(
    rect: NormalizedCropRect,
    label: String,
    color: Color,
    isSelected: Boolean,
    textMeasurer: TextMeasurer
) {
    val rx = rect.left * size.width
    val ry = rect.top * size.height
    val rw = rect.width * size.width
    val rh = rect.height * size.height

    drawRect(
        color = color.copy(alpha = if (isSelected) 0.16f else 0.06f),
        topLeft = Offset(rx, ry),
        size = Size(rw, rh)
    )
    drawRect(
        color = color,
        topLeft = Offset(rx, ry),
        size = Size(rw, rh),
        style = Stroke(width = if (isSelected) 5f else 2.5f)
    )

    if (isSelected) {
        val r = 6.5f
        drawCircle(color = color, radius = r, center = Offset(rx, ry))
        drawCircle(color = color, radius = r, center = Offset(rx + rw, ry))
        drawCircle(color = color, radius = r, center = Offset(rx, ry + rh))
        drawCircle(color = color, radius = r, center = Offset(rx + rw, ry + rh))
    }

    val measured = textMeasurer.measure(
        text = label,
        style = TextStyle(
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    )
    val padX = 6f
    val padY = 3f
    val pillW = measured.size.width + padX * 2f
    val pillH = measured.size.height + padY * 2f
    val pillX = (rx + 4f).coerceIn(0f, (size.width - pillW).coerceAtLeast(0f))
    val pillY = (ry + 4f).coerceIn(0f, (size.height - pillH).coerceAtLeast(0f))

    drawRoundRect(
        color = color.copy(alpha = 0.9f),
        topLeft = Offset(pillX, pillY),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(6f, 6f)
    )
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(pillX + padX, pillY + padY)
    )
}

@Composable
private fun SplitPortraitPreviewCanvas(
    previewTickProvider: () -> Int,
    previewImageBitmap: ImageBitmap,
    previewBufferWidth: Int,
    previewBufferHeight: Int,
    isTextureAvailableProvider: () -> Boolean,
    clampedSplit: SplitLayout,
    videoWidth: Int,
    videoHeight: Int,
    relTimeProvider: () -> Float,
    isPlaying: Boolean,
    captions: List<CaptionSegment>,
    captionStyle: CaptionStyle,
    captionTypeface: Typeface
) {
    Canvas(
        modifier = Modifier
            .width(198.dp)
            .height(352.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF030509))
            .border(2.dp, VnixPrimary, RoundedCornerShape(14.dp))
            .testTag("split_live_preview_canvas")
    ) {
        val tick = previewTickProvider()
        val outWInt = size.width.roundToInt().coerceAtLeast(1)
        val outHInt = size.height.roundToInt().coerceAtLeast(2)
        val splitY = (size.height * clampedSplit.faceRatio)
            .roundToInt()
            .coerceIn(1, outHInt - 1)

        if (tick > 0 && isTextureAvailableProvider()) {
            val fRect = SplitLayoutHelper.effectiveFaceSampleRect(
                clampedSplit,
                videoWidth,
                videoHeight
            )
            val gRect = SplitLayoutHelper.effectiveGameSampleRect(
                clampedSplit,
                videoWidth,
                videoHeight
            )

            val fx = (fRect.left * previewBufferWidth).roundToInt().coerceIn(0, previewBufferWidth - 1)
            val fy = (fRect.top * previewBufferHeight).roundToInt().coerceIn(0, previewBufferHeight - 1)
            val fw = (fRect.width * previewBufferWidth).roundToInt().coerceIn(1, previewBufferWidth - fx)
            val fh = (fRect.height * previewBufferHeight).roundToInt().coerceIn(1, previewBufferHeight - fy)
            drawImage(
                image = previewImageBitmap,
                srcOffset = IntOffset(fx, fy),
                srcSize = IntSize(fw, fh),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(outWInt, splitY)
            )

            val gx = (gRect.left * previewBufferWidth).roundToInt().coerceIn(0, previewBufferWidth - 1)
            val gy = (gRect.top * previewBufferHeight).roundToInt().coerceIn(0, previewBufferHeight - 1)
            val gw = (gRect.width * previewBufferWidth).roundToInt().coerceIn(1, previewBufferWidth - gx)
            val gh = (gRect.height * previewBufferHeight).roundToInt().coerceIn(1, previewBufferHeight - gy)
            drawImage(
                image = previewImageBitmap,
                srcOffset = IntOffset(gx, gy),
                srcSize = IntSize(gw, gh),
                dstOffset = IntOffset(0, splitY),
                dstSize = IntSize(outWInt, outHInt - splitY)
            )
        }

        drawLine(
            color = Color.White.copy(alpha = 0.55f),
            start = Offset(0f, splitY.toFloat()),
            end = Offset(size.width, splitY.toFloat()),
            strokeWidth = 2f
        )
        drawRect(
            color = VnixPrimary.copy(alpha = 0.35f),
            topLeft = Offset(0f, 0f),
            size = Size(size.width, splitY.toFloat()),
            style = Stroke(width = 2f)
        )
        drawRect(
            color = VnixEmerald.copy(alpha = 0.35f),
            topLeft = Offset(0f, splitY.toFloat()),
            size = Size(size.width, size.height - splitY.toFloat()),
            style = Stroke(width = 2f)
        )

        val resolvedCapState = CaptionRenderer.resolvePreviewState(captions, relTimeProvider(), captionStyle, isPlaying)
            ?: if (captionStyle.enabled && !isPlaying && captions.none { it.text.isNotBlank() }) {
                val safeStyle = CaptionStyleHelper.clampStyle(captionStyle)
                val sample = if (safeStyle.uppercase) "EXEMPLO DE LEGENDA" else "Exemplo de legenda"
                ActiveCaptionState(
                    segmentIndex = 0,
                    segment = CaptionSegment("preview", 0f, 2f, "Exemplo de legenda"),
                    words = sample.split(" "),
                    activeWordIndex = if (safeStyle.karaokeHighlight) 1 else -1
                )
            } else {
                null
            }
        if (resolvedCapState != null) {
            drawIntoCanvas { canvas ->
                CaptionRenderer.drawCaptionOnCanvas(
                    canvas = canvas.nativeCanvas,
                    widthPx = size.width.roundToInt(),
                    heightPx = size.height.roundToInt(),
                    state = resolvedCapState,
                    rawStyle = captionStyle,
                    typeface = captionTypeface
                )
            }
        }
    }
}

@Composable
private fun PlaybackTimeChip(
    currentTimeProvider: () -> Float,
    totalDurationSec: Float
) {
    MetricChip(
        label = "${formatDurationSec(currentTimeProvider())} / ${formatDurationSec(totalDurationSec)}",
        accentColor = VnixCyan
    )
}

@Composable
private fun PlaybackScrubber(
    currentTimeProvider: () -> Float,
    durationSec: Float,
    onSeek: (Float) -> Unit
) {
    Slider(
        value = currentTimeProvider().coerceIn(0f, durationSec),
        onValueChange = onSeek,
        valueRange = 0f..durationSec
    )
}
