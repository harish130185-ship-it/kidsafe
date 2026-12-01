package com.kidsafe.monitor.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val TurquoisePrimary = Color(0xFF1ABC9C)
val MidnightBlue = Color(0xFF2C3E50)
val WetAsphalt = Color(0xFF34495E)
val CloudsLight = Color(0xFFECF0F1)

// Shared semantic aliases (adopts KidSafe-master Midnight Blue + Turquoise palette across all screens)
val IndigoPrimary = TurquoisePrimary
val IndigoPrimaryLight = Color(0xFFE6FBF6)
val TealSecondary = Color(0xFF16A085)
val BackgroundLight = Color(0xFFFFFFFF)
val DarkBackground = Color(0xFF0F172A)
val CardBackgroundLight = Color(0xFFF8FAFC)
val CardBackgroundDark = Color(0xFF1E293B)
val SuccessGreen = Color(0xFF10B981)
val WarningAmber = Color(0xFFF59E0B)
val DangerRed = Color(0xFFE74C3C)
val MainTextLight = MidnightBlue
val MainTextDark = Color(0xFFF8FAFC)
val MutedText = Color(0xFF7F8C8D)

private val LightColorScheme = lightColorScheme(
    primary = TurquoisePrimary,
    onPrimary = Color.White,
    primaryContainer = IndigoPrimaryLight,
    secondary = MidnightBlue,
    onSecondary = Color.White,
    background = BackgroundLight,
    surface = CardBackgroundLight,
    onBackground = MainTextLight,
    onSurface = MainTextLight,
    error = DangerRed
)

private val DarkColorScheme = darkColorScheme(
    primary = TurquoisePrimary,
    onPrimary = Color.White,
    secondary = Color(0xFF60A5FA),
    onSecondary = Color.White,
    background = DarkBackground,
    surface = CardBackgroundDark,
    onBackground = MainTextDark,
    onSurface = MainTextDark,
    error = DangerRed
)

@Composable
fun KidSafeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
