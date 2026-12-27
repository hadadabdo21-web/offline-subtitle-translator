package com.offline.subtitletranslator.data

enum class DisplayMode(val labelAr: String) {
    ARABIC_ONLY("عربي فقط"),
    BILINGUAL("مزدوج (EN + AR)")
}

enum class AudioSourceMode(val labelAr: String) {
    INTERNAL_AUDIO("الصوت الداخلي للجهاز"),
    MICROPHONE("الميكروفون (لمواقع DRM)")
}

data class SubtitleSettings(
    val displayMode: DisplayMode = DisplayMode.ARABIC_ONLY,
    val audioSourceMode: AudioSourceMode = AudioSourceMode.INTERNAL_AUDIO,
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
