package com.example

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.FirstRunGuide
import com.example.ui.screens.FirstRunGuideHost
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class FirstRunGuideUiRobolectricTest {
    @get:Rule val ui = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun walksThroughFourStepsAndFinishes() {
        var finished = false
        ui.setContent { MyApplicationTheme(darkTheme = false) { FirstRunGuide(onFinish = { finished = true }) } }
        ui.onNodeWithTag("firstrun_progress").assertTextEquals("Step 1 of 4")
        assertFalse(finished)
        ui.onNodeWithTag("firstrun_back").assertDoesNotExist()
        repeat(3) { ui.onNodeWithTag("firstrun_next").performClick() }
        ui.onNodeWithTag("firstrun_progress").assertTextEquals("Step 4 of 4")
        ui.onNodeWithTag("firstrun_finish").performClick()
        assertTrue(finished)
    }

    @Test fun backReturnsToThePreviousStep() {
        ui.setContent { MyApplicationTheme(darkTheme = false) { FirstRunGuide(onFinish = {}) } }
        ui.onNodeWithTag("firstrun_next").performClick()
        ui.onNodeWithTag("firstrun_back").performClick()
        ui.onNodeWithTag("firstrun_progress").assertTextEquals("Step 1 of 4")
    }

    @Test fun skipFinishesImmediately() {
        var finished = false
        ui.setContent { MyApplicationTheme(darkTheme = false) { FirstRunGuide(onFinish = { finished = true }) } }
        ui.onNodeWithTag("firstrun_skip").performClick()
        assertTrue(finished)
    }

    @Test fun hostShowsOnceThenStaysClosed() {
        context.getSharedPreferences("trackora2_onboarding", Context.MODE_PRIVATE).edit().clear().commit()
        ui.setContent { MyApplicationTheme(darkTheme = false) { FirstRunGuideHost() } }
        ui.onNodeWithTag("firstrun_guide").assertIsDisplayed()
        ui.onNodeWithTag("firstrun_skip").performClick()
        ui.waitForIdle()
        ui.onNodeWithTag("firstrun_guide").assertDoesNotExist()
        assertTrue(context.getSharedPreferences("trackora2_onboarding", Context.MODE_PRIVATE)
            .getBoolean("first_run_guide_done", false))
    }
}
