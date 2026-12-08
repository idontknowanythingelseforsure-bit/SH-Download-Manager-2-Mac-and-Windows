package com.shdownloadmanager2.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.shdownloadmanager2.data.ThemeMode

val BrandBlue = Color(0xFF1D6DF2)
val BrandBlueDark = Color(0xFF3B82F6)
val BrandGreen = Color(0xFF22C55E)
val BrandAmber = Color(0xFFF59E0B)

private val LightColorScheme = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = BrandGreen,
    onSecondary = Color(0xFF052E16),
    secondaryContainer = Color(0xFFE8F1FF),
    onSecondaryContainer = Color(0xFF0F172A),
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEDF2FA),
    onSurfaceVariant = Color(0xFF5B667A),
    outline = Color(0xFFD8E1EE),
    error = Color(0xFFDC2626)
)

private val DarkColorScheme = darkColorScheme(
    primary = BrandBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = BrandGreen,
    onSecondary = Color(0xFF052E16),
    secondaryContainer = Color(0xFF162442),
    onSecondaryContainer = Color(0xFFF1F5F9),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF131C31),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF19243D),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF283552),
    error = Color(0xFFEF4444)
)

@Composable
fun ShdmTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = if (isDark) DarkColorScheme else LightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = colors.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !isDark
        }
    }
    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
