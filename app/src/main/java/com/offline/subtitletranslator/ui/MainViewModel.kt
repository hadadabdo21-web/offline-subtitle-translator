package com.offline.subtitletranslator.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.offline.subtitletranslator.SubtitleApp
import com.offline.subtitletranslator.data.AudioSourceMode
import com.offline.subtitletranslator.data.DisplayMode
import com.offline.subtitletranslator.data.SubtitleSettings
import com.offline.subtitletranslator.ml.ModelDownloadState
import com.offline.subtitletranslator.ml.TranslationManager
import com.offline.subtitletranslator.ml.TranslationModelState
import com.offline.subtitletranslator.ml.VoskModelManager
import com.offline.subtitletranslator.service.OverlayServiceState
import com.offline.subtitletranslator.service.ServiceStateHolder
import com.offline.subtitletranslator.util.PermissionHelper
import com.offline.subtitletranslator.util.PermissionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = (application as SubtitleApp).settingsRepository
    private val voskModelManager = VoskModelManager(application)
    private val translationManager = TranslationManager()

    val settings: StateFlow<SubtitleSettings> = settingsRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SubtitleSettings()
        )

    val serviceState: StateFlow<OverlayServiceState> = ServiceStateHolder.state

    private val _permissions = MutableStateFlow(PermissionHelper.checkStatus(application))
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    private val _voskState = MutableStateFlow<ModelDownloadState>(
        voskModelManager.getModelPath()?.let { ModelDownloadState.Ready(it) }
            ?: ModelDownloadState.NotDownloaded
    )
    val voskState: StateFlow<ModelDownloadState> = _voskState.asStateFlow()

    private val _translationState = MutableStateFlow<TranslationModelState>(TranslationModelState.Checking)
    val translationState: StateFlow<TranslationModelState> = _translationState.asStateFlow()

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    init {
        refreshModelsAndPermissions()
    }

    fun refreshPermissions() {
        _permissions.value = PermissionHelper.checkStatus(getApplication())
    }

    fun refreshModelsAndPermissions() {
        refreshPermissions()
        val path = voskModelManager.getModelPath()
        _voskState.value = if (path != null) {
            ModelDownloadState.Ready(path)
        } else if (_voskState.value !is ModelDownloadState.Downloading &&
            _voskState.value !is ModelDownloadState.Extracting
        ) {
            ModelDownloadState.NotDownloaded
        } else {
            _voskState.value
        }

        viewModelScope.launch {
            if (_translationState.value !is TranslationModelState.Downloading) {
                val ready = translationManager.isModelDownloaded()
                _translationState.value = if (ready) {
                    TranslationModelState.Ready
                } else {
                    TranslationModelState.NotDownloaded
                }
            }
        }
    }

    fun downloadVoskModel() {
        if (_voskState.value is ModelDownloadState.Downloading ||
            _voskState.value is ModelDownloadState.Extracting
        ) return

        viewModelScope.launch {
            voskModelManager.downloadAndInstall { state ->
                _voskState.value = state
            }
        }
    }

    fun downloadTranslationModel() {
        if (_translationState.value is TranslationModelState.Downloading) return
        viewModelScope.launch {
            translationManager.downloadModel { state ->
                _translationState.value = state
            }
        }
    }

    fun setDisplayMode(mode: DisplayMode) {
        viewModelScope.launch { settingsRepository.setDisplayMode(mode) }
    }

    fun setAudioSourceMode(mode: AudioSourceMode) {
        viewModelScope.launch { settingsRepository.setAudioSourceMode(mode) }
    }

    fun setLatencyMode(mode: com.offline.subtitletranslator.data.LatencyMode) {
        viewModelScope.launch { settingsRepository.setLatencyMode(mode) }
    }

    fun setFontSizeSp(sizeSp: Float) {
        viewModelScope.launch { settingsRepository.setFontSizeSp(sizeSp) }
    }

    fun setBgOpacity(opacity: Float) {
        viewModelScope.launch { settingsRepository.setBgOpacity(opacity) }
    }

    fun setLandscapeBottomOffsetDp(offsetDp: Int) {
        viewModelScope.launch { settingsRepository.setLandscapeBottomOffsetDp(offsetDp) }
    }

    fun setClickThroughLocked(locked: Boolean) {
        viewModelScope.launch { settingsRepository.setClickThroughLocked(locked) }
    }

    fun resetPositionsToCenter() {
        viewModelScope.launch {
            settingsRepository.resetPositionsToCenter()
            _uiMessage.value = "تمت إعادة ضبط موضع الترجمة للوسط في الوضعين الرأسي والأفقي."
        }
    }

    fun postMessage(msg: String?) {
        _uiMessage.value = msg
    }

    fun clearError() {
        ServiceStateHolder.update { it.copy(errorMessage = null) }
    }

    fun areModelsReady(): Boolean {
        return _voskState.value is ModelDownloadState.Ready &&
            _translationState.value is TranslationModelState.Ready
    }

    override fun onCleared() {
        translationManager.close()
        super.onCleared()
    }
}
