package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = TrackoraCyan,
    onPrimary = Color(0xFF002338),
    primaryContainer = Color(0xFF0A316B),
    onPrimaryContainer = Color(0xFFD8ECFF),
    secondary = TrackoraBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF102A4F),
    onSecondaryContainer = Color(0xFFB5E8FF),
    tertiary = TrackoraCyanDeep,
    onTertiary = Color.White,
    background = TrackoraDarkBg,
    onBackground = Color(0xFFF1F5FB),
    surface = TrackoraSurfaceDark,
    onSurface = Color(0xFFF1F5FB),
    surfaceVariant = TrackoraSurfaceVariantDark,
    onSurfaceVariant = Color(0xFFB0C2DD),
    outline = TrackoraOutlineDark,
    outlineVariant = Color(0xFF1D2C49),
    error = Color(0xFFFF6B7A),
    onError = Color(0xFF4A0010),
    errorContainer = Color(0xFF4D1420),
    onErrorContainer = Color(0xFFFFD6DC)
)

private val LightColorScheme = lightColorScheme(
    primary = TrackoraBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF002B7A),
    secondary = TrackoraCyanDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD4F5FF),
    onSecondaryContainer = Color(0xFF003B4F),
    tertiary = TrackoraBlueDark,
    onTertiary = Color.White,
    background = TrackoraLightBg,
    onBackground = Color(0xFF0B1528),
    surface = TrackoraSurfaceLight,
    onSurface = Color(0xFF0B1528),
    surfaceVariant = TrackoraSurfaceVariantLight,
    onSurfaceVariant = Color(0xFF415472),
    outline = TrackoraOutlineLight,
    outlineVariant = Color(0xFFD8E3F2),
    error = Color(0xFFC62839),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E8),
    onErrorContainer = Color(0xFF7D1120)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
