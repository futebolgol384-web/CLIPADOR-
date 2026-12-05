package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.engine.MotionTracker
import com.example.model.ExportPreset
import com.example.model.VideoResolution
import com.example.ui.VnixUiState
import com.example.ui.components.MetricChip
import com.example.ui.components.formatDurationSec
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixPrimary
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    uiState: VnixUiState,
    onSelectVideo: (String) -> Unit,
    onSelectClip: (String?) -> Unit,
    onRecalculateTrack: (videoId: String, startSec: Float, endSec: Float) -> Unit,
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
        offsetY: Float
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
        preset: ExportPreset
    ) -> Unit
) {
    val context = LocalContext.current
    val activeVideo = uiState.activeVideo
    val activeClip = uiState.activeClip
    val videoClips = remember(uiState.clips, activeVideo?.id) {
        if (activeVideo == null) emptyList() else uiState.clips.filter { it.videoId == activeVideo.id }
    }

    var clipTitle by remember(activeClip?.id, activeVideo?.id) {
        mutableStateOf(activeClip?.title ?: "Clipe Manual")
    }
    var startSec by remember(activeClip?.id, activeVideo?.id) {
        mutableFloatStateOf(activeClip?.startSec ?: 0f)
    }
    var endSec by remember(activeClip?.id, activeVideo?.id) {
        mutableFloatStateOf(activeClip?.endSec ?: (activeVideo?.durationSec?.coerceAtMost(30f) ?: 15f))
    }
    var resolutionId by remember(activeClip?.id, activeVideo?.id) {
        mutableStateOf(activeClip?.resolution ?: uiState.settings.defaultResolution.id)
    }
    var autoFollow by remember(activeClip?.id, activeVideo?.id) {
        mutableStateOf(activeClip?.autoFollow ?: true)
    }
    var zoom by remember(activeClip?.id, activeVideo?.id) {
        mutableFloatStateOf(activeClip?.zoom ?: 1.0f)
    }
    var offsetX by remember(activeClip?.id, activeVideo?.id) {
        mutableFloatStateOf(activeClip?.offsetX ?: 0f)
    }
    var offsetY by remember(activeClip?.id, activeVideo?.id) {
        mutableFloatStateOf(activeClip?.offsetY ?: 0f)
    }
    var exportPreset by remember { mutableStateOf(ExportPreset.SHORTS) }

    var isPlaying by remember { mutableStateOf(false) }
    var currentTimeSec by remember { mutableFloatStateOf(startSec) }
    var segmentPlayActive by remember { mutableStateOf(false) }
    var loopSegment by remember { mutableStateOf(false) }

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build()
    }
    val textureView = remember(context) {
        TextureView(context)
    }
    val previewBufferBitmap = remember {
        Bitmap.createBitmap(320, 180, Bitmap.Config.RGB_565)
    }
    var previewTick by remember { mutableIntStateOf(0) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        exoPlayer.addListener(listener)
        exoPlayer.setVideoTextureView(textureView)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.clearVideoTextureView(textureView)
            exoPlayer.release()
            previewBufferBitmap.recycle()
        }
    }

    LaunchedEffect(activeVideo?.uriString) {
        if (activeVideo != null) {
            exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(activeVideo.uriString)))
            exoPlayer.prepare()
            exoPlayer.seekTo((startSec * 1000f).toLong())
            currentTimeSec = startSec
        } else {
            exoPlayer.clearMediaItems()
        }
    }

    LaunchedEffect(activeClip?.id) {
        if (activeClip != null) {
            exoPlayer.seekTo((activeClip.startSec * 1000f).toLong())
            currentTimeSec = activeClip.startSec
            if (activeClip.autoFollow && uiState.activeTrack.isEmpty() && activeVideo != null) {
                onRecalculateTrack(activeVideo.id, activeClip.startSec, activeClip.endSec)
            }
        }
    }

    // Poll player position & refresh live 9:16 portrait preview
    LaunchedEffect(activeVideo?.id, isPlaying, zoom, offsetX, offsetY, autoFollow) {
        while (true) {
            if (activeVideo != null) {
                val posSec = (exoPlayer.currentPosition / 1000f).coerceIn(0f, activeVideo.durationSec)
                currentTimeSec = posSec
                if (segmentPlayActive && posSec >= endSec) {
                    if (loopSegment) {
                        exoPlayer.seekTo((startSec * 1000f).toLong())
                    } else {
                        exoPlayer.pause()
                        segmentPlayActive = false
                    }
                }
                if (textureView.isAvailable && textureView.width > 0 && textureView.height > 0) {
                    runCatching {
                        textureView.getBitmap(previewBufferBitmap)
                        previewTick++
                    }
                }
            }
            delay(if (isPlaying) 50L else 180L)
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
        // Top video + clip selector card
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
                                        onSelectClip(c.id)
                                        clipMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onSelectClip(null)
                            if (activeVideo != null) {
                                clipTitle = "Clipe Manual"
                                startSec = currentTimeSec
                                endSec = (currentTimeSec + 15f).coerceAtMost(activeVideo.durationSec)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                        modifier = Modifier.testTag("new_manual_clip_button")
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
                Text(
                    text = "Nenhum vídeo selecionado. Importe um vídeo na aba Importar para usar o editor 9:16.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            val cropBox = MotionTracker.computeCropBox(activeVideo.width, activeVideo.height, zoom)
            val focusPair = if (autoFollow && uiState.activeTrack.isNotEmpty()) {
                val (tfx, tfy) = MotionTracker.interpolateTrackAt(
                    uiState.activeTrack,
                    (currentTimeSec - startSec).coerceAtLeast(0f)
                )
                (tfx + offsetX * 0.35f).coerceIn(0f, 1f) to (tfy + offsetY * 0.35f).coerceIn(0f, 1f)
            } else {
                (0.5f + offsetX * 0.5f).coerceIn(0f, 1f) to (0.5f + offsetY * 0.5f).coerceIn(0f, 1f)
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isWide = maxWidth >= 820.dp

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
                                Text("Player e Corte Preciso", style = MaterialTheme.typography.titleMedium)
                                MetricChip(
                                    "${formatDurationSec(currentTimeSec)} / ${formatDurationSec(activeVideo.durationSec)}",
                                    accentColor = VnixCyan
                                )
                            }

                            // Source Video Stage + Live 9:16 Crop Overlay
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(
                                        (activeVideo.width.toFloat() / activeVideo.height.coerceAtLeast(1))
                                            .coerceIn(0.56f, 2.2f)
                                    )
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center
                            ) {
                                AndroidView(
                                    factory = { textureView },
                                    modifier = Modifier.fillMaxSize()
                                )
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val (cx, cy) = MotionTracker.cropXYFromFocus(
                                        activeVideo.width,
                                        activeVideo.height,
                                        cropBox.cropWidth,
                                        cropBox.cropHeight,
                                        focusPair.first,
                                        focusPair.second
                                    )
                                    val rx = (cx.toFloat() / activeVideo.width) * size.width
                                    val ry = (cy.toFloat() / activeVideo.height) * size.height
                                    val rw = (cropBox.cropWidth.toFloat() / activeVideo.width) * size.width
                                    val rh = (cropBox.cropHeight.toFloat() / activeVideo.height) * size.height
                                    drawRect(
                                        color = VnixCyan,
                                        topLeft = Offset(rx, ry),
                                        size = Size(rw, rh),
                                        style = Stroke(width = 3f)
                                    )
                                }
                            }

                            // Scrubber + Selection Range Bar
                            Slider(
                                value = currentTimeSec.coerceIn(0f, activeVideo.durationSec),
                                onValueChange = { v ->
                                    segmentPlayActive = false
                                    currentTimeSec = v
                                    exoPlayer.seekTo((v * 1000f).toLong())
                                },
                                valueRange = 0f..activeVideo.durationSec.coerceAtLeast(0.5f)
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
                                    exoPlayer.pause()
                                    val t = (currentTimeSec - frameStep).coerceAtLeast(0f)
                                    exoPlayer.seekTo((t * 1000f).toLong())
                                    currentTimeSec = t
                                }) {
                                    Icon(Icons.Filled.SkipPrevious, contentDescription = "-1 Quadro")
                                }
                                IconButton(onClick = {
                                    val t = (currentTimeSec - 1f).coerceAtLeast(0f)
                                    exoPlayer.seekTo((t * 1000f).toLong())
                                    currentTimeSec = t
                                }) {
                                    Icon(Icons.Filled.FastRewind, contentDescription = "-1 segundo")
                                }
                                Button(
                                    onClick = {
                                        segmentPlayActive = false
                                        if (isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    },
                                    modifier = Modifier.testTag("editor_play_pause_button")
                                ) {
                                    Icon(
                                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) "Pausar" else "Reproduzir"
                                    )
                                }
                                IconButton(onClick = {
                                    val t = (currentTimeSec + 1f).coerceAtMost(activeVideo.durationSec)
                                    exoPlayer.seekTo((t * 1000f).toLong())
                                    currentTimeSec = t
                                }) {
                                    Icon(Icons.Filled.FastForward, contentDescription = "+1 segundo")
                                }
                                IconButton(onClick = {
                                    exoPlayer.pause()
                                    val t = (currentTimeSec + frameStep).coerceAtMost(activeVideo.durationSec)
                                    exoPlayer.seekTo((t * 1000f).toLong())
                                    currentTimeSec = t
                                }) {
                                    Icon(Icons.Filled.SkipNext, contentDescription = "+1 Quadro")
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        startSec = currentTimeSec.coerceAtMost((activeVideo.durationSec - 0.5f).coerceAtLeast(0f))
                                        if (endSec <= startSec + 0.5f) {
                                            endSec = (startSec + 15f).coerceAtMost(activeVideo.durationSec)
                                        }
                                        if (autoFollow) onRecalculateTrack(activeVideo.id, startSec, endSec)
                                    },
                                    modifier = Modifier.testTag("mark_in_button")
                                ) {
                                    Text("Marcar In [ (${formatDurationSec(startSec)})")
                                }
                                OutlinedButton(
                                    onClick = {
                                        endSec = currentTimeSec.coerceAtLeast((startSec + 0.5f).coerceAtMost(activeVideo.durationSec))
                                        if (autoFollow) onRecalculateTrack(activeVideo.id, startSec, endSec)
                                    },
                                    modifier = Modifier.testTag("mark_out_button")
                                ) {
                                    Text("Marcar Out ] (${formatDurationSec(endSec)})")
                                }
                                OutlinedButton(
                                    onClick = {
                                        exoPlayer.seekTo((startSec * 1000f).toLong())
                                        segmentPlayActive = true
                                        exoPlayer.play()
                                    }
                                ) {
                                    Text("Reproduzir Trecho")
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = loopSegment, onCheckedChange = { loopSegment = it })
                                    Text("Loop", style = MaterialTheme.typography.bodySmall)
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
                                    onClick = {
                                        onSaveClip(
                                            activeClip?.id,
                                            activeVideo.id,
                                            clipTitle,
                                            startSec,
                                            endSec,
                                            resolutionId,
                                            autoFollow,
                                            zoom,
                                            offsetX,
                                            offsetY
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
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
                                        border = BorderStroke(1.dp, VnixCoral.copy(alpha = 0.5f))
                                    ) {
                                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Excluir clipe")
                                    }
                                }
                            }
                        }
                    }
                }

                val framingSection: @Composable (Modifier) -> Unit = { mod ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, VnixBorder),
                        colors = CardDefaults.cardColors(containerColor = VnixCard),
                        modifier = mod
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
                                Text("Enquadramento 9:16", style = MaterialTheme.typography.titleMedium)
                                MetricChip(
                                    label = when {
                                        uiState.isTrackingMotion -> "Rastreando..."
                                        autoFollow -> "Rastreamento Ativo"
                                        else -> "Modo Manual"
                                    },
                                    accentColor = VnixCyan
                                )
                            }

                            // Interactive 9:16 Portrait Canvas
                            Canvas(
                                modifier = Modifier
                                    .width(198.dp)
                                    .height(352.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF030509))
                                    .border(2.dp, VnixCyan, RoundedCornerShape(14.dp))
                                    .pointerInput(Unit) {
                                        detectDragGestures { change, dragAmount ->
                                            change.consume()
                                            offsetX = (offsetX - (dragAmount.x / size.width) * 1.4f).coerceIn(-1f, 1f)
                                            offsetY = (offsetY - (dragAmount.y / size.height) * 1.4f).coerceIn(-1f, 1f)
                                        }
                                    }
                            ) {
                                val tick = previewTick
                                if (tick >= 0 && textureView.isAvailable) {
                                    val bmpW = previewBufferBitmap.width
                                    val bmpH = previewBufferBitmap.height
                                    val bmpBox = MotionTracker.computeCropBox(bmpW, bmpH, zoom)
                                    val (sx, sy) = MotionTracker.cropXYFromFocus(
                                        bmpW,
                                        bmpH,
                                        bmpBox.cropWidth,
                                        bmpBox.cropHeight,
                                        focusPair.first,
                                        focusPair.second
                                    )
                                    drawImage(
                                        image = previewBufferBitmap.asImageBitmap(),
                                        srcOffset = IntOffset(sx, sy),
                                        srcSize = IntSize(bmpBox.cropWidth, bmpBox.cropHeight),
                                        dstOffset = IntOffset.Zero,
                                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                                    )
                                }
                                drawRect(
                                    color = Color.White.copy(alpha = 0.18f),
                                    topLeft = Offset(12f, 36f),
                                    size = Size(size.width - 24f, size.height - 96f),
                                    style = Stroke(width = 1.5f)
                                )
                            }

                            Text(
                                text = "Arraste sobre a prévia 9:16 para ajustar o enquadramento",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(VnixBg)
                                    .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Acompanhamento Automático", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Segue movimento principal automaticamente",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = autoFollow,
                                    onCheckedChange = { checked ->
                                        autoFollow = checked
                                        if (checked && uiState.activeTrack.isEmpty()) {
                                            onRecalculateTrack(activeVideo.id, startSec, endSec)
                                        }
                                    }
                                )
                            }

                            OutlinedButton(
                                onClick = { onRecalculateTrack(activeVideo.id, startSec, endSec) },
                                enabled = !uiState.isTrackingMotion,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Recalcular Rastreamento de Movimento")
                            }

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Zoom", style = MaterialTheme.typography.bodySmall)
                                    Text("${"%.2f".format(zoom)}x", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                                }
                                Slider(value = zoom, onValueChange = { zoom = it }, valueRange = 1.0f..2.5f)

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Posição Horizontal", style = MaterialTheme.typography.bodySmall)
                                    Text("${(offsetX * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                                }
                                Slider(value = offsetX, onValueChange = { offsetX = it }, valueRange = -1f..1f)

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Posição Vertical", style = MaterialTheme.typography.bodySmall)
                                    Text("${(offsetY * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                                }
                                Slider(value = offsetY, onValueChange = { offsetY = it }, valueRange = -1f..1f)
                            }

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

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        zoom = 1.0f
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                ) {
                                    Icon(Icons.Filled.CenterFocusStrong, contentDescription = "Centralizar")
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
                                            autoFollow,
                                            zoom,
                                            offsetX,
                                            offsetY,
                                            exportPreset
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("export_single_clip_button")
                                ) {
                                    Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Exportar 9:16")
                                }
                            }
                        }
                    }
                }

                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        playerSection(Modifier.weight(1.3f))
                        framingSection(Modifier.weight(0.9f))
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        playerSection(Modifier.fillMaxWidth())
                        framingSection(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
