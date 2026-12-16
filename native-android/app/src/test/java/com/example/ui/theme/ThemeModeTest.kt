package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
    @Test fun followsSystemOnlyWhenRequested() {
        assertTrue(ThemeMode.SYSTEM.isDark(true))
        assertFalse(ThemeMode.SYSTEM.isDark(false))
        assertFalse(ThemeMode.LIGHT.isDark(true))
        assertTrue(ThemeMode.DARK.isDark(false))
    }

    @Test fun storedModeRoundTripsAndFallsBackSafely() {
        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromPreference(it.name)) }
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPreference(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPreference("unknown"))
    }

    @Test fun originalMaterialPaletteUsesTheExpectedBrandAndStatusColors() {
        assertEquals(Color(0xFF0B57D0), LightColorScheme.primary)
        assertEquals(Color(0xFFD3E3FD), LightColorScheme.primaryContainer)
        assertEquals(Color(0xFFF8FAFD), LightColorScheme.background)
        assertEquals(Color(0xFFA8C7FA), DarkColorScheme.primary)
        assertEquals(Color(0xFF111318), DarkColorScheme.background)
        assertEquals(Color(0xFFB31B1B), StatusMissingFgLight)
        assertEquals(Color(0xFF6B21A8), StatusReservedFgLight)
    }
}
