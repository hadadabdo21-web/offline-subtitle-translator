package com.offline.subtitletranslator.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.offline.subtitletranslator.ml.TranslationManager
import com.offline.subtitletranslator.srt.AudioChunkExtractor
import com.offline.subtitletranslator.srt.InstalledWhisperModel
import com.offline.subtitletranslator.srt.MovieLanguage
import com.offline.subtitletranslator.srt.OfflineSrtPreferences
import com.offline.subtitletranslator.srt.OfflineSrtSettings
import com.offline.subtitletranslator.srt.ResumeCheckpointInfo
import com.offline.subtitletranslator.srt.SelectedMediaInfo
import com.offline.subtitletranslator.srt.SrtCheckpointStore
import com.offline.subtitletranslator.srt.SrtExtractionService
import com.offline.subtitletranslator.srt.SrtJobPhase
import com.offline.subtitletranslator.srt.SrtJobState
import com.offline.subtitletranslator.srt.SrtStateHolder
import com.offline.subtitletranslator.srt.WhisperDownloadState
import com.offline.subtitletranslator.srt.WhisperModelManager
import com.offline.subtitletranslator.srt.WhisperModelPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SrtViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = OfflineSrtPreferences(application)
    private val modelManager = WhisperModelManager(application)
    private val checkpointStore = SrtCheckpointStore(application)
    private val translationManager = TranslationManager()

    val settings: StateFlow<OfflineSrtSettings> = prefs.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = OfflineSrtSettings()
        )

    val jobState: StateFlow<SrtJobState> = SrtStateHolder.state

    private val _installedModels = MutableStateFlow<List<InstalledWhisperModel>>(emptyList())
    val installedModels: StateFlow<List<InstalledWhisperModel>> = _installedModels.asStateFlow()

    private val _modelOpState = MutableStateFlow<WhisperDownloadState>(WhisperDownloadState.Idle)
    val modelOpState: StateFlow<WhisperDownloadState> = _modelOpState.asStateFlow()

    private val _mlKitReady = MutableStateFlow(false)
    val mlKitReady: StateFlow<Boolean> = _mlKitReady.asStateFlow()

    private val _selectedMedia = MutableStateFlow<SelectedMediaInfo?>(null)
    val selectedMedia: StateFlow<SelectedMediaInfo?> = _selectedMedia.asStateFlow()

    private val _isInspectingMedia = MutableStateFlow(false)
    val isInspectingMedia: StateFlow<Boolean> = _isInspectingMedia.asStateFlow()

    private val _resumeInfo = MutableStateFlow<ResumeCheckpointInfo?>(null)
    val resumeInfo: StateFlow<ResumeCheckpointInfo?> = _resumeInfo.asStateFlow()

    private val _uiNotice = MutableStateFlow<String?>(null)
    val uiNotice: StateFlow<String?> = _uiNotice.asStateFlow()

    private var modelOpJob: Job? = null

    init {
        refreshLocalStatus()
    }

    fun refreshLocalStatus() {
        val list = modelManager.listInstalledModels()
        _installedModels.value = list
        val currentActive = settings.value.activeModelFileName
        if (list.isNotEmpty() && list.none { it.fileName == currentActive }) {
            viewModelScope.launch { prefs.setActiveModelFileName(list.first().fileName) }
        }
        viewModelScope.launch {
            _mlKitReady.value = translationManager.isModelDownloaded()
        }
        refreshResumeCheckpoint()
    }

    fun selectActiveModel(fileName: String) {
        viewModelScope.launch { prefs.setActiveModelFileName(fileName) }
    }

    fun downloadPresetModel(preset: WhisperModelPreset) {
        if (modelOpJob?.isActive == true) return
        modelOpJob = viewModelScope.launch {
            val result = modelManager.downloadPreset(preset) { state ->
                _modelOpState.value = state
            }
            result.onSuccess { installed ->
                refreshLocalStatus()
                prefs.setActiveModelFileName(installed.fileName)
                _uiNotice.value = "تم تحميل الموديل ${installed.fileName} بنجاح ويعمل أوفلاين الآن ✓"
            }
        }
    }

    fun importModelFromUri(uri: Uri) {
        if (modelOpJob?.isActive == true) return
        modelOpJob = viewModelScope.launch {
            val result = modelManager.importModelFromUri(uri) { state ->
                _modelOpState.value = state
            }
            result.onSuccess { installed ->
                refreshLocalStatus()
                prefs.setActiveModelFileName(installed.fileName)
                _uiNotice.value = "تم استيراد الموديل ${installed.fileName} بنجاح ✓"
            }
        }
    }

    fun cancelModelOperation() {
        modelOpJob?.cancel()
        modelOpJob = null
        _modelOpState.value = WhisperDownloadState.Idle
    }

    fun deleteModel(fileName: String) {
        if (modelManager.deleteModel(fileName)) {
            refreshLocalStatus()
            val remaining = _installedModels.value
            viewModelScope.launch {
                prefs.setActiveModelFileName(remaining.firstOrNull()?.fileName ?: "")
            }
            _uiNotice.value = "تم حذف الموديل $fileName وتوفير المساحة."
        }
    }

    fun onMediaPicked(uri: Uri) {
        val ctx = getApplication<Application>()
        _isInspectingMedia.value = true
        _uiNotice.value = null
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val info = AudioChunkExtractor.inspectMedia(ctx, uri)
                    if (!AudioChunkExtractor.isSupportedMediaFile(info.displayName, info.mimeType)) {
                        throw IllegalArgumentException(
                            "صيغة الملف (${info.displayName}) غير مدعومة. الصيغ المدعومة: mp4, mkv, mov, webm, m4v, mp3, m4a, wav."
                        )
                    }
                    info
                }
            }.onSuccess { info ->
                _selectedMedia.value = info
                _resumeInfo.value = checkpointStore.getResumeInfo(info.fingerprint)
            }.onFailure { err ->
                _selectedMedia.value = null
                _resumeInfo.value = null
                _uiNotice.value = err.localizedMessage ?: "تعذر قراءة بيانات الملف المحدد."
            }
            _isInspectingMedia.value = false
        }
    }

    fun selectAudioTrack(trackIndex: Int) {
        _selectedMedia.value = _selectedMedia.value?.copy(selectedTrackIndex = trackIndex)
    }

    fun setLastLanguage(language: MovieLanguage) {
        viewModelScope.launch { prefs.setLastLanguage(language) }
    }

    fun setChunkSeconds(seconds: Int) {
        viewModelScope.launch { prefs.setChunkSeconds(seconds) }
    }

    fun refreshResumeCheckpoint() {
        val media = _selectedMedia.value ?: return
        _resumeInfo.value = checkpointStore.getResumeInfo(media.fingerprint)
    }

    fun startExtraction(resume: Boolean) {
        val ctx = getApplication<Application>()
        val media = _selectedMedia.value
        if (media == null) {
            _uiNotice.value = "اختر ملف فيديو أو صوت أولاً."
            return
        }
        val activeModel = modelManager.getModelFile(settings.value.activeModelFileName)
            ?: _installedModels.value.firstOrNull()?.let { File(it.absolutePath) }
        if (activeModel == null) {
            _uiNotice.value = "استورد أو حمّل ملف موديل Whisper (.bin) لمرة واحدة أولاً."
            return
        }
        if (!_mlKitReady.value) {
            _uiNotice.value = "حمّل حزمة ML Kit (EN → AR) لمرة واحدة من تبويب «ترجمة لايف» أولاً."
            return
        }

        val currentSettings = settings.value
        val intent = Intent(ctx, SrtExtractionService::class.java).apply {
            action = SrtExtractionService.ACTION_START
            putExtra(SrtExtractionService.EXTRA_MEDIA_URI, media.uri)
            putExtra(SrtExtractionService.EXTRA_DISPLAY_NAME, media.displayName)
            putExtra(SrtExtractionService.EXTRA_SIZE_BYTES, media.sizeBytes)
            putExtra(SrtExtractionService.EXTRA_DURATION_MS, media.durationMs)
            putExtra(SrtExtractionService.EXTRA_TRACK_INDEX, media.selectedTrackIndex)
            putExtra(SrtExtractionService.EXTRA_FINGERPRINT, media.fingerprint)
            putExtra(SrtExtractionService.EXTRA_LANGUAGE_CODE, currentSettings.lastLanguage.code)
            putExtra(SrtExtractionService.EXTRA_TRANSLATE_TO_EN, currentSettings.lastLanguage.translateToEnglish)
            putExtra(SrtExtractionService.EXTRA_MODEL_FILE, activeModel.name)
            putExtra(SrtExtractionService.EXTRA_CHUNK_SECONDS, currentSettings.chunkSeconds)
            putExtra(SrtExtractionService.EXTRA_RESUME, resume)
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun cancelExtraction(context: Context) {
        val intent = Intent(context, SrtExtractionService::class.java).apply {
            action = SrtExtractionService.ACTION_CANCEL
        }
        context.startService(intent)
    }

    fun exportSrtToUri(targetUri: Uri) {
        val ctx = getApplication<Application>()
        val srcPath = jobState.value.outputSrtPath ?: checkpointStore.getLatestOutputFile()?.absolutePath
        if (srcPath == null) {
            _uiNotice.value = "لا يوجد ملف SRT جاهز للحفظ بعد."
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val src = File(srcPath)
                    ctx.contentResolver.openOutputStream(targetUri)?.use { out ->
                        src.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("تعذر الكتابة إلى المكان المحدد.")
                }
            }.onSuccess {
                _uiNotice.value = "تم حفظ ملف الترجمة العربي (.srt) بنجاح ✓"
            }.onFailure { err ->
                _uiNotice.value = "فشل حفظ الملف: ${err.localizedMessage ?: "خطأ"}"
            }
        }
    }

    fun getOutputSrtFile(): File? {
        return jobState.value.outputSrtPath?.let { File(it) }?.takeIf { it.exists() }
            ?: checkpointStore.getLatestOutputFile()
    }

    fun suggestedFileName(): String {
        val base = jobState.value.movieBaseName
            .ifBlank { _selectedMedia.value?.baseNameWithoutExt.orEmpty() }
            .ifBlank { "movie" }
        return "$base.ar.srt"
    }

    fun dismissNotice() {
        _uiNotice.value = null
    }

    fun dismissModelError() {
        if (_modelOpState.value is WhisperDownloadState.Error) {
            _modelOpState.value = WhisperDownloadState.Idle
        }
    }

    fun dismissError() {
        SrtStateHolder.update {
            if (it.phase == SrtJobPhase.ERROR) it.copy(phase = SrtJobPhase.IDLE, errorMessage = null)
            else it.copy(errorMessage = null)
        }
    }

    override fun onCleared() {
        translationManager.close()
        super.onCleared()
    }
}
