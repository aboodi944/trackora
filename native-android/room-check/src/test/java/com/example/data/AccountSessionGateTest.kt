package com.example.data

import org.junit.Assert.*
import org.junit.Test

class AccountSessionGateTest {
    private val gate = AccountSessionGate()

    @Test fun restoreThenSignOutRejectsLateListener() {
        assertTrue(gate.acceptsListener())
        gate.signOut()
        assertFalse(gate.acceptsListener())
    }

    @Test fun staleCompletionCannotUnlockOrCancelNewLogin() {
        val old = checkNotNull(gate.begin())
        assertNull(gate.begin())
        gate.signOut()
        val current = checkNotNull(gate.begin())
        assertFalse(gate.finish(old, "A", "A"))
        assertFalse(gate.acceptsListener())
        assertTrue(gate.finish(current, "B", "B"))
        assertFalse(gate.finish(old, "A", "A"))
        assertTrue(gate.acceptsListener())
    }

    @Test fun cancellationMismatchOrMissingIdentityCannotUnlockAccount() {
        for ((result, actual) in listOf(null to null, "A" to "B", "A" to null, " " to " ")) {
            val token = checkNotNull(gate.begin())
            assertFalse(gate.acceptsListener())
            assertFalse(gate.finish(token, result, actual))
            assertFalse(gate.acceptsListener())
            assertFalse(gate.finish(token, "B", "B"))
        }
        assertTrue(gate.finish(checkNotNull(gate.begin()), "A", "A"))
    }

    @Test fun repeatedSignoutRejectsSameUidReplay() {
        val old = checkNotNull(gate.begin())
        gate.signOut()
        gate.signOut()
        assertFalse(gate.finish(old, "A", "A"))
        assertFalse(gate.acceptsListener())
    }
}
