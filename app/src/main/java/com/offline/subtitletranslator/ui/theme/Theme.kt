package com.offline.subtitletranslator.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF0B0E14)
val CardSurface = Color(0xFF141A24)
val CardSurfaceVariant = Color(0xFF1C2432)
val BorderSubtle = Color(0xFF273245)
val AccentCyan = Color(0xFF22D3EE)
val AccentCyanDark = Color(0xFF0891B2)
val SuccessGreen = Color(0xFF34D399)
val WarningAmber = Color(0xFFFBBF24)
val DangerRed = Color(0xFFF87171)
val TextPrimary = Color(0xFFF3F4F6)
val TextSecondary = Color(0xFF9CA3AF)

private val AppDarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF042F38),
    primaryContainer = Color(0xFF0F3D4C),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = SuccessGreen,
    onSecondary = Color(0xFF052E22),
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = CardSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = BorderSubtle,
    error = DangerRed,
    onError = Color(0xFF450A0A)
)

@Composable
fun OfflineSubtitleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppDarkColorScheme,
        content = content
    )
}
