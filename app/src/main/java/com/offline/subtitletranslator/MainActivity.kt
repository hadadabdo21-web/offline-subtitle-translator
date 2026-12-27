package com.offline.subtitletranslator

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.offline.subtitletranslator.data.AudioSourceMode
import com.offline.subtitletranslator.service.SubtitleOverlayService
import com.offline.subtitletranslator.ui.MainScreen
import com.offline.subtitletranslator.ui.MainViewModel
import com.offline.subtitletranslator.ui.theme.OfflineSubtitleTheme
import com.offline.subtitletranslator.util.PermissionHelper

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startOverlayService(
                mode = AudioSourceMode.INTERNAL_AUDIO,
                projectionResultCode = result.resultCode,
                projectionData = result.data
            )
        } else {
            viewModel.postMessage("تم إلغاء إذن التقاط الصوت الداخلي. يمكنك المحاولة مجدداً أو اختيار الميكروفون.")
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions()
        if (!granted) {
            viewModel.postMessage("صلاحية الميكروفون/الصوت ضرورية لتشغيل الترجمة الفورية.")
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val serviceState by viewModel.serviceState.collectAsStateWithLifecycle()
            val permissions by viewModel.permissions.collectAsStateWithLifecycle()
            val voskState by viewModel.voskState.collectAsStateWithLifecycle()
            val translationState by viewModel.translationState.collectAsStateWithLifecycle()
            val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()

            OfflineSubtitleTheme {
                MainScreen(
                    settings = settings,
                    serviceState = serviceState,
                    permissions = permissions,
                    voskState = voskState,
                    translationState = translationState,
                    uiMessage = uiMessage,
                    onStartClicked = { handleStartRequested(settings.audioSourceMode) },
                    onStopClicked = { sendServiceAction(SubtitleOverlayService.ACTION_STOP) },
                    onTogglePauseClicked = { sendServiceAction(SubtitleOverlayService.ACTION_TOGGLE_PAUSE) },
                    onToggleLockClicked = { sendServiceAction(SubtitleOverlayService.ACTION_TOGGLE_LOCK) },
                    onDownloadVosk = { viewModel.downloadVoskModel() },
                    onDownloadTranslation = { viewModel.downloadTranslationModel() },
                    onRequestOverlayPermission = {
                        runCatching { startActivity(PermissionHelper.overlaySettingsIntent(this)) }
                    },
                    onRequestAudioPermission = {
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onRequestBatteryExemption = {
                        runCatching {
                            startActivity(PermissionHelper.batteryOptimizationIntent(this))
                        }.onFailure {
                            runCatching { startActivity(PermissionHelper.appDetailsIntent(this)) }
                        }
                    },
                    onDisplayModeChanged = viewModel::setDisplayMode,
                    onAudioSourceChanged = viewModel::setAudioSourceMode,
                    onLatencyModeChanged = viewModel::setLatencyMode,
                    onFontSizeChanged = viewModel::setFontSizeSp,
                    onBgOpacityChanged = viewModel::setBgOpacity,
                    onLandscapeOffsetChanged = viewModel::setLandscapeBottomOffsetDp,
                    onClickThroughSwitchChanged = viewModel::setClickThroughLocked,
                    onResetPositionsClicked = viewModel::resetPositionsToCenter,
                    onDismissMessage = { viewModel.postMessage(null) },
                    onDismissError = viewModel::clearError
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshModelsAndPermissions()
    }

    private fun handleStartRequested(mode: AudioSourceMode) {
        viewModel.refreshPermissions()
        val perms = viewModel.permissions.value
        if (!perms.overlayGranted) {
            viewModel.postMessage("يرجى تفعيل صلاحية «العرض فوق التطبيقات» أولاً.")
            return
        }
        if (!perms.recordAudioGranted) {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!viewModel.areModelsReady()) {
            viewModel.postMessage("يرجى تحميل نموذجي Vosk و ML Kit أولاً.")
            return
        }

        if (mode == AudioSourceMode.INTERNAL_AUDIO) {
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
        } else {
            startOverlayService(
                mode = AudioSourceMode.MICROPHONE,
                projectionResultCode = Activity.RESULT_CANCELED,
                projectionData = null
            )
        }
    }

    private fun startOverlayService(
        mode: AudioSourceMode,
        projectionResultCode: Int,
        projectionData: Intent?
    ) {
        val intent = Intent(this, SubtitleOverlayService::class.java).apply {
            action = SubtitleOverlayService.ACTION_START
            putExtra(SubtitleOverlayService.EXTRA_AUDIO_MODE, mode.name)
            if (mode == AudioSourceMode.INTERNAL_AUDIO) {
                putExtra(SubtitleOverlayService.EXTRA_PROJECTION_RESULT_CODE, projectionResultCode)
                putExtra(SubtitleOverlayService.EXTRA_PROJECTION_DATA, projectionData)
            }
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, SubtitleOverlayService::class.java).apply {
            this.action = action
        }
        startService(intent)
    }
}
