package com.offline.subtitletranslator.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.offline.subtitletranslator.srt.AudioChunkExtractor
import com.offline.subtitletranslator.srt.MovieLanguage
import com.offline.subtitletranslator.srt.ResumeCheckpointInfo
import com.offline.subtitletranslator.srt.SelectedMediaInfo
import com.offline.subtitletranslator.srt.SrtApiClient
import com.offline.subtitletranslator.srt.SrtApiConfig
import com.offline.subtitletranslator.srt.SrtCheckpointStore
import com.offline.subtitletranslator.srt.SrtConfigRepository
import com.offline.subtitletranslator.srt.SrtExtractionService
import com.offline.subtitletranslator.srt.SrtJobPhase
import com.offline.subtitletranslator.srt.SrtJobState
import com.offline.subtitletranslator.srt.SrtProviderType
import com.offline.subtitletranslator.srt.SrtStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SrtViewModel(application: Application) : AndroidViewModel(application) {

    private val configRepository = SrtConfigRepository(application)
    private val checkpointStore = SrtCheckpointStore(application)

    val config: StateFlow<SrtApiConfig> = configRepository.configFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SrtApiConfig()
        )

    val jobState: StateFlow<SrtJobState> = SrtStateHolder.state

    private val _selectedMedia = MutableStateFlow<SelectedMediaInfo?>(null)
    val selectedMedia: StateFlow<SelectedMediaInfo?> = _selectedMedia.asStateFlow()

    private val _isInspectingMedia = MutableStateFlow(false)
    val isInspectingMedia: StateFlow<Boolean> = _isInspectingMedia.asStateFlow()

    private val _resumeInfo = MutableStateFlow<ResumeCheckpointInfo?>(null)
    val resumeInfo: StateFlow<ResumeCheckpointInfo?> = _resumeInfo.asStateFlow()

    private val _availableModels = MutableStateFlow<List<String>>(emptyList())
    val availableModels: StateFlow<List<String>> = _availableModels.asStateFlow()

    private val _isFetchingModels = MutableStateFlow(false)
    val isFetchingModels: StateFlow<Boolean> = _isFetchingModels.asStateFlow()

    private val _connectionStatus = MutableStateFlow<String?>(null)
    val connectionStatus: StateFlow<String?> = _connectionStatus.asStateFlow()

    private val _uiNotice = MutableStateFlow<String?>(null)
    val uiNotice: StateFlow<String?> = _uiNotice.asStateFlow()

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

    fun refreshResumeCheckpoint() {
        val media = _selectedMedia.value ?: return
        _resumeInfo.value = checkpointStore.getResumeInfo(media.fingerprint)
    }

    fun setProviderType(type: SrtProviderType) {
        viewModelScope.launch {
            configRepository.saveProviderType(type)
            _availableModels.value = emptyList()
            _connectionStatus.value = null
        }
    }

    fun saveOpenAiSettings(
        baseUrl: String,
        apiKey: String,
        transcriptionModel: String,
        translationModel: String
    ) {
        viewModelScope.launch {
            configRepository.saveOpenAiSettings(baseUrl, apiKey, transcriptionModel, translationModel)
            _uiNotice.value = "تم حفظ إعدادات المزوّد وتشفير المفتاح محلياً."
        }
    }

    fun saveGeminiSettings(apiKey: String, model: String) {
        viewModelScope.launch {
            configRepository.saveGeminiSettings(apiKey, model)
            _uiNotice.value = "تم حفظ إعدادات Gemini وتشفير المفتاح محلياً."
        }
    }

    fun setChunkMinutes(minutes: Int) {
        viewModelScope.launch { configRepository.saveChunkMinutes(minutes) }
    }

    fun setLastLanguage(language: MovieLanguage) {
        viewModelScope.launch { configRepository.saveLastLanguage(language) }
    }

    fun testConnectionAndFetchModels(
        providerType: SrtProviderType,
        baseUrl: String,
        apiKey: String
    ) {
        if (_isFetchingModels.value) return
        if (apiKey.isBlank()) {
            _connectionStatus.value = "أدخل مفتاح API أولاً لاختبار الاتصال."
            return
        }
        if (providerType == SrtProviderType.OPENAI_COMPATIBLE && baseUrl.isBlank()) {
            _connectionStatus.value = "أدخل رابط Base URL أولاً."
            return
        }

        _isFetchingModels.value = true
        _connectionStatus.value = "جارٍ اختبار الاتصال وجلب الموديلات المتاحة..."
        viewModelScope.launch {
            runCatching {
                when (providerType) {
                    SrtProviderType.OPENAI_COMPATIBLE -> SrtApiClient.fetchOpenAiModels(baseUrl, apiKey)
                    SrtProviderType.GEMINI -> SrtApiClient.fetchGeminiModels(apiKey)
                }
            }.onSuccess { models ->
                _availableModels.value = models
                _connectionStatus.value = if (models.isEmpty()) {
                    "تم الاتصال بنجاح، لكن لم يُرجع الخادم قائمة موديلات."
                } else {
                    "الاتصال ناجح ✓ — تم جلب ${models.size} موديلاً متاحاً."
                }
            }.onFailure { err ->
                _availableModels.value = emptyList()
                _connectionStatus.value = err.localizedMessage ?: "فشل اختبار الاتصال بالخادم."
            }
            _isFetchingModels.value = false
        }
    }

    fun startExtraction(resume: Boolean) {
        val ctx = getApplication<Application>()
        val media = _selectedMedia.value
        if (media == null) {
            _uiNotice.value = "اختر ملف فيديو أو صوت أولاً."
            return
        }
        val currentConfig = config.value
        if (!currentConfig.isReadyForExtraction) {
            _uiNotice.value = "أكمل إعدادات مزوّد الـ API (المفتاح والموديلات) واضغط حفظ أولاً."
            return
        }

        val intent = Intent(ctx, SrtExtractionService::class.java).apply {
            action = SrtExtractionService.ACTION_START
            putExtra(SrtExtractionService.EXTRA_MEDIA_URI, media.uri)
            putExtra(SrtExtractionService.EXTRA_DISPLAY_NAME, media.displayName)
            putExtra(SrtExtractionService.EXTRA_SIZE_BYTES, media.sizeBytes)
            putExtra(SrtExtractionService.EXTRA_DURATION_MS, media.durationMs)
            putExtra(SrtExtractionService.EXTRA_TRACK_INDEX, media.selectedTrackIndex)
            putExtra(SrtExtractionService.EXTRA_FINGERPRINT, media.fingerprint)
            putExtra(SrtExtractionService.EXTRA_LANGUAGE_CODE, currentConfig.lastLanguage.code ?: "")
            putExtra(SrtExtractionService.EXTRA_LANGUAGE_LABEL, currentConfig.lastLanguage.labelAr)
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

    fun dismissError() {
        SrtStateHolder.update {
            if (it.phase == SrtJobPhase.ERROR) it.copy(phase = SrtJobPhase.IDLE, errorMessage = null)
            else it.copy(errorMessage = null)
        }
    }
}
