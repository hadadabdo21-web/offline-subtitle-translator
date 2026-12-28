package com.offline.subtitletranslator.srt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.offline.subtitletranslator.MainActivity
import com.offline.subtitletranslator.R
import com.offline.subtitletranslator.ml.TranslationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.coroutineContext

class SrtExtractionService : Service() {

    companion object {
        private const val CHANNEL_ID = "srt_extraction_channel"
        private const val NOTIFICATION_ID = 4208

        const val ACTION_START = "com.offline.subtitletranslator.srt.START"
        const val ACTION_CANCEL = "com.offline.subtitletranslator.srt.CANCEL"

        const val EXTRA_MEDIA_URI = "extra_media_uri"
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_SIZE_BYTES = "extra_size_bytes"
        const val EXTRA_DURATION_MS = "extra_duration_ms"
        const val EXTRA_TRACK_INDEX = "extra_track_index"
        const val EXTRA_FINGERPRINT = "extra_fingerprint"
        const val EXTRA_LANGUAGE_CODE = "extra_language_code"
        const val EXTRA_TRANSLATE_TO_EN = "extra_translate_to_en"
        const val EXTRA_MODEL_FILE = "extra_model_file"
        const val EXTRA_CHUNK_SECONDS = "extra_chunk_seconds"
        const val EXTRA_RESUME = "extra_resume"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var modelManager: WhisperModelManager
    private lateinit var checkpointStore: SrtCheckpointStore
    private val translationManager = TranslationManager()
    private var activeChunkDir: File? = null
    private var isForegroundStarted = false

    override fun onCreate() {
        super.onCreate()
        modelManager = WhisperModelManager(this)
        checkpointStore = SrtCheckpointStore(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                WhisperNative.requestAbort()
                cancelAndStop("تم إلغاء استخراج الترجمة. يمكنك الاستكمال لاحقاً من آخر جزء مكتمل.")
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val uriStr = intent.getStringExtra(EXTRA_MEDIA_URI)
                if (uriStr.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startAsDataSyncForeground("جارٍ تحضير استخراج الترجمة أوفلاين...")
                val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "movie.mp4"
                val sizeBytes = intent.getLongExtra(EXTRA_SIZE_BYTES, 0L)
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
                val trackIndex = intent.getIntExtra(EXTRA_TRACK_INDEX, 0)
                val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT)
                    ?: SrtCheckpointStore.computeFingerprint(displayName, sizeBytes, durationMs)
                val langCode = intent.getStringExtra(EXTRA_LANGUAGE_CODE) ?: "auto"
                val translateToEn = intent.getBooleanExtra(EXTRA_TRANSLATE_TO_EN, true)
                val modelFileName = intent.getStringExtra(EXTRA_MODEL_FILE).orEmpty()
                val chunkSeconds = intent.getIntExtra(EXTRA_CHUNK_SECONDS, 90).coerceIn(60, 120)
                val resume = intent.getBooleanExtra(EXTRA_RESUME, false)

                WhisperNative.resetAbort()
                job?.cancel()
                job = serviceScope.launch {
                    runOfflinePipeline(
                        uri = Uri.parse(uriStr),
                        displayName = displayName,
                        sizeBytes = sizeBytes,
                        durationMs = durationMs,
                        trackIndex = trackIndex,
                        fingerprint = fingerprint,
                        languageCode = langCode,
                        translateToEnglish = translateToEn,
                        modelFileName = modelFileName,
                        chunkSeconds = chunkSeconds,
                        resume = resume
                    )
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runOfflinePipeline(
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        durationMs: Long,
        trackIndex: Int,
        fingerprint: String,
        languageCode: String,
        translateToEnglish: Boolean,
        modelFileName: String,
        chunkSeconds: Int,
        resume: Boolean
    ) {
        val movieBaseName = displayName.substringBeforeLast('.').ifBlank { "movie" }
        val chunkDir = File(cacheDir, "srt_chunks/$fingerprint")
        activeChunkDir = chunkDir
        var whisperCtxPtr = 0L
        acquireWakeLock()

        try {
            // 100% Offline preflight checks (zero internet calls)
            val modelFile = modelManager.getModelFile(modelFileName)
                ?: throw IllegalStateException("ملف موديل Whisper (.bin) غير موجود محلياً. استورده أو حمّله مرة واحدة أولاً.")

            val mlKitReady = translationManager.isModelDownloaded()
            if (!mlKitReady) {
                throw IllegalStateException("حزمة الترجمة المحلية ML Kit (EN → AR) غير محمّلة بعد. افتح تبويب «ترجمة لايف» واضغط تحميل لمرة واحدة.")
            }

            if (!resume) {
                checkpointStore.clearCheckpoint(fingerprint)
            }

            SrtStateHolder.update {
                SrtJobState(
                    phase = SrtJobPhase.EXTRACTING_AUDIO,
                    statusText = "جارٍ استخراج الصوت وتجهيز أجزاء PCM 16kHz...",
                    movieBaseName = movieBaseName,
                    overallProgress = 0.02f,
                    activeFingerprint = fingerprint
                )
            }
            updateNotification("استخراج الصوت (16kHz Mono)...", 2, 100)

            val chunks = AudioChunkExtractor.extractAndSplitToPcmChunks(
                context = this@SrtExtractionService,
                uri = uri,
                selectedTrackIndex = trackIndex,
                chunkSeconds = chunkSeconds,
                overlapSeconds = 2,
                totalDurationMs = durationMs,
                outputDir = chunkDir,
                onProgress = { ratio, msg ->
                    val scaled = (ratio * 0.15f).coerceIn(0f, 0.15f)
                    SrtStateHolder.update {
                        it.copy(
                            phase = SrtJobPhase.EXTRACTING_AUDIO,
                            statusText = msg,
                            overallProgress = scaled
                        )
                    }
                    updateNotification(msg, (scaled * 100).toInt(), 100)
                }
            )

            if (chunks.isEmpty()) {
                throw IllegalStateException("لم يُنتج أي جزء صوتي قابل للمعالجة.")
            }

            checkpointStore.saveMeta(
                fingerprint = fingerprint,
                displayName = displayName,
                sizeBytes = sizeBytes,
                durationMs = durationMs,
                selectedTrackIndex = trackIndex,
                languageCode = languageCode,
                chunkSeconds = chunkSeconds,
                overlapSeconds = 2,
                totalChunks = chunks.size
            )

            // Initialize whisper.cpp native context once for the whole movie
            SrtStateHolder.update {
                it.copy(
                    phase = SrtJobPhase.TRANSCRIBING_WHISPER,
                    statusText = "جارٍ تحميل موديل Whisper (${modelFile.name}) محلياً...",
                    totalChunks = chunks.size
                )
            }
            updateNotification("تحميل موديل Whisper...", 16, 100)

            whisperCtxPtr = WhisperNative.initContext(modelFile.absolutePath)
            if (whisperCtxPtr == 0L) {
                throw IllegalStateException("فشل تهيئة محرك whisper.cpp بملف الموديل المحدد. تأكد أن الملف بصيغة GGML صالحة.")
            }

            // Tune thread count for Samsung Galaxy A53 5G (Exynos 1280) to stay fast & cool
            val numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

            val stitchedInput = ArrayList<Pair<Long, List<SrtCue>>>(chunks.size)
            var completedCount = 0

            for (chunk in chunks) {
                coroutineContext.ensureActive()

                val cached = if (resume) {
                    checkpointStore.loadChunkResult(fingerprint, chunk.index)
                } else {
                    null
                }

                if (cached != null) {
                    stitchedInput.add(cached.startMs to cached.cues)
                    runCatching { chunk.file.delete() }
                    completedCount++
                    val progress = 0.15f + (completedCount.toFloat() / chunks.size.toFloat()) * 0.80f
                    SrtStateHolder.update {
                        it.copy(
                            phase = SrtJobPhase.TRANSCRIBING_WHISPER,
                            statusText = "تم تخطي الجزء ${chunk.index + 1} من ${chunks.size} (محفوظ مسبقاً)",
                            currentChunk = chunk.index + 1,
                            totalChunks = chunks.size,
                            completedChunks = completedCount,
                            overallProgress = progress
                        )
                    }
                    continue
                }

                val chunkBaseProgress = 0.15f + (completedCount.toFloat() / chunks.size.toFloat()) * 0.80f
                val chunkSpan = 0.80f / chunks.size.toFloat()
                val chunkLabel = "الجزء ${chunk.index + 1} من ${chunks.size}"

                SrtStateHolder.update {
                    it.copy(
                        phase = SrtJobPhase.TRANSCRIBING_WHISPER,
                        statusText = "تفريغ Whisper محلياً — $chunkLabel",
                        currentChunk = chunk.index + 1,
                        totalChunks = chunks.size,
                        completedChunks = completedCount,
                        overallProgress = chunkBaseProgress
                    )
                }
                updateNotification("تفريغ Whisper ($chunkLabel)", (chunkBaseProgress * 100).toInt(), 100)

                val floatSamples = AudioChunkExtractor.readPcmChunkAsFloatArray(chunk.file)
                val englishSegments = ArrayList<SrtCue>()

                val rc = WhisperNative.transcribePcmFloat(
                    contextPtr = whisperCtxPtr,
                    samples = floatSamples,
                    language = languageCode,
                    translateToEnglish = translateToEnglish,
                    numThreads = numThreads,
                    listener = object : WhisperCallback {
                        override fun onProgress(percent: Int) {
                            val subProgress = chunkBaseProgress + (percent / 100f) * (chunkSpan * 0.82f)
                            val msg = "تفريغ Whisper — $chunkLabel ($percent%)"
                            SrtStateHolder.update {
                                it.copy(
                                    phase = SrtJobPhase.TRANSCRIBING_WHISPER,
                                    statusText = msg,
                                    overallProgress = subProgress
                                )
                            }
                            if (percent % 10 == 0 || percent == 100) {
                                updateNotification(msg, (subProgress * 100).toInt(), 100)
                            }
                        }

                        override fun onSegment(startMs: Long, endMs: Long, utf8Text: ByteArray) {
                            val text = WhisperNative.decodeUtf8Safely(utf8Text)
                            if (text.isNotEmpty() && endMs > startMs) {
                                englishSegments.add(
                                    SrtCue(
                                        index = englishSegments.size + 1,
                                        startMs = startMs,
                                        endMs = endMs,
                                        text = text
                                    )
                                )
                            }
                        }
                    }
                )

                // Immediately delete PCM chunk after Whisper finishes to conserve storage
                runCatching { chunk.file.delete() }

                if (rc == -99) {
                    throw CancellationException("Cancelled by user")
                }
                if (rc != 0) {
                    throw IllegalStateException("فشل تحليل الجزء ${chunk.index + 1} عبر whisper.cpp (رمز $rc).")
                }

                coroutineContext.ensureActive()

                // Local offline EN -> AR translation using existing Google ML Kit pack
                val transProgress = chunkBaseProgress + chunkSpan * 0.85f
                SrtStateHolder.update {
                    it.copy(
                        phase = SrtJobPhase.TRANSLATING_ARABIC,
                        statusText = "ترجمة عربي أوفلاين (ML Kit) — $chunkLabel",
                        overallProgress = transProgress
                    )
                }
                updateNotification("ترجمة عربي ($chunkLabel)", (transProgress * 100).toInt(), 100)

                val arabicCues = ArrayList<SrtCue>(englishSegments.size)
                for (seg in englishSegments) {
                    coroutineContext.ensureActive()
                    val translated = translationManager.translate(seg.text)
                    val formatted = SrtParserAndStitcher.formatCueLines(translated)
                    if (formatted.isNotEmpty()) {
                        arabicCues.add(
                            seg.copy(index = arabicCues.size + 1, text = formatted)
                        )
                    }
                }

                checkpointStore.saveChunkResult(
                    fingerprint = fingerprint,
                    chunkIndex = chunk.index,
                    startMs = chunk.startMs,
                    cues = arabicCues
                )

                stitchedInput.add(chunk.startMs to arabicCues)
                completedCount++

                val progressAfter = 0.15f + (completedCount.toFloat() / chunks.size.toFloat()) * 0.80f
                SrtStateHolder.update {
                    it.copy(
                        completedChunks = completedCount,
                        overallProgress = progressAfter
                    )
                }
            }

            SrtStateHolder.update {
                it.copy(
                    phase = SrtJobPhase.STITCHING,
                    statusText = "جارٍ دمج الأجزاء وإزالة التكرار وإنتاج ملف SRT عربي...",
                    overallProgress = 0.96f
                )
            }
            updateNotification("تجميع ملف SRT النهائي...", 96, 100)

            val finalCues = SrtParserAndStitcher.stitchChunks(stitchedInput)
            if (finalCues.isEmpty()) {
                throw IllegalStateException("اكتملت المعالجة لكن لم يُعثر على حوارات مترجمة في الصوت.")
            }

            val srtContent = SrtParserAndStitcher.toSrtString(finalCues)
            val outputFile = checkpointStore.writeFinalSrt(srtContent)
            checkpointStore.clearCheckpoint(fingerprint)

            SrtStateHolder.update {
                SrtJobState(
                    phase = SrtJobPhase.COMPLETED,
                    statusText = "اكتمل استخراج ملف SRT العربي أوفلاين بنجاح (${finalCues.size} مقطعاً).",
                    currentChunk = chunks.size,
                    totalChunks = chunks.size,
                    completedChunks = chunks.size,
                    overallProgress = 1f,
                    movieBaseName = movieBaseName,
                    outputSrtPath = outputFile.absolutePath,
                    totalCues = finalCues.size,
                    previewCues = finalCues.take(25),
                    activeFingerprint = fingerprint
                )
            }
        } catch (_: CancellationException) {
            SrtStateHolder.update {
                it.copy(
                    phase = SrtJobPhase.CANCELLED,
                    statusText = "تم إلغاء العملية. يمكنك الاستكمال من آخر جزء مكتمل."
                )
            }
        } catch (e: UnsupportedAudioCodecException) {
            SrtStateHolder.update {
                it.copy(
                    phase = SrtJobPhase.ERROR,
                    statusText = "ترميز صوت غير مدعوم",
                    errorMessage = e.message
                )
            }
        } catch (e: Exception) {
            SrtStateHolder.update {
                it.copy(
                    phase = SrtJobPhase.ERROR,
                    statusText = "توقفت العملية",
                    errorMessage = e.localizedMessage ?: "حدث خطأ غير متوقع أثناء المعالجة المحلية."
                )
            }
        } finally {
            if (whisperCtxPtr != 0L) {
                runCatching { WhisperNative.freeContext(whisperCtxPtr) }
            }
            cleanupTempChunks(chunkDir)
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun cancelAndStop(message: String) {
        WhisperNative.requestAbort()
        job?.cancel()
        activeChunkDir?.let { cleanupTempChunks(it) }
        SrtStateHolder.update {
            it.copy(
                phase = SrtJobPhase.CANCELLED,
                statusText = message
            )
        }
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf()
    }

    private fun cleanupTempChunks(dir: File) {
        runCatching {
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "OfflineSubtitleTranslator::WhisperSrtWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L) // safety timeout 6h for long movies on phone CPU
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun startAsDataSyncForeground(contentText: String) {
        val notification = buildNotification(contentText, 0, 100, indeterminate = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundStarted = true
    }

    private fun updateNotification(contentText: String, progress: Int, max: Int) {
        if (!isForegroundStarted) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(contentText, progress, max, indeterminate = false))
    }

    private fun buildNotification(
        contentText: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, SrtExtractionService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_subtitle)
            .setContentTitle("استخراج ترجمة فيلم (SRT أوفلاين)")
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress.coerceIn(0, max), indeterminate)
            .addAction(0, "إلغاء", cancelIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "استخراج ملفات SRT أوفلاين",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "عرض تقدم التفريغ والترجمة المحلية أوفلاين"
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun stopForegroundCompat() {
        if (isForegroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
    }

    override fun onDestroy() {
        WhisperNative.requestAbort()
        job?.cancel()
        activeChunkDir?.let { cleanupTempChunks(it) }
        releaseWakeLock()
        translationManager.close()
        stopForegroundCompat()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
