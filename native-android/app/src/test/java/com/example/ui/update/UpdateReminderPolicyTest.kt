package com.example.ui.update

import org.junit.Assert.*
import org.junit.Test

class UpdateReminderPolicyTest {
    private val day = UpdateReminderPolicy.SNOOZE_MILLIS
    private val now = 3 * day

    private fun prompt(code: Int?, snoozed: Int = 0, at: Long = 0L, time: Long = now) =
        UpdateReminderPolicy.shouldPrompt(49, code, snoozed, at, time)

    @Test fun noEligibleReleaseNeverPrompts() {
        assertFalse(prompt(null))
        assertFalse(prompt(49))
        assertFalse(prompt(48))
        assertFalse(prompt(-1))
    }

    @Test fun invalidInstalledVersionNeverPrompts() {
        assertFalse(UpdateReminderPolicy.shouldPrompt(0, 50, 0, 0, now))
    }

    @Test fun higherEligibleVersionPrompts() = assertTrue(prompt(50))

    @Test fun dismissalSuppressesSameBuildForOneDay() {
        assertFalse(prompt(50, 50, now - day + 1))
        assertTrue(prompt(50, 50, now - day))
    }

    @Test fun higherNewBuildOverridesOldSnooze() {
        assertTrue(prompt(51, 50, now - 1))
    }

    @Test fun backwardsClockCannotSuppressForever() {
        assertTrue(prompt(50, 50, now + 1))
    }

    @Test fun missingTimestampCannotSuppress() {
        assertTrue(prompt(50, 50, 0))
    }
}
