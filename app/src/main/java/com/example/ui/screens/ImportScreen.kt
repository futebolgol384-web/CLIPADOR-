package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import com.example.media.CloudClipperClient
import com.example.media.MediaProbe
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportScreen(
    cloudServerUrl: String,
    cloudServerToken: String,
    onSaveCloudSettings: (url: String, token: String) -> Unit,
    onTestCloudServer: (url: String) -> Unit,
    onPickMediaUri: (uri: android.net.Uri, source: String, persistPermission: Boolean) -> Unit,
    onImportStreamUrl: (url: String, customTitle: String?) -> Unit,
    onImportCloudTrim: (url: String, startTime: String, durationSec: Int, customTitle: String?) -> Unit
) {
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                onPickMediaUri(uri, "photo-picker", false)
            }
        }
    )

    val safDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                onPickMediaUri(uri, "saf-files", true)
            }
        }
    )

    var useCloudTrimmer by remember { mutableStateOf(true) }
    var linkUrlText by remember { mutableStateOf("") }
    var linkTitleText by remember { mutableStateOf("") }
    var startTimeText by remember { mutableStateOf("00:00") }
    var trimDurationSec by remember { mutableIntStateOf(45) }
    var linkError by remember { mutableStateOf<String?>(null) }

    var serverUrlDraft by remember(cloudServerUrl) { mutableStateOf(cloudServerUrl) }
    var serverTokenDraft by remember(cloudServerToken) { mutableStateOf(cloudServerToken) }
    var showServerConfig by remember { mutableStateOf(cloudServerUrl.isBlank()) }

    LaunchedEffect(cloudServerUrl) {
        if (cloudServerUrl.isBlank()) {
            showServerConfig = true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Importar Vídeo para o Estúdio",
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = "Corte apenas um trecho de lives pesadas pela nuvem (~20 MB em vez de 20 GB), abra streams diretos ou escolha arquivos do celular.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, VnixEmerald.copy(alpha = 0.55f)),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (useCloudTrimmer) Icons.Filled.CloudDownload else Icons.Filled.Link,
                            contentDescription = null,
                            tint = VnixEmerald,
                            modifier = Modifier.size(26.dp)
                        )
                        Column {
                            Text("1. Link de Live / VOD (Sem Baixar 20 GB)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (useCloudTrimmer) {
                                    "Puxa só o trecho escolhido (Twitch, Kick, etc.) pelo seu servidor na nuvem."
                                } else {
                                    "Cole URL direta .m3u8 (HLS), .mpd (DASH) ou .mp4 online sem usar servidor."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = useCloudTrimmer,
                            onClick = {
                                useCloudTrimmer = true
                                linkError = null
                            },
                            label = { Text("Cortar na Nuvem (Twitch/Kick)") },
                            modifier = Modifier.testTag("mode_cloud_trim_chip")
                        )
                        FilterChip(
                            selected = !useCloudTrimmer,
                            onClick = {
                                useCloudTrimmer = false
                                linkError = null
                            },
                            label = { Text("Stream Direto (.m3u8 / .mp4)") },
                            modifier = Modifier.testTag("mode_direct_stream_chip")
                        )
                    }

                    OutlinedTextField(
                        value = linkUrlText,
                        onValueChange = {
                            linkUrlText = it
                            linkError = null
                        },
                        label = {
                            Text(
                                if (useCloudTrimmer) "Link da live ou VOD (Twitch, Kick, etc.)"
                                else "Link direto do stream (.m3u8, .mpd ou .mp4)"
                            )
                        },
                        placeholder = {
                            Text(
                                if (useCloudTrimmer) "https://www.twitch.tv/videos/... ou https://kick.com/..."
                                else "https://.../live.m3u8"
                            )
                        },
                        singleLine = true,
                        isError = linkError != null,
                        trailingIcon = {
                            if (linkUrlText.isNotEmpty()) {
                                IconButton(onClick = {
                                    linkUrlText = ""
                                    linkError = null
                                }) {
                                    Icon(Icons.Filled.Clear, contentDescription = "Limpar link")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stream_url_input")
                    )

                    if (useCloudTrimmer) {
                        OutlinedTextField(
                            value = startTimeText,
                            onValueChange = {
                                startTimeText = it
                                linkError = null
                            },
                            label = { Text("Início do momento (MM:SS, HH:MM:SS ou segundos)") },
                            placeholder = { Text("Ex: 01:24:10 ou 90") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_start_time_input")
                        )

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Duração do trecho", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = "${trimDurationSec}s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = VnixEmerald
                                )
                            }
                            Slider(
                                value = trimDurationSec.toFloat(),
                                onValueChange = { trimDurationSec = it.roundToInt().coerceIn(5, 180) },
                                valueRange = 5f..180f,
                                modifier = Modifier.testTag("cloud_duration_slider")
                            )
                        }
                    }

                    if (linkError != null) {
                        Text(
                            text = linkError ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = VnixCoral
                        )
                    }

                    OutlinedTextField(
                        value = linkTitleText,
                        onValueChange = { linkTitleText = it },
                        label = { Text("Nome do clipe / live (opcional)") },
                        placeholder = { Text("Ex.: Jogada Final") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stream_title_input")
                    )

                    if (useCloudTrimmer) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (cloudServerUrl.isNotBlank()) "Servidor: $cloudServerUrl" else "Servidor nuvem não configurado",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (cloudServerUrl.isNotBlank()) VnixCyan else VnixCoral,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = { showServerConfig = !showServerConfig },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (showServerConfig) "Ocultar" else "Configurar")
                            }
                        }

                        if (showServerConfig) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(VnixBg)
                                    .border(1.dp, VnixBorder, RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Suba a pasta cloud-clipper-server do seu GitHub no Render.com (grátis pelo navegador do celular) e cole a URL abaixo:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = serverUrlDraft,
                                    onValueChange = { serverUrlDraft = it },
                                    label = { Text("URL do Servidor Nuvem") },
                                    placeholder = { Text("https://vnix-cloud-clipper.onrender.com") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cloud_server_url_input")
                                )
                                OutlinedTextField(
                                    value = serverTokenDraft,
                                    onValueChange = { serverTokenDraft = it },
                                    label = { Text("Token de acesso (opcional)") },
                                    placeholder = { Text("CLIPPER_API_TOKEN se você definiu no Render") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cloud_server_token_input")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onTestCloudServer(serverUrlDraft) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Testar")
                                    }
                                    Button(
                                        onClick = {
                                            onSaveCloudSettings(serverUrlDraft, serverTokenDraft)
                                            showServerConfig = false
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("save_cloud_server_button")
                                    ) {
                                        Text("Salvar")
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (useCloudTrimmer) {
                                if (serverUrlDraft.isNotBlank() && serverUrlDraft.trim().trimEnd('/') != cloudServerUrl) {
                                    onSaveCloudSettings(serverUrlDraft, serverTokenDraft)
                                }
                                val effectiveServer = serverUrlDraft.ifBlank { cloudServerUrl }
                                val srvCheck = CloudClipperClient.normalizeServerUrl(effectiveServer)
                                if (srvCheck.isFailure) {
                                    showServerConfig = true
                                    linkError = srvCheck.exceptionOrNull()?.message
                                    return@Button
                                }
                                val urlCheck = CloudClipperClient.validateSourcePageUrl(linkUrlText)
                                if (urlCheck.isFailure) {
                                    linkError = urlCheck.exceptionOrNull()?.message
                                    return@Button
                                }
                                val timeCheck = CloudClipperClient.parseStartTimeToSeconds(startTimeText)
                                if (timeCheck.isFailure) {
                                    linkError = timeCheck.exceptionOrNull()?.message
                                    return@Button
                                }
                                linkError = null
                                onImportCloudTrim(
                                    urlCheck.getOrThrow(),
                                    startTimeText,
                                    trimDurationSec,
                                    linkTitleText.trim().ifBlank { null }
                                )
                            } else {
                                MediaProbe.validateStreamUrl(linkUrlText)
                                    .onSuccess { validUrl ->
                                        linkError = null
                                        onImportStreamUrl(validUrl, linkTitleText.trim().ifBlank { null })
                                    }
                                    .onFailure { err ->
                                        linkError = err.message ?: "Link inválido."
                                    }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VnixEmerald,
                            contentColor = Color(0xFF03140E)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_stream_url_button")
                    ) {
                        Icon(
                            imageVector = if (useCloudTrimmer) Icons.Filled.CloudDownload else Icons.Filled.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (useCloudTrimmer) "Cortar Só o Trecho e Abrir Editor"
                            else "Puxar Stream e Abrir Editor"
                        )
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, VnixPrimary.copy(alpha = 0.45f)),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Filled.PhotoLibrary,
                            contentDescription = null,
                            tint = VnixPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                        Column {
                            Text("2. Galeria do Android (Photo Picker)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Escolha vídeos da Câmera, Reels ou Galeria com seleção nativa.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Button(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pick_gallery_video_button")
                    ) {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Escolher da Galeria")
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.45f)),
                colors = CardDefaults.cardColors(containerColor = VnixCard),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = VnixCyan,
                            modifier = Modifier.size(26.dp)
                        )
                        Column {
                            Text("3. Arquivos e Downloads (SAF)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Lê direto de Downloads, Movies ou cartão SD com permissão persistente (MP4, MKV, MOV, WebM).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { safDocumentLauncher.launch(arrayOf("video/*")) },
                        border = BorderStroke(1.dp, VnixCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pick_saf_video_button")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = VnixCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Abrir Explorador de Arquivos", color = VnixCyan)
                    }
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
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = null,
                        tint = VnixEmerald,
                        modifier = Modifier.size(24.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("4. Receber via Compartilhar", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Em qualquer app de vídeo ou gerenciador de arquivos, toque em Compartilhar e selecione VNIX Clipador para importar direto.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
