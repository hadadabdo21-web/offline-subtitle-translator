package com.offline.subtitletranslator.service

import android.content.Context
import android.content.res.Resources
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowInsets
import android.view.WindowManager
import com.offline.subtitletranslator.data.SubtitleSettings
import kotlin.math.roundToInt

data class SafeScreenBounds(
    val fullWidth: Int,
    val fullHeight: Int,
    val safeLeft: Int,
    val safeTop: Int,
    val safeRight: Int,
    val safeBottom: Int,
    val isLandscape: Boolean
) {
    val safeWidth: Int get() = (safeRight - safeLeft).coerceAtLeast(1)
    val safeHeight: Int get() = (safeBottom - safeTop).coerceAtLeast(1)
}

data class OverlayPosition(
    val x: Int,
    val y: Int,
    val width: Int
)

object SafeBoundsCalculator {

    fun dpToPx(context: Context, dp: Int): Int {
        return (dp * context.resources.displayMetrics.density).roundToInt()
    }

    fun getSafeScreenBounds(context: Context, windowManager: WindowManager): SafeScreenBounds {
        val edgePaddingPx = dpToPx(context, 8)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds: Rect = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.displayCutout() or WindowInsets.Type.systemBars()
            )
            val fullW = bounds.width()
            val fullH = bounds.height()
            val safeLeft = (insets.left + edgePaddingPx).coerceAtMost(fullW / 4)
            val safeTop = (insets.top + edgePaddingPx).coerceAtMost(fullH / 4)
            val safeRight = (fullW - insets.right - edgePaddingPx).coerceAtLeast(safeLeft + 1)
            val safeBottom = (fullH - insets.bottom - edgePaddingPx).coerceAtLeast(safeTop + 1)

            SafeScreenBounds(
                fullWidth = fullW,
                fullHeight = fullH,
                safeLeft = safeLeft,
                safeTop = safeTop,
                safeRight = safeRight,
                safeBottom = safeBottom,
                isLandscape = fullW > fullH
            )
        } else {
            @Suppress("DEPRECATION")
            val realMetrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(realMetrics)
            val fullW = realMetrics.widthPixels
            val fullH = realMetrics.heightPixels

            var insetLeft = 0
            var insetTop = 0
            var insetRight = 0
            var insetBottom = 0

            val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.cutout
            } else {
                null
            }
            if (cutout != null) {
                insetLeft = maxOf(insetLeft, cutout.safeInsetLeft)
                insetTop = maxOf(insetTop, cutout.safeInsetTop)
                insetRight = maxOf(insetRight, cutout.safeInsetRight)
                insetBottom = maxOf(insetBottom, cutout.safeInsetBottom)
            }

            // Fallback system bar dimensions on API 29
            val statusBarHeight = getSystemDimenPx(context.resources, "status_bar_height")
            val navBarHeight = getSystemDimenPx(context.resources, "navigation_bar_height")
            val isLandscape = fullW > fullH

            if (isLandscape) {
                insetTop = maxOf(insetTop, dpToPx(context, 12))
                // Gesture bar or side nav bar on API 29
                insetBottom = maxOf(insetBottom, dpToPx(context, 16))
            } else {
                insetTop = maxOf(insetTop, statusBarHeight)
                insetBottom = maxOf(insetBottom, navBarHeight)
            }

            val safeLeft = (insetLeft + edgePaddingPx).coerceAtMost(fullW / 4)
            val safeTop = (insetTop + edgePaddingPx).coerceAtMost(fullH / 4)
            val safeRight = (fullW - insetRight - edgePaddingPx).coerceAtLeast(safeLeft + 1)
            val safeBottom = (fullH - insetBottom - edgePaddingPx).coerceAtLeast(safeTop + 1)

            SafeScreenBounds(
                fullWidth = fullW,
                fullHeight = fullH,
                safeLeft = safeLeft,
                safeTop = safeTop,
                safeRight = safeRight,
                safeBottom = safeBottom,
                isLandscape = isLandscape
            )
        }
    }

    private fun getSystemDimenPx(resources: Resources, name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    fun calculateTargetWidth(
        context: Context,
        safeBounds: SafeScreenBounds,
        settings: SubtitleSettings
    ): Int {
        return if (safeBounds.isLandscape) {
            // 75%-80% of safe width for cinematic 2-line readability
            val fraction = settings.landscapeWidthFraction.coerceIn(0.75f, 0.80f)
            (safeBounds.safeWidth * fraction).roundToInt()
                .coerceAtMost(safeBounds.safeWidth)
                .coerceAtLeast(dpToPx(context, 220))
        } else {
            val sideMargin = dpToPx(context, 12)
            (safeBounds.safeWidth - sideMargin * 2)
                .coerceAtLeast(dpToPx(context, 200))
        }
    }

    fun resolveOverlayPosition(
        context: Context,
        safeBounds: SafeScreenBounds,
        settings: SubtitleSettings,
        measuredOverlayHeight: Int
    ): OverlayPosition {
        val width = calculateTargetWidth(context, safeBounds, settings)
        val estimatedHeight = if (measuredOverlayHeight > 0) measuredOverlayHeight else dpToPx(context, 72)

        val defaultX = safeBounds.safeLeft + (safeBounds.safeWidth - width) / 2
        val bottomOffsetDp = if (safeBounds.isLandscape) {
            settings.landscapeBottomOffsetDp
        } else {
            settings.portraitBottomOffsetDp
        }
        val bottomOffsetPx = dpToPx(context, bottomOffsetDp)
        val defaultY = safeBounds.fullHeight - bottomOffsetPx - estimatedHeight

        val hasCustom = if (safeBounds.isLandscape) {
            settings.landscapeHasCustomPos
        } else {
            settings.portraitHasCustomPos
        }
        val rawX = if (hasCustom) {
            if (safeBounds.isLandscape) settings.landscapeX else settings.portraitX
        } else {
            defaultX
        }
        val rawY = if (hasCustom) {
            if (safeBounds.isLandscape) settings.landscapeY else settings.portraitY
        } else {
            defaultY
        }

        val clamped = clampPosition(rawX, rawY, width, estimatedHeight, safeBounds)
        return OverlayPosition(clamped.first, clamped.second, width)
    }

    fun clampPosition(
        x: Int,
        y: Int,
        overlayWidth: Int,
        overlayHeight: Int,
        safeBounds: SafeScreenBounds
    ): Pair<Int, Int> {
        val minX = safeBounds.safeLeft
        val maxX = (safeBounds.safeRight - overlayWidth).coerceAtLeast(minX)
        val minY = safeBounds.safeTop
        val maxY = (safeBounds.safeBottom - overlayHeight).coerceAtLeast(minY)
        return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
    }
}
