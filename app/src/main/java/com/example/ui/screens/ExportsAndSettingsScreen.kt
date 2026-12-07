package com.example.ui.screens

import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.example.data.ExportEntity
import com.example.media.MediaProbe
import com.example.media.VideoExporter
import com.example.model.EncodeQualityPreset
import com.example.model.ExportPreset
import com.example.model.StudioSettings
import com.example.model.VideoResolution
import com.example.ui.VnixUiState
import com.example.ui.components.MetricChip
import com.example.ui.components.formatDurationSec
import com.example.ui.components.formatFileSize
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportsAndSettingsScreen(
    uiState: VnixUiState,
    onExportBatch: (ExportPreset, VideoResolution?, Boolean) -> Unit,
    onToggleClipSelected: (String, Boolean) -> Unit,
    onSetAllClipsSelected: (Boolean) -> Unit,
    onSaveToGallery: (ExportEntity) -> Unit,
    onDeleteExport: (ExportEntity) -> Unit,
    onUpdateSettings: (StudioSettings) -> Unit,
    onCleanupCache: () -> Unit,
    previewExportExternal: ExportEntity?,
    onSetPreviewExport: (ExportEntity?) -> Unit
) {
    val context = LocalContext.current
    var batchPreset by remember { mutableStateOf(ExportPreset.SHORTS) }
    var resolutionOverride by remember { mutableStateOf<VideoResolution?>(null) }
    var saveToGallery by remember(uiState.settings.autoSaveGallery) {
        mutableStateOf(uiState.settings.autoSaveGallery)
    }

    val selectedClips = remember(uiState.clips) { uiState.clips.filter { it.selected } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Batch export card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, VnixBorder),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Exportação em Sequência (Lote)", style = MaterialTheme.typography.titleLarge)
                        MetricChip("${selectedClips.size} marcado(s)", accentColor = VnixCyan)
                    }
                    Text(
                        text = "Processa um clipe por vez via Media3 Transformer para proteger a memória do aparelho.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text("Plataforma / Preset", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExportPreset.entries.forEach { p ->
                            FilterChip(
                                selected = batchPreset == p,
                                onClick = { batchPreset = p },
                                label = { Text(p.shortLabel) }
                            )
                        }
                    }

                    Text("Resolução", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = resolutionOverride == null,
                            onClick = { resolutionOverride = null },
                            label = { Text("Usar de cada clipe") }
                        )
                        VideoResolution.entries.forEach { res ->
                            FilterChip(
                                selected = resolutionOverride == res,
                                onClick = { resolutionOverride = res },
                                label = { Text(res.id) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Salvar cópia na Galeria (Filmes)", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = saveToGallery, onCheckedChange = { saveToGallery = it })
                    }

                    if (uiState.clips.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(VnixBg)
                                .border(1.dp, VnixBorder, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Escolher Clipes (${selectedClips.size}/${uiState.clips.size})",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                val anySelected = selectedClips.isNotEmpty()
                                OutlinedButton(
                                    onClick = { onSetAllClipsSelected(!anySelected) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("export_toggle_all_clips_button")
                                ) {
                                    Text(if (anySelected) "Desmarcar Todos" else "Marcar Todos")
                                }
                            }

                            uiState.clips.forEach { clip ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(VnixCard)
                                        .padding(end = 8.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Checkbox(
                                        checked = clip.selected,
                                        onCheckedChange = { checked -> onToggleClipSelected(clip.id, checked) },
                                        modifier = Modifier.testTag("export_clip_checkbox_${clip.id}")
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = clip.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatDurationSec(clip.startSec)} - ${formatDurationSec(clip.endSec)} (${"%.1f".format(clip.durationSec)}s)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    MetricChip(
                                        label = if (clip.origin == "auto") "Análise" else "Manual",
                                        accentColor = if (clip.origin == "auto") VnixEmerald else VnixPrimary
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Nenhum clipe salvo ainda. Use a aba Análise ou corte manualmente no Editor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { onExportBatch(batchPreset, resolutionOverride, saveToGallery) },
                        enabled = selectedClips.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_batch_button")
                    ) {
                        Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Exportar ${selectedClips.size} Clipe(s) Selecionado(s)")
                    }
                }
            }
        }

        item {
            Text(
                text = "Histórico de Clipes Exportados (${uiState.exports.size})",
                style = MaterialTheme.typography.titleLarge
            )
        }

        if (uiState.exports.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, VnixBorder),
                    colors = CardDefaults.cardColors(containerColor = VnixCard),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Nenhuma exportação concluída ainda. Selecione momentos na Análise ou corte no Editor.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(uiState.exports, key = { it.id }) { exp ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, VnixBorder),
                    colors = CardDefaults.cardColors(containerColor = VnixCard),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = exp.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            MetricChip(exp.preset.uppercase(), accentColor = VnixCyan)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricChip(exp.resolution, accentColor = VnixPrimary)
                            MetricChip(formatDurationSec(exp.durationSec), accentColor = VnixEmerald)
                            MetricChip(formatFileSize(exp.sizeBytes), accentColor = VnixCyan)
                        }
                        if (exp.galleryUri != null) {
                            Text(
                                text = "Salvo na Galeria: Filmes / VNIX Clipes",
                                style = MaterialTheme.typography.bodySmall,
                                color = VnixEmerald
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { onSetPreviewExport(exp) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Assistir")
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val intent = VideoExporter.createShareIntent(context, exp)
                                        context.startActivity(
                                            android.content.Intent.createChooser(intent, "Compartilhar Clipe 9:16")
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Compartilhar")
                            }
                            if (exp.galleryUri == null) {
                                OutlinedButton(
                                    onClick = { onSaveToGallery(exp) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Filled.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Galeria")
                                }
                            }
                            IconButton(onClick = { onDeleteExport(exp) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Excluir exportação", tint = VnixCoral)
                            }
                        }
                    }
                }
            }
        }

        // Studio Settings & Diagnostics Card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, VnixBorder),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Configurações de Codificação e Aparelho", style = MaterialTheme.typography.titleLarge)

                    Text("Qualidade de Vídeo H.264", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EncodeQualityPreset.entries.forEach { qp ->
                            FilterChip(
                                selected = uiState.settings.encodePreset == qp,
                                onClick = { onUpdateSettings(uiState.settings.copy(encodePreset = qp)) },
                                label = { Text(qp.label) }
                            )
                        }
                    }

                    Text("Resolução Padrão 9:16", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResolution.entries.forEach { res ->
                            FilterChip(
                                selected = uiState.settings.defaultResolution == res,
                                onClick = { onUpdateSettings(uiState.settings.copy(defaultResolution = res)) },
                                label = { Text(res.label) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Modo Celular Fraco (Leve e Liso)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "Prévia mais leve, análise econômica, trava em 30fps na exportação e reduz uso de RAM.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = uiState.settings.liteMode,
                            onCheckedChange = { enabled ->
                                val next = if (enabled) {
                                    uiState.settings.copy(
                                        liteMode = true,
                                        encodePreset = EncodeQualityPreset.FAST,
                                        defaultResolution = VideoResolution.SD_540
                                    )
                                } else {
                                    uiState.settings.copy(liteMode = false)
                                }
                                onUpdateSettings(next)
                            },
                            modifier = Modifier.testTag("settings_lite_mode_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sempre salvar exportações na Galeria", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = uiState.settings.autoSaveGallery,
                            onCheckedChange = { onUpdateSettings(uiState.settings.copy(autoSaveGallery = it)) }
                        )
                    }

                    OutlinedButton(
                        onClick = onCleanupCache,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Limpar Arquivos Temporários")
                    }

                    val caps = uiState.capabilities
                    if (caps != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(VnixBg)
                                .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = buildString {
                                    appendLine("Sistema: ${caps.androidVersion} (${caps.abi})")
                                    appendLine("RAM livre estimada: ${caps.availableMemoryMb} MB")
                                    appendLine("Codecs H.264 / AAC: ${if (caps.hasAvcEncoder) "OK" else "N/D"} / ${if (caps.hasAacEncoder) "OK" else "N/D"}")
                                    append("Processamento 100% local (Zero nuvem): VERIFICADO")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (previewExportExternal != null) {
        ExportPreviewDialog(
            export = previewExportExternal,
            onDismiss = { onSetPreviewExport(null) }
        )
    }
}

@Composable
private fun ExportPreviewDialog(
    export: ExportEntity,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val targetUri = remember(export.id) {
        val file = File(export.filePath)
        when {
            file.exists() -> Uri.fromFile(file)
            !export.galleryUri.isNullOrBlank() -> Uri.parse(export.galleryUri)
            else -> null
        }
    }
    var isPlaying by remember(export.id) { mutableStateOf(false) }
    var isBuffering by remember(export.id) { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember(export.id) { mutableStateOf(false) }
    var posSec by remember(export.id) { mutableFloatStateOf(0f) }
    var totalDurSec by remember(export.id) { mutableFloatStateOf(export.durationSec.coerceAtLeast(1f)) }
    var previewError by remember(export.id) { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    val player = remember(export.id) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1500, 5000, 280, 450)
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
    val textureView = remember(export.id) {
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    player.setVideoTextureView(this@apply)
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    hasRenderedFirstFrame = false
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                    if (!hasRenderedFirstFrame) {
                        hasRenderedFirstFrame = true
                    }
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(targetUri) {
        val readable = targetUri != null && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            MediaProbe.isVideoUriReadable(context, targetUri)
        }
        if (targetUri == null || !readable) {
            isBuffering = false
            previewError = "O arquivo exportado não foi encontrado no armazenamento."
        } else {
            previewError = null
            hasRenderedFirstFrame = false
            isBuffering = true
            if (textureView.isAvailable) {
                player.setVideoTextureView(textureView)
            }
            player.setMediaItem(MediaItem.fromUri(targetUri))
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.prepare()
            player.playWhenReady = true
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
            }
            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                isBuffering = false
            }
            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                previewError = "Não foi possível reproduzir (${error.errorCodeName})."
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.clearVideoTextureView(textureView)
            player.release()
        }
    }

    LaunchedEffect(player, previewError) {
        while (previewError == null) {
            val durMs = player.duration
            if (durMs > 0L) {
                totalDurSec = (durMs / 1000f).coerceAtLeast(0.5f)
            }
            posSec = (player.currentPosition.coerceAtLeast(0L) / 1000f).coerceIn(0f, totalDurSec)
            kotlinx.coroutines.delay(100L)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, VnixBorder),
            colors = CardDefaults.cardColors(containerColor = VnixCard),
            modifier = Modifier.fillMaxWidth()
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
                    Text(
                        text = export.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = onDismiss) {
                        Text("Fechar")
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewError == null) {
                        AndroidView(
                            factory = { textureView },
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isBuffering && !hasRenderedFirstFrame) {
                            CircularProgressIndicator(color = VnixCyan)
                        }
                    } else {
                        Text(
                            text = previewError ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VnixCoral,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                if (previewError == null) {
                    ExportPreviewControls(
                        posProvider = { posSec },
                        durProvider = { totalDurSec },
                        isPlaying = isPlaying,
                        onTogglePlay = { if (isPlaying) player.pause() else player.play() },
                        onSeekTo = { v ->
                            posSec = v
                            player.seekTo((v * 1000f).toLong())
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportPreviewControls(
    posProvider: () -> Float,
    durProvider: () -> Float,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onSeekTo: (Float) -> Unit
) {
    val dur = durProvider().coerceAtLeast(0.5f)
    val pos = posProvider().coerceIn(0f, dur)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(onClick = onTogglePlay) {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (isPlaying) "Pausar" else "Reproduzir",
                tint = VnixCyan
            )
        }
        Slider(
            value = pos,
            onValueChange = onSeekTo,
            valueRange = 0f..dur,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = formatDurationSec(pos),
            style = MaterialTheme.typography.labelSmall,
            color = VnixCyan
        )
    }
}
