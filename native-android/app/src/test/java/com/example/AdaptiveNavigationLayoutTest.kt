package com.example

import com.example.ui.components.PrimaryNavigationLayout
import com.example.ui.components.primaryNavigationLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveNavigationLayoutTest {
    @Test fun originalBreakpointsAreExact() {
        assertEquals(PrimaryNavigationLayout.BOTTOM_BAR, primaryNavigationLayout(360f))
        assertEquals(PrimaryNavigationLayout.BOTTOM_BAR, primaryNavigationLayout(767.99f))
        assertEquals(PrimaryNavigationLayout.COMPACT_RAIL, primaryNavigationLayout(768f))
        assertEquals(PrimaryNavigationLayout.COMPACT_RAIL, primaryNavigationLayout(1023.99f))
        assertEquals(PrimaryNavigationLayout.EXPANDED_RAIL, primaryNavigationLayout(1024f))
        assertEquals(PrimaryNavigationLayout.EXPANDED_RAIL, primaryNavigationLayout(1280f))
    }
}
