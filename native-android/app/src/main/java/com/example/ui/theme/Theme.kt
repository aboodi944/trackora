package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext

// Theme selection is device-only, independent of inventory and account scope.
enum class ThemeMode {
    SYSTEM, LIGHT, DARK;
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromPreference(value: String?): ThemeMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

internal val DarkColorScheme = darkColorScheme(
    primary = TrackoraCyan,
    onPrimary = Color(0xFF062E6F),
    primaryContainer = TrackoraBlueDark,
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFFB9C8E1),
    onSecondary = Color(0xFF243348),
    secondaryContainer = Color(0xFF263345),
    onSecondaryContainer = Color(0xFFD3E3FD),
    tertiary = StatusReservedFgDark,
    onTertiary = Color(0xFF402060),
    background = TrackoraDarkBg,
    onBackground = Color(0xFFE8EDF5),
    surface = TrackoraSurfaceDark,
    onSurface = Color(0xFFE8EDF5),
    surfaceVariant = TrackoraSurfaceVariantDark,
    onSurfaceVariant = Color(0xFFAEB8C9),
    surfaceDim = Color(0xFF0E1014),
    surfaceBright = Color(0xFF303542),
    surfaceContainerLowest = TrackoraDarkBg,
    surfaceContainerLow = TrackoraSurfaceDark,
    surfaceContainer = TrackoraSurfaceVariantDark,
    surfaceContainerHigh = Color(0xFF262A34),
    surfaceContainerHighest = Color(0xFF303542),
    outline = TrackoraOutlineDark,
    outlineVariant = Color(0x3DFFFFFF),
    error = StatusMissingFgDark,
    onError = Color(0xFF571313),
    errorContainer = Color(0xFF51252A),
    onErrorContainer = StatusMissingFgDark
)

internal val LightColorScheme = lightColorScheme(
    primary = TrackoraBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3ECF8),
    onSecondaryContainer = Color(0xFF1B2D48),
    tertiary = StatusReservedFgLight,
    onTertiary = Color.White,
    background = TrackoraLightBg,
    onBackground = Color(0xFF111827),
    surface = TrackoraSurfaceLight,
    onSurface = Color(0xFF111827),
    surfaceVariant = TrackoraSurfaceVariantLight,
    onSurfaceVariant = Color(0xFF475569),
    surfaceDim = TrackoraSurfaceVariantLight,
    surfaceBright = TrackoraLightBg,
    surfaceContainerLowest = TrackoraSurfaceLight,
    surfaceContainerLow = TrackoraSurfaceLight,
    surfaceContainer = TrackoraSurfaceVariantLight,
    surfaceContainerHigh = Color(0xFFE5ECF6),
    surfaceContainerHighest = Color(0xFFDCE4F1),
    outline = TrackoraOutlineLight,
    outlineVariant = Color(0x1F0F172A),
    error = StatusMissingFgLight,
    onError = Color.White,
    errorContainer = StatusMissingBgLight,
    onErrorContainer = StatusMissingFgLight
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography,
        content = content
    )
}
