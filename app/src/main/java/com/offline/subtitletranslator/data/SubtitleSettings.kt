package com.offline.subtitletranslator.data

enum class DisplayMode(val labelAr: String) {
    ARABIC_ONLY("عربي فقط"),
    BILINGUAL("مزدوج (EN + AR)")
}

enum class AudioSourceMode(val labelAr: String) {
    INTERNAL_AUDIO("الصوت الداخلي للجهاز"),
    MICROPHONE("الميكروفون (لمواقع DRM)")
}

enum class LatencyMode(
    val labelAr: String,
    val descriptionAr: String,
    val enablePartials: Boolean,
    val partialThrottleMs: Long,
    val minNewWords: Int
) {
    ULTRA_FAST(
        labelAr = "سريع جداً",
        descriptionAr = "نتائج جزئية فورية كل ~250ms أو كل كلمتين جديدتين (قد تتغير صياغة آخر كلمة أثناء الكلام).",
        enablePartials = true,
        partialThrottleMs = 250L,
        minNewWords = 2
    ),
    BALANCED(
        labelAr = "متوازن",
        descriptionAr = "نتائج جزئية كل ~400ms أو كل 3 كلمات جديدة مع تثبيت الجملة عند انتهائها (الافتراضي).",
        enablePartials = true,
        partialThrottleMs = 400L,
        minNewWords = 3
    ),
    ACCURATE(
        labelAr = "ثابت / دقيق",
        descriptionAr = "ينتظر نهاية الجملة الكاملة قبل الترجمة لثبات ودقة أعلى (مثل الإصدار السابق).",
        enablePartials = false,
        partialThrottleMs = 0L,
        minNewWords = Int.MAX_VALUE
    )
}

data class SubtitleSettings(
    val displayMode: DisplayMode = DisplayMode.ARABIC_ONLY,
    val audioSourceMode: AudioSourceMode = AudioSourceMode.INTERNAL_AUDIO,
    val latencyMode: LatencyMode = LatencyMode.BALANCED,
    val fontSizeSp: Float = 18f,
    val bgOpacity: Float = 0.78f,
    val landscapeBottomOffsetDp: Int = 84,
    val portraitBottomOffsetDp: Int = 110,
    val landscapeWidthFraction: Float = 0.78f,
    val clickThroughLocked: Boolean = false,
    val portraitX: Int = 0,
    val portraitY: Int = 0,
    val portraitHasCustomPos: Boolean = false,
    val landscapeX: Int = 0,
    val landscapeY: Int = 0,
    val landscapeHasCustomPos: Boolean = false
)
