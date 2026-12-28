package com.offline.subtitletranslator.srt

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.offlineSrtDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "offline_srt_prefs"
)

class OfflineSrtPreferences(private val context: Context) {

    private object Keys {
        val ACTIVE_MODEL_FILE = stringPreferencesKey("active_model_file")
        val CHUNK_SECONDS = intPreferencesKey("chunk_seconds")
        val LAST_LANGUAGE = stringPreferencesKey("last_language")
    }

    val settingsFlow: Flow<OfflineSrtSettings> = context.offlineSrtDataStore.data.map { prefs ->
        val language = prefs[Keys.LAST_LANGUAGE]
            ?.let { runCatching { MovieLanguage.valueOf(it) }.getOrNull() }
            ?: MovieLanguage.AUTO
        OfflineSrtSettings(
            activeModelFileName = prefs[Keys.ACTIVE_MODEL_FILE] ?: "",
            chunkSeconds = (prefs[Keys.CHUNK_SECONDS] ?: 90).coerceIn(60, 120),
            overlapSeconds = 2,
            lastLanguage = language
        )
    }

    suspend fun getCurrent(): OfflineSrtSettings = settingsFlow.first()

    suspend fun setActiveModelFileName(fileName: String) {
        context.offlineSrtDataStore.edit { it[Keys.ACTIVE_MODEL_FILE] = fileName }
    }

    suspend fun setChunkSeconds(seconds: Int) {
        context.offlineSrtDataStore.edit { it[Keys.CHUNK_SECONDS] = seconds.coerceIn(60, 120) }
    }

    suspend fun setLastLanguage(language: MovieLanguage) {
        context.offlineSrtDataStore.edit { it[Keys.LAST_LANGUAGE] = language.name }
    }
}
