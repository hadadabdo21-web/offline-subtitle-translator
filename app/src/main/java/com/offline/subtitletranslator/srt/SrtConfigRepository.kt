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

private val Context.srtConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "srt_config"
)

class SrtConfigRepository(private val context: Context) {

    private val secureKeyStore = SecureKeyStore(context)

    private object Keys {
        val PROVIDER_TYPE = stringPreferencesKey("provider_type")
        val OPENAI_BASE_URL = stringPreferencesKey("openai_base_url")
        val OPENAI_TRANSCRIPTION_MODEL = stringPreferencesKey("openai_transcription_model")
        val OPENAI_TRANSLATION_MODEL = stringPreferencesKey("openai_translation_model")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val CHUNK_MINUTES = intPreferencesKey("chunk_minutes")
        val OVERLAP_SECONDS = intPreferencesKey("overlap_seconds")
        val LAST_LANGUAGE = stringPreferencesKey("last_language")
    }

    val configFlow: Flow<SrtApiConfig> = context.srtConfigDataStore.data.map { prefs ->
        val provider = prefs[Keys.PROVIDER_TYPE]
            ?.let { runCatching { SrtProviderType.valueOf(it) }.getOrNull() }
            ?: SrtProviderType.OPENAI_COMPATIBLE

        val language = prefs[Keys.LAST_LANGUAGE]
            ?.let { runCatching { MovieLanguage.valueOf(it) }.getOrNull() }
            ?: MovieLanguage.AUTO

        SrtApiConfig(
            providerType = provider,
            openAiBaseUrl = prefs[Keys.OPENAI_BASE_URL] ?: "",
            openAiApiKey = secureKeyStore.getKey(SecureKeyStore.KEY_OPENAI_API),
            openAiTranscriptionModel = prefs[Keys.OPENAI_TRANSCRIPTION_MODEL] ?: "",
            openAiTranslationModel = prefs[Keys.OPENAI_TRANSLATION_MODEL] ?: "",
            geminiApiKey = secureKeyStore.getKey(SecureKeyStore.KEY_GEMINI_API),
            geminiModel = prefs[Keys.GEMINI_MODEL] ?: "",
            chunkMinutes = (prefs[Keys.CHUNK_MINUTES] ?: 5).coerceIn(2, 10),
            overlapSeconds = (prefs[Keys.OVERLAP_SECONDS] ?: 2).coerceIn(0, 5),
            lastLanguage = language
        )
    }

    suspend fun getCurrentConfig(): SrtApiConfig = configFlow.first()

    suspend fun saveProviderType(type: SrtProviderType) {
        context.srtConfigDataStore.edit { it[Keys.PROVIDER_TYPE] = type.name }
    }

    suspend fun saveOpenAiSettings(
        baseUrl: String,
        apiKey: String,
        transcriptionModel: String,
        translationModel: String
    ) {
        secureKeyStore.saveKey(SecureKeyStore.KEY_OPENAI_API, apiKey)
        context.srtConfigDataStore.edit {
            it[Keys.OPENAI_BASE_URL] = baseUrl.trim().trimEnd('/')
            it[Keys.OPENAI_TRANSCRIPTION_MODEL] = transcriptionModel.trim()
            it[Keys.OPENAI_TRANSLATION_MODEL] = translationModel.trim()
        }
    }

    suspend fun saveGeminiSettings(
        apiKey: String,
        model: String
    ) {
        secureKeyStore.saveKey(SecureKeyStore.KEY_GEMINI_API, apiKey)
        context.srtConfigDataStore.edit {
            it[Keys.GEMINI_MODEL] = model.trim()
        }
    }

    suspend fun saveChunkMinutes(minutes: Int) {
        context.srtConfigDataStore.edit { it[Keys.CHUNK_MINUTES] = minutes.coerceIn(2, 10) }
    }

    suspend fun saveLastLanguage(language: MovieLanguage) {
        context.srtConfigDataStore.edit { it[Keys.LAST_LANGUAGE] = language.name }
    }
}
