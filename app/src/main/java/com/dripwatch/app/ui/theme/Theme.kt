package com.dripwatch.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF070D14)
val HudSurface = Color(0xD90B1622)
val HudCard = Color(0xFF101F30)
val CyanAccent = Color(0xFF22D3EE)
val EmeraldOk = Color(0xFF10B981)
val AmberWarn = Color(0xFFF59E0B)
val CoralAlert = Color(0xFFEF4444)
val SlateMuted = Color(0xFF94A3B8)
val IceText = Color(0xFFF1F5F9)

private val DripWatchDarkScheme = darkColorScheme(
    primary = CyanAccent,
    onPrimary = ObsidianBg,
    secondary = EmeraldOk,
    onSecondary = ObsidianBg,
    background = ObsidianBg,
    onBackground = IceText,
    surface = HudCard,
    onSurface = IceText,
    surfaceVariant = Color(0xFF182A3E),
    onSurfaceVariant = SlateMuted,
    error = CoralAlert,
    onError = Color.White
)

@Composable
fun DripWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DripWatchDarkScheme,
        content = content
    )
}
