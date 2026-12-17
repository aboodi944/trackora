package com.example.ui.update

/** Local reminder only; eligibility always comes from Google Play, never a remote version guess. */
internal object UpdateReminderPolicy {
    const val SNOOZE_MILLIS = 24L * 60L * 60L * 1000L

    fun shouldPrompt(
        installedCode: Int,
        playAvailableCode: Int?,
        snoozedCode: Int,
        snoozedAtMillis: Long,
        nowMillis: Long
    ): Boolean {
        if (installedCode <= 0 || playAvailableCode == null || playAvailableCode <= installedCode) return false
        if (playAvailableCode != snoozedCode || snoozedAtMillis <= 0L) return true
        // A backwards wall-clock change must never suppress reminders indefinitely.
        if (nowMillis < snoozedAtMillis) return true
        return nowMillis - snoozedAtMillis >= SNOOZE_MILLIS
    }
}
