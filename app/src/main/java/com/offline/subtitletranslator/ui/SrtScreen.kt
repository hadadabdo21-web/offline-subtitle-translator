package com.offline.subtitletranslator.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.UploadFile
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.offline.subtitletranslator.srt.InstalledWhisperModel
import com.offline.subtitletranslator.srt.MovieLanguage
import com.offline.subtitletranslator.srt.OfflineSrtSettings
import com.offline.subtitletranslator.srt.ResumeCheckpointInfo
import com.offline.subtitletranslator.srt.SelectedMediaInfo
import com.offline.subtitletranslator.srt.SrtJobPhase
import com.offline.subtitletranslator.srt.SrtJobState
import com.offline.subtitletranslator.srt.SrtParserAndStitcher
import com.offline.subtitletranslator.srt.WhisperDownloadState
import com.offline.subtitletranslator.srt.WhisperModelManager
import com.offline.subtitletranslator.srt.WhisperModelPreset
import com.offline.subtitletranslator.ui.theme.AccentCyan
import com.offline.subtitletranslator.ui.theme.BorderSubtle
import com.offline.subtitletranslator.ui.theme.CardSurface
import com.offline.subtitletranslator.ui.theme.CardSurfaceVariant
import com.offline.subtitletranslator.ui.theme.DangerRed
import com.offline.subtitletranslator.ui.theme.SuccessGreen
import com.offline.subtitletranslator.ui.theme.TextPrimary
import com.offline.subtitletranslator.ui.theme.TextSecondary
import com.offline.subtitletranslator.ui.theme.WarningAmber
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SrtScreen(
    settings: OfflineSrtSettings,
    jobState: SrtJobState,
    installedModels: List<InstalledWhisperModel>,
    modelOpState: WhisperDownloadState,
    mlKitReady: Boolean,
    selectedMedia: SelectedMediaInfo?,
    isInspectingMedia: Boolean,
    resumeInfo: ResumeCheckpointInfo?,
    uiNotice: String?,
    onImportModelClicked: () -> Unit,
    onDownloadPreset: (WhisperModelPreset) -> Unit,
    onCancelModelOp: () -> Unit,
    onSelectActiveModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onPickMediaClicked: () -> Unit,
    onAudioTrackSelected: (Int) -> Unit,
    onLanguageSelected: (MovieLanguage) -> Unit,
    onChunkSecondsChanged: (Int) -> Unit,
    onStartExtraction: (Boolean) -> Unit,
    onCancelExtraction: () -> Unit,
    onSaveSrtClicked: () -> Unit,
    onShareSrtClicked: () -> Unit,
    onDismissNotice: () -> Unit,
    onDismissModelError: () -> Unit,
    onDismissError: () -> Unit
) {
    val hasInstalledModel = installedModels.isNotEmpty()
    val modelBusy = modelOpState is WhisperDownloadState.Downloading || modelOpState is WhisperDownloadState.Importing
    val readyToRun = selectedMedia != null && hasInstalledModel && mlKitReady

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Banners
            uiNotice?.let { msg ->
                SrtBanner(message = msg, color = AccentCyan, onDismiss = onDismissNotice)
            }
            if (modelOpState is WhisperDownloadState.Error) {
                SrtBanner(message = modelOpState.message, color = DangerRed, onDismiss = onDismissModelError)
            }
            jobState.errorMessage?.let { err ->
                SrtBanner(message = err, color = DangerRed, onDismiss = onDismissError)
            }

            // 1. Offline Badge & Local ML Kit Check
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SuccessGreen.copy(alpha = 0.10f))
                    .border(1.dp, SuccessGreen.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (mlKitReady) Icons.Rounded.CheckCircle else Icons.Rounded.Translate,
                    contentDescription = null,
                    tint = if (mlKitReady) SuccessGreen else WarningAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (mlKitReady) {
                        "يعمل أوفلاين 100% محلياً (whisper.cpp + ML Kit EN → AR) بدون أي مفتاح API."
                    } else {
                        "ملاحظة: حمّل حزمة ML Kit (EN → AR) لمرة واحدة من تبويب «ترجمة لايف» لتفعيل الترجمة للعربي."
                    },
                    color = TextPrimary,
                    fontSize = 11.5.sp
                )
            }

            // 2. Local Whisper Model Management Card (Manual import + Optional 1-time download)
            SrtCard(title = "ملف الموديل المحلي (whisper.cpp)", icon = Icons.Rounded.Memory) {
                // Manual import button (prominent)
                Button(
                    onClick = onImportModelClicked,
                    enabled = !modelBusy && !jobState.isRunning,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CardSurfaceVariant,
                        contentColor = TextPrimary
                    ),
                    border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f))
                ) {
                    Icon(Icons.Rounded.UploadFile, null, tint = AccentCyan, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "اختر ملف الموديل (.bin) من الهاتف",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Active model download / import progress
                when (modelOpState) {
                    is WhisperDownloadState.Downloading -> {
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CardSurfaceVariant.copy(alpha = 0.6f))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "جارٍ تحميل ${modelOpState.fileName}",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                TextButton(onClick = onCancelModelOp) {
                                    Text("إلغاء", color = DangerRed, fontSize = 12.sp)
                                }
                            }
                            LinearProgressIndicator(
                                progress = { modelOpState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                                color = AccentCyan,
                                trackColor = BorderSubtle
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.1f / %.1f MB (%.0f%%)",
                                    modelOpState.downloadedMb,
                                    modelOpState.totalMb,
                                    modelOpState.progress * 100f
                                ),
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }

                    is WhisperDownloadState.Importing -> {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentCyan)
                            Text("جارٍ نسخ وفحص ${modelOpState.fileName}...", color = TextSecondary, fontSize = 12.sp)
                        }
                    }

                    else -> Unit
                }

                // Installed models list with active radio & delete button
                if (installedModels.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("الموديلات المثبّتة محلياً:", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        installedModels.forEach { model ->
                            val isSelected = settings.activeModelFileName == model.fileName ||
                                (settings.activeModelFileName.isBlank() && model == installedModels.first())
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) AccentCyan.copy(alpha = 0.12f) else CardSurfaceVariant.copy(alpha = 0.55f))
                                    .border(
                                        1.dp,
                                        if (isSelected) AccentCyan.copy(alpha = 0.55f) else BorderSubtle,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { onSelectActiveModel(model.fileName) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onSelectActiveModel(model.fileName) },
                                    colors = RadioButtonDefaults.colors(selectedColor = AccentCyan)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text(
                                            text = model.fileName,
                                            color = TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    Text(
                                        text = "موجود • ${formatFileSize(model.sizeBytes)}",
                                        color = SuccessGreen,
                                        fontSize = 11.sp
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteModel(model.fileName) },
                                    enabled = !jobState.isRunning && !modelBusy
                                ) {
                                    Icon(Icons.Rounded.Delete, "حذف", tint = DangerRed.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }

                // Optional 1-time download presets from official Hugging Face repo
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = BorderSubtle.copy(alpha = 0.6f))
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "أو التحميل الاختياري لمرة واحدة (huggingface.co):",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WhisperModelManager.PRESETS.forEach { preset ->
                        val installed = installedModels.any { it.fileName == preset.fileName }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CardSurfaceVariant.copy(alpha = 0.5f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${preset.titleAr} (${preset.approxSizeLabel})",
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = preset.fileName,
                                        color = TextSecondary,
                                        fontSize = 10.5.sp
                                    )
                                }
                            }
                            if (installed) {
                                Icon(Icons.Rounded.CheckCircle, "مثبّت", tint = SuccessGreen, modifier = Modifier.size(22.dp))
                            } else {
                                OutlinedButton(
                                    onClick = { onDownloadPreset(preset) },
                                    enabled = !modelBusy && !jobState.isRunning,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f))
                                ) {
                                    Icon(Icons.Rounded.Download, null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("تحميل", color = AccentCyan, fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Movie / Audio Picker Card
            SrtCard(title = "اختيار الفيلم أو ملف الصوت", icon = Icons.Rounded.Movie) {
                Button(
                    onClick = onPickMediaClicked,
                    enabled = !jobState.isRunning && !isInspectingMedia,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CardSurfaceVariant,
                        contentColor = TextPrimary
                    ),
                    border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.5f))
                ) {
                    if (isInspectingMedia) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentCyan)
                    } else {
                        Icon(imageVector = Icons.Rounded.FolderOpen, contentDescription = null, tint = AccentCyan)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (selectedMedia == null) "اختيار فيديو أو صوت من الهاتف" else "تغيير الملف",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Text(
                    text = "يدعم: mp4, mkv, mov, webm, m4v, mp3, m4a, wav",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )

                if (selectedMedia != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardSurfaceVariant.copy(alpha = 0.7f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = selectedMedia.displayName,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "الحجم: ${formatFileSize(selectedMedia.sizeBytes)} • المدة: ${
                                if (selectedMedia.durationMs > 0) SrtParserAndStitcher.formatDurationReadable(selectedMedia.durationMs) else "غير معروفة"
                            } • المسارات الصوتية: ${selectedMedia.audioTracks.size}",
                            color = TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }

                    if (selectedMedia.audioTracks.size > 1) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Audiotrack, null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("اختر المسار الصوتي:", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            selectedMedia.audioTracks.forEach { track ->
                                val selected = track.trackIndex == selectedMedia.selectedTrackIndex
                                FilterChip(
                                    selected = selected,
                                    onClick = { onAudioTrackSelected(track.trackIndex) },
                                    label = { Text(track.label, fontSize = 11.5.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AccentCyan.copy(alpha = 0.22f),
                                        selectedLabelColor = AccentCyan
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("لغة الفيلم الأصلية:", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MovieLanguage.entries.forEach { lang ->
                        val selected = settings.lastLanguage == lang
                        FilterChip(
                            selected = selected,
                            onClick = { onLanguageSelected(lang) },
                            label = { Text(lang.labelAr, fontSize = 12.sp) },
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

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("مدة كل جزء صوتي (Chunk)", color = TextPrimary, fontSize = 12.5.sp)
                    Text("${settings.chunkSeconds} ثانية (تداخل 2ث)", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = settings.chunkSeconds.toFloat(),
                    onValueChange = { onChunkSecondsChanged(it.roundToInt()) },
                    valueRange = 60f..120f,
                    steps = 5,
                    enabled = !jobState.isRunning,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan,
                        inactiveTrackColor = CardSurfaceVariant
                    )
                )
            }

            // 4. Extraction Control & Progress Card
            SrtCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = jobState.statusText,
                        color = if (jobState.phase == SrtJobPhase.COMPLETED) SuccessGreen else TextSecondary,
                        fontSize = 13.sp
                    )

                    if (jobState.isRunning) {
                        LinearProgressIndicator(
                            progress = { jobState.overallProgress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape),
                            color = AccentCyan,
                            trackColor = CardSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (jobState.totalChunks > 0) "الجزء ${jobState.currentChunk} من ${jobState.totalChunks}" else "تحضير...",
                                color = TextSecondary,
                                fontSize = 11.5.sp
                            )
                            Text(
                                text = "${(jobState.overallProgress * 100f).roundToInt()}%",
                                color = AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = onCancelExtraction,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.7f))
                        ) {
                            Icon(Icons.Rounded.Close, null, tint = DangerRed, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("إلغاء الاستخراج", color = DangerRed, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        if (resumeInfo != null) {
                            Button(
                                onClick = { onStartExtraction(true) },
                                enabled = readyToRun,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SuccessGreen,
                                    contentColor = Color(0xFF052E22)
                                )
                            ) {
                                Icon(Icons.Rounded.Refresh, null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "استكمال من آخر جزء مكتمل (${resumeInfo.completedChunks}/${resumeInfo.totalChunks})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Button(
                            onClick = { onStartExtraction(false) },
                            enabled = readyToRun,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentCyan,
                                contentColor = Color(0xFF04262E),
                                disabledContainerColor = CardSurfaceVariant,
                                disabledContentColor = TextSecondary
                            )
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (resumeInfo != null) "بدء من جديد (تجاهل التقدم)" else "بدء استخراج SRT بالعربي أوفلاين",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 5. Preview, Save & Share Card
            if (jobState.phase == SrtJobPhase.COMPLETED && jobState.previewCues.isNotEmpty()) {
                SrtCard(
                    title = "معاينة ملف SRT العربي (أول ${jobState.previewCues.size} من ${jobState.totalCues})",
                    icon = Icons.Rounded.Subtitles
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onSaveSrtClicked,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentCyan,
                                contentColor = Color(0xFF04262E)
                            )
                        ) {
                            Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("حفظ ملف SRT", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }

                        OutlinedButton(
                            onClick = onShareSrtClicked,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f))
                        ) {
                            Icon(Icons.Rounded.Share, null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("مشاركة", color = TextPrimary, fontSize = 13.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardSurfaceVariant.copy(alpha = 0.55f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        jobState.previewCues.forEachIndexed { idx, cue ->
                            if (idx > 0) HorizontalDivider(color = BorderSubtle.copy(alpha = 0.6f))
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = "#${cue.index}  ${SrtParserAndStitcher.formatTimestamp(cue.startMs)} --> ${SrtParserAndStitcher.formatTimestamp(cue.endMs)}",
                                        color = AccentCyan,
                                        fontSize = 11.sp
                                    )
                                }
                                Text(
                                    text = cue.text,
                                    color = TextPrimary,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "المعالجة تتم محلياً 100% على معالج الهاتف (arm64-v8a) بدون رفع الصوت لأي خادم، وتُحفظ نتائج كل جزء تلقائياً للاستكمال في أي وقت.",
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

@Composable
private fun SrtCard(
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
private fun SrtBanner(
    message: String,
    color: Color,
    onDismiss: () -> Unit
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
        Icon(Icons.Rounded.Warning, null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(message, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Rounded.Close, "إغلاق", tint = TextSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "غير معروف"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}
