package com.offline.subtitletranslator.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.offline.subtitletranslator.data.DisplayMode
import com.offline.subtitletranslator.data.SubtitleSettings
import kotlin.math.abs
import kotlin.math.roundToInt

class SubtitleOverlayView(
    context: Context,
    private val onDragMoved: (deltaX: Int, deltaY: Int) -> Unit,
    private val onDragFinished: () -> Unit
) : LinearLayout(context) {

    private val backgroundDrawable = GradientDrawable().apply {
        cornerRadius = dp(12f)
        setColor(Color.argb(200, 0, 0, 0))
    }

    private val statusBadgeView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(Color.parseColor("#FBBF24"))
        gravity = Gravity.CENTER
        visibility = View.GONE
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(0, 0, 0, dp(2f).toInt())
    }

    private val englishTextView = TextView(context).apply {
        setTextColor(Color.parseColor("#E5E7EB"))
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        textDirection = View.TEXT_DIRECTION_LTR
        maxLines = 2
        setLineSpacing(dp(1.5f), 1.0f)
        setShadowLayer(4f, 0f, 2f, Color.argb(220, 0, 0, 0))
        visibility = View.GONE
        setPadding(0, 0, 0, dp(2f).toInt())
    }

    private val arabicTextView = TextView(context).apply {
        setTextColor(Color.WHITE)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textDirection = View.TEXT_DIRECTION_RTL
        maxLines = 2
        setLineSpacing(dp(2f), 1.05f)
        setShadowLayer(5f, 0f, 2f, Color.argb(235, 0, 0, 0))
    }

    private var isLocked = false
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var moved = false
    private val touchSlopPx = dp(4f)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = backgroundDrawable
        val padH = dp(16f).toInt()
        val padV = dp(10f).toInt()
        setPadding(padH, padV, padH, padV)

        addView(statusBadgeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(englishTextView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(arabicTextView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Default waiting cue
        arabicTextView.text = "جاهز للاستماع إلى صوت الفيديو..."
    }

    fun applySettings(settings: SubtitleSettings) {
        isLocked = settings.clickThroughLocked

        val alpha = (settings.bgOpacity.coerceIn(0.2f, 0.95f) * 255f).roundToInt()
        backgroundDrawable.setColor(Color.argb(alpha, 5, 7, 11))
        if (isLocked) {
            backgroundDrawable.setStroke(0, Color.TRANSPARENT)
        } else {
            backgroundDrawable.setStroke(dp(1f).toInt(), Color.argb(70, 34, 211, 238))
        }

        val arSize = settings.fontSizeSp.coerceIn(13f, 30f)
        val enSize = (arSize * 0.76f).coerceIn(11f, 22f)
        arabicTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, arSize)
        englishTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, enSize)

        englishTextView.visibility = when (settings.displayMode) {
            DisplayMode.ARABIC_ONLY -> View.GONE
            DisplayMode.BILINGUAL -> if (englishTextView.text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    fun updateSubtitles(
        english: String,
        arabic: String,
        displayMode: DisplayMode,
        isPaused: Boolean,
        drmWarning: Boolean
    ) {
        val statusMsg = when {
            isPaused -> "متوقف مؤقتاً"
            drmWarning -> "صمت مطوّل — جرّب وضع الميكروفون لمواقع DRM"
            else -> ""
        }
        if (statusMsg.isNotEmpty()) {
            statusBadgeView.text = statusMsg
            statusBadgeView.visibility = View.VISIBLE
        } else {
            statusBadgeView.visibility = View.GONE
        }

        val trimmedEn = keepTailWords(english, maxWords = 18)
        val trimmedAr = keepTailWords(arabic, maxWords = 18)

        if (englishTextView.text?.toString() != trimmedEn) {
            englishTextView.text = trimmedEn
        }
        val desiredEnVis = if (displayMode == DisplayMode.BILINGUAL && trimmedEn.isNotEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }
        if (englishTextView.visibility != desiredEnVis) {
            englishTextView.visibility = desiredEnVis
        }

        val desiredArabic = when {
            trimmedAr.isNotEmpty() -> trimmedAr
            trimmedEn.isNotEmpty() && displayMode == DisplayMode.ARABIC_ONLY -> "جارٍ الترجمة..."
            isPaused -> "الترجمة متوقفة مؤقتاً"
            else -> "جاهز للاستماع..."
        }
        if (arabicTextView.text?.toString() != desiredArabic) {
            arabicTextView.text = desiredArabic
        }

        // Extra safety ellipsize for extreme word lengths
        arabicTextView.ellipsize = TextUtils.TruncateAt.START
        englishTextView.ellipsize = TextUtils.TruncateAt.START
    }

    /**
     * Keeps the most recent words so live subtitles never cut off newly spoken dialogue.
     */
    private fun keepTailWords(text: String, maxWords: Int): String {
        val clean = text.replace('\n', ' ').trim()
        if (clean.isEmpty()) return ""
        val words = clean.split(Regex("\\s+"))
        return if (words.size > maxWords) {
            words.takeLast(maxWords).joinToString(" ")
        } else {
            clean
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isLocked) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastRawX = event.rawX
                lastRawY = event.rawY
                moved = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - lastRawX).roundToInt()
                val dy = (event.rawY - lastRawY).roundToInt()
                if (moved || abs(dx) >= touchSlopPx || abs(dy) >= touchSlopPx) {
                    moved = true
                    onDragMoved(dx, dy)
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (moved) {
                    onDragFinished()
                }
                moved = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dp(value: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            resources.displayMetrics
        )
    }
}
