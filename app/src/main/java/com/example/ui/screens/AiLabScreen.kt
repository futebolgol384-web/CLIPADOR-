package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ClipEntity
import com.example.data.VideoEntity
import com.example.model.AiConnectionStatus
import com.example.model.AiProvider
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.GeminiChatMessage
import com.example.model.GeminiClipContext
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

private val WHISPER_LANGUAGE_OPTIONS = listOf(
    "pt-BR" to "Português (BR)",
    "en-US" to "English",
    "es-ES" to "Español"
)

private val CONTENT_TYPE_OPTIONS = listOf(
    "Humor",
    "Gameplay",
    "React",
    "Podcast",
    "Polêmica",
    "Outro"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiLabScreen(
    uiState: VnixUiState,
    onSelectVideo: (String) -> Unit,
    onSelectClip: (String) -> Unit,
    onTranscribeWithGroq: (clipId: String, maxWordsPerChunk: Int, languageTag: String) -> Unit,
    onUpdateClipCaptions: (clipId: String, segments: List<CaptionSegment>) -> Unit,
    onOpenClipInEditor: (clipId: String) -> Unit,
    onUpdateGeminiContext: (GeminiClipContext) -> Unit,
    onSendGeminiMessage: (clipId: String?, prompt: String) -> Unit,
    onClearGeminiChat: () -> Unit,
    onApplyTitleToClip: (clipId: String, title: String) -> Unit,
    onCopyFeedback: (String) -> Unit,
    onGoToAnalysis: () -> Unit,
    onGoToImport: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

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
    val clipCaptionStyle = remember(selectedClip?.captionStyleJson) {
        val raw = selectedClip?.captionStyleJson
        if (raw.isNullOrBlank()) CaptionStyle()
        else runCatching { aiScreenJson.decodeFromString<CaptionStyle>(raw) }.getOrDefault(CaptionStyle())
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Independent 2-tab switch: ABA 1 — GROQ LEGENDAS | ABA 2 — GEMINI ASSISTENTE
        Surface(
            color = VnixCard,
            tonalElevation = 0.dp
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = VnixCard,
                contentColor = VnixCyan
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "GROQ LEGENDAS",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Filled.RecordVoiceOver,
                            contentDescription = "Aba Groq Legendas",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("ai_tab_groq")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "GEMINI ASSISTENTE",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "Aba Gemini Assistente",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("ai_tab_gemini")
                )
            }
        }
        HorizontalDivider(color = VnixBorder)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Shared Video & Clip Context Selector
            item(key = "shared_clip_selector") {
                ClipTargetSelectorCard(
                    videos = uiState.videos,
                    activeVideo = activeVideo,
                    videoClips = videoClips,
                    selectedClip = selectedClip,
                    captionsCount = clipCaptions.size,
                    onSelectVideo = onSelectVideo,
                    onSelectClip = onSelectClip,
                    onGoToImport = onGoToImport,
                    onGoToAnalysis = onGoToAnalysis
                )
            }

            if (selectedTab == 0) {
                item(key = "groq_whisper_panel") {
                    GroqLegendasSection(
                        uiState = uiState,
                        selectedClip = selectedClip,
                        clipCaptions = clipCaptions,
                        defaultMaxWords = clipCaptionStyle.maxWordsPerChunk,
                        onTranscribeWithGroq = onTranscribeWithGroq,
                        onUpdateClipCaptions = onUpdateClipCaptions,
                        onOpenClipInEditor = onOpenClipInEditor,
                        onCopyTranscript = { text ->
                            clipboard.setText(AnnotatedString(text))
                            onCopyFeedback("Transcrição completa copiada!")
                        },
                        onOpenSettings = onOpenSettings
                    )
                }
            } else {
                item(key = "gemini_assistant_header") {
                    GeminiAssistantHeaderAndContextSection(
                        uiState = uiState,
                        selectedClip = selectedClip,
                        clipCaptions = clipCaptions,
                        onSwitchToGroqTab = { selectedTab = 0 },
                        onUpdateGeminiContext = onUpdateGeminiContext,
                        onSendGeminiMessage = onSendGeminiMessage,
                        onOpenSettings = onOpenSettings
                    )
                }

                item(key = "gemini_chat_card") {
                    GeminiConversationSection(
                        uiState = uiState,
                        selectedClip = selectedClip,
                        onSendGeminiMessage = onSendGeminiMessage,
                        onClearGeminiChat = onClearGeminiChat,
                        onApplyTitleToClip = onApplyTitleToClip,
                        onCopyText = { msgText ->
                            clipboard.setText(AnnotatedString(msgText))
                            onCopyFeedback("Resposta do Gemini copiada!")
                        },
                        onOpenSettings = onOpenSettings
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ClipTargetSelectorCard(
    videos: List<VideoEntity>,
    activeVideo: VideoEntity?,
    videoClips: List<ClipEntity>,
    selectedClip: ClipEntity?,
    captionsCount: Int,
    onSelectVideo: (String) -> Unit,
    onSelectClip: (String) -> Unit,
    onGoToImport: () -> Unit,
    onGoToAnalysis: () -> Unit
) {
    var videoMenuExpanded by remember { mutableStateOf(false) }
    var clipMenuExpanded by remember { mutableStateOf(false) }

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
                text = "Clipe em Edição",
                style = MaterialTheme.typography.titleMedium
            )

            if (videos.isEmpty()) {
                Text(
                    text = "Nenhum vídeo importado ainda. Importe um vídeo e crie clipes para usar as IAs.",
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
                        videos.forEach { v ->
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
                        text = "Este vídeo ainda não possui clipes. Gere clipes na Análise ou crie um corte no Editor.",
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
                                label = "Duração ${"%.1f".format(selectedClip.durationSec)}s",
                                accentColor = VnixCyan
                            )
                            MetricChip(
                                label = if (captionsCount > 0) {
                                    "$captionsCount trechos de legenda"
                                } else {
                                    "Sem legendas ainda"
                                },
                                accentColor = if (captionsCount > 0) VnixEmerald else VnixAmber
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroqLegendasSection(
    uiState: VnixUiState,
    selectedClip: ClipEntity?,
    clipCaptions: List<CaptionSegment>,
    defaultMaxWords: Int,
    onTranscribeWithGroq: (clipId: String, maxWordsPerChunk: Int, languageTag: String) -> Unit,
    onUpdateClipCaptions: (clipId: String, segments: List<CaptionSegment>) -> Unit,
    onOpenClipInEditor: (clipId: String) -> Unit,
    onCopyTranscript: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val groqKeyPresent = uiState.settings.groqApiKey.isNotBlank()
    val groqTelemetry = uiState.telemetryMap[AiProvider.GROQ]
    val groqStatus = groqTelemetry?.status ?: if (groqKeyPresent) {
        AiConnectionStatus.UNTESTED
    } else {
        AiConnectionStatus.UNCONFIGURED
    }
    val statusColor = when (groqStatus) {
        AiConnectionStatus.CONNECTED -> VnixEmerald
        AiConnectionStatus.UNTESTED -> VnixCyan
        AiConnectionStatus.UNCONFIGURED -> VnixAmber
        AiConnectionStatus.RATE_LIMITED, AiConnectionStatus.ERROR -> VnixCoral
    }

    val groqState = uiState.groqWhisperState
    val activeWhisperModel = groqState.activeModel?.takeIf { groqState.clipId == selectedClip?.id }
        ?: groqTelemetry?.activeModel
        ?: "whisper-large-v3-turbo"

    var selectedLang by rememberSaveable { mutableStateOf("pt-BR") }
    var maxWordsPerBlock by rememberSaveable(selectedClip?.id) {
        mutableIntStateOf(defaultMaxWords.coerceIn(2, 5))
    }

    var editableSegments by remember(selectedClip?.id, selectedClip?.captionsJson) {
        mutableStateOf(clipCaptions)
    }
    val hasLocalEdits = editableSegments != clipCaptions

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Card 1: Groq Whisper Connection, Model & Transcription Trigger
        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.35f)),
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
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = VnixCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "GROQ — Sistema Oficial de Legendas",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Transcrição fiel palavra por palavra via Whisper",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    MetricChip(
                        label = groqStatus.label,
                        accentColor = statusColor
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetricChip(
                        label = "Modelo: $activeWhisperModel",
                        accentColor = VnixCyan
                    )
                    MetricChip(
                        label = "Alternativa: whisper-large-v3",
                        accentColor = VnixPrimary
                    )
                    MetricChip(
                        label = "Timestamps reais por palavra",
                        accentColor = VnixEmerald
                    )
                }

                Text(
                    text = "A Groq atua exclusivamente na transcrição do áudio falado (preservando gírias, pausas e expressões originais sem resumir nem inventar texto).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!groqKeyPresent) {
                    Surface(
                        color = VnixCardSoft,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VnixAmber.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Cole sua chave gratuita da Groq na aba Config para ativar a transcrição Whisper.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VnixAmber
                            )
                            OutlinedButton(
                                onClick = onOpenSettings,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("groq_open_settings_button")
                            ) {
                                Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Configurar Chave Groq na Aba Config")
                            }
                        }
                    }
                }

                HorizontalDivider(color = VnixBorder)

                Text(
                    text = "Idioma da Fala",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WHISPER_LANGUAGE_OPTIONS.forEach { (tag, label) ->
                        FilterChip(
                            selected = selectedLang == tag,
                            onClick = { selectedLang = tag },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VnixCyan.copy(alpha = 0.18f),
                                selectedLabelColor = VnixCyan
                            ),
                            modifier = Modifier.testTag("groq_lang_${tag.lowercase()}")
                        )
                    }
                }

                Text(
                    text = "Palavras por Bloco de Legenda",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(2, 3, 4, 5).forEach { count ->
                        FilterChip(
                            selected = maxWordsPerBlock == count,
                            onClick = { maxWordsPerBlock = count },
                            label = { Text("$count palavras") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VnixCyan.copy(alpha = 0.18f),
                                selectedLabelColor = VnixCyan
                            ),
                            modifier = Modifier.testTag("groq_words_$count")
                        )
                    }
                }

                Button(
                    onClick = {
                        val clip = selectedClip ?: return@Button
                        if (!groqKeyPresent) {
                            onOpenSettings()
                        } else {
                            onTranscribeWithGroq(clip.id, maxWordsPerBlock, selectedLang)
                        }
                    },
                    enabled = selectedClip != null && !groqState.isTranscribing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("groq_transcribe_button")
                ) {
                    Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            groqState.isTranscribing -> "Transcrevendo áudio..."
                            !groqKeyPresent -> "Configurar Chave Groq Primeiro"
                            clipCaptions.isNotEmpty() -> "Retranscrever com Groq Whisper"
                            else -> "Transcrever com Groq Whisper"
                        }
                    )
                }

                if (groqState.isTranscribing) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            color = VnixCyan,
                            trackColor = VnixBg
                        )
                        if (groqState.progressMessage.isNotBlank()) {
                            Text(
                                text = groqState.progressMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = VnixCyan
                            )
                        }
                    }
                }

                if (groqState.clipId == selectedClip?.id && !groqState.errorMessage.isNullOrBlank()) {
                    Surface(
                        color = VnixCoralContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VnixCoral.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = groqState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (groqState.clipId == selectedClip?.id && !groqState.statusMessage.isNullOrBlank() && groqState.errorMessage.isNullOrBlank()) {
                    Surface(
                        color = VnixEmerald.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VnixEmerald.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = groqState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = VnixEmerald,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        // Card 2: Transcript & Captions Preview / Quick Edit
        if (selectedClip != null) {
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
                        Text(
                            text = "Legendas Geradas do Clipe",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        if (editableSegments.isNotEmpty()) {
                            val wordTimingCount = editableSegments.sumOf { it.wordTimings.size }
                            MetricChip(
                                label = if (wordTimingCount > 0) "$wordTimingCount palavras sincronizadas" else "${editableSegments.size} blocos",
                                accentColor = VnixEmerald
                            )
                        }
                    }

                    if (editableSegments.isEmpty()) {
                        Text(
                            text = "Nenhuma legenda neste clipe ainda. Clique em \"Transcrever com Groq Whisper\" acima ou ajuste manualmente no Editor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        editableSegments.forEachIndexed { idx, seg ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(VnixCardSoft)
                                    .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "#${idx + 1} • ${"%.2f".format(seg.startSec)}s → ${"%.2f".format(seg.endSec)}s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VnixCyan,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (seg.wordTimings.isNotEmpty()) {
                                        Text(
                                            text = "${seg.wordTimings.size} tempos/palavra",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = VnixEmerald
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = seg.text,
                                    onValueChange = { newText ->
                                        editableSegments = editableSegments.mapIndexed { i, existing ->
                                            if (i == idx) existing.copy(text = newText) else existing
                                        }
                                    },
                                    singleLine = false,
                                    maxLines = 2,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        if (hasLocalEdits) {
                            Button(
                                onClick = { onUpdateClipCaptions(selectedClip.id, editableSegments) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("groq_save_captions_button")
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Salvar Edições nas Legendas")
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val fullText = editableSegments.joinToString(" ") { it.text.trim() }
                                    onCopyTranscript(fullText)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copiar Texto")
                            }
                            Button(
                                onClick = { onOpenClipInEditor(selectedClip.id) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("groq_open_editor_button")
                            ) {
                                Icon(Icons.Filled.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sincronizar no Editor")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeminiAssistantHeaderAndContextSection(
    uiState: VnixUiState,
    selectedClip: ClipEntity?,
    clipCaptions: List<CaptionSegment>,
    onSwitchToGroqTab: () -> Unit,
    onUpdateGeminiContext: (GeminiClipContext) -> Unit,
    onSendGeminiMessage: (clipId: String?, prompt: String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val geminiKeyPresent = uiState.settings.geminiApiKey.isNotBlank()
    val geminiTelemetry = uiState.telemetryMap[AiProvider.GEMINI]
    val geminiStatus = geminiTelemetry?.status ?: if (geminiKeyPresent) {
        AiConnectionStatus.UNTESTED
    } else {
        AiConnectionStatus.UNCONFIGURED
    }
    val statusColor = when (geminiStatus) {
        AiConnectionStatus.CONNECTED -> VnixEmerald
        AiConnectionStatus.UNTESTED -> VnixCyan
        AiConnectionStatus.UNCONFIGURED -> VnixAmber
        AiConnectionStatus.RATE_LIMITED, AiConnectionStatus.ERROR -> VnixCoral
    }

    val context = uiState.geminiChatState.context
    val isSending = uiState.geminiChatState.isSending

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Card 1: Gemini Role & Transcript Grounding Status
        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.35f)),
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = VnixCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "GEMINI — Assistente de Conteúdo",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Títulos, hashtags, ganchos e análise de conversa",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    MetricChip(label = geminiStatus.label, accentColor = statusColor)
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetricChip(
                        label = "Modelo: ${geminiTelemetry?.activeModel ?: "Gemini Flash"}",
                        accentColor = VnixCyan
                    )
                    MetricChip(
                        label = if (clipCaptions.isNotEmpty()) {
                            "${clipCaptions.size} falas reais carregadas"
                        } else {
                            "Sem transcrição ainda"
                        },
                        accentColor = if (clipCaptions.isNotEmpty()) VnixEmerald else VnixAmber
                    )
                }

                Text(
                    text = "O Gemini usa apenas a transcrição do Groq, as legendas editadas, a duração do clipe e o contexto que você informar — sem inventar acontecimentos visuais.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (clipCaptions.isEmpty() && selectedClip != null) {
                    OutlinedButton(
                        onClick = onSwitchToGroqTab,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Transcrever Falas na Aba GROQ LEGENDAS")
                    }
                }

                if (!geminiKeyPresent) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gemini_open_settings_button")
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Configurar Chave Google Gemini na Aba Config")
                    }
                }
            }
        }

        // Card 2: Clip Context Inputs for Grounded Conversation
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
                    text = "Contexto do Clipe para o Gemini",
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedTextField(
                    value = context.streamerName,
                    onValueChange = { onUpdateGeminiContext(context.copy(streamerName = it)) },
                    label = { Text("Nome do streamer / criador (opcional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_streamer_input")
                )

                Text(
                    text = "Tipo de conteúdo",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CONTENT_TYPE_OPTIONS.forEach { option ->
                        val selected = context.contentType == option
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onUpdateGeminiContext(
                                    context.copy(contentType = if (selected) "" else option)
                                )
                            },
                            label = { Text(option) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VnixCyan.copy(alpha = 0.18f),
                                selectedLabelColor = VnixCyan
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = context.extraContext,
                    onValueChange = { onUpdateGeminiContext(context.copy(extraContext = it)) },
                    label = { Text("Contexto extra / o que aconteceu (opcional)") },
                    placeholder = { Text("Ex: Clipe de humor reagindo a um erro engraçado ao vivo") },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_extra_context_input")
                )
            }
        }

        // Card 3: Smart Titles, Descriptions, Hashtags & Impact Hooks Quick Generator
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
                    text = "Títulos, Hashtags & Frases de Impacto",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Toque em uma ferramenta para solicitar ao Gemini com base no conteúdo real do clipe e refinar na conversa abaixo:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val trigger: (String) -> Unit = { promptText ->
                        if (!geminiKeyPresent) {
                            onOpenSettings()
                        } else {
                            onSendGeminiMessage(selectedClip?.id, promptText)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            trigger("Crie 4 opções numeradas de título chamativo para YouTube Shorts usando apenas o assunto real deste clipe, em português brasileiro.")
                        },
                        enabled = !isSending,
                        modifier = Modifier.testTag("gemini_quick_shorts")
                    ) {
                        Text("Título YouTube Shorts")
                    }
                    OutlinedButton(
                        onClick = {
                            trigger("Crie 4 opções numeradas de título curto e envolvente para TikTok ligadas diretamente ao conteúdo real deste clipe.")
                        },
                        enabled = !isSending,
                        modifier = Modifier.testTag("gemini_quick_tiktok")
                    ) {
                        Text("Título TikTok")
                    }
                    OutlinedButton(
                        onClick = {
                            trigger("Escreva uma descrição curta e natural para postar este clipe sem inventar fatos fora da transcrição e do contexto.")
                        },
                        enabled = !isSending,
                        modifier = Modifier.testTag("gemini_quick_desc")
                    ) {
                        Text("Descrição")
                    }
                    OutlinedButton(
                        onClick = {
                            trigger("Sugira de 6 a 10 hashtags (#) específicas e relacionadas ao assunto real e ao estilo deste clipe.")
                        },
                        enabled = !isSending,
                        modifier = Modifier.testTag("gemini_quick_hashtags")
                    ) {
                        Text("Hashtags (#)")
                    }
                    OutlinedButton(
                        onClick = {
                            trigger("Crie 4 frases de impacto curtas (ganchos de abertura) baseadas no que realmente foi falado neste clipe.")
                        },
                        enabled = !isSending,
                        modifier = Modifier.testTag("gemini_quick_hooks")
                    ) {
                        Text("Frases de Impacto")
                    }
                    OutlinedButton(
                        onClick = {
                            trigger("Analise o contexto dessa conversa, resuma o ponto principal e aponte como deixar a apresentação do clipe mais forte.")
                        },
                        enabled = !isSending,
                        modifier = Modifier.testTag("gemini_quick_analyze")
                    ) {
                        Text("Analisar Contexto")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeminiConversationSection(
    uiState: VnixUiState,
    selectedClip: ClipEntity?,
    onSendGeminiMessage: (clipId: String?, prompt: String) -> Unit,
    onClearGeminiChat: () -> Unit,
    onApplyTitleToClip: (clipId: String, title: String) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val chatState = uiState.geminiChatState
    val geminiKeyPresent = uiState.settings.geminiApiKey.isNotBlank()
    var promptInput by rememberSaveable(selectedClip?.id) { mutableStateOf("") }

    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.4f)),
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
                Text(
                    text = "CONVERSAR COM GEMINI",
                    style = MaterialTheme.typography.titleMedium,
                    color = VnixCyan,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (chatState.messages.isNotEmpty()) {
                    TextButton(
                        onClick = onClearGeminiChat,
                        modifier = Modifier.testTag("gemini_clear_chat_button")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Limpar")
                    }
                }
            }

            if (chatState.messages.isEmpty()) {
                Surface(
                    color = VnixCardSoft,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VnixBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Converse diretamente com o Gemini sobre o seu clipe:",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• \"Crie um título mais engraçado para esse clipe.\"\n" +
                                "• \"Deixe o título mais profissional para YouTube Shorts.\"\n" +
                                "• \"Esse clipe é de humor, destaque a parte engraçada.\"\n" +
                                "• \"Crie hashtags relacionadas ao conteúdo.\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    chatState.messages.forEach { msg ->
                        GeminiMessageBubble(
                            message = msg,
                            selectedClipId = selectedClip?.id,
                            onCopy = onCopyText,
                            onApplyTitle = onApplyTitleToClip
                        )
                    }
                }
            }

            if (chatState.isSending) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = VnixCyan,
                        trackColor = VnixBg
                    )
                    if (chatState.statusMessage.isNotBlank()) {
                        Text(
                            text = chatState.statusMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = VnixCyan
                        )
                    }
                }
            }

            if (!chatState.errorMessage.isNullOrBlank()) {
                Surface(
                    color = VnixCoralContainer,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, VnixCoral.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = chatState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                OutlinedTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    label = { Text("Instrução para o Gemini") },
                    placeholder = { Text("Ex: Crie um título mais engraçado...") },
                    maxLines = 4,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("gemini_chat_input")
                )
                Button(
                    onClick = {
                        if (!geminiKeyPresent) {
                            onOpenSettings()
                        } else {
                            val toSend = promptInput.trim()
                            if (toSend.isNotEmpty()) {
                                promptInput = ""
                                onSendGeminiMessage(selectedClip?.id, toSend)
                            }
                        }
                    },
                    enabled = !chatState.isSending && (!geminiKeyPresent || promptInput.isNotBlank()),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                    modifier = Modifier.testTag("gemini_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Enviar mensagem para o Gemini",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeminiMessageBubble(
    message: GeminiChatMessage,
    selectedClipId: String?,
    onCopy: (String) -> Unit,
    onApplyTitle: (clipId: String, title: String) -> Unit
) {
    val isUser = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) VnixCyan.copy(alpha = 0.16f) else VnixCardSoft,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                1.dp,
                if (isUser) VnixCyan.copy(alpha = 0.45f) else VnixBorder
            ),
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isUser) "Você" else "Gemini",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isUser) VnixCyan else VnixEmerald,
                        fontWeight = FontWeight.Bold
                    )
                    if (!isUser) {
                        TextButton(
                            onClick = { onCopy(message.text) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copiar", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (!isUser && (message.modelUsed != null || message.tokensUsed != null || message.latencyMs > 0L)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        message.modelUsed?.let { MetricChip(it, accentColor = VnixCyan) }
                        message.tokensUsed?.let { MetricChip("$it tokens", accentColor = VnixPrimary) }
                        if (message.latencyMs > 0L) {
                            MetricChip("${message.latencyMs} ms", accentColor = VnixEmerald)
                        }
                    }
                }

                if (!isUser && selectedClipId != null && message.suggestedTitles.isNotEmpty()) {
                    HorizontalDivider(color = VnixBorder)
                    Text(
                        text = "Aplicar título sugerido ao clipe:",
                        style = MaterialTheme.typography.labelSmall,
                        color = VnixCyan
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.suggestedTitles.forEachIndexed { idx, title ->
                            OutlinedButton(
                                onClick = { onApplyTitle(selectedClipId, title) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("gemini_apply_title_$idx")
                            ) {
                                Text(
                                    text = title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
