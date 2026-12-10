package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AiConnectionStatus
import com.example.model.AiProvider
import com.example.model.AnalysisFocusMode
import com.example.model.DailyAiUsage
import com.example.model.EncodeQualityPreset
import com.example.model.ProviderTelemetry
import com.example.model.StudioSettings
import com.example.model.VideoResolution
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "vnix_settings")

class SettingsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val ENCODE_PRESET = stringPreferencesKey("encode_preset")
        val DEFAULT_RES = stringPreferencesKey("default_resolution")
        val SILENCE_DB = intPreferencesKey("silence_db")
        val MIN_SILENCE_SEC = floatPreferencesKey("min_silence_sec")
        val TARGET_DURATION = intPreferencesKey("target_clip_duration")
        val EXACT_DURATION = booleanPreferencesKey("exact_clip_duration")
        val MAX_AUTO_CLIPS = intPreferencesKey("max_auto_clips")
        val ANALYSIS_FOCUS = stringPreferencesKey("analysis_focus")
        val AUTO_SAVE_GALLERY = booleanPreferencesKey("auto_save_gallery")
        val LITE_MODE = booleanPreferencesKey("lite_mode")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val SMART_AI_MODE = booleanPreferencesKey("smart_ai_mode")
        val GROQ_API_KEY = stringPreferencesKey("groq_api_key")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val AI_TELEMETRY_JSON = stringPreferencesKey("ai_telemetry_json")
        val AI_DAILY_USAGE_JSON = stringPreferencesKey("ai_daily_usage_json")
    }

    val settingsFlow: Flow<StudioSettings> = context.settingsDataStore.data.map { prefs ->
        StudioSettings(
            encodePreset = EncodeQualityPreset.fromId(prefs[Keys.ENCODE_PRESET] ?: "veryfast"),
            defaultResolution = VideoResolution.fromId(prefs[Keys.DEFAULT_RES] ?: "720x1280"),
            silenceDb = (prefs[Keys.SILENCE_DB] ?: -30).coerceIn(-55, -12),
            minSilenceSec = (prefs[Keys.MIN_SILENCE_SEC] ?: 0.6f).coerceIn(0.2f, 3.0f),
            targetClipDuration = (prefs[Keys.TARGET_DURATION] ?: 30).coerceIn(5, 180),
            exactClipDuration = prefs[Keys.EXACT_DURATION] ?: true,
            maxAutoClips = (prefs[Keys.MAX_AUTO_CLIPS] ?: 8).coerceIn(1, 20),
            analysisFocus = AnalysisFocusMode.fromId(prefs[Keys.ANALYSIS_FOCUS] ?: "balanced"),
            autoSaveGallery = prefs[Keys.AUTO_SAVE_GALLERY] ?: true,
            liteMode = prefs[Keys.LITE_MODE] ?: false,
            aiProvider = AiProvider.fromId(prefs[Keys.AI_PROVIDER] ?: "groq"),
            smartAiMode = prefs[Keys.SMART_AI_MODE] ?: true,
            groqApiKey = prefs[Keys.GROQ_API_KEY] ?: "",
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: ""
        )
    }

    val telemetryFlow: Flow<Map<AiProvider, ProviderTelemetry>> = context.settingsDataStore.data.map { prefs ->
        val raw = prefs[Keys.AI_TELEMETRY_JSON]
        val list = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<ProviderTelemetry>>(raw) }.getOrDefault(emptyList())
        }
        val byProvider = AiProvider.entries.associateWith { provider ->
            val keyPresent = when (provider) {
                AiProvider.GROQ -> !prefs[Keys.GROQ_API_KEY].isNullOrBlank()
                AiProvider.GEMINI -> !prefs[Keys.GEMINI_API_KEY].isNullOrBlank()
            }
            val saved = list.firstOrNull { it.providerId == provider.id }
            when {
                !keyPresent -> ProviderTelemetry(
                    providerId = provider.id,
                    status = AiConnectionStatus.UNCONFIGURED
                )
                saved != null -> saved.copy(
                    status = if (saved.status == AiConnectionStatus.UNCONFIGURED) {
                        AiConnectionStatus.UNTESTED
                    } else {
                        saved.status
                    }
                )
                else -> ProviderTelemetry(
                    providerId = provider.id,
                    status = AiConnectionStatus.UNTESTED
                )
            }
        }
        byProvider
    }

    val dailyUsageFlow: Flow<List<DailyAiUsage>> = context.settingsDataStore.data.map { prefs ->
        val raw = prefs[Keys.AI_DAILY_USAGE_JSON]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<DailyAiUsage>>(raw) }
                .getOrDefault(emptyList())
                .sortedByDescending { it.date }
        }
    }

    suspend fun getSettings(): StudioSettings = settingsFlow.first()

    suspend fun updateSettings(settings: StudioSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.ENCODE_PRESET] = settings.encodePreset.id
            prefs[Keys.DEFAULT_RES] = settings.defaultResolution.id
            prefs[Keys.SILENCE_DB] = settings.silenceDb.coerceIn(-55, -12)
            prefs[Keys.MIN_SILENCE_SEC] = settings.minSilenceSec.coerceIn(0.2f, 3.0f)
            prefs[Keys.TARGET_DURATION] = settings.targetClipDuration.coerceIn(5, 180)
            prefs[Keys.EXACT_DURATION] = settings.exactClipDuration
            prefs[Keys.MAX_AUTO_CLIPS] = settings.maxAutoClips.coerceIn(1, 20)
            prefs[Keys.ANALYSIS_FOCUS] = settings.analysisFocus.id
            prefs[Keys.AUTO_SAVE_GALLERY] = settings.autoSaveGallery
            prefs[Keys.LITE_MODE] = settings.liteMode
            prefs[Keys.AI_PROVIDER] = settings.aiProvider.id
            prefs[Keys.SMART_AI_MODE] = settings.smartAiMode
            prefs[Keys.GROQ_API_KEY] = settings.groqApiKey.trim()
            prefs[Keys.GEMINI_API_KEY] = settings.geminiApiKey.trim()
        }
    }

    suspend fun saveProviderTelemetry(telemetry: ProviderTelemetry) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.AI_TELEMETRY_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<ProviderTelemetry>>(raw) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current.filterNot { it.providerId == telemetry.providerId } + telemetry
            prefs[Keys.AI_TELEMETRY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun clearProviderTelemetry(provider: AiProvider) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.AI_TELEMETRY_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<ProviderTelemetry>>(raw) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current.filterNot { it.providerId == provider.id }
            prefs[Keys.AI_TELEMETRY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun recordAiUsage(
        provider: AiProvider,
        tokensUsed: Int,
        requestsCount: Int = 1,
        dateIso: String = todayIsoDate()
    ) {
        val safeTokens = tokensUsed.coerceAtLeast(0).toLong()
        val safeReqs = requestsCount.coerceAtLeast(0)
        if (safeTokens == 0L && safeReqs == 0) return

        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.AI_DAILY_USAGE_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<DailyAiUsage>>(raw) }.getOrDefault(emptyList())
            }.orEmpty().toMutableList()

            val idx = current.indexOfFirst { it.date == dateIso }
            val existing = if (idx >= 0) current[idx] else DailyAiUsage(date = dateIso)
            val updatedDay = when (provider) {
                AiProvider.GROQ -> existing.copy(
                    groqTokens = existing.groqTokens + safeTokens,
                    groqRequests = existing.groqRequests + safeReqs
                )
                AiProvider.GEMINI -> existing.copy(
                    geminiTokens = existing.geminiTokens + safeTokens,
                    geminiRequests = existing.geminiRequests + safeReqs
                )
            }
            if (idx >= 0) {
                current[idx] = updatedDay
            } else {
                current.add(updatedDay)
            }
            val pruned = current.sortedByDescending { it.date }.take(30)
            prefs[Keys.AI_DAILY_USAGE_JSON] = json.encodeToString(pruned)
        }
    }

    suspend fun clearDailyUsageHistory() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(Keys.AI_DAILY_USAGE_JSON)
        }
    }

    companion object {
        fun todayIsoDate(nowMs: Long = System.currentTimeMillis()): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        }
    }
}
