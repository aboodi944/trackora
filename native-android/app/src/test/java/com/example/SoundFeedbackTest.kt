package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.SoundFeedback
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SoundFeedbackTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun soundsAreOnByDefaultAndTheSwitchPersists() {
        context.getSharedPreferences("trackora2_sounds", Context.MODE_PRIVATE).edit().clear().commit()
        assertTrue(SoundFeedback.enabled(context))
        SoundFeedback.setEnabled(context, false)
        assertFalse(SoundFeedback.enabled(context))
        SoundFeedback.setEnabled(context, true)
        assertTrue(SoundFeedback.enabled(context))
    }

    @Test fun playingWhileOffDoesNothingAndDoesNotThrow() {
        SoundFeedback.setEnabled(context, false)
        SoundFeedback.Cue.entries.forEach { SoundFeedback.play(context, it) }
        assertFalse(SoundFeedback.enabled(context))
    }
}
