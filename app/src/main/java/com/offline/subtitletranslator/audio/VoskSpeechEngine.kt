package com.offline.subtitletranslator.audio

import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

data class SpeechSegment(
    val text: String,
    val isFinal: Boolean
)

class VoskSpeechEngine(private val modelPath: String) {

    private var model: Model? = null
    private var recognizer: Recognizer? = null

    @Volatile
    private var lastPartialText: String = ""

    @Volatile
    private var lastPartialTimeMs: Long = 0L

    private val lock = Any()

    fun initialize() {
        synchronized(lock) {
            close()
            val loadedModel = Model(modelPath)
            val createdRecognizer = Recognizer(loadedModel, AudioCaptureEngine.SAMPLE_RATE.toFloat()).apply {
                setMaxAlternatives(0)
                setWords(false)
            }
            model = loadedModel
            recognizer = createdRecognizer
        }
    }

    fun processAudio(pcmChunk: ByteArray, length: Int): SpeechSegment? {
        val rec = synchronized(lock) { recognizer } ?: return null
        val isFinal = rec.acceptWaveForm(pcmChunk, length)
        return if (isFinal) {
            val text = parseJsonField(rec.result, "text")
            lastPartialText = ""
            if (text.isNotEmpty()) SpeechSegment(text, isFinal = true) else null
        } else {
            val now = System.currentTimeMillis()
            if (now - lastPartialTimeMs < 240L) return null
            val partial = parseJsonField(rec.partialResult, "partial")
            if (partial.isEmpty() || partial == lastPartialText) return null
            lastPartialText = partial
            lastPartialTimeMs = now
            SpeechSegment(partial, isFinal = false)
        }
    }

    fun reset() {
        synchronized(lock) {
            lastPartialText = ""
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
        }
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
