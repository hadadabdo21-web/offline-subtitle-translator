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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.offline.subtitletranslator.data.AudioSourceMode
import com.offline.subtitletranslator.service.SubtitleOverlayService
import com.offline.subtitletranslator.ui.MainScreen
import com.offline.subtitletranslator.ui.MainViewModel
import com.offline.subtitletranslator.ui.SrtScreen
import com.offline.subtitletranslator.ui.SrtViewModel
import com.offline.subtitletranslator.ui.theme.AccentCyan
import com.offline.subtitletranslator.ui.theme.BorderSubtle
import com.offline.subtitletranslator.ui.theme.CardSurface
import com.offline.subtitletranslator.ui.theme.ObsidianBg
import com.offline.subtitletranslator.ui.theme.OfflineSubtitleTheme
import com.offline.subtitletranslator.ui.theme.TextPrimary
import com.offline.subtitletranslator.ui.theme.TextSecondary
import com.offline.subtitletranslator.util.PermissionHelper

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val srtViewModel: SrtViewModel by viewModels()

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

    // Use */* so Samsung My Files exposes .mkv files; format validation happens in SrtViewModel
    private val openMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            srtViewModel.onMediaPicked(uri)
        }
    }

    // Manual Whisper .bin model import via SAF (*/* so .bin files are never hidden)
    private val openModelLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            srtViewModel.importModelFromUri(uri)
        }
    }

    private val createSrtLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            srtViewModel.exportSrtToUri(uri)
        }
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

            val srtSettings by srtViewModel.settings.collectAsStateWithLifecycle()
            val srtJobState by srtViewModel.jobState.collectAsStateWithLifecycle()
            val srtInstalledModels by srtViewModel.installedModels.collectAsStateWithLifecycle()
            val srtModelOpState by srtViewModel.modelOpState.collectAsStateWithLifecycle()
            val srtMlKitReady by srtViewModel.mlKitReady.collectAsStateWithLifecycle()
            val srtMedia by srtViewModel.selectedMedia.collectAsStateWithLifecycle()
            val srtInspecting by srtViewModel.isInspectingMedia.collectAsStateWithLifecycle()
            val srtResume by srtViewModel.resumeInfo.collectAsStateWithLifecycle()
            val srtNotice by srtViewModel.uiNotice.collectAsStateWithLifecycle()

            var selectedTab by rememberSaveable { mutableIntStateOf(0) }

            OfflineSubtitleTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = ObsidianBg
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .safeDrawingPadding()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(CardSurface)
                                    .border(BorderStroke(1.dp, BorderSubtle), RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TopTabButton(
                                    label = "ترجمة لايف",
                                    icon = Icons.Rounded.Subtitles,
                                    selected = selectedTab == 0,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedTab = 0 }
                                )
                                TopTabButton(
                                    label = "استخراج SRT",
                                    icon = Icons.Rounded.Movie,
                                    selected = selectedTab == 1,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        selectedTab = 1
                                        srtViewModel.refreshLocalStatus()
                                    }
                                )
                            }

                            Box(modifier = Modifier.weight(1f)) {
                                if (selectedTab == 0) {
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
                                            runCatching { startActivity(PermissionHelper.overlaySettingsIntent(this@MainActivity)) }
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
                                                startActivity(PermissionHelper.batteryOptimizationIntent(this@MainActivity))
                                            }.onFailure {
                                                runCatching { startActivity(PermissionHelper.appDetailsIntent(this@MainActivity)) }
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
                                } else {
                                    SrtScreen(
                                        settings = srtSettings,
                                        jobState = srtJobState,
                                        installedModels = srtInstalledModels,
                                        modelOpState = srtModelOpState,
                                        mlKitReady = srtMlKitReady,
                                        selectedMedia = srtMedia,
                                        isInspectingMedia = srtInspecting,
                                        resumeInfo = srtResume,
                                        uiNotice = srtNotice,
                                        onImportModelClicked = { openModelLauncher.launch(arrayOf("*/*")) },
                                        onDownloadPreset = srtViewModel::downloadPresetModel,
                                        onCancelModelOp = srtViewModel::cancelModelOperation,
                                        onSelectActiveModel = srtViewModel::selectActiveModel,
                                        onDeleteModel = srtViewModel::deleteModel,
                                        onPickMediaClicked = { openMediaLauncher.launch(arrayOf("*/*")) },
                                        onAudioTrackSelected = srtViewModel::selectAudioTrack,
                                        onLanguageSelected = srtViewModel::setLastLanguage,
                                        onChunkSecondsChanged = srtViewModel::setChunkSeconds,
                                        onStartExtraction = srtViewModel::startExtraction,
                                        onCancelExtraction = { srtViewModel.cancelExtraction(this@MainActivity) },
                                        onSaveSrtClicked = {
                                            createSrtLauncher.launch(srtViewModel.suggestedFileName())
                                        },
                                        onShareSrtClicked = { shareGeneratedSrt() },
                                        onDismissNotice = srtViewModel::dismissNotice,
                                        onDismissModelError = srtViewModel::dismissModelError,
                                        onDismissError = srtViewModel::dismissError
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshModelsAndPermissions()
        srtViewModel.refreshLocalStatus()
    }

    private fun shareGeneratedSrt() {
        val file = srtViewModel.getOutputSrtFile() ?: return
        runCatching {
            val uri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                file
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/x-subrip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, srtViewModel.suggestedFileName())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "مشاركة ملف الترجمة SRT"))
        }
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

@androidx.compose.runtime.Composable
private fun TopTabButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) AccentCyan else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color(0xFF04262E) else TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) Color(0xFF04262E) else TextPrimary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}
