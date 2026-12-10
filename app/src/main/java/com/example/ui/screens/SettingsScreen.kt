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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.SettingsRepository
import com.example.engine.CloudAiClipAdvisor
import com.example.model.AiConnectionStatus
import com.example.model.AiProvider
import com.example.model.DailyAiUsage
import com.example.model.EncodeQualityPreset
import com.example.model.ProviderTelemetry
import com.example.model.StudioSettings
import com.example.model.VideoResolution
import com.example.ui.VnixUiState
import com.example.ui.components.MetricChip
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
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: VnixUiState,
    onSaveApiKey: (AiProvider, String) -> Unit,
    onRemoveApiKey: (AiProvider) -> Unit,
    onTestConnection: (AiProvider, String?) -> Unit,
    onSetSmartAiMode: (Boolean) -> Unit,
    onSetManualAiProvider: (AiProvider) -> Unit,
    onClearUsageHistory: () -> Unit,
    onUpdateSettings: (StudioSettings) -> Unit,
    onCleanupCache: () -> Unit
) {
    val todayIso = remember { SettingsRepository.todayIsoDate() }
    val todayUsage = remember(uiState.dailyUsage, todayIso) {
        uiState.dailyUsage.firstOrNull { it.date == todayIso }
    }
    val maxDayTokens = remember(uiState.dailyUsage) {
        uiState.dailyUsage.maxOfOrNull { it.totalTokens }?.coerceAtLeast(1L) ?: 1L
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Hero & Smart AI Selection Card (Requirement 9)
        item {
            SmartAiModeCard(
                uiState = uiState,
                todayUsage = todayUsage,
                onSetSmartAiMode = onSetSmartAiMode,
                onSetManualAiProvider = onSetManualAiProvider
            )
        }

        // 2 & 3. Groq & Gemini API Management + Live Telemetry Cards (Requirements 1..8)
        items(AiProvider.entries.size, key = { AiProvider.entries[it].id }) { index ->
            val provider = AiProvider.entries[index]
            val telemetry = uiState.telemetryMap[provider] ?: ProviderTelemetry(
                providerId = provider.id,
                status = if (uiState.settings.keyFor(provider).isBlank()) {
                    AiConnectionStatus.UNCONFIGURED
                } else {
                    AiConnectionStatus.UNTESTED
                }
            )
            ProviderApiCard(
                provider = provider,
                savedKey = uiState.settings.keyFor(provider),
                telemetry = telemetry,
                isTesting = provider in uiState.testingProviders,
                isPrimaryActive = uiState.smartDecision.primary == provider,
                dailyUsageList = uiState.dailyUsage,
                todayUsage = todayUsage,
                onSaveKey = { draft -> onSaveApiKey(provider, draft) },
                onRemoveKey = { onRemoveApiKey(provider) },
                onTestConnection = { draft -> onTestConnection(provider, draft) }
            )
        }

        // 4. Daily Consumption History (Requirement 10)
        item {
            DailyUsageHistoryCard(
                dailyUsage = uiState.dailyUsage,
                todayIso = todayIso,
                maxDayTokens = maxDayTokens,
                onClearHistory = onClearUsageHistory
            )
        }

        // 5. Preserved Local Video Studio Settings & Offline Verification
        item {
            StudioEncodingSettingsCard(
                uiState = uiState,
                onUpdateSettings = onUpdateSettings,
                onCleanupCache = onCleanupCache
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartAiModeCard(
    uiState: VnixUiState,
    todayUsage: DailyAiUsage?,
    onSetSmartAiMode: (Boolean) -> Unit,
    onSetManualAiProvider: (AiProvider) -> Unit
) {
    val decision = uiState.smartDecision
    val groqConnected = uiState.telemetryMap[AiProvider.GROQ]?.status == AiConnectionStatus.CONNECTED
    val geminiConnected = uiState.telemetryMap[AiProvider.GEMINI]?.status == AiConnectionStatus.CONNECTED
    val activeKeysCount = AiProvider.entries.count { uiState.settings.keyFor(it).isNotBlank() }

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
                            text = "Central de APIs & IA",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Monitoramento real, chaves locais e roteamento",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                MetricChip(
                    label = "$activeKeysCount/2 APIs",
                    accentColor = if (activeKeysCount > 0) VnixEmerald else VnixAmber
                )
            }

            // Summary pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetricChip(
                    label = "Hoje: ${formatTokenCount(todayUsage?.totalTokens ?: 0L)} tokens",
                    accentColor = VnixCyan
                )
                MetricChip(
                    label = "Análises hoje: ${todayUsage?.totalRequests ?: 0}",
                    accentColor = VnixPrimary
                )
                if (groqConnected || geminiConnected) {
                    val activeNames = listOfNotNull(
                        "Groq".takeIf { groqConnected },
                        "Gemini".takeIf { geminiConnected }
                    ).joinToString(" + ")
                    MetricChip(
                        label = "Online: $activeNames",
                        accentColor = VnixEmerald
                    )
                }
            }

            HorizontalDivider(color = VnixBorder)

            // Modo Inteligente toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Bolt,
                            contentDescription = null,
                            tint = VnixCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Modo Inteligente (Automático)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Escolhe a melhor API conectada e alterna automaticamente para a outra se atingir limite (HTTP 429) ou erro.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = uiState.settings.smartAiMode,
                    onCheckedChange = onSetSmartAiMode,
                    modifier = Modifier.testTag("settings_smart_ai_switch")
                )
            }

            Surface(
                color = VnixCardSoft,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, VnixBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (decision.primary != null) VnixEmerald else VnixAmber)
                    )
                    Text(
                        text = decision.reason,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (decision.primary != null) VnixCyan else VnixAmber
                    )
                }
            }

            if (!uiState.settings.smartAiMode) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Provedor Manual Selecionado:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AiProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = uiState.settings.aiProvider == provider,
                                onClick = { onSetManualAiProvider(provider) },
                                label = { Text(provider.label) },
                                modifier = Modifier.testTag("settings_manual_provider_${provider.id}")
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
private fun ProviderApiCard(
    provider: AiProvider,
    savedKey: String,
    telemetry: ProviderTelemetry,
    isTesting: Boolean,
    isPrimaryActive: Boolean,
    dailyUsageList: List<DailyAiUsage>,
    todayUsage: DailyAiUsage?,
    onSaveKey: (String) -> Unit,
    onRemoveKey: () -> Unit,
    onTestConnection: (String) -> Unit
) {
    var keyDraft by remember(savedKey, provider) { mutableStateOf(savedKey) }
    var showKey by remember(provider) { mutableStateOf(false) }

    val statusColor = statusColorFor(telemetry.status)
    val hasSavedKey = savedKey.isNotBlank()
    val hasChanges = keyDraft.trim() != savedKey.trim()

    val todayProviderTokens = when (provider) {
        AiProvider.GROQ -> todayUsage?.groqTokens ?: 0L
        AiProvider.GEMINI -> todayUsage?.geminiTokens ?: 0L
    }
    val todayProviderReqs = when (provider) {
        AiProvider.GROQ -> todayUsage?.groqRequests ?: 0
        AiProvider.GEMINI -> todayUsage?.geminiRequests ?: 0
    }

    val totalProviderTokens = remember(dailyUsageList, provider) {
        dailyUsageList.sumOf { day ->
            when (provider) {
                AiProvider.GROQ -> day.groqTokens
                AiProvider.GEMINI -> day.geminiTokens
            }
        }
    }
    val totalProviderReqs = remember(dailyUsageList, provider) {
        dailyUsageList.sumOf { day ->
            when (provider) {
                AiProvider.GROQ -> day.groqRequests
                AiProvider.GEMINI -> day.geminiRequests
            }
        }
    }
    val avgTokensPerReq = if (totalProviderReqs > 0 && totalProviderTokens > 0L) {
        (totalProviderTokens / totalProviderReqs).toInt().coerceAtLeast(1)
    } else null

    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isPrimaryActive) VnixCyan.copy(alpha = 0.55f) else VnixBorder
        ),
        colors = CardDefaults.cardColors(containerColor = VnixCard),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_provider_card_${provider.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Status Indicator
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
                        tint = statusColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = provider.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            if (isPrimaryActive) {
                                Surface(
                                    color = VnixCyan.copy(alpha = 0.16f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, VnixCyan.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "Principal",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VnixCyan,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Chave grátis em ${provider.hintUrl}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    color = statusColor.copy(alpha = 0.14f),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("settings_status_badge_${provider.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = telemetry.status.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // Active model, latency, last checked
            if (telemetry.lastCheckedAtMs != null || !telemetry.activeModel.isNullOrBlank()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    telemetry.activeModel?.let { model ->
                        MetricChip(model, accentColor = VnixCyan)
                    }
                    telemetry.latencyMs?.let { ms ->
                        MetricChip("${ms} ms", accentColor = VnixEmerald)
                    }
                    if (telemetry.availableModelsCount > 0) {
                        MetricChip("${telemetry.availableModelsCount} modelos", accentColor = VnixPrimary)
                    }
                    telemetry.lastCheckedAtMs?.let { ts ->
                        MetricChip("Testado ${formatTimeHm(ts)}", accentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            if (!telemetry.lastError.isNullOrBlank()) {
                Surface(
                    color = VnixCoralContainer,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, VnixCoral.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = telemetry.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Key Input + Save/Replace/Remove + Test Connection
            OutlinedTextField(
                value = keyDraft,
                onValueChange = { keyDraft = it },
                label = { Text("Chave API (${provider.label})") },
                placeholder = {
                    Text(if (provider == AiProvider.GROQ) "gsk_..." else "AIza...")
                },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(
                        onClick = { showKey = !showKey },
                        modifier = Modifier.testTag("settings_toggle_vis_${provider.id}")
                    ) {
                        Icon(
                            imageVector = if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (showKey) "Ocultar chave" else "Mostrar chave"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_key_input_${provider.id}")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onSaveKey(keyDraft) },
                    enabled = keyDraft.isNotBlank() && (hasChanges || !hasSavedKey),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_save_key_${provider.id}")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (hasSavedKey && hasChanges) "Substituir" else "Salvar")
                }

                OutlinedButton(
                    onClick = { onTestConnection(keyDraft) },
                    enabled = keyDraft.isNotBlank() && !isTesting,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_test_conn_${provider.id}")
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = VnixCyan,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(if (isTesting) "Testando..." else "Testar Conexão")
                }

                IconButton(
                    onClick = {
                        keyDraft = ""
                        onRemoveKey()
                    },
                    enabled = hasSavedKey || keyDraft.isNotBlank(),
                    modifier = Modifier
                        .size(48.dp)
                        .border(1.dp, VnixBorder, RoundedCornerShape(10.dp))
                        .testTag("settings_remove_key_${provider.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Remover chave ${provider.label}",
                        tint = if (hasSavedKey || keyDraft.isNotBlank()) VnixCoral else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Real Consumption, Progress Bars, Reset Timing & Remaining Estimates
            Surface(
                color = VnixBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, VnixBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Consumo & Limites Reais",
                            style = MaterialTheme.typography.titleSmall,
                            color = VnixCyan
                        )
                        Text(
                            text = "Hoje: ${formatTokenCount(todayProviderTokens)} tok • $todayProviderReqs req",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    if (provider == AiProvider.GROQ) {
                        GroqTelemetryBlock(
                            telemetry = telemetry,
                            avgTokensPerReq = avgTokensPerReq,
                            totalTokensRecorded = totalProviderTokens,
                            totalReqsRecorded = totalProviderReqs
                        )
                    } else {
                        GeminiTelemetryBlock(
                            todayTokens = todayProviderTokens,
                            todayReqs = todayProviderReqs,
                            avgTokensPerReq = avgTokensPerReq,
                            totalTokensRecorded = totalProviderTokens,
                            totalReqsRecorded = totalProviderReqs
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroqTelemetryBlock(
    telemetry: ProviderTelemetry,
    avgTokensPerReq: Int?,
    totalTokensRecorded: Long,
    totalReqsRecorded: Int
) {
    val limitReq = telemetry.limitRequests
    val remReq = telemetry.remainingRequests
    val limitTok = telemetry.limitTokens
    val remTok = telemetry.remainingTokens

    if (telemetry.quotaHeadersAvailable && limitReq != null && remReq != null && limitReq > 0) {
        val usedReq = (limitReq - remReq).coerceIn(0, limitReq)
        val reqRatio = (usedReq.toFloat() / limitReq.toFloat()).coerceIn(0f, 1f)
        val reqColor = progressColorFor(reqRatio)

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Requisições Diárias (RPD real)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "$remReq restantes / $limitReq (${(reqRatio * 100).toInt()}% usado)",
                    style = MaterialTheme.typography.labelSmall,
                    color = reqColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
            LinearProgressIndicator(
                progress = { reqRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape),
                color = reqColor,
                trackColor = VnixCardSoft
            )
        }
    }

    if (telemetry.quotaHeadersAvailable && limitTok != null && remTok != null && limitTok > 0) {
        val usedTok = (limitTok - remTok).coerceIn(0, limitTok)
        val tokRatio = (usedTok.toFloat() / limitTok.toFloat()).coerceIn(0f, 1f)
        val tokColor = progressColorFor(tokRatio)

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Tokens por Minuto (TPM real)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${formatTokenCount(remTok.toLong())} / ${formatTokenCount(limitTok.toLong())}",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
            LinearProgressIndicator(
                progress = { tokRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape),
                color = tokColor,
                trackColor = VnixCardSoft
            )
        }
    }

    if (!telemetry.quotaHeadersAvailable) {
        Text(
            text = "Limites reais da sua chave ainda não lidos. Toque em \"Testar Conexão\" ou analise um clipe para ler os headers RPD/TPM da Groq.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        Text(
            text = "Nota: A API da Groq informa RPD (diário) e TPM (por minuto) nos headers, mas não expõe TPD diário de tokens.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // Renewal timing
    val resetReqLabel = CloudAiClipAdvisor.formatRateLimitResetPt(telemetry.resetRequestsRaw)
    val resetTokLabel = CloudAiClipAdvisor.formatRateLimitResetPt(telemetry.resetTokensRaw)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Schedule,
            contentDescription = null,
            tint = VnixCyan,
            modifier = Modifier.size(15.dp)
        )
        val renewalText = when {
            resetReqLabel != null && resetTokLabel != null ->
                "Renovação real: RPD em $resetReqLabel • TPM em $resetTokLabel"
            resetReqLabel != null ->
                "Renovação real das requisições (RPD): em $resetReqLabel"
            resetTokLabel != null ->
                "Renovação real de tokens/min (TPM): em $resetTokLabel"
            else ->
                "Renovação: disponível após testar ou enviar uma requisição à Groq."
        }
        Text(
            text = renewalText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }

    // Remaining analyses estimate based on real measured values
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.BarChart,
            contentDescription = null,
            tint = VnixEmerald,
            modifier = Modifier.size(15.dp)
        )
        val estimateText = buildString {
            if (remReq != null) {
                append("Estimativa real: ~$remReq análises restantes hoje (RPD)")
                if (remTok != null && avgTokensPerReq != null) {
                    val perMin = (remTok / avgTokensPerReq).coerceAtLeast(0)
                    append(" • ~$perMin/min pelo TPM")
                }
            } else if (avgTokensPerReq != null) {
                append("Média medida: ~$avgTokensPerReq tokens/análise ($totalReqsRecorded req, ${formatTokenCount(totalTokensRecorded)} tok acumulados).")
            } else {
                append("Sem estimativa ainda: execute 1 análise real para medir o gasto médio por clipe.")
            }
        }
        Text(
            text = estimateText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun GeminiTelemetryBlock(
    todayTokens: Long,
    todayReqs: Int,
    avgTokensPerReq: Int?,
    totalTokensRecorded: Long,
    totalReqsRecorded: Int
) {
    Text(
        text = "Uso real medido pela API (usageMetadata): $todayReqs análise(s) hoje (${formatTokenCount(todayTokens)} tokens) • ${formatTokenCount(totalTokensRecorded)} tokens em $totalReqsRecorded análise(s) no histórico.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface
    )

    // Truthful progress/notice bar: Gemini API doesn't expose remaining quota headers
    Surface(
        color = VnixCardSoft,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, VnixBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = null,
                tint = VnixAmber,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Limite restante / barra de saldo indisponível: a API REST do Google Gemini não retorna headers de cota restante (consulte seu painel em aistudio.google.com).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Schedule,
            contentDescription = null,
            tint = VnixCyan,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = "Renovação documentada pelo Google: cota diária à 00:00 PT (~04h–05h horário de Brasília).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.BarChart,
            contentDescription = null,
            tint = VnixEmerald,
            modifier = Modifier.size(15.dp)
        )
        val estimateText = if (avgTokensPerReq != null) {
            "Média real medida: ~$avgTokensPerReq tokens/análise. Análises restantes não estimáveis sem o teto da cota no endpoint."
        } else {
            "Sem análises medidas no Gemini ainda. Rode uma análise real para medir tokens/clipe."
        }
        Text(
            text = estimateText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailyUsageHistoryCard(
    dailyUsage: List<DailyAiUsage>,
    todayIso: String,
    maxDayTokens: Long,
    onClearHistory: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, VnixBorder),
        colors = CardDefaults.cardColors(containerColor = VnixCard),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_daily_history_card")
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
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        tint = VnixCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Histórico de Consumo por Dia",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (dailyUsage.isNotEmpty()) {
                    TextButton(
                        onClick = onClearHistory,
                        modifier = Modifier.testTag("settings_clear_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = VnixCoral
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Limpar", color = VnixCoral)
                    }
                }
            }

            Text(
                text = "Tokens e requisições reais registrados a partir das respostas das APIs (últimos 30 dias).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (dailyUsage.isEmpty()) {
                Surface(
                    color = VnixBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, VnixBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Nenhum consumo registrado ainda. Teste uma conexão ou avalie um clipe na aba IA para iniciar o histórico real.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    dailyUsage.forEach { day ->
                        val ratio = (day.totalTokens.toFloat() / maxDayTokens.toFloat()).coerceIn(0f, 1f)
                        Surface(
                            color = VnixBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, VnixBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatIsoDatePt(day.date, todayIso),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${formatTokenCount(day.totalTokens)} tokens • ${day.totalRequests} req",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = VnixCyan
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { ratio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(CircleShape),
                                    color = VnixCyan,
                                    trackColor = VnixCardSoft
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (day.groqRequests > 0 || day.groqTokens > 0L) {
                                        MetricChip(
                                            label = "Groq: ${formatTokenCount(day.groqTokens)} tok (${day.groqRequests})",
                                            accentColor = VnixEmerald
                                        )
                                    }
                                    if (day.geminiRequests > 0 || day.geminiTokens > 0L) {
                                        MetricChip(
                                            label = "Gemini: ${formatTokenCount(day.geminiTokens)} tok (${day.geminiRequests})",
                                            accentColor = VnixPrimary
                                        )
                                    }
                                }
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
private fun StudioEncodingSettingsCard(
    uiState: VnixUiState,
    onUpdateSettings: (StudioSettings) -> Unit,
    onCleanupCache: () -> Unit
) {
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = null,
                    tint = VnixCyan,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Estúdio Local & Codificação Offline",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Text(
                text = "Importação, cortes, detecção de áudio/movimento, legendas e exportação H.264 continuam funcionando 100% offline no aparelho.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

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
                    modifier = Modifier.testTag("settings_screen_lite_mode_switch")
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
                            append("Motor local offline (Media3): ATIVO")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun statusColorFor(status: AiConnectionStatus): Color = when (status) {
    AiConnectionStatus.CONNECTED -> VnixEmerald
    AiConnectionStatus.UNTESTED -> VnixCyan
    AiConnectionStatus.UNCONFIGURED -> VnixAmber
    AiConnectionStatus.RATE_LIMITED, AiConnectionStatus.ERROR -> VnixCoral
}

private fun progressColorFor(usedRatio: Float): Color = when {
    usedRatio >= 0.90f -> VnixCoral
    usedRatio >= 0.72f -> VnixAmber
    else -> VnixEmerald
}

private fun formatTokenCount(tokens: Long): String {
    return NumberFormat.getIntegerInstance(Locale("pt", "BR")).format(tokens)
}

private fun formatTimeHm(ms: Long): String {
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
}

private fun formatIsoDatePt(iso: String, todayIso: String): String {
    if (iso == todayIso) return "Hoje ($iso)"
    return runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)
        if (parsed != null) SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(parsed) else iso
    }.getOrDefault(iso)
}
