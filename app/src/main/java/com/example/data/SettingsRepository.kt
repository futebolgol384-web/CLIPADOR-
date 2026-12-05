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
        val MAX_AUTO_CLIPS = intPreferencesKey("max_auto_clips")
        val AUTO_SAVE_GALLERY = booleanPreferencesKey("auto_save_gallery")
        val CLOUD_SERVER_URL = stringPreferencesKey("cloud_server_url")
        val CLOUD_SERVER_TOKEN = stringPreferencesKey("cloud_server_token")
    }

    val settingsFlow: Flow<StudioSettings> = context.settingsDataStore.data.map { prefs ->
        StudioSettings(
            encodePreset = EncodeQualityPreset.fromId(prefs[Keys.ENCODE_PRESET] ?: "veryfast"),
            defaultResolution = VideoResolution.fromId(prefs[Keys.DEFAULT_RES] ?: "720x1280"),
            silenceDb = (prefs[Keys.SILENCE_DB] ?: -30).coerceIn(-55, -12),
            minSilenceSec = (prefs[Keys.MIN_SILENCE_SEC] ?: 0.6f).coerceIn(0.2f, 3.0f),
            targetClipDuration = (prefs[Keys.TARGET_DURATION] ?: 30).coerceIn(10, 120),
            maxAutoClips = (prefs[Keys.MAX_AUTO_CLIPS] ?: 8).coerceIn(1, 20),
            autoSaveGallery = prefs[Keys.AUTO_SAVE_GALLERY] ?: true,
            cloudServerUrl = prefs[Keys.CLOUD_SERVER_URL] ?: "",
            cloudServerToken = prefs[Keys.CLOUD_SERVER_TOKEN] ?: ""
        )
    }

    suspend fun getSettings(): StudioSettings = settingsFlow.first()

    suspend fun updateSettings(settings: StudioSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.ENCODE_PRESET] = settings.encodePreset.id
            prefs[Keys.DEFAULT_RES] = settings.defaultResolution.id
            prefs[Keys.SILENCE_DB] = settings.silenceDb.coerceIn(-55, -12)
            prefs[Keys.MIN_SILENCE_SEC] = settings.minSilenceSec.coerceIn(0.2f, 3.0f)
            prefs[Keys.TARGET_DURATION] = settings.targetClipDuration.coerceIn(10, 120)
            prefs[Keys.MAX_AUTO_CLIPS] = settings.maxAutoClips.coerceIn(1, 20)
            prefs[Keys.AUTO_SAVE_GALLERY] = settings.autoSaveGallery
            prefs[Keys.CLOUD_SERVER_URL] = settings.cloudServerUrl.trim()
            prefs[Keys.CLOUD_SERVER_TOKEN] = settings.cloudServerToken.trim()
        }
    }
}
