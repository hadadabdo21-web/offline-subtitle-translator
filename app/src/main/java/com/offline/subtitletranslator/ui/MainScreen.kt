package com.offline.subtitletranslator.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offline.subtitletranslator.data.AudioSourceMode
import com.offline.subtitletranslator.data.DisplayMode
import com.offline.subtitletranslator.data.LatencyMode
import com.offline.subtitletranslator.data.SubtitleSettings
import com.offline.subtitletranslator.ml.ModelDownloadState
import com.offline.subtitletranslator.ml.TranslationModelState
import com.offline.subtitletranslator.service.OverlayServiceState
import com.offline.subtitletranslator.ui.theme.AccentCyan
import com.offline.subtitletranslator.ui.theme.BorderSubtle
import com.offline.subtitletranslator.ui.theme.CardSurface
import com.offline.subtitletranslator.ui.theme.CardSurfaceVariant
import com.offline.subtitletranslator.ui.theme.DangerRed
import com.offline.subtitletranslator.ui.theme.ObsidianBg
import com.offline.subtitletranslator.ui.theme.SuccessGreen
import com.offline.subtitletranslator.ui.theme.TextPrimary
import com.offline.subtitletranslator.ui.theme.TextSecondary
import com.offline.subtitletranslator.ui.theme.WarningAmber
import com.offline.subtitletranslator.util.PermissionStatus
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MainScreen(
    settings: SubtitleSettings,
    serviceState: OverlayServiceState,
    permissions: PermissionStatus,
    voskState: ModelDownloadState,
    translationState: TranslationModelState,
    uiMessage: String?,
    onStartClicked: () -> Unit,
    onStopClicked: () -> Unit,
    onTogglePauseClicked: () -> Unit,
    onToggleLockClicked: () -> Unit,
    onDownloadVosk: () -> Unit,
    onDownloadTranslation: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onDisplayModeChanged: (DisplayMode) -> Unit,
    onAudioSourceChanged: (AudioSourceMode) -> Unit,
    onLatencyModeChanged: (LatencyMode) -> Unit,
    onFontSizeChanged: (Float) -> Unit,
    onBgOpacityChanged: (Float) -> Unit,
    onLandscapeOffsetChanged: (Int) -> Unit,
    onClickThroughSwitchChanged: (Boolean) -> Unit,
    onResetPositionsClicked: () -> Unit,
    onDismissMessage: () -> Unit,
    onDismissError: () -> Unit
) {
    val modelsReady = voskState is ModelDownloadState.Ready && translationState is TranslationModelState.Ready
    val canStart = permissions.allRequiredForService && modelsReady

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = ObsidianBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(AccentCyan.copy(alpha = 0.16f))
                                .border(1.dp, AccentCyan.copy(alpha = 0.4f), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Subtitles,
                                contentDescription = null,
                                tint = AccentCyan,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "مترجم الفيديو أوفلاين",
                                color = TextPrimary,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "EN → AR • مهيأ لـ Galaxy A53 (arm64)",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                    StatusPill(
                        text = when {
                            serviceState.isRunning && serviceState.isPaused -> "متوقف مؤقتاً"
                            serviceState.isRunning && serviceState.isLocked -> "مقفل للمس"
                            serviceState.isRunning -> "يعمل الآن"
                            canStart -> "جاهز"
                            else -> "يحتاج إعداد"
                        },
                        color = when {
                            serviceState.isRunning && !serviceState.isPaused -> SuccessGreen
                            serviceState.isRunning && serviceState.isPaused -> WarningAmber
                            canStart -> AccentCyan
                            else -> WarningAmber
                        }
                    )
                }

                // Error / DRM / Info banners
                serviceState.errorMessage?.let { err ->
                    AlertBanner(
                        message = err,
                        color = DangerRed,
                        onDismiss = onDismissError
                    )
                }

                if (serviceState.isRunning && serviceState.drmSilenceDetected) {
                    AlertBanner(
                        message = "لم يتم التقاط صوت داخلي لفترة (قد يكون الموقع محمياً بـ DRM). أوقف الترجمة وحوّل المصدر إلى «الميكروفون».",
                        color = WarningAmber,
                        onDismiss = null
                    )
                }

                uiMessage?.let { msg ->
                    AlertBanner(
                        message = msg,
                        color = AccentCyan,
                        onDismiss = onDismissMessage
                    )
                }

                // Primary Control Card
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = serviceState.statusText,
                            color = TextSecondary,
                            fontSize = 13.sp
                        )

                        Button(
                            onClick = { if (serviceState.isRunning) onStopClicked() else onStartClicked() },
                            enabled = serviceState.isRunning || canStart,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (serviceState.isRunning) DangerRed else AccentCyan,
                                contentColor = if (serviceState.isRunning) Color(0xFF2B0606) else Color(0xFF04262E),
                                disabledContainerColor = CardSurfaceVariant,
                                disabledContentColor = TextSecondary
                            )
                        ) {
                            Icon(
                                imageVector = if (serviceState.isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (serviceState.isRunning) "إيقاف الترجمة العائمة" else "بدء الترجمة الفورية",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (!serviceState.isRunning && !canStart) {
                            Text(
                                text = "أكمل خطوات تحميل النماذج ومنح الصلاحيات الأساسية بالأسفل لتفعيل التشغيل.",
                                color = WarningAmber,
                                fontSize = 12.sp
                            )
                        }

                        if (serviceState.isRunning) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onTogglePauseClicked,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, BorderSubtle)
                                ) {
                                    Icon(
                                        imageVector = if (serviceState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                        contentDescription = null,
                                        tint = TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (serviceState.isPaused) "استئناف" else "إيقاف مؤقت",
                                        color = TextPrimary,
                                        fontSize = 13.sp
                                    )
                                }

                                OutlinedButton(
                                    onClick = onToggleLockClicked,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (serviceState.isLocked) AccentCyan else BorderSubtle
                                    )
                                ) {
                                    Icon(
                                        imageVector = if (serviceState.isLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = if (serviceState.isLocked) AccentCyan else TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (serviceState.isLocked) "فتح القفل" else "قفل اللمس",
                                        color = if (serviceState.isLocked) AccentCyan else TextPrimary,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Offline Models Setup Card
                SectionCard(title = "النماذج المحلية (تحميل مرة واحدة أوفلاين)", icon = Icons.Rounded.Download) {
                    VoskModelRow(
                        state = voskState,
                        onDownload = onDownloadVosk
                    )
                    HorizontalDivider(color = BorderSubtle.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 8.dp))
                    TranslationModelRow(
                        state = translationState,
                        onDownload = onDownloadTranslation
                    )
                }

                // Permissions & Samsung One UI Battery Wizard
                SectionCard(title = "معالج الصلاحيات وبطارية One UI", icon = Icons.Rounded.Layers) {
                    PermissionStepRow(
                        icon = Icons.Rounded.Layers,
                        title = "1. العرض فوق التطبيقات",
                        subtitle = "لإظهار شريط الترجمة فوق جوجل كروم",
                        granted = permissions.overlayGranted,
                        buttonLabel = "تفعيل",
                        onClick = onRequestOverlayPermission
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    PermissionStepRow(
                        icon = Icons.Rounded.Mic,
                        title = "2. صلاحية الصوت (Record Audio)",
                        subtitle = "مطلوبة للصوت الداخلي ووضع الميكروفون",
                        granted = permissions.recordAudioGranted,
                        buttonLabel = "منح",
                        onClick = onRequestAudioPermission
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    PermissionStepRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "3. الإشعارات الدائمة",
                        subtitle = "لأزرار القفل والإيقاف المؤقت بالشريط العلوي",
                        granted = permissions.notificationsGranted,
                        buttonLabel = "منح",
                        onClick = onRequestNotificationPermission
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    PermissionStepRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "4. استثناء البطارية (Unrestricted)",
                        subtitle = "يمنع نظام Samsung One UI من إغلاق الترجمة وسط الفيلم",
                        granted = permissions.batteryUnrestricted,
                        buttonLabel = "استثناء",
                        onClick = onRequestBatteryExemption
                    )
                }

                // Audio Source Toggle Card
                SectionCard(title = "مصدر التقاط الصوت", icon = Icons.Rounded.GraphicEq) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AudioSourceMode.entries.forEach { mode ->
                            val selected = settings.audioSourceMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onAudioSourceChanged(mode) },
                                enabled = !serviceState.isRunning,
                                modifier = Modifier.weight(1f),
                                label = {
                                    Text(
                                        text = if (mode == AudioSourceMode.INTERNAL_AUDIO) "داخلي (موصى به)" else "الميكروفون (DRM)",
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = AccentCyan
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = !serviceState.isRunning,
                                    selected = selected,
                                    borderColor = BorderSubtle,
                                    selectedBorderColor = AccentCyan
                                )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (serviceState.isRunning) {
                            "أوقف الخدمة مؤقتاً لتبديل مصدر الصوت (بسبب قيود Android 14+)."
                        } else if (settings.audioSourceMode == AudioSourceMode.INTERNAL_AUDIO) {
                            "يلتقط صوت الفيديو مباشرة بدون أي ضوضاء خارجية عبر MediaProjection."
                        } else {
                            "خيار بديل في حال كان الموقع يمنع التقاط الصوت الداخلي بسبب حماية DRM."
                        },
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }

                // Customization & Landscape Position Card
                SectionCard(title = "تخصيص الشريط والوضع الأفقي", icon = Icons.Rounded.Tune) {
                    // Live preview box
                    SubtitlePreviewBox(settings = settings)
                    Spacer(modifier = Modifier.height(14.dp))

                    // Display mode switch
                    Text(
                        text = "وضع العرض",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DisplayMode.entries.forEach { mode ->
                            val selected = settings.displayMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onDisplayModeChanged(mode) },
                                modifier = Modifier.weight(1f),
                                label = {
                                    Text(
                                        text = mode.labelAr,
                                        fontSize = 12.sp,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = AccentCyan
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = BorderSubtle,
                                    selectedBorderColor = AccentCyan
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Translation response speed (Low-Latency Mode)
                    Text(
                        text = "سرعة استجابة الترجمة",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LatencyMode.entries.forEach { mode ->
                            val selected = settings.latencyMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onLatencyModeChanged(mode) },
                                modifier = Modifier.weight(1f),
                                label = {
                                    Text(
                                        text = mode.labelAr,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AccentCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = AccentCyan
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = BorderSubtle,
                                    selectedBorderColor = AccentCyan
                                )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = settings.latencyMode.descriptionAr,
                        color = TextSecondary,
                        fontSize = 11.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    LabeledSlider(
                        label = "حجم الخط",
                        valueText = "${settings.fontSizeSp.roundToInt()} sp",
                        value = settings.fontSizeSp,
                        range = 13f..30f,
                        onValueChange = onFontSizeChanged
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    LabeledSlider(
                        label = "شفافية الخلفية السوداء",
                        valueText = "${(settings.bgOpacity * 100).roundToInt()}%",
                        value = settings.bgOpacity,
                        range = 0.20f..0.95f,
                        onValueChange = onBgOpacityChanged
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    LabeledSlider(
                        label = "ارتفاع الشريط في الوضع الأفقي",
                        valueText = "${settings.landscapeBottomOffsetDp} dp",
                        value = settings.landscapeBottomOffsetDp.toFloat(),
                        range = 16f..180f,
                        onValueChange = { onLandscapeOffsetChanged(it.roundToInt()) }
                    )
                    Text(
                        text = "الافتراضي 84dp لعدم تغطية شريط التقديم وأزرار التشغيل في جوجل كروم.",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "قفل الشريط / تمرير اللمس",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "يسمح بالضغط فوق الترجمة للتحكم بالفيديو، ويُفتح القفل من الإشعار.",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = settings.clickThroughLocked,
                            onCheckedChange = onClickThroughSwitchChanged,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF04262E),
                                checkedTrackColor = AccentCyan
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = onResetPositionsClicked,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, BorderSubtle)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "إعادة ضبط الموضع للوسط",
                            color = TextPrimary,
                            fontSize = 13.sp
                        )
                    }
                }

                // Footer tip for Galaxy A53 5G
                Text(
                    text = "نصيحة لـ Samsung Galaxy A53: اسحب الشريط بحرية في الوضع الرأسي أو الأفقي قبل قفل اللمس؛ التطبيق يحفظ موضع كل اتجاه بشكل منفصل ويتكيّف تلقائياً مع ثقب الكاميرا وشريط الإيماءات.",
                    color = TextSecondary.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String? = null,
    icon: ImageVector? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (title != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.45f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun AlertBanner(
    message: String,
    color: Color,
    onDismiss: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Warning,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = message,
            color = TextPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        if (onDismiss != null) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "إغلاق",
                    tint = TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun VoskModelRow(
    state: ModelDownloadState,
    onDownload: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = if (state is ModelDownloadState.Ready) SuccessGreen else AccentCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "نموذج الصوت الإنجليزي (Vosk Small)",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = when (state) {
                            is ModelDownloadState.Ready -> "جاهز ويعمل أوفلاين بالكامل"
                            is ModelDownloadState.Downloading -> {
                                String.format(
                                    Locale.US,
                                    "جارٍ التحميل: %.1f / %.1f MB (%.0f%%)",
                                    state.downloadedMb,
                                    state.totalMb,
                                    state.progress * 100f
                                )
                            }
                            is ModelDownloadState.Extracting -> "جارٍ فك الضغط والتحقق..."
                            is ModelDownloadState.Error -> state.message
                            ModelDownloadState.NotDownloaded -> "حجم التحميل ~40MB (لمرة واحدة فقط)"
                        },
                        color = if (state is ModelDownloadState.Error) DangerRed else TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            when (state) {
                is ModelDownloadState.Ready -> {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "جاهز",
                        tint = SuccessGreen,
                        modifier = Modifier.size(24.dp)
                    )
                }
                is ModelDownloadState.Downloading, is ModelDownloadState.Extracting -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = AccentCyan
                    )
                }
                else -> {
                    TextButton(onClick = onDownload) {
                        Text(
                            text = if (state is ModelDownloadState.Error) "إعادة" else "تحميل",
                            color = AccentCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (state is ModelDownloadState.Downloading) {
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = AccentCyan,
                trackColor = CardSurfaceVariant
            )
        } else if (state is ModelDownloadState.Extracting) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = SuccessGreen,
                trackColor = CardSurfaceVariant
            )
        }
    }
}

@Composable
private fun TranslationModelRow(
    state: TranslationModelState,
    onDownload: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = Icons.Rounded.Translate,
                contentDescription = null,
                tint = if (state is TranslationModelState.Ready) SuccessGreen else AccentCyan,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "حزمة الترجمة الفورية (ML Kit EN → AR)",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = when (state) {
                        TranslationModelState.Ready -> "جاهزة وتعمل بدون إنترنت"
                        TranslationModelState.Checking -> "جارٍ فحص وجود الحزمة..."
                        TranslationModelState.Downloading -> "جارٍ تحميل الحزمة من ML Kit..."
                        is TranslationModelState.Error -> state.message
                        TranslationModelState.NotDownloaded -> "تُحمَّل لمرة واحدة للعمل أوفلاين"
                    },
                    color = if (state is TranslationModelState.Error) DangerRed else TextSecondary,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        when (state) {
            TranslationModelState.Ready -> {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "جاهز",
                    tint = SuccessGreen,
                    modifier = Modifier.size(24.dp)
                )
            }
            TranslationModelState.Checking, TranslationModelState.Downloading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = AccentCyan
                )
            }
            else -> {
                TextButton(onClick = onDownload) {
                    Text(
                        text = if (state is TranslationModelState.Error) "إعادة" else "تحميل",
                        color = AccentCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionStepRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurfaceVariant.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (granted) SuccessGreen else AccentCyan,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 11.sp
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (granted) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "مفعّل",
                tint = SuccessGreen,
                modifier = Modifier.size(22.dp)
            )
        } else {
            OutlinedButton(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.7f)),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(text = buttonLabel, color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SubtitlePreviewBox(settings: SubtitleSettings) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF283040))
            .padding(horizontal = 14.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(if (settings.displayMode == DisplayMode.BILINGUAL) 0.94f else 0.90f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = settings.bgOpacity))
                .border(
                    width = if (settings.clickThroughLocked) 0.dp else 1.dp,
                    color = if (settings.clickThroughLocked) Color.Transparent else AccentCyan.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (settings.displayMode == DisplayMode.BILINGUAL) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = "We need to leave before sunrise.",
                        color = Color(0xFFE5E7EB),
                        fontSize = (settings.fontSizeSp * 0.76f).coerceIn(11f, 22f).sp,
                        maxLines = 2,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
            }
            Text(
                text = "علينا أن نغادر قبل شروق الشمس.",
                color = Color.White,
                fontSize = settings.fontSizeSp.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = valueText, color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = AccentCyan,
                activeTrackColor = AccentCyan,
                inactiveTrackColor = CardSurfaceVariant
            )
        )
    }
}
