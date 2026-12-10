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
import com.example.model.AiProvider
import com.example.model.AnalysisFocusMode
import com.example.model.EncodeQualityPreset
import com.example.model.StudioSettings
import com.example.model.VideoResolution
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "vnix_settings")

class SettingsRepository(private val context: Context) {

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
        val GROQ_API_KEY = stringPreferencesKey("groq_api_key")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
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
            groqApiKey = prefs[Keys.GROQ_API_KEY] ?: "",
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: ""
        )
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
            prefs[Keys.GROQ_API_KEY] = settings.groqApiKey.trim()
            prefs[Keys.GEMINI_API_KEY] = settings.geminiApiKey.trim()
        }
    }
}
