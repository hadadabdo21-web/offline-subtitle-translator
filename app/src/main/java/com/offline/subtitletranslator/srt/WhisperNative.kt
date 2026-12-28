package com.offline.subtitletranslator.srt

import java.nio.charset.StandardCharsets

interface WhisperCallback {
    fun onProgress(percent: Int)
    fun onSegment(startMs: Long, endMs: Long, utf8Text: ByteArray)
}

object WhisperNative {
    init {
        System.loadLibrary("whisper_jni")
    }

    external fun initContext(modelPath: String): Long
    external fun freeContext(contextPtr: Long)
    external fun requestAbort()
    external fun resetAbort()
    external fun transcribePcmFloat(
        contextPtr: Long,
        samples: FloatArray,
        language: String,
        translateToEnglish: Boolean,
        numThreads: Int,
        listener: WhisperCallback?
    ): Int

    fun decodeUtf8Safely(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return String(bytes, StandardCharsets.UTF_8)
            .replace("\uFFFD", "")
            .replace('\n', ' ')
            .trim()
    }
}
