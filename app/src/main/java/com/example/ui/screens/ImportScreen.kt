package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.media.MediaProbe
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary

@Composable
fun ImportScreen(
    onPickMediaUri: (uri: android.net.Uri, source: String, persistPermission: Boolean) -> Unit,
    onImportStreamUrl: (url: String, customTitle: String?) -> Unit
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

    var linkUrlText by remember { mutableStateOf("") }
    var linkTitleText by remember { mutableStateOf("") }
    var linkError by remember { mutableStateOf<String?>(null) }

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
                text = "Abra streams diretos (.m3u8, .mpd, .mp4) direto no celular sem baixar o arquivo inteiro, ou escolha vídeos da Galeria e Arquivos.",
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
                            imageVector = Icons.Filled.Link,
                            contentDescription = null,
                            tint = VnixEmerald,
                            modifier = Modifier.size(26.dp)
                        )
                        Column {
                            Text("1. Link Direto de Live / VOD (.m3u8 / .mpd / .mp4)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Cole a URL direta do stream para cortar e exportar só o trecho escolhido no aparelho.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = linkUrlText,
                        onValueChange = {
                            linkUrlText = it
                            linkError = null
                        },
                        label = { Text("Link direto do stream (.m3u8, .mpd ou .mp4)") },
                        placeholder = { Text("https://.../live.m3u8") },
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

                    Button(
                        onClick = {
                            MediaProbe.validateStreamUrl(linkUrlText)
                                .onSuccess { validUrl ->
                                    linkError = null
                                    onImportStreamUrl(validUrl, linkTitleText.trim().ifBlank { null })
                                }
                                .onFailure { err ->
                                    linkError = err.message ?: "Link inválido."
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
                            imageVector = Icons.Filled.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Puxar Stream e Abrir Editor")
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
