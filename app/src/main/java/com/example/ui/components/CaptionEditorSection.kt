package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.media.ActiveCaptionState
import com.example.media.CaptionRenderer
import com.example.model.CaptionFontOption
import com.example.model.CaptionPreset
import com.example.model.CaptionSegment
import com.example.model.CaptionStyle
import com.example.model.CaptionStyleHelper
import com.example.ui.theme.VnixAmber
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptionEditorSection(
    captions: List<CaptionSegment>,
    captionStyle: CaptionStyle,
    clipDurationSec: Float,
    currentRelTimeProvider: () -> Float,
    isBusy: Boolean,
    aiNotice: String?,
    onStyleChange: (CaptionStyle) -> Unit,
    onCaptionsChange: (List<CaptionSegment>) -> Unit,
    onDetectSpeechSlots: () -> Unit,
    onTranscribeAudio: (languageTag: String, onProgress: (String) -> Unit) -> Unit,
    onAutoSyncScript: (String) -> Unit,
    onDictatedText: (String) -> Unit,
    onRealignToAudio: () -> Unit = {},
    onSeekToRelSec: (Float) -> Unit
) {
    val context = LocalContext.current
    val fontFamilies = remember {
        CaptionFontOption.entries.associateWith { fontOpt ->
            FontFamily(Font(fontOpt.fontRes, FontWeight.Normal))
        }
    }
    val previewTypeface = remember(captionStyle.fontId, captionStyle.bold) {
        CaptionRenderer.loadTypeface(context, captionStyle.fontId, captionStyle.bold)
    }
    var targetSlotIdForMic by remember { mutableStateOf<String?>(null) }
    var pendingAutoTranscribe by remember { mutableStateOf(false) }
    var selectedLanguageTag by remember { mutableStateOf("pt-BR") }
    var transcribeProgress by remember { mutableStateOf<String?>(null) }
    var micStatusMessage by remember { mutableStateOf<String?>(null) }

    var activeRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    val latestCaptions by rememberUpdatedState(captions)
    val latestOnCaptionsChange by rememberUpdatedState(onCaptionsChange)
    val latestOnDictatedText by rememberUpdatedState(onDictatedText)

    LaunchedEffect(isBusy) {
        if (!isBusy) {
            transcribeProgress = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activeRecognizer?.destroy() }
            activeRecognizer = null
        }
    }

    fun startSpeechDictation() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            micStatusMessage = "Reconhecimento de voz não disponível neste aparelho. Edite o texto manualmente abaixo."
            return
        }
        runCatching { activeRecognizer?.destroy() }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        activeRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                micStatusMessage = "Ouvindo... fale a fala deste trecho agora."
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                micStatusMessage = "Não foi possível reconhecer a voz (código $error). Você pode digitar o texto abaixo."
            }
            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull()?.trim().orEmpty()
                val slotId = targetSlotIdForMic
                targetSlotIdForMic = null
                if (text.isNotEmpty()) {
                    micStatusMessage = "Ditado capturado: \"$text\""
                    if (slotId != null) {
                        latestOnCaptionsChange(
                            latestCaptions.map { seg ->
                                if (seg.id == slotId) seg.copy(text = text) else seg
                            }
                        )
                    } else {
                        latestOnDictatedText(text)
                    }
                } else {
                    micStatusMessage = "Nenhuma fala capturada."
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, selectedLanguageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        recognizer.startListening(intent)
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (pendingAutoTranscribe) {
            pendingAutoTranscribe = false
            onTranscribeAudio(selectedLanguageTag) { prog ->
                transcribeProgress = prog
            }
        } else if (granted) {
            startSpeechDictation()
        } else {
            micStatusMessage = "Permissão de microfone negada. Digite o texto manualmente abaixo."
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(VnixBg)
            .border(1.dp, if (captionStyle.enabled) VnixEmerald.copy(alpha = 0.55f) else VnixBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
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
                Icon(Icons.Filled.Subtitles, contentDescription = null, tint = VnixEmerald, modifier = Modifier.size(20.dp))
                Column {
                    Text("Legendas com Letras Bonitas", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (captionStyle.enabled) "${captions.size} trecho(s) • gravado no MP4" else "Ative para personalizar fonte, cores e fundo",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Switch(
                checked = captionStyle.enabled,
                onCheckedChange = { enabled ->
                    onStyleChange(captionStyle.copy(enabled = enabled))
                },
                modifier = Modifier.testTag("captions_enabled_switch")
            )
        }

        if (captionStyle.enabled) {
            val safeStyle = CaptionStyleHelper.clampStyle(captionStyle)

            // Inline live caption preview stage so styling & vertical position changes are always visible
            Text("Prévia da Legenda (Ao Vivo)", style = MaterialTheme.typography.labelMedium, color = VnixEmerald)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0A0F1A))
                    .border(1.dp, VnixBorder, RoundedCornerShape(12.dp))
                    .testTag("caption_inline_preview_canvas")
            ) {
                val guideY = size.height * safeStyle.positionY
                drawLine(
                    color = VnixCyan.copy(alpha = 0.28f),
                    start = Offset(0f, guideY),
                    end = Offset(size.width, guideY),
                    strokeWidth = 2f
                )
                val previewState = CaptionRenderer.resolvePreviewState(
                    segments = captions,
                    timeRelSec = currentRelTimeProvider(),
                    style = safeStyle,
                    isPlaying = false
                ) ?: run {
                    val sampleWords = (if (safeStyle.uppercase) "PRÉVIA DA FONTE" else "Prévia da fonte").split(" ")
                    ActiveCaptionState(
                        segmentIndex = 0,
                        segment = CaptionSegment("preview", 0f, 2f, "Prévia da fonte"),
                        words = sampleWords,
                        activeWordIndex = if (safeStyle.karaokeHighlight) 1 else -1
                    )
                }
                drawIntoCanvas { canvas ->
                    CaptionRenderer.drawCaptionOnCanvas(
                        canvas = canvas.nativeCanvas,
                        widthPx = size.width.roundToInt(),
                        heightPx = size.height.roundToInt(),
                        state = previewState,
                        rawStyle = safeStyle,
                        typeface = previewTypeface
                    )
                }
            }

            // Presets (preserving current vertical position so legend never jumps or disappears)
            Text("Estilos Prontos", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CaptionPreset.entries.forEach { preset ->
                    val isSelected = safeStyle.fontId == preset.style.fontId &&
                        safeStyle.textColorHex == preset.style.textColorHex &&
                        safeStyle.bgAlpha == preset.style.bgAlpha
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            onStyleChange(
                                CaptionStyleHelper.clampStyle(
                                    preset.style.copy(
                                        enabled = true,
                                        positionY = safeStyle.positionY,
                                        maxWordsPerChunk = safeStyle.maxWordsPerChunk,
                                        syncOffsetMs = safeStyle.syncOffsetMs
                                    )
                                )
                            )
                        },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("caption_preset_${preset.id}")
                    )
                }
            }

            // Font family selector (rendered with the real .ttf font!)
            Text("Fonte / Tipo da Letra", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CaptionFontOption.entries.forEach { fontOpt ->
                    val customFamily = fontFamilies[fontOpt] ?: FontFamily.SansSerif
                    FilterChip(
                        selected = safeStyle.fontId == fontOpt.id,
                        onClick = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(fontId = fontOpt.id))) },
                        label = {
                            Text(
                                text = fontOpt.displayName,
                                fontFamily = customFamily,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        modifier = Modifier.testTag("caption_font_${fontOpt.id}")
                    )
                }
            }

            // Size & Position sliders
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tamanho da Letra", style = MaterialTheme.typography.bodySmall)
                    Text("${safeStyle.fontSizeSp.roundToInt()} pt", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                }
                Slider(
                    value = safeStyle.fontSizeSp.coerceIn(22f, 76f),
                    onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(fontSizeSp = it))) },
                    valueRange = 22f..76f,
                    modifier = Modifier.testTag("caption_size_slider")
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Posição Vertical na Tela", style = MaterialTheme.typography.bodySmall)
                    Text("${(safeStyle.positionY * 100f).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                }
                Slider(
                    value = safeStyle.positionY.coerceIn(0.08f, 0.92f),
                    onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(positionY = it))) },
                    valueRange = 0.08f..0.92f,
                    modifier = Modifier.testTag("caption_position_y_slider")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(positionY = safeStyle.positionY - 0.03f)))
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Subir -3%")
                    }
                    listOf("Topo" to 0.14f, "Alto" to 0.25f, "Meio" to 0.50f, "Embaixo" to 0.80f).forEach { (lbl, pos) ->
                        FilterChip(
                            selected = kotlin.math.abs(safeStyle.positionY - pos) < 0.04f,
                            onClick = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(positionY = pos))) },
                            label = { Text(lbl) }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(positionY = safeStyle.positionY + 0.03f)))
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Descer +3%")
                    }
                }
            }

            // Colors
            ColorPaletteRow(
                label = "Cor da Letra",
                selectedHex = safeStyle.textColorHex,
                onSelect = { hex -> onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(textColorHex = hex))) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Destacar palavra falada (Karaokê)", style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = safeStyle.karaokeHighlight,
                    onCheckedChange = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(karaokeHighlight = it))) }
                )
            }
            if (safeStyle.karaokeHighlight) {
                ColorPaletteRow(
                    label = "Cor do Destaque",
                    selectedHex = safeStyle.highlightColorHex,
                    onSelect = { hex -> onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(highlightColorHex = hex))) }
                )
            }

            // Outline & Background & Toggles
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Grossura da Borda / Contorno", style = MaterialTheme.typography.bodySmall)
                Text("${safeStyle.outlineWidth.roundToInt()}", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            }
            Slider(
                value = safeStyle.outlineWidth.coerceIn(0f, 18f),
                onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(outlineWidth = it))) },
                valueRange = 0f..18f
            )
            if (safeStyle.outlineWidth > 0.5f) {
                ColorPaletteRow(
                    label = "Cor da Borda",
                    selectedHex = safeStyle.outlineColorHex,
                    onSelect = { hex -> onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(outlineColorHex = hex))) }
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Opacidade da Tarja / Fundo", style = MaterialTheme.typography.bodySmall)
                Text("${(safeStyle.bgAlpha * 100f).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            }
            Slider(
                value = safeStyle.bgAlpha.coerceIn(0f, 0.98f),
                onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(bgAlpha = it))) },
                valueRange = 0f..0.98f
            )
            if (safeStyle.bgAlpha > 0.05f) {
                ColorPaletteRow(
                    label = "Cor da Tarja / Fundo",
                    selectedHex = safeStyle.bgColorHex,
                    onSelect = { hex -> onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(bgColorHex = hex))) }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Arredondamento da Tarja", style = MaterialTheme.typography.bodySmall)
                    Text("${safeStyle.bgCornerRadius.roundToInt()} px", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                }
                Slider(
                    value = safeStyle.bgCornerRadius.coerceIn(0f, 36f),
                    onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(bgCornerRadius = it))) },
                    valueRange = 0f..36f
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = safeStyle.uppercase,
                    onClick = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(uppercase = !safeStyle.uppercase))) },
                    label = { Text("CAIXA ALTA") }
                )
                FilterChip(
                    selected = safeStyle.bold,
                    onClick = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(bold = !safeStyle.bold))) },
                    label = { Text("Negrito") }
                )
                FilterChip(
                    selected = safeStyle.shadowEnabled,
                    onClick = { onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(shadowEnabled = !safeStyle.shadowEnabled))) },
                    label = { Text("Sombra") }
                )
            }

            Text("Palavras por bloco (ao gerar/sincronizar)", style = MaterialTheme.typography.bodySmall)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(2, 3, 4, 5, 6).forEach { count ->
                    FilterChip(
                        selected = safeStyle.maxWordsPerChunk == count,
                        onClick = {
                            onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(maxWordsPerChunk = count)))
                        },
                        label = { Text("$count pal.") }
                    )
                }
            }

            // Generation & Editing tools
            Text("Gerar / Transcrever Legendas", style = MaterialTheme.typography.labelMedium, color = VnixEmerald)

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Idioma:", style = MaterialTheme.typography.bodySmall)
                listOf(
                    "pt-BR" to "Português",
                    "en-US" to "Inglês",
                    "es-ES" to "Espanhol"
                ).forEach { (tag, label) ->
                    FilterChip(
                        selected = selectedLanguageTag == tag,
                        onClick = { selectedLanguageTag = tag },
                        label = { Text(label) }
                    )
                }
            }

            Button(
                onClick = {
                    val hasMic = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasMic) {
                        onTranscribeAudio(selectedLanguageTag) { prog ->
                            transcribeProgress = prog
                        }
                    } else {
                        pendingAutoTranscribe = true
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = VnixEmerald,
                    contentColor = Color(0xFF03140E)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("transcribe_clip_audio_button")
            ) {
                Icon(Icons.Filled.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (isBusy && !transcribeProgress.isNullOrBlank()) {
                        transcribeProgress ?: "Transcrevendo áudio..."
                    } else {
                        "Transcrever Áudio do Clipe (Auto)"
                    }
                )
            }

            if (micStatusMessage != null) {
                Text(
                    text = micStatusMessage ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = VnixCyan
                )
            }

            if (!aiNotice.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VnixAmber.copy(alpha = 0.14f))
                        .border(1.dp, VnixAmber.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = aiNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = VnixAmber
                    )
                }
            }

            // Segments list + global sync nudge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Frases da Legenda (${captions.size})", style = MaterialTheme.typography.labelMedium)
                OutlinedButton(
                    onClick = {
                        val s = currentRelTimeProvider().coerceIn(0f, (clipDurationSec - 0.5f).coerceAtLeast(0f))
                        val e = (s + 2.2f).coerceAtMost(clipDurationSec.coerceAtLeast(s + 0.4f))
                        val newSeg = CaptionSegment(
                            id = "cap_${UUID.randomUUID().toString().take(8)}",
                            startSec = s,
                            endSec = e,
                            text = "Nova legenda"
                        )
                        onCaptionsChange((captions + newSeg).sortedBy { it.startSec })
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("add_caption_segment_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Adicionar Frase")
                }
            }

            // Sincronização de Legendas (-1000 ms .. +1000 ms, sem alterar timestamps originais)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(VnixCard)
                    .border(1.dp, VnixBorder, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Sincronização de Legendas",
                        style = MaterialTheme.typography.titleSmall,
                        color = VnixCyan
                    )
                    val offsetLabel = when {
                        safeStyle.syncOffsetMs == 0 -> "0 ms (Original)"
                        safeStyle.syncOffsetMs < 0 -> "${safeStyle.syncOffsetMs} ms (Mais cedo)"
                        else -> "+${safeStyle.syncOffsetMs} ms (Mais tarde)"
                    }
                    Text(
                        text = offsetLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (safeStyle.syncOffsetMs == 0) VnixEmerald else VnixAmber,
                        modifier = Modifier.testTag("caption_sync_offset_label")
                    )
                }
                Text(
                    text = "Ajusta prévia e exportação MP4 em tempo real (-1000 ms a +1000 ms) sem alterar os tempos originais do Whisper.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = safeStyle.syncOffsetMs.toFloat(),
                    onValueChange = { raw ->
                        val snapped = (raw / 25f).roundToInt() * 25
                        onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(syncOffsetMs = snapped)))
                    },
                    valueRange = -1000f..1000f,
                    modifier = Modifier.testTag("caption_sync_offset_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(syncOffsetMs = safeStyle.syncOffsetMs - 50)))
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("caption_sync_earlier_button")
                    ) { Text("-50 ms") }

                    OutlinedButton(
                        onClick = {
                            onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(syncOffsetMs = 0)))
                        },
                        enabled = safeStyle.syncOffsetMs != 0,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("caption_sync_reset_button")
                    ) { Text("Original (0 ms)") }

                    OutlinedButton(
                        onClick = {
                            onStyleChange(CaptionStyleHelper.clampStyle(safeStyle.copy(syncOffsetMs = safeStyle.syncOffsetMs + 50)))
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("caption_sync_later_button")
                    ) { Text("+50 ms") }
                }
            }

            if (captions.isNotEmpty()) {
                val safeClipEnd = clipDurationSec.coerceAtLeast(0.5f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mover tempos:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    OutlinedButton(
                        onClick = {
                            onCaptionsChange(CaptionStyleHelper.nudgeSegments(captions, -0.20f, safeClipEnd))
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("caption_shift_all_earlier_button")
                    ) { Text("-0.2s") }
                    OutlinedButton(
                        onClick = {
                            onCaptionsChange(CaptionStyleHelper.nudgeSegments(captions, +0.20f, safeClipEnd))
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("caption_shift_all_later_button")
                    ) { Text("+0.2s") }
                }
                OutlinedButton(
                    onClick = onRealignToAudio,
                    enabled = !isBusy && captions.any { it.text.isNotBlank() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("caption_realign_audio_button")
                ) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Alinhar Legendas ao Áudio (Sem Apagar Texto)")
                }
            }

            captions.forEachIndexed { idx, seg ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VnixCard)
                        .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "#${idx + 1} • ${"%.1f".format(seg.startSec)}s → ${"%.1f".format(seg.endSec)}s",
                            style = MaterialTheme.typography.labelMedium,
                            color = VnixCyan
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    targetSlotIdForMic = seg.id
                                    val hasMic = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasMic) {
                                        startSpeechDictation()
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = "Ditar nesta frase", tint = VnixCyan, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onSeekToRelSec(seg.startSec) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Ir para legenda", tint = VnixEmerald, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onCaptionsChange(captions.filterNot { it.id == seg.id }) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Excluir legenda", tint = VnixCoral, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    OutlinedTextField(
                        value = seg.text,
                        onValueChange = { newText ->
                            val updated = captions.map {
                                if (it.id == seg.id) it.copy(text = newText, wordTimings = emptyList()) else it
                            }
                            onCaptionsChange(updated)
                        },
                        placeholder = { Text("Fala #${idx + 1} — toque para digitar ou use o mic") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val ns = (seg.startSec - 0.3f).coerceAtLeast(0f)
                                onCaptionsChange(captions.map {
                                    if (it.id == seg.id) it.copy(startSec = ns, wordTimings = emptyList()) else it
                                })
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) { Text("-0.3s Início", style = MaterialTheme.typography.labelSmall) }

                        OutlinedButton(
                            onClick = {
                                val ne = (seg.endSec + 0.3f).coerceAtMost(clipDurationSec)
                                onCaptionsChange(captions.map {
                                    if (it.id == seg.id) it.copy(endSec = ne, wordTimings = emptyList()) else it
                                })
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) { Text("+0.3s Fim", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorPaletteRow(
    label: String,
    selectedHex: Long,
    onSelect: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CaptionStyleHelper.COLOR_PALETTE.forEach { (name, hex) ->
                val isSelected = selectedHex == hex
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(hex))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) VnixCyan else VnixBorder,
                            shape = CircleShape
                        )
                        .clickable(onClickLabel = name) { onSelect(hex) }
                )
            }
        }
    }
}
