package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AiProvider
import com.example.model.CaptionSegment
import com.example.ui.VnixUiState
import com.example.ui.components.MetricChip
import com.example.ui.components.formatDurationSec
import com.example.ui.theme.VnixAmber
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCardSoft
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCoralContainer
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary
import kotlinx.serialization.json.Json

private val aiScreenJson = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiLabScreen(
    uiState: VnixUiState,
    onSelectVideo: (String) -> Unit,
    onSelectClip: (String) -> Unit,
    onSaveAiConfig: (provider: AiProvider, groqKey: String, geminiKey: String) -> Unit,
    onClearAiKey: (AiProvider) -> Unit,
    onAnalyzeClipWithAi: (clipId: String) -> Unit,
    onApplyTitleToClip: (clipId: String, title: String) -> Unit,
    onOpenClipInEditor: (clipId: String) -> Unit,
    onCopyHashtagsFeedback: (String) -> Unit,
    onGoToAnalysis: () -> Unit,
    onGoToImport: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val activeVideo = uiState.activeVideo
    val videoClips = remember(uiState.clips, activeVideo?.id) {
        if (activeVideo == null) emptyList()
        else uiState.clips.filter { it.videoId == activeVideo.id }
    }
    val selectedClip = remember(videoClips, uiState.activeClipId) {
        videoClips.firstOrNull { it.id == uiState.activeClipId } ?: videoClips.firstOrNull()
    }
    val clipCaptions = remember(selectedClip?.captionsJson) {
        val raw = selectedClip?.captionsJson
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { aiScreenJson.decodeFromString<List<CaptionSegment>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.text.isNotBlank() }
    }

    var selectedProvider by remember(uiState.settings.aiProvider) {
        mutableStateOf(uiState.settings.aiProvider)
    }
    var groqKeyDraft by remember(uiState.settings.groqApiKey) {
        mutableStateOf(uiState.settings.groqApiKey)
    }
    var geminiKeyDraft by remember(uiState.settings.geminiApiKey) {
        mutableStateOf(uiState.settings.geminiApiKey)
    }
    var showKey by remember { mutableStateOf(false) }
    var videoMenuExpanded by remember { mutableStateOf(false) }
    var clipMenuExpanded by remember { mutableStateOf(false) }

    val currentKeyDraft = when (selectedProvider) {
        AiProvider.GROQ -> groqKeyDraft
        AiProvider.GEMINI -> geminiKeyDraft
    }
    val savedKeyForProvider = when (selectedProvider) {
        AiProvider.GROQ -> uiState.settings.groqApiKey
        AiProvider.GEMINI -> uiState.settings.geminiApiKey
    }
    val hasSavedKey = savedKeyForProvider.isNotBlank()
    val aiState = uiState.aiLabState
    val aiResult = aiState.result

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Card 1: API Key Configuration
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                tint = VnixCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Chave da API (Modo IA)",
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                        MetricChip(
                            label = if (hasSavedKey) "Chave Ativa" else "Sem Chave",
                            accentColor = if (hasSavedKey) VnixEmerald else VnixAmber
                        )
                    }

                    Text(
                        text = "Você corta o clipe e coloca as legendas no Editor. Aqui a IA lê tudo e gera o melhor título, melhores # e a nota de viralização.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AiProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = selectedProvider == provider,
                                onClick = {
                                    selectedProvider = provider
                                    onSaveAiConfig(provider, groqKeyDraft, geminiKeyDraft)
                                },
                                label = { Text(provider.label) },
                                modifier = Modifier.testTag("ai_provider_chip_${provider.id}")
                            )
                        }
                    }

                    Surface(
                        color = VnixCardSoft,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VnixBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Chave grátis em ${selectedProvider.hintUrl} • escolha automática do melhor modelo liberado na sua chave.",
                            style = MaterialTheme.typography.labelSmall,
                            color = VnixCyan,
                            modifier = Modifier.padding(10.dp)
                        )
                    }

                    OutlinedTextField(
                        value = currentKeyDraft,
                        onValueChange = { newVal ->
                            when (selectedProvider) {
                                AiProvider.GROQ -> groqKeyDraft = newVal
                                AiProvider.GEMINI -> geminiKeyDraft = newVal
                            }
                        },
                        label = { Text("Sua Chave (${selectedProvider.label})") },
                        placeholder = {
                            Text(if (selectedProvider == AiProvider.GROQ) "gsk_..." else "AIza...")
                        },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showKey = !showKey },
                                modifier = Modifier.testTag("ai_toggle_key_visibility")
                            ) {
                                Icon(
                                    imageVector = if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showKey) "Ocultar chave" else "Mostrar chave"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_api_key_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveAiConfig(selectedProvider, groqKeyDraft, geminiKeyDraft)
                            },
                            enabled = currentKeyDraft.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_save_key_button")
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Salvar Chave")
                        }
                        OutlinedButton(
                            onClick = {
                                when (selectedProvider) {
                                    AiProvider.GROQ -> groqKeyDraft = ""
                                    AiProvider.GEMINI -> geminiKeyDraft = ""
                                }
                                onClearAiKey(selectedProvider)
                            },
                            enabled = currentKeyDraft.isNotBlank() || hasSavedKey,
                            modifier = Modifier.testTag("ai_clear_key_button")
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Limpar chave", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Limpar")
                        }
                    }
                }
            }
        }

        // Card 2: Select Clip to Evaluate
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
                        text = "Escolher Clipe para Avaliar",
                        style = MaterialTheme.typography.titleLarge
                    )

                    if (uiState.videos.isEmpty()) {
                        Text(
                            text = "Nenhum vídeo importado ainda. Importe um vídeo e crie clipes na Análise ou Editor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onGoToImport, modifier = Modifier.weight(1f)) {
                                Text("Importar Vídeo")
                            }
                            OutlinedButton(onClick = onGoToAnalysis, modifier = Modifier.weight(1f)) {
                                Text("Ir para Análise")
                            }
                        }
                    } else {
                        ExposedDropdownMenuBox(
                            expanded = videoMenuExpanded,
                            onExpandedChange = { videoMenuExpanded = it }
                        ) {
                            OutlinedTextField(
                                value = activeVideo?.let { "${it.name} (${formatDurationSec(it.durationSec)})" }
                                    ?: "Selecione um vídeo",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Vídeo") },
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

                        if (videoClips.isEmpty()) {
                            Text(
                                text = "Este vídeo ainda não tem clipes. Rode a Análise normal ou crie um corte no Editor primeiro.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onGoToAnalysis,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Gerar Clipes na Aba Análise")
                            }
                        } else {
                            ExposedDropdownMenuBox(
                                expanded = clipMenuExpanded,
                                onExpandedChange = { clipMenuExpanded = it }
                            ) {
                                OutlinedTextField(
                                    value = selectedClip?.let {
                                        "${it.title} (${formatDurationSec(it.startSec)} - ${formatDurationSec(it.endSec)})"
                                    } ?: "Selecione um clipe",
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("Clipe Selecionado") },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = clipMenuExpanded) },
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
                                            text = {
                                                Text(
                                                    "${c.title} (${formatDurationSec(c.startSec)} - ${formatDurationSec(c.endSec)})",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            onClick = {
                                                onSelectClip(c.id)
                                                clipMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }

                            if (selectedClip != null) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MetricChip(
                                        label = "${"%.1f".format(selectedClip.durationSec)}s",
                                        accentColor = VnixCyan
                                    )
                                    MetricChip(
                                        label = if (clipCaptions.isNotEmpty()) {
                                            "${clipCaptions.size} legendas no clipe"
                                        } else {
                                            "Sem legendas ainda"
                                        },
                                        accentColor = if (clipCaptions.isNotEmpty()) VnixEmerald else VnixAmber
                                    )
                                }

                                if (clipCaptions.isEmpty()) {
                                    OutlinedButton(
                                        onClick = { onOpenClipInEditor(selectedClip.id) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Filled.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Colocar Legendas no Editor Antes (Opcional)")
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    val clip = selectedClip ?: return@Button
                                    onSaveAiConfig(selectedProvider, groqKeyDraft, geminiKeyDraft)
                                    onAnalyzeClipWithAi(clip.id)
                                },
                                enabled = selectedClip != null && !aiState.isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_analyze_clip_button")
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (aiState.isLoading) "Analisando clipe..."
                                    else "Gerar Melhor Título, # e Nota Viral"
                                )
                            }

                            if (aiState.isLoading) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape),
                                        color = VnixCyan,
                                        trackColor = VnixBg
                                    )
                                    if (aiState.statusMessage.isNotBlank()) {
                                        Text(
                                            text = aiState.statusMessage,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = VnixCyan
                                        )
                                    }
                                }
                            }

                            if (!aiState.errorMessage.isNullOrBlank()) {
                                Surface(
                                    color = VnixCoralContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, VnixCoral.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = aiState.errorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card 3: Virality Score
        if (aiResult != null) {
            item {
                val scoreColor = when {
                    aiResult.viralScore >= 75 -> VnixEmerald
                    aiResult.viralScore >= 55 -> VnixAmber
                    else -> VnixCoral
                }
                Card(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.45f)),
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
                            Text(
                                text = "Nota de Viralização",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                color = scoreColor.copy(alpha = 0.16f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = "Nota ${aiResult.viralScore}/100",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scoreColor,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MetricChip(aiResult.providerLabel, accentColor = VnixCyan)
                            MetricChip(aiResult.clipTitle, accentColor = VnixPrimary)
                            if (aiResult.usedCaptionsCount > 0) {
                                MetricChip("${aiResult.usedCaptionsCount} falas lidas", accentColor = VnixEmerald)
                            }
                        }

                        Text(
                            text = aiResult.verdictSummary,
                            style = MaterialTheme.typography.bodyMedium
                        )

                        if (aiResult.improvementTips.isNotEmpty()) {
                            Text(
                                text = "Dicas para viralizar mais:",
                                style = MaterialTheme.typography.titleSmall,
                                color = VnixCyan
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                aiResult.improvementTips.forEachIndexed { idx, tip ->
                                    Text(
                                        text = "${idx + 1}. $tip",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Card 4: Best Title + Alternatives
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.4f)),
                    colors = CardDefaults.cardColors(containerColor = VnixCard),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Melhor Título Escolhido pela IA",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Surface(
                            color = VnixCyan.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "RECOMENDADO #1",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VnixCyan,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = aiResult.bestTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { onApplyTitleToClip(aiResult.clipId, aiResult.bestTitle) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("ai_apply_best_title_button")
                                ) {
                                    Text("Usar")
                                }
                            }
                        }

                        val others = aiResult.suggestedTitles.filter { it != aiResult.bestTitle }
                        if (others.isNotEmpty()) {
                            Text(
                                text = "Outras opções:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            others.forEachIndexed { idx, title ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(VnixCardSoft)
                                        .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = { onApplyTitleToClip(aiResult.clipId, title) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("ai_apply_title_$idx")
                                    ) {
                                        Text("Usar")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Card 5: Best Hashtags (#) + Post Caption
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
                        Text(
                            text = "Melhores Hashtags (#) & Descrição",
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (aiResult.suggestedPostCaption.isNotBlank()) {
                            Text(
                                text = aiResult.suggestedPostCaption,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (aiResult.hashtags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                aiResult.hashtags.forEach { tag ->
                                    MetricChip(tag, accentColor = VnixCyan)
                                }
                            }
                        }
                        Button(
                            onClick = {
                                val combined = buildString {
                                    if (aiResult.suggestedPostCaption.isNotBlank()) {
                                        append(aiResult.suggestedPostCaption)
                                        append("\n\n")
                                    }
                                    append(aiResult.hashtags.joinToString(" "))
                                }.trim()
                                clipboard.setText(AnnotatedString(combined))
                                onCopyHashtagsFeedback("Descrição e # copiadas!")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_copy_hashtags_button")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copiar Descrição + Hashtags (#)")
                        }
                        OutlinedButton(
                            onClick = { onOpenClipInEditor(aiResult.clipId) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_open_editor_button")
                        ) {
                            Icon(Icons.Filled.ContentCut, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Abrir Clipe no Editor")
                        }
                    }
                }
            }
        }
    }
}
