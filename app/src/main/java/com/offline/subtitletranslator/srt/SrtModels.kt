package com.offline.subtitletranslator.srt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class MovieLanguage(val code: String, val labelAr: String, val translateToEnglish: Boolean) {
    AUTO("auto", "كشف تلقائي", true),
    ENGLISH("en", "الإنجليزية", false),
    TURKISH("tr", "التركية", true),
    KOREAN("ko", "الكورية", true),
    SPANISH("es", "الإسبانية", true),
    FRENCH("fr", "الفرنسية", true)
}

data class AudioTrackInfo(
    val trackIndex: Int,
    val mime: String,
    val language: String?,
    val channelCount: Int,
    val sampleRate: Int,
    val label: String
)

data class SelectedMediaInfo(
    val uri: String,
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val mimeType: String,
    val audioTracks: List<AudioTrackInfo>,
    val selectedTrackIndex: Int,
    val fingerprint: String
) {
    val baseNameWithoutExt: String
        get() = displayName.substringBeforeLast('.').ifBlank { "movie" }
}

data class SrtCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class OfflineSrtSettings(
    val activeModelFileName: String = "",
    val chunkSeconds: Int = 90,
    val overlapSeconds: Int = 2,
    val lastLanguage: MovieLanguage = MovieLanguage.AUTO
)

data class ResumeCheckpointInfo(
    val fingerprint: String,
    val completedChunks: Int,
    val totalChunks: Int,
    val selectedTrackIndex: Int,
    val languageCode: String
)

enum class SrtJobPhase {
    IDLE,
    EXTRACTING_AUDIO,
    TRANSCRIBING_WHISPER,
    TRANSLATING_ARABIC,
    STITCHING,
    COMPLETED,
    CANCELLED,
    ERROR
}

data class SrtJobState(
    val phase: SrtJobPhase = SrtJobPhase.IDLE,
    val statusText: String = "جاهز لاستخراج ملف SRT عربي أوفلاين بالكامل",
    val currentChunk: Int = 0,
    val totalChunks: Int = 0,
    val completedChunks: Int = 0,
    val overallProgress: Float = 0f,
    val movieBaseName: String = "",
    val outputSrtPath: String? = null,
    val totalCues: Int = 0,
    val previewCues: List<SrtCue> = emptyList(),
    val errorMessage: String? = null,
    val activeFingerprint: String? = null
) {
    val isRunning: Boolean
        get() = phase == SrtJobPhase.EXTRACTING_AUDIO ||
            phase == SrtJobPhase.TRANSCRIBING_WHISPER ||
            phase == SrtJobPhase.TRANSLATING_ARABIC ||
            phase == SrtJobPhase.STITCHING
}

object SrtStateHolder {
    private val _state = MutableStateFlow(SrtJobState())
    val state: StateFlow<SrtJobState> = _state.asStateFlow()

    fun update(block: (SrtJobState) -> SrtJobState) {
        _state.update(block)
    }

    fun reset() {
        _state.value = SrtJobState()
    }
}
