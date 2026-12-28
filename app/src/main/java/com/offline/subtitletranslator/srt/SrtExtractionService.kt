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
        const val EXTRA_LANGUAGE_LABEL = "extra_language_label"
        const val EXTRA_RESUME = "extra_resume"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var configRepository: SrtConfigRepository
    private lateinit var checkpointStore: SrtCheckpointStore
    private var activeChunkDir: File? = null
    private var isForegroundStarted = false

    override fun onCreate() {
        super.onCreate()
        configRepository = SrtConfigRepository(this)
        checkpointStore = SrtCheckpointStore(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelAndStop("تم إلغاء استخراج الترجمة. يمكنك الاستكمال لاحقاً من آخر جزء مكتمل.")
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val uriStr = intent.getStringExtra(EXTRA_MEDIA_URI)
                if (uriStr.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startAsDataSyncForeground("جارٍ تحضير استخراج الترجمة...")
                val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "movie.mp4"
                val sizeBytes = intent.getLongExtra(EXTRA_SIZE_BYTES, 0L)
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
                val trackIndex = intent.getIntExtra(EXTRA_TRACK_INDEX, 0)
                val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT)
                    ?: SrtCheckpointStore.computeFingerprint(displayName, sizeBytes, durationMs)
                val langCode = intent.getStringExtra(EXTRA_LANGUAGE_CODE)?.ifBlank { null }
                val langLabel = intent.getStringExtra(EXTRA_LANGUAGE_LABEL) ?: "كشف تلقائي"
                val resume = intent.getBooleanExtra(EXTRA_RESUME, false)

                job?.cancel()
                job = serviceScope.launch {
                    runPipeline(
                        uri = Uri.parse(uriStr),
                        displayName = displayName,
                        sizeBytes = sizeBytes,
                        durationMs = durationMs,
                        trackIndex = trackIndex,
                        fingerprint = fingerprint,
                        languageCode = langCode,
                        languageLabel = langLabel,
                        resume = resume
                    )
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runPipeline(
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        durationMs: Long,
        trackIndex: Int,
        fingerprint: String,
        languageCode: String?,
        languageLabel: String,
        resume: Boolean
    ) {
        val movieBaseName = displayName.substringBeforeLast('.').ifBlank { "movie" }
        val chunkDir = File(cacheDir, "srt_chunks/$fingerprint")
        activeChunkDir = chunkDir
        acquireWakeLock()

        try {
            val config = configRepository.getCurrentConfig()
            if (!config.isReadyForExtraction) {
                throw IllegalStateException("إعدادات مفتاح API أو أسماء الموديلات غير مكتملة.")
            }

            if (!resume) {
                checkpointStore.clearCheckpoint(fingerprint)
            }

            SrtStateHolder.update {
                SrtJobState(
                    phase = SrtJobPhase.EXTRACTING_AUDIO,
                    statusText = "جارٍ استخراج الصوت وضغطه إلى AAC 16kHz...",
                    movieBaseName = movieBaseName,
                    overallProgress = 0.02f,
                    activeFingerprint = fingerprint
                )
            }
            updateNotification("جارٍ استخراج وضغط الصوت...", 2, 100)

            val chunks = AudioChunkExtractor.extractAndSplitToChunks(
                context = this@SrtExtractionService,
                uri = uri,
                selectedTrackIndex = trackIndex,
                chunkMinutes = config.chunkMinutes,
                overlapSeconds = config.overlapSeconds,
                totalDurationMs = durationMs,
                outputDir = chunkDir,
                onProgress = { ratio, msg ->
                    val scaled = (ratio * 0.25f).coerceIn(0f, 0.25f)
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
                throw IllegalStateException("لم يُنتج أي مقطع صوتي قابل للتحليل.")
            }

            checkpointStore.saveMeta(
                fingerprint = fingerprint,
                displayName = displayName,
                sizeBytes = sizeBytes,
                durationMs = durationMs,
                selectedTrackIndex = trackIndex,
                languageCode = languageCode,
                chunkMinutes = config.chunkMinutes,
                overlapSeconds = config.overlapSeconds,
                totalChunks = chunks.size
            )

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
                    completedCount++
                    val progress = 0.25f + (completedCount.toFloat() / chunks.size.toFloat()) * 0.70f
                    SrtStateHolder.update {
                        it.copy(
                            phase = SrtJobPhase.PROCESSING_CHUNKS,
                            statusText = "تم تخطي الجزء ${chunk.index + 1} من ${chunks.size} (محفوظ مسبقاً)",
                            currentChunk = chunk.index + 1,
                            totalChunks = chunks.size,
                            completedChunks = completedCount,
                            overallProgress = progress
                        )
                    }
                    continue
                }

                val progressBefore = 0.25f + (completedCount.toFloat() / chunks.size.toFloat()) * 0.70f
                val chunkLabel = "الجزء ${chunk.index + 1} من ${chunks.size}"
                val statusMsg = if (config.providerType == SrtProviderType.OPENAI_COMPATIBLE) {
                    "جارٍ تفريغ وترجمة $chunkLabel..."
                } else {
                    "جارٍ إرسال $chunkLabel إلى Gemini..."
                }

                SrtStateHolder.update {
                    it.copy(
                        phase = SrtJobPhase.PROCESSING_CHUNKS,
                        statusText = statusMsg,
                        currentChunk = chunk.index + 1,
                        totalChunks = chunks.size,
                        completedChunks = completedCount,
                        overallProgress = progressBefore
                    )
                }
                updateNotification(statusMsg, (progressBefore * 100).toInt(), 100)

                val arabicCues = when (config.providerType) {
                    SrtProviderType.OPENAI_COMPATIBLE -> {
                        val rawCues = SrtApiClient.transcribeOpenAiChunk(
                            baseUrl = config.openAiBaseUrl,
                            apiKey = config.openAiApiKey,
                            model = config.openAiTranscriptionModel,
                            audioFile = chunk.file,
                            languageCode = languageCode
                        )
                        coroutineContext.ensureActive()
                        if (rawCues.isEmpty()) {
                            emptyList()
                        } else {
                            SrtApiClient.translateCuesOpenAi(
                                baseUrl = config.openAiBaseUrl,
                                apiKey = config.openAiApiKey,
                                model = config.openAiTranslationModel,
                                cues = rawCues,
                                sourceLanguageLabel = languageLabel
                            )
                        }
                    }

                    SrtProviderType.GEMINI -> {
                        SrtApiClient.transcribeAndTranslateGeminiChunk(
                            apiKey = config.geminiApiKey,
                            model = config.geminiModel,
                            audioFile = chunk.file,
                            languageCode = languageCode
                        )
                    }
                }

                checkpointStore.saveChunkResult(
                    fingerprint = fingerprint,
                    chunkIndex = chunk.index,
                    startMs = chunk.startMs,
                    cues = arabicCues
                )
                // Free chunk audio file immediately once processed & checkpointed
                runCatching { chunk.file.delete() }

                stitchedInput.add(chunk.startMs to arabicCues)
                completedCount++

                val progressAfter = 0.25f + (completedCount.toFloat() / chunks.size.toFloat()) * 0.70f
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
                    statusText = "جارٍ دمج الأجزاء وإزالة التكرار وبناء ملف SRT...",
                    overallProgress = 0.96f
                )
            }
            updateNotification("جارٍ دمج الأجزاء وبناء ملف SRT...", 96, 100)

            val finalCues = SrtParserAndStitcher.stitchChunks(stitchedInput)
            if (finalCues.isEmpty()) {
                throw IllegalStateException("اكتملت المعالجة لكن لم يُعثر على حوارات مترجمة في الصوت.")
            }

            val srtContent = SrtParserAndStitcher.toSrtString(finalCues)
            val outputFile = checkpointStore.writeFinalSrt(srtContent)
            // Job finished cleanly -> remove checkpoint & temp chunk folder
            checkpointStore.clearCheckpoint(fingerprint)

            SrtStateHolder.update {
                SrtJobState(
                    phase = SrtJobPhase.COMPLETED,
                    statusText = "اكتمل استخراج ملف SRT العربي بنجاح (${finalCues.size} مقطعاً).",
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
                    errorMessage = e.localizedMessage ?: "حدث خطأ غير متوقع أثناء الاستخراج."
                )
            }
        } finally {
            cleanupTempChunks(chunkDir)
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun cancelAndStop(message: String) {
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
            "OfflineSubtitleTranslator::SrtExtractionWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L) // safety timeout 4h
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
            .setContentTitle("استخراج ترجمة فيلم (SRT)")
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
            "استخراج ملفات SRT",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "عرض تقدم استخراج وترجمة ملفات الترجمة في الخلفية"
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
        job?.cancel()
        activeChunkDir?.let { cleanupTempChunks(it) }
        releaseWakeLock()
        stopForegroundCompat()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
