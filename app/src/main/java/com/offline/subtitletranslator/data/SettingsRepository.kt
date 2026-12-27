package com.offline.subtitletranslator.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.subtitleDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "subtitle_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DISPLAY_MODE = stringPreferencesKey("display_mode")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val LATENCY_MODE = stringPreferencesKey("latency_mode")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val BG_OPACITY = floatPreferencesKey("bg_opacity")
        val LANDSCAPE_BOTTOM_OFFSET_DP = intPreferencesKey("landscape_bottom_offset_dp")
        val PORTRAIT_BOTTOM_OFFSET_DP = intPreferencesKey("portrait_bottom_offset_dp")
        val LANDSCAPE_WIDTH_FRACTION = floatPreferencesKey("landscape_width_fraction")
        val CLICK_THROUGH_LOCKED = booleanPreferencesKey("click_through_locked")
        val PORTRAIT_X = intPreferencesKey("portrait_x")
        val PORTRAIT_Y = intPreferencesKey("portrait_y")
        val PORTRAIT_HAS_CUSTOM = booleanPreferencesKey("portrait_has_custom")
        val LANDSCAPE_X = intPreferencesKey("landscape_x")
        val LANDSCAPE_Y = intPreferencesKey("landscape_y")
        val LANDSCAPE_HAS_CUSTOM = booleanPreferencesKey("landscape_has_custom")
    }

    val settingsFlow: Flow<SubtitleSettings> = context.subtitleDataStore.data.map { prefs ->
        val displayMode = prefs[Keys.DISPLAY_MODE]
            ?.let { runCatching { DisplayMode.valueOf(it) }.getOrNull() }
            ?: DisplayMode.ARABIC_ONLY

        val audioSource = prefs[Keys.AUDIO_SOURCE]
            ?.let { runCatching { AudioSourceMode.valueOf(it) }.getOrNull() }
            ?: AudioSourceMode.INTERNAL_AUDIO

        val latencyMode = prefs[Keys.LATENCY_MODE]
            ?.let { runCatching { LatencyMode.valueOf(it) }.getOrNull() }
            ?: LatencyMode.BALANCED

        SubtitleSettings(
            displayMode = displayMode,
            audioSourceMode = audioSource,
            latencyMode = latencyMode,
            fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 18f).coerceIn(13f, 30f),
            bgOpacity = (prefs[Keys.BG_OPACITY] ?: 0.78f).coerceIn(0.2f, 0.95f),
            landscapeBottomOffsetDp = (prefs[Keys.LANDSCAPE_BOTTOM_OFFSET_DP] ?: 84).coerceIn(16, 180),
            portraitBottomOffsetDp = (prefs[Keys.PORTRAIT_BOTTOM_OFFSET_DP] ?: 110).coerceIn(16, 260),
            landscapeWidthFraction = (prefs[Keys.LANDSCAPE_WIDTH_FRACTION] ?: 0.78f).coerceIn(0.75f, 0.80f),
            clickThroughLocked = prefs[Keys.CLICK_THROUGH_LOCKED] ?: false,
            portraitX = prefs[Keys.PORTRAIT_X] ?: 0,
            portraitY = prefs[Keys.PORTRAIT_Y] ?: 0,
            portraitHasCustomPos = prefs[Keys.PORTRAIT_HAS_CUSTOM] ?: false,
            landscapeX = prefs[Keys.LANDSCAPE_X] ?: 0,
            landscapeY = prefs[Keys.LANDSCAPE_Y] ?: 0,
            landscapeHasCustomPos = prefs[Keys.LANDSCAPE_HAS_CUSTOM] ?: false
        )
    }

    suspend fun setDisplayMode(mode: DisplayMode) {
        context.subtitleDataStore.edit { it[Keys.DISPLAY_MODE] = mode.name }
    }

    suspend fun setAudioSourceMode(mode: AudioSourceMode) {
        context.subtitleDataStore.edit { it[Keys.AUDIO_SOURCE] = mode.name }
    }

    suspend fun setLatencyMode(mode: LatencyMode) {
        context.subtitleDataStore.edit { it[Keys.LATENCY_MODE] = mode.name }
    }

    suspend fun setFontSizeSp(sizeSp: Float) {
        context.subtitleDataStore.edit { it[Keys.FONT_SIZE_SP] = sizeSp.coerceIn(13f, 30f) }
    }

    suspend fun setBgOpacity(opacity: Float) {
        context.subtitleDataStore.edit { it[Keys.BG_OPACITY] = opacity.coerceIn(0.2f, 0.95f) }
    }

    suspend fun setLandscapeBottomOffsetDp(offsetDp: Int) {
        context.subtitleDataStore.edit {
            it[Keys.LANDSCAPE_BOTTOM_OFFSET_DP] = offsetDp.coerceIn(16, 180)
            // When user adjusts the landscape bottom offset slider, snap landscape back to default centered formula
            it[Keys.LANDSCAPE_HAS_CUSTOM] = false
        }
    }

    suspend fun setClickThroughLocked(locked: Boolean) {
        context.subtitleDataStore.edit { it[Keys.CLICK_THROUGH_LOCKED] = locked }
    }

    suspend fun savePortraitPosition(x: Int, y: Int) {
        context.subtitleDataStore.edit {
            it[Keys.PORTRAIT_X] = x
            it[Keys.PORTRAIT_Y] = y
            it[Keys.PORTRAIT_HAS_CUSTOM] = true
        }
    }

    suspend fun saveLandscapePosition(x: Int, y: Int) {
        context.subtitleDataStore.edit {
            it[Keys.LANDSCAPE_X] = x
            it[Keys.LANDSCAPE_Y] = y
            it[Keys.LANDSCAPE_HAS_CUSTOM] = true
        }
    }

    suspend fun resetPositionsToCenter() {
        context.subtitleDataStore.edit {
            it[Keys.PORTRAIT_HAS_CUSTOM] = false
            it[Keys.LANDSCAPE_HAS_CUSTOM] = false
            it[Keys.PORTRAIT_X] = 0
            it[Keys.PORTRAIT_Y] = 0
            it[Keys.LANDSCAPE_X] = 0
            it[Keys.LANDSCAPE_Y] = 0
        }
    }
}
