package com.offline.subtitletranslator.service

import com.offline.subtitletranslator.data.AudioSourceMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OverlayServiceState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isLocked: Boolean = false,
    val activeAudioSource: AudioSourceMode = AudioSourceMode.INTERNAL_AUDIO,
    val isLandscape: Boolean = false,
    val statusText: String = "جاهز للتشغيل",
    val latestEnglish: String = "",
    val latestArabic: String = "",
    val drmSilenceDetected: Boolean = false,
    val errorMessage: String? = null
)

object ServiceStateHolder {
    private val _state = MutableStateFlow(OverlayServiceState())
    val state: StateFlow<OverlayServiceState> = _state.asStateFlow()

    fun update(block: (OverlayServiceState) -> OverlayServiceState) {
        _state.update(block)
    }

    fun reset() {
        _state.value = OverlayServiceState()
    }
}
