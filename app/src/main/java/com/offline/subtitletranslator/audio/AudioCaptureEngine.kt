package com.offline.subtitletranslator.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.util.Log
import com.offline.subtitletranslator.data.AudioSourceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

class AudioCaptureEngine {

    companion object {
        private const val TAG = "AudioCaptureEngine"
        const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // 100ms of 16kHz 16-bit mono PCM (1600 Short samples = 3200 bytes) for low-latency Vosk feeding
        private const val READ_CHUNK_BYTES = 3200
        // Keep internal AudioRecord ring buffer generously sized to prevent audio dropouts/stuttering
        private const val INTERNAL_BUFFER_CHUNK_MULTIPLIER = 8
        private const val SILENCE_THRESHOLD_AMPLITUDE = 15
        private const val SILENCE_WARNING_MS = 9000L
    }

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var isPaused: Boolean = false

    fun setPaused(paused: Boolean) {
        isPaused = paused
    }

    @SuppressLint("MissingPermission")
    suspend fun startCapture(
        mode: AudioSourceMode,
        mediaProjection: MediaProjection?,
        onAudioChunk: (ByteArray, Int) -> Unit,
        onDrmSilenceWarning: (Boolean) -> Unit
    ) = withContext(Dispatchers.IO) {
        val minBufSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBufSize <= 0) {
            throw IllegalStateException("تعذر تحديد حجم الذاكرة المؤقتة للصوت")
        }
        val internalBufferSize = maxOf(
            minBufSize * 2,
            READ_CHUNK_BYTES * INTERNAL_BUFFER_CHUNK_MULTIPLIER
        )

        val record = buildAudioRecord(mode, mediaProjection, internalBufferSize)
            ?: throw IllegalStateException("تعذر تهيئة مصدر الصوت المحدد")

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("فشل تشغيل مسجل الصوت (تحقق من الصلاحيات)")
        }

        audioRecord = record
        val readBuffer = ByteArray(READ_CHUNK_BYTES)
        var silentSinceMs = 0L
        var warningShown = false

        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("لم يتمكن النظام من بدء التقاط الصوت")
            }

            while (currentCoroutineContext().isActive) {
                val read = record.read(readBuffer, 0, readBuffer.size)
                if (read > 0) {
                    if (isPaused) {
                        silentSinceMs = 0L
                        continue
                    }

                    // Check for DRM-blocked silence on internal audio capture
                    if (mode == AudioSourceMode.INTERNAL_AUDIO) {
                        val peak = estimatePeakAmplitude(readBuffer, read)
                        val now = System.currentTimeMillis()
                        if (peak < SILENCE_THRESHOLD_AMPLITUDE) {
                            if (silentSinceMs == 0L) {
                                silentSinceMs = now
                            } else if (!warningShown && (now - silentSinceMs) >= SILENCE_WARNING_MS) {
                                warningShown = true
                                onDrmSilenceWarning(true)
                            }
                        } else {
                            silentSinceMs = 0L
                            if (warningShown) {
                                warningShown = false
                                onDrmSilenceWarning(false)
                            }
                        }
                    }

                    onAudioChunk(readBuffer, read)
                } else if (read < 0) {
                    Log.w(TAG, "AudioRecord.read returned error code: $read")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            stopAndRelease(record)
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecord(
        mode: AudioSourceMode,
        mediaProjection: MediaProjection?,
        bufferSize: Int
    ): AudioRecord? {
        return when (mode) {
            AudioSourceMode.INTERNAL_AUDIO -> {
                val projection = mediaProjection
                    ?: throw IllegalStateException("لا توجد صلاحية MediaProjection لالتقاط الصوت الداخلي")

                val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()

                val audioFormat = AudioFormat.Builder()
                    .setEncoding(AUDIO_FORMAT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL_CONFIG)
                    .build()

                AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build()
            }

            AudioSourceMode.MICROPHONE -> {
                val voiceRec = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE,
                        CHANNEL_CONFIG,
                        AUDIO_FORMAT,
                        bufferSize
                    )
                }.getOrNull()

                if (voiceRec != null && voiceRec.state == AudioRecord.STATE_INITIALIZED) {
                    voiceRec
                } else {
                    voiceRec?.release()
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        CHANNEL_CONFIG,
                        AUDIO_FORMAT,
                        bufferSize
                    )
                }
            }
        }
    }

    private fun estimatePeakAmplitude(pcm16: ByteArray, length: Int): Int {
        var maxAmp = 0
        var i = 0
        while (i + 1 < length) {
            val lo = pcm16[i].toInt() and 0xFF
            val hi = pcm16[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val absSample = abs(sample)
            if (absSample > maxAmp) maxAmp = absSample
            i += 16 // subsample for very low CPU overhead
        }
        return maxAmp
    }

    fun stop() {
        val rec = audioRecord ?: return
        stopAndRelease(rec)
    }

    private fun stopAndRelease(rec: AudioRecord) {
        synchronized(this) {
            if (audioRecord === rec) {
                audioRecord = null
            }
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
    }
}
