package com.example

import com.example.ui.screens.LOCAL_CLEAR_ENABLED
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalClearGateTest {
    /** Keep hidden until a sign-in restore exists; flip only together with that restore. */
    @Test fun clearLocalDataStaysHiddenUntilRestoreExists() {
        assertFalse(LOCAL_CLEAR_ENABLED)
    }
}
