package com.offline.subtitletranslator.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offline.subtitletranslator.srt.MovieLanguage
import com.offline.subtitletranslator.srt.ResumeCheckpointInfo
import com.offline.subtitletranslator.srt.SelectedMediaInfo
import com.offline.subtitletranslator.srt.SrtApiConfig
import com.offline.subtitletranslator.srt.SrtJobPhase
import com.offline.subtitletranslator.srt.SrtJobState
import com.offline.subtitletranslator.srt.SrtParserAndStitcher
import com.offline.subtitletranslator.srt.SrtProviderType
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

private enum class ModelPickerTarget {
    OPENAI_TRANSCRIPTION,
    OPENAI_TRANSLATION,
    GEMINI
}

@Composable
fun SrtScreen(
    config: SrtApiConfig,
    jobState: SrtJobState,
    selectedMedia: SelectedMediaInfo?,
    isInspectingMedia: Boolean,
    resumeInfo: ResumeCheckpointInfo?,
    availableModels: List<String>,
    isFetchingModels: Boolean,
    connectionStatus: String?,
    uiNotice: String?,
    onPickMediaClicked: () -> Unit,
    onAudioTrackSelected: (Int) -> Unit,
    onLanguageSelected: (MovieLanguage) -> Unit,
    onChunkMinutesChanged: (Int) -> Unit,
    onProviderTypeSelected: (SrtProviderType) -> Unit,
    onSaveOpenAiSettings: (String, String, String, String) -> Unit,
    onSaveGeminiSettings: (String, String) -> Unit,
    onTestConnection: (SrtProviderType, String, String) -> Unit,
    onStartExtraction: (Boolean) -> Unit,
    onCancelExtraction: () -> Unit,
    onSaveSrtClicked: () -> Unit,
    onShareSrtClicked: () -> Unit,
    onDismissNotice: () -> Unit,
    onDismissError: () -> Unit
) {
    var apiSectionExpanded by remember { mutableStateOf(!config.isReadyForExtraction) }
    var openAiBaseUrl by remember(config.openAiBaseUrl) { mutableStateOf(config.openAiBaseUrl) }
    var openAiKey by remember(config.openAiApiKey) { mutableStateOf(config.openAiApiKey) }
    var openAiTransModel by remember(config.openAiTranscriptionModel) {
        mutableStateOf(config.openAiTranscriptionModel)
    }
    var openAiTranslateModel by remember(config.openAiTranslationModel) {
        mutableStateOf(config.openAiTranslationModel)
    }
    var geminiKey by remember(config.geminiApiKey) { mutableStateOf(config.geminiApiKey) }
    var geminiModel by remember(config.geminiModel) { mutableStateOf(config.geminiModel) }
    var showApiKey by remember { mutableStateOf(false) }
    var modelPickerTarget by remember { mutableStateOf<ModelPickerTarget?>(null) }

    LaunchedEffect(config.isReadyForExtraction) {
        if (!config.isReadyForExtraction) apiSectionExpanded = true
    }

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
            jobState.errorMessage?.let { err ->
                SrtBanner(message = err, color = DangerRed, onDismiss = onDismissError)
            }

            // 1. API Provider Settings Card
            SrtCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { apiSectionExpanded = !apiSectionExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "إعدادات مزوّد الـ API",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (config.isReadyForExtraction) {
                                    "مجهّز (${config.providerType.labelAr}) • مشفّر محلياً"
                                } else {
                                    "أدخل مفتاح API الخاص بك للبدء"
                                },
                                color = if (config.isReadyForExtraction) SuccessGreen else WarningAmber,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Icon(
                        imageVector = if (apiSectionExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary
                    )
                }

                AnimatedVisibility(visible = apiSectionExpanded) {
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SrtProviderType.entries.forEach { type ->
                                val selected = config.providerType == type
                                FilterChip(
                                    selected = selected,
                                    onClick = { onProviderTypeSelected(type) },
                                    modifier = Modifier.weight(1f),
                                    label = {
                                        Text(
                                            text = type.labelAr,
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

                        if (config.providerType == SrtProviderType.OPENAI_COMPATIBLE) {
                            LtrTextField(
                                value = openAiBaseUrl,
                                onValueChange = { openAiBaseUrl = it },
                                label = "Base URL",
                                placeholder = "https://api.groq.com/openai/v1"
                            )
                            LtrTextField(
                                value = openAiKey,
                                onValueChange = { openAiKey = it },
                                label = "API Key",
                                placeholder = "أدخل مفتاح OpenAI أو Groq",
                                isSecret = !showApiKey,
                                trailing = {
                                    IconButton(onClick = { showApiKey = !showApiKey }) {
                                        Icon(
                                            imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = null,
                                            tint = TextSecondary
                                        )
                                    }
                                }
                            )
                            LtrTextField(
                                value = openAiTransModel,
                                onValueChange = { openAiTransModel = it },
                                label = "Transcription Model",
                                placeholder = "اضغط جلب الموديلات لاختيار موديل تفريغ صوتي",
                                trailing = if (availableModels.isNotEmpty()) {
                                    {
                                        TextButton(onClick = { modelPickerTarget = ModelPickerTarget.OPENAI_TRANSCRIPTION }) {
                                            Text("اختر", color = AccentCyan, fontSize = 12.sp)
                                        }
                                    }
                                } else null
                            )
                            LtrTextField(
                                value = openAiTranslateModel,
                                onValueChange = { openAiTranslateModel = it },
                                label = "Translation Model",
                                placeholder = "اضغط جلب الموديلات لاختيار موديل ترجمة",
                                trailing = if (availableModels.isNotEmpty()) {
                                    {
                                        TextButton(onClick = { modelPickerTarget = ModelPickerTarget.OPENAI_TRANSLATION }) {
                                            Text("اختر", color = AccentCyan, fontSize = 12.sp)
                                        }
                                    }
                                } else null
                            )
                        } else {
                            LtrTextField(
                                value = geminiKey,
                                onValueChange = { geminiKey = it },
                                label = "Gemini API Key",
                                placeholder = "أدخل مفتاح Google AI Studio",
                                isSecret = !showApiKey,
                                trailing = {
                                    IconButton(onClick = { showApiKey = !showApiKey }) {
                                        Icon(
                                            imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = null,
                                            tint = TextSecondary
                                        )
                                    }
                                }
                            )
                            LtrTextField(
                                value = geminiModel,
                                onValueChange = { geminiModel = it },
                                label = "Model Name",
                                placeholder = "اضغط جلب الموديلات لاختيار موديل يدعم الصوت",
                                trailing = if (availableModels.isNotEmpty()) {
                                    {
                                        TextButton(onClick = { modelPickerTarget = ModelPickerTarget.GEMINI }) {
                                            Text("اختر", color = AccentCyan, fontSize = 12.sp)
                                        }
                                    }
                                } else null
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val key = if (config.providerType == SrtProviderType.OPENAI_COMPATIBLE) openAiKey else geminiKey
                                    onTestConnection(config.providerType, openAiBaseUrl, key)
                                },
                                enabled = !isFetchingModels,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f))
                            ) {
                                if (isFetchingModels) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = AccentCyan
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudDone,
                                        contentDescription = null,
                                        tint = AccentCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("اختبار / جلب الموديلات", color = AccentCyan, fontSize = 11.5.sp)
                            }

                            Button(
                                onClick = {
                                    if (config.providerType == SrtProviderType.OPENAI_COMPATIBLE) {
                                        onSaveOpenAiSettings(openAiBaseUrl, openAiKey, openAiTransModel, openAiTranslateModel)
                                    } else {
                                        onSaveGeminiSettings(geminiKey, geminiModel)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentCyan,
                                    contentColor = Color(0xFF04262E)
                                )
                            ) {
                                Text("حفظ", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }

                        connectionStatus?.let { status ->
                            Text(
                                text = status,
                                color = if (status.contains("✓")) SuccessGreen else WarningAmber,
                                fontSize = 11.5.sp
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = SuccessGreen,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "يُحفظ المفتاح مشفراً محلياً عبر Android Keystore (AES-256) ولا يُشارك أو يُسجّل في الـ Logs.",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            // 2. Movie / Audio Picker Card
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
                        val selected = config.lastLanguage == lang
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
                    Text("${config.chunkMinutes} دقائق (تداخل 2 ثانية)", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = config.chunkMinutes.toFloat(),
                    onValueChange = { onChunkMinutesChanged(it.roundToInt()) },
                    valueRange = 2f..10f,
                    steps = 7,
                    enabled = !jobState.isRunning,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan,
                        inactiveTrackColor = CardSurfaceVariant
                    )
                )
            }

            // 3. Extraction Control & Progress Card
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
                                text = if (jobState.totalChunks > 0) "الجزء ${jobState.currentChunk} من ${jobState.totalChunks}" else "تحضير الصوت...",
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
                                enabled = selectedMedia != null && config.isReadyForExtraction,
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
                            enabled = selectedMedia != null && config.isReadyForExtraction,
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
                                text = if (resumeInfo != null) "بدء من جديد (تجاهل التقدم)" else "بدء استخراج ترجمة SRT بالعربي",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 4. Preview, Save & Share Card
            if (jobState.phase == SrtJobPhase.COMPLETED && jobState.previewCues.isNotEmpty()) {
                SrtCard(title = "معاينة ملف SRT العربي (أول ${jobState.previewCues.size} من ${jobState.totalCues})", icon = Icons.Rounded.Subtitles) {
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
                            Text("مشاركة الملف", color = TextPrimary, fontSize = 13.sp)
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
                text = "يعمل استخراج SRT في الخلفية (dataSync) مع حفظ نتيجة كل جزء تلقائياً، ويضغط الصوت إلى AAC 16kHz Mono 40kbps دون تضخيم حجم التطبيق بـ FFmpeg.",
                color = TextSecondary.copy(alpha = 0.85f),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }

    // Dynamic Model Picker Dialog
    modelPickerTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { modelPickerTarget = null },
            containerColor = CardSurface,
            title = {
                Text(
                    text = when (target) {
                        ModelPickerTarget.OPENAI_TRANSCRIPTION -> "اختر موديل التفريغ الصوتي"
                        ModelPickerTarget.OPENAI_TRANSLATION -> "اختر موديل الترجمة"
                        ModelPickerTarget.GEMINI -> "اختر موديل Gemini"
                    },
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(availableModels) { modelId ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CardSurfaceVariant.copy(alpha = 0.6f))
                                .clickable {
                                    when (target) {
                                        ModelPickerTarget.OPENAI_TRANSCRIPTION -> openAiTransModel = modelId
                                        ModelPickerTarget.OPENAI_TRANSLATION -> openAiTranslateModel = modelId
                                        ModelPickerTarget.GEMINI -> geminiModel = modelId
                                    }
                                    modelPickerTarget = null
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    text = modelId,
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (modelId.contains("whisper", true) || modelId.contains("transcribe", true)) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { modelPickerTarget = null }) {
                    Text("إغلاق", color = AccentCyan)
                }
            }
        )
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

@Composable
private fun LtrTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    isSecret: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, fontSize = 12.sp) },
            placeholder = { Text(placeholder, fontSize = 11.5.sp, color = TextSecondary.copy(alpha = 0.7f)) },
            singleLine = true,
            visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon = trailing,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AccentCyan,
                unfocusedBorderColor = BorderSubtle,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                focusedLabelColor = AccentCyan,
                unfocusedLabelColor = TextSecondary
            )
        )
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
