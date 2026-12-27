package com.offline.subtitletranslator.audio

import android.os.SystemClock
import com.offline.subtitletranslator.data.LatencyMode
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

data class SpeechSegment(
    val text: String,
    val isFinal: Boolean,
    val isWindowed: Boolean,
    val totalWordCount: Int
)

class VoskSpeechEngine(private val modelPath: String) {

    companion object {
        // Sliding window triggers during fast/continuous dialogue without final endpoint
        private const val LONG_PARTIAL_WORD_THRESHOLD = 14
        private const val LONG_PARTIAL_DURATION_MS = 4_000L
        private const val SLIDING_WINDOW_WORDS = 12
        private const val MAX_FINAL_DISPLAY_WORDS = 16
        private const val VOSK_EP_ANSWER_DEFAULT = 0
        private val WHITESPACE_REGEX = Regex("\\s+")
    }

    private var model: Model? = null
    private var recognizer: Recognizer? = null

    @Volatile
    private var latencyMode: LatencyMode = LatencyMode.BALANCED

    @Volatile
    private var lastPartialText: String = ""

    @Volatile
    private var partialStartedAtMs: Long = 0L

    private val lock = Any()

    fun initialize(initialLatencyMode: LatencyMode = LatencyMode.BALANCED) {
        synchronized(lock) {
            close()
            latencyMode = initialLatencyMode
            val loadedModel = Model(modelPath)
            val createdRecognizer = Recognizer(loadedModel, AudioCaptureEngine.SAMPLE_RATE.toFloat()).apply {
                setMaxAlternatives(0)
                setWords(false)
                setPartialWords(false)
            }
            applyEndpointerLocked(createdRecognizer, initialLatencyMode)
            model = loadedModel
            recognizer = createdRecognizer
        }
    }

    fun applyLatencyMode(mode: LatencyMode) {
        synchronized(lock) {
            latencyMode = mode
            recognizer?.let { applyEndpointerLocked(it, mode) }
            if (!mode.enablePartials) {
                lastPartialText = ""
                partialStartedAtMs = 0L
            }
        }
    }

    private fun applyEndpointerLocked(rec: Recognizer, mode: LatencyMode) {
        // vosk-android 0.3.75 supports setEndpointerMode & setEndpointerDelays (values in seconds)
        runCatching {
            when (mode) {
                LatencyMode.ULTRA_FAST -> rec.setEndpointerDelays(4.0f, 0.45f, 12.0f)
                LatencyMode.BALANCED -> rec.setEndpointerDelays(5.0f, 0.65f, 15.0f)
                LatencyMode.ACCURATE -> rec.setEndpointerMode(VOSK_EP_ANSWER_DEFAULT)
            }
        }
    }

    fun processAudio(pcmChunk: ByteArray, length: Int): SpeechSegment? {
        val (rec, mode) = synchronized(lock) { recognizer to latencyMode }
        if (rec == null) return null

        val isFinal = rec.acceptWaveForm(pcmChunk, length)
        if (isFinal) {
            val rawFinal = parseJsonField(rec.result, "text")
            lastPartialText = ""
            partialStartedAtMs = 0L
            if (rawFinal.isEmpty()) return null

            val words = splitWords(rawFinal)
            val isWindowed = words.size > MAX_FINAL_DISPLAY_WORDS
            val displayFinal = if (isWindowed) {
                words.takeLast(MAX_FINAL_DISPLAY_WORDS).joinToString(" ")
            } else {
                rawFinal
            }
            return SpeechSegment(
                text = displayFinal,
                isFinal = true,
                isWindowed = isWindowed,
                totalWordCount = words.size
            )
        }

        // Accurate mode waits for finalResult only, matching previous behavior
        if (!mode.enablePartials) return null

        val rawPartial = parseJsonField(rec.partialResult, "partial")
        if (rawPartial.isEmpty()) {
            lastPartialText = ""
            partialStartedAtMs = 0L
            return null
        }

        val now = SystemClock.elapsedRealtime()
        if (partialStartedAtMs == 0L) {
            partialStartedAtMs = now
        }

        val words = splitWords(rawPartial)
        val utteranceDurationMs = now - partialStartedAtMs
        val shouldWindow = words.size > LONG_PARTIAL_WORD_THRESHOLD ||
            utteranceDurationMs >= LONG_PARTIAL_DURATION_MS

        val displayPartial = if (shouldWindow && words.size > SLIDING_WINDOW_WORDS) {
            words.takeLast(SLIDING_WINDOW_WORDS).joinToString(" ")
        } else {
            rawPartial
        }

        if (displayPartial == lastPartialText) return null
        lastPartialText = displayPartial

        return SpeechSegment(
            text = displayPartial,
            isFinal = false,
            isWindowed = shouldWindow && words.size > SLIDING_WINDOW_WORDS,
            totalWordCount = words.size
        )
    }

    fun reset() {
        synchronized(lock) {
            lastPartialText = ""
            partialStartedAtMs = 0L
            runCatching { recognizer?.reset() }
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { recognizer?.close() }
            runCatching { model?.close() }
            recognizer = null
            model = null
            lastPartialText = ""
            partialStartedAtMs = 0L
        }
    }

    private fun splitWords(text: String): List<String> {
        return text.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
    }

    private fun parseJsonField(json: String?, key: String): String {
        if (json.isNullOrBlank()) return ""
        return try {
            JSONObject(json).optString(key, "").trim()
        } catch (_: Exception) {
            ""
        }
    }
}
