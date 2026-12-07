package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ClipEntity
import com.example.model.AnalysisFocusMode
import com.example.ui.VnixUiState
import com.example.ui.components.ActivityTimelineCanvas
import com.example.ui.components.MetricChip
import com.example.ui.components.formatDurationSec
import com.example.ui.theme.VnixAmber
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AnalysisScreen(
    uiState: VnixUiState,
    onSelectVideo: (String) -> Unit,
    onRunAnalysis: (videoId: String, silenceDb: Int, targetDurationSec: Int, maxClips: Int, exactDuration: Boolean, focusMode: AnalysisFocusMode) -> Unit,
    onToggleClipSelected: (String, Boolean) -> Unit,
    onSelectAllClips: (String, Boolean) -> Unit,
    onOpenClipInEditor: (String) -> Unit,
    onDeleteClip: (String) -> Unit,
    onGoToExports: () -> Unit,
    onGoToImport: () -> Unit = {}
) {
    val activeVideo = uiState.activeVideo
    var silenceDb by remember(uiState.settings.silenceDb) { mutableIntStateOf(uiState.settings.silenceDb) }
    var targetDur by remember(uiState.settings.targetClipDuration) { mutableIntStateOf(uiState.settings.targetClipDuration) }
    var customDurText by remember(uiState.settings.targetClipDuration) { mutableStateOf(uiState.settings.targetClipDuration.toString()) }
    var exactDuration by remember(uiState.settings.exactClipDuration) { mutableStateOf(uiState.settings.exactClipDuration) }
    var maxClips by remember(uiState.settings.maxAutoClips) { mutableIntStateOf(uiState.settings.maxAutoClips) }
    var focusMode by remember(uiState.settings.analysisFocus) { mutableStateOf(uiState.settings.analysisFocus) }
    var videoMenuExpanded by remember { mutableStateOf(false) }

    val videoClips = remember(uiState.clips, activeVideo?.id) {
        if (activeVideo == null) emptyList()
        else uiState.clips.filter { it.videoId == activeVideo.id }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, VnixBorder),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Análise Inteligente de Áudio e Movimento",
                        style = MaterialTheme.typography.titleLarge
                    )

                    ExposedDropdownMenuBox(
                        expanded = videoMenuExpanded,
                        onExpandedChange = { if (uiState.videos.isNotEmpty()) videoMenuExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = activeVideo?.let { "${it.name} (${formatDurationSec(it.durationSec)})" }
                                ?: "Nenhum vídeo importado",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Vídeo Selecionado") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = videoMenuExpanded) },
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

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Limiar de Silêncio", style = MaterialTheme.typography.bodySmall)
                            Text("$silenceDb dB", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                        }
                        Slider(
                            value = silenceDb.toFloat(),
                            onValueChange = { silenceDb = it.toInt() },
                            valueRange = -55f..-12f
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Duração do Clipe", style = MaterialTheme.typography.bodySmall)
                            Text("${targetDur}s", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(15, 30, 45, 60, 90).forEach { sec ->
                                FilterChip(
                                    selected = targetDur == sec,
                                    onClick = {
                                        targetDur = sec
                                        customDurText = sec.toString()
                                    },
                                    label = { Text("${sec}s") }
                                )
                            }
                        }
                        Slider(
                            value = targetDur.toFloat(),
                            onValueChange = { v ->
                                val sec = v.toInt().coerceIn(5, 180)
                                targetDur = sec
                                customDurText = sec.toString()
                            },
                            valueRange = 5f..180f,
                            modifier = Modifier.testTag("analysis_target_duration_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    targetDur = (targetDur - 1).coerceIn(5, 180)
                                    customDurText = targetDur.toString()
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) { Text("-1s") }
                            OutlinedTextField(
                                value = customDurText,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(3)
                                    customDurText = digits
                                    digits.toIntOrNull()?.let { parsed ->
                                        if (parsed in 5..180) targetDur = parsed
                                    }
                                },
                                label = { Text("Segundos (5–180)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("analysis_custom_duration_input")
                            )
                            OutlinedButton(
                                onClick = {
                                    targetDur = (targetDur + 1).coerceIn(5, 180)
                                    customDurText = targetDur.toString()
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) { Text("+1s") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Duração Exata (${targetDur}s = ${targetDur}s)", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = if (exactDuration) "Mantém o tempo exato sem esticar" else "Ajuste livre nas pausas de silêncio",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = exactDuration,
                                onCheckedChange = { exactDuration = it },
                                modifier = Modifier.testTag("analysis_exact_duration_switch")
                            )
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Máx. de Sugestões", style = MaterialTheme.typography.bodySmall)
                            Text("$maxClips clipes", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                        }
                        Slider(
                            value = maxClips.toFloat(),
                            onValueChange = { maxClips = it.toInt() },
                            valueRange = 1f..15f
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Foco da Análise Inteligente", style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnalysisFocusMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = focusMode == mode,
                                    onClick = { focusMode = mode },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                        Text(
                            text = focusMode.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = {
                            if (activeVideo != null) {
                                val resolvedDur = customDurText.toIntOrNull()?.coerceIn(5, 180) ?: targetDur
                                targetDur = resolvedDur
                                customDurText = resolvedDur.toString()
                                onRunAnalysis(activeVideo.id, silenceDb, resolvedDur, maxClips, exactDuration, focusMode)
                            }
                        },
                        enabled = activeVideo != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("run_analysis_button")
                    ) {
                        Icon(Icons.Filled.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Analisar Vídeo Localmente")
                    }

                    if (activeVideo == null) {
                        OutlinedButton(
                            onClick = onGoToImport,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Importar Vídeo Primeiro")
                        }
                    }

                    Text(
                        text = "Análise local inteligente de gritos/picos de voz, movimentação corporal, gancho inicial (3s) e cortes de cena — com duração exata preservada.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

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
                    Text("Mapa de Atividade do Vídeo", style = MaterialTheme.typography.titleMedium)

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LegendDot("Áudio/Atividade", VnixPrimary)
                        LegendDot("Movimento", VnixEmerald)
                        LegendDot("Cena", VnixAmber)
                        LegendDot("Silêncio", VnixCoral)
                    }

                    ActivityTimelineCanvas(analysis = uiState.activeAnalysis)

                    val analysis = uiState.activeAnalysis
                    if (analysis != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MetricChip("Silêncio: ${analysis.totalSilenceSec}s", accentColor = VnixCoral)
                            MetricChip("Cenas: ${analysis.sceneChangesCount}", accentColor = VnixAmber)
                            MetricChip("Média RMS: ${analysis.avgRmsDb} dB", accentColor = VnixPrimary)
                            MetricChip("Pico Máx: ${analysis.peakMaxDb} dB", accentColor = VnixEmerald)
                        }
                    } else {
                        Text(
                            text = "Execute a análise para visualizar o gráfico de energia e cortes de cena.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Melhores Momentos (${videoClips.size})",
                    style = MaterialTheme.typography.titleLarge
                )
                if (activeVideo != null && videoClips.isNotEmpty()) {
                    val anySelected = videoClips.any { it.selected }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onSelectAllClips(activeVideo.id, !anySelected) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("analysis_toggle_all_clips_button")
                        ) {
                            Text(if (anySelected) "Desmarcar Todos" else "Marcar Todos")
                        }
                        Button(
                            onClick = onGoToExports,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("analysis_batch_export_button")
                        ) {
                            Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Exportar")
                        }
                    }
                }
            }
        }

        if (videoClips.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, VnixBorder),
                    colors = CardDefaults.cardColors(containerColor = VnixCard),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Nenhuma sugestão gerada para este vídeo ainda. Toque em Analisar Vídeo Localmente acima.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(videoClips, key = { it.id }) { clip ->
                SuggestedClipCard(
                    clip = clip,
                    onToggleSelect = { checked -> onToggleClipSelected(clip.id, checked) },
                    onEdit = { onOpenClipInEditor(clip.id) },
                    onDelete = { onDeleteClip(clip.id) }
                )
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SuggestedClipCard(
    clip: ClipEntity,
    onToggleSelect: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (clip.selected) VnixCyan.copy(alpha = 0.5f) else VnixBorder),
        colors = CardDefaults.cardColors(containerColor = VnixCard),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Checkbox(
                        checked = clip.selected,
                        onCheckedChange = onToggleSelect
                    )
                    Text(
                        text = clip.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (clip.score != null) {
                    Surface(
                        color = VnixEmerald.copy(alpha = 0.16f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, VnixEmerald.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "Nota ${clip.score}/100",
                            style = MaterialTheme.typography.labelMedium,
                            color = VnixEmerald,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                } else {
                    MetricChip("Manual", accentColor = VnixPrimary)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricChip(
                    "${formatDurationSec(clip.startSec)} - ${formatDurationSec(clip.endSec)} (${"%.1f".format(clip.durationSec)}s)",
                    accentColor = VnixCyan
                )
                MetricChip(clip.resolution, accentColor = VnixPrimary)
            }

            if (clip.reason.isNotBlank()) {
                Text(
                    text = clip.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Filled.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Editar & Enquadrar 9:16")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Excluir clipe", tint = VnixCoral)
                }
            }
        }
    }
}
