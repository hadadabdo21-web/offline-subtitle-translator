package com.offline.subtitletranslator.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.offline.subtitletranslator.MainActivity
import com.offline.subtitletranslator.R
import com.offline.subtitletranslator.SubtitleApp
import com.offline.subtitletranslator.audio.AudioCaptureEngine
import com.offline.subtitletranslator.audio.SpeechSegment
import com.offline.subtitletranslator.audio.VoskSpeechEngine
import com.offline.subtitletranslator.data.AudioSourceMode
import com.offline.subtitletranslator.data.LatencyMode
import com.offline.subtitletranslator.data.SettingsRepository
import com.offline.subtitletranslator.data.SubtitleSettings
import com.offline.subtitletranslator.ml.TranslationManager
import com.offline.subtitletranslator.ml.VoskModelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

class SubtitleOverlayService : Service() {

    companion object {
        private const val TAG = "SubtitleOverlayService"
        private const val CHANNEL_ID = "subtitle_overlay_channel"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_START = "com.offline.subtitletranslator.action.START"
        const val ACTION_STOP = "com.offline.subtitletranslator.action.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.offline.subtitletranslator.action.TOGGLE_PAUSE"
        const val ACTION_TOGGLE_LOCK = "com.offline.subtitletranslator.action.TOGGLE_LOCK"

        const val EXTRA_AUDIO_MODE = "extra_audio_mode"
        const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var modelManager: VoskModelManager
    private val translationManager = TranslationManager()
    private val audioCaptureEngine = AudioCaptureEngine()
    private var speechEngine: VoskSpeechEngine? = null

    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionCallback: MediaProjection.Callback? = null

    private var overlayView: SubtitleOverlayView? = null
    private var overlayLayoutParams: WindowManager.LayoutParams? = null
    private var layoutChangeListener: View.OnLayoutChangeListener? = null
    private var configCallbacks: ComponentCallbacks? = null

    private var currentSettings = SubtitleSettings()
    private var currentAudioMode = AudioSourceMode.INTERNAL_AUDIO
    private var activeLatencyMode = LatencyMode.BALANCED
    private var isPaused = false
    private var drmWarning = false
    private var lastEnglish = ""
    private var lastArabic = ""
    private var lastTranslatedEnglish = ""
    private var lastTranslatedWordCount = 0
    private var lastPartialTranslateTimeMs = 0L
    private val latestTranslationRequestId = AtomicLong(0L)
    private var lastOverlayHeight = 0
    private var lastIsLandscape: Boolean? = null

    private var settingsJob: Job? = null
    private var pipelineJob: Job? = null
    private var clearSubtitleJob: Job? = null

    private var isForegroundStarted = false
    private var isDragging = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        settingsRepository = (application as SubtitleApp).settingsRepository
        modelManager = VoskModelManager(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServiceGracefully()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_PAUSE -> {
                togglePause()
                return START_STICKY
            }

            ACTION_TOGGLE_LOCK -> {
                toggleClickThroughLock()
                return START_STICKY
            }

            ACTION_START -> {
                val modeName = intent.getStringExtra(EXTRA_AUDIO_MODE)
                val requestedMode = modeName
                    ?.let { runCatching { AudioSourceMode.valueOf(it) }.getOrNull() }
                    ?: AudioSourceMode.INTERNAL_AUDIO

                if (!canStartWithMode(requestedMode, intent)) {
                    stopServiceGracefully()
                    return START_NOT_STICKY
                }

                currentAudioMode = requestedMode
                startForegroundForMode(requestedMode)

                if (requestedMode == AudioSourceMode.INTERNAL_AUDIO) {
                    val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                    val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                    }
                    if (resultCode != Activity.RESULT_OK || data == null) {
                        reportError("لم يتم منح صلاحية التقاط الصوت الداخلي.")
                        stopServiceGracefully()
                        return START_NOT_STICKY
                    }
                    if (!initMediaProjection(resultCode, data)) {
                        stopServiceGracefully()
                        return START_NOT_STICKY
                    }
                }

                initializeOverlayAndPipeline()
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun canStartWithMode(mode: AudioSourceMode, intent: Intent): Boolean {
        if (!Settings.canDrawOverlays(this)) {
            reportError("يرجى تفعيل صلاحية العرض فوق التطبيقات أولاً.")
            return false
        }
        val audioGranted = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!audioGranted) {
            reportError("يرجى منح صلاحية تسجيل الصوت أولاً.")
            return false
        }
        if (mode == AudioSourceMode.INTERNAL_AUDIO) {
            val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
            if (resultCode != Activity.RESULT_OK) {
                reportError("صلاحية MediaProjection مطلوبة لوضع الصوت الداخلي.")
                return false
            }
        }
        return true
    }

    private fun startForegroundForMode(mode: AudioSourceMode) {
        val notification = buildNotification()
        val fgsType = if (mode == AudioSourceMode.INTERNAL_AUDIO) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundStarted = true
    }

    private fun initMediaProjection(resultCode: Int, data: Intent): Boolean {
        return try {
            releaseMediaProjection()
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjection returned null")

            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    mainHandler.post {
                        Log.i(TAG, "MediaProjection stopped by system")
                        if (isForegroundStarted) {
                            reportError("توقفت مشاركة الصوت الداخلي من النظام.")
                            stopServiceGracefully()
                        }
                    }
                }
            }
            projection.registerCallback(callback, mainHandler)
            mediaProjectionCallback = callback
            mediaProjection = projection
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize MediaProjection", e)
            reportError("تعذر بدء التقاط الصوت الداخلي: ${e.localizedMessage ?: "خطأ أمني"}")
            false
        }
    }

    private fun initializeOverlayAndPipeline() {
        ServiceStateHolder.update {
            it.copy(
                isRunning = true,
                isPaused = false,
                activeAudioSource = currentAudioMode,
                statusText = "جارٍ تجهيز محرك الصوت...",
                drmSilenceDetected = false,
                errorMessage = null
            )
        }

        settingsJob?.cancel()
        settingsJob = serviceScope.launch {
            currentSettings = settingsRepository.settingsFlow.first()
            activeLatencyMode = currentSettings.latencyMode
            ensureOverlayAttached()
            settingsRepository.settingsFlow.collect { updated ->
                val prev = currentSettings
                currentSettings = updated

                if (prev.latencyMode != updated.latencyMode) {
                    activeLatencyMode = updated.latencyMode
                    speechEngine?.applyLatencyMode(updated.latencyMode)
                    lastPartialTranslateTimeMs = 0L
                    lastTranslatedWordCount = 0
                    lastTranslatedEnglish = ""
                }

                overlayView?.let { view ->
                    view.applySettings(updated)
                    view.updateSubtitles(
                        english = lastEnglish,
                        arabic = lastArabic,
                        displayMode = updated.displayMode,
                        isPaused = isPaused,
                        drmWarning = drmWarning
                    )
                }

                updateClickThroughFlag(updated.clickThroughLocked)

                val forceRecenter = prev.landscapeBottomOffsetDp != updated.landscapeBottomOffsetDp ||
                    (prev.portraitHasCustomPos && !updated.portraitHasCustomPos) ||
                    (prev.landscapeHasCustomPos && !updated.landscapeHasCustomPos)
                val geometryChanged = forceRecenter ||
                    prev.fontSizeSp != updated.fontSizeSp ||
                    prev.displayMode != updated.displayMode

                if (geometryChanged && !isDragging) {
                    applySafeOverlayBounds(forceRecenter = forceRecenter)
                }

                ServiceStateHolder.update { it.copy(isLocked = updated.clickThroughLocked) }
                refreshNotification()
            }
        }

        registerOrientationWatcher()
        startRecognitionPipeline()
    }

    private fun ensureOverlayAttached() {
        if (overlayView != null) {
            applySafeOverlayBounds(forceRecenter = false)
            return
        }

        val view = SubtitleOverlayView(
            context = this,
            onDragMoved = { dx, dy -> handleOverlayDrag(dx, dy) },
            onDragFinished = { saveCurrentOverlayPosition() }
        )

        val safeBounds = SafeBoundsCalculator.getSafeScreenBounds(this, windowManager)
        lastIsLandscape = safeBounds.isLandscape
        val pos = SafeBoundsCalculator.resolveOverlayPosition(
            context = this,
            safeBounds = safeBounds,
            settings = currentSettings,
            measuredOverlayHeight = lastOverlayHeight
        )

        var windowFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        if (currentSettings.clickThroughLocked) {
            windowFlags = windowFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val params = WindowManager.LayoutParams(
            pos.width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            windowFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = pos.x
            y = pos.y
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        view.applySettings(currentSettings)
        view.updateSubtitles(
            english = lastEnglish,
            arabic = lastArabic,
            displayMode = currentSettings.displayMode,
            isPaused = isPaused,
            drmWarning = drmWarning
        )

        val listener = View.OnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val newHeight = bottom - top
            val oldHeight = oldBottom - oldTop
            if (newHeight > 0 && newHeight != oldHeight && !isDragging) {
                lastOverlayHeight = newHeight
                // Post to avoid mutating WindowManager inside a layout pass
                v.post { applySafeOverlayBounds(forceRecenter = false) }
            }
        }
        view.addOnLayoutChangeListener(listener)
        layoutChangeListener = listener

        runCatching {
            windowManager.addView(view, params)
            overlayView = view
            overlayLayoutParams = params
            ServiceStateHolder.update { it.copy(isLandscape = safeBounds.isLandscape) }
        }.onFailure { err ->
            Log.e(TAG, "Failed to attach overlay view", err)
            reportError("تعذر عرض النافذة العائمة: ${err.localizedMessage ?: "خطأ"}")
            stopServiceGracefully()
        }
    }

    private fun handleOverlayDrag(dx: Int, dy: Int) {
        val view = overlayView ?: return
        val params = overlayLayoutParams ?: return
        isDragging = true
        val safeBounds = SafeBoundsCalculator.getSafeScreenBounds(this, windowManager)
        val height = if (view.height > 0) view.height else lastOverlayHeight
        val clamped = SafeBoundsCalculator.clampPosition(
            x = params.x + dx,
            y = params.y + dy,
            overlayWidth = params.width,
            overlayHeight = height,
            safeBounds = safeBounds
        )
        params.x = clamped.first
        params.y = clamped.second
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun saveCurrentOverlayPosition() {
        val params = overlayLayoutParams ?: return
        val safeBounds = SafeBoundsCalculator.getSafeScreenBounds(this, windowManager)
        val x = params.x
        val y = params.y
        isDragging = false
        serviceScope.launch {
            if (safeBounds.isLandscape) {
                settingsRepository.saveLandscapePosition(x, y)
            } else {
                settingsRepository.savePortraitPosition(x, y)
            }
        }
    }

    private fun updateClickThroughFlag(locked: Boolean) {
        val view = overlayView ?: return
        val params = overlayLayoutParams ?: return
        val hasFlag = (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
        if (hasFlag == locked) return
        params.flags = if (locked) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun applySafeOverlayBounds(forceRecenter: Boolean) {
        val view = overlayView ?: return
        val params = overlayLayoutParams ?: return
        val safeBounds = SafeBoundsCalculator.getSafeScreenBounds(this, windowManager)
        val orientationChanged = lastIsLandscape != null && lastIsLandscape != safeBounds.isLandscape
        lastIsLandscape = safeBounds.isLandscape

        val measuredHeight = if (view.height > 0) view.height else lastOverlayHeight
        val resolved = if (orientationChanged || forceRecenter) {
            SafeBoundsCalculator.resolveOverlayPosition(
                context = this,
                safeBounds = safeBounds,
                settings = currentSettings,
                measuredOverlayHeight = measuredHeight
            )
        } else {
            val targetWidth = SafeBoundsCalculator.calculateTargetWidth(this, safeBounds, currentSettings)
            val clamped = SafeBoundsCalculator.clampPosition(
                x = params.x,
                y = params.y,
                overlayWidth = targetWidth,
                overlayHeight = measuredHeight,
                safeBounds = safeBounds
            )
            OverlayPosition(clamped.first, clamped.second, targetWidth)
        }

        if (params.width != resolved.width || params.x != resolved.x || params.y != resolved.y) {
            params.width = resolved.width
            params.x = resolved.x
            params.y = resolved.y
            runCatching { windowManager.updateViewLayout(view, params) }
        }

        ServiceStateHolder.update { it.copy(isLandscape = safeBounds.isLandscape) }
    }

    private fun registerOrientationWatcher() {
        unregisterOrientationWatcher()
        val callbacks = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                // Re-apply bounds twice (immediately and after Chrome finishes animating fullscreen insets)
                mainHandler.post { applySafeOverlayBounds(forceRecenter = true) }
                mainHandler.postDelayed({ applySafeOverlayBounds(forceRecenter = true) }, 220L)
                mainHandler.postDelayed({ applySafeOverlayBounds(forceRecenter = true) }, 500L)
            }

            override fun onLowMemory() = Unit
        }
        registerComponentCallbacks(callbacks)
        configCallbacks = callbacks
    }

    private fun unregisterOrientationWatcher() {
        configCallbacks?.let { runCatching { unregisterComponentCallbacks(it) } }
        configCallbacks = null
    }

    private fun startRecognitionPipeline() {
        pipelineJob?.cancel()
        pipelineJob = serviceScope.launch {
            val modelPath = modelManager.getModelPath()
            if (modelPath == null) {
                reportError("نموذج Vosk غير محمّل بعد. يرجى تحميله من الشاشة الرئيسية.")
                stopServiceGracefully()
                return@launch
            }

            try {
                val initialMode = settingsRepository.settingsFlow.first().latencyMode
                activeLatencyMode = initialMode
                withContext(Dispatchers.IO) {
                    val engine = VoskSpeechEngine(modelPath)
                    engine.initialize(initialMode)
                    speechEngine = engine
                }

                ServiceStateHolder.update {
                    it.copy(
                        statusText = if (currentAudioMode == AudioSourceMode.INTERNAL_AUDIO) {
                            "يستمع للصوت الداخلي..."
                        } else {
                            "يستمع عبر الميكروفون..."
                        }
                    )
                }
                refreshNotification()

                audioCaptureEngine.startCapture(
                    mode = currentAudioMode,
                    mediaProjection = mediaProjection,
                    onAudioChunk = { buffer, length ->
                        val segment = speechEngine?.processAudio(buffer, length) ?: return@startCapture
                        mainHandler.post { handleSpeechSegment(segment) }
                    },
                    onDrmSilenceWarning = { showWarning ->
                        mainHandler.post {
                            drmWarning = showWarning
                            ServiceStateHolder.update { it.copy(drmSilenceDetected = showWarning) }
                            overlayView?.updateSubtitles(
                                english = lastEnglish,
                                arabic = lastArabic,
                                displayMode = currentSettings.displayMode,
                                isPaused = isPaused,
                                drmWarning = drmWarning
                            )
                        }
                    }
                )
            } catch (_: CancellationException) {
                // Expected on stop
            } catch (e: Exception) {
                Log.e(TAG, "Pipeline error", e)
                reportError("حدث خطأ أثناء الترجمة الفورية: ${e.localizedMessage ?: "خطأ غير معروف"}")
                stopServiceGracefully()
            }
        }
    }

    private fun handleSpeechSegment(segment: SpeechSegment) {
        if (isPaused) return
        val candidate = segment.text.trim()
        if (candidate.isEmpty()) return

        // Smooth instant English update (keeps previous Arabic visible to avoid flicker)
        if (candidate != lastEnglish) {
            lastEnglish = candidate
            overlayView?.updateSubtitles(
                english = lastEnglish,
                arabic = lastArabic,
                displayMode = currentSettings.displayMode,
                isPaused = isPaused,
                drmWarning = drmWarning
            )
            ServiceStateHolder.update { it.copy(latestEnglish = lastEnglish) }
        }

        if (segment.isFinal) {
            // Final utterance commits immediately to correct any partial guess
            if (candidate != lastTranslatedEnglish || lastArabic.isEmpty()) {
                launchTranslation(
                    text = candidate,
                    isFinal = true,
                    totalWordCount = segment.totalWordCount
                )
            }
            // Reset partial throttling window for the next utterance
            lastPartialTranslateTimeMs = 0L
            lastTranslatedWordCount = 0
        } else if (activeLatencyMode.enablePartials && candidate != lastTranslatedEnglish) {
            val now = SystemClock.elapsedRealtime()
            val elapsedMs = now - lastPartialTranslateTimeMs
            val addedWords = (segment.totalWordCount - lastTranslatedWordCount).coerceAtLeast(0)
            val shouldTranslate = lastPartialTranslateTimeMs == 0L ||
                elapsedMs >= activeLatencyMode.partialThrottleMs ||
                addedWords >= activeLatencyMode.minNewWords

            if (shouldTranslate) {
                launchTranslation(
                    text = candidate,
                    isFinal = false,
                    totalWordCount = segment.totalWordCount
                )
            }
        }

        clearSubtitleJob?.cancel()
        if (segment.isFinal) {
            clearSubtitleJob = serviceScope.launch {
                delay(4800L)
                latestTranslationRequestId.incrementAndGet()
                lastEnglish = ""
                lastArabic = ""
                lastTranslatedEnglish = ""
                lastTranslatedWordCount = 0
                lastPartialTranslateTimeMs = 0L
                overlayView?.updateSubtitles(
                    english = "",
                    arabic = "",
                    displayMode = currentSettings.displayMode,
                    isPaused = isPaused,
                    drmWarning = drmWarning
                )
                ServiceStateHolder.update { it.copy(latestEnglish = "", latestArabic = "") }
            }
        }
    }

    private fun launchTranslation(
        text: String,
        isFinal: Boolean,
        totalWordCount: Int
    ) {
        val requestId = latestTranslationRequestId.incrementAndGet()
        lastTranslatedEnglish = text
        if (!isFinal) {
            lastPartialTranslateTimeMs = SystemClock.elapsedRealtime()
            lastTranslatedWordCount = totalWordCount
        }

        serviceScope.launch {
            val translated = translationManager.translate(text)
            // Anti-Stale Sequence Guard: discard older ML Kit responses that arrive out of order
            if (requestId != latestTranslationRequestId.get()) return@launch
            if (translated.isNotEmpty() && !isPaused) {
                lastArabic = translated
                overlayView?.updateSubtitles(
                    english = lastEnglish,
                    arabic = lastArabic,
                    displayMode = currentSettings.displayMode,
                    isPaused = isPaused,
                    drmWarning = drmWarning
                )
                ServiceStateHolder.update { it.copy(latestArabic = lastArabic) }
            }
        }
    }

    private fun togglePause() {
        isPaused = !isPaused
        audioCaptureEngine.setPaused(isPaused)
        if (isPaused) {
            latestTranslationRequestId.incrementAndGet()
            lastTranslatedEnglish = ""
            lastTranslatedWordCount = 0
            lastPartialTranslateTimeMs = 0L
            speechEngine?.reset()
        }
        overlayView?.updateSubtitles(
            english = lastEnglish,
            arabic = lastArabic,
            displayMode = currentSettings.displayMode,
            isPaused = isPaused,
            drmWarning = drmWarning
        )
        ServiceStateHolder.update {
            it.copy(
                isPaused = isPaused,
                statusText = if (isPaused) "متوقف مؤقتاً" else "الترجمة الفورية نشطة"
            )
        }
        refreshNotification()
    }

    private fun toggleClickThroughLock() {
        val nextLocked = !currentSettings.clickThroughLocked
        serviceScope.launch {
            settingsRepository.setClickThroughLocked(nextLocked)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SubtitleOverlayService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val lockIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SubtitleOverlayService::class.java).apply { action = ACTION_TOGGLE_LOCK },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, SubtitleOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when {
            isPaused -> "الترجمة متوقفة مؤقتاً"
            currentSettings.clickThroughLocked -> "الترجمة نشطة (مقفلة للمس)"
            else -> "الترجمة الفورية نشطة"
        }

        val sourceLabel = if (currentAudioMode == AudioSourceMode.INTERNAL_AUDIO) {
            "الصوت الداخلي"
        } else {
            "الميكروفون"
        }

        val pauseLabel = if (isPaused) getString(R.string.notif_action_resume) else getString(R.string.notif_action_pause)
        val lockLabel = if (currentSettings.clickThroughLocked) getString(R.string.notif_action_unlock) else getString(R.string.notif_action_lock)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_subtitle)
            .setContentTitle(title)
            .setContentText("المصدر: $sourceLabel • أوفلاين")
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, pauseLabel, pauseIntent)
            .addAction(0, lockLabel, lockIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .build()
    }

    private fun refreshNotification() {
        if (!isForegroundStarted) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun reportError(message: String) {
        ServiceStateHolder.update { it.copy(errorMessage = message, statusText = "حدث خطأ") }
    }

    private fun releaseMediaProjection() {
        val projection = mediaProjection
        val callback = mediaProjectionCallback
        if (projection != null && callback != null) {
            runCatching { projection.unregisterCallback(callback) }
        }
        runCatching { projection?.stop() }
        mediaProjection = null
        mediaProjectionCallback = null
    }

    private fun removeOverlayView() {
        val view = overlayView ?: return
        layoutChangeListener?.let { view.removeOnLayoutChangeListener(it) }
        layoutChangeListener = null
        runCatching { windowManager.removeView(view) }
        overlayView = null
        overlayLayoutParams = null
    }

    private fun stopServiceGracefully() {
        mainHandler.removeCallbacksAndMessages(null)
        latestTranslationRequestId.incrementAndGet()
        lastTranslatedEnglish = ""
        lastTranslatedWordCount = 0
        lastPartialTranslateTimeMs = 0L
        pipelineJob?.cancel()
        clearSubtitleJob?.cancel()
        settingsJob?.cancel()
        unregisterOrientationWatcher()
        audioCaptureEngine.stop()
        speechEngine?.close()
        speechEngine = null
        releaseMediaProjection()
        removeOverlayView()
        if (isForegroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
        val prevError = ServiceStateHolder.state.value.errorMessage
        ServiceStateHolder.update {
            OverlayServiceState(
                isRunning = false,
                isPaused = false,
                isLocked = currentSettings.clickThroughLocked,
                activeAudioSource = currentAudioMode,
                statusText = if (prevError != null) "متوقف بسبب خطأ" else "جاهز للتشغيل",
                errorMessage = prevError
            )
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopServiceGracefully()
        translationManager.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
