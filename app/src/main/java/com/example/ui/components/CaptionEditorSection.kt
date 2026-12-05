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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.TextFields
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
    currentRelTimeSec: Float,
    isBusy: Boolean,
    aiNotice: String?,
    onStyleChange: (CaptionStyle) -> Unit,
    onCaptionsChange: (List<CaptionSegment>) -> Unit,
    onDetectSpeechSlots: () -> Unit,
    onTranscribeAudio: (languageTag: String, onProgress: (String) -> Unit) -> Unit,
    onAutoSyncScript: (String) -> Unit,
    onDictatedText: (String) -> Unit,
    onGenerateAiOrSample: () -> Unit,
    onSeekToRelSec: (Float) -> Unit
) {
    val context = LocalContext.current
    var showScriptBox by remember { mutableStateOf(false) }
    var scriptInput by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var targetSlotIdForMic by remember { mutableStateOf<String?>(null) }
    var pendingAutoTranscribe by remember { mutableStateOf(false) }
    var selectedLanguageTag by remember { mutableStateOf("pt-BR") }
    var transcribeProgress by remember { mutableStateOf<String?>(null) }
    var micStatusMessage by remember { mutableStateOf<String?>(null) }

    var activeRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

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
            micStatusMessage = "Reconhecimento de voz não disponível neste aparelho. Use 'Colar Texto / .SRT'."
            return
        }
        runCatching { activeRecognizer?.destroy() }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        activeRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                micStatusMessage = "Ouvindo... fale as falas do clipe agora."
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListening = false
            }
            override fun onError(error: Int) {
                isListening = false
                micStatusMessage = "Não foi possível reconhecer a voz (código $error). Tente falar mais perto ou cole o texto."
            }
            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull()?.trim().orEmpty()
                val slotId = targetSlotIdForMic
                targetSlotIdForMic = null
                if (text.isNotEmpty()) {
                    micStatusMessage = "Ditado capturado: \"$text\""
                    if (slotId != null) {
                        onCaptionsChange(
                            captions.map { seg ->
                                if (seg.id == slotId) seg.copy(text = text) else seg
                            }
                        )
                    } else {
                        onDictatedText(text)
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
            micStatusMessage = "Permissão de microfone negada. Use 'Colar Texto / .SRT' ou digite abaixo."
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
            // Presets
            Text("Estilos Prontos", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CaptionPreset.entries.forEach { preset ->
                    val isSelected = captionStyle.fontId == preset.style.fontId &&
                        captionStyle.textColorHex == preset.style.textColorHex &&
                        captionStyle.bgAlpha == preset.style.bgAlpha
                    FilterChip(
                        selected = isSelected,
                        onClick = { onStyleChange(preset.style.copy(enabled = true)) },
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
                    val customFamily = remember(fontOpt.fontRes) {
                        FontFamily(Font(fontOpt.fontRes, FontWeight.Normal))
                    }
                    FilterChip(
                        selected = captionStyle.fontId == fontOpt.id,
                        onClick = { onStyleChange(captionStyle.copy(fontId = fontOpt.id)) },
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
                    Text("${captionStyle.fontSizeSp.roundToInt()} pt", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                }
                Slider(
                    value = captionStyle.fontSizeSp,
                    onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(captionStyle.copy(fontSizeSp = it))) },
                    valueRange = 24f..72f,
                    modifier = Modifier.testTag("caption_size_slider")
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Posição Vertical na Tela", style = MaterialTheme.typography.bodySmall)
                    Text("${(captionStyle.positionY * 100f).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
                }
                Slider(
                    value = captionStyle.positionY,
                    onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(captionStyle.copy(positionY = it))) },
                    valueRange = 0.14f..0.88f,
                    modifier = Modifier.testTag("caption_position_y_slider")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Topo" to 0.22f, "Meio" to 0.50f, "Embaixo" to 0.77f).forEach { (lbl, pos) ->
                        FilterChip(
                            selected = kotlin.math.abs(captionStyle.positionY - pos) < 0.04f,
                            onClick = { onStyleChange(captionStyle.copy(positionY = pos)) },
                            label = { Text(lbl) }
                        )
                    }
                }
            }

            // Colors
            ColorPaletteRow(
                label = "Cor da Letra",
                selectedHex = captionStyle.textColorHex,
                onSelect = { hex -> onStyleChange(captionStyle.copy(textColorHex = hex)) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Destacar palavra falada (Karaokê)", style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = captionStyle.karaokeHighlight,
                    onCheckedChange = { onStyleChange(captionStyle.copy(karaokeHighlight = it)) }
                )
            }
            if (captionStyle.karaokeHighlight) {
                ColorPaletteRow(
                    label = "Cor do Destaque",
                    selectedHex = captionStyle.highlightColorHex,
                    onSelect = { hex -> onStyleChange(captionStyle.copy(highlightColorHex = hex)) }
                )
            }

            // Outline & Background & Toggles
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Grossura da Borda / Contorno", style = MaterialTheme.typography.bodySmall)
                Text("${captionStyle.outlineWidth.roundToInt()}", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            }
            Slider(
                value = captionStyle.outlineWidth,
                onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(captionStyle.copy(outlineWidth = it))) },
                valueRange = 0f..16f
            )
            if (captionStyle.outlineWidth > 0.5f) {
                ColorPaletteRow(
                    label = "Cor da Borda",
                    selectedHex = captionStyle.outlineColorHex,
                    onSelect = { hex -> onStyleChange(captionStyle.copy(outlineColorHex = hex)) }
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Opacidade da Tarja / Fundo", style = MaterialTheme.typography.bodySmall)
                Text("${(captionStyle.bgAlpha * 100f).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = VnixCyan)
            }
            Slider(
                value = captionStyle.bgAlpha,
                onValueChange = { onStyleChange(CaptionStyleHelper.clampStyle(captionStyle.copy(bgAlpha = it))) },
                valueRange = 0f..0.95f
            )
            if (captionStyle.bgAlpha > 0.05f) {
                ColorPaletteRow(
                    label = "Cor da Tarja / Fundo",
                    selectedHex = captionStyle.bgColorHex,
                    onSelect = { hex -> onStyleChange(captionStyle.copy(bgColorHex = hex)) }
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = captionStyle.uppercase,
                    onClick = { onStyleChange(captionStyle.copy(uppercase = !captionStyle.uppercase)) },
                    label = { Text("CAIXA ALTA") }
                )
                FilterChip(
                    selected = captionStyle.bold,
                    onClick = { onStyleChange(captionStyle.copy(bold = !captionStyle.bold)) },
                    label = { Text("Negrito") }
                )
                FilterChip(
                    selected = captionStyle.shadowEnabled,
                    onClick = { onStyleChange(captionStyle.copy(shadowEnabled = !captionStyle.shadowEnabled)) },
                    label = { Text("Sombra") }
                )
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

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (isListening) {
                            runCatching { activeRecognizer?.stopListening() }
                            isListening = false
                        } else {
                            pendingAutoTranscribe = false
                            targetSlotIdForMic = null
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                startSpeechDictation()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("dictate_caption_button")
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Filled.Stop else Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (isListening) VnixCoral else VnixCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isListening) "Parar Voz" else "Ditar por Voz")
                }

                OutlinedButton(
                    onClick = onDetectSpeechSlots,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("detect_speech_slots_button")
                ) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Só Tempos (Vazio)")
                }

                OutlinedButton(
                    onClick = { showScriptBox = !showScriptBox },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("toggle_script_paste_button")
                ) {
                    Icon(Icons.Filled.TextFields, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Colar Texto / .SRT")
                }

                OutlinedButton(
                    onClick = onGenerateAiOrSample,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("generate_ai_sample_caption_button")
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = VnixAmber, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Testar Estilo")
                }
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

            if (showScriptBox) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VnixCard)
                        .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = scriptInput,
                        onValueChange = { scriptInput = it },
                        label = { Text("Cole o texto da fala ou conteúdo .SRT") },
                        placeholder = { Text("Ex.: Olha essa jogada absurda que aconteceu na live...") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("caption_script_input")
                    )
                    Button(
                        onClick = {
                            if (scriptInput.isNotBlank()) {
                                onAutoSyncScript(scriptInput)
                                showScriptBox = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VnixEmerald,
                            contentColor = Color(0xFF03140E)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Dividir e Sincronizar no Áudio")
                    }
                }
            }

            // Segments list
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Frases da Legenda (${captions.size})", style = MaterialTheme.typography.labelMedium)
                OutlinedButton(
                    onClick = {
                        val s = currentRelTimeSec.coerceIn(0f, (clipDurationSec - 0.5f).coerceAtLeast(0f))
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
                                if (it.id == seg.id) it.copy(text = newText) else it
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
                                    if (it.id == seg.id) it.copy(startSec = ns) else it
                                })
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) { Text("-0.3s Início", style = MaterialTheme.typography.labelSmall) }

                        OutlinedButton(
                            onClick = {
                                val ne = (seg.endSec + 0.3f).coerceAtMost(clipDurationSec)
                                onCaptionsChange(captions.map {
                                    if (it.id == seg.id) it.copy(endSec = ne) else it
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
