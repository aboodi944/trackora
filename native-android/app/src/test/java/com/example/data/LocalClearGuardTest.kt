package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalClearGuardTest {
    @Test
    fun allowedOnlyWhenNothingIsPending() {
        assertTrue(LocalClearGuard.check(0, 0).allowed)
        assertFalse(LocalClearGuard.check(1, 0).allowed)
        assertFalse(LocalClearGuard.check(0, 2).allowed)
    }

    @Test
    fun totalAddsBothSourcesAndNegativesAreTreatedAsZero() {
        val c = LocalClearGuard.check(3, 4)
        assertEquals(7, c.total)
        assertEquals(0, LocalClearGuard.check(-5, 0).assetPending)
    }
}
